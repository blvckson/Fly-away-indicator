# Aviator round visual observations

## Scope and limits

This review covers the three supplied screen recordings: the portrait 480p live-game clips, the portrait AA.GAME recording, and the landscape gameplay recording. I inspected full-round contact sheets and a 4-frame-per-second sequence around a visible 28.98x result. The recordings contain different site layouts and UI overlays, so not every label is present in every clip.

This is a visual inventory, not evidence that any feature predicts the random fly-away result. A continuous change can describe flight progress without revealing how soon the round will end.

## Visual changes during a live flight

- The multiplier appears as a large central value. It is usually white with a blue or purple glow; its digits increase as the round progresses. The text can grow or shift slightly with layout and value length.
- A red aircraft icon travels along a rising curved flight path. Its position changes continuously from the lower-left portion of the graph toward the upper-right.
- A red curved trail and translucent red filled graph area extend along the aircraft path. The filled area becomes larger as the flight continues.
- The game background uses a dark blue, purple or black radial/starburst treatment. The brightness and blue/purple glow vary across the examples.
- Some layouts show graph grid lines or a faint central graph texture; the amount of visible detail varies with the site and screen orientation.
- The top strip of recent-result chips remains visible and updates after rounds. The list of players/bets and their rows can also change during a round.
- The host/video inset in the landscape recording is independent of the game graph and may move even while the game scene remains steady.

## Bet and site-interface changes

- The active action button changes between BET, CASH OUT and CANCEL depending on whether a bet is placed, an active flight is being cashed out, or an action is queued/cancelled.
- Bet amounts, cash-out amounts, auto-play/auto-cash-out controls, counters and participant rows can change independently of the aircraft.
- A green win/cash-out banner can appear after a successful cash-out.
- A history panel or multiplier-history overlay can cover part of the graph.
- Sponsor/brand artwork and site logos can appear between rounds. These are interface transitions, not flight evidence.

## Round-end and between-round changes

- At the visible end, the large multiplier stops increasing and is displayed in red beside the FLEW AWAY label.
- The moving aircraft and live flight animation cease. The display transitions to a dark radial/result scene.
- The result multiplier may remain on screen while the result layout settles; BET/CANCEL controls can become available again.
- Between rounds, the screen can show WAITING FOR NEXT ROUND and/or a static red plane/logo. That static icon is not the moving aircraft from the live flight.
- The recent-results strip gains the completed result. Bet panels and cash-out/win labels may also refresh for the next round.

## High-frequency example

In the 28.98x landscape sequence, the sampled multiplier progresses from 23.42x through 23.62x, 24.42x, 24.83x, 25.45x, 25.88x, 26.53x, 26.98x, 27.66x, 28.12x and 28.83x. The next sampled state displays FLEW AWAY with the final 28.98x in red. The graph fill and aircraft path continue to evolve smoothly in the preceding samples; this sequence does not reveal a distinct, repeatable pre-end marker.

The long portrait sample likewise shows ordinary continuing multiplier growth, aircraft travel and graph-fill expansion. The wider recordings show rounds with very different outcomes, but the same broad live-flight/result-screen visual grammar.

## What the app now observes

The new descriptive sampler reports, frame by frame:

1. Red graph/trail/fill coverage, rightmost extent and vertical centre.
2. Blue and purple glow coverage.
3. Bright-pixel coverage, mean luminance and luminance spread.
4. Spatial edge activity.
5. Change in those measurements from the preceding sampled frame.
6. OCR-visible UI state: live multiplier, BET, CASH OUT, CANCEL, AUTO, WAITING, win toast, history/panel, brand mark and FLEW AWAY.
7. The OCR-read multiplier value, per-sample increase, growth per second and change in growth rate. These numeric values are descriptive only and are never passed to the warning scorer.
8. The existing aircraft position/continuity/movement and multiplier-appearance measurements.

These measurements are shown in the expanded monitor overlay and included in debug-frame telemetry. The debug-only **Replay real Aviator video** tool now records the measurements against the playback timestamp and adds them to the exported CSV. To collect a test: start the monitor, open More → Replay real Aviator video, play a recording at normal speed, mark each visible FLEW AWAY frame, then export the CSV. The file includes both the RED/end timing rows and per-frame visual measurements, including multiplier value and growth-rate history, so each observed change can be compared with a manually marked end.

The measurements are **not added to the RED-warning score** in this change. The videos demonstrate that graph fill, multiplier growth, aircraft movement, glow and button states all change during ordinary flight; counting them as warning triggers before testing them against correctly marked end frames would risk producing late or false alerts.
