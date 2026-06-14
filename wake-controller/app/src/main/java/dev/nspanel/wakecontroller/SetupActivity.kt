package dev.nspanel.wakecontroller

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.TextView
import android.widget.Toast

class SetupActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_setup)

        statusText = findViewById(R.id.status_text)

        findViewById<Button>(R.id.overlay_button).setOnClickListener { openOverlaySettings() }
        findViewById<Button>(R.id.refresh_button).setOnClickListener { refreshStatus() }
        findViewById<Button>(R.id.dim_button).setOnClickListener { runBrightnessDimTest() }
        findViewById<Button>(R.id.wake_button).setOnClickListener { runBrightnessWakeTest() }
        findViewById<Button>(R.id.blank_button).setOnClickListener { runBlankTest() }
        findViewById<Button>(R.id.unblank_button).setOnClickListener { runUnblankTest() }

        startOrRefreshService()
        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun startOrRefreshService() {
        val intent = Intent(this, WakeControllerService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    private fun refreshStatus() {
        Thread {
            val overlayStatus = if (canDrawOverlay()) "granted" else "missing"
            val rootStatus = if (RootShell.isRootAvailable()) "available" else "missing"
            val touchDevices = TouchDeviceDetector.detect()
            val touchStatus = if (touchDevices.isEmpty()) {
                "no touchscreen device detected"
            } else {
                touchDevices.joinToString { "${it.name} (${it.path})" }
            }

            val message = listOf(
                "Service: start requested",
                "Overlay permission: $overlayStatus",
                "Root: $rootStatus",
                "Touch input: $touchStatus",
                "Day idle: dim after 60s",
                "Night idle: blank after 30s"
            ).joinToString("\n")

            runOnUiThread { statusText.text = message }
        }.start()
    }

    private fun openOverlaySettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            Toast.makeText(this, R.string.overlay_not_required, Toast.LENGTH_SHORT).show()
            return
        }

        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        startActivity(intent)
    }

    private fun runBrightnessDimTest() {
        runRootTest(
            command = "settings put system screen_brightness_mode 0; settings put system screen_brightness 8",
            successMessage = "Dim brightness command sent."
        )
    }

    private fun runBrightnessWakeTest() {
        runRootTest(
            command = "settings put system screen_brightness_mode 1",
            successMessage = "Auto brightness command sent."
        )
    }

    private fun runBlankTest() {
        runRootTest(
            command = "echo 1 > /sys/class/graphics/fb0/blank",
            successMessage = "Framebuffer blank command sent."
        )
    }

    private fun runUnblankTest() {
        runRootTest(
            command = "echo 0 > /sys/class/graphics/fb0/blank",
            successMessage = "Framebuffer unblank command sent."
        )
    }

    private fun runRootTest(command: String, successMessage: String) {
        Thread {
            val result = RootShell.run(command)
            val message = if (result.success) {
                successMessage
            } else {
                "Command failed (${result.exitCode}): ${result.output}"
            }
            runOnUiThread {
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                refreshStatus()
            }
        }.start()
    }

    private fun canDrawOverlay(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)
    }

    private lateinit var statusText: TextView
}
