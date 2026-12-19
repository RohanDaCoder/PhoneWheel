# Android Gradle Project, Signed Release, and Bridge Build Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Convert the Android client in `android-app/` to a proper Gradle project, produce a signed release APK, compile the C bridge without warnings, and install the release APK on the connected phone.

**Architecture:** Standalone Gradle root at `android-app/` with a single `app` module compiling the existing sources. Release signing reads an untracked `android-app/keystore.properties` pointing at the existing `signing/debug.keystore`. The C bridge remains a direct MinGW gcc build, and root scripts/docs are updated around both outputs.

**Tech Stack:** Gradle 9.1.0, Android Gradle Plugin 9.0.1, JDK 21 (Java 17 bytecode target), Android SDK 36 / build-tools 36.0.0, MinGW gcc, PowerShell, adb.

## Global Constraints

- Work in `C:\Users\User\Documents\Github_Projects\ETS2GyroWheel`.
- Do not revert or commit pre-existing uncommitted user changes in `MainActivity.java`, `SteeringView.java`, the deleted `SteeringMath.java`, or `bridge-c/main.c`.
- `namespace` and `applicationId`: `me.rohandacoder.gyrowheel`.
- `compileSdk = 36`, `minSdk = 26`, `targetSdk = 34`, `versionCode = 1`, `versionName = "1.0"`, Java 17.
- Android Gradle Plugin `9.0.1` with Gradle `9.1.0`.
- Use `adb -s 192.168.0.6:42743` for phone commands because adb currently lists two transports for the same phone.
- Never commit `android-app/keystore.properties`, `android-app/local.properties`, `signing/`, or Gradle build outputs.

## File Map

- Create `android-app/settings.gradle.kts`, `android-app/build.gradle.kts`, `android-app/gradle.properties`, `android-app/app/build.gradle.kts`, `android-app/keystore.properties.example`.
- Create local untracked `android-app/keystore.properties` and `android-app/local.properties`.
- Generate wrapper files under `android-app/`: `gradlew`, `gradlew.bat`, `gradle/wrapper/gradle-wrapper.jar`, `gradle/wrapper/gradle-wrapper.properties`.
- Modify `android-app/app/src/main/AndroidManifest.xml`: remove `package` attribute.
- Modify `.gitignore`: ignore Gradle local files and caches.
- Modify `bridge-c/main.c`: header filename comment and missing `return 0;` in `timer_thread`.
- Modify `build_apk.ps1`: delegate release APK build to Gradle and copy/verify root APK.
- Modify `README.md`: Build and Layout sections.

---

### Task 1: Scaffold the Gradle project, release signing, and signed release APK

**Files:**
- Create: `android-app/settings.gradle.kts`
- Create: `android-app/build.gradle.kts`
- Create: `android-app/gradle.properties`
- Create: `android-app/app/build.gradle.kts`
- Create: `android-app/keystore.properties.example`
- Create local untracked: `android-app/keystore.properties`, `android-app/local.properties`
- Generate: `android-app/gradlew`, `android-app/gradlew.bat`, `android-app/gradle/wrapper/gradle-wrapper.jar`, `android-app/gradle/wrapper/gradle-wrapper.properties`
- Modify: `android-app/app/src/main/AndroidManifest.xml`
- Modify: `.gitignore`

**Interfaces:**
- Consumes: existing sources under `android-app/app/src/main/` and `signing/debug.keystore`.
- Produces: `android-app/app/build/outputs/apk/release/app-release.apk` (signed release APK); `android-app/gradlew.bat :app:assembleRelease`.

- [ ] **Step 1: Confirm the baseline is not a Gradle project**

Run from repo root:

```powershell
Test-Path android-app\settings.gradle.kts
Test-Path android-app\gradlew.bat
```

Expected: both print `False`.

- [ ] **Step 2: Create settings, root build file, and Gradle properties**

`android-app/settings.gradle.kts`:

```kotlin
pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "ETS2GyroWheel"
include(":app")
```

`android-app/build.gradle.kts`:

```kotlin
plugins {
    id("com.android.application") version "9.0.1" apply false
}
```

`android-app/gradle.properties`:

```properties
org.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8
```

- [ ] **Step 3: Create the app module build file**

`android-app/app/build.gradle.kts`:

