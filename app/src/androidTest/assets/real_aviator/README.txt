Real Aviator emulator fixture inputs

These are 15-second excerpts from the three original user-supplied gameplay videos,
not synthetic or AI-generated screens. They are encoded for reliable playback on
the Android 8.1 emulator: H.264 Baseline, yuv420p, 2 fps, no audio, fast-start MP4.
To keep the instrumentation APK small, excerpts are scaled to 96–160 pixels wide
(portrait aspect ratios retained; the landscape clip is letterboxed to 16:9).

Source offsets and manually checked first visible FLEW AWAY positions:
  massive100x.mp4  source +68s   marker +5.2s
  strategy.mp4     source +246s  marker +8.0s
  bigwin.mp4       source +81s   marker +3.6s

Replace all three files in this directory together using
real-aviator-emulator-fixtures-android81.zip. The test checks every MP4 is at least
3 KB and has a 15-second duration before playback, so stale or truncated assets
fail early with a useful message instead of Android's opaque MEDIA_ERROR_UNKNOWN.

These compact clips verify real-video playback and display-capture pipeline ingestion.
Their reduced resolution and 2-fps sampling are NOT suitable for detector accuracy,
warning-timing, or round-consistency calibration. Use the original full-resolution
recordings for final warning-timing assessment.
