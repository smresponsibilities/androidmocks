# ADR 0005: CI-runnable renderer prototype

Status: accepted for the first mockup-studio prototype; does not close M0 or select a production backend.

Context: a usable vertical slice needs a genuinely three-dimensional generic device, a screenshot texture, lifecycle control and a PNG export path that CI can exercise without proprietary assets or hardware access.

Decision: implement the prototype with Android OpenGL ES 2.0. It renders an original rounded slab mesh with a textured, UV-mapped screen and uses an offscreen framebuffer for the 1080 × 1920 readback. Compose owns controls and import/export UI; the GLSurfaceView renderer thread exclusively owns GL state. The synthetic A/B/C/D fixture provides orientation evidence in tests.

Alternatives: Filament remains the preferred PBR candidate and must still pass the Adreno/Mali, alpha-readback and resource-lifetime gates in M0. Compose-only transforms were rejected because they would be a fake 2D replacement for the 3D scene. This prototype intentionally avoids adding an unverified native renderer dependency before hosted CI can build and launch the app.

Limitations: emulator smoke tests do not establish physical GPU compatibility, sustained 1080p performance, thermal behavior, PNG readback correctness on all vendors, or production suitability. Do not advertise supported-device claims until the physical gates and image-output acceptance tests have evidence.