```kotlin
import java.util.Properties

plugins {
    id("com.android.application")
}

val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}

fun requireSigningProperty(name: String): String =
    keystoreProperties.getProperty(name)?.takeIf { it.isNotBlank() }
        ?: error("Missing '$name' in ${keystorePropertiesFile.path}")

android {
    namespace = "me.rohandacoder.gyrowheel"
    compileSdk = 36

    defaultConfig {
        applicationId = "me.rohandacoder.gyrowheel"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    signingConfigs {
        create("release") {
            if (!keystorePropertiesFile.exists()) {
                error(
                    "Missing ${keystorePropertiesFile.path}. Copy " +
                        "android-app/keystore.properties.example to " +
                        "android-app/keystore.properties and fill in storeFile, " +
                        "storePassword, keyAlias, and keyPassword."
                )
            }
            storeFile = rootProject.file(requireSigningProperty("storeFile"))
            storePassword = requireSigningProperty("storePassword")
            keyAlias = requireSigningProperty("keyAlias")
            keyPassword = requireSigningProperty("keyPassword")
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
```

- [ ] **Step 4: Create signing template and local untracked signing/SDK files**

`android-app/keystore.properties.example`:

```properties
# Copy to android-app/keystore.properties and fill in local values.
# Never commit keystore.properties.
# Paths are resolved relative to android-app/.
storeFile=../signing/your-release.keystore
storePassword=change-me
keyAlias=your-alias
keyPassword=change-me
```

`android-app/keystore.properties` (local, untracked):

```properties
storeFile=../signing/debug.keystore
storePassword=android
keyAlias=debug
keyPassword=android
```

`android-app/local.properties` (local, untracked):

```properties
sdk.dir=E:/AndroidSDK
```

- [ ] **Step 5: Remove the obsolete manifest package attribute**

Edit `android-app/app/src/main/AndroidManifest.xml` line 2 from:

```xml
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="me.rohandacoder.gyrowheel">
```

to:

```xml
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
```

- [ ] **Step 6: Extend `.gitignore` for Gradle local state**

Append to `.gitignore`:

```gitignore
android-app/keystore.properties
android-app/local.properties
android-app/.gradle/
android-app/.kotlin/
```

The existing `build/` rule already ignores `android-app/app/build/`; this is verified in Step 10.

- [ ] **Step 7: Generate the Gradle 9.1.0 wrapper**

Run from repo root using the locally cached Gradle 9.1.0 distribution:

```powershell
& "C:\Users\User\.gradle\wrapper\dists\gradle-9.1.0-bin\9agqghryom9wkf8r80qlhnts3\gradle-9.1.0\bin\gradle.bat" -p android-app --no-daemon wrapper --gradle-version 9.1.0 --distribution-type bin
```

Expected: `BUILD SUCCESSFUL` and these files exist:

```text
android-app\gradlew
android-app\gradlew.bat
android-app\gradle\wrapper\gradle-wrapper.jar
android-app\gradle\wrapper\gradle-wrapper.properties
```

- [ ] **Step 8: Build the signed release APK and verify its metadata**

Run from repo root:

```powershell
Push-Location android-app
try {
    .\gradlew.bat --no-daemon :app:assembleRelease
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
} finally { Pop-Location }

$apk = 'android-app\app\build\outputs\apk\release\app-release.apk'
Test-Path $apk
$bt = 'E:\AndroidSDK\build-tools\36.0.0'
& "$bt\apksigner.bat" verify --verbose --print-certs $apk
& "$bt\aapt2.exe" dump badging $apk | Select-String "package:|sdkVersion|targetSdkVersion"
```

Expected:
- Gradle prints `BUILD SUCCESSFUL`.
- `Test-Path` prints `True`.
- `apksigner verify` reports `Verifies` and `Verifies Current signature` / v2 and v3 true.
- `aapt2` shows `package: name='me.rohandacoder.gyrowheel' versionCode='1' versionName='1.0' compileSdkVersion='36'`, `sdkVersion:'26'`, `targetSdkVersion:'34'`.

- [ ] **Step 9: Verify missing-keystore error and local-file ignore rules**

Run from repo root:

