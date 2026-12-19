# Build the signed release APK through Gradle and copy it to the repo root.
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$gradleProject = Join-Path $root 'android-app'
$apkOut = Join-Path $gradleProject 'app\build\outputs\apk\release\app-release.apk'
$apkRoot = Join-Path $root 'ETS2GyroWheel.apk'

Push-Location $gradleProject
try {
    & "$gradleProject\gradlew.bat" --no-daemon :app:assembleRelease
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
} finally {
    Pop-Location
}

if (-not (Test-Path $apkOut)) {
    throw "Gradle release APK not found: $apkOut"
}
Copy-Item -Force $apkOut $apkRoot

$apksigner = 'E:\AndroidSDK\build-tools\36.0.0\apksigner.bat'
& $apksigner verify --verbose --print-certs $apkRoot | Select-Object -First 12
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
Write-Host "BUILT: $apkRoot"
