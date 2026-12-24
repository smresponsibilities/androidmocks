# Animation engine

The runtime camera track is a deterministic pure-Kotlin evaluator using integer microseconds, bounded to 60 seconds and 120 keyframes. Keyframes are sorted with unique timestamps; `upsert` explicitly replaces a duplicate timestamp. Camera yaw follows the shortest angular path, while pitch and distance interpolate linearly. Exact integer-time samples do not depend on wall-clock time or preview frame rate. Other entity/property tracks and quaternion SLERP remain future engine work.

## Motion mode

The optional Android adapter prefers the rotation-vector sensor and falls back to the game rotation vector. It remaps coordinates for the current display rotation, captures a reference quaternion on the first active sample or recenter, clamps relative tilt to the manual camera range, and smooths with sensor timestamps. Registration follows the activity lifecycle and is active only while the user enables motion mode. If no sensor is available, or motion is disabled, the manual camera sliders remain available.

Sensor-driven preview poses are not added to the timeline unless the user starts recording. Recording samples the current camera pose every 500 ms against a monotonic elapsed-time origin; the resulting timeline remains deterministic when scrubbed or sampled later. Recording stops when the app leaves the foreground, reaches the timeline end, or reaches the keyframe cap; leaving the foreground saves the final pose when keyframe capacity allows. Sensor values are not logged or sent off-device.

## Acceptance

JVM tests cover endpoints, deterministic repeated samples, duplicate-time replacement, empty/single-keyframe tracks, keyframe bounds/cap, shortest-yaw interpolation and motion-filter recentering, quaternion sign equivalence, rotation-matrix conversion, time-based smoothing and tilt clamping. Instrumentation tests cover display-axis mappings, an injected missing-sensor fallback, and motion/timeline controls. Physical sensor orientation, prolonged recording, process-kill timing, accessibility/reduced-motion behavior and the complete engine acceptance matrix remain unverified; do not treat emulator checks as hardware evidence.