```powershell
Push-Location android-app
try {
    Move-Item keystore.properties keystore.properties.tmp
    try {
        .\gradlew.bat --no-daemon :app:tasks 2>&1 | Select-String "Missing .*keystore.properties"
        "missing-keystore-exit=$LASTEXITCODE"
    } finally {
        Move-Item keystore.properties.tmp keystore.properties -Force
    }
} finally { Pop-Location }

git check-ignore -v android-app\keystore.properties android-app\local.properties android-app\.gradle android-app\app\build\outputs\apk\release\app-release.apk
```

Expected: the error message names `android-app\keystore.properties`; `missing-keystore-exit` is non-zero; `git check-ignore` lists the four ignore rules; `keystore.properties` is restored afterward.

- [ ] **Step 10: Commit only the Gradle project files**

Run from repo root:

```powershell
git add -- android-app/settings.gradle.kts android-app/build.gradle.kts android-app/gradle.properties android-app/app/build.gradle.kts android-app/keystore.properties.example android-app/gradlew android-app/gradlew.bat android-app/gradle/wrapper/gradle-wrapper.jar android-app/gradle/wrapper/gradle-wrapper.properties android-app/app/src/main/AndroidManifest.xml .gitignore
git diff --cached --name-only
git commit -m "build(android): add Gradle project with signed release build"
```

Expected staged list contains only the listed files (never `keystore.properties`, `local.properties`, or APK output). Commit succeeds.

---

### Task 2: Fix the bridge compiler warning and compile `gyrowheel-bridge-c.exe`

**Files:**
- Modify: `bridge-c/main.c` (header comment lines 4-5 and `timer_thread` end line 243-244)
- Output (gitignored): `bridge-c/gyrowheel-bridge-c.exe`

**Interfaces:**
- Consumes: existing `bridge-c/main.c`, gcc at `C:\Program Files\mingw64\bin\gcc.exe`.
- Produces: `bridge-c/gyrowheel-bridge-c.exe`.

- [ ] **Step 1: Reproduce the baseline warning**

Run from repo root:

```powershell
& 'C:\Program Files\mingw64\bin\gcc.exe' -fsyntax-only -std=c11 -Wall -Wextra bridge-c\main.c
```

Expected: one warning at `bridge-c\main.c:244`: `no return statement in function returning non-void [-Wreturn-type]`.

- [ ] **Step 2: Align the header comment and add the missing return**

In `bridge-c/main.c`, replace the header lines:

```c
 * Build: gcc -O2 -std=c11 -Wall -Wextra -o touchwheel-bridge.exe main.c -lws2_32 -lm
 * Usage: touchwheel-bridge.exe [--console]
```

with:

```c
 * Build: gcc -O2 -std=c11 -Wall -Wextra -o bridge-c/gyrowheel-bridge-c.exe bridge-c/main.c -lws2_32 -lm
 * Usage: bridge-c/gyrowheel-bridge-c.exe [--console]
```

In `timer_thread`, change the ending of the infinite `for (;; Sleep(100))` loop from:

```c
        speed_kmh = spd;
    }
}
```

to:

```c
        speed_kmh = spd;
    }
    return 0;
}
```

- [ ] **Step 3: Compile with zero warnings and verify the PE output**

Run from repo root:

```powershell
& 'C:\Program Files\mingw64\bin\gcc.exe' -O2 -std=c11 -Wall -Wextra -o bridge-c\gyrowheel-bridge-c.exe bridge-c\main.c -lws2_32 -lm
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
$exe = Get-Item bridge-c\gyrowheel-bridge-c.exe
"{0} bytes" -f $exe.Length
[Text.Encoding]::ASCII.GetString([IO.File]::ReadAllBytes($exe.FullName), 0, 2)
```

Expected: gcc exits 0 with no output (zero warnings); file exists; first two ASCII bytes are `MZ`.

- [ ] **Step 4: Do not commit `bridge-c/main.c`**

`bridge-c/main.c` already contains pre-existing uncommitted user changes. Leave both the edit and compiled exe uncommitted; `bridge-c/*.exe` is already ignored by `.gitignore`. Confirm:

```powershell
git status --short -- bridge-c
```

Expected: only ` M bridge-c/main.c` (the exe is ignored).

---

### Task 3: Route `build_apk.ps1` through Gradle and update README

