# PoolGuide development status

## Phase 1 — live capture and cue-ball candidate detection
- [x] Android 16 MediaProjection live capture has passed a real-device smoke test on Nubia Focus 2.
- [x] Live frame and candidate scan have been observed on-device.
- [x] White candidate detector no longer assumes a green table.
- [x] CI unit tests and debug APK build passed in workflow run 48874679131 (commit b33bf5c6c5bc89e08e85b6ff78b34585e35fc2c1).
- [ ] Cue-ball identity and accurate table bounds are not yet verified on-device.
- [ ] Different table colours/styles and multiple table positions still require real-game verification.
- [x] Add perspective homography helper to map four detected table corners into canonical table coordinates; corner detection is not yet integrated.
- [ ] Long-session/background stability still requires device testing.

## Phase 2 — cue-stick detection and direction tracking
- [x] Direction geometry and temporal smoothing core implemented.
- [x] Experimental shaft-colour line proposal detector integrated into live capture.
- [x] Portrait-screen angle correction, stronger proposal selection and multi-frame stability gate implemented.
- [x] Synthetic straight-line, diagonal-line, scattered-noise and invalid-dimension tests included in CI.
- [x] CI tests and debug APK build passed in workflow run 48874679131.
- [ ] Cue-stick pixel recognition is still heuristic and not verified on real gameplay.
- [ ] Current detector uses a colour mask and radial scan, not temporal optical-flow / frame-difference tracking; this is a known reliability gap.
- [ ] Direction accuracy, false-positive rejection and stability across table themes require device testing.

## Phase 3 — trick-shot geometry and guideline calculation (in progress)
- [x] Initial 2-D shot-path calculator: first ball collision or cushion contact.
- [x] Initial equal-mass, frictionless collision direction approximation.
- [x] Unit tests for straight collision, missed-ball cushion contact, direction normalization and invalid zero direction.
- [x] Add direct pocket aiming via ghost-ball contact point.
- [x] Add one-cushion bank-shot reflection and cushion intersection geometry.
- [x] Add ordered multi-cushion bank-shot path planning with geometric feasibility checks.
- [ ] Connect detected ball centers and tracked cue direction to the geometry engine.
- [ ] Validate path predictions against actual gameplay and tune table/ball geometry.

## Phase 4 — transparent guideline overlay (initial implementation)
- [x] Add an optional Android application-overlay service with non-touchable transparent drawing.
- [x] Add user controls to grant overlay permission, show the cue-direction guide, and hide it.
- [x] Connect stable experimental cue-direction output to the overlay's cue marker and forward ray.
- [x] Correct overlay ray Y-axis aspect-ratio conversion for landscape/portrait screen geometry.
- [ ] Verify overlay alignment, permissions and draw-over-game behavior on the user's Nubia device.
- [ ] Extend the overlay from a cue-direction ray to object-ball collision and pocket-path guides after reliable ball/table detection is connected.

## Final combined test preparation (2026-12-11)
- [x] Register `GuidelineOverlayService` in AndroidManifest; the overlay class was present but its service declaration was missing, which would prevent Android from starting it.
- [ ] Verify the overlay service can start with permission on Nubia Focus 2 and aligns over the game.
- [ ] One consolidated real-device test still required for live cue-ball/stick accuracy, overlay alignment, landscape/portrait orientation and session stability.

## Research-based implementation notes (2026-12-11)
- Pool-vision research supports a pipeline of table-bed/rail region detection, circular ball detection (e.g. Hough circle transform), local ball-colour/brightness checks, cue detection near the cue ball, and temporal motion tracking. It does not support relying on a global white-pixel scan alone.
- For arbitrary table themes, table localization must use rail/border geometry and perspective calibration rather than a green-felt threshold. `TableCalibration` now provides the four-corner homography mapping primitive, but the live corner detector and its confidence checks remain unimplemented.
- The current app still detects only white-ball candidates; it does not yet detect every object-ball center or pocket center. Therefore the collision/pocket calculators cannot truthfully draw a live shot plan yet.
- Cue direction should be estimated from a fitted long-axis line in a cue-ball-centered region, then confirmed across frames; static UI lines and reflections must be rejected. Current cue-shaft mask/radial scan remains experimental and lacks temporal motion evidence.
- The next integration gate is a real image detector that emits: table quadrilateral, cue-ball center/radius, object-ball centers/radii, pocket centers, and cue-axis/confidence in one calibrated coordinate system. Only then should `ShotPathCalculator` / `PocketShotPlanner` feed the overlay.
- Research references: Park & Park (2022), *Intelligent Carom Billiards Assistive System*, DOI 10.1177/17298806221118865; Sousa et al. (2016), *Augmented reality system to assist inexperienced pool players*, DOI 10.1007/s41095-016-0047-3; Android MediaProjection API reference.

