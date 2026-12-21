Full-round Aviator emulator fixture inputs

These are continuous excerpts from the original user-supplied gameplay recordings. Each clip includes the flight and first visible FLEW AWAY result marker. The Android 8.1 replay set uses H.264 Constrained Baseline, yuv420p, no audio, 160 px width and 5 fps to keep instrumentation playback light while retaining the original visual sequence.

Source offsets and manually reviewed first visible FLEW AWAY positions:
  massive100x.mp4  source +20.0s   marker +29.5s   duration 32.0s
  strategy.mp4     source +220.0s  marker +34.0s   duration 36.9s
  bigwin.mp4       source +48.0s   marker +24.5s   duration 28.0s

The marker values are visible round-end labels, not predicted warning timestamps. The instrumentation test must observe exactly one RED before each marker, with a lead of 350–2,000 ms and no extra RED events. A passing replay demonstrates only performance on these three recordings; it is not proof of future-round prediction or guaranteed cash-out timing.
