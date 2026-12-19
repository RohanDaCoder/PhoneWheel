# Android Gradle Project, Signed Release, and Bridge Build

Date: 2026-12-19
Status: Approved design

## Goal

Replace the manual SDK-tool APK build with a proper Gradle Android project for
the phone client, compile the C bridge as a Windows executable, produce a
signed release APK, and install that APK on the connected test phone.

## Scope

In scope:

- Gradle project rooted at `android-app/` that builds the existing app module.
- Signed release APK using the project's existing keystore.
- MinGW gcc build of `bridge-c/main.c` with zero warnings.
- Scripts and README updated to point at the Gradle and gcc build outputs.
- Install the signed release APK over adb on the connected phone and verify
  the installed package.
- Existing uncommitted Java and bridge behavior remains unchanged, except for
  the manifest `package` attribute cleanup and the bridge compiler warning.

Out of scope:

- Changing app behavior, UI, package ID, or bridge protocol.
- Running the app, bridge, vJoy, or ETS2 during verification.
- Adding tests or new runtime dependencies.
- Committing user-authored uncommitted source changes.

## Architecture

### Gradle layout

`android-app/` is the standalone Gradle root and keeps all existing paths:

```text
android-app/
  settings.gradle.kts
  build.gradle.kts
  gradle.properties
  gradlew
  gradlew.bat
  gradle/wrapper/
  keystore.properties          (local, gitignored)
  keystore.properties.example
  app/
    build.gradle.kts
    src/main/...
```

- Gradle wrapper: 9.1.0 (bin distribution), locally cached.
- Android Gradle Plugin: 9.0.1 via plugins DSL in root `build.gradle.kts`,
  applied in `app/build.gradle.kts`.
- Settings use Google and Maven Central repositories with dependency
  resolution managed centrally.
- `gradle.properties` sets UTF-8 and JVM memory; `local.properties` is
  optional and gitignored (the SDK is also discoverable through
  `ANDROID_SDK_ROOT`).

### Android module

- namespace and applicationId: `me.rohandacoder.gyrowheel`
- compileSdk: 36
- minSdk: 26
- targetSdk: 34 (preserves existing runtime behavior)
- versionCode: 1, versionName: 1.0
- Java source/target compatibility: 17
- No third-party dependencies.
- Standard `debug` and `release` build types; release is non-debuggable and
  unminified.
- Remove the deprecated `package` attribute from `AndroidManifest.xml`; the
  namespace lives in `app/build.gradle.kts`.

### Signing

- `android-app/keystore.properties` holds `storeFile`, `storePassword`,
  `keyAlias`, and `keyPassword`.
- `storeFile` is resolved relative to `android-app/`; the local file points at
  `../signing/debug.keystore` with alias `debug`, preserving upgrade
  compatibility with the currently installed app.
- The release `signingConfig` fails with a clear error when the properties file
  is missing.
- `keystore.properties`, `signing/` contents, `local.properties`, `.gradle/`,
  and Gradle build outputs remain untracked.

### Build outputs and scripts

- Standard Gradle release output:
  `android-app/app/build/outputs/apk/release/app-release.apk`.
- `build_apk.ps1` invokes `android-app\gradlew.bat :app:assembleRelease`, copies
  the signed APK to root `ETS2GyroWheel.apk`, and verifies it with `apksigner`.
- `run.ps1` continues to use root `ETS2GyroWheel.apk`.
- `build_apk.ps1` writes no keystore credentials; credentials live only in the
  gitignored properties file.

### C bridge

- Compile command:
  `gcc -O2 -std=c11 -Wall -Wextra -o bridge-c/gyrowheel-bridge-c.exe bridge-c/main.c -lws2_32 -lm`.
- Add the missing `return 0;` after the infinite loop in `timer_thread` and
  align the header filename comment to `gyrowheel-bridge-c.exe` so the build is
  warning-free and matches `run.ps1` and `README.md`.

### Documentation

`README.md` Build and Layout sections describe the Gradle release build, the
keystore properties requirement, the wrapper scripts, and the bridge build
output.

## Data Flow

1. Developer runs `android-app\gradlew.bat :app:assembleRelease` (or root
   `build_apk.ps1`).
2. Gradle compiles resources, manifest, and Java, then signs the release APK
   using the release signing config.
3. `build_apk.ps1` copies the signed artifact to `ETS2GyroWheel.apk`.
4. gcc compiles `bridge-c/main.c` into `bridge-c/gyrowheel-bridge-c.exe`.
5. `adb install -r ETS2GyroWheel.apk` installs the signed release on the
   connected phone.

## Error Handling

- Missing `android-app/keystore.properties`: Gradle fails during configuration
  with an explicit message naming the missing file and required keys.
- Missing Android SDK or JDK: Gradle reports its standard toolchain error;
  `ANDROID_SDK_ROOT=E:\AndroidSDK` and JDK 21 are already configured.
- Gradle build failure: `build_apk.ps1` stops with a non-zero exit and does not
  overwrite an existing root APK.
- Missing gcc or compile failure: command exits non-zero; no executable is
  replaced on failure.
- `adb install -r` failure (for example signature mismatch): report the failure
  and do not uninstall the existing app automatically.

## Verification

1. Gradle release build succeeds.
2. `apksigner verify --verbose --print-certs ETS2GyroWheel.apk` reports a valid
   v2/v3 signed release with the expected signer certificate.
3. `aapt2 dump badging ETS2GyroWheel.apk` shows package
   `me.rohandacoder.gyrowheel`, versionCode 1, versionName 1.0, minSdk 26,
   targetSdk 34.
4. The root `ETS2GyroWheel.apk` hash matches the Gradle release output.
5. gcc builds `bridge-c/gyrowheel-bridge-c.exe` with exit code 0 and no
   warnings; the resulting file is a PE executable.
6. `adb devices` shows the connected phone; `adb install -r` succeeds; `dumpsys
   package` (or equivalent) confirms the installed version and signature.
7. `git status` confirms no keystore, properties credentials, or Gradle build
   output are tracked.
