# Pacenote Rally

A two-player co-op rally game for Android. One player drives and can only see as far as the
light reaches. The other has the map and the roadbook and has to say what is coming. If you stop
talking, you crash.

![Shared screen: driver on the left, navigator on the right](docs/screens/split-screen.png)

| Navigator's phone | Driver's phone |
| --- | --- |
| ![Navigator](docs/screens/navigator-phone.png) | ![Driver](docs/screens/driver-phone.png) |

## How it plays

**The driver** steers, brakes and accelerates with four touch pads. The view is a chase camera
with no map at all. On the first stage you can see 120 m down the road; at night, 52 m; in fog,
44 m. At speed that is about one second of warning.

**The navigator** sees the whole road: a strip map that turns with the car, and a roadbook with
a tulip diagram and a distance for every turn, rock, log, gate, ford and fork. The stretch the
driver can already see is drawn lighter on the map, so the navigator knows what still needs
saying. The navigator has two aids:

- **Callouts** (Left, Right, Caution, Brake) flash on the driver's screen for 1.6 s and buzz
  the driver's phone.
- **Flare** marks every solid hazard within 170 m on the driver's screen, through fog and
  darkness, for 4 s. It then takes 10 s to recharge.

**The stage** runs against a clock. Checkpoints add time. Hitting something costs speed and
damage (the screen jolts, the car freezes for an instant, the phone buzzes); 100% damage ends the
run. Each fork has one blocked branch, and which one changes every run, as does the side each
hazard sits on. Taking the blocked branch costs a crash plus 5 s. Nobody can learn the road by
heart: the navigator has to read it every time.

| Stage | Light | What it tests |
| --- | --- | --- |
| Ridge Road, 2.6 km | Dusk | Long straights and sweepers, a few rocks. Learn the calls. |
| Switchback Pass, 2.2 km | Night | Hairpins and tight technical turns. Brake when told. |
| Drowned Wood, 2.8 km | Fog | Logs, gates, fords, rocks and three forks. Trust the roadbook. |

The run ends with a summary: outcome, stage time, medal, splits, penalties, impacts and damage,
with **Run it again**, **Next stage** and a way back.

![Stage summary](docs/screens/summary.png)

## The stack, and why

**Kotlin, a custom `View` drawn with `Canvas`, and no third-party runtime dependencies.**
Two Gradle modules:

- **`core`** is plain Kotlin on the JVM, with no Android imports. It holds the track, the car
  physics, collisions, the clock and checkpoints, the stages, the network protocol and the
  session flow.
- **`app`** is the Android shell: rendering, touch, haptics, menus and Wi-Fi discovery.

Reasons for this over the alternatives:

- **The rules can be tested without a device.** Because `core` never touches Android, the whole
  game runs in ordinary unit tests in a few seconds. A scripted crew drives every stage on many
  seeds to prove each one can be finished and to set the clocks.
- **One simulation, shared by both modes.** Split screen and two phones run the same `Session`.
  Only the transport differs.
- **The game is 2D shapes and text.** A flat road in perspective, a strip map and a HUD are well
  within what `Canvas` draws at 60 fps on hardware-accelerated views. A game engine would add
  tens of megabytes and a second toolchain for nothing this game uses. The release APK is about
  0.2 MB.
- **Flutter or Unity** would mainly buy an iOS build, which was not asked for, and would put the
  LAN sockets, service discovery, haptics and multi-touch behind plugins. Native Kotlin gets
  these directly from the platform.
- **Plain TCP rather than WebSocket.** Both ends are this app, so a WebSocket handshake and
  framing would be overhead with no browser to talk to. The protocol is one short text line per
  message.

## Project layout

```
core/src/main/kotlin/com/pacenote/core/
  track/    Track, TrackBuilder (the stage DSL), PaceNote (roadbook lines), hazards, forks
  sim/      RallySim (car physics and collisions), VehicleTuning (every handling number)
  game/     Stage, Stages (the three stages), StageRun (clock, checkpoints, penalties, result),
            RemoteRun (the copy on the non-driving phone), Readout (how numbers are worded)
  net/      Message, Codec (text protocol), TcpLink, LinkHost, LocalLink, Address
  session/  Session (lobby, run, retry, pause; who is in charge of what over a link)
  input/    DriverPad, NavigatorPad (touch zones that tile with no gaps)
  view/     RoadCamera (perspective maths), Roadbook (which notes to show)
core/src/test/   156 tests, including a scripted crew that drives every stage

app/src/main/kotlin/com/pacenote/rally/
  game/     GameView, DriverRenderer, DriverHud, NavigatorRenderer, Tulip, Feedback, Ink
  ui/       MenuScreen, LobbyScreen, JoinScreen, GameScreen (pause and summary)
  net/      Discovery (finds the host on Wi-Fi), Lan
  data/     BestTimes
  MainActivity.kt   frame loop, navigation, lifecycle
app/src/test/    25 Robolectric tests that walk the app and save screenshots
```

