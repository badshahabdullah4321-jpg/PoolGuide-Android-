# PoolGuide Android

Phase 1 prototype: live screen capture and pool-table / white-object candidate detection. This app does not play, aim, tap, or shoot for the user.

## Build

GitHub Actions builds a debug APK on pushes to `main` and manual dispatch. The app uses Android MediaProjection (with user consent) and OpenCV image processing.

## Phase 1 status

Source and CI setup are being added. Phase 1 is not complete until the APK builds and is tested on the Nubia Focus 2 / Android 16 with a live 8 Ball Pool screen.
