Real Aviator emulator replay fixtures

The three bundled MP4 files are compact diagnostic excerpts from the supplied recordings.
They are low resolution (approximately 96–160 pixels wide) and 2 fps. They can verify
that the Android 8.1 emulator displays video and that MediaProjection/ImageReader feeds
the production ScreenMonitorService, but they are not suitable for warning-accuracy
claims or timing calibration.

The replay test distinguishes diagnostic footage from accuracy footage using the
source video's encoded dimensions. Diagnostic excerpts still run through the same
production capture and detector path; the test records telemetry but does not fail or
pass warning accuracy from footage that is too small to identify the Aviator screen.

For an accuracy run, replace/add the corresponding full-resolution source recordings
and manually annotate EVERY FLEW AWAY endpoint in each recording in the Fixture
markersMs array in RealAviatorVideoReplayTest.kt. The markers must be strictly
increasing, inside the clip, and there must be at least two annotated rounds per
full-resolution recording. Marker times are clip-relative milliseconds, not source-file
wall-clock times. Each marker represents one independently audited round; the test does
not extrapolate or invent missing marker positions.

Scoring is performed only on RED timestamps emitted by the production
ScreenMonitorService. The annotation markers are used only by the test oracle.
For each round interval, the oracle requires exactly one RED within 350–2,000 ms
before its own FLEW AWAY marker. It reports missed rounds, duplicate/extra RED
events, and out-of-window warnings. Reference annotations are never fed into the
production detector and never force a warning.

A valid accuracy pass requires:
- full-resolution footage and at least two manually annotated rounds per recording;
- detector identity, live-round, and warning-scoring gates observed during replay;
- exactly one production RED inside the configured lead window for every round;
- zero missed rounds, zero extra RED events, and no warning outside its round window.

A build, a successful playback, or a diagnostic-only replay is not an accuracy pass.
