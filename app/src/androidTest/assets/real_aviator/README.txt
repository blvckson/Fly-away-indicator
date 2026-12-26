PR32 Android real-video replay fixtures

CI acceptance is gated on the complete 55-round pack. There are two supported upload layouts:

Option 1 — one complete archive:
app/src/androidTest/assets/real_aviator/pr32-55-round-fixtures.zip

Option 2 — four smaller ZIP parts (recommended for browser uploads):
app/src/androidTest/assets/real_aviator/parts/PR32_55_fixtures_part1_of4.zip
app/src/androidTest/assets/real_aviator/parts/PR32_55_fixtures_part2_of4.zip
app/src/androidTest/assets/real_aviator/parts/PR32_55_fixtures_part3_of4.zip
app/src/androidTest/assets/real_aviator/parts/PR32_55_fixtures_part4_of4.zip

Each part is a valid ZIP and is smaller than 9 MB. Upload all four parts without renaming them. The CI validator checks every part's ZIP CRC, rejects unsafe or duplicate paths, assembles the combined archive at the canonical path, and then validates the complete fixture set before Android boots. Part 1 contains the manifest and initial rounds; parts 2–4 contain the remaining round clips. Do not extract or recompress the parts before uploading.

The combined fixture archive must contain:
- pr32_55_round_fixtures/manifest.json
- pr32_55_round_fixtures/manifest.csv
- exactly 55 isolated round MP4 files
- 10 rounds from source video A, 4 from B, and 41 from C

The Android 8.1 workflow passes realAviator.requireFull55=true. If neither upload layout is complete, the instrumentation run fails with FULL_55_FIXTURE_PACK_MISSING. It must not silently downgrade and report a one-clip smoke replay as the 55-round acceptance test.

Fixture-integrity checks:
- exactly 55 unique video/round annotations with A=10, B=4 and C=41
- every clip exists and is at least 20 KB
- each source clip must decode a frame near its manually marked fly-away
- the decoded frame must contain visible image variation, rejecting the old 4.9 KB / CRF51 black-looking smoke clip
- emulator screenshots are checked inside the fitted video viewport, not across the whole screen where playback controls can create false image variation

Warning acceptance (still NOT MET):
- exactly one RED warning per completed round
- warning must occur before the observed FLEW AWAY event within 350–2,000 ms
- no missed rounds, duplicate alerts, early warnings, or post-end warnings

Important annotation limitation:
The current fixture marker timestamps were manually marked at approximately ±1 second. That uncertainty is too large to certify a 350 ms timing boundary. Before claiming timing acceptance, the FLEW AWAY frame must be re-annotated frame-by-frame (or independently confirmed by OCR), and marker uncertainty must be included in reports.

Replay timing-report interpretation:
- Each manifest row preserves marker_uncertainty_ms and marker_source.
- The Android summary reports apparent_in_window for diagnostic comparison, separately from timing_certifiable.
- A timing window is certifiable only when the marker uncertainty leaves a non-empty guaranteed interval inside 350–2,000 ms.
- The current hand-marked ±1,000 ms markers therefore produce 0/55 timing-certifiable annotations. They can measure round coverage and expose detector behaviour, but cannot prove the agreed 350 ms timing boundary. Re-annotate each FLEW AWAY frame precisely before timing acceptance.

The current branch still does not claim improved warning accuracy or 100% acceptance. The four parts only unblock a genuine Android 8.1 replay; they do not change production warning logic.
