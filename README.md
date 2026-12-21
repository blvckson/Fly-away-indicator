# Fly Away Indicator

Android visual-behaviour research/indicator for Aviator live rounds.

Core design:
- Detect the live Aviator screen before recording.
- Record each complete live round and stop/pause when the live screen disappears.
- Analyse recorded frames at high temporal density / slow-motion-equivalent timing.
- Compare earlier stages to the pre-fly-away stage by **difference**.
- Compare pre-fly-away stages across rounds by **similarity**.
- Learn recurring pre-fly-away visual/behavioural characteristics.
- Examine plane movement, direction, position, size, colour and attachment; multiplier appearance/colour/size/font and behaviour; live-area graphics, light and colour; and meaningful visual transitions.
- Extract the red end-of-round multiplier from each recorded round.
- Preserve the draggable indicator/overlay concept and illuminate a red indicator when pre-fly-away evidence is detected.
- Do not automate betting, wagering or cash-out.

The implementation is designed to reuse the established Aviator-Behaviour-AI analysis concepts while adding complete-round video and temporal analysis.

## Real-video Android emulator replay

The Android 8.1 instrumentation suite includes `RealAviatorVideoReplayTest`. It opens actual
MP4 recordings as a full-screen video on the emulator while the production
MediaProjection/ImageReader + `ScreenMonitorService` detector processes the displayed
frames. It records RED event positions, manually annotated fly-away points, visual
telemetry, missed warnings and extra warnings into CSV reports.

To enable the real-video replay, copy the three MP4 files from
`real-aviator-emulator-fixtures.zip` into
`app/src/androidTest/assets/real_aviator/` (next to its README.txt), then commit/push
the files. The test skips with a clear assumption message until all three assets exist.
The synthetic-screen replay is not used by this dedicated branch.

The fixture clips are compressed excerpts from the user-provided recordings at 5 fps.
They are suitable for validating real-screen recognition, round boundaries and the
end-to-end capture path, but not sub-frame timing calibration. Final timing assessment
must use the original full-resolution MP4 recordings.
