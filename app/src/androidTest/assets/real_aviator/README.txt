Android 8.1 real-video replay — no-upload default

Default CI runs the real-video emulator smoke test using the MP4 already committed
in this repository:

  real_aviator/massive100x.mp4

This is a 15-second bundled gameplay excerpt. Its round-end marker is 9,500 ms
into the excerpt (the source recording offset was 20,000 ms). The excerpt exercises
the actual playback and capture path:

  MediaPlayer/TextureView
    -> visible Android emulator display
    -> MediaProjection / ImageReader
    -> ScreenMonitorService
    -> existing OCR and visual detector

No user upload, Library transfer, ZIP assembly, or direct download is required
for the default Android 8.1 smoke run. GitHub Actions uses the committed asset.

IMPORTANT — SCOPE OF THE DEFAULT RUN

The bundled excerpt contains one annotated round. It is a diagnostic smoke test,
not the 55-round warning-accuracy acceptance test. Its report records the RED
event count, warning lead time, visual samples, and missed/extra event fields.
The smoke-mode report is explicitly labeled SMOKE_DIAGNOSTIC. It must never be
described as 55/55 or as proof of 100% warning consistency.

The two other legacy MP4 assets are not used by this test: their available
committed excerpts end before the old full-round marker positions. They must not
be counted as completed rounds.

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
