#!/usr/bin/env bash
# Copy the app's persistent event log off the TV (debug builds only: uses run-as).
# Usage: scripts/pull-events.sh <adb-serial e.g. 10.0.0.5:37123> [out-dir]
set -euo pipefail

serial="${1:?usage: $0 <adb-serial> [out-dir]}"
out="${2:-probe-out/events-$(date +%Y%m%d-%H%M%S)}"
pkg=io.github.nbrideau.earcvolume
dir=/data/user_de/0/$pkg/files

mkdir -p "$out"
for f in events.1.log events.log; do
  # exec-out doesn't return the remote exit status, so check for the file first.
  if adb -s "$serial" shell run-as "$pkg" ls "$dir/$f" >/dev/null 2>&1; then
    adb -s "$serial" exec-out run-as "$pkg" cat "$dir/$f" > "$out/$f"
  fi
done
cat "$out"/events.1.log "$out"/events.log 2>/dev/null > "$out/all.log" || true
echo "Wrote $out ($(wc -l < "$out/all.log") lines)"
