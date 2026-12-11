# Phase 1 status

## Verified on the user's Nubia Focus 2 (Android 16)

- [x] Android project skeleton and live MediaProjection capture source committed.
- [x] Cloud Android debug APK build passes (workflow run 48864922844).
- [x] Updated APK installed and launched on the real device.
- [x] Android screen-capture permission granted; live frame processing reports `Live frame OK`.
- [x] White-ball candidate scan runs during 8 Ball Pool gameplay; the user observed 2 candidates in one test and 4 in a later test.
- [ ] Validate candidate positions against the actual cue-ball location over several changing gameplay frames.
- [ ] Confirm cue-ball identity reliably; current candidates are approximate and may include false positives.

## Latest test interpretation

The candidate count changed between the user's two reported tests (2 then 4). This is evidence that the scan output is not fixed at one count, but it does not yet prove that candidate coordinates track real balls or that the cue ball is among the candidates.

## Scope boundary

Phase 1 live capture and candidate-scan smoke test has passed on-device. Cue-ball identity and detection accuracy are not yet confirmed. This prototype does not yet track cue direction, calculate guideline/collision paths, draw an overlay, or control gameplay. Do not describe those later-phase capabilities as complete.
