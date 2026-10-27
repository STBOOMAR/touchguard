# Install the built TouchGuard APK to the connected Android device via adb.
# Usage: powershell -ExecutionPolicy Bypass -File scripts\install.ps1
# NOTE: comments are intentionally ASCII to avoid PS 5.1 ANSI/BOM decoding traps.

$ErrorActionPreference = "Stop"

$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$root = Split-Path -Parent $here

$adb = "C:\Dev\Android\Sdk\platform-tools\adb.exe"
$apk = Join-Path $root "app\build\outputs\apk\debug\app-debug.apk"

if (-not (Test-Path $apk)) {
    $msg = "APK not found: $apk -- run scripts\build.ps1 first"
    throw $msg
}

& $adb devices
& $adb install -r $apk
if ($LASTEXITCODE -ne 0) {
    $msg = "adb install FAILED (exit $LASTEXITCODE). If USER_RESTRICTED, push to /data/local/tmp and use 'pm install -r'."
    throw $msg
}

Write-Host ""
Write-Host "Installed. Open the app, grant overlay permission, then enable the switch."
