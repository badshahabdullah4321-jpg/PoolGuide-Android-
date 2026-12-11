# Phase 1 status

## Verified on the user's Nubia Focus 2 (Android 16)

- [x] Android project skeleton and live MediaProjection capture source committed.
- [x] Cloud Android debug APK build passes (workflow run 48864922844).
- [x] Updated APK installed and launched on the real device.
- [x] Android screen-capture permission granted; live frame processing reports `Live frame OK`.
- [x] White-ball candidate scan runs during 8 Ball Pool gameplay and reports 2 candidates in the user's test.
- [ ] Validate candidate positions against actual cue-ball location over several changing gameplay frames.
- [ ] Confirm cue-ball identity reliably; current candidates are approximate and may include false positives.

## Scope boundary

Phase 1 live capture and candidate-scan smoke test has passed on-device. Cue-ball identity is not yet confirmed, and Phase 1 detection accuracy remains under validation. This prototype does not yet track cue direction, calculate guideline/collision paths, draw an overlay, or control gameplay. Do not describe those later-phase capabilities as complete.
