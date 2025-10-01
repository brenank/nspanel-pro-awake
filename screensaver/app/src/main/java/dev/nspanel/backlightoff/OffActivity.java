package dev.nspanel.backlightoff;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.Display;
import android.view.MotionEvent;
import android.view.WindowManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;

public class OffActivity extends Activity {
    private static final String TAG = "BacklightOff";
    private static final long REAPPLY_MIN_INTERVAL_MS = 750; // throttle rapid writes
    private static final String SYS_BACKLIGHT_DIR = "/sys/class/backlight";
    private static final String SYS_FB0_BLANK = "/sys/class/graphics/fb0/blank";

    private boolean usedBlPower = false;
    private String blPowerPath = null;
    private String brightnessPath = null;
    private String actualBrightnessPath = null;
    private String savedBrightness = null;
    private String maxBrightnessPath = null;

    private long lastApplyMs = 0L;
    private DisplayManager displayManager;
    private boolean monitorsRegistered = false;
    private boolean screenReceiverRegistered = false;

    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int displayId) { /* no-op */ }
        @Override public void onDisplayRemoved(int displayId) { /* no-op */ }
        @Override public void onDisplayChanged(int displayId) {
            if (displayManager == null) return;
            Display d = displayManager.getDisplay(displayId);
            if (d == null) return;
            if (displayId == Display.DEFAULT_DISPLAY) {
                int state = d.getState();
                if (shouldReapplyForState(state)) {
                    maybeReapplyBacklightOff("displayChanged state=" + state);
                }
            }
        }
    };

    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String action = intent.getAction();
            if (Intent.ACTION_SCREEN_ON.equals(action)) {
                maybeReapplyBacklightOff("ACTION_SCREEN_ON");
            }
        }
    };

    @Override protected void onCreate(Bundle s) {
        super.onCreate(s);
        // Immediately render a black screen
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().getDecorView().setBackgroundColor(0xFF000000);
        displayManager = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
        discoverNodes();
    }

    @Override protected void onStart() {
        super.onStart();
        turnBacklightOff();
        registerMonitors();
    }

    @Override protected void onStop() {
        unregisterMonitors();
        restoreBacklight();
        super.onStop();
    }

    @Override protected void onDestroy() { restoreBacklight(); super.onDestroy(); }

    @Override public boolean dispatchTouchEvent(MotionEvent ev) {
        // Any touch exits this helper
        Log.d(TAG, "User touch detected, finishing");
        finish();
        return true;
    }

    private void registerMonitors() {
        if (monitorsRegistered) return;
        try {
            if (displayManager != null) {
                displayManager.registerDisplayListener(displayListener, null);
                monitorsRegistered = true;
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed to register DisplayListener", t);
        }
        try {
            IntentFilter f = new IntentFilter();
            f.addAction(Intent.ACTION_SCREEN_ON);
            registerReceiver(screenReceiver, f);
            screenReceiverRegistered = true;
        } catch (Throwable t) {
            Log.w(TAG, "Failed to register screen receiver", t);
        }
    }

    private void unregisterMonitors() {
        if (screenReceiverRegistered) {
            try { unregisterReceiver(screenReceiver); } catch (Throwable ignored) { }
            screenReceiverRegistered = false;
        }
        if (displayManager != null && monitorsRegistered) {
            try { displayManager.unregisterDisplayListener(displayListener); } catch (Throwable ignored) { }
            monitorsRegistered = false;
        }
    }

    private void discoverNodes() {
        File dir = new File(SYS_BACKLIGHT_DIR);
        if (dir.isDirectory()) {
            File[] list = dir.listFiles();
            if (list != null) {
                File target = null;
                // Prefer explicit "backlight" node name if present
                for (File f : list) if (f.isDirectory() && "backlight".equals(f.getName())) { target = f; break; }
                if (target == null) for (File f : list) if (f.isDirectory()) { target = f; break; }
                if (target != null) {
                    File blp = new File(target, "bl_power");
                    File br  = new File(target, "brightness");
                    File act = new File(target, "actual_brightness");
                    File max = new File(target, "max_brightness");
                    if (blp.exists()) blPowerPath = blp.getAbsolutePath();
                    if (br.exists())  brightnessPath = br.getAbsolutePath();
                    if (act.exists()) actualBrightnessPath = act.getAbsolutePath();
                    if (max.exists()) maxBrightnessPath = max.getAbsolutePath();
                }
            }
        }
        // Fallback to framebuffer blank if backlight interface is different
        if (blPowerPath == null && new File(SYS_FB0_BLANK).exists()) {
            blPowerPath = SYS_FB0_BLANK; // 1(blank)/0(unblank) on many kernels
        }
        Log.d(TAG, "Discovered nodes: blPowerPath=" + blPowerPath + 
                ", brightnessPath=" + brightnessPath + 
                ", actualBrightnessPath=" + actualBrightnessPath +
                ", maxBrightnessPath=" + maxBrightnessPath);
    }

    private void maybeReapplyBacklightOff(String reason) {
        if (isFinishing() || isDestroyed()) return;
        long now = SystemClock.uptimeMillis();
        if (now - lastApplyMs < REAPPLY_MIN_INTERVAL_MS) {
            Log.d(TAG, "Skip reapply (throttled) reason=" + reason);
            return;
        }
        Log.d(TAG, "Re-applying backlight OFF due to: " + reason);
        boolean ok = turnBacklightOff();
        if (!ok) Log.w(TAG, "Re-apply failed; will rely on fallback or next event");
    }

    private boolean turnBacklightOff() {
        boolean applied = false;
        // Prefer sysfs power control first.
        if (blPowerPath != null) {
            String nodeName = new File(blPowerPath).getName();
            if ("bl_power".equals(nodeName)) {
                // Try 4 (deep off) then 1 (off)
                if (writeRoot("echo 4 > " + blPowerPath) || writeRoot("echo 1 > " + blPowerPath)) {
                    Log.d(TAG, "Applied backlight off via bl_power at " + blPowerPath);
                    usedBlPower = true;
                    applied = true;
                } else {
                    Log.w(TAG, "Failed to write to bl_power at " + blPowerPath);
                }
            } else if ("blank".equals(nodeName)) {
                if (writeRoot("echo 1 > " + blPowerPath)) {
                    Log.d(TAG, "Applied framebuffer blank=1 at " + blPowerPath);
                    usedBlPower = true;
                    applied = true;
                } else {
                    Log.w(TAG, "Failed to write framebuffer blank at " + blPowerPath);
                }
            } else {
                Log.w(TAG, "Unknown power node '" + nodeName + "' at " + blPowerPath + ", will try brightness fallback");
            }
        }
        // Fallback: set brightness to 0 (save current first)
        if (!applied && brightnessPath != null) {
            savedBrightness = readFile(actualBrightnessPath != null ? actualBrightnessPath : brightnessPath);
            if ((savedBrightness == null || savedBrightness.isEmpty()) && maxBrightnessPath != null) {
                savedBrightness = readFile(maxBrightnessPath);
            }
            if (writeRoot("echo 0 > " + brightnessPath)) {
                Log.d(TAG, "Applied brightness=0 to " + brightnessPath + ", savedPrev=" + savedBrightness);
                applied = true;
            } else {
                Log.w(TAG, "Failed to write brightness=0 to " + brightnessPath);
            }
        }
        if (applied) lastApplyMs = SystemClock.uptimeMillis();
        return applied;
    }

    private void restoreBacklight() {
        if (usedBlPower && blPowerPath != null) {
            if (writeRoot("echo 0 > " + blPowerPath)) {
                Log.d(TAG, "Restored power node to 0 at " + blPowerPath);
            } else {
                Log.w(TAG, "Failed to restore power node (0) at " + blPowerPath);
            }
            usedBlPower = false;
        } else if (brightnessPath != null && savedBrightness != null && !savedBrightness.isEmpty()) {
            if (writeRoot("echo " + savedBrightness.trim() + " > " + brightnessPath)) {
                Log.d(TAG, "Restored brightness=" + savedBrightness.trim() + " to " + brightnessPath);
            } else {
                Log.w(TAG, "Failed to restore brightness to " + brightnessPath);
            }
            savedBrightness = null;
        }
    }

    private boolean shouldReapplyForState(int state) {
        return state == Display.STATE_ON ||
               state == Display.STATE_DOZE ||
               state == Display.STATE_DOZE_SUSPEND;
    }

    private String readFile(String path) {
        try {
            File f = new File(path);
            if (!f.canRead()) return null;
            try (BufferedReader br = new BufferedReader(new FileReader(f))) {
                String line = br.readLine();
                return line != null ? line.trim() : null;
            }
        } catch (Exception ignored) { }
        return null;
    }

    private boolean writeRoot(String cmd) {
        try {
            Process p = new ProcessBuilder("su", "-c", cmd).start();
            int code = p.waitFor();
            if (code != 0) Log.w(TAG, "su command failed (" + code + "): " + cmd);
            return code == 0;
        } catch (Exception e) {
            Log.w(TAG, "su command exception for: " + cmd, e);
            return false;
        }
    }
}