## Completion rules
Phases 1 and 2 are not declared complete until cue-ball identity and cue-stick direction are verified on the user's real device in gameplay. CI passing proves source tests and APK compilation only; it does not prove live visual accuracy. Phase 3 now includes initial collision, direct-pocket, one-cushion and ordered multi-cushion bank geometry with synthetic unit tests. Phase 4 has an initial cue-direction overlay, but Phase 3 is not yet connected to reliable object-ball/table detections, and full pocket/collision paths are not yet drawn. No complete spin/friction simulation is implemented. The app does not control gameplay.


## Candidate false-positive correction (2026-12-11)
- Latest Nubia landscape report showed the highest-ranked candidate at x=90%, y=5%, with most other candidates at y=8–10%; these are consistent with HUD/status-bar regions, not confirmed table balls.
- [x] Add a conservative central gameplay-band gate (x 3–97%, y 14–90%) before candidate ranking to suppress obvious screen-edge HUD candidates.
- [x] Add unit tests for top/bottom HUD rejection, central-band acceptance, edge rejection and non-finite coordinates.
- [ ] This gate is only a screen-space heuristic, not true table/rail localization. It may reject a ball if the game layout places the table outside this band.
- [ ] Actual table quadrilateral/bed detection remains the required next step; no cue-ball identity is claimed.

## Integrated OpenCV live-vision and guideline pass (2026-12-11)
- [x] Add official OpenCV Android AAR 4.10.0 from Maven Central (Apache-2.0); package only arm64-v8a and armeabi-v7a native ABIs.
- [x] Add downsampled, color-independent grayscale/Canny contour pipeline to propose a four-corner table quadrilateral. This does not rely on green felt.
- [x] Restrict legacy white-ball components to the detected quadrilateral when OpenCV returns a table candidate; retain conservative screen-band fallback if no table quad is found.
- [x] Add Hough-circle detection for object-ball candidates inside the table ROI and brightness-based cue-ball proposal; suppress circles near the six pocket regions to reduce pocket-hole false positives.
- [x] Add six pocket candidate localization around table corners and side midpoints using local dark-pixel centroids and confidence evidence. Pocket seeds are geometry-based; this is not yet a guaranteed independent pocket-hole detector.
- [x] Add Hough line proposal near the cue-ball candidate; orient the axis from the farther shaft endpoint toward the cue ball.
- [x] Add a three-frame circular-angle temporal stability gate for the OpenCV cue-axis proposal.
- [x] Connect detected ball centers, estimated six pocket centers and stable cue axis to LiveShotEngine, ShotPathCalculator and PocketShotPlanner for first-collision / direct-pocket guidance.
- [x] Add inverse homography mapping for converting calculated table-space points back to screen-space overlay coordinates.
- [x] Extend the non-touchable overlay to draw cue ray, cue-to-ghost-ball segment and object-ball-to-pocket segment when the live engine supplies a proposal.
- [x] Add unit tests for temporal cue-axis stability, live geometry bridge and inverse perspective mapping.
- [x] CI unit tests, debug APK build, APK verification and artifact upload passed in workflow run 48882067021 (commit 7d98d9745fc00999eb17cb72fa3e07c475331f92).
- [ ] Validate actual table-corner, circle, pocket and cue-axis detections on the Nubia Focus 2 with the game visible. CI cannot prove live visual accuracy.
- [ ] Confirm cue-ball classification against the plain-white cue ball across lighting, reflections, and multiple table themes.
- [ ] Confirm all six pocket centers against actual game pockets; dark-pixel confidence may be confused by rail shadows or theme graphics.
- [ ] Confirm object-ball circle count and false-positive rate in a full live table scene.
- [ ] Validate overlay alignment and direct-pocket/collision line accuracy in the game. The geometric model still omits spin, throw, speed and friction, and the live planner currently prioritizes direct-pocket alignment rather than complete bank-shot selection.
- [ ] Validate multiple table colours/styles and portrait/landscape layout in real gameplay. No theme-wide accuracy claim is made.

## Current honest completion gate
The software pipeline is now integrated and its JVM tests plus Android debug build pass. The seven requested development items have implementation work in place, but actual pocket-hole confirmation, live-game accuracy, overlay alignment, and multi-theme validation remain device-validation gates. Do not mark the project fully complete or hand over this build as final until those checks pass.
