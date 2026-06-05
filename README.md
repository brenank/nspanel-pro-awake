# NSPanel Pro Awake

Keep a Sonoff NSPanel Pro awake while the LCD/backlight stays off so Fully Kiosk dashboards and other Android services keep running on Android 8.1.

## Table of Contents

- [Overview](#overview)
- [Requirements](#requirements)
- [Quick Start](#quick-start)
- [Framework Patch](#framework-patch)
- [Backlight Off Helper](#backlight-off-helper)
- [Verification](#verification)
- [Development Notes](#development-notes)
- [Troubleshooting](#troubleshooting)
- [License](#license)

## Overview

This repository bundles two pieces that work together to keep the NSPanel Pro awake while the screen is dark:

- **Android framework patch** (`services.jar`) that disables HAL autosuspend and allows `PARTIAL_WAKE_LOCK`s to function with the display off.
- **Backlight Off Helper** Android app that blanks the LCD/backlight while leaving the device awake; it is designed to be launched from Fully Kiosk as a screensaver.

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

3. **Optionally build the screensaver APK**

   ```bash
   make screensaver
   ```

   The APK lands in `dist/screensaver-backlight-helper.apk`.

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

## Fully Display Sync Service (REST)

Fully Display Sync is a persistent Android foreground service that mirrors Fully Kiosk Browser’s internal screensaver state to the system backlight while keeping the panel awake.

### Build

```bash
make screensaver
```

The Docker-based build script (`screensaver/build-local.sh`) drops the APK and checksum in `dist/` and never touches host SDKs.

### Install

```bash
adb install -r dist/screensaver-backlight-helper.apk
```

Grant root access on first launch so the service can touch the target sysfs node when required.

### Configure Fully Kiosk

- Set a **Remote Admin Password** in Fully and enable its **Web Server** (local access, port `2323` by default).
- Turn on Fully’s internal **Screensaver** (black overlay) with the desired idle timeout.
- Keep Fully’s Device Admin “screen off” option disabled so the panel never enters deep sleep.

### Configure the service

- Launch the **Fully Display Sync** app (it is a tiny configuration UI) and enter the same remote admin password. The value is stored with `EncryptedSharedPreferences` in device-protected storage so it is available before user unlock.
- Optional: clear the password from the UI if you want to temporarily disable REST access monitoring.

### Tunable constants

- `BASE_URL`, `POLL_INTERVAL_MS`, `INACTIVE_POLL_INTERVAL_MS`, `DISPLAY_STATE_PATH`, the active night window, and the screensaver fragment hint live in `screensaver/app/src/main/java/dev/nspanel/backlightoff/FullyDisplaySyncService.kt`.
- By default the service writes `0`/`1` to `/sys/class/graphics/fb0/blank`. Adjust the path or values if your build watches a different file.

### Runtime behaviour

- From 9pm to 7am `America/Los_Angeles` time, polls `http://127.0.0.1:2323/?cmd=getDeviceInfo&password=...` roughly every 500 ms and parses the HTML response for **Active fragment** + **Screen status** rows.
- Outside that night window, skips Fully REST polling, keeps the display **on**, and rechecks the schedule roughly every 60 seconds.
- Treats any fragment containing `screensaver` (case-insensitive) as Fully’s internal screensaver overlay being active.
- When the screensaver is active it writes the “display off” value to the configured file; otherwise it writes the “display on” value.
- Runs as a sticky foreground service with a low-importance notification and auto-starts after boot or APK updates.
- On REST errors or JSON parse failures it forces the display **on** and keeps polling until Fully responds again.
- Ensures the display is turned **on** if the service is stopped.

## Verification

- Confirm the device stays awake: `adb shell dumpsys power | grep -i wakefulness` should report `Awake`.
- Ensure wake locks are functional: run your Fully Kiosk dashboard or automation for several minutes and check that the app stays responsive.
- Validate persistence: reboot after flashing the patched JAR and re-run the checks above.

## Development Notes

- `make patch` builds the Docker image (`nspanel-patcher`) on first run and executes `scripts/patch-services-docker.sh`.
- `make screensaver` runs `screensaver/build-local.sh`, which builds the APK inside Docker with the required Android SDK/NDK tooling.
- Advanced users can run `./patcher/nspanel-patcher.sh prep` to extract smali, hand-edit the code in `out/smali*`, then run `./patcher/nspanel-patcher.sh build` to rebuild without Docker.
- `make clean` removes build artifacts (`out/`, `dist/`, pulled jars, and logs).

## Troubleshooting

- **`Jar not found`**: double-check the pull path and ensure `services.jar` exists in the working directory before running the patch.
- **`vdexExtractor` errors**: supply the correct `VDEX` file or directory; the script automatically handles common naming but requires at least one `.vdex` file.
- **`qemu-x86_64: Could not open '/lib64/ld-linux-x86-64.so.2'`**: run the provided build script (it installs the necessary binfmt entry) or manually install the amd64 binfmt handler: `docker run --privileged --rm tonistiigi/binfmt --install amd64`.
- **Display stays on**: verify the Fully REST API responds, confirm the stored password matches Fully’s remote admin password, and ensure the service has root access to write the target node.

## License

Released under the [MIT License](./LICENSE).
