# PoseKit competitive comparison and blind acceptance

2026-12-06. Do not confuse a public-reference audit with a controlled blind comparison.
Sources: [PoseKit App Store](https://apps.apple.com/in/app/posekit-quick-3d-mockup/id6809371445),
[October 20, 2026 third-party walkthrough](https://dailydesignchallenge.com/breakdowns/posekit/).
AndroidMocks actual evidence: [S5 native run](https://github.com/smresponsibilities/androidmocks/actions/runs/47659349732),
[S4 gate](S4_RELEASE_ACCEPTANCE.md), [S5 preparation](S5_AVC_PREPARATION.md).

## Evidence-qualified product audit

| Dimension | AndroidMocks | PoseKit public evidence |
| --- | --- | --- |
| Device range | Original generic phone/tablet/slab, five finishes | Named iPhone 17 family and finishes |
| Camera | Authored motion timeline with holds/easing, precision controls | Saved poses, camera/gesture controls, motion |
| Focus | Presets; physical equivalence unverified | Adjustable focus placement, range, strength and angle |
| Look | Procedural environments, palette, glare, contact shadows | Preset studio scenes and backgrounds |
| Still output | Emulator-verified PNG/JPEG; alpha PNG | PNG/JPEG, up to 3x |
| Video input | S6 pending | Recording import and trim; screen-recording indicator removal advertised |
| Video output | Candidate 720/1080, silent AVC 30 fps; API36 native passed | AVC/HEVC alpha, up to 2K/60 fps advertised |
| Product experience | Editor, motion inspector, still export, candidate video dialog | Observed guided onboarding, responsive panels, easy saved poses, unified share options |
| Privacy | Offline app policy and packaging audited | On-device processing advertised |

PoseKit has stronger demonstrated workflow polish and broader advertised media/export options.
AndroidMocks is not proven equivalent in photorealism, speed or ease of use. Engineering
evidence is not a consumer-quality score. Current video test uses a small generic phone
with a checkerboard screen; this is useful for correctness but not a comparable hero render.

## Blind still protocol (not executed against PoseKit)

Use a shared original screenshot, opaque neutral background, closest available phone
shape and finish, front and 3/4 angles, matched device footprint and identical canvas
dimensions. Use no depth of field for baseline; compare optional artistic blur separately.
Capture actual exported PNGs, not editor screenshots or promotional composites.
Record hardware, app/build version, settings, output size, source screenshot hash and
time-to-export before hiding labels. Use original pixel dimensions and sRGB workflow.
If ICC profiles differ, normalize both with a documented color-managed process first.

Run `python3 -m scripts.blind_mockup_pair <first.png> <second.png> <review-dir> <private-key.json>`.
The script requires matched dimensions and opaque images, randomizes A/B, strips metadata
without changing pixels and creates a scorecard. Keep private key out of reviewer folder.
Avoid obvious product branding in test input, but do not remove branding from exports.
Different physical device shapes may make perfect blinding impossible; record guesses.
Have independent reviewers score six axes 0-5 before revealing identities; record raw
scores and disagreements. No fabricated scores, no automatic winner from missing evidence.
For video, repeat with the same screenshot and 3-second movement, matched output dimensions
and FPS. Review first/middle/last frames plus full playback; compare exact frame timing,
clarity, judder and visual continuity. Measure task time on real devices separately;
do not compare emulator latency to iPhone hardware.

## Shipping implications

1. Preserve S4 physical gate and release still Studio independently.
2. S5: finish capability-aware admission and supported-profile certification, robust
   cancellation, actual longer clips with imported screenshots and UI journey evidence.
   Do not change historical API26 failed matrix without explicit scope review.
3. S6: prioritize imported screen recording, trim and frame identity over speculative codecs.
4. S7: validate physical frame quality and motion; tune hero framing and materials against
   matched captures. Defer HEVC alpha/60fps/2K and expanded device catalog until evidence
   justifies them. No copying of PoseKit's assets, branding, or distinctive UI.

This detached work introduces no native workflow or branch changes and does not certify
the prior capability-aware candidate. Public PoseKit screenshots are reference only;
no matched PoseKit original exports were obtained, no hands-on performance measured.

## Imported-screen hero benchmark candidate

MockupHeroVideoTest adds original neutral Field Notes UI as a 708x1536 opaque PNG and runs the real PhotoImport.decode -> CONTAIN fit -> FrozenVideoScreen -> Route A path, exact FHD portrait, 90 frames over three seconds. Candidate front distance .72 of home (bounded), smooth 24-degree yaw / -9-degree pitch / -5-degree roll, warm light, titanium finish, charcoal background, no focus blur. Explicitly a benchmark camera, not a changed production default. Retains input PNG, output MP4, source/fitted/video SHA-256, authored settings and extracted front/middle/hero PNGs, with nonuniform luma and visible green-content checks. Native extraction is approximate visual evidence only; host independent exact PTS/decode required. Shared screenshot can be imported into PoseKit for controlled future comparison. Separate API29+ test, not wired into smoke, not executed and not a waiver of legacy S5 portrait failure. Do not claim improved composition until real renders reviewed. No new branch/CI, no production renderer or default camera change.

## Independent hero clip verification

Run `python3 -m scripts.hero_video_oracle <hero-video-evidence-directory>` on the actual instrumentation bundle. The host checks source and video SHA256, manifest dimensions and duration, one silent AVC stream, zero rotation, initial keyframe/no B frames, exactly 90 frames and floor(i*1e6/30) PTS. Independent FFmpeg RGB decode samples every frame at 96x96, checks visible contrast and green source content, and reports adjacent-frame differences during holds and motion. These metrics are descriptive, not exact pose identity or calibrated visual quality. Five synthetic regression methods cover malformed timing, missing/blank frames, static/missing content, audio/rotation and positive motion. No actual hero export or PoseKit capture has been obtained. No CI or branch changes.

## 2026-12-08 actual AndroidMocks-side evidence

Run 76 (48110683077, 321d36a) includes API26/API36 matched default-framing captures, original three-device rear renders and real editor/export evidence. Height gain 15.37% and 15.33%, unclipped, versus prior camera; this is not a matched PoseKit render comparison. The API36 compact Video action test failed, while minified 640px transparent PNG and 200% font checks passed. Candidate test-only fix f29109a, run 48120689862 pending. Use the actual archives 16191817882 and 16191898561 as AndroidMocks baseline; no external competitor exports, reviewer scores or physical timing yet. Review landscape tablet footprint and rear highlight structure first. PoseKit 1.5.0 changelog expands ambient/HDR/HEVC capabilities; keep them separately gated from initial release.

## Run 81 actual visual corpus and next controlled matrix

Verified downloaded API36 ZIP 16216918756 sha256 e6fedc76f949a8ebcb52b76baa35e02b0805135213124116c546ead41ef56012. Actual hero-video instrumentation OK (2 tests), elapsed 199.187s, original Field Notes 720x1280 export matrix of 12 stills. Inspected all twelve plus editor/landscape/font200 captures. Front and hero screen readability is good; metal side edges and especially rear highlight variation remain visually underdeveloped. Existing rear angle is 160 degrees/-8 degrees, i.e. oblique, not straight. Extend existing flagshipMatchedStillTurntable to 24 images (eight per device): preserve all four baseline views, add exact side and straight rear, same oblique rear with EDGE instead of WARM, same oblique rear with SILVER instead of TITANIUM. Variants reset light/finish per capture, no production default or renderer change. Preserve original screen marker requirements for front/middle/hero, not an impossible demand on side/rear. Preserve shadow/glare and video tests. Host verifies all new PNGs with exact dimensions, opaque alpha, unique decoded RGB hashes and nonflat luminance; report descriptive metrics only. Historical baseline verifier passed all 12 real older outputs. Host synthetic validation tests passed 3/3 twice; exact blobs 271259c4d378288ea0b45da83bc17536316419c9 and 72076291d2a02d61f35a8bbaaff03b06dbbbbf0e. Existing 300s hero timeout retained; additional native workload needs actual timing verification. No selected optical winner until actual renders exist; no PoseKit matched exports.

## Sharpness/asset evidence protocol
See [graphics audit](GRAPHICS_PRODUCT_AUDIT_2026-12-09.md#v0-sharpness-protocol). Freeze hashes, camera, source and output. Require DOF-off native 1536×2048 PNGs, original 100% text/rail/lens crops, front/hero/side/rear/macro/landscape, transparent on both backgrounds, 3-second clip. Compare one variable at a time. Keep public-reference assessment separate from controlled blind matched original exports. No numeric art score, no claim of PoseKit performance.
