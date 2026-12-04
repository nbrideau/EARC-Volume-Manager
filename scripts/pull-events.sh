#!/usr/bin/env bash
# Copy the app's persistent event log off the TV.
# Debug builds: the raw files via run-as. Release builds (no run-as): the log as printed by
# the guard service's dumpsys, which needs the service running.
# Usage: scripts/pull-events.sh <adb-serial e.g. 10.0.0.5:37123> [out-dir]
set -euo pipefail

serial="${1:?usage: $0 <adb-serial> [out-dir]}"
out="${2:-probe-out/events-$(date +%Y%m%d-%H%M%S)}"
pkg=io.github.nbrideau.earcvolume
dir=/data/user_de/0/$pkg/files

if [ "$(adb -s "$serial" get-state 2>/dev/null)" != device ]; then
  echo "$serial is not connected (adb devices; on a TV, wireless debugging may be off after a reboot)" >&2
  exit 1
fi

mkdir -p "$out"
if adb -s "$serial" shell run-as "$pkg" true >/dev/null 2>&1; then
  for f in events.1.log events.log; do
    # exec-out doesn't return the remote exit status, so check for the file first.
    if adb -s "$serial" shell run-as "$pkg" ls "$dir/$f" >/dev/null 2>&1; then
      adb -s "$serial" exec-out run-as "$pkg" cat "$dir/$f" > "$out/$f"
    fi
  done
  cat "$out"/events.1.log "$out"/events.log 2>/dev/null > "$out/all.log" || true
else
  echo "run-as not available (release build); reading through dumpsys" >&2
  # dumpsys indents service output; drop everything up to the log marker.
  adb -s "$serial" exec-out dumpsys activity service "$pkg/.VolumeGuardService" events \
    | sed -e 's/^    //' | sed -n '/^--- event log ---$/,$p' | tail -n +2 > "$out/all.log"
fi
echo "Wrote $out ($(wc -l < "$out/all.log") lines)"
