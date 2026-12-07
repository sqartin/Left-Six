# Pacenote Rally: a critic's review (in-race experience)

Reviewed from the code, the renderer's test frames (`render/build/shots/`), the app's saved screens
(`app/build/screens/`) and the real emulator frame (`docs/screens/emulator-cockpit.png`). Nothing here
was played on a real phone, so feel and sound are judged from what the code does, not by hand or ear.

## Verdict

A clever co-op idea with real systems under it: the navigator only sees the map, the cabin chores
(wipers, the door, a tablet that slides off the knees) make the second seat busy rather than
decorative, and the bicycle-model physics with weight transfer and per-surface slip curves is more
than most mobile rally games have. What lets it down is *presentation of the moments*. The race starts
with a white number, ends with nothing until a form appears, a crash is a 15 cm camera wobble and a
damage percentage, and the driver has no readable speed. It plays like a strong prototype.

| Category | Score | Why |
| --- | --- | --- |
| Presentation | 6/10 | HDR, shadows and dusk sky are good for low-poly; the cockpit eats ~40% of the frame and the dash dials can't be read at phone size. |
| Handling feel | 6/10 | Solid model (slip curves, lock by grip, weight transfer); camera gave little of it back: no sense of crests or of the surface beyond speed. |
| Audio | 5/10 | Synthesised engine with harmonics and gravel grit is a good base; revs are a pure function of road speed, so no revving on the line, no shift, no limiter, no lift-off pops. Engine masks the co-driver. |
| Feedback / juice | 4/10 | Impacts had a buzz, a sound and a small shake; no screen response, no damage you can see, no start or finish moment. |
| Co-op design | 8/10 | The standout. The map-only tablet, voice and chores create real communication. |
| Content / progression | 5/10 | Three hand-made stages, a generated one, three cars, medals and a best time. No reason to rerun a stage beyond the medal; no splits to chase. |
| UX / HUD | 5/10 | Big, honest thumb pads; but no first-run explanation of the controls, speed and gear hidden by default, countdown is a bare digit. |
| Performance risk | Medium | Real-GPU frame time is unmeasured (README says so); the post chain and shadows are the risk. In-race overlays are cheap Canvas draws. |

## Weaknesses, ranked by player impact over effort

1. **No start or finish moment.** Countdown is a white "3 2 1"; the finish is silent on screen for 1.3 s until the summary form. *High impact, low effort.*
2. **Crashes don't land.** No screen response beyond a tiny shake; damage only as a number. *High / low.*
3. **No speed or gear at a glance** in the default (minimal) HUD; the 3D dials are unreadable on a phone. *High / low.*
4. **Nothing to chase within a run.** Checkpoints show the time bonus but not whether you are up or down on your best. *High / medium.*
5. **Engine sound is speed-locked**: silence on the line with the gas held, no shift, limiter or backfire; the voice competes with it. *Medium-high / medium.*
6. **Camera tells you nothing about the road**: crests and dips (the stages have them, and the notes call them) feel flat; buzz ignores surface. *Medium / low.*
7. **Haptics are event-only**: nothing for rough ground, sliding, shifts, the start lights or the finish. *Medium / low.*
8. **No first-run onboarding** for the hold-to-wind steering, which is unusual. *Medium / low.*
9. Cockpit framing: dash and wheel take ~40% of a landscape phone, under the pads. *Medium / risky (render tests, every car's eye point).*
10. Progression: no per-car or per-condition records, no stage unlocks or championship. *Medium / high.*
11. The pause and summary screens (owned by the menu redesign) look like forms, not a sports broadcast.

## Fixed in this pass

- **Start lights.** Three red lamps light with the count, all go green on GO; each digit lands big and settles (`app/.../game/DriverHud.kt`). Haptic tick on each count and a firm pulse on GO (`Feedback.kt`).
- **Finish banner.** Finish / Out of time / Wrecked lands with a pop, a medal-coloured bar (gold, silver, bronze), the official time and the gap to the crew's best (or "Best time"), plus a white flash and a da-da-DAH haptic pattern. It sits over the 1.3 s before the summary (`DriverHud.kt`, `GameView.kt`, `Feedback.kt`).
- **Splits against your best.** At each checkpoint a "Split n" panel shows the gap to the best finished run on that stage with that car, green when up, red when down; with no best yet it shows the split. Best runs are kept split by split (`core/.../game/SplitBoard.kt`, test-first, `Readout.gap`; `Stage.sameRoadEveryRun` keeps the Wild Card out).
- **Crashes land.** A red rim flushes round the screen in proportion to the hit, a big one also flashes white; the windscreen **cracks** (a star per 25% damage, fixed positions) on both seats' glass (`DriverHud.kt`, `Windscreen.kt`).
- **Speed and gear at a glance** in the minimal HUD: gear large in amber (pops on change), km/h beside it, seven shift lights going green, amber, red, flashing at the limit (`DriverHud.drawGauge`).
- **Engine note** (`audio/.../EngineNote.kt`, test-first, plus `BACKFIRE` and `SHIFT` patches): revs rise with the gas held on the line, a short drive cut and gearbox clunk on each upshift, the limiter bounces, and lifting off from high revs pops the exhaust once or twice. Purely cosmetic: it reads the run and feeds the mixer.
- **Voice clarity.** The engine and effects duck under the co-driver while a note is being spoken (`GameAudio.kt`, `NavigatorVoice.speaking`).
- **Cockpit camera.** The head sinks into the seat at the bottom of a dip and floats over a crest (speed squared times the profile's curvature, on a soft spring), a hard compression jolts, and the road buzz now follows the surface (tarmac hum, gravel chatter, grass and verge shake) (`render/.../Camera.kt`, `CameraTest`).
- **Haptics in the hands:** a tick on each upshift and a rumble on rough ground and in slides, pulses closer together the rougher it is (`Feedback.frame`).
- **First-run hints:** on the first stage on a device, "Hold to steer" and "Hold Gas to go" pulse over the pads through the countdown and for six seconds after GO, then never again.

Determinism: nothing above changes the simulation or the wire protocol; all of it reads the run
(`RunView`) or game events. Core changes are a new value class, a formatter and a stage flag.

## Not fixed, and why

- **Cockpit framing / readable dash dials** (9): moving each car's eye point or the dash changes every render test frame and the passenger view; worth doing with a phone in hand, not blind.
- **Slow-motion or camera flourish at the finish**: the run's clock is official and shared with the other phone; slowing the drawing without slowing the sim needs a renderer-side replay buffer. The banner and flash carry the moment instead.
- **Progression** (10): needs new menus (owned by the parallel menu redesign) and design decisions about unlocks.
- **Pause and summary styling** (11): owned by the menu redesign.
- **Real-device performance, haptic strength and audio balance**: no phone here. Haptic amplitudes and the duck depth are first guesses to tune by hand.
