# Left Six

The name is a pace note: "left six" is the fastest, gentlest left bend a co-driver can call. The
icon is that call drawn as a road, a 6 that bends left off the horizon and runs down to you.

![Left Six icon and menu lockup](docs/screens/brand.png)

A two-phone co-op rally game for Android. One phone drives. The other phone, anywhere else with
an internet connection, sits in the passenger seat with the map on a tablet, and has to say what is coming.
If the navigator stops talking, the driver goes off the road.

The driver's phone is the only place the car exists. It runs the physics and sends what happened
to the navigator's phone twenty times a second; the navigator's phone shows that car a tenth of a
second late (up to three tenths on a jittery connection), timed by the driving phone's own clock so it moves smoothly, and sends back calls and cabin chores. There are never two cars.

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

Kurulacak sunucu yok, adres yazılmaz. İki telefonda internet olması yeter (Wi-Fi ya da mobil
veri; aynı ağda olmaları gerekmez).

1. `dist/pacenote-rally.apk` dosyasını GitHub'dan **iki telefona** indir ve aç (Android
   "bilinmeyen kaynaklardan yükleme" izni ister).
2. **Telefon A:** **Play online** → **Make a room**. Kısa bir "Connecting…" sonrası beş harfli
   oda kodu çıkar (ör. `K7QPZ`).
3. **Telefon A:** **Koda dokun** ve WhatsApp ya da başka bir uygulamayla B'ye gönder. Giden mesaj
   yalnızca kodu içerir: `Left Six room code: K7QPZ`.
4. **Telefon B:** **Play online** → kodu kutuya yaz (küçük harf de olur; mesajın tamamını
   yapıştırmak da olur) → **Join** → **Ready**.
5. **Telefon A:** etabı, saati, havayı ve arabayı seç, **Start**. A sürer, B okur.

Kod yanlışsa birkaç saniye içinde "No room with that code" yazar; oda doluysa "That room already
has two players". İnternet yoksa ya da hiçbir oda servisine ulaşılamazsa bunu da söyler.

**Direksiyon:** sol alttaki iki büyük düğme, **◀** ve **▶**. Basılı tuttukça direksiyon o yöne
döner, bırakınca ortaya (döndüğünden daha hızlı) geri gelir; kısa dokunuş küçük bir düzeltmedir,
ikisi birden basılıysa direksiyon düzdür. Gaz, fren ve el freni sağ altta. **Settings →
Steering sensitivity** ile direksiyonun ne kadar çabuk döneceğini beş adımda seçebilirsin (Very
gentle … Very quick, varsayılan Normal). Eski "parmağı kaydır" direksiyonu **Settings → Steering:
Slide** ile hâlâ seçilebilir; o zaman hassasiyet tam kilit için ne kadar kaydırılacağını belirler.

**Sesli sohbet:** odada mikrofonu aç (Android izin ister). Açık mikrofon ya da bas-konuş seçilebilir;
oyun sırasında ekranın üstündeki küçük ışık kimin konuştuğunu gösterir, bas-konuşta ona basılı tut.

## How it plays

