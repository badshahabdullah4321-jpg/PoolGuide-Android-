# PoolGuide development status

## Phase 1 — live capture and ball candidate detection

### Verified on the user's Nubia Focus 2 (Android 16)
- [x] Android project skeleton and MediaProjection live capture.
- [x] Debug APK build and real-device launch passed (latest build workflow run 48867127124).
- [x] Latest APK installed and run on the device; screen capture reports `Live frame OK`.
- [x] Candidate scan observed on-device: earlier tests reported 2 and 4 candidates; latest test reports 1 candidate at x=78%, y=52%.
- [x] Added green-felt table-region bounds and compact-component filtering in the detector (commit 84777879451eeaec62d83fe49940ded68a11c9a5).
- [ ] Verify whether the reported x=78%, y=52% point coincides with the actual cue ball on screen.
- [ ] Confirm cue-ball identity reliably across multiple table positions and reduce false positives.
- [x] Improved foreground notification persistence (`ongoing`) and kept service alive when the app task is dismissed.\n- [x] Added an in-app shortcut to Android app/battery settings for setting PoolGuide battery use to Unrestricted.\n- [x] Replaced per-frame full-screen Bitmap allocation with direct Image-plane sampling to reduce memory churn.
- [x] Main screen now displays live service RUNNING/STOPPED state and the service status message.
- [ ] Verify multi-game stability on Nubia Focus 2; Android may still stop MediaProjection and requires fresh user approval to resume.

## Phase 2 — cue direction tracking
- [x] Added initial direction geometry and temporal smoothing core in `CueDirectionTracker.kt` (commit e3767520eff1a2cadf9ae9c035112bf439afb98a).
- [ ] Detect cue-shaft position from live screen frames and supply its point plus confirmed cue-ball center to the tracker.
- [ ] Validate direction stability on the real device.

## Scope and completion rules

Phase 1 live capture and candidate scanning have passed real-device smoke tests, but long-session/background stability still requires a new on-device test. The latest detector returns one candidate, but its correspondence to the actual cue ball has not yet been verified; therefore Phase 1 is not fully complete. Phase 2 has started at the geometry-core level only; visual cue-shaft detection and on-device direction validation remain pending.

The app does not yet calculate collision paths, draw a guideline overlay, or control gameplay. Do not describe those capabilities as complete.
