# M0 video timing oracle

A standalone Python standard-library reference implementation for B08 feasibility and B11 future export verification. It implements the existing [video export](VIDEO_EXPORT.md) and [pipeline](VIDEO_PIPELINE.md) contracts for unity-speed, hold-last VFR source selection. This is not application code, a codec, a synthetic video, or proof of rendering. Python integers deliberately avoid overflow; future Kotlin code must check its arithmetic independently.

The frame count is ceil(durationUs * numerator / (1000000 * denominator)), with zero duration yielding zero frames. For a nonempty trim, the timestamp of frame n is floor(n * 1000000 * denominator / numerator). Only timestamps strictly before trim duration are emitted. Select the last decoded sample at or before trimStartUs + outputPtsUs, including a predecessor before the trim start. If that predecessor is missing, fail rather than guess. Source times must be sorted, unique and nonnegative. Actual codec extraction needs to normalize any signed/container offsets explicitly before calling this oracle. Duplicate source identities due to held VFR frames are valid; output IDs must remain unique and sequential.

## Local verification

    python3 -m unittest discover -s tests -p test_video_timing_oracle.py -v

Create source.txt with one presentation timestamp per line, e.g. 0, 19000, 78000, 200000 on separate lines. Generate a reference table:

    python3 scripts/video_timing_oracle.py --fps-num 25 --trim-start-us 30000 --trim-end-us 150000 --source-pts source.txt --generate expected.csv

The CSV columns are frame_id, pts_us, source_pts_us. Future hardware test tooling must recover frame_id and source_pts_us from independently burned-in decoded pixel markers, and pts_us from the demuxed presentation timestamp. Sort into presentation order if decoding emits a different order. Verify against the independently extracted observed.csv:

    python3 scripts/video_timing_oracle.py --fps-num 25 --trim-start-us 30000 --trim-end-us 150000 --source-pts source.txt --verify observed.csv

Default tolerance is zero. A justified explicit timestamp quantization tolerance of at most 1000 microseconds and an explicit nonnegative container start offset may be supplied; the verifier still rejects nonmonotonic presentation timestamps and mismatched frame IDs. Do not automatically align to the first observed timestamp or pass generated expected.csv as measured evidence.

## Remaining experiments

Actual synthetic video generation and pixel-marker extraction, encoder timing bridge, color and transform correctness, muxing, cancellation, and physical Adreno/Mali tests are separate. No route is accepted and no B08 gate is closed by these unit tests. Audio, variable playback speed, looping, signed media timestamps and project editing are outside this bounded M0 tool. Rollback: remove this script, its tests and this document.

## Software H.264 roundtrip experiment

Run `python3 -m scripts.video_marker_roundtrip --output /tmp/new-video-oracle` with FFmpeg and ffprobe installed (output directory must not exist). Encode synthetic grayscale frames using libx264, then independently recover frame identities and source-sample identities from decoded pixels using CRC-protected binary cells. Read actual frame PTS and stream time base using [ffprobe](https://ffmpeg.org/ffprobe.html), not the encoder input table. Require exact oracle matches at 30 fps and 30000/1001 fps, including observed B-frames for the fractional-rate test. The fixture marks irregular source sample identities but is not a decoded VFR source. This experiment only tests a host software encoder/decoder and the measurement method; Android MediaCodec, Filament, real source VFR decode, and physical GPU gates remain open. CI uses the runner-provided FFmpeg build and prints its version; encoded bytes are not asserted reproducible across versions.
