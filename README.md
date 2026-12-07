# Pacenote Rally

A two-phone co-op rally game for Android. One phone drives. The other phone, anywhere else with
an internet connection, sits in the passenger seat with the map on a tablet, and has to say what is coming.
If the navigator stops talking, the driver goes off the road.

The driver's phone is the only place the car exists. It runs the physics and sends what happened
to the navigator's phone twenty times a second; the navigator's phone shows that car a tenth of a
second late, smoothly, and sends back calls and cabin chores. There are never two cars.

| Navigator's phone | Driver's phone |
| --- | --- |
| ![Navigator](docs/screens/online-navigator-phone.png) | ![Driver](docs/screens/online-driver-phone.png) |

| Countryside | Mountain at dusk | Forest in fog, flare lit |
| --- | --- | --- |
| ![Farm](docs/screens/3d-farm_03_in_right.png) | ![Pass](docs/screens/3d-pass_02_wall_and_cliff.png) | ![Wood](docs/screens/3d-wood_08_gate_flare.png) |

| Navigator's phone: the passenger seat and the map tablet | The navigator, seen from the driver's seat |
| --- | --- |
| ![Passenger seat](docs/screens/navigator-passenger-seat.png) | ![Passenger](docs/screens/3d-passenger-from-driver.png) |

| Driver's seat camera | Before and after the Kenney models |
| --- | --- |
| ![Cockpit](docs/screens/3d-cockpit-farm.png) | ![Before and after](docs/screens/3d-before-after.png) |

| Loose tablet sliding off the knees | Mud on the glass, pulling the door shut |
| --- | --- |
| ![Sliding](docs/screens/navigator-tablet-sliding.png) | ![Door](docs/screens/navigator-pulling-door.png) |

| Room, host side | Solo, with a computer navigator |
| --- | --- |
| ![Lobby](docs/screens/lobby-host-ready.png) | ![Solo](docs/screens/solo-driving.png) |

## Hızlı başlangıç (Türkçe)

1. **Oda sunucusunu kur (bir kez, telefondan yapılabilir).** <https://dashboard.render.com>
   adresinde GitHub ile giriş yap, **New → Blueprint** seç, bu depoyu seç, **Apply** de. Kurulum
   bitince Render sana `pacenote-relay-xxxx.onrender.com` gibi bir adres gösterir. Ücretsiz plan
   boşta uyur; ilk bağlantı bir dakika kadar sürebilir.
2. **APK'yı iki telefona kur.** `dist/pacenote-rally.apk` dosyasını GitHub'dan telefona indir ve
   aç (Android "bilinmeyen kaynaklardan yükleme" izni ister).
3. **Telefon A:** Online co-op → adını ve sunucu adresini yaz → **Make a room**. Ekranda beş
   harfli oda kodu çıkar; koda dokununca paylaşabilirsin.
4. **Telefon B:** Online co-op → aynı sunucu adresi → kodu yaz → **Join** → **Ready**.
5. **Telefon A:** etabı, saati, havayı ve arabayı seç, **Start**. A sürer, B okur.

Wi-Fi ya da mobil veri fark etmez; iki telefonun aynı ağda olması gerekmez.

**Sesli sohbet:** odada mikrofonu aç (Android izin ister). Açık mikrofon ya da bas-konuş seçilebilir;
oyun sırasında ekranın üstündeki küçük ışık kimin konuştuğunu gösterir, bas-konuşta ona basılı tut.

## How it plays

**Driver.** Slide a thumb left or right anywhere on the left half to steer; the further from where
the thumb landed, the more lock. Gas and brake are the big pads bottom right, the handbrake sits
above the brake. The view is always from the driver's seat (the car is left-hand drive), with the
navigator sitting beside you holding the tablet. On a keyboard: A/D or arrows steer, W gas,
S brake, Space handbrake, P pause.

**Navigator.** You sit in the right-hand seat: the screen is your view through the windscreen,
with the tablet held low in your hands. The tablet shows only the map of the road ahead, each
bend marked on it, and how far the driver can see. The switches run down the left, the calls
down the right. Each call (Left, Right, Caution, Brake) flashes on
the driver's screen; Flare lights the road ahead for a few seconds. The tablet has to be held:
keep a thumb on the grip down its left edge. Corners, braking, bumps and rough gravel work a loose
tablet across the knees (the page shakes, tilts and slides) until it falls to the floor; held, it
only shakes, and only a very hard hit knocks it out of the hand. The cabin row is the work, and
it takes the other hand: hold Wipers to run them (they finish the sweep when let go), hold Door
for most of a second to pull it shut after a crash has thrown it open (the car drags), tap Horn
when an animal is on the road. Holding Wipers or Door lets go of the tablet, so wiping costs the
map. When the tablet is on the floor, or loose things cover it, tap it to pick it up. Keys:
J/L/K/I calls, F flare, G grip (held), 1 wipers (held), 2 door (held), 3 horn, 4 tablet, 5 clutter.
Settings has "Driver's readouts": minimal (the default) leaves speed, gear and stage progress to
the driver's-seat dials.

