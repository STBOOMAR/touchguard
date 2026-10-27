#!/usr/bin/env bash
# Build the TouchGuard debug APK (Git Bash / WSL friendly alternative to build.ps1).
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(dirname "$HERE")"
cd "$ROOT"

export JAVA_HOME="${JAVA_HOME:-C:\\Program Files\\Microsoft\\jdk-17.0.20.101-hotspot}"

# 'clean' is NOT optional: an incremental build leaves orphan zip entries that are
# not in the central directory, inflating the APK from ~62 KB to ~106 KB.
./gradlew clean :app:assembleDebug

APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
[ -f "$APK" ] || { echo "APK not found: $APK" >&2; exit 1; }

SIZE=$(wc -c < "$APK")
if [ "$SIZE" -gt 100000 ]; then
  echo "WARNING: APK is $SIZE bytes (>100 KB) -- did the clean step get skipped?" >&2
fi

mkdir -p "$ROOT/dist"
cp "$APK" "$ROOT/dist/touchguard-debug.apk"
echo "OK -> $ROOT/dist/touchguard-debug.apk ($SIZE bytes)"
