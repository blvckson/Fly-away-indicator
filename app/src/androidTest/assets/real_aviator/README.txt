Real Aviator emulator diagnostic fixtures

These three bundled MP4 files are short diagnostic excerpts from the original user-supplied
recordings. They are not full-round or timing-calibration footage. They are stored at
low resolution (approximately 96–160 pixels wide) and 2 fps to keep the instrumentation
APK small and compatible with the Android 8.1 emulator.

Each clip has its own duration. The instrumentation test reads the duration from the MP4
metadata and validates each manually marked FLEW AWAY position against that clip's own
timeline. It must not assume that all Aviator rounds, or all test clips, have equal
length.

Source offsets and local fly-away marker positions:
  massive100x.mp4  source +68s   marker +5.2s
  strategy.mp4     source +246s  marker +8.0s
  bigwin.mp4       source +81s   marker +3.6s

These excerpts are useful only for checking basic video playback, capture-path operation,
round-state transitions and diagnostic telemetry. Their reduced resolution and frame
rate are insufficient for reliable aircraft recognition or warning-time calibration.

Final detector validation must replay the original, uncompressed user recordings at
their source frame rate and resolution, with every observed round independently
annotated. A valid accuracy pass requires exactly one RED warning inside the agreed
pre-end lead window for every annotated round, no missed rounds and no duplicate RED
events. A successful APK compilation or playback test alone is not an accuracy pass.
