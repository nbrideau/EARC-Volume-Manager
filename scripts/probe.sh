#!/usr/bin/env bash
# Read-only snapshot of a TV's audio / HDMI-CEC state for the test plan.
# Usage: scripts/probe.sh <adb-serial e.g. 10.0.0.5:37123> [label]
# Nothing here changes device state.
set -euo pipefail

serial="${1:?usage: $0 <adb-serial> [label]}"
label="${2:-snapshot}"
out="probe-out/${label}-$(date +%Y%m%d-%H%M%S)"
mkdir -p "$out"

sh() { adb -s "$serial" shell "$@"; }

echo "Writing to $out"
sh getprop                                   > "$out/getprop.txt"
sh pm list features                          > "$out/features.txt"
sh dumpsys audio                             > "$out/dumpsys-audio.txt"
sh dumpsys hdmi_control                      > "$out/dumpsys-hdmi_control.txt" 2>&1 || true
sh dumpsys media.audio_policy                > "$out/dumpsys-audio_policy.txt" 2>&1 || true
sh cmd hdmi_control help                     > "$out/cmd-hdmi_control-help.txt" 2>&1 || true
sh cmd media_session volume --stream 3 --get > "$out/stream-music-volume.txt" 2>&1 || true
for ns in system global secure; do
  sh settings list "$ns" | grep -iE 'volume|hdmi|cec|arc|audio|sound' \
                                             > "$out/settings-$ns.txt" || true
done

# Quick summary of the lines the test plan cares about.
{
  echo "== device";  grep -E 'ro.product.(brand|model|manufacturer)\]|ro.build.version.(release|sdk)\]' "$out/getprop.txt"
  echo "== TV?";     grep -E 'leanback|television' "$out/features.txt" || echo "NOT a TV (no leanback feature)"
  echo "== volume";  grep -nE 'mFullVolumeDevices|mFixedVolumeDevices|absolute volume devices|mHdmi|mUseFixedVolume' "$out/dumpsys-audio.txt"
  echo "== music";   sed -n '/- STREAM_MUSIC:/,/Volume Group/p' "$out/dumpsys-audio.txt"
  echo "== volume settings"; cat "$out/settings-system.txt"
} | tee "$out/SUMMARY.txt"
