# Build the TouchGuard debug APK and copy it into dist/.
# Usage: powershell -ExecutionPolicy Bypass -File scripts\build.ps1
# NOTE: comments are intentionally ASCII to avoid PS 5.1 ANSI/BOM decoding traps.

$ErrorActionPreference = "Stop"

$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$root = Split-Path -Parent $here
Set-Location $root

$env:JAVA_HOME = "C:\Program Files\Microsoft\jdk-17.0.20.101-hotspot"

# 'clean' is NOT optional: an incremental build leaves orphan zip entries that are
# not in the central directory, inflating the APK from ~62 KB to ~106 KB.
& ".\gradlew.bat" clean :app:assembleDebug
if ($LASTEXITCODE -ne 0) {
    $msg = "Gradle build FAILED (exit $LASTEXITCODE)"
    throw $msg
}

$apk = Join-Path $root "app\build\outputs\apk\debug\app-debug.apk"
if (-not (Test-Path $apk)) {
    $msg = "APK not found after build: $apk"
    throw $msg
}

# Sanity check: an APK over ~100 KB almost certainly means the clean step was skipped.
$rawSize = (Get-Item $apk).Length
if ($rawSize -gt 100000) {
    Write-Host "WARNING: APK is $rawSize bytes (>100 KB). Run 'gradlew clean' - orphan zip entries?"
}

$dist = Join-Path $root "dist"
New-Item -ItemType Directory -Force -Path $dist | Out-Null
$out = Join-Path $dist "touchguard-debug.apk"
Copy-Item $apk $out -Force

$size = (Get-Item $out).Length
Write-Host ""
Write-Host "OK -> $out ($size bytes)"
Write-Host "Install with: powershell -File scripts\install.ps1"
