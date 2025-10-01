#!/usr/bin/env bash
set -euo pipefail

IMAGE="nspanel-patcher"
JAR="services.jar"
VDEX="vdex"
OUT="out"

usage() {
  cat <<USAGE
Patch Android framework services.jar inside Docker.

Options:
  --image <name>   Docker image to use (default: nspanel-patcher)
  --jar <path>     Path to services.jar on host (default: services.jar)
  --vdex <path>    Path to vdex file or directory on host (default: vdex)
  --out <dir>      Output working dir (default: out)
  -h, --help       Show help

Examples:
  scripts/patch-services-docker.sh --jar services.jar --out out
  scripts/patch-services-docker.sh --jar services.jar.orig --vdex vdex/services.vdex --out out
USAGE
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --image) IMAGE=${2:-}; shift 2;;
    --jar)   JAR=${2:-}; shift 2;;
    --vdex)  VDEX=${2:-}; shift 2;;
    --out)   OUT=${2:-}; shift 2;;
    -h|--help) usage; exit 0;;
    *) echo "Unknown arg: $1" >&2; usage; exit 2;;
  esac
done

if [[ ! -f "$JAR" ]]; then
  echo "[!] Jar not found: $JAR" >&2
  exit 3
fi

vdex_arg=""
if [[ -e "$VDEX" ]]; then
  vdex_arg=(--vdex "$VDEX")
fi

echo "[i] Using image: $IMAGE"
echo "[i] Jar: $JAR"
if [[ -n "${vdex_arg[*]:-}" ]]; then echo "[i] Vdex: $VDEX"; else echo "[i] Vdex: (none)"; fi
echo "[i] Out: $OUT"

docker run --rm -v "$PWD:/workspace" "$IMAGE" bash -lc \
  "set -euo pipefail; \
   ./patcher/nspanel-patcher.sh prep --jar '$JAR' ${vdex_arg:+${vdex_arg[@]@Q}} -o '$OUT'; \
   ./patcher/patch-power.sh --out '$OUT'; \
   ./patcher/nspanel-patcher.sh build --jar '$JAR' -o '$OUT'"

echo "[✓] Patched jar: $OUT/$(basename "$JAR").patched.jar"

