package dev.nspanel.backlightoff

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.Log
import android.text.Html
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import java.util.regex.Pattern

class FullyDisplaySyncService : Service() {

    override fun onCreate() {
        super.onCreate()
        workerThread.start()
        workerHandler = Handler(workerThread.looper)
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        Log.i(TAG, "Fully Display Sync service created")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!pollingStarted) {
            pollingStarted = true
            workerHandler.post(pollRunnable)
            Log.i(TAG, "Started polling Fully REST API")
        }
        return START_STICKY
    }

    override fun onDestroy() {
        pollingStarted = false
        workerHandler.removeCallbacksAndMessages(null)
        workerThread.quitSafely()
        ensureDisplayOn()
        stopForeground(true)
        Log.i(TAG, "Fully Display Sync service destroyed; display forced ON")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private val pollRunnable = object : Runnable {
        override fun run() {
            try {
                pollOnce()
            } catch (t: Throwable) {
                Log.w(TAG, "Unexpected error while polling Fully", t)
                ensureDisplayOn()
            } finally {
                if (pollingStarted) {
                    workerHandler.postDelayed(this, currentPollIntervalMs())
                }
            }
        }
    }

    private fun pollOnce() {
        if (!isWithinActiveWindow()) {
            if (lastReportedActiveWindow != false) {
                Log.i(TAG, "Night sync window inactive; keeping display ON")
                lastReportedActiveWindow = false
                lastReportedScreensaverState = null
            }
            applyDisplayState(displayOn = true)
            return
        }

        if (lastReportedActiveWindow != true) {
            Log.i(TAG, "Night sync window active; monitoring Fully screensaver state")
            lastReportedActiveWindow = true
        }

        val password = PasswordStore.getPassword(applicationContext)
        if (password.isNullOrBlank()) {
            if (!missingPasswordLogged) {
                Log.w(TAG, "Fully REST password not configured; keeping display ON")
                missingPasswordLogged = true
            }
            ensureDisplayOn()
            return
        }

        missingPasswordLogged = false

        val state = fetchFullyState(password)
        if (state == null) {
            ensureDisplayOn()
            return
        }

        val screensaverActive = state.screensaverActive
        val shouldDisplayBeOn = !screensaverActive

        if (screensaverActive != lastReportedScreensaverState) {
            Log.i(
                TAG,
                "Screensaver " + if (screensaverActive) "ACTIVE" else "INACTIVE" +
                    " (fragment=${state.currentFragment}, screenOn=${state.screenOn})"
            )
            lastReportedScreensaverState = screensaverActive
        }

        applyDisplayState(shouldDisplayBeOn)
    }

    private fun currentPollIntervalMs(): Long {
        return if (isWithinActiveWindow()) POLL_INTERVAL_MS else INACTIVE_POLL_INTERVAL_MS
    }

    private fun isWithinActiveWindow(): Boolean {
        val now = LocalTime.now(DISPLAY_SYNC_ZONE)
        val start = LocalTime.of(ACTIVE_START_HOUR, 0)
        val end = LocalTime.of(ACTIVE_END_HOUR, 0)

        return if (start.isBefore(end)) {
            !now.isBefore(start) && now.isBefore(end)
        } else {
            !now.isBefore(start) || now.isBefore(end)
        }
    }

    private fun fetchFullyState(password: String): FullyState? {
        val url = buildDeviceInfoUrl(password)
        val connection = (URL(url).openConnection() as? HttpURLConnection) ?: return null
        try {
            connection.connectTimeout = HTTP_TIMEOUT_MS
            connection.readTimeout = HTTP_TIMEOUT_MS
            connection.requestMethod = "GET"
            connection.useCaches = false

            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                Log.w(TAG, "Fully REST call returned HTTP $code")
                return null
            }

            val response = connection.inputStream.bufferedReader().use { it.readText() }
            return parseFullyState(response)
        } catch (ioe: IOException) {
            Log.w(TAG, "Error talking to Fully REST API", ioe)
            return null
        } finally {
            connection.disconnect()
        }
    }

    private fun buildDeviceInfoUrl(password: String): String {
        val encodedPassword = URLEncoder.encode(password, StandardCharsets.UTF_8.name())
        return "$BASE_URL/?cmd=$DEVICE_INFO_COMMAND&password=$encodedPassword"
    }

    private fun parseFullyState(body: String): FullyState? {
        return try {
            val fragmentRaw = extractCellValue(body, ACTIVE_FRAGMENT_LABEL)
            val fragmentNormalized = fragmentRaw?.lowercase(Locale.US)
            val screenStatus = extractCellValue(body, SCREEN_STATUS_LABEL)?.lowercase(Locale.US)
            val screenOn = when (screenStatus) {
                "on", "1", "true" -> true
                "off", "0", "false" -> false
                else -> true
            }
            val screensaverActive = fragmentNormalized?.contains(SCREENSAVER_FRAGMENT_HINT) == true
            FullyState(
                currentFragment = fragmentRaw ?: "<unknown>",
                screenOn = screenOn,
                screensaverActive = screensaverActive
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to parse Fully REST payload", t)
            null
        }
    }

    private fun extractCellValue(body: String, label: String): String? {
        val pattern = Pattern.compile(
            "<tr>\\s*<td[^>]*>\\s*" + Pattern.quote(label) + "\\s*</td>\\s*<td[^>]*>\\s*(.*?)\\s*</td>",
            Pattern.CASE_INSENSITIVE or Pattern.DOTALL
        )
        val matcher = pattern.matcher(body)
        if (!matcher.find()) return null
        val raw = matcher.group(1) ?: return null
        val stripped = decodeHtml(raw)
        return stripped.takeIf { it.isNotEmpty() }
    }

    private fun decodeHtml(raw: String): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            Html.fromHtml(raw, Html.FROM_HTML_MODE_LEGACY).toString().trim()
        } else {
            @Suppress("DEPRECATION")
            Html.fromHtml(raw).toString().trim()
        }
    }

    private fun applyDisplayState(displayOn: Boolean, force: Boolean = false) {
        if (!force && lastAppliedDisplayOn == displayOn) return

        val value = if (displayOn) DISPLAY_ON_VALUE else DISPLAY_OFF_VALUE
        if (writeDisplayNode(value)) {
            lastAppliedDisplayOn = displayOn
        } else {
            Log.w(TAG, "Failed to write display node (displayOn=$displayOn)")
        }
    }

    private fun ensureDisplayOn() {
        applyDisplayState(displayOn = true, force = true)
    }

    private fun writeDisplayNode(value: String): Boolean {
        val target = File(DISPLAY_STATE_PATH)

        // Attempt direct write first
        try {
            target.writeText(value)
            return true
        } catch (ignored: IOException) {
            // fall through to su
        } catch (security: SecurityException) {
            // fall through to su
        }

        val command = "echo $value > $DISPLAY_STATE_PATH"
        return runSuCommand(command)
    }

    private fun runSuCommand(command: String): Boolean {
        return try {
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val exitCode = process.waitFor()
            if (exitCode != 0) {
                Log.w(TAG, "su command failed ($exitCode): $command")
            }
            exitCode == 0
        } catch (t: Throwable) {
            Log.w(TAG, "su command error for: $command", t)
            false
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            NOTIFICATION_CHANNEL_ID,
            NOTIFICATION_CHANNEL_NAME,
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps the Fully Display Sync service running"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, NOTIFICATION_CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        return builder
            .setOngoing(true)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(NOTIFICATION_TITLE)
            .setContentText("Monitoring Fully screensaver state")
            .build()
    }

    private data class FullyState(
        val currentFragment: String,
        val screenOn: Boolean,
        val screensaverActive: Boolean
    )

    companion object {
        private const val TAG = "FullyDisplaySync"

        private const val BASE_URL = "http://127.0.0.1:2323"
        private const val DEVICE_INFO_COMMAND = "getDeviceInfo"
        private const val DISPLAY_STATE_PATH = "/sys/class/graphics/fb0/blank"
        private const val DISPLAY_ON_VALUE = "0"
        private const val DISPLAY_OFF_VALUE = "1"
        private const val SCREENSAVER_FRAGMENT_HINT = "screensaver"
        private const val ACTIVE_FRAGMENT_LABEL = "Active fragment"
        private const val SCREEN_STATUS_LABEL = "Screen status"

        private const val POLL_INTERVAL_MS = 500L
        private const val INACTIVE_POLL_INTERVAL_MS = 60_000L
        private const val HTTP_TIMEOUT_MS = 1500
        private const val ACTIVE_START_HOUR = 21
        private const val ACTIVE_END_HOUR = 7
        private val DISPLAY_SYNC_ZONE: ZoneId = ZoneId.of("America/Los_Angeles")

        private const val NOTIFICATION_ID = 7
        private const val NOTIFICATION_CHANNEL_ID = "fully-display-sync"
        private const val NOTIFICATION_CHANNEL_NAME = "Fully Display Sync"
        private const val NOTIFICATION_TITLE = "Fully Display Sync"
    }

    private val workerThread = HandlerThread("FullyDisplaySync", android.os.Process.THREAD_PRIORITY_BACKGROUND)
    private lateinit var workerHandler: Handler

    private var pollingStarted = false
    private var lastAppliedDisplayOn: Boolean? = null
    private var lastReportedScreensaverState: Boolean? = null
    private var lastReportedActiveWindow: Boolean? = null
    private var missingPasswordLogged = false
}
