Backlight Off Helper (Screensaver)

Overview
- Minimal Android app that turns the panel backlight fully off with root when launched, and restores it when closed. Use it as the Screensaver action in Fully Kiosk (Start Other App) to keep the device awake while the display is truly off.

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
- On first run the app will request root (Magisk/SuperSU). Grant it.

Fully Kiosk Configuration
- Do NOT use Device Admin "screen off" in Fully (it forces sleep).
- Settings → Screensaver → Start Screensaver after Idle Timeout = ON
- Screensaver Action = Start Other App
- Pick: Backlight Off Helper (OffActivity)
- Any touch exits the helper and Fully regains focus.

Behavior
- On start: tries to write `4` or `1` to `/sys/class/backlight/*/bl_power`, falling back to `brightness=0` if needed. Also supports framebuffer blank `/sys/class/graphics/fb0/blank`.
- While active: reactively monitors display state (DisplayManager + ACTION_SCREEN_ON) and re-applies backlight-off if the system turns the screen on without user touch. Lightweight throttling prevents spamming `su`.
- On exit: restores `bl_power=0` or previous `brightness` value.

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
