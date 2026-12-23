# Image export

Freeze scene and requested dimensions. Render offscreen using the same camera/material pipeline; asynchronous readback with explicit stride, orientation and color format. PNG supports transparent background; JPEG requires explicit opaque background and quality. The prototype exposes an opaque/transparent PNG choice: transparent output clears the background to alpha zero and excludes the preview-only focus-plane guide; opaque output uses the selected background preset. Offer aspect presets 1:1, 4:5, 3:4, 9:16, 16:9 and custom bounded dimensions. Start at 1080p-class sizes, query maximum texture/target sizes and estimated memory before 2K/4K or larger. No guaranteed 3x export until tested.

## Output transaction

Render → encode to private temporary file → validate dimensions/format → publish using MediaStore pending item on supported API or user-selected document URI → clear pending only on success. On older API use appropriate document picker fallback. Delete partial output on cancellation/failure when possible, disclose cleanup failures. Do not retain unnecessary EXIF or source path. For transparent PNG use correct straight-alpha encoding and test against contrasting backgrounds.

## Acceptance

Exact dimensions, correct corners/rotation, no unexpected padding, readable device screen, transparency checkerboard and no alpha fringe. Simulated low storage and cancellation leave no visible partial output. Match preview geometry on all supported aspect ratios. Repeated exports release readback buffers.