**Driver.** Steer with the two big buttons bottom left, Left and Right: holding one winds the
wheel towards full lock, letting go brings it back to the centre (quicker than it winds on), a
short tap is a small correction and both together hold it straight; a thin gauge above them shows
how much lock is on. Settings has "Steering sensitivity" in five steps (Very gentle 1.2, Gentle 1.8,
Normal 2.6, Quick 3.4, Very quick 4.6 full locks a second) and "Steering: Buttons / Slide"; the
slide is the old way (a thumb anywhere on the left half, lock in proportion to how far it moves
from where it landed, full lock at 25% down to 8% of the driver's width by sensitivity). Gas and
brake are the big pads bottom right, the handbrake sits above the brake. The view is always from the driver's seat (the car is left-hand drive), with the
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
Settings has "Driver's readouts": minimal (the default) shows only a small gear and speed readout
with shift lights low in the middle; full adds stage progress and the distance to the next checkpoint.
At each checkpoint the driver sees the gap to the crew's best run on that stage (green up, red down),
and the finish lands with a banner, the time and the gap before the summary.

**Voice.** Online, the two players can talk through the room's connection: the mic switch is in the
room, open mic or push-to-talk. In the stage a small light at the top shows who is talking (green
you, amber the other player); in push-to-talk, hold that light to speak. The voice is compressed
to about 88 kbit/s while talking and is the first thing dropped when the connection is struggling,
so the car's data always gets through.

**Stages.** Nine, shown easiest first with the Wild Card last; each card says how hard it is.
Hollow Farm (easy: countryside, gravel, sheep). Skylark Moor (medium: fast moorland gravel, blind
crests and jumps, where the car flies and cannot steer). Switchback Pass (medium: mountain at
dusk, walls and drops). Drowned Wood (hard: forest in fog turning to rain, mud and fords).
Gullscar Point (hard: harbour tarmac, clifftop gravel over the sea, a quarry of mud, three fords
across the beach; the surface often changes in mid-corner and the notes say so, "onto gravel").
Frostmere (hard: pines in falling snow, with sheet ice on the lake shore and on corner apexes;
ice keeps almost no grip in any weather). Rustwall Gorge (very hard: a narrow ledge in a red
gorge, wall on one side and drop on the other, bends that close into hairpins over blind brows).
The Long Haul (very hard: 5.5 km through moor, woods, village and rock, four checkpoints, rain
from 60 %). Wild Card (a new road every time). Time of day (day, dusk, night) and weather (clear, rain, fog, snow) can be
chosen for any stage and change how far the driver can see and how much grip there is.

**Chaos, all of it affecting the car.** Mud and splashes cover the windscreen until the wipers
clear it. A hard hit can open the door, which slows the car until the navigator shuts it, and
knock the tablet to the floor. Animals wander onto the road and move off if you use the horn.
Off the edge of a mountain road the car is put back with a time penalty. Damage costs power.

**Modes.** Online co-op (two phones, room code, roles swapped in the room): Make a room gives a
five-character code, tapping it shares "Left Six room code: K7QPZ", and the other phone types
the code (or pastes the whole message) and taps Join. Nothing else is set up. Solo rally (a computer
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
- **Online:** no server of our own. Both phones meet on a free public MQTT broker over secure
  WebSockets (`wss://broker.emqx.io:8084/mqtt`, then `wss://broker.hivemq.com:8884/mqtt`, then
  `wss://test.mosquitto.org:8081/mqtt`), through a small MQTT 3.1.1 client written over OkHttp
  (`online/.../mqtt/`). The phone making the room takes the first broker that accepts it; the
  code's first letter says which one, so the joining phone goes straight there. Topics are
  `pnrally/v1/<hash of the code>/…`, never the code itself. **The brokers are public**: anyone
  can see that traffic goes by, so every payload is encrypted with AES-GCM under a key made from
  the room code (PBKDF2), with a fresh nonce per message. A five-character code is not a password,
  so this keeps the game private from passers-by, not from someone determined to try every code.
  Presence is a retained message cleared by the maker's Last Will; the other phone being away
  shows from its Last Will or two-second heartbeats going quiet, and it has two minutes to come
  back, as the old relay allowed. Game frames go at QoS 0; voice is dropped first when the
  connection backs up. A room stays on the broker it was made on: if that broker drops a phone,
  the phone reconnects to the same one (it cannot move the room to another mid-game).
  `server/` still holds the earlier Node relay and `RelayLink` still talks to it (its tests run),
  but the app no longer uses it and no longer asks for any address.
- **Audio:** synthesised in code (engine by RPM, tyres by surface, wind, rain, wipers, impacts,
  UI), streamed through `AudioTrack`. The navigator's voice is the phone's own text-to-speech.

## Project layout

| Module | What is in it |
| --- | --- |
| `core` | Pure Kotlin, no Android. Track generation and pace notes, car physics, the stage rules and cabin chaos, the AI navigator, the session (lobby, roles, ready, start, snapshots, interpolation, resync) and the wire protocol. |
| `online` | `MqttLink`: the room over a public MQTT broker (create/join, status, latency, automatic resume, encryption), the MQTT client and packet codec, room codes, voice. `RoomLink` is the interface the app sees; `RelayLink` is the same over the optional Node relay. |
| `audio` | The software mixer and its patches; pure Kotlin. |
| `render` | The GLES 3.0 world renderer: road mesh, terrain, scenery, the car, sky, fog, rain, night lights. |
| `app` | The Android app: menus, room, game screen, HUD, navigator tablet, the GL view, sound and voice glue. |
| `server` | Optional: the earlier room relay (Node 20+, one dependency). The app does not need it. |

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

The app's broker list is `MqttLink.BROKERS`; its order is part of the protocol (a code's first
letter points at a position), so new brokers go at the end.

## Ads

The app carries Google AdMob ads (`app/.../ads/`), and never while anyone is driving.

- **Banner** (adaptive, anchored): at the foot of the stage select (Solo), the garage, the online
  screen and the room. Never on the main menu, in a stage, on the pause card or on the result.
  Those four screens keep the banner's height free whether or not an ad has come, so nothing sits
  under it; on a short phone held sideways (under 480 dp tall) they drop a line of description to
  make the room (the navigator's note and the cards' length line on Solo and in the room, where the
  stage cards also go above the light and weather; the garage puts the drive beside the car names). With the keyboard up
  on the online screen the banner steps aside.
- **Full-screen (interstitial):** only as a finished stage's result comes up, solo or online, on
  each phone by itself (`AdPacing`): never on the first finish after the app starts, at most once
  every three finished stages, and at least three minutes after the last one. A stage that ends
  out of time or wrecked does not count. If no ad is loaded it is skipped without a word, and the
  next one is loaded after each is shown. The game's sound is held while it shows. Online, the
  phone keeps answering the other one from the background meanwhile, as when it is put away for a
  moment; the stage is already over.
- **Consent:** at launch the app asks Google's User Messaging Platform whether consent is needed
  (EU, UK and wherever else the rules say) and shows its form if so; only after that does the ad
  SDK start (on a background thread) and load anything. **Settings → Privacy options** appears
  when the rules ask for a way to change that choice.

**IDs.** Debug builds and every test use Google's test IDs (app
`ca-app-pub-3940256099942544~3347511713`, banner `…/9214589741`, interstitial `…/1033173712`),
whatever is configured, so testing never asks for a real ad. Release builds use the owner's IDs,
which are in `gradle.properties` (they are not secret; they are inside every APK):

