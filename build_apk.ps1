# Build the signed release APK through Gradle.
# Output: android-app\app\build\outputs\apk\release\app-release.apk (APKs are
# gitignored; release builds are produced by CI from this path).
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$gradleProject = Join-Path $root 'android-app'
$apkOut = Join-Path $gradleProject 'app\build\outputs\apk\release\app-release.apk'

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

$apksigner = 'E:\AndroidSDK\build-tools\36.0.0\apksigner.bat'
& $apksigner verify --verbose --print-certs $apkOut | Select-Object -First 12
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
Write-Host "BUILT: $apkOut"