**Files:**
- Modify: `build_apk.ps1`
- Modify: `README.md` (Build and Layout sections)

**Interfaces:**
- Consumes: `android-app\gradlew.bat`, `android-app\app\build\outputs\apk\release\app-release.apk`, build-tools `apksigner.bat`.
- Produces: root `ETS2GyroWheel.apk` (copy of the signed Gradle release APK); updated docs.

- [ ] **Step 1: Replace `build_apk.ps1` with the Gradle-backed build script**

Write `build_apk.ps1`:

```powershell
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
```

- [ ] **Step 2: Update the README Build and Layout sections**

Replace the `## Build` section (through the signing-key sentence before `## Layout`) with:

```markdown
## Build

**Android client (Gradle):** requires JDK 17+ and Android SDK 36. The SDK is found through `ANDROID_SDK_ROOT` (`E:\AndroidSDK` on this machine) or untracked `android-app/local.properties`. Release signing reads `android-app/keystore.properties` (copy `android-app/keystore.properties.example` and fill in local values; it is gitignored).

```powershell
cd android-app
.\gradlew.bat :app:assembleRelease   # -> app\build\outputs\apk\release\app-release.apk
cd ..
.\build_apk.ps1                      # Gradle release build + copy to ETS2GyroWheel.apk + apksigner verify
```

Gradle wrapper 9.1.0, Android Gradle Plugin 9.0.1, compileSdk 36, minSdk 26, targetSdk 34. Signing key lives in `signing/debug.keystore` (gitignored - back it up; losing it requires uninstall before reinstall).

**C bridge (`bridge-c/main.c`, single file, ~75 KB exe):** the only bridge - UDP vJoy ingest, LAN beacon, vJoy FFI (no HTTP server).

```powershell
& "C:\Program Files\mingw64\bin\gcc.exe" -O2 -std=c11 -Wall -Wextra -o bridge-c/gyrowheel-bridge-c.exe bridge-c/main.c -lws2_32 -lm
.\bridge-c\gyrowheel-bridge-c.exe [--console]
```
```

Replace the `## Layout` fenced block with:

```text
android-app/   Gradle root (settings.gradle.kts, build.gradle.kts, gradlew, gradle/wrapper, keystore.properties.example)
               app/src/main/ (AndroidManifest.xml, res/: layout, drawables/vector icons, themes)
               app/src/main/java/me/rohandacoder/gyrowheel/ (MainActivity, ui/SteeringView)
bridge-c/      main.c (single-file C bridge: UDP ingest, LAN beacon, vJoy FFI, console live line)
signing/       debug.keystore (gitignored)
build/         intermediates (gitignored, regenerable)
run.ps1        one-click: install/launch app + adb reverse + bridge (exe preferred)
build_apk.ps1  Gradle release APK build + root copy + signature check
```

Keep the game-path and `adb reverse` notes below the layout block unchanged.

- [ ] **Step 3: Run the root build script and verify the copied APK matches**

Run from repo root:

```powershell
.\build_apk.ps1
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
$gradleApk = 'android-app\app\build\outputs\apk\release\app-release.apk'
(Get-FileHash ETS2GyroWheel.apk).Hash -eq (Get-FileHash $gradleApk).Hash
```

Expected: script prints `BUILT: ...\ETS2GyroWheel.apk`, apksigner verification succeeds, and the hash comparison prints `True`.

- [ ] **Step 4: Commit the script and README**

Run from repo root:

```powershell
git add -- build_apk.ps1 README.md
git diff --cached --name-only
git commit -m "build: route APK script and docs through Gradle"
```

Expected staged list is exactly `README.md` and `build_apk.ps1`; commit succeeds.

---

### Task 4: End-to-end rebuild, install on the connected phone, and final verification

**Files:**
- Generated (tracked, replaced): `ETS2GyroWheel.apk`
- Generated (gitignored): `android-app/app/build/outputs/apk/release/app-release.apk`, `bridge-c/gyrowheel-bridge-c.exe`

**Interfaces:**
- Consumes: `build_apk.ps1`, bridge gcc command, adb serial `192.168.0.6:42743`.
- Produces: rebuilt signed root APK and bridge exe; installed and verified app on phone.

- [ ] **Step 1: Rebuild both artifacts from scratch commands**

