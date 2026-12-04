#!/usr/bin/env bash
# Checks the public safety promises against a built release APK:
#   - no INTERNET permission (nothing leaves the TV)
#   - the debug-only ProbeReceiver isn't in it
# Usage: scripts/check-release.sh [apk]   (default: the release APK from ./gradlew assembleRelease)
set -euo pipefail

apk="${1:-$(ls app/build/outputs/apk/release/*.apk | head -1)}"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
aapt2="$(ls -d "$sdk"/build-tools/*/ | sort -V | tail -1)aapt2"

fail=0
perms="$("$aapt2" dump permissions "$apk")"
if grep -q "android.permission.INTERNET" <<<"$perms"; then
  echo "FAIL: INTERNET permission present"; fail=1
fi
if "$aapt2" dump xmltree --file AndroidManifest.xml "$apk" | grep -q ProbeReceiver; then
  echo "FAIL: debug ProbeReceiver present"; fail=1
fi
[ "$fail" = 0 ] && echo "OK: $apk"
exit "$fail"
