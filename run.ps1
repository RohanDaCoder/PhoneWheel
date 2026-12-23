# One-click dev launcher: install + launch the phone app, then start the game.
# There is no PC-side executable anymore — the SCS plugin DLL (built by
# build_plugin.ps1) runs inside ETS2/ATS itself.
$ErrorActionPreference = 'Continue'
$root = $PSScriptRoot

$dev = adb devices | Select-String "`tdevice$"
if (-not $dev) {
  Write-Host "No phone over adb. Plug USB (USB debugging ON) or connect Wi-Fi adb, then re-run." -ForegroundColor Yellow
  adb devices -l
  pause; exit 1
}
Write-Host "Phone: $dev" -ForegroundColor Green

$apk = Join-Path $root 'android-app\app\build\outputs\apk\release\app-release.apk'
if (-not (Test-Path $apk)) { & "$root\build_apk.ps1" }
adb install -r $apk | Select-Object -Last 1
adb shell am force-stop me.rohandacoder.phonewheel
adb shell am start -n me.rohandacoder.phonewheel/.MainActivity | Out-Null

Write-Host "App launched on the phone." -ForegroundColor Green
Write-Host "Start ETS2/ATS now (phonewheel-scs.dll must be in <game>\bin\win_x64\plugins)." -ForegroundColor Cyan
Write-Host "Phone and PC must be on the same LAN; press STREAM in the app."
