Real Aviator emulator fixture inputs

Copy these three MP4 files from real-aviator-emulator-fixtures.zip into this exact folder:
  massive100x.mp4
  strategy.mp4
  bigwin.mp4

The Android instrumentation test reads them from its test APK assets and plays them
visibly on the Android 8.1 emulator. MediaProjection captures the displayed frames and
the existing ScreenMonitorService performs its normal OCR/visual analysis.

These are compressed 5 fps excerpts from the three user-uploaded recordings, not AI
generated footage. They are for real-screen pipeline and round-consistency testing;
the 5 fps reduction limits timing precision to roughly a video-frame interval. Use the
original MP4 files for final high-resolution/manual timing calibration.

The test annotations in RealAviatorVideoReplayTest.kt are manually observed fly-away
positions relative to the start of each excerpt. They are benchmark labels, not output
from the indicator itself.
