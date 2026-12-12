# PoolGuide development status

Updated: 2026-12-12

## Research findings and implementation decisions

- The 2018 Yale 8 Ball Pool screen-perception study warns that the game's moving white guide line and hollow target circle can be mistaken for balls. PoolGuide now rejects Hough-circle candidates whose filled centre matches the surrounding table, and requires independent shaft/edge evidence before drawing the cue ray.
- The 2023 billiards MOLT paper supports local tracking with appearance and position cues under low-resolution/low-frame-rate conditions. PoolGuide uses a lightweight on-device approximation (predicted local position + appearance-aware global assignment), not a direct copy of MOLT.
- The 2025 pix2pockets work supports table-marking detection and homography, but its still-image dataset/model does not provide a ready-made moving cue-stick or six-pocket live detector for this mobile game.
- Android MediaProjection is appropriate for local screen capture; each capture session remains user-consented and foreground-service based.
- No green-felt assumption is permitted. The table theme may vary.

## Current implementation

- [x] Android MediaProjection foreground service with full-display consent configuration, frame-arrival listener, latest-frame acquisition, crop/stride-aware sampling, and projection stop handling.\n- [ ] Nubia Focus 2 / Android 16 capture is NOT yet verified: the latest user-reported run delivered all-zero RGBA and alpha bytes. A YUV_420_888-first pipeline with RGBA fallback and format/plane/stride diagnostics is now implemented in source; CI and device validation are pending.
- [x] OpenCV 4.10.0 Android AAR (Apache-2.0), local on-device processing only; native APK ABIs restricted to arm64-v8a and armeabi-v7a.
- [x] Table-bed candidate detection from grayscale edges, external contours and four-corner polygon geometry. No green-felt threshold is used.
- [x] Perspective calibration maps the detected playing area into a 2:1 canonical pool-table coordinate space.
- [x] Hough-circle proposals for visible ball centers/radii; filled-centre contrast against the local table suppresses hollow aiming rings, and plain-white cue-ball classification uses whole-ball HSV evidence.
- [x] Ball association upgraded from greedy nearest-pair matching to predicted-position, appearance-aware global assignment with bounded smoothing.
- [x] Pocket confidence now includes dark coverage and compactness/aspect evidence; coordinates are still seeded from six expected rail locations and are not independently confirmed pocket detections.
- [x] Cue-axis overlay requires agreement between the OpenCV edge-line proposal and a separate shaft-colour/shape trace near the detected cue ball.
- [x] Cue temporal smoothing uses a bounded sliding window so gradual cue rotation is followed instead of averaged across the whole session.
- [x] Live frame sampling target is 80 ms (12.5 Hz scheduling target); busy/stale frames are skipped rather than queued indefinitely. Actual processing FPS is device-dependent.\n- [x] Capture pipeline prefers YUV_420_888, converts sampled YUV pixels to RGBA for OpenCV, checks raw Y/U/V ranges before RGB conversion (so all-zero planes cannot masquerade as green pixels), and switches the existing VirtualDisplay surface to RGBA_8888 if YUV is unsupported or three consecutive YUV frames are blank (without creating a second VirtualDisplay on the same projection token).\n- [x] Capture resize and captured-content visibility callbacks record display changes and visibility state.
- [x] Shot planner rejects a candidate if either the cue-to-ghost-ball path or object-ball-to-pocket path is obstructed.
- [x] Transparent overlay remains non-touchable and is cleared when the cue-axis lock is lost.

## Important limits (do not mark as proven)

- Table corners are still candidates from the largest plausible edge quadrilateral; a full live match with multiple table themes is needed to verify that the chosen quadrilateral is always the playing surface.
- Hough circles can miss occluded, overlapping or blurred balls; local fill-contrast suppresses hollow guide rings but cannot resolve every low-contrast ball/table combination.
- Pocket positions are geometry-seeded with local dark-region evidence, not six independently recognized pocket-hole objects. Theme graphics and rail shadows can affect confidence.
- Cue-stick detection is an edge-line proposal cross-checked against a shaft-colour/shape trace. A game aiming guide or rail graphic may still resemble the cue; the cross-check reduces but does not eliminate this risk.
- Shot prediction is simplified 2-D geometry. Live planning supports direct pockets and one-cushion bank candidates when the first cue-ball collision is identified; it does not model spin/English, speed, throw, friction, restitution variations or all multi-cushion outcomes.
- The 120 ms target is a scheduling target, not a measured 8.3 FPS guarantee. Actual processing speed, thermal behaviour, overlay alignment and long-session stability must be checked on the Nubia Focus 2.

## Research references

- 2018 Yale University, *Creating an Autonomous System to Play Pool*: https://cpsc659-bim.gitlab.io/f18/assets/reports/Pool.pdf
- Rodriguez-Lozano et al. (2023), *3D reconstruction system and multiobject local tracking algorithm designed for billiards*: https://link.springer.com/article/10.1007/s10489-023-04542-3
- Schiøtt et al. (2025), *pix2pockets: Shot Suggestions in 8-Ball Pool from a Single Image in the Wild*: https://pix2pockets.compute.dtu.dk/
- Park & Park (2022), *Intelligent Carom Billiards Assistive System*: https://journals.sagepub.com/doi/full/10.1177/17298806221118865
- Android MediaProjection guidance: https://developer.android.com/media/grow/media-projection\n- Chromium Android ScreenCapture implementation (YUV preference and RGBA fallback): https://chromium.googlesource.com/chromium/src/+/8c6cff65cbe641a213c46a086fd7efb939b0e355/media/capture/content/android/java/src/org/chromium/media/ScreenCapture.java
- OpenCV Android performance guidance: https://opencv.org/android-best-practices/

## Current capture blocker\n\nThe user's latest Nubia Focus 2 report showed `RGB=0..0` and `alpha=0..0` for an RGBA_8888 ImageReader frame despite internally consistent 1600x720 dimensions, 4-byte pixel stride, 6400-byte row stride, and 4,608,000-byte buffer limit. This points away from a simple stride arithmetic issue and does not prove whether the producer returned blank content or the device's capture path rejected/blanked the source. The YUV-first change is a technically grounded compatibility attempt, not proof of a device-specific fix. Protected (`FLAG_SECURE`) content must remain uncaptured.\n\n## Final acceptance gate

CI tests/build must pass on the final commit. The project is not fully validated until one consolidated real-device session checks:
1. Table quadrilateral on more than one table colour/theme.
2. Cue-ball identity and the full visible ball count.
3. All six pocket positions and confidence.
4. Cue-stick direction while the stick moves and while it is held still.
5. Overlay alignment and correct collision/direct-pocket segments.
6. Portrait/landscape changes, background stability and a longer session.

No 100% accuracy claim is made. PoolGuide is an assistive visual guide; it does not automate aiming, touching or shooting.
