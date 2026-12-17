# Shizuku Touch & System Boost 2.0

Android app using Kotlin, AndroidX and Shizuku API. The project source is provided in `source.tar.gz` and is built by GitHub Actions.

## Build APK

Open the **Actions** tab and select **Build ShizukuTouchBoost APK**. The workflow builds a debug APK and uploads it as an artifact named `ShizukuTouchBoost-v2.0-debug-apk`.

## Requirements

- JDK 17
- Gradle 8.9
- Android SDK platform 35
- Shizuku service running and permission granted for system operations

Note: pointer speed is an Android pointer setting and may not change touchscreen sensitivity. Skin file scanning/modification depends on Android storage permissions and game file layout; keep backups before changing files.