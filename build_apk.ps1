# Build ETS2GyroWheel.apk with SDK tools only (no Gradle needed)
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$bt = 'E:\AndroidSDK\build-tools\36.0.0'
$androidJar = 'E:\AndroidSDK\platforms\android-36\android.jar'
$build = Join-Path $root 'build'
New-Item -ItemType Directory -Force $build | Out-Null

# keytool debug key
$signing = Join-Path $root 'signing'
New-Item -ItemType Directory -Force $signing | Out-Null
$ks = Join-Path $signing 'debug.keystore'
if (-not (Test-Path $ks)) {
  & keytool -genkeypair -keystore $ks -storepass android -keypass android -alias debug -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
}

Push-Location $root
try {
  # compile resources + manifest -> base apk skeleton
  & "$bt\aapt2.exe" compile --dir "android-app\app\src\main\res" -o "$build\res.zip"
  & "$bt\aapt2.exe" link -o "$build\base.apk" -I $androidJar --manifest "android-app\app\src\main\AndroidManifest.xml" "$build\res.zip" --min-sdk-version 26 --target-sdk-version 34 --java "$build\gen"
  # compile java (app + generated R)
  New-Item -ItemType Directory -Force "$build\classes" | Out-Null
  $rjava = Get-ChildItem "$build\gen" -Recurse -Filter *.java | ForEach-Object FullName
  & javac -source 17 -target 17 -cp $androidJar -d "$build\classes" "android-app\app\src\main\java\me\rohandacoder\gyrowheel\MainActivity.java" "android-app\app\src\main\java\me\rohandacoder\gyrowheel\ui\SteeringView.java" "android-app\app\src\main\java\me\rohandacoder\gyrowheel\steering\SteeringMath.java" $rjava
  # jar -> dex
  Push-Location "$build\classes"
  & jar cf "$build\classes.jar" .
  Pop-Location
  New-Item -ItemType Directory -Force "$build\dex" | Out-Null
  & "$bt\d8.bat" --release --min-api 26 --output "$build\dex" "$build\classes.jar"
  # add dex into apk
  Push-Location "$build\dex"
  & jar uf "$build\base.apk" classes.dex
  Pop-Location
  # align + sign
  & "$bt\zipalign.exe" -f 4 "$build\base.apk" "$build\aligned.apk"
  & "$bt\apksigner.bat" sign --ks $ks --ks-pass pass:android --key-pass pass:android --out "$root\ETS2GyroWheel.apk" "$build\aligned.apk"
  Remove-Item "$root\ETS2GyroWheel.apk.idsig" -Force -ErrorAction SilentlyContinue
  & "$bt\apksigner.bat" verify --verbose --print-certs "$root\ETS2GyroWheel.apk" | Select-Object -First 12
  Write-Host "BUILT: $root\ETS2GyroWheel.apk"
} finally { Pop-Location }
