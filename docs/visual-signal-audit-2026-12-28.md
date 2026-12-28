# Visual-signal generalization audit — 28 December 2026

## Purpose

This audit asks whether simple visual changes in the existing real-gameplay recordings contain a repeatable signal in the agreed pre-fly-away window. It is diagnostic research only. It does not modify production detector thresholds and is not Android 8.1 emulator evidence.

## Data and exclusions

The locally available PR32 fixture archive contains 55 clips from three recordings (A=10, B=4, C=41). Six entries were excluded from this first generalization pass because of known data-quality concerns:

- A-R08 and C-R11 are a probable duplicate physical 2.20x event.
- C-R32, C-R36 and C-R38 contain additional terminal-screen clusters within their clips.
- C-R40 has multiple end-screen segments and its intended endpoint is disputed.

That leaves 49 provisional, non-excluded round clips. These are not claimed to be 49 independently verified live rounds; the source/layout and clip-boundary issues remain.

## Event anchoring and features

For this exploratory pass, the first visible “FLEW AWAY” title was located in each clip using a source-layout-specific image template. The search was constrained to a window around the existing marker annotation. The clips are 5 fps, so this endpoint probe has 200 ms frame granularity and cannot certify the 350 ms timing boundary. It is used only to form a rough exploratory label.

The 20 frame features were extracted from the active chart region at half scale: red/blue/purple/bright pixel coverage; mean luminance and luminance spread; edge density; frame-to-frame difference; red-pixel centroid and extent; and dense red-component count, area, centroid, aspect, width and height.

A positive frame is 0.35–2.0 seconds before the located title onset. Negative frames are 2.2–8.0 seconds before the same event. Samples are grouped by round during validation so frames from a round cannot be split across training and test folds.

## Results

Dataset: 1,845 frame samples from 49 round groups; 435 positive samples (23.6% prevalence).

Five-fold grouped cross-validation:

| Model | ROC-AUC | Average precision |
| --- | ---: | ---: |
| Logistic regression | 0.5476 | 0.2394 |
| Extra Trees | 0.5548 | 0.2686 |
| HistGradientBoosting | 0.5436 | 0.2436 |
| Random Forest | 0.5478 | 0.2485 |

The positive-class baseline for average precision is 0.236. The best exploratory result (Extra Trees) is only modestly above that baseline. Its top 10% of scored frames had 25.9% precision and captured 11.0% of positive frames; this is not a usable warning gate.

Leave-one-recording-out results also show poor transfer for the two larger source sets. For Extra Trees, ROC-AUC was 0.527 on A, 0.796 on B and 0.510 on C. B contains only four rounds, so its high score is too small and layout-specific to support a general claim. The A and C held-out results are close to chance.

## Interpretation and decision

This feature set does not show a reliable, cross-recording visual precursor that can justify a threshold change or a new classifier. A small increase over chance is not evidence for 100% prediction. Lowering gates to force more RED events would risk creating early/false warnings and would repeat the earlier failure mode.

**No production detector logic or thresholds were changed by this audit.** The next detector change must be driven by a repeatable feature that generalizes to unseen rounds and recording layouts, and must then pass the full Android 8.1 replay acceptance gate.

## Current acceptance status

The agreed target remains exactly one RED per independently verified completed round, with every warning 350–2,000 ms before FLEW AWAY, no misses, duplicates, early/post-end alerts or freezes, across short/medium/long rounds and varied order/frame rates.

The latest available GitHub Actions run, #695 (run ID 51979610121), passed the build and Android 8.1 *one-clip smoke harness*. That replay produced 0 RED warnings for its 1 diagnostic marker (0/1), 66 captured frames, 66 processed frames and 0 capture-pipeline errors. It had zero OCR-identity and zero live-round-scoring samples. Its marker uncertainty is ±1,000 ms, so it is not timing-certifiable. This is a harness/capture result, not warning-accuracy acceptance.

Separately, the earlier 55-clip offline detector proxy reported 9/55 RED events (16.4%) and only 1/55 apparently in the agreed timing window (1.8%). That result is diagnostic, not an Android emulator score; clip contamination and endpoint accuracy mean it is not a clean final 55-round acceptance result.

**Status: NOT ACCEPTED.** Do not merge or release on the basis of a passing smoke job or these exploratory offline results.
