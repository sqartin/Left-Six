# Playtest

A full play of the game by bots, by Robolectric and by hand on the emulator.
This page lists what was played, what was found, and what is still open.

## What was played

**Core bot harness**
- Test: `PlaythroughTest`, which runs only when `-Pplaytest=<dir>` is given.
- CrewBot drives every stage × car × time × weather: 9 × 3 × 3 × 4 = **324 runs**. 312 finished. Medals: 146 gold, 81 silver, 54 bronze, 43 none.
- Every run is checked tick by tick for:
  - NaN values
  - jumps along the road
  - leaving the road or the map
  - the clock moving while paused
  - getting stuck
  - late or missing pace calls
  - splits and medals
- **80 stress runs**, 8 scenarios on every stage, each doing what players do and the bot never would:
  - mashing buttons
  - spinning out
  - reversing for 60 s
  - driving into the scenery on both sides
  - flat out with no steering
  - sitting still
  - pausing and resuming
  - driving back to the start
- Pace notes checked against road curvature on all 9 stages and 40 Wild Card seeds.
- 30 Wild Card seeds driven to the end. 300 seeds checked to be distinct roads.
- A solo session taken through every stage with Next, wrapping back to the first, plus Retry, pause and back to lobby.

**App flows: `PlaytestFlowTest`, Robolectric, 13 tests**
- Every stage's summary and its actions.
- Time-up and wreck summaries.
- Back during the countdown and the run.
- Back from every screen.
- Background and foreground mid-stage.
- The activity rebuilt mid-stage.
- Settings kept across a relaunch.
- Every screen at 640×360 dp and 1280×800 dp. Screenshots are `app/build/screens/playtest-*.png`; all were looked at.
- Online rounds over the aedes `TestBroker`:
  - lobby choices synced to both phones
  - a stage to the end with equal results on both phones
  - pause from either phone
  - a broker drop and reconnect
  - Next stage
  - back to the room
  - the guest leaving
  - roles swapped, so the guest drives

**Emulator: AVD t28, release APK**
- Played: menu, garage, stage select, Frostmere driven from the cockpit, pause, home and relaunch, and 4 stage cycles while watching `dumpsys meminfo`.
- Watched logcat for FATAL, GL errors and ANRs.

## Findings

| # | Severity | What | Where | Fixed? | Test |
|---|---|---|---|---|---|
| 1 | High (soft-lock, room lost) | The guest's "Back to lobby" on the summary and in the pause menu left the room, ending the session for both phones. It now asks the host to take both phones back to the room. It only leaves when the host is gone. | `GameScreen.leave()` | Yes | `PlaytestFlowTest`: "the navigator's Back to lobby on the summary and in the pause menu takes both phones back to the room" (red: timed out waiting for both phones back in the room) |
| 2 | High (out of the world) | Reversing from the start line drove the car off the end of the road into the void, up to 398 m on Hollow Farm; all 9 stages did it. 4 stages also let a car with no input roll back off the end. The road now ends in a backstop just behind the start. | `StageRun.backstop()` | Yes | `PlaytestFindingsTest`: both tests (red: "Hollow Farm: the car backed 398 m", "Skylark Moor: rolled 4.3 m") |
| 3 | High (memory leak) | Leaving a stage only paused its 3D world and never freed it. Native heap grew about 40 MB per stage (49 → 88 → 127 MB on the emulator) until the app would be killed. The world is now released on leave. | `GameScreen.onLeave()`, `WorldView.release()` | Yes | `PlaytestFlowTest`: "leaving a stage lets go of its 3D world, every time" (red: releases `[0, 0]`, green: `[1, 1]`). Emulator after the fix: native heap 46 / 49 / 50 MB in stages 1–3, and back to 11–12 MB out of the stage after each, including after 4 stages |
| 4 | Medium (balance) | The Stoat cannot finish Skylark Moor or The Long Haul in rain, or Switchback Pass or Rustwall Gorge in snow, even when driven perfectly. It tops out at about 15 m/s on mud and snow. | `CarPhysics` (mud drag, RWD traction) | No, a tuning call | Matrix: 12 TIME_UP runs, all Stoat |
| 5 | Low | The pause card shows "X on the clock" as elapsed time, while the HUD clock counts time left. | pause card | No | — |
| 6 | Low | The faint first-run "Hold to steer" hint shows through under the pause menu. | HUD hints | No | — |
| 7 | Low | In solo, "Back to menu" goes to the stage list, not the main menu. | `GameScreen` | No, the wording or the target is a design call | — |
| 8 | Low | The Wild Card best time compares different roads across seeds. | `BestTimes` | No, a design call | — |
| 9 | Low | Next stage resets time and weather to the stage's defaults. | `Session` | No, a design call | — |
| 10 | Low | After a reconnect the stage stays paused until someone resumes it. This was already known. | `Session` | No, by design | — |
| 11 | Low | Recreating the activity (process death, or a font-scale or locale change) returns to the menu and loses the run in progress. | `MainActivity` | No, needs saved state | covered: "the activity made again mid-stage..." |
| 12 | Low | The Stoat on mud shows the wheelspin light almost all the time. | HUD | No, tied to #4 | — |

**Clean:**
- 0 pace-note mismatches.
- 0 late or missed calls.
- No NaN values, jumps or clock drift.
- 300 Wild Card seeds give 300 distinct roads.
- No clipped buttons at either size.
- The online results agree on both phones.
- Emulator: no FATAL, no app GL errors and no app ANR. Frostmere loads and renders. Home then relaunch shows the stage paused.

## Left open

- **#4:** car balance is a game-design decision. Options: more mud and snow grip for the Stoat, or a car warning on those stage and weather pairs.
- **#5–#12:** polish or design choices, listed rather than changed.
- **Not verified:**
  - two real phones over the public broker
  - Android 14+ predictive back
  - GPUs other than the emulator's
  - battery and thermal behaviour over long sessions
