# Fly Away Indicator

Android visual-behaviour indicator for Aviator live rounds.

## Download editions

The repository builds two APKs from the same shared indicator implementation:

- **Fly Away Indicator** — the standard warning-only edition.
- **Fly Away Indicator + Auto Cash-Out** — includes the same indicator plus an optional accessibility controller.

The indicator code, warning lifecycle, screen capture and detector are shared by both editions. The auto-cash-out edition has a separate Android application ID, so it can be installed alongside the standard edition.

## Replay your real Aviator recordings

The debug APK includes **More → Replay real Aviator video**. Start the screen monitor first, open the replay tool, then select one or more original MP4 recordings in the Android file picker. Selected recordings play sequentially on the device display, so the normal MediaProjection, OCR and visual-analysis pipeline observes the actual video frames. The replay report combines all selected clips and records warning timestamps, sampled visual signals, and manually marked **FLEW AWAY** times. Pause when the result appears and press **MARK FLY-AWAY** before continuing.

The recordings are selected from device storage; they are not embedded in the APK or uploaded into GitHub Actions. The automated Android 8.1 instrumentation replay remains a separate synthetic test fixture. It checks the monitor pipeline and state lifecycle, but it is not evidence that the detector predicts real rounds accurately. The real-recording replay is the appropriate way to compare warning timing against these user-provided clips.

## Auto Cash-Out safeguards

- Automatic cash-out is **off by default** and must be explicitly armed in the app.
- The user must also enable the Android Accessibility service for the auto edition.
- The controller responds only to the indicator's one-shot GREEN → RED warning event.
- It searches the active app's accessibility tree for a visible, enabled control labelled **CASH OUT**, including amount labels such as **CASH OUT 35.70 INR**.
- It never targets bet controls and has no blind-coordinate fallback. If Android does not expose a suitable CASH OUT control, it reports that no tap was sent.
- A successful Android click/gesture submission does not prove the game server accepted the cash-out. Network delay, game state and UI implementation remain outside the app's control.

Use only where automation is permitted by the game/platform. Validate the button accessibility label and behaviour in a no-stakes/demo environment before relying on it.

## Indicator behaviour

The standard and auto editions both preserve the indicator's existing three-state lifecycle:
- Black: waiting for verified Aviator screen evidence.
- Green: live-round monitoring.
- Red: the single pre-fly-away warning for the round.

The auto-cash-out bridge is downstream of the warning and does not modify the detection logic.

## Build outputs

GitHub Actions publishes separate artifacts:
- `fly-away-indicator-standard-debug`
- `fly-away-indicator-auto-cashout-debug`

The Android 8.1 emulator smoke test installs both variants, verifies that the package IDs coexist, launches the auto-cash-out edition, and runs the standard indicator's MediaProjection/OCR runtime test.
