# One-click: phone app (me.rohandacoder.gyrowheel) + adb reverse + Bun bridge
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

Write-Host "Starting bridge..." -ForegroundColor Green
if (Test-Path "$root\bridge-c\gyrowheel-bridge-c.exe") {
  & "$root\bridge-c\gyrowheel-bridge-c.exe" @args
} elseif (Test-Path "$root\bridge\gyrowheel-bridge.exe") {
  & "$root\bridge\gyrowheel-bridge.exe" @args
} elseif (Get-Command bun -ErrorAction SilentlyContinue) {
  bun run "$root\bridge\src\index.ts" @args
} else {
  Write-Host "bun not found - falling back to legacy python bridge (pc\bridge.py)" -ForegroundColor Yellow
  python "$root\pc\bridge.py" --cli --mode keyboard
}
