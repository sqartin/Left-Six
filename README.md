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

**A. Oda sunucusunu kur (bir kez; telefondan yapılabilir, yaklaşık 5 dakika).**

1. Telefonun tarayıcısında <https://dashboard.render.com> adresini aç.
2. **GitHub ile giriş yap** (Sign in with GitHub) ve Render'ın GitHub'a erişmesine izin ver.
3. Sağ üstteki **New** düğmesine bas, açılan listeden **Blueprint**'i seç.
4. Depo listesinden **sqartin/RightRightRight**'ı seç (listede yoksa "Configure GitHub" ile bu
   depoya izin ver). Dal olarak `ccr-a8c90ff0-6esj93` gelir; o deponun varsayılan dalı, değiştirme.
5. Render bir **Blueprint Name** ister: ne yazdığın önemli değil, örneğin `pacenote` yaz.
   Altında `render.yaml`'dan okunan tek servis görünür: **pacenote-relay** (Free).
6. **Apply** (ya da **Deploy Blueprint**) düğmesine bas. Kart, ödeme ya da başka bir ayar istemez.
7. Birkaç dakika bekle. Dashboard'da **pacenote-relay** servisine dokun; durumu **Live** olunca hazır.
8. Servis sayfasının en üstünde, adının altında `https://pacenote-relay-xxxx.onrender.com` gibi
   bir adres var (`xxxx` sana özel). Ona uzun basıp **kopyala**.

**B. Oyunu kur.** `dist/pacenote-rally.apk` dosyasını GitHub'dan iki telefona indir ve aç
(Android "bilinmeyen kaynaklardan yükleme" izni ister).

**C. Oyna.**

1. **Telefon A:** Online co-op → **Room server address** kutusuna adresi yapıştır (başında
   `https://` olsun olmasın, sonunda `/` olsun olmasın, araya boşluk girsin, fark etmez) →
   **Check server**. "… is up" yazarsa sunucu hazır. "The server is waking up" yazarsa bekle:
   ücretsiz plan 15 dakika kullanılmayınca uyur ve uyanması bir dakikayı bulabilir; uygulama
   90 saniye boyunca dener. Başka bir hata çıkarsa (adres yanlış, internet yok, Render'da böyle bir
   servis yok) ne yapılacağını orada yazar.
2. **Telefon A:** **Make a room**. Beş harfli oda kodu çıkar. **Koda dokun** ve WhatsApp ya da
   başka bir uygulamayla B'ye gönder. Giden mesaj sunucu adresini de içerir:
   `Pacenote Rally room K7QPZ on pacenote-relay-xxxx.onrender.com`.
3. **Telefon B:** Online co-op → gelen **mesajın tamamını** kopyala ve "Room code, or paste the
   message" kutusuna yapıştır. Uygulama kodu ve sunucuyu kendisi ayırır, sunucu kutusunu doldurur.
   **Join** → **Ready**.
4. **Telefon A:** etabı, saati, havayı ve arabayı seç, **Start**. A sürer, B okur.

Çalışan son sunucu hatırlanır: bir dahaki sefere kutu dolu gelir ve altında "Last used server"
yazar. Wi-Fi ya da mobil veri fark etmez; iki telefonun aynı ağda olması gerekmez.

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
how much lock is on. Settings has "Steering sensitivity" in five steps (Very gentle 0.9, Gentle 1.3,
Normal 1.8, Quick 2.5, Very quick 3.5 full locks a second) and "Steering: Buttons / Slide"; the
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

**Modes.** Online co-op (two phones, room code, roles swapped in the room). The online screen's
Check server asks the room server's `/health` page whether it is up, says when a sleeping free
server is waking (it keeps asking for 90 s), and explains a wrong address, no internet or no such
service on Render; the last server that worked is filled in next time. Tapping the room code in
the room shares "Pacenote Rally room K7QPZ on pacenote-relay-xxxx.onrender.com"; pasted whole into
the other phone's code box, it fills in both the code and the server. Solo rally (a computer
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
used as `wss://name.onrender.com/ws` (and checked at `https://name.onrender.com/health`). What a
person may paste is cleaned up first: spaces anywhere, quotes, a trailing dot or slash, an
`https://` in front (`RelayUrl` in `online/`; invites are `RoomInvite`, the check `RelayCheck`).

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
| Steering buttons' wind-on and return rates, slide length per sensitivity | `DriverPad.Sensitivity` in `core/.../input/DriverPad.kt` |
| Grip and drag of each surface | `Surface` in `core/.../track/Track.kt` |
| A stage: road, clock, medals, weather turn | `core/.../game/Stages.kt` |
| How far the driver sees by time and weather | `core/.../game/Conditions.kt` |
| Mud, wipers, door, tablet (slide, grip, knocks), animals | constants in `core/.../game/StageRun.kt` |
| When and how the computer navigator speaks | `core/.../nav/AiNavigator.kt`, `nav/PaceNotes.kt` |
| Snapshot rate and interpolation delay | `Session.SNAPSHOT_INTERVAL`, `RemoteRun.DELAY` |
| Colours and type | `app/.../game/Ink.kt`, `res/values/colors.xml` |

## What has and has not been checked

Checked here, on the build machine: 740 automated tests pass (core 489, online 96, audio 51,
render 51, app 53) and the relay's own 54; Android lint reports no errors; the debug APK builds.

- Two phones over the internet were simulated by two app instances on the JVM talking through the
  real relay process: making a room, joining by code, stage choice reaching the guest, Ready,
  Start, the guest's phone following the host's car (within 12 m, without simulating its own),
  calls and cabin chores reaching the driver, the same result on both phones, back to the room,
  leaving, a wrong code, and the stage being held when the connection drops. Check server was run
  against the real relay (up), a port with nothing on it, a name that does not exist, a stand-in
  for a sleeping server that holds its first answer, and one that answers 503 while starting; the
  room invite was shared from one app and pasted whole into the other's Join box. Check server
  has not been run against a real sleeping Render service from here.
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
the `AudioTrack` stream and the text-to-speech voice, haptics, touch feel (including holding the grip with one thumb while the other hand works, and how the steering buttons' rates feel), the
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
