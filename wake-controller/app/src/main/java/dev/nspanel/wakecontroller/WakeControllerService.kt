package dev.nspanel.wakecontroller

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import java.io.File
import java.io.IOException
import java.time.LocalTime
import java.time.ZoneId

class WakeControllerService : Service() {

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        workerThread.start()
        workerHandler = Handler(workerThread.looper)
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        lastActivityElapsedMs = SystemClock.elapsedRealtime()
        startTouchMonitor()
        Log.i(TAG, "NSPanel Wake Controller service created")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!controllerStarted) {
            controllerStarted = true
            workerHandler.post(idleRunnable)
            Log.i(TAG, "Started idle controller")
        }
        return START_STICKY
    }

    override fun onDestroy() {
        controllerStarted = false
        workerHandler.removeCallbacksAndMessages(null)
        stopTouchMonitor()
        removeWakeOverlay()
        ensureDisplayOn()
        restoreWakeBrightness()
        workerThread.quitSafely()
        stopForeground(true)
        Log.i(TAG, "NSPanel Wake Controller service destroyed; display forced active")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private val idleRunnable = object : Runnable {
        override fun run() {
            try {
                evaluateIdleState()
            } catch (t: Throwable) {
                Log.w(TAG, "Unexpected error while evaluating idle state", t)
                wakeToActive("error")
            } finally {
                if (controllerStarted) {
                    workerHandler.postDelayed(this, IDLE_CHECK_INTERVAL_MS)
                }
            }
        }
    }

    private fun evaluateIdleState() {
        val elapsedIdleMs = SystemClock.elapsedRealtime() - lastActivityElapsedMs
        val targetState = when {
            isNightWindow() && elapsedIdleMs >= NIGHT_IDLE_TIMEOUT_MS -> DisplayState.BLANKED
            !isNightWindow() && elapsedIdleMs >= DAY_IDLE_TIMEOUT_MS -> DisplayState.DIMMED
            else -> DisplayState.ACTIVE
        }

        when (targetState) {
            DisplayState.ACTIVE -> {
                if (displayState != DisplayState.ACTIVE) wakeToActive("schedule")
            }
            DisplayState.DIMMED -> {
                if (displayState != DisplayState.DIMMED) {
                    enterDimmed()
                } else if (wakeOverlay == null) {
                    showWakeOverlay()
                }
            }
            DisplayState.BLANKED -> {
                if (displayState != DisplayState.BLANKED) {
                    enterBlanked()
                } else if (wakeOverlay == null) {
                    showWakeOverlay()
                }
            }
        }
    }

    private fun handleTouchSignal(source: String) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastTouchSignalElapsedMs < TOUCH_DEBOUNCE_MS) return
        lastTouchSignalElapsedMs = now
        lastActivityElapsedMs = now

        if (displayState == DisplayState.ACTIVE) {
            return
        }

        wakeToActive(source)
    }

    private fun enterDimmed() {
        Log.i(TAG, "Entering daytime dim state")
        ensureDisplayOn()
        showWakeOverlay()
        applyDimBrightness()
        displayState = DisplayState.DIMMED
    }

    private fun enterBlanked() {
        Log.i(TAG, "Entering nighttime blank state")
        showWakeOverlay()
        applyDisplayState(displayOn = false)
        displayState = DisplayState.BLANKED
    }

    private fun wakeToActive(reason: String) {
        Log.i(TAG, "Waking display ($reason)")
        ensureDisplayOn()
        restoreWakeBrightness()
        removeWakeOverlay()
        displayState = DisplayState.ACTIVE
        lastActivityElapsedMs = SystemClock.elapsedRealtime()
    }

    private fun showWakeOverlay() {
        if (!canDrawOverlay()) {
            Log.w(TAG, "Overlay permission is missing; first tap may pass through")
            return
        }
        mainHandler.post {
            if (wakeOverlay != null) return@post

            val view = View(this).apply {
                setBackgroundColor(0x00000000)
                setOnTouchListener { _, event ->
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                        workerHandler.post { handleTouchSignal("overlay") }
                    }
                    true
                }
            }

            try {
                windowManager.addView(view, overlayLayoutParams())
                wakeOverlay = view
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to add wake overlay", t)
            }
        }
    }

    private fun removeWakeOverlay() {
        mainHandler.post {
            val view = wakeOverlay ?: return@post
            try {
                windowManager.removeView(view)
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to remove wake overlay", t)
            } finally {
                wakeOverlay = null
            }
        }
    }

    private fun overlayLayoutParams(): WindowManager.LayoutParams {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_SYSTEM_ALERT
        }

        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }
    }

    private fun canDrawOverlay(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)
    }

    private fun startTouchMonitor() {
        touchMonitorRunning = true
        touchMonitorThread = Thread({
            while (touchMonitorRunning) {
                runTouchMonitorOnce()
                if (touchMonitorRunning) {
                    try {
                        Thread.sleep(TOUCH_MONITOR_RESTART_DELAY_MS)
                    } catch (ignored: InterruptedException) {
                        // Service shutdown interrupts the monitor.
                    }
                }
            }
        }, "WakeTouchMonitor").apply { start() }
    }

    private fun runTouchMonitorOnce() {
        val devices = TouchDeviceDetector.detect()
        val command = if (devices.isEmpty()) {
            Log.w(TAG, "No touchscreen device detected; monitoring all input devices")
            "getevent -lt"
        } else {
            Log.i(TAG, "Monitoring touch devices: ${devices.joinToString { it.path }}")
            "getevent -lt ${devices.joinToString(" ") { it.path }}"
        }

        try {
            val process = ProcessBuilder("su", "-c", command)
                .redirectErrorStream(true)
                .start()
            touchMonitorProcess = process
            process.inputStream.bufferedReader().use { reader ->
                while (touchMonitorRunning) {
                    val line = reader.readLine() ?: break
                    if (isTouchEventLine(line)) {
                        workerHandler.post { handleTouchSignal("input") }
                    }
                }
            }
            val exitCode = process.waitFor()
            if (touchMonitorRunning) {
                Log.w(TAG, "Touch monitor exited with code $exitCode")
            }
        } catch (t: Throwable) {
            if (touchMonitorRunning) {
                Log.w(TAG, "Touch monitor failed", t)
            }
        } finally {
            touchMonitorProcess = null
        }
    }

    private fun stopTouchMonitor() {
        touchMonitorRunning = false
        touchMonitorProcess?.destroy()
        touchMonitorThread?.interrupt()
        touchMonitorThread = null
        touchMonitorProcess = null
    }

    private fun isTouchEventLine(line: String): Boolean {
        return line.contains("ABS_MT_POSITION_X") ||
            line.contains("ABS_MT_POSITION_Y") ||
            line.contains("ABS_MT_TRACKING_ID") ||
            line.contains("BTN_TOUCH")
    }

    private fun applyDimBrightness() {
        RootShell.run("settings put system screen_brightness_mode 0")
        RootShell.run("settings put system screen_brightness $DIM_BRIGHTNESS")
    }

    private fun restoreWakeBrightness() {
        val autoResult = RootShell.run("settings put system screen_brightness_mode 1")
        if (!autoResult.success) {
            RootShell.run("settings put system screen_brightness $WAKE_FALLBACK_BRIGHTNESS")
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

        try {
            target.writeText(value)
            return true
        } catch (ignored: IOException) {
            // fall through to su
        } catch (security: SecurityException) {
            // fall through to su
        }

        return RootShell.run("echo $value > $DISPLAY_STATE_PATH").success
    }

    private fun isNightWindow(): Boolean {
        val now = LocalTime.now(DISPLAY_SYNC_ZONE)
        val start = LocalTime.of(NIGHT_START_HOUR, 0)
        val end = LocalTime.of(NIGHT_END_HOUR, 0)

        return if (start.isBefore(end)) {
            !now.isBefore(start) && now.isBefore(end)
        } else {
            !now.isBefore(start) || now.isBefore(end)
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
            description = "Keeps the NSPanel wake controller running"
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

        val setupIntent = Intent(this, SetupActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            setupIntent,
            PendingIntent.FLAG_UPDATE_CURRENT
        )

        return builder
            .setOngoing(true)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(NOTIFICATION_TITLE)
            .setContentText("Managing idle dim/off and touch wake")
            .setContentIntent(pendingIntent)
            .build()
    }

    private enum class DisplayState {
        ACTIVE,
        DIMMED,
        BLANKED
    }

    companion object {
        private const val TAG = "NSPanelWakeController"

        private const val DISPLAY_STATE_PATH = "/sys/class/graphics/fb0/blank"
        private const val DISPLAY_ON_VALUE = "0"
        private const val DISPLAY_OFF_VALUE = "1"
        private const val DIM_BRIGHTNESS = 8
        private const val WAKE_FALLBACK_BRIGHTNESS = 180

        private const val DAY_IDLE_TIMEOUT_MS = 60_000L
        private const val NIGHT_IDLE_TIMEOUT_MS = 30_000L
        private const val IDLE_CHECK_INTERVAL_MS = 1_000L
        private const val TOUCH_DEBOUNCE_MS = 600L
        private const val TOUCH_MONITOR_RESTART_DELAY_MS = 2_000L
        private const val NIGHT_START_HOUR = 21
        private const val NIGHT_END_HOUR = 7
        private val DISPLAY_SYNC_ZONE: ZoneId = ZoneId.of("America/Los_Angeles")

        private const val NOTIFICATION_ID = 7
        private const val NOTIFICATION_CHANNEL_ID = "nspanel-wake-controller"
        private const val NOTIFICATION_CHANNEL_NAME = "NSPanel Wake Controller"
        private const val NOTIFICATION_TITLE = "NSPanel Wake Controller"
    }

    private val workerThread = HandlerThread("NSPanelWakeController", android.os.Process.THREAD_PRIORITY_BACKGROUND)
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var workerHandler: Handler
    private lateinit var windowManager: WindowManager

    @Volatile
    private var touchMonitorRunning = false
    @Volatile
    private var touchMonitorProcess: Process? = null
    private var touchMonitorThread: Thread? = null

    private var controllerStarted = false
    private var displayState = DisplayState.ACTIVE
    private var wakeOverlay: View? = null
    private var lastAppliedDisplayOn: Boolean? = null
    private var lastActivityElapsedMs = 0L
    private var lastTouchSignalElapsedMs = 0L
}
