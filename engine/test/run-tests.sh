#!/bin/bash
# Runs real 32-bit and 64-bit Windows programs through the built engine pack.
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
pack="$here/../out/pack"
rootfs="$pack/rootfs"
results="$here/../out/results"
work=$(mktemp -d)
mkdir -p "$results" "$work/sdcard" "$work/prefix" "$work/nova" "$work/tmp"

x86_64-w64-mingw32-gcc -O2 -municode -mwindows -o "$work/sdcard/nova64.exe" "$here/nova_window.c" -lgdi32 2>/dev/null \
  || x86_64-w64-mingw32-gcc -O2 -mwindows -o "$work/sdcard/nova64.exe" "$here/nova_window.c" -lgdi32
i686-w64-mingw32-gcc -O2 -mwindows -o "$work/sdcard/nova32.exe" "$here/nova_window.c" -lgdi32
cp "$work/sdcard/"*.exe "$results/"

mounted=()
cleanup() {
  for m in "${mounted[@]}"; do umount -l "$m" 2>/dev/null || true; done
}
trap cleanup EXIT
bind() { mount --bind "$1" "$2"; mounted=("$2" "${mounted[@]}"); }
mount -t proc proc "$rootfs/proc"; mounted=("$rootfs/proc")
bind /dev "$rootfs/dev"
bind "$work/tmp" "$rootfs/tmp"
bind "$work/sdcard" "$rootfs/sdcard"
bind "$work/nova" "$rootfs/nova"
cp -a "$pack/prefix-template/." "$work/prefix/"
bind "$work/prefix" "$rootfs/prefix"

run() {
  local bits=$1 label=$2 display=$3
  rm -f "$work/prefix/drive_c/nova-test.txt"
  local started=$(date +%s%3N)
  chroot "$rootfs" /usr/bin/env -i WINEPREFIX=/prefix NOVA_DISPLAY="$display" NOVA_SIZE=1280x720 \
    NOVA_SOCKET=/nova/test.sock NOVA_MODE=exe NOVA_TARGET="D:\\nova$bits.exe" \
    BOX64_DYNACACHE=1 BOX64_DYNACACHE_FOLDER=/nova/dynacache \
    /opt/nova/nova-session > "$results/$label.log" 2>&1 &
  local session=$!
  mkdir -p "$work/nova/dynacache"
  if ! python3 "$here/rfb_probe.py" "$work/nova/test.sock" "$results/$label.png" 240; then
    tail -60 "$results/$label.log"
    return 1
  fi
  echo "$label: $(( $(date +%s%3N) - started )) ms to a painted window (includes probe input delay)" | tee -a "$results/timings.txt"
  local code=0
  timeout 60 tail --pid="$session" -f /dev/null || { echo "$label did not exit"; return 1; }
  wait "$session" || code=$?
  cat "$work/prefix/drive_c/nova-test.txt"
  grep -q "painted $bits-bit" "$work/prefix/drive_c/nova-test.txt"
  grep -q "clicked $bits-bit" "$work/prefix/drive_c/nova-test.txt"
  grep -q "closed $bits-bit" "$work/prefix/drive_c/nova-test.txt"
  echo "$label passed (exit $code)"
}

run 64 x64-cold 21
run 64 x64-warm 22
run 32 x86-cold 23
run 32 x86-warm 24
du -sh "$work/nova/dynacache" | tee -a "$results/timings.txt"