```properties
admobAppId=ca-app-pub-9973251724023580~9314018585
admobBanner=ca-app-pub-9973251724023580/4950946791
admobInterstitial=ca-app-pub-9973251724023580/4759375102
```

The same keys can be given as `-PadmobAppId=… -PadmobBanner=… -PadmobInterstitial=…` or in
`local.properties`. The app ID goes into the manifest's `com.google.android.gms.ads.APPLICATION_ID`
(a manifest placeholder), the unit IDs into `BuildConfig`. A key left out falls back to Google's
test ID; a release build whose interstitial is missing or is the test unit requests no
interstitials at all (`AdUnits.interstitialsOn`), so a store build never shows test ads between
stages. The APK in `dist/` is built from whatever was configured when it was made: an older one, or
one built without these properties, is on test IDs.

**Before publishing on Google Play:**

- Put an `app-ads.txt` on the developer website listed in the Play Console, with the line AdMob
  gives for this publisher ID (AdMob → Apps → app-ads.txt), and wait for AdMob to verify it.
- Fill in the Play Console **Data safety** form: the app collects and shares the device's
  **advertising ID** (and the other data the Google Mobile Ads SDK lists) for advertising, and
  answer the **Advertising ID** declaration (App content) with "yes, for advertising". Mark the app
  as containing ads.
- The `com.google.android.gms.permission.AD_ID` permission is merged into the manifest by the ads
  SDK; nothing needs adding by hand. Keep it: without it the advertising ID reads as zeros.
- Link the app to its store listing in AdMob once it is published, and set up the consent message
  (GDPR, and US states if wanted) under AdMob → Privacy & messaging, or the UMP form has nothing
  to show.

Not checked here: real ads have never been served from this build machine (no device, and the
build is tested with a fake ad network). Consent forms, banner fill, interstitial show and dismiss,
and how an ad over one phone feels to the other player online are only known once it runs on a
real phone.

## Test

```bash
./gradlew :core:test :online:test :audio:test :render:test :app:testDebugUnitTest :app:lintDebug
(cd server && npm ci && npm test)
```