**Voice.** Online, the two players can talk through the room server: the mic switch is in the
room, open mic or push-to-talk. In the stage a small light at the top shows who is talking (green
you, amber the other player); in push-to-talk, hold that light to speak. The voice is compressed
to about 88 kbit/s while talking and is the first thing dropped when the connection is struggling,
so the car's data always gets through.

**Stages.** Hollow Farm (countryside, gravel, sheep), Switchback Pass (mountain at dusk, walls
and drops), Drowned Wood (forest in fog turning to rain, mud and fords) and Wild Card (a new
road every time). Time of day (day, dusk, night) and weather (clear, rain, fog, snow) can be
chosen for any stage and change how far the driver can see and how much grip there is.

**Chaos, all of it affecting the car.** Mud and splashes cover the windscreen until the wipers
clear it. A hard hit can open the door, which slows the car until the navigator shuts it, and
knock the tablet to the floor. Animals wander onto the road and move off if you use the horn.
Off the edge of a mountain road the car is put back with a time penalty. Damage costs power.

**Modes.** Online co-op (two phones, room code, roles swapped in the room). Solo rally (a computer
navigator who reads the real road ahead, in one of three personalities and voices: Marta, calm
and early; Dede, late and loud; Unit 7, a machine). Play on the menu goes straight into a solo
stage. Settings has "Play both seats here", both roles side by side on one device, for trying
things out.

## The stack, and why

The brief asked for Unity with Photon. Unity needs a desktop machine to build, and the person
this was made for works from a phone, so the project continues on what it already was: Kotlin and
the Android SDK, built and tested in a cloud container, with the APK committed for download.

- **3D:** OpenGL ES 3.0 written directly, behind a small `Gl` interface so the same renderer runs
  in desktop tests (through LWJGL) and on the phone. Cars, trees, rocks, fences, houses and
  animals are Kenney's CC0 model packs (`third_party/kenney/`), converted at build time into one
  compact file (`app/src/main/assets/models/models.bin`, `./gradlew :render:convertModels`), so the
  phone never parses glTF or decodes images. The driver's-seat view has a modelled cabin with a
  steering wheel that turns with the front wheels.
- **Physics:** a world-space bicycle model with weight transfer, tyre slip curves per surface,
  handbrake on the rear axle, simple suspension (roll, pitch, heave) and collision response.
- **Online:** a small Node relay (`server/`) that pairs two phones by room code and passes
  frames between them, with reconnection kept open for two minutes. It is deployed on Render's
  free plan from `render.yaml`. Photon would have meant an account, an app id and an SDK; a relay
  that knows nothing about the game is simpler and free.
- **Audio:** synthesised in code (engine by RPM, tyres by surface, wind, rain, wipers, impacts,
  UI), streamed through `AudioTrack`. The navigator's voice is the phone's own text-to-speech.

## Project layout

| Module | What is in it |
| --- | --- |
| `core` | Pure Kotlin, no Android. Track generation and pace notes, car physics, the stage rules and cabin chaos, the AI navigator, the session (lobby, roles, ready, start, snapshots, interpolation, resync) and the wire protocol. |
| `online` | `RelayLink`: the WebSocket connection to the room server, with create/join, status, latency and automatic resume. |
| `audio` | The software mixer and its patches; pure Kotlin. |
| `render` | The GLES 3.0 world renderer: road mesh, terrain, scenery, the car, sky, fog, rain, night lights. |
| `app` | The Android app: menus, room, game screen, HUD, navigator tablet, the GL view, sound and voice glue. |
| `server` | The room relay (Node 20+, one dependency). |

## When a stage starts

The whole stage's 3D world (road, ground, trees, fences, houses) is built when the stage starts.
That happens on a background thread, on both phones (the navigator's phone draws the view from
the passenger seat); until it is done the screen says "Building the stage…". The countdown and
the clock wait until both phones have it on screen: the navigator's phone tells the driving one
when its world is up. A navigator's phone that has not answered a minute after the driver's is
ready is not waited for any longer, and the driver is told so.

