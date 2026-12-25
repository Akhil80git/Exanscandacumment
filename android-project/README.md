# Exam Studio — 100% Offline Android APK

Native Android Kotlin app for Indian Government Exam Photo, Signature, Thumb Impression, PDF & Passport Photo Sheet processing.

- **Package**: `com.examstudio.app`
- **Min SDK**: 24 (Android 7.0) · **Target/Compile SDK**: 34 (Android 14)
- **Stack**: Kotlin 1.9.24 · AGP 8.5.2 · Gradle 8.7 · JDK 17
- **Dependencies**: Zero external bloated libraries (pure Android SDK only, `< 6 MB` APK)
- **Privacy**: Zero `INTERNET` permission, zero ads, zero watermarks, zero trackers

## Build & Download APK via GitHub Actions

1. Push this repository (including `.github/workflows/build-apk.yml` and `android-project/`) to GitHub.
2. Open the **Actions** tab in your GitHub repository.
3. Click **Build Exam Studio APK** (runs automatically on push, or click **Run workflow**).
4. Once green, scroll to **Artifacts** and download **`ExamStudio-APK`**.
5. Unzip it to get **`app-debug.apk`** and install it on your Android phone.

## Local Build

```bash
cd android-project
gradle assembleDebug --no-daemon
```
Output: `android-project/app/build/outputs/apk/debug/app-debug.apk`
