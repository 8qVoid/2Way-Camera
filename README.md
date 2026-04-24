# 2Way Camera

2Way Camera is an Android camera app for recording one moment and exporting it in two creator-friendly formats:

- Vertical 9:16 video for TikTok, Reels, and Shorts.
- Horizontal 16:9 video for YouTube and cinematic use.

The app shows both framings while recording so the user can compose for social and landscape output at the same time.

## Features

- Dual live preview with vertical and horizontal framing.
- One-tap recording.
- Optional dual export.
- Tap-to-focus on the camera preview.
- Flash toggle when supported by the selected camera.
- Front/back camera switch.
- Pause and resume while recording.
- Recent video thumbnail button.
- Adaptive launcher icon with themed monochrome support.

## How It Works

The app uses a Camera2 preview/recording pipeline. A single camera session feeds two live preview surfaces and a recorder surface. The primary recording is saved first, then Media3 Transformer creates the second aspect-ratio export when dual export is enabled.

Saved videos are written to the device gallery under:

```text
Movies/2WayCamera
```

The app does not declare the Android `INTERNET` permission, so there is no in-app upload path in the current project.

## Tech Stack

- Language: Kotlin
- UI: Jetpack Compose and Material 3
- Camera: Android Camera2 API
- Video recording: `MediaRecorder`
- Video processing/export: AndroidX Media3 Transformer and Effects
- Permissions: Accompanist Permissions
- Build system: Gradle Kotlin DSL
- Android Gradle Plugin: 9.1.1
- Kotlin plugin: 2.2.10
- Gradle wrapper: 9.3.1
- Minimum SDK: 24
- Target SDK: 36

## Project Structure

```text
app/src/main/java/com/proteinscan/a2waycamera/
  CameraController.kt   Camera2 preview, recording, flash, focus, and camera switching
  CameraScreen.kt       Compose UI and controls
  MainActivity.kt       App entry point
  StorageManager.kt     Gallery save, recent video, and thumbnail helpers
  VideoProcessor.kt     Media3 aspect-ratio export processing
```

## Requirements

- Android Studio
- JDK 21 or Android Studio's bundled JBR
- Android SDK with API 36 installed
- A physical Android device with a camera

Camera preview and recording behavior should be tested on real hardware. Emulators usually do not represent camera behavior well enough for this app.

## Build

From the project root:

```powershell
.\gradlew.bat :app:assembleDebug
```

The debug APK is generated at:

```text
app/build/outputs/apk/debug/app-debug.apk
```

## Run In Android Studio

1. Open this folder in Android Studio.
2. Let Gradle sync.
3. Connect an Android phone.
4. Select the `app` run configuration.
5. Press Run.

The app requests camera and microphone permissions because it records video with audio.

## Release Notes

For Google Play, build a signed Android App Bundle instead of uploading the debug APK.

```powershell
.\gradlew.bat :app:bundleRelease
```

Before publishing, complete the Play Console privacy policy and Data safety forms. The current app saves videos locally to shared gallery storage and does not include analytics or network upload code.

## Privacy Notes

Current behavior:

- Camera and microphone are used only for recording.
- Recorded files are saved locally to the device gallery.
- Temporary processing files are created in app cache and deleted after export.
- No `INTERNET` permission is declared.
- No analytics SDK is configured.

Users should still understand that gallery videos may be visible to other gallery/media apps and any cloud-sync apps already installed on their device.
