Android 8.1 real-video replay — no-upload default

Default CI runs the real-video emulator smoke test using a compressed real
gameplay round bundled as a Base64 text asset:

  real_aviator/B_R01_12p75x_smoke.mp4.parts/part00.txt ... part03.txt

Instrumentation joins the four Base64 text parts and decodes them to a
144x256, 5-fps H.264 clip before playback.
It starts during a verified live flight and has a template-matched FLEW AWAY
title at 9,800 ms (±100 ms). It is a one-round OCR/arming diagnostic, not a
full-55 acceptance fixture. The excerpt exercises the actual playback and capture path:

  MediaPlayer/TextureView
    -> visible Android emulator display
    -> MediaProjection / ImageReader
    -> ScreenMonitorService
    -> existing OCR and visual detector

No user upload, Library transfer, ZIP assembly, or direct download is required
for the default Android 8.1 smoke run. GitHub Actions uses the committed asset.

IMPORTANT — SCOPE OF THE DEFAULT RUN

The bundled excerpt contains one annotated live-round sample. The instrumentation
requires at least one verified OCR chart multiplier and confirms that the service
arms the live-round warning-scoring path. The report records RED count, warning
lead time, OCR identity samples, active/scoring samples, frame telemetry, and
missed/extra event fields.

The smoke-mode report is explicitly labeled SMOKE_DIAGNOSTIC. It must never be
described as 55/55 or as proof of 100% warning consistency. Its single mid-flight
sample does not demonstrate round-start detection, short/medium/long coverage,
or pre-fly-away timing acceptance.

55-round acceptance target (not currently exercised by the default workflow)

  - 55 unique, completed real rounds across sources A=10, B=4, C=41
  - exactly one RED warning for every round (55/55)
  - each warning 350–2,000 ms before an independently verified FLEW AWAY event
  - no missed rounds, duplicate alerts, early warnings, or post-end warnings
  - results split by short, medium, and long rounds and by recording/layout

The existing 55-round annotations were manually marked at approximately ±1 second.
That uncertainty cannot certify the 350 ms timing boundary. Frame-accurate or
independently OCR-confirmed end markers are required before timing acceptance.
A smoke run is never a substitute for that evidence.
