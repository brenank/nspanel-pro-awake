Fully Display Sync Service

Overview
- Foreground service that keeps the NSPanel Pro display in sync with Fully Kiosk Browser’s internal screensaver while the device stays awake. It polls Fully’s REST API and mirrors the state to a sysfs node that your patched framework already watches.

Quick Build (recommended, Docker-only)
- `bash screensaver/build-local.sh`
- Produces `dist/screensaver-backlight-helper.apk` and `dist/screensaver-backlight-helper.apk.sha256`.
- Keeps the host clean. Requires Docker; no brew or host SDKs needed. The script ensures binfmt for amd64 and builds everything inside the container.

Manual Build via Docker
- Build image + APK:
  - `docker build -t screensaver-builder screensaver`
- Extract APK into `dist/`:
  - `mkdir -p dist`
  - `cid=$(docker create screensaver-builder)`
  - `docker cp "$cid":/out/screensaver-backlight-helper.apk dist/screensaver-backlight-helper.apk`
  - `docker rm -f "$cid"`

Install
- `adb install -r dist/screensaver-backlight-helper.apk`
- On first run the service requests root (Magisk/SuperSU). Grant it so it can touch the configured node.

Fully Kiosk Configuration
- Enable Fully’s local web server / REST API and set a remote admin password.
- Turn on Fully’s internal screensaver (black overlay) with your desired idle timeout.
- Leave Device Admin “screen off” disabled so the panel never enters deep sleep.

Service Configuration
- Launch the **Fully Display Sync** app from the launcher. Enter the same remote admin password; it is stored encrypted in device-protected storage so the service can run before the device is unlocked.
- Use the **Clear** button in the app to remove the stored password and keep the display forced on, if needed.

Behavior
- From 9pm to 7am `America/Los_Angeles` time, polls `http://127.0.0.1:2323/?cmd=getDeviceInfo&password=...` roughly every 500 ms and parses the HTML for the **Active fragment** and **Screen status** rows.
- Outside that night window, skips Fully REST polling, keeps the display on, and rechecks the schedule roughly every 60 seconds.
- Treats any fragment containing `screensaver` (case-insensitive) as Fully’s overlay being active.
- Writes `0` or `1` to `/sys/class/graphics/fb0/blank` (configurable via `DISPLAY_STATE_PATH`) to turn the LCD on/off. Falls back to `su` if direct writes fail.
- Runs as a sticky foreground service with a low-importance notification and auto-starts after boot or package updates.
- Forces the LCD on when the REST endpoint fails or the service shuts down.

Tunable constants
- `BASE_URL`, `POLL_INTERVAL_MS`, `INACTIVE_POLL_INTERVAL_MS`, `DISPLAY_STATE_PATH`, the active night window, and the fragment hint string are defined in `screensaver/app/src/main/java/dev/nspanel/backlightoff/FullyDisplaySyncService.kt`.
- Adjust these constants before building if your platform uses different endpoints or backlight controls.

Build Details
- Toolchain inside Docker: Android SDK Platform 27, Build-Tools 27.0.3 (AGP 7.4.2), Java 17.
- The Docker image includes amd64 runtime libraries so AGP’s x86_64 `aapt2` runs under qemu on Apple Silicon hosts. No host-side installs required.

Apple Silicon (M1/M2)
- If you use the script above, it will install binfmt for amd64 in Docker’s VM automatically (privileged, one-time).
- Manual equivalent, if preferred:
  - `docker run --privileged --rm tonistiigi/binfmt --install amd64`
  - `docker build -t screensaver-builder screensaver`
  - `cid=$(docker create screensaver-builder)`
  - `docker cp "$cid":/out/screensaver-backlight-helper.apk dist/screensaver-backlight-helper.apk`
  - `docker rm -f "$cid"`

Troubleshooting
- If you see `qemu-x86_64: Could not open '/lib64/ld-linux-x86-64.so.2'`: ensure binfmt is installed (script handles this) and use the updated Dockerfile in this repo which provides amd64 runtime libs inside the container.
- `docker buildx` is not required; the legacy builder works fine for this project.