Run from repo root:

```powershell
Remove-Item android-app\app\build\outputs\apk\release\app-release.apk -ErrorAction SilentlyContinue
.\build_apk.ps1
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& 'C:\Program Files\mingw64\bin\gcc.exe' -O2 -std=c11 -Wall -Wextra -o bridge-c\gyrowheel-bridge-c.exe bridge-c\main.c -lws2_32 -lm
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
```

Expected: Gradle release build succeeds, apksigner verifies root APK, gcc produces no warnings and exits 0.

- [ ] **Step 2: Verify root APK metadata and git hygiene**

Run from repo root:

```powershell
$bt = 'E:\AndroidSDK\build-tools\36.0.0'
& "$bt\aapt2.exe" dump badging ETS2GyroWheel.apk | Select-String "package:|sdkVersion|targetSdkVersion"
& "$bt\apksigner.bat" verify --verbose --print-certs ETS2GyroWheel.apk | Select-String "Verifies|SHA-256 digest"
git status --short
git ls-files | Select-String "keystore|keystore\.properties|local\.properties|^android-app/app/build|^android-app/\.gradle"
```

Expected:
- Package `me.rohandacoder.gyrowheel`, versionCode `1`, versionName `1.0`, sdkVersion `26`, targetSdkVersion `34`.
- apksigner reports valid signature and a SHA-256 digest.
- `git status --short` shows only the expected user-owned source modifications (`MainActivity.java`, deleted `SteeringMath.java`, `SteeringView.java`, `bridge-c/main.c`) and updated tracked root APK (plus any committed changes are clean).
- `git ls-files` matches only `android-app/keystore.properties.example` (no actual keystore/properties/local files or Gradle build output).

- [ ] **Step 3: Install the signed release APK on the connected phone**

Run from repo root:

```powershell
adb -s 192.168.0.6:42743 install -r ETS2GyroWheel.apk
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
adb -s 192.168.0.6:42743 shell dumpsys package me.rohandacoder.gyrowheel | Select-String "versionCode=|versionName=|minSdk=|targetSdk=|PackageSignatures"
```

Expected: adb prints `Success`; dumpsys shows `versionCode=1`, `versionName=1.0`, `minSdk=26`, `targetSdk=34`, and package signatures. If install fails with a signature mismatch, report the failure and do not uninstall the existing app.

- [ ] **Step 4: Verify the installed APK signature and path**

Run from repo root (temp directory `C:\Users\User\AppData\Local\Temp\opencode`):

```powershell
$serial = '192.168.0.6:42743'
$installedApk = Join-Path $env:TEMP 'gyrowheel-installed.apk'
$remote = ((adb -s $serial shell pm path me.rohandacoder.gyrowheel) -join '').Trim() -replace '^package:', ''
adb -s $serial pull $remote $installedApk
$bt = 'E:\AndroidSDK\build-tools\36.0.0'
"--- built ---"
& "$bt\apksigner.bat" verify --print-certs ETS2GyroWheel.apk | Select-String "SHA-256 digest"
"--- installed ---"
& "$bt\apksigner.bat" verify --print-certs $installedApk | Select-String "SHA-256 digest"
```

Expected: pull succeeds and the two SHA-256 signer digests match. Do not launch the app, bridge, vJoy, or ETS2.

---

## Plan Self-Review

- Spec coverage: Gradle layout/toolchain/module config (Task 1), manifest cleanup (Task 1), signing + example + ignore handling + missing-properties error (Task 1), bridge warning/header/output (Task 2), `build_apk.ps1`/README/root APK copy (Task 3), rebuild + secret hygiene + adb install and installed signature verification (Task 4).
- No placeholders: all config, script, README, and bridge edits are written out verbatim; every verification step has exact commands and expected output.
- Names/paths consistent: Gradle output `android-app/app/build/outputs/apk/release/app-release.apk`; root copy `ETS2GyroWheel.apk`; bridge output `bridge-c/gyrowheel-bridge-c.exe`; local signing file `android-app/keystore.properties`; adb serial `192.168.0.6:42743`.
- Constraint check: pre-existing uncommitted `bridge-c/main.c`, Java changes, and deletion are not staged by any commit step; compiled exes and local secrets are ignored.