The online tests cannot reach the public brokers, so `:online:test` and the online flows in
`:app:testDebugUnitTest` start a local MQTT broker (aedes behind `ws`, in
`online/src/test/broker/`) with Node; the tests run `npm ci` there themselves the first time.
The relay tests in `:online:test` start the Node relay from `server/`, so run `npm ci` in
`server/` too. The app tests save every screen to
`app/build/screens/`; the renderer tests save frames to `render/build/shots/`; the audio tests
write listenable WAVs to `audio/build/demo/`.

## Tuning

| To change | Edit |
| --- | --- |
| Handling of a car: power, mass, grip, brakes, steering speed | `core/.../game/Garage.kt` (`CarSpec`) |
| Steering buttons' wind-on and return rates, slide length per sensitivity | `DriverPad.Sensitivity` in `core/.../input/DriverPad.kt` |
| Grip and drag of each surface | `Surface` in `core/.../track/Track.kt` |
| A stage: road, clock, medals, weather turn | `core/.../game/Stages.kt` |
| How far the driver sees by time and weather | `core/.../game/Conditions.kt` |
| Mud, wipers, door, tablet (slide, grip, knocks), animals | constants in `core/.../game/StageRun.kt` |
| When and how the computer navigator speaks | `core/.../nav/AiNavigator.kt`, `nav/PaceNotes.kt` |
| Snapshot rate and interpolation delay | `Session.SNAPSHOT_INTERVAL`, `RemoteRun.DELAY` and `MAX_DELAY` |
| How the navigator's phone draws its 3D view (no post pass, smaller buffer) | `WorldView.seatLook`, `NAVIGATOR_BUFFER_SCALE` |
| Colours and type | `app/.../game/Ink.kt`, `res/values/colors.xml` |

## What has and has not been checked

Checked here, on the build machine: 898 automated tests pass (core 537, online 142, audio 60,
render 59, app 100) and the old relay's own 54; a bot playtest of every stage, car, time of day and
weather is written up in `docs/playtest.md`; Android lint reports no errors; the release APK builds.
On the Android 9 emulator (software GL) the new main menu shows the live 3D car at dusk
(`docs/screens/emulator-menu.png`) and **Drive now** starts the stage with the new lighting
(`docs/screens/emulator-cockpit.png`); the garage and stage select show the same live 3D car
(`docs/screens/emulator-garage.png`, `emulator-stage-select.png`). A self-review of the game, with
what was fixed and what was not, is in `docs/review.md`. The five newer stages, from the cockpit and
from behind, are in `docs/screens/new-stages.png` (rendered off-screen, not on a phone).

- **Graphics on real phones are not measured.** Tone mapping, bloom, sun shadows and the new sky
  have only run on Mesa (llvmpipe) and the emulator's SwiftShader. Frame time on a phone GPU and
  whether every driver handles the shadow map are unknown. The low-graphics setting turns off
  shadows and post-processing; medium and high add them (see `WorldRenderer.tier`).
- **Turning and braking:** braking with the wheel turned keeps some front grip for steering
  (`BRAKE_STEER_SHARE` in `CarPhysics`): from 72 km/h, full brake and full lock now turn the car
  about 30° in 1.2 s instead of 6°. The rear grips less than before (`rearGrip` 1.02,
  `rearStiff` 1.15) and yaw damping is lighter, so full lock at 72 km/h on gravel holds a
  28 m corner instead of 34 m. Only measured in the simulation, not felt on a phone.
- **Steering:** full lock is about 35° at low speed and follows tyre grip at speed
  (`CarSpec.lockAt`, `lockGrip`, `turnDriveCut` in `core/.../sim/CarPhysics.kt`); the cockpit wheel
  turns about 400° each way to match (`render/.../SteeringWheel.kt`).

- **The public MQTT brokers have not been reached from here**: the build machine's network does
  not allow them. Everything online was tested against a local MQTT broker (aedes, over
  WebSocket on `/mqtt` with the `mqtt` subprotocol, like the public ones). Whether
  `broker.emqx.io`, `broker.hivemq.com` and `test.mosquitto.org` are up, accept these
  connections, carry 20 frames a second plus voice without throttling, keep retained messages
  and send Last Wills as the local one does, is not known until two phones try.
