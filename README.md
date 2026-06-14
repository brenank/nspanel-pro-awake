# NSPanel Pro Awake

Keep a Sonoff NSPanel Pro awake while the LCD/backlight stays off so Fully Kiosk dashboards and other Android services keep running on Android 8.1.

## Table of Contents

- [Overview](#overview)
- [Requirements](#requirements)
- [Quick Start](#quick-start)
- [Framework Patch](#framework-patch)
- [NSPanel Wake Controller](#nspanel-wake-controller)
- [Verification](#verification)
- [Development Notes](#development-notes)
- [Troubleshooting](#troubleshooting)
- [License](#license)

## Overview

This repository bundles two pieces that work together to keep the NSPanel Pro awake while the screen is dark:

- **Android framework patch** (`services.jar`) that disables HAL autosuspend and allows `PARTIAL_WAKE_LOCK`s to function with the display off.
- **NSPanel Wake Controller** Android app that owns idle dim/off behavior while Fully Kiosk remains on the dashboard page.

Tested on Sonoff NSPanel Pro running the stock Android 8.1 build. Other Android 8.1 devices may work, but have not been validated.

⚠️ These steps modify system files on a rooted device. Take backups and proceed only if you are comfortable restoring your panel.

## Requirements

- Sonoff NSPanel Pro with root access and `adb` enabled.
- Host machine with Docker Desktop/Engine available to build artifacts.
- USB or network access to transfer files with `adb`.

Optional but recommended:

- `make` (or the ability to run the equivalent shell scripts manually).
- Sufficient free space for extracted framework files (~500 MB).

## Quick Start

1. **Pull the framework artifacts from the panel**

   ```bash
   adb root
   adb pull /system/framework/services.jar ./
   # If your build is odex/vdex-backed also grab the companion file
   adb pull /system/framework/oat/arm64/services.vdex ./vdex/
   # 32-bit builds use oat/arm/
   ```

2. **Patch the framework inside Docker**

   ```bash
   make patch JAR=services.jar OUT=out
   # Supply VDEX=vdex/services.vdex if you pulled a vdex file
   ```

   The patched JAR is emitted to `out/services.jar.patched.jar`.

3. **Optionally build the wake controller APK**

   ```bash
   make wake-controller
   ```

   The APK lands in `dist/nspanel-wake-controller.apk`.

4. **Smoke test before flashing** (details in [Framework Patch](#framework-patch)).

## Framework Patch

The patch modifies `PowerManagerService` so the device never enters deep sleep while the display is intentionally blanked.

### What it changes

- Forces HAL autosuspend off ahead of `nativeSetAutoSuspend(false)` so the device stays awake.
- Sets the `no_cached_wake_locks` constant to `false`, enabling `PARTIAL_WAKE_LOCK` usage with the screen off.

### Build and patch

If you prefer the script directly (without `make`):

```bash
bash scripts/patch-services-docker.sh \
  --image nspanel-patcher \
  --jar services.jar \
  --vdex vdex/services.vdex \
  --out out
```

This runs a Docker container that:

1. Extracts and disassembles the framework `dex` files.
2. Applies the smali patches under `patcher/`.
3. Reassembles a patched `services.jar` and stores it in `out/`.

### Test without flashing

Bind-mount the patched JAR so the original is untouched and the change reverts on reboot:

```bash
adb push out/services.jar.patched.jar /data/local/tmp/
adb shell su -c 'mount -o bind /data/local/tmp/services.jar.patched.jar /system/framework/services.jar'
adb shell su -c 'setprop ctl.restart zygote'
```

After the restart, confirm the panel reports `Awake` in `dumpsys power` (see [Verification](#verification)).

### Make it persistent

When you are satisfied with the behaviour:

```bash
adb shell su -c 'cp /system/framework/services.jar /system/framework/services.jar.bak'
adb shell su -c 'cp /data/local/tmp/services.jar.patched.jar /system/framework/services.jar'
adb shell su -c 'chmod 0644 /system/framework/services.jar && chown root:root /system/framework/services.jar'
adb reboot
```

Keep the backup `services.jar.bak` so you can revert if needed.

## NSPanel Wake Controller

NSPanel Wake Controller is a persistent Android foreground service that dims or blanks the panel after inactivity while keeping Fully Kiosk on the dashboard page. It does not use Fully’s screensaver or REST API; touch is detected through rooted `getevent`, and a transparent overlay consumes the first tap while the panel is dimmed or blanked.

### Build

```bash
make wake-controller
```

The Docker-based build script (`screensaver/build-local.sh`) drops the APK and checksum in `dist/` and never touches host SDKs.

### Install

```bash
adb install -r dist/nspanel-wake-controller.apk
```

Grant root access on first launch so the service can read input events and control brightness/display state.

### Configure Fully Kiosk

- Disable Fully’s internal **Screensaver** so the dashboard page remains active and refreshed.
- Keep Fully showing the dashboard page at all times.
- Keep Fully’s Device Admin “screen off” option disabled so the panel never enters deep sleep.

### Configure the service

- Launch **NSPanel Wake Controller** from the app drawer.
- Grant overlay permission from the setup screen so the first touch while dimmed or blanked wakes only and does not press dashboard controls.
- Use the setup tests to confirm root, touchscreen detection, brightness control, and framebuffer blank/unblank.

### Tunable constants

- Idle timeouts, brightness values, the night window, and `DISPLAY_STATE_PATH` live in `screensaver/app/src/main/java/dev/nspanel/wakecontroller/WakeControllerService.kt`.
- By default the service writes `0`/`1` to `/sys/class/graphics/fb0/blank`, dims with `settings put system screen_brightness 8`, and restores automatic brightness with `settings put system screen_brightness_mode 1`.

### Runtime behaviour

- From 7am to 9pm `America/Los_Angeles` time, dims after 60 seconds of no touch input.
- From 9pm to 7am, blanks the framebuffer after 30 seconds of no touch input.
- While dimmed or blanked, a transparent overlay consumes the first tap, wakes the panel, restores automatic brightness, and then removes itself so the next tap reaches Fully.
- Touch input is detected with rooted `getevent` monitoring of touchscreen devices.
- Runs as a sticky foreground service with a low-importance notification and auto-starts after boot or APK updates.
- Ensures the display is turned **on** and automatic brightness is restored if the service is stopped.

## Verification

- Confirm the device stays awake: `adb shell dumpsys power | grep -i wakefulness` should report `Awake`.
- Ensure the dashboard remains live: keep a visible timestamp or frequently changing tile on the page, let the controller dim or blank, then wake it and confirm the timestamp advanced.
- Confirm first-tap behavior: while dimmed or blanked, the first tap should wake only; the second tap should interact with Fully.
- Validate persistence: reboot after flashing the patched JAR and re-run the checks above.

## Development Notes

- `make patch` builds the Docker image (`nspanel-patcher`) on first run and executes `scripts/patch-services-docker.sh`.
- `make wake-controller` runs `screensaver/build-local.sh`, which builds the wake controller APK inside Docker with the required Android SDK/NDK tooling. `make screensaver` remains as a compatibility alias.
- Advanced users can run `./patcher/nspanel-patcher.sh prep` to extract smali, hand-edit the code in `out/smali*`, then run `./patcher/nspanel-patcher.sh build` to rebuild without Docker.
- `make clean` removes build artifacts (`out/`, `dist/`, pulled jars, and logs).

## Troubleshooting

- **`Jar not found`**: double-check the pull path and ensure `services.jar` exists in the working directory before running the patch.
- **`vdexExtractor` errors**: supply the correct `VDEX` file or directory; the script automatically handles common naming but requires at least one `.vdex` file.
- **`qemu-x86_64: Could not open '/lib64/ld-linux-x86-64.so.2'`**: run the provided build script (it installs the necessary binfmt entry) or manually install the amd64 binfmt handler: `docker run --privileged --rm tonistiigi/binfmt --install amd64`.
- **Display stays on**: open the setup screen and verify root access, touch input detection, and the brightness/blank tests.
- **First tap reaches Fully**: grant overlay permission to **NSPanel Wake Controller** and confirm the service is running.
- **Touch does not wake from blank**: use the setup screen to verify touchscreen detection; if no device is found, run `adb shell su -c 'getevent -pl'` and confirm the panel exposes multitouch input events.

## License

Released under the [MIT License](./LICENSE).
