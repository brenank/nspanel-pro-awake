NSPanel Wake Controller

Overview
- Foreground service that keeps Fully Kiosk on the dashboard while this helper owns idle dim/off behavior.
- Detects touch with rooted `getevent`, uses a transparent overlay to consume the first wake tap, and controls brightness/display state through root commands.
- Android package: `dev.nspanel.wakecontroller`
- App label: `NSPanel Wake Controller`

Quick Build (recommended, Docker-only)
- `bash wake-controller/build-local.sh`
- Produces `dist/nspanel-wake-controller.apk` and `dist/nspanel-wake-controller.apk.sha256`.
- Keeps the host clean. Requires Docker; no brew or host SDKs needed. The script ensures binfmt for amd64 and builds everything inside the container.

Manual Build via Docker
- Build image + APK:
  - `docker build -t wake-controller-builder wake-controller`
- Extract APK into `dist/`:
  - `mkdir -p dist`
  - `cid=$(docker create wake-controller-builder)`
  - `docker cp "$cid":/out/nspanel-wake-controller.apk dist/nspanel-wake-controller.apk`
  - `docker rm -f "$cid"`

Install
- `adb install -r dist/nspanel-wake-controller.apk`
- This package installs alongside the old `dev.nspanel.backlightoff` helper. Uninstall or disable the old helper when switching to this controller.
- On first launch, grant root access and overlay permission from the setup screen.

Fully Kiosk Configuration
- Disable Fully’s internal screensaver.
- Leave Fully showing the dashboard page at all times.
- Leave Device Admin “screen off” disabled so the panel never enters deep sleep.

Service Configuration
- Launch **NSPanel Wake Controller** from the launcher.
- Tap **Grant overlay permission** and allow drawing over other apps.
- Use **Refresh status** to verify root access and touchscreen detection.
- Use the test buttons to verify daytime dim, auto brightness restore, night blank, and display unblank.

Behavior
- From 7am to 9pm `America/Los_Angeles` time, dims after 60 seconds of no touch input.
- From 9pm to 7am, blanks `/sys/class/graphics/fb0/blank` after 30 seconds of no touch input.
- While dimmed or blanked, a transparent overlay consumes the first tap, wakes the panel, restores automatic brightness, and removes itself.
- Once awake, the overlay is gone and the next tap reaches Fully Kiosk normally.
- Runs as a sticky foreground service with a low-importance notification and auto-starts after boot or package updates.
- Forces the LCD on and restores automatic brightness when the service shuts down.

Tunable constants
- Idle timeouts, brightness values, the night window, and `DISPLAY_STATE_PATH` are defined in `wake-controller/app/src/main/java/dev/nspanel/wakecontroller/WakeControllerService.kt`.
- Adjust these constants before building if your platform uses different brightness behavior or backlight controls.

Build Details
- Toolchain inside Docker: Android SDK Platform 27, Build-Tools 27.0.3 (AGP 7.4.2), Java 17.
- The Docker image includes amd64 runtime libraries so AGP’s x86_64 `aapt2` runs under qemu on Apple Silicon hosts. No host-side installs required.

Apple Silicon (M1/M2)
- If you use the script above, it will install binfmt for amd64 in Docker’s VM automatically (privileged, one-time).
- Manual equivalent, if preferred:
  - `docker run --privileged --rm tonistiigi/binfmt --install amd64`
  - `docker build -t wake-controller-builder wake-controller`
  - `cid=$(docker create wake-controller-builder)`
  - `docker cp "$cid":/out/nspanel-wake-controller.apk dist/nspanel-wake-controller.apk`
  - `docker rm -f "$cid"`

Troubleshooting
- If you see `qemu-x86_64: Could not open '/lib64/ld-linux-x86-64.so.2'`: ensure binfmt is installed (script handles this) and use the updated Dockerfile in this repo which provides amd64 runtime libs inside the container.
- If the first tap reaches Fully while dimmed or blanked: grant overlay permission and confirm the foreground service is running.
- If touch does not wake the panel: use **Refresh status** or `adb shell su -c 'getevent -pl'` to confirm the touchscreen exposes multitouch events.
- `docker buildx` is not required; the legacy builder works fine for this project.
