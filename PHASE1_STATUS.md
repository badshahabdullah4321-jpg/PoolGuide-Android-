# PoolGuide development status

## Phase 1 — live capture and ball candidate detection

### Verified on the user's Nubia Focus 2 (Android 16)
- [x] Android project skeleton and MediaProjection live capture.
- [x] Debug APK build and real-device launch passed (latest build workflow run 48867127124).
- [x] Latest APK installed and run on the device; screen capture reports `Live frame OK`.
- [x] Candidate scan observed on-device: latest combined Build #34 test reported 4 raw components in two close pairs (x=42–43%, y=51% and y=76%); best heuristic score was 87% at x=42%, y=76%, but cue-ball identity remains unconfirmed.
- [ ] Verify whether the best candidate corresponds to the actual cue ball; current on-device report does not establish identity.
- [x] Added green-felt table-region bounds and compact-component filtering in the detector (commit 84777879451eeaec62d83fe49940ded68a11c9a5).
- [ ] Verify whether the reported x=78%, y=52% point coincides with the actual cue ball on screen.
- [ ] Confirm cue-ball identity reliably across multiple table positions and reduce false positives.
- [x] Improved foreground notification persistence (`ongoing`) and kept service alive when the app task is dismissed.
- [x] Added an in-app shortcut to Android app/battery settings for setting PoolGuide battery use to Unrestricted.\n- [x] Replaced per-frame full-screen Bitmap allocation with direct Image-plane sampling to reduce memory churn.
- [x] Main screen now displays live service RUNNING/STOPPED state and the service status message.
- [ ] Verify multi-game stability on Nubia Focus 2; Android may still stop MediaProjection and requires fresh user approval to resume.

## Phase 2 — cue direction tracking
- [x] Added initial direction geometry and temporal smoothing core in `CueDirectionTracker.kt` (commit e3767520eff1a2cadf9ae9c035112bf439afb98a).
- [x] Added an experimental low-resolution shaft-colour line proposal detector in `CueShaftDetector.kt` (commit e95728f67c1ec04b7566f92413790dd3357202c7).
- [x] Integrated shaft-line proposals and direction estimates into live frame status (commit 122e66221ff148e4ffc6397bb97c3dfb440f2282).\n- [x] Select strongest shaft proposal and retain temporal smoothing across frames (commit a1cc15c103183f97598847a1dee68e46a16b16a4).\n- [x] Corrected angle geometry for portrait screen aspect ratio (commit 68d352164df85c79bfbb95ea29b61de75af624e9).\n- [x] Expanded shaft scan to 72 directions and a longer 70-grid-cell range (commit f346ad0f4b3cebe113c8eae18b03d1a8c3cb7c66).\n- [x] Added automated unit tests for direction geometry and synthetic shaft-line detection; CI now runs unit tests before APK packaging.
- [ ] Validate cue-shaft proposals against real gameplay and reject false lines from table graphics/reflections.
- [ ] Validate direction stability on the real device.

## Scope and completion rules

Phase 1 live capture and candidate scanning have passed real-device smoke tests, but long-session/background stability still requires a new on-device test. The latest Build #34 device report returned four raw components, including two close pairs; a de-duplication improvement is now committed, but its effect must be checked on a subsequent build. The correspondence to the actual cue ball has not yet been verified; therefore Phase 1 is not fully complete. Phase 2 has an expanded experimental shaft-line proposal detector, portrait-correct angle geometry, temporal smoothing, and automated unit tests. Real-game cue-shaft recognition and direction accuracy remain unverified on the device. Cue-ball identity is still unresolved, so any direction estimate is only candidate-based.

The app does not yet calculate collision paths, draw a guideline overlay, or control gameplay. Do not describe those capabilities as complete.
