# Animation engine

Use a deterministic, pure Kotlin timeline with integer microseconds. Tracks target stable scene entity IDs and properties: translation, rotation quaternion, scale, camera, focus, lights and opacity. Keyframes sorted by time; duplicate timestamp replacement is explicit. Interpolate vectors linearly or bounded cubic easing, quaternion via shortest-path SLERP, discrete values as step. Normalize rotations and reject nonfinite values. Evaluate at exact frame times, independent of wall clock or preview FPS.

## Motion mode

Prefer rotation-vector or game-rotation-vector sensor; remap coordinates for display rotation, capture reference quaternion on recenter, clamp relative tilt and smooth using time-based filter. Register while active only. Missing sensor or denied/disabled mode leaves manual orbit functional. Record motion samples only when user starts a recording; resample to timeline with explicit timebase. Preview sensor changes never leak into frozen export.

## Acceptance

Tests for endpoints, quaternion sign equivalence, seek/reverse, duplicate keys, zero duration, interpolation across 180 degrees, screen rotation and sensor absence. Sample 300 frames twice and compare evaluated transforms exactly or by documented floating-point tolerance. Reduced motion mode disables automatic motion; all controls have manual alternatives.
