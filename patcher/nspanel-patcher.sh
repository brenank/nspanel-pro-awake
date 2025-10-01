#!/usr/bin/env bash
set -euo pipefail

usage() {
  cat <<'USAGE'
NSPanel services.jar helper

Commands:
  prep   - Extract DEX (from JAR or VDEX) and disassemble to smali
  build  - Assemble smali back to DEX and repack into a patched JAR

Usage:
  ./patcher/nspanel-patcher.sh prep  --jar <services.jar> [--vdex <vdex file|dir>] -o <outdir>
  ./patcher/nspanel-patcher.sh build --jar <services.jar> -o <outdir>

Notes:
  - Run 'prep' first, edit smali in <outdir>/smali*, then run 'build'.
  - If your services.jar is odex/vdex-backed, supply --vdex (file or directory).
  - Output JAR: <outdir>/<basename(services.jar)>.patched.jar
USAGE
}

log() { printf "[+] %s\n" "$*"; }
err() { printf "[!] %s\n" "$*" >&2; }
die() { err "$*"; exit 1; }

need_cmd() { command -v "$1" >/dev/null 2>&1 || die "Missing command: $1"; }

need_cmd unzip
need_cmd zip
need_cmd baksmali
need_cmd smali
need_cmd vdexExtractor

cmd=${1:-}
shift || true

JAR=""
VDEX=""
OUT=""

while [[ $# -gt 0 ]]; do
  case "$1" in
    --jar) JAR=${2:-}; shift 2 || true ;;
    --vdex) VDEX=${2:-}; shift 2 || true ;;
    -o|--out) OUT=${2:-}; shift 2 || true ;;
    -h|--help) usage; exit 0 ;;
    *) die "Unknown option: $1" ;;
  esac
done

[[ -z "$cmd" ]] && usage && exit 1

[[ -z "$JAR" ]] && die "--jar is required"
[[ -f "$JAR" ]] || die "Jar not found: $JAR"

[[ -z "$OUT" ]] && die "--out is required"
mkdir -p "$OUT"

basename_noext() { local f; f=$(basename -- "$1"); echo "${f%.jar}"; }

extract_dex_from_jar() {
  local jar=$1 outdex=$2
  mkdir -p "$outdex"
  if unzip -l "$jar" | grep -q 'classes\.dex'; then
    log "Found classes.dex in jar; extracting classes*.dex"
    unzip -o -j "$jar" 'classes*.dex' -d "$outdex" >/dev/null
    return 0
  fi
  return 1
}

extract_dex_from_vdex() {
  local vdex=$1 outdir=$2
  mkdir -p "$outdir"
  [[ -e "$vdex" ]] || die "VDEX path not found: $vdex"
  if [[ -d "$vdex" ]]; then
    # Try common names, else first *.vdex
    local candidate
    candidate=$(printf "%s\n" "$vdex"/services.vdex "$vdex"/*.vdex | head -n1)
    [[ -f "$candidate" ]] || die "No .vdex file found in: $vdex"
    vdex="$candidate"
  fi
  log "Running vdexExtractor on: $vdex"
  vdexExtractor -i "$vdex" -o "$outdir" -f >/dev/null || true
  if ! ls "$outdir"/classes*.dex "$outdir"/*_classes.dex >/dev/null 2>&1; then
    log "No dex produced; retrying with --ignore-crc-error"
    vdexExtractor -i "$vdex" -o "$outdir" -f --ignore-crc-error >/dev/null || true
  fi
}

disassemble_all() {
  local dexdir=$1 out=$2
  shopt -s nullglob
  local d files=()
  for d in "$dexdir"/classes*.dex; do files+=("$d"); done
  [[ ${#files[@]} -gt 0 ]] || die "No classes*.dex found to disassemble in $dexdir"

  local i=0
  for d in "${files[@]}"; do
    local idx=""; ((i++))
    if (( i > 1 )); then idx=$i; fi
    local smali_dir="$out/smali$idx"
    log "baksmali -> $smali_dir (from $(basename "$d"))"
    rm -rf "$smali_dir" && mkdir -p "$smali_dir"
    baksmali d "$d" -o "$smali_dir"
  done
}

assemble_all() {
  local smalibase=$1 outdex=$2
  mkdir -p "$outdex"
  local i=1
  while : ; do
    local idx=""; if (( i > 1 )); then idx=$i; fi
    local smali_dir="$smalibase/smali$idx"
    if [[ ! -d "$smali_dir" ]]; then
      if (( i == 1 )); then die "No smali directories found under $smalibase"; fi
      break
    fi
    local outfile="$outdex/classes"; if (( i > 1 )); then outfile+="$i"; fi; outfile+=".dex"
    log "smali <- $smali_dir -> $(basename "$outfile")"
    smali a "$smali_dir" -o "$outfile"
    ((i++))
  done
}

repack_jar() {
  local jar=$1 dexdir=$2 outjar=$3
  local tmpdir
  tmpdir=$(mktemp -d)

  log "Unpacking original jar"
  unzip -q "$jar" -d "$tmpdir"

  # Remove old signatures and dex files
  rm -rf "$tmpdir"/META-INF || true
  rm -f "$tmpdir"/classes*.dex || true

  # Copy new dex files
  cp -f "$dexdir"/classes*.dex "$tmpdir"/

  # Ensure out path is absolute so packing works from tmpdir
  local outabs
  outabs="$(cd "$(dirname "$outjar")" && pwd)/$(basename "$outjar")"
  ( cd "$tmpdir" && zip -qr "$outabs" . )

  rm -rf "$tmpdir"
}

case "$cmd" in
  prep)
    log "Prep: extracting DEX and disassembling"
    rm -rf "$OUT/dex" "$OUT/vdex" "$OUT/smali" "$OUT/smali2" "$OUT/smali3" "$OUT/build" "$OUT/jar"
    mkdir -p "$OUT"

    if extract_dex_from_jar "$JAR" "$OUT/dex"; then
      :
    else
      [[ -n "$VDEX" ]] || die "No classes.dex in jar; provide --vdex (file or dir)"
      extract_dex_from_vdex "$VDEX" "$OUT/vdex"
      # Support both classes*.dex and *_classes.dex output naming
      shopt -s nullglob
      produced=("$OUT/vdex"/classes*.dex "$OUT/vdex"/*_classes.dex)
      [[ ${#produced[@]} -gt 0 ]] || die "vdexExtractor produced no dex files"
      mkdir -p "$OUT/dex"
      for f in "${produced[@]}"; do
        # Normalize to classes.dex, classes2.dex, ...
        base=$(basename "$f")
        if [[ "$base" == *_classes.dex ]]; then
          # Strip suffix and map to classes.dex
          n=1
          [[ "$base" =~ services_classes\.dex ]] && n=1
          outname="classes.dex"
          [[ $n -gt 1 ]] && outname="classes${n}.dex"
          cp -f "$f" "$OUT/dex/$outname"
        else
          cp -f "$f" "$OUT/dex/"
        fi
      done
    fi

    disassemble_all "$OUT/dex" "$OUT"
    log "Done. Edit smali under: $OUT/smali*"
    ;;

  build)
    log "Build: assembling DEX and repacking JAR"
    rm -rf "$OUT/build" && mkdir -p "$OUT/build"
    assemble_all "$OUT" "$OUT/build"
    outjar="$OUT/$(basename_noext "$JAR").patched.jar"
    repack_jar "$JAR" "$OUT/build" "$outjar"
    log "Patched jar: $outjar"
    ;;

  *)
    usage; exit 1 ;;
esac