- Against the local broker: the MQTT packet codec (lengths, every packet used, split and joined
  frames, malformed input), encryption (round trip; any changed byte, another code or another
  topic rejected; a listener on the broker sees neither the code nor the game), and the room:
  making one, joining by code in any case, a wrong code (no such room after a few seconds), a
  third phone (room full), a code already in use being skipped, the first broker refusing and the
  room made on the second with the joiner following, no broker answering, frames both ways at
  20 Hz, voice beside them, latency, either phone leaving, either phone dropping and coming back,
  the broker cutting everyone off, a silent reconnection, a phone going quiet (heartbeat), and
  the two-minute grace (shortened) running out on either side. Two whole game sessions played a
  stage through it with both kinds of drop.
- Two phones were simulated by two app instances on the JVM through the local broker: Make a room
  (no address anywhere on the screen), joining by code, the whole shared message pasted into Join,
  stage choice reaching the guest, Ready, Start, the guest's phone following the host's car
  (within 12 m, without simulating its own), calls and cabin chores reaching the driver, the same
  result on both phones, back to the room, leaving, a wrong code, no room service reachable (and
  no internet), and the stage being held when the broker goes away.
- The 3D renderer's real GLSL ran on Mesa (OpenGL ES 3.2) offscreen, and over 100 frames were
  looked at: every stage from the driver's seat and the passenger seat, each condition, each car, the open door.
- The audio mixer was checked by measurement (levels, spectra, speed, no allocation), not by ear;
  WAVs are in `audio/build/demo/`.

- The APK in `dist/` was installed on an Android 9 emulator (x86, software CPU and GPU, so very
  slow): the menu, a solo stage (it waits on "Building the stage…", then the 3D world from the
  driver's seat, the clock starting only once the world is up, running out of time), typing in
  the text fields, and (with the earlier build) making a room on a relay on the build machine; the
  build with the public brokers has not been on the emulator.

| Emulator: waiting for the world | Emulator: the stage |
| --- | --- |
| ![Building](docs/screens/emulator-building-stage.png) | ![Cockpit](docs/screens/emulator-cockpit.png) |

Not checked on a real phone, because the build machine has none. So these are untested in
practice: the GL view on a real GPU and its frame rate, how long a phone takes to build a stage,
the `AudioTrack` stream and the text-to-speech voice, haptics, touch feel (including holding the grip with one thumb while the other hand works, and how the steering buttons' rates feel), the
microphone, echo and voice delay on real phones, and two real phones on
mobile data through the public brokers. The APK in `dist/` is a release build (shrunk and optimised by R8), signed with a debug key so
it installs from a download.

Known gaps: after a dropped connection comes back, the stage stays paused until someone taps
Resume. On Switchback Pass a driver alone is about as fast as a crew, so the navigator matters
less there than on the other stages. Stage clocks and medal times were set from a scripted
crew's runs, not from people: for the five newer stages the perfect-notes test crew drives every
car, gold is a few per cent over the fastest car (3 % on Rustwall Gorge, 10 % on Skylark Moor),
silver and bronze further out, and every car must finish inside bronze (`NewStagesTest`; the
table is in `Stages.kt`).

## Credits

Type is Barlow and Barlow Condensed by Jeremy Tribby, under the SIL Open Font License
(`licenses/Barlow-OFL.txt`). 3D models are by Kenney (www.kenney.nl), released under CC0
(`third_party/kenney/LICENSE.txt`). The game, its stages, characters and sounds are original;
nothing is taken from any other game.

### Play Store bundles (AAB)

`dist/` holds two bundles signed with the Play **upload key** (kept outside the repository):

- `left-six-test-ads.aab`: versionCode 3, Google's test ad units, interstitials included. For an internal testing track.
- `left-six-real-ads.aab`: versionCode 4, the owner's real ad units. For production.

Build them again with the upload key in `local.properties` (or as `-P` flags):
`uploadStoreFile`, `uploadStorePassword`, `uploadKeyAlias`, `uploadKeyPassword`. Then run:

    ./gradlew :app:bundleRelease -PadmobTestAds=true -PversionCode=<n>   # test ads
    ./gradlew :app:bundleRelease -PversionCode=<n+1>                     # real ads

Every upload to Play needs a higher versionCode than the last one.
