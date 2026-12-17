# N0ctivexCam
Android camera application. Kotlin, Jetpack Compose, Camera2, MediaRecorder, MediaStore. Android 11+.
## Build
Use Android Studio with JDK 17, SDK 35 and Gradle 8.9, or GitHub Actions → Android APKs → run → Artifacts. Both debug and release APKs are generated upon successful compilation. Release uses a debug key unless production signing environment variables are configured.
## Hardware
Optical 0.5x and high frame rates are conditional on reported hardware capabilities. Full sensor digital framing is not optical ultrawide. No network permission is requested.
## Status
Android compilation and physical device validation remain pending until CI and device tests pass.
