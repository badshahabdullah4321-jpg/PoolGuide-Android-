# PoolAimGuide

Android visual aim-guide overlay for landscape 8 Ball Pool gameplay.

## Build
GitHub Actions workflow **PoolAimGuide debug APK** runs on pushes to `main` and manual dispatch. It installs JDK 17, generates a Gradle 8.9 wrapper in CI, runs `./gradlew assembleDebug --stacktrace`, and uploads `PoolAimGuide-debug-apk`.

## Permissions and operation
The app requests Display over other apps first, then Android MediaProjection screen-capture consent. The overlay is transparent, non-touchable and non-focusable. Stop it from the app's Stop overlay button or Android's active-app controls.

## Detection limitations
The included felt/ball detector uses sampled pixel heuristics and a four-frame corner stability gate. It is an initial visual estimator, not a trained 8 Ball Pool recognizer; real-device alignment and detection quality still require live gameplay validation. It does not automate taps, aiming controls, or shots.
