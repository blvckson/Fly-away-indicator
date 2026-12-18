Real Aviator emulator fixture inputs

IMPORTANT: The first fixture pack used by this branch contained invalid/truncated
MP4 excerpts. Replace all three MP4 files in this directory with the matching files
from real-aviator-emulator-fixtures-fixed.zip before running the Android 8.1 emulator.

Required files:
  massive100x.mp4
  strategy.mp4
  bigwin.mp4

The corrected clips are 15-second excerpts from the original user-supplied videos,
encoded as H.264 Baseline, yuv420p, 5 fps, no audio, with fast-start MP4 metadata.
Source offsets: massive100x=68s, strategy=246s, bigwin=81s.

The instrumentation test now checks each fixture is at least 80 KB and has a
15-second duration before attempting playback. This catches truncated or stale files
with a clear message instead of Android's opaque MEDIA_ERROR_UNKNOWN.

These are real gameplay recordings, not synthetic or AI-generated screens. Manually
annotated fly-away positions are relative to each clip start. Five-fps clips support
end-to-end capture checks and broad timing analysis, not sub-frame timing calibration.
