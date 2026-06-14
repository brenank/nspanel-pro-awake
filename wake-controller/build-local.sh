#!/usr/bin/env bash
set -euo pipefail

# Local builder for the NSPanel Wake Controller APK that keeps your host clean.
# - Ensures QEMU binfmt is set up for amd64 (needed on Apple Silicon)
# - Builds the Docker image (amd64) and extracts the APK into ./dist

here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/.." && pwd)
dist_dir="$root/dist"
image_tag="wake-controller-builder"

echo "[i] Ensuring binfmt for amd64 is installed (requires Docker with privileged run)"
docker run --privileged --rm tonistiigi/binfmt --install amd64 >/dev/null 2>&1 || true

echo "[i] Building Docker image ($image_tag) for amd64..."
docker build -t "$image_tag" "$here"

echo "[i] Extracting APK to $dist_dir"
cid=$(docker create "$image_tag")
mkdir -p "$dist_dir"
docker cp "$cid":/out/nspanel-wake-controller.apk "$dist_dir/nspanel-wake-controller.apk"
docker rm -f "$cid" >/dev/null
sha256sum "$dist_dir/nspanel-wake-controller.apk" | awk '{print $1}' > "$dist_dir/nspanel-wake-controller.apk.sha256" 2>/dev/null || \
  shasum -a 256 "$dist_dir/nspanel-wake-controller.apk" | awk '{print $1}' > "$dist_dir/nspanel-wake-controller.apk.sha256"

echo "[✓] Built: $dist_dir/nspanel-wake-controller.apk"
echo "[i] Install with: adb install -r $dist_dir/nspanel-wake-controller.apk"
