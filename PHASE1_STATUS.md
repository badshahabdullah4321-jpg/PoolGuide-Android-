# PoolGuide development status

Updated: 2026-12-11

## Current implementation

- [x] Android MediaProjection capture and foreground service; real-device smoke test previously passed on Nubia Focus 2 / Android 16.
- [x] OpenCV 4.10.0 Android AAR (Apache-2.0), local on-device processing only; native APK ABIs restricted to arm64-v8a and armeabi-v7a.
- [x] Table-bed candidate detection from grayscale edges, external contours and four-corner polygon geometry. No green-felt threshold is used. Candidates are constrained by pool-table-like aspect ratio and minimum dimensions.
- [x] Perspective calibration maps the detected playing area into a 2:1 canonical pool-table coordinate space (not a square). Inverse mapping returns calculated guide points to screen coordinates.
- [x] Hough-circle detection proposes all visible ball centers/radii within the table ROI; pocket-neighbour exclusion reduces false circles.
- [x] Cue-ball classification uses mean HSV saturation/value over the interior disk of each detected ball. It favours a bright, low-saturation, plain-white ball rather than a single white highlight.
- [x] Six pocket positions are seeded from the four table corners and the two long-rail midpoints, then locally adjusted using dark-region centroids and assigned visual-evidence confidence.
- [x] Cue-stick axis proposals use Hough line segments near the white cue-ball candidate. A segment must terminate near the ball edge, extend away from it, and pass a radial-alignment test; this helps reject a line that starts at the ball centre.
- [x] Cue-axis direction is temporally stabilized across three consecutive frames with circular-angle averaging and sudden-jump rejection.
- [x] Visible ball detections are associated across consecutive frames using pixel-space distance and appearance similarity, then position-smoothed; stale tracks expire after missed frames.
- [x] Live detections are passed to the shot engine. Direct-pocket suggestions require a first-collision match, pocket visual evidence, an in-table ghost-ball position, and an unobstructed object-ball-to-pocket path.
- [x] Overlay draws the cue direction and available cue-to-ghost-ball / object-ball-to-pocket segments. It clears the old cue ray when the live visual lock is lost.
- [x] Unit tests cover table homography and inverse mapping, 2:1 geometry, cue-ball white-vs-colour classification, ball association/smoothing, cue-axis temporal stability, live shot geometry and weak-pocket-evidence rejection.

## Important limits (do not mark as proven)

- Table corners are computer-vision candidates from the largest plausible edge quadrilateral. A full live match with multiple table themes is still needed to verify that the chosen quadrilateral is always the playing surface.
- Ball circles are Hough proposals; occluded, overlapping or blurred balls can be missed or duplicated.
- Pocket positions are geometry-derived candidates with local dark-region evidence, not six independently recognized pocket-hole objects. Theme graphics and rail shadows can affect confidence. The shot engine refuses to use weak-confidence pockets.
- Cue-stick detection is an edge-line proposal near the cue ball, not a trained stick detector. The three-frame lock improves stability but must be checked against the game's aiming guide, stick skins, highlights and different table themes.
- Shot prediction is geometric and simplified. It does not model spin/English, speed, throw, friction, ball restitution variations or all multi-cushion outcomes. The live overlay currently prioritizes a clear direct-pocket line and otherwise shows the first collision/cushion estimate.
- Overlay permissions, pixel alignment, thermal/performance behaviour and long-session stability must be checked on the actual Nubia Focus 2. CI cannot test another device's screen composition.

## Final acceptance gate

The code pipeline is integrated and will be considered build-ready only after CI passes on the final commit. The project is not fully validated until one consolidated real-device session checks:
1. Table quadrilateral on more than one table colour/theme.
2. Cue-ball identity and the full visible ball count.
3. All six pocket positions and confidence.
4. Cue-stick direction while the stick moves and while it is held still.
5. Overlay alignment and correct collision/direct-pocket segments.
6. Portrait/landscape changes, background stability and a longer session.

No 100% accuracy claim is made. PoolGuide is an assistive visual guide; it does not automate aiming, touching or shooting.
