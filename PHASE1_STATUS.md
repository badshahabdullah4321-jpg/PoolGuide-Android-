# PoolGuide development status

## Phase 1 — live capture and ball candidate detection

### Verified on the user's Nubia Focus 2 (Android 16)
- [x] Android project skeleton and MediaProjection live capture.
- [x] Debug APK build and real-device launch passed previously (workflow run 48864922844).
- [x] Screen-capture permission and live frame processing verified (`Live frame OK`).
- [x] Candidate scan observed on-device; user reported 2 candidates in one test and 4 in a later test.
- [x] Added green-felt table-region bounds and compact-component filtering in the detector (commit 84777879451eeaec62d83fe49940ded68a11c9a5).
- [ ] Build verification for the latest detector and Phase 2 code.
- [ ] Install latest APK and validate candidate positions against the actual cue ball on the phone.
- [ ] Confirm cue-ball identity reliably and reduce false positives.

## Phase 2 — cue direction tracking
- [x] Added initial direction geometry and temporal smoothing core in CueDirectionTracker.kt (commit e3767520eff1a2cadf9ae9c035112bf439afb98a).
- [ ] Detect cue-shaft position from live screen frames and supply its point plus confirmed cue-ball center to the tracker.
- [ ] Validate direction stability on the real device.

## Scope and completion rules

Phase 1 live capture and candidate scanning have passed a real-device smoke test, but Phase 1 is **not fully complete** until the latest detector is built, installed, and its cue-ball accuracy is validated. Phase 2 has started at the geometry-core level only; visual cue-shaft detection and on-device direction validation remain pending.

The app does not yet calculate collision paths, draw a guideline overlay, or control gameplay. Do not describe those capabilities as complete.
