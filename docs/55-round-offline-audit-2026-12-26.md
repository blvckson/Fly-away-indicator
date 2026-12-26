# 55-round Fly-away detector audit — 26 December 2026

## Scope and method

This report covers all 55 extracted real-gameplay clips from the three recordings, split A=10, B=4 and C=41. The current Kotlin detector's colour/aircraft state logic was reproduced in an offline 5-fps probe using the fixture clips and their source-specific layouts. This is a diagnostic proxy, not an Android 8.1 MediaProjection/ML Kit emulator measurement.

The FLEW AWAY event endpoint was independently re-located in all 55 source clips using the terminal title's visual template at the original recording frame rate (approximately 20–30 fps). Each clip had a stable title detection. The event is the visible end-of-round title, not a prediction target. Source-frame timestamp resolution is approximately 33–50 ms; the fixture replay itself is downsampled to 5 fps. The original hand-entered markers are not reliable enough for timing acceptance: absolute marker error median 468 ms, p90 1,641 ms, p95 2,518 ms, maximum 34,985 ms.

## Corrected detector result

The source-layout correction changed the earlier offline count. The corrected result is **9 RED warnings**, not the previously reported 3.

| Metric | Result |
|---|---:|
| Clips processed | 55/55 |
| Round arming in offline proxy | 51/55 (92.7%) |
| RED warnings | 9/55 (16.4%) |
| Missed warnings | 46/55 (83.6%) |
| Correctly timed warnings (350–2,000 ms before FLEW AWAY) | 1/55 (1.8%) |
| Too-early warnings (>2,000 ms before end) | 7/55 (12.7%) |
| Late warnings (<350 ms before end) | 1/55 (1.8%) |
| Duplicate warnings | 0 |

### By source

| Recording | Rounds | Armed | RED | Timed in window |
|---|---:|---:|---:|---:|
| A | 10 | 10 | 6 | 1 |
| B | 4 | 3 | 1 | 0 |
| C | 41 | 38 | 2 | 0 |

The nine detected warning leads against independently re-located FLEW AWAY events were: A-R02 10.17 s early; A-R03 11.47 s early; A-R05 376 ms early; A-R07 26.38 s early; A-R09 185 ms early; A-R10 43.28 s early; B-R02 22.29 s early; C-R20 25.47 s early; C-R38 4.89 s early.

## Data-quality findings

- A-R08 and C-R11 appear to be the same 2.20x event in overlapping source footage (source times differ by about 27 ms). There are 55 fixture entries, but this is a probable duplicate physical round and must be resolved before claiming 55 unique rounds.
- C-R32 contains an additional FLEW AWAY cluster at about 17.6–18.2 s (OCR read 1.99x) before its intended 3.42x event around 42 s. C-R36 contains an additional cluster around 10.0–11.8 s (OCR read 125x) before its intended 12.87x event around 47.8 s. C-R38 contains an additional cluster around 29.6–31.2 s (OCR read 55x) before its intended 1.93x event around 47.4 s.
- C-R40 contains multiple crash/end-screen segments: a 6.29x cluster at the start, the expected 1.63x event around 14.015 s, and a later 10.98x event around 50.2 s (the latter belongs to C-R41). The original C-R40 marker was about 34.985 s late.
- These multi-event clips are not clean one-round fixtures. The current offline detector proxy does not model the full OCR end/reset/re-arm path, so prior-round events inside a clip can contaminate its per-round score. The 9/55 warning count is therefore a diagnostic baseline, not a final clean 55-round acceptance measurement.
- The hand annotations have materially larger errors than their stated ±1 second in multiple cases. Timing acceptance must use independently re-located end events, not those old marker values.

## Predictive-signal generalization check

A grouped, round-held-out model probe used 5,026 frame samples, 432 target-window positive samples (8.6% base rate), and 54 round groups after merging the probable duplicate pair. Best grouped 5-fold result was HistGradientBoosting AUC 0.6457 / average precision 0.1271; ExtraTrees AUC 0.6394 / AP 0.1168; logistic regression AUC 0.6298 / AP 0.1195. Leave-one-recording-out AUC for the best model was 0.5732 on A, 0.6633 on B and 0.4681 on C. That is weak and inconsistent cross-recording transfer, not evidence for a reliable 100% predictor.

## Engineering decision

Do not relax warning thresholds just to increase coverage. The measured failure is twofold: the current warning gate misses most rounds and the few warnings it generates are usually too early. The observed visual/kinematic features do not yet generalize well enough across recordings to justify a new threshold or a deployed ML classifier.

The CI replay harness is tightened in this change:
- `captureFrames` and `processedFrames` now report actual ImageReader and detector-frame counts; `indicatorFrames` remains the separate count after a round is armed.
- The Android instrumentation test fails if real capture/processing counters remain zero.
- If the complete 55-round archive or any fixture parts are staged in the repo, the workflow automatically runs strict 55-round replay rather than the one-clip smoke.
- Fixture validation now rejects a 55-round archive unless all 55 end-marker annotations are precise enough to certify the agreed 350–2,000 ms warning window.

## Acceptance status

**NOT ACCEPTED.** The initial 55-entry offline proxy shows 1/55 warnings in the 350–2,000 ms target window, but clip contamination and the probable duplicate mean that figure is not yet a clean final score. Android 8.1 run #693 passed its build and one-clip smoke harness; its report recorded 37 visual samples, 64 acquired ImageReader frames, 64 processed detector frames, 0 pipeline errors, 0 RED warnings and 1 missed marker. This verifies that the capture counters now work, not that warning prediction works. It is not the full-55 emulator run. The full binary fixture set remains available in the working audit environment but is not committed to this Git branch, so CI cannot yet execute all 55 without a no-user-upload way to stage the binary pack.