## Build and run

Needs JDK 17 and the Android SDK (platform 36).

```bash
./gradlew :app:assembleRelease        # app/build/outputs/apk/release/app-release.apk (what dist/ holds)
./gradlew :app:assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
```

Room server, locally: `cd server && npm ci && npm start` (port 8080). In the app, type
`192.168.x.y:8080` as the server for a local test; a bare host such as `name.onrender.com` is
used as `wss://name.onrender.com/ws`.

## Test

```bash
./gradlew :core:test :online:test :audio:test :render:test :app:testDebugUnitTest :app:lintDebug
(cd server && npm ci && npm test)
```

`:online:test` and the online flows in `:app:testDebugUnitTest` start the real relay from
`server/` with Node, so run `npm ci` in `server/` first. The app tests save every screen to
`app/build/screens/`; the renderer tests save frames to `render/build/shots/`; the audio tests
write listenable WAVs to `audio/build/demo/`.

## Tuning

| To change | Edit |
| --- | --- |
| Handling of a car: power, mass, grip, brakes, steering speed | `core/.../game/Garage.kt` (`CarSpec`) |
| Grip and drag of each surface | `Surface` in `core/.../track/Track.kt` |
| A stage: road, clock, medals, weather turn | `core/.../game/Stages.kt` |
| How far the driver sees by time and weather | `core/.../game/Conditions.kt` |
| Mud, wipers, door, tablet (slide, grip, knocks), animals | constants in `core/.../game/StageRun.kt` |
| When and how the computer navigator speaks | `core/.../nav/AiNavigator.kt`, `nav/PaceNotes.kt` |
| Snapshot rate and interpolation delay | `Session.SNAPSHOT_INTERVAL`, `RemoteRun.DELAY` |
| Colours and type | `app/.../game/Ink.kt`, `res/values/colors.xml` |

## What has and has not been checked

Checked here, on the build machine: 696 automated tests pass (core 474, online 77, audio 51,
render 51, app 43) and the relay's own 54; Android lint reports no errors; the debug APK builds.

- Two phones over the internet were simulated by two app instances on the JVM talking through the
  real relay process: making a room, joining by code, stage choice reaching the guest, Ready,
  Start, the guest's phone following the host's car (within 12 m, without simulating its own),
  calls and cabin chores reaching the driver, the same result on both phones, back to the room,
  leaving, a wrong code, and the stage being held when the connection drops.
- The 3D renderer's real GLSL ran on Mesa (OpenGL ES 3.2) offscreen, and over 100 frames were
  looked at: every stage from the driver's seat and the passenger seat, each condition, each car, the open door.
- The audio mixer was checked by measurement (levels, spectra, speed, no allocation), not by ear;
  WAVs are in `audio/build/demo/`.

- The APK in `dist/` was installed on an Android 9 emulator (x86, software CPU and GPU, so very
  slow): the menu, a solo stage (it waits on "Building the stage…", then the 3D world from the
  driver's seat, the clock starting only once the world is up, running out of time), typing in
  the text fields, and making a room on a relay on the build machine.

| Emulator: waiting for the world | Emulator: the stage |
| --- | --- |
| ![Building](docs/screens/emulator-building-stage.png) | ![Cockpit](docs/screens/emulator-cockpit.png) |

Not checked on a real phone, because the build machine has none. So these are untested in
practice: the GL view on a real GPU and its frame rate, how long a phone takes to build a stage,
the `AudioTrack` stream and the text-to-speech voice, haptics, touch feel (including holding the grip with one thumb while the other hand works), the
microphone, echo and voice delay on real phones, and two real phones on
mobile data through Render. The APK in `dist/` is a release build (shrunk and optimised by R8), signed with a debug key so
it installs from a download.

Known gaps: after a dropped connection comes back, the stage stays paused until someone taps
Resume. On Switchback Pass a driver alone is about as fast as a crew, so the navigator matters
less there than on the other stages. Stage clocks and medal times were set from a scripted
crew's runs, not from people.

## Credits

Type is Barlow and Barlow Condensed by Jeremy Tribby, under the SIL Open Font License
(`licenses/Barlow-OFL.txt`). 3D models are by Kenney (www.kenney.nl), released under CC0
(`third_party/kenney/LICENSE.txt`). The game, its stages, characters and sounds are original;
nothing is taken from any other game.