How the pieces stay apart:

- Renderers read a `RunView` and never write to it. The driver's renderer is never given
  anything beyond the stage's visibility distance, so there is no minimap to leak.
- The simulation advances in fixed steps of 1/120 s, whatever the frame rate.
- Over a link, the driving phone runs the real simulation and sends a snapshot 30 times a
  second. The other phone shows a copy that coasts forward between snapshots. The host decides
  stage, roles, start and retry; the driving phone owns the clock and pause.

## Build and run

You need JDK 17 or newer and the Android SDK with platform 36 (Android Studio installs both).
The Gradle wrapper is included.

**Android Studio:** open this folder, let it sync, pick the `app` configuration and press Run
with a phone connected or an emulator running.

**Command line:**

```bash
./gradlew :app:assembleDebug          # builds app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:installDebug           # installs it on the connected device or emulator
./gradlew :app:assembleRelease        # minified, unsigned release APK
```

If Gradle cannot find the SDK, create `local.properties` with `sdk.dir=/path/to/Android/sdk`.

### One device

Choose a stage, then **Play on this device**. The screen splits: driver on the left, navigator
on the right. Hand the navigator the right side and do not look across.

On an emulator, or with a keyboard attached, the driver can use the arrow keys or WASD (Space
also brakes). The navigator has J and L for Left and Right, K for Caution, I for Brake and F for
the flare. P pauses.

### Two devices

1. Put both phones on the same Wi-Fi.
2. On one, choose **Host on Wi-Fi**. Pick the stage and who drives.
3. On the other, choose **Join on Wi-Fi** and tap the host when it appears. If it does not
   appear (some networks block discovery), type the address shown on the host's screen.
4. The host presses **Start stage**.

Either player can pause, restart or go back to the lobby. If the connection drops, both phones
return to the menu and say why. The game uses TCP port 47800 and falls back to a free port if
that one is taken; the host's screen shows the port when it is not the usual one.

## Test

```bash
./gradlew :core:test                  # game rules, physics, stages, protocol, session
./gradlew :app:testDebugUnitTest      # app flows and rendering, on the JVM via Robolectric
./gradlew :app:lintDebug
```

The app tests render every screen to PNG in `app/build/screens/`, which is where the pictures in
this README come from. The core tests also plot each stage to `core/build/preview/`.

The first run of the app tests downloads Robolectric's Android runtime, which is large. If Maven
Central answers 429 from a shared network, wait and retry.

## Tuning

Everything that changes how the game feels is in `core`, and the tests tell you if a change
makes a stage impossible.

| To change | Edit |
| --- | --- |
| Top speed, acceleration, braking, steering response, grip off-road and in water, how much each kind of impact hurts | `sim/VehicleTuning.kt`. A stage can pass its own `tuning`. |
| A stage's road and hazards | `game/Stages.kt`, written in the `TrackBuilder` DSL: `straight(150f)`, `left(30f, 90f)`, `rock(ahead, lat)`, `log(ahead, keep)`, `gate(...)`, `water(...)`, `fork(...)`, `checkpoint(bonus)` |
| How far the driver sees | `visibility` on the stage |
| Clock and medals | `startTime`, the `checkpoint` bonuses, `goldTime`, `silverTime`, `bronzeTime` |
| Fork penalty | `wrongWayPenalty` on the stage |
| Callout and flare timings, countdown, wreck threshold | constants in `game/StageRun.kt` |
| Turn grading (which radius is a "3") | `track/PaceNote.kt` |
| Camera height, distance and field of view | `view/RoadCamera.kt` |
| Colours and type | `app/.../game/Ink.kt` and `res/values/colors.xml` |

After changing a stage or the handling, run `./gradlew :core:test`. `StagesTest` drives each
stage with a scripted crew and fails if it cannot be finished with time in hand, if the road
crosses itself, or if the stage has become easy without a navigator.

## What has and has not been checked

Checked here: all 181 tests pass, lint reports no errors, and the debug and release APKs build.
The tests include a stage driven from the menu to the summary through the real activity, the
two-phone flow over an in-memory link, and the protocol over real TCP sockets on one machine.
Every screen was rendered and looked at.

Not checked: the app has not been run on a physical phone or an emulator, because the build
machine had neither. So the following are untested in practice: how the handling feels under
real thumbs, frame rate on a device, haptics and beeps, and Wi-Fi discovery between two actual
phones. The stage clocks and medal times were set from a scripted crew's times (clock 1.75
times its run, gold 1.12 times), not from people playing, so expect to adjust them after a few
real runs.

## Credits

Type is Barlow and Barlow Condensed by Jeremy Tribby, under the SIL Open Font License
(`licenses/Barlow-OFL.txt`). The game is an original work in the co-driver genre and uses no
assets from any other game.
