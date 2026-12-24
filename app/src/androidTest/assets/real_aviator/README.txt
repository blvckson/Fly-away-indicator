PR32 Android real-video replay fixtures

The currently committed smoke set contains three short excerpts. The massive100x.mp4 clip is 15 seconds long and starts at source +20.0s; its manually observed fly-away marker is +29.5s in the original recording, which is 9.5s into this excerpt. The test uses that relative marker.

Complete 55-round validation:
- Add the generated ZIP at app/src/androidTest/assets/real_aviator/pr32-55-round-fixtures.zip.
- The ZIP contains pr32_55_round_fixtures/manifest.json, manifest.csv, and 55 isolated round MP4 files.
- The instrumentation test detects the ZIP and runs all 55 rounds; otherwise it runs only the three-round smoke set.
- The full replay includes 10 rounds from video A, 4 from video B, and 41 from video C.
- Acceptance per round: exactly one RED, 350–2,000 ms before the annotated FLEW AWAY marker, with no missed or duplicate RED events.
- CI timeout is 45 minutes to accommodate the full sequential replay.

The 55-round fixture pack is generated from the original user-supplied recordings and is not yet committed as a binary because the available GitHub write connector accepts text files only. A smoke-test pass must not be described as a 55-round pass.
