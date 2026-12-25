PR32 Android real-video replay fixtures

CI acceptance is intentionally gated on the complete 55-round pack:
app/src/androidTest/assets/real_aviator/pr32-55-round-fixtures.zip

The ZIP must contain:
- pr32_55_round_fixtures/manifest.json
- pr32_55_round_fixtures/manifest.csv
- 55 isolated round MP4 files
- 10 rounds from source video A, 4 from B, and 41 from C

The Android 8.1 workflow passes realAviator.requireFull55=true. If the ZIP is absent, the instrumentation run fails with FULL_55_FIXTURE_PACK_MISSING. It must not silently downgrade and report a one-clip smoke replay as the 55-round acceptance test.

Fixture-integrity checks:
- exactly 55 unique video/round annotations with A=10, B=4 and C=41
- every clip exists and is at least 20 KB
- each source clip must decode at least one frame near its manually marked fly-away
- the decoded frame must contain visible image variation, rejecting the old 4.9 KB / CRF51 black-looking smoke clip
- the emulator screenshot is checked inside the fitted video viewport, not just across the whole screen where bottom playback controls could create false contrast

Warning acceptance (still NOT MET):
- exactly one RED event per completed round
- warning must occur before the observed FLEW AWAY event within 350–2,000 ms
- no missed rounds, duplicate alerts, early warnings or post-end warnings

Important annotation limitation:
The current fixture marker timestamps were manually marked at approximately ±1 second. That is too imprecise to certify the tight 350 ms lower timing bound. Before claiming timing acceptance, the FLEW AWAY frame must be re-annotated at frame-level (or independently confirmed by OCR), and the marker uncertainty must be included in reports.

The 55-round pack was generated from the original user-supplied recordings. It is currently not committed as a binary in this repository; the available GitHub write connector can update text files but cannot upload this 26.8 MB ZIP. The Android CI gate will therefore report the missing-pack blocker until the archive is added through a normal GitHub file upload. The one-clip fallback remains available only for local smoke/debug runs when full55 is not required.
