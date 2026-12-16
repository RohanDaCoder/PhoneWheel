# One-click: phone app (me.rohandacoder.gyrowheel) + adb reverse + C bridge
$ErrorActionPreference = 'Continue'
$root = $PSScriptRoot

$dev = adb devices | Select-String "`tdevice$"
if (-not $dev) {
  Write-Host "No phone over adb. Plug USB (USB debugging ON) or connect Wi-Fi adb, then re-run." -ForegroundColor Yellow
  adb devices -l
  pause; exit 1
}
Write-Host "Phone: $dev" -ForegroundColor Green

if (-not (Test-Path "$root\ETS2GyroWheel.apk")) { & "$root\build_apk.ps1" }
adb install -r "$root\ETS2GyroWheel.apk" | Select-Object -Last 1
adb reverse tcp:42424 tcp:42424 | Out-Null
adb shell am force-stop me.rohandacoder.gyrowheel
adb shell am start -n me.rohandacoder.gyrowheel/.MainActivity | Out-Null

Write-Host "Starting C bridge..." -ForegroundColor Green
if (Test-Path "$root\bridge-c\gyrowheel-bridge-c.exe") {
  & "$root\bridge-c\gyrowheel-bridge-c.exe" @args
} else {
  Write-Host "C bridge exe not built. Build it with: gcc -O2 -std=c11 -o bridge-c\gyrowheel-bridge-c.exe bridge-c\main.c -lws2_32 -lm" -ForegroundColor Yellow
  exit 1
}
