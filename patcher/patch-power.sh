#!/usr/bin/env bash
set -euo pipefail

# Apply minimal, textual smali patches so we don't have to track all smali.
#
# Patches:
# 1) Force HAL autosuspend disabled before nativeSetAutoSuspend(Z)V invocation
#    in PowerManagerService.smali (prevents panel from going fully to sleep).
# 2) Flip default for "no_cached_wake_locks" to false in
#    PowerManagerService$Constants.smali.
#
# Usage:
#   ./patcher/patch-power.sh --out <prep_out_dir>
#     where <prep_out_dir> contains smali/ from the patcher prep step.

usage() {
  cat <<USAGE
Apply smali patches for PowerManagerService

Options:
  -o, --out <dir>    Path to patcher prep output (contains smali/)
  -h, --help         Show help

Example:
  ./patcher/nspanel-patcher.sh prep --jar services.jar --vdex vdex -o out
  ./patcher/patch-power.sh --out out
  ./patcher/nspanel-patcher.sh build --jar services.jar -o out
USAGE
}

OUT=""
while [[ $# -gt 0 ]]; do
  case "$1" in
    -o|--out) OUT=${2:-}; shift 2 || true ;;
    -h|--help) usage; exit 0 ;;
    *) echo "Unknown option: $1" >&2; usage; exit 1 ;;
  esac
done

[[ -n "$OUT" ]] || { echo "--out is required" >&2; exit 2; }
[[ -d "$OUT/smali" ]] || { echo "Not found: $OUT/smali" >&2; exit 2; }

PMS="$OUT/smali/com/android/server/power/PowerManagerService.smali"
CONS="$OUT/smali/com/android/server/power/PowerManagerService\$Constants.smali"

[[ -f "$PMS" ]] || { echo "File not found: $PMS" >&2; exit 3; }
[[ -f "$CONS" ]] || { echo "File not found: $CONS" >&2; exit 3; }

tmpfile() { mktemp "${TMPDIR:-/tmp}/pms.XXXXXX.smali"; }

patch_constants() {
  local in="$1"; local out="$2"; local changed=0; local state=0
  awk '
    BEGIN{changed=0; state=0}
    /const-string\/jumbo[ \t]+[vp][0-9]+,[ \t]+"no_cached_wake_locks"/{print; state=1; next}
    state==1 {
      if ($0 ~ /const\/4[ \t]+[vp][0-9]+,[ \t]+0x1/) { sub(/0x1/,"0x0"); changed=1; state=0; print; next }
      # keep looking until the boolean default appears
      print; next
    }
    { print }
    END{ if (!changed) exit 10 }
  ' "$in" > "$out" || return 10
  return 0
}

patch_autosuspend() {
  local in="$1"; local out="$2"; local added=0
  awk '
    BEGIN{prev=""; have_prev=0; added=0}
    {
      line=$0
      target="invoke-static {p1}, Lcom/android/server/power/PowerManagerService;->nativeSetAutoSuspend(Z)V"
      if (index(line, target) == 1 || $0 ~ /invoke-static \{p1\}, Lcom\/android\/server\/power\/PowerManagerService;->nativeSetAutoSuspend\(Z\)V/) {
        if (have_prev && prev ~ /^\s*const\/4\s+p1,\s+0x0\s*$/) {
          print prev
          print line
        } else {
          if (have_prev) print prev
          print "    const/4 p1, 0x0"
          print line
          added=1
        }
        have_prev=0; prev=""
      } else {
        if (have_prev) print prev
        prev=line; have_prev=1
      }
    }
    END{ if (have_prev) print prev; if (!added) exit 11 }
  ' "$in" > "$out" || return 11
  return 0
}

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

set -x
cp -f "$CONS" "$work/Constants.smali"
if patch_constants "$work/Constants.smali" "$work/Constants.smali.p"; then
  mv "$work/Constants.smali.p" "$CONS"
else
  echo "[!] Did not patch Constants (pattern not found)." >&2
  exit 10
fi

cp -f "$PMS" "$work/PMS.smali"
if patch_autosuspend "$work/PMS.smali" "$work/PMS.smali.p"; then
  mv "$work/PMS.smali.p" "$PMS"
else
  echo "[!] Did not patch PowerManagerService (pattern not found)." >&2
  exit 11
fi

echo "[+] Patched:"
echo " - $CONS (no_cached_wake_locks default -> false)"
echo " - $PMS  (force disable HAL autosuspend)"
