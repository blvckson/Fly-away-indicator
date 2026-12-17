# Fly Away Indicator

Android visual-behaviour indicator for Aviator live rounds.

## Download editions

The repository builds two APKs from the same shared indicator implementation:

- **Fly Away Indicator** — the standard warning-only edition.
- **Fly Away Indicator + Auto Cash-Out** — includes the same indicator plus an optional accessibility controller.

The indicator code, warning lifecycle, screen capture and detector are shared by both editions. The auto-cash-out edition has a separate Android application ID, so it can be installed alongside the standard edition.

## Real Aviator video emulator

The debug APK contains a real-video emulator at **More → Real Aviator video emulator**. It plays the three original MP4 recordings supplied for this project in sequence, at normal speed, with their original audio. It does not draw synthetic Aviator rounds. Because the recordings are too large to bundle into the APK, download the separate **REAL-AVIATOR-VIDEO-PACK.zip** and press **IMPORT REAL VIDEO PACK** in the emulator once. The app copies the MP4s into its private storage, saves the queue, and automatically restores them on later launches. **REPLAY ALL** restarts the full set. Individual video files can also be selected with **SELECT VIDEOS**.

Start the screen monitor before opening the emulator. The selected recording is rendered on the device display so the normal MediaProjection, OCR and visual-analysis pipeline observes the actual video frames. Pause on a visible FLEW AWAY result and use **MARK FLY-AWAY** to timestamp the end for comparison with captured RED warnings. The combined CSV report records warning timestamps and sampled visual signals. Real-video playback makes these recordings the test input; it does not itself prove that a warning was predicted accurately or that an automated cash-out was accepted by a game server.

The automated Android 8.1 instrumentation replay remains a separate synthetic test fixture. It checks monitor state transitions and runtime wiring only; it is not a substitute for the three original real recordings.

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
