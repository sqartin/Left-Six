"""Seven more Turkish reels (1080x1920, 30 fps), each cut its own way from the game's own footage.

    2  arkadas        friendship and trust: both seats, the banter, a left taken to the right
    3  kazalar        fails: real crashes, a freeze frame and a line on each
    4  gece           night, fog and headlamps: long shots, almost no words
    5  pov            the right-hand seat: the tablet, the calls, what the driver can see
    6  arabalar       the three cars through the same corner
    7  meydan-okuma   the two "very hard" stages and the ice, against the clock
    8  nasil-oynanir  how to play, in three steps, on the app's own screens

The footage, tablets, screens and engine sound come from the tests (`render_footage_tr.sh` runs
them: ReelTest with -Preel.set=tr, ReelTabletTest, ReelScreensTest, ReelSoundTest); the music and
effects are synthesised in `reel_kit.py`. Videos and covers go to store/reels/tr/.

    python3 store/reels/make_reels_tr.py [--only 3,5] [--clips DIR] [--work DIR] [--out DIR]
"""
import argparse, math, os, re, sys
import numpy as np
from PIL import Image, ImageChops, ImageDraw, ImageFilter, ImageOps

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import make_reel as K
import reel_kit as R
from reel_kit import (Src, Video, INK, AMBER, CREAM, RED, W, H, HALF, FPS, SR, TEXT_CX, font, text_layer, pill, place, zoomed, ease_out,
                      ease_back, pop, fade, shade, tint, bubble, sticker, spaced, add, play, tone)

ROOT = K.R
FREE = "Google Play'de ücretsiz"
C = None      # the clips' directory
WORK = None
OUT = None

def tablet(clip, frame, base=None):
    d = f"{base or C}/{clip}_tablet"
    n = len(os.listdir(d))
    return Image.open(f"{d}/{min(max(frame, 0), n - 1):04d}.png").convert("RGBA")

_mask = None
def tablet_only(clip, frame):
    """The tablet and the hand on it, without the sheet's upper part: there the app draws the mud
    on the windscreen, which only fits the app's own framing of the seat."""
    global _mask
    im = tablet(clip, frame)
    if _mask is None:
        g = Image.new("L", (1, im.height))
        for y in range(im.height): g.putpixel((0, y), int(255 * min(1.0, max(0.0, (y - 392) / 22))))
        _mask = g.resize(im.size)
    im.putalpha(ImageChops.multiply(im.split()[3], _mask))
    return im

def finish(v, music, sfx, cover, clips=None, **kw):
    """Writes the video, its sound and its cover."""
    silent = f"{WORK}/{v.name}-video.mp4"; wav = f"{WORK}/{v.name}.wav"
    out = f"{OUT}/reels-tr-{v.name}.mp4"
    v.render(silent, post=kw.pop("post", None), crf=kw.pop("crf", 23))
    R.mix(v, clips or C, music, sfx, wav, **kw)
    R.mux(silent, wav, out)
    cover.convert("RGB").save(f"{OUT}/reels-tr-{v.name}-cover.png")
    print(f"{out}: {v.total:.1f} s, {os.path.getsize(out) / 1e6:.1f} MB")

def cover_base(img, logo_y=330, logo_w=520, top=820, strength=235):
    """A frame with the logo on a dark band at the top, ready for the cover's headline."""
    f = img.convert("RGBA")
    shade(f, 0, top, strength=strength, power=1.1)
    place(f, K.logo_image(logo_w), W // 2, logo_y)
    return f

# =========================================================================== 3: fails
def kazalar():
    v = Video("3-kazalar", C)
    BPM = 132; beat = 60 / BPM
    logo = K.logo_image(660)
    # (clip, the moment it goes wrong, seconds shown before it, the line, seconds after the freeze)
    def impact(clip, after=0.0):
        return R.first_event(R.read_csv(f"{C}/{clip}.csv")[0], "IMPACT", after)
    fails = [
        ("k_rock", impact("k_rock"), 2.3, "Kaya solda\ndemiştim.", -5),
        ("k_brake", impact("k_brake"), 1.6, "Fren neydi?", 4),
        ("k_ice", 3.3, 1.9, "Buzda el freni.\nCesurca.", 5),
        ("k_gorge", impact("k_gorge"), 1.7, "Firkete dedim,\nduvar demedim.", -4),
        ("k_wood", impact("k_water"), 1.5, "O ağaç notlarda\nyoktu.", 3),
    ]
    hook1 = text_layer([("Notu geç", CREAM)], 150, stroke=4)
    hook2 = text_layer([("OKURSAN…", AMBER)], 190, stroke=5)
    music_on = []; hits = []
    FREEZE = 1.25
    for i, (clip, at, lead, line, rot) in enumerate(fails):
        file = "k_water" if clip == "k_wood" else clip
        path = f"{C}/{file}_chase.mp4"
        late = 0.10                                   # a few frames past the hit, so the freeze shows it
        src0 = at + late - lead
        run = Src(path, src0, W, H)
        stick = sticker(line, 118, rot=rot)
        count = pill(f"{i + 1}/{len(fails)}", 60, bg=INK, fg=CREAM)
        still = {}
        def draw_run(lt, t, run=run, i=i, lead=lead, clip=clip, still=still):
            base = run.get(lt); still["last"] = base
            punch = 1 + 0.08 * math.exp(-lt / 0.08)
            dx = dy = 0
            k = lt - (lead - 0.10)
            if 0 <= k < 0.2:
                dx = int(30 * (1 - k / 0.2) * math.sin(lt * 90)); dy = int(26 * (1 - k / 0.2) * math.cos(lt * 110))
            frame = zoomed(base, punch + (0.03 if dx else 0), dx, dy).convert("RGBA")
            if i == 0:
                shade(frame, 0, 800, 190)
                out = 1 - ease_out((lt - 1.75) / 0.2)
                place(frame, hook1, TEXT_CX, 350, alpha=out)
                place(frame, hook2, TEXT_CX, 520, scale=1.06 - 0.06 * ease_back(lt / 0.3), alpha=out)
            elif lt < 0.09:
                tint(frame, (255, 255, 255), 150 * (1 - lt / 0.09))
            return frame
        def draw_freeze(lt, t, run=run, lead=lead, stick=stick, count=count, still=still, clip=clip):
            if "f" not in still:
                still["f"] = ImageOps.autocontrast(still["last"], cutoff=1)
            z = 1.0 + 0.10 * ease_out(lt / 0.12) + 0.02 * lt
            frame = zoomed(still["f"], z).convert("RGBA")
            tint(frame, INK, 70)
            if lt < 0.1: tint(frame, (255, 255, 255), 200 * (1 - lt / 0.1))
            pop(frame, stick, TEXT_CX, 520, lt - 0.12, hold=9, inn=0.2)
            pop(frame, count, 150, 1480, lt - 0.3, hold=9, inn=0.2)
            return frame
        st = v.seg(lead, draw_run, [run])
        v.car(file, src0, st, lead, tail=0.05)
        music_on.append((st, st + lead))
        fz = v.seg(FREEZE, draw_freeze, [])
        hits.append(fz)
    bg = R.blurred_bg(R.grab(f"{C}/k_rock_chase.mp4", 2.0, W, H))
    card_at = v.seg(2.8, lambda lt, t: R.brand_card(lt, logo, "Notu zamanında oku.", bg, pulse_bpm=BPM))

    # Sound: an oom-pah in F that stops dead on every crash, with a scratch and a knock.
    n = int((v.total + 1) * SR)
    loop = np.zeros(n, np.float32)
    bars = int(v.total / (4 * beat)) + 1
    prog = [(41, (65, 69, 72)), (36, (64, 67, 72)), (38, (65, 69, 74)), (36, (64, 67, 70))]   # F, C, Dm, C7
    riff = [(0, 77, .5), (.5, 81, .5), (1, 84, .5), (1.5, 81, .5), (2, 82, .5), (2.5, 79, .5), (3, 76, 1)]
    for b in range(bars):
        t0 = b * 4 * beat
        root, chord = prog[b % 4]
        play(loop, t0, BPM, [(0, root, .9), (2, root + 7 if b % 4 != 1 else root + 5, .9)], "square", 0.9)
        play(loop, t0, BPM, [(1, chord, .4), (3, chord, .4)], "marimba", 0.5)
        play(loop, t0, BPM, [(x, m + (0 if b % 2 == 0 else -2), d) for x, m, d in riff], "marimba", 0.7)
        for q in range(4):
            add(loop, R.woodblock(1200 if q % 2 else 800), t0 + q * beat + beat / 2, 0.25)
            add(loop, R.kick(55, 60, 0.07, 0.6), t0 + q * beat, 0.7 if q % 2 == 0 else 0.0)
    music = np.zeros(n, np.float32)
    for a, b_ in music_on:
        i0, i1 = int(a * SR), int(b_ * SR)
        seg = loop[: i1 - i0].copy()                 # the tune starts over after every crash
        r = int(0.01 * SR); seg[:r] *= np.linspace(0, 1, r); seg[-r:] *= np.linspace(1, 0, r)
        music[i0:i1] += seg
    sfx = np.zeros(n, np.float32)
    for k, fz in enumerate(hits):
        add(sfx, R.scratch(), fz - 0.02, 0.9)
        add(sfx, R.bonk(), fz + 0.12, 1.0)
        add(sfx, R.slide(1100 - 60 * k, 300, 0.5), fz + 0.45, 0.5)
        add(sfx, R.boom(), fz - 0.1, 0.5)
    # A muted "wah, wah, wah, waaah" under the card, then a last ding.
    for j, (m, d) in enumerate([(58, .32), (57, .32), (56, .32), (55, .9)]):
        add(sfx, R.wah(m, d), card_at + 0.05 + j * 0.34, 0.9)
    add(sfx, R.ding(89), card_at + 1.55, 0.5)

    cov = cover_base(ImageOps.autocontrast(R.grab(f"{C}/k_gorge_chase.mp4", impact("k_gorge") + 0.1, W, H), cutoff=1))
    place(cov, sticker("Notu geç\nokursan…", 170, rot=-5), W // 2, 1000)
    place(cov, text_layer([("KAZA DERLEMESİ", AMBER)], 96, stroke=4), W // 2, 1330)
    finish(v, music, sfx, cov, card_at=card_at, music_gain=0.55, car_gain=0.85)
    return v


# =========================================================================== 2: friends
def arkadas():
    v = Video("2-arkadas", C)
    BPM = 104; beat = 60 / BPM
    logo = K.logo_image(660)
    rows, _ = R.read_csv(f"{C}/ark.csv")
    crash = R.first_event(rows, "IMPACT")
    T0 = 0.6
    take = min(rows[-1]["t"] - 0.05, crash + 0.95) - T0
    tc = crash - T0
    top = Src(f"{C}/ark_cockpit.mp4", T0, W, HALF); bot = Src(f"{C}/ark_passenger.mp4", T0, W, HALF)
    # The computer co-driver's real calls in this run, in Turkish, and what the two say around them.
    real = [(r["t"] - T0, R.call_tr(r["call"])) for r in rows if r["call"] and r["t"] > T0]
    wrong = next(x for x in real if "sol" in x[1])                      # the left that gets taken to the right
    grade = re.search(r"sol (\d)", wrong[1]).group(1)
    lines = [(1.9, "d", "Hazır mısın?"), (2.7, "c", "Hep hazırım.")]
    for (t, text) in real:
        if (t, text) == wrong: break
        lines.append((t, "c", text[0].upper() + text[1:] + "!"))
        lines.append((t + 0.75, "d", "Gördüm."))
    first = wrong[1].split(", ardından")[0]
    lines += [(wrong[0], "c", first[0].upper() + first[1:] + "!"), (wrong[0] + 1.1, "d", f"Sağ {grade}, tamam!"),
              (tc - 1.75, "c", "SOL! SOL DEDİM!"), (tc - 0.8, "d", "NE?!")]
    def bub(who, text, size=74):
        return bubble(text, size, bg=AMBER if who == "c" else CREAM, tail="left" if who == "c" else "right",
                      who="YARDIMCI PİLOT" if who == "c" else "SÜRÜCÜ", who_fg=(110, 74, 0) if who == "c" else (120, 110, 95))
    layers = [(t, who, bub(who, text)) for t, who, text in lines]
    ends = {}
    for who in "cd":
        mine = [x for x in layers if x[1] == who]
        for a, b in zip(mine, mine[1:] + [None]): ends[id(a)] = min(2.2, (b[0] - a[0] - 0.05) if b else 2.2)
    hook1 = text_layer([("Arkadaşına hayatını", CREAM)], 100, stroke=3)
    hook2 = text_layer([("EMANET EDER MİSİN?", AMBER)], 124, stroke=4)
    bar = Image.new("RGBA", (W, 10), AMBER + (255,))
    def draw_take(lt, t):
        a = top.get(lt); b = bot.get(lt).convert("RGBA")
        b.alpha_composite(tablet("ark", bot.frame(lt)))
        k = lt - tc
        dx = dy = 0
        if 0 <= k < 0.4:
            dx = int(34 * (1 - k / 0.4) * math.sin(lt * 80)); dy = int(30 * (1 - k / 0.4) * math.cos(lt * 97))
        frame = Image.new("RGBA", (W, H))
        frame.paste(zoomed(a, 1.03 if dx else 1.0, dx, dy), (0, 0))
        frame.paste(zoomed(b, 1.03 if dx else 1.0, -dx, dy), (0, HALF))
        frame.alpha_composite(bar, (0, HALF - 5))
        if lt < 1.9:
            o = 1 - ease_out((lt - 1.55) / 0.25)
            shade(frame, 0, 760, int(200 * o))
            place(frame, hook1, TEXT_CX, 345, alpha=o)
            place(frame, hook2, TEXT_CX, 470, scale=1.06 - 0.06 * ease_back(lt / 0.3), alpha=o)
        for item in layers:
            bt, who, layer = item
            if who == "c": pop(frame, layer, 40, HALF + 150, lt - bt, hold=ends[id(item)], anchor="left")
            else: pop(frame, layer, 870 - layer.width, HALF - 190, lt - bt, hold=ends[id(item)], anchor="left")
        if 0 <= k < 0.18: tint(frame, (255, 60, 30), 110 * (1 - k / 0.18))
        return frame
    v.seg(take, draw_take, [top, bot])
    v.car("ark", T0, 0.0, take)

    # The same crash again from behind, slowly, and whose fault it was.
    SLOW = 0.4; back = 1.05; rep = 3.3
    chase = Src(f"{C}/ark_chase.mp4", crash - back, W, H, tf=lambda lt: lt * SLOW)
    hit = back / SLOW
    again = pill("TEKRAR", 64, bg=RED, fg=CREAM)
    said = bub("d", f"Sağ {grade} dedin!", 84); answer = bub("c", "SOL dedim!", 96)
    def draw_replay(lt, t):
        k = lt - hit
        dx = int(22 * max(0, 1 - k / 0.5) * math.sin(lt * 60)) if k >= 0 else 0
        frame = zoomed(chase.get(lt), 1.06 + 0.04 * lt / rep, dx, 0).convert("RGBA")
        shade(frame, 0, 700, 150)
        if int(lt * 2.5) % 2 == 0 or lt > 1.0: place(frame, again, 60, 290, anchor="left")
        pop(frame, said, 860 - said.width, 520, lt - 0.35, hold=9, anchor="left")
        pop(frame, answer, 50, 760, lt - 1.35, hold=9, anchor="left")
        if lt < 0.12: tint(frame, (255, 255, 255), 220 * (1 - lt / 0.12))
        return frame
    rp = v.seg(rep, draw_replay, [chase])
    bg = R.blurred_bg(R.grab(f"{C}/ark_chase.mp4", crash + 0.6, W, H))
    card_at = v.seg(3.0, lambda lt, t: R.brand_card(lt, logo, "Arkadaşlığınızı test edin.", bg, pulse_bpm=BPM))

    # Sound: plucked strings in C, light on their feet, that stop at the wall.
    n = int((v.total + 1) * SR)
    music = np.zeros(n, np.float32); sfx = np.zeros(n, np.float32)
    prog = [(48, (60, 64, 67)), (45, (57, 60, 64)), (41, (53, 57, 60)), (43, (55, 59, 62))]     # C, Am, F, G
    b = 0
    while b * 4 * beat < tc - 0.05:
        t0 = b * 4 * beat; root, ch = prog[b % 4]
        arp = [(0, ch[0] + 12, .5), (.5, ch[1] + 12, .5), (1, ch[2] + 12, .5), (1.5, ch[1] + 12, .5), (2, ch[0] + 24, .5), (2.5, ch[2] + 12, .5), (3, ch[1] + 12, .5), (3.5, ch[2] + 12, .5)]
        play(music, t0, BPM, [e for e in arp if t0 + e[0] * beat < tc - 0.1], "pluck", 0.8)
        play(music, t0, BPM, [e for e in [(0, root, 1.4), (2, root + 7, 1.0), (3, root + 12, .6)] if t0 + e[0] * beat < tc - 0.1], "pluck", 1.0, octave=-0)
        if t0 > 1.8:
            for q in range(8):
                if t0 + q * beat / 2 < tc - 0.1: add(music, R.shaker(), t0 + q * beat / 2, 0.8 if q % 2 else 0.5)
            for q in (1, 3):
                if t0 + q * beat < tc - 0.1: add(music, R.rim(), t0 + q * beat, 0.8)
        b += 1
    add(sfx, R.riser(1.3), tc - 1.3, 0.5)
    add(sfx, R.boom(), tc, 1.0); add(sfx, R.crash_noise(0.9), tc, 0.6)
    add(sfx, R.scratch(0.5), rp - 0.1, 0.8)                                   # the tape winds back
    for j, (m, d) in enumerate([(55, .5), (54, .5), (53, .5), (52, 1.2)]):   # a slow, sinking line under the replay
        add(music, tone(m, d * 1.1, "pluck"), rp + 0.3 + j * 0.62, 1.3); add(music, tone(m - 12, d * 1.1, "sub"), rp + 0.3 + j * 0.62, 0.35)
    add(sfx, R.boom(), rp + hit, 0.7)
    add(sfx, R.bonk(), rp + 0.35, 0.5); add(sfx, R.bonk(), rp + 1.35, 0.6)
    play(music, card_at + 0.1, BPM, [(0, (60, 64, 67), 3), (0.5, 72, 2), (1, 76, 2), (1.5, 79, 3)], "pluck", 1.0)
    add(sfx, R.ding(91), card_at + 1.0, 0.4)
    slow = R.load_wav(f"{C}/ark.wav")
    # The engine under the replay, slowed with the picture (so it drops in pitch, as slow motion does).
    a0 = int((crash - back) * SR); piece = slow[a0:a0 + int(rep * SLOW * SR)]
    stretched = np.interp(np.arange(int(len(piece) / SLOW)) * SLOW, np.arange(len(piece)), piece).astype(np.float32)
    f = int(0.05 * SR); stretched[:f] *= np.linspace(0, 1, f); stretched[-f:] *= np.linspace(1, 0, f)
    add(sfx, stretched, rp, 0.55)

    cov = Image.new("RGBA", (W, H))
    ct = crash - 1.2
    cov.paste(R.grab(f"{C}/ark_cockpit.mp4", ct, W, HALF), (0, 0))
    bb = R.grab(f"{C}/ark_passenger.mp4", ct, W, HALF).convert("RGBA"); bb.alpha_composite(tablet("ark", int(ct * FPS)))
    cov.paste(bb, (0, HALF)); cov.alpha_composite(bar, (0, HALF - 5))
    cov = cover_base(cov, top=700)
    place(cov, text_layer([("Arkadaşına hayatını", CREAM), ("EMANET EDER MİSİN?", AMBER)], 124, stroke=4, maxw=900), W // 2, 640)
    a = bub("c", "SOL dedim!", 110); d = bub("d", f"Sağ {grade} dedin!", 100)
    place(cov, d, 980 - d.width, 1000, anchor="left"); place(cov, a, 60, 1220, anchor="left")
    finish(v, music, sfx, cov, card_at=card_at, music_gain=0.6)
    return v

# =========================================================================== 6: the cars
def arabalar():
    v = Video("6-arabalar", C)
    BPM = 112; beat = 60 / BPM
    logo = K.logo_image(660)
    CORNER = 612.0   # metres into Hollow Farm: the square left all three are filmed through
    cars = [
        ("KESTREL", "car_kestrel", "Dengeli. Sakin. Öğreten araba.", (233, 228, 216), 40.0, 4.0, "DENGELİ"),
        ("STOAT", "car_stoat", "Arkadan itişli. Kaymaya bayılır.", (200, 54, 43), 36.0, 4.2, "ARKADAN İTİŞ"),
        ("OX", "car_ox", "Dört çeker. Ağır. Karda bile şaşmaz.", (227, 178, 28), 34.0, 4.2, "DÖRT ÇEKER · KARDA"),
    ]
    def t_at(clip, s):
        rows = R.read_csv(f"{C}/{clip}.csv")[0]
        return next(r["t"] for r in rows if r["s"] >= s)
    starts = {clip: max(0.0, t_at(clip, CORNER - before)) for _, clip, _, _, before, _, _ in cars}
    # The hook: all three at once, a band each, like choosing a character.
    BY, BH, CY = 570, 450, 985               # where the bands start, how tall, and the row of the footage they show
    flags = [K.tag(nm, 64) for nm, *_ in cars]
    def bands(images, lt=9.0, dim=0):
        frame = Image.new("RGBA", (W, H), INK + (255,))
        for i, im in enumerate(images):
            z = 1.0 + 0.04 * min(lt, 3.0) / 3.0
            part = zoomed(im.crop((0, CY - 30, W, CY + BH + 30)), z).crop((0, 30, W, 30 + BH))
            frame.paste(part, (0, BY + i * BH))
            ImageDraw.Draw(frame).rectangle((0, BY + i * BH - 4, W, BY + i * BH + 4), fill=AMBER)
        if dim: frame.alpha_composite(Image.new("RGBA", (W, H - BY), INK + (dim,)), (0, BY))
        return frame
    strips = [Src(f"{C}/{clip}_chase.mp4", starts[clip] + 0.6, W, H) for _, clip, *_ in cars]
    hook = text_layer([("Hangi araba", CREAM), ("SENİN TARZIN?", AMBER)], 132, shadow=False, maxw=800)
    HOOK = 2.0
    def draw_hook(lt, t):
        frame = bands([s_.get(lt) for s_ in strips], lt)
        place(frame, hook, TEXT_CX, 385, scale=1.05 - 0.05 * ease_out(lt / 0.25))
        for i, fl in enumerate(flags):
            e = ease_out((lt + 0.3 - 0.1 * i) / 0.3)
            place(frame, fl, -fl.width * (1 - e), BY + i * BH + 62, anchor="left")
        return frame
    v.seg(HOOK, draw_hook, strips)
    for i, (_, clip, *_r) in enumerate(cars): v.car(clip, starts[clip] + 0.6, 0.0, HOOK, gain=0.45)
    marks = []
    for i, (name, clip, blurb, colour, before, dur, drive) in enumerate(cars):
        big = text_layer([(name, INK)], 330, shadow=False, maxw=900)
        sub = text_layer([(blurb, CREAM)], 76, shadow=False, maxw=860)
        num = text_layer([(f"{i + 1} / 3", AMBER)], 70, shadow=False)
        chip = pill(drive, 56, bg=INK, fg=CREAM)
        still = R.grab(f"{C}/{clip}_chase.mp4", starts[clip] + 1.2, W, H)
        CARD = 1.15
        def draw_card(lt, t, big=big, sub=sub, num=num, still=still, colour=colour):
            # The car's colour wipes down over a still of it; the name is cut out of the colour.
            frame = still.convert("RGBA"); tint(frame, INK, 150)
            k = ease_out(lt / 0.22)
            band = Image.new("RGBA", (W, int(520 * k) + 2), AMBER + (255,))
            frame.alpha_composite(band, (0, 700 - band.height // 2 + 80))
            if k > 0.6:
                place(frame, big, W // 2, 770, scale=0.9 + 0.1 * ease_back((lt - 0.1) / 0.25))
            place(frame, num, W // 2, 430, alpha=ease_out((lt - 0.15) / 0.2))
            a = ease_out((lt - 0.3) / 0.2)
            place(frame, sub, W // 2, 1130 + 20 * (1 - a), alpha=a)
            return frame
        marks.append(v.seg(CARD, draw_card))
        src = Src(f"{C}/{clip}_chase.mp4", starts[clip], W, H)
        lower = text_layer([(name, AMBER)], 150, stroke=4)
        line = text_layer([(blurb, CREAM)], 62, stroke=3, maxw=780)
        def draw_run(lt, t, src=src, lower=lower, line=line, chip=chip, dur=dur):
            frame = zoomed(src.get(lt), 1 + 0.09 * math.exp(-lt / 0.09) + 0.03 * lt / dur).convert("RGBA")
            shade(frame, 0, 640, 150)
            place(frame, lower, 70, 320, anchor="left", alpha=ease_out(lt / 0.15))
            place(frame, line, 70, 440, anchor="left", alpha=ease_out((lt - 0.1) / 0.2))
            pop(frame, chip, 74, 1470, lt - 0.3, hold=9, anchor="left")
            if lt < 0.09: tint(frame, (255, 255, 255), 160 * (1 - lt / 0.09))
            return frame
        st = v.seg(dur, draw_run, [src])
        v.car(clip, starts[clip], st, dur)
    # The question, over the three again.
    ask1 = text_layer([("Yorumlara yaz:", CREAM)], 132, shadow=False, maxw=800)
    opts = [text_layer([(x, AMBER)], 170, stroke=6) for x in ("Kestrel mi,", "Stoat mu,", "Ox mu?")]
    stills = [R.grab(f"{C}/{clip}_chase.mp4", starts[clip] + 1.6, W, H) for _, clip, *_ in cars]
    ASK = 3.0
    def draw_ask(lt, t):
        frame = bands(stills, lt, dim=90)
        place(frame, ask1, TEXT_CX, 400, scale=1.05 - 0.05 * ease_out(lt / 0.25))
        for i, o in enumerate(opts): pop(frame, o, 70, BY + i * BH + BH // 2 - (60 if i == 2 else 0), lt - 0.3 - 0.4 * i, hold=9, anchor="left")
        return frame
    ask_at = v.seg(ASK, draw_ask)
    bg = R.blurred_bg(stills[1])
    card_at = v.seg(2.4, lambda lt, t: R.brand_card(lt, logo, "Üç araba. Üç karakter.", bg, pulse_bpm=BPM))

    # Sound: a funk bass in E with claps; each car's section starts with its own stab.
    n = int((v.total + 1) * SR)
    music = np.zeros(n, np.float32); sfx = np.zeros(n, np.float32)
    line = [(0, 40, .4), (.75, 40, .2), (1, 43, .4), (1.5, 45, .4), (2.25, 47, .2), (2.5, 45, .4), (3, 43, .3), (3.5, 38, .4)]
    b = 0
    while b * 4 * beat < card_at:
        t0 = b * 4 * beat
        play(music, t0, BPM, line, "saw", 1.2)
        for q in range(4):
            add(music, R.kick(50, 90, 0.1), t0 + q * beat, 0.9 if q in (0, 2) else 0.0)
            add(music, R.kick(50, 90, 0.1), t0 + 2.5 * beat, 0.5 if q == 0 else 0.0)
            if q in (1, 3): add(music, K.clap(), t0 + q * beat, 0.9)
            add(music, R.hat(), t0 + q * beat + beat / 2, 0.9); add(music, R.hat(0.008, 0.15), t0 + q * beat + beat / 4, 0.7)
        if b % 2 == 1: play(music, t0, BPM, [(3, (64, 67, 71), .25), (3.5, (64, 67, 71), .25)], "organ", 0.6)
        b += 1
    stabs = [(64, 68, 71, 76), (62, 66, 69, 74), (57, 61, 64, 69)]
    for i, m in enumerate(marks):
        add(sfx, R.whoosh(0.35), m - 0.35, 0.5); add(sfx, R.boom(), m, 0.55)
        for x in stabs[i]: add(sfx, tone(x, 0.9, "organ"), m, 0.5)
    for i in range(3): add(sfx, R.woodblock(700 + 200 * i), ask_at + 0.35 + 0.35 * i, 0.7)
    for x in (52, 64, 68, 71, 76): add(music, tone(x, 2.2, "organ"), card_at, 0.35)
    add(sfx, R.boom(), card_at, 0.6)

    cov = bands(stills)
    for i, fl in enumerate(flags): place(cov, fl, 0, BY + i * BH + 62, anchor="left")
    place(cov, K.logo_image(300), W // 2, 215)
    place(cov, text_layer([("Hangi araba", CREAM), ("SENİN TARZIN?", AMBER)], 104, shadow=False, maxw=900), W // 2, 440)
    finish(v, music, sfx, cov, card_at=card_at, music_gain=0.6)
    return v

# =========================================================================== 4: night
def gece():
    v = Video("4-gece", C)
    logo = K.logo_image(660)
    X = 0.8                                   # seconds of dissolve between shots
    # (source, clip, from, seconds on screen)
    shots = [("chase", "g_wood", 0.6, 5.6), ("cockpit", "g_wood", 2.2, 5.0), ("seat", "g_seat", 1.6, 5.8), ("chase", "g_pass", 0.9, 4.8)]
    srcs = []; starts = []; t0 = 0.0
    for kind, clip, a, d in shots:
        if kind == "seat": srcs.append(Src(f"{C}/{clip}_passenger.mp4", a, W, HALF))
        else: srcs.append(Src(f"{C}/{clip}_{kind}.mp4", a, W, H))
        starts.append(t0); t0 += d - X
    body = t0 + X
    def shot(i, lt):
        kind, clip, a, d = shots[i]
        if kind != "seat":
            return zoomed(srcs[i].get(lt), 1.0 + 0.05 * lt / d).convert("RGBA")
        # The right-hand seat at night: the cabin is black, so the tablet is the only light in it.
        im = srcs[i].get(lt).convert("RGBA")
        im.alpha_composite(tablet_only(clip, srcs[i].frame(lt)))
        sc = 1.22 + 0.03 * lt / d
        im = im.resize((int(W * sc), int(HALF * sc)), Image.BICUBIC)
        frame = Image.new("RGBA", (W, H), (4, 5, 7, 255))
        x = (im.width - W) // 2 + 14
        frame.paste(im.crop((x, 0, x + W, im.height)), (0, 400))
        shade(frame, 400, 260, 255, color=(4, 5, 7), power=1.0)
        shade(frame, 400 + im.height - 200, 200, 255, up=True, color=(4, 5, 7), power=1.0)
        return frame
    words = [spaced(wd, 92) for wd in ("GECE.", "FAR.", "SİS.")]
    last = spaced("VE 3 KİLOMETRE.", 92, fill=AMBER)
    seat1 = spaced("YOLU GÖREN", 64); seat2 = spaced("TEK KİŞİ O.", 64, fill=AMBER)
    name = spaced("DROWNED WOOD  ·  3 KM", 46, fill=(215, 208, 195))
    def draw(lt, t):
        i = max(k for k in range(len(shots)) if t >= starts[k] - 1e-6)
        frame = shot(i, t - starts[i])
        if i > 0 and t - starts[i] < X:        # still dissolving out of the shot before
            prev = shot(i - 1, t - starts[i - 1])
            frame = Image.blend(prev, frame, (t - starts[i]) / X)
        R.vignette(frame, 150)
        if t < 0.5: tint(frame, (0, 0, 0), 120 * (1 - t / 0.5))
        # The hook, a word at a time; the first is there from the first frame.
        for j, wl in enumerate(words):
            a = (1.0 if j == 0 else ease_out((t - 0.35 * j) / 0.3)) * (1 - ease_out((t - 4.3) / 0.6))
            place(frame, wl, 70, 330 + 120 * j, alpha=a, anchor="left")
        place(frame, last, 70, 330 + 120 * 3, alpha=ease_out((t - 1.1) / 0.35) * (1 - ease_out((t - 4.3) / 0.6)), anchor="left")
        fade(frame, name, 74, 1470, t - starts[1] - 1.0, hold=2.6, inn=0.6, out=0.6, anchor="left")
        k = t - starts[2] - 1.3
        fade(frame, seat1, W // 2, 300, k, hold=3.2, inn=0.6, out=0.5)
        fade(frame, seat2, W // 2, 385, k - 0.5, hold=2.7, inn=0.6, out=0.5)
        if t > body - 0.5: tint(frame, (4, 5, 7), 255 * (t - (body - 0.5)) / 0.5)
        return frame
    v.seg(body, draw, srcs)
    for (kind, clip, a, d), st in zip(shots, starts): v.car(clip, a, st, d, gain=0.8, fade=X * 0.8, tail=0.0)
    bg = R.blurred_bg(R.grab(f"{C}/g_pass_chase.mp4", 5.5, W, H), darkness=170)
    def card(lt, t):
        f = R.brand_card(lt, logo, "Karanlıkta ona güven.", bg, pulse_bpm=60)
        if lt < 0.6: tint(f, (4, 5, 7), 255 * (1 - lt / 0.6))
        return f
    card_at = v.seg(3.4, card)

    # Sound: no drums. A low D drone, a slow pulse like a pulse, and a few far-off bells.
    n = int((v.total + 1) * SR)
    music = np.zeros(n, np.float32); sfx = np.zeros(n, np.float32)
    t = 0.0
    while t < v.total - 1:
        for m, g in ((38, 1.0), (45, 0.7), (50, 0.5), (53, 0.35)): add(music, tone(m, 7.0, "pad"), t, g)
        add(music, tone(26, 6.5, "sub"), t + 0.3, 0.35)
        t += 5.5
    bells = [(1.1, 77), (4.0, 76), (6.6, 74), (9.4, 69), (11.2, 72), (13.6, 77), (15.4, 76), (17.6, 74), (19.4, 81)]
    dry = np.zeros(n, np.float32)
    for bt, m in bells:
        if bt < v.total - 1: add(dry, tone(m, 2.5, "bell"), bt, 0.55)
    for bt in np.arange(0.0, card_at, 1.0):                      # 60 a minute, felt more than heard
        add(music, R.heartbeat(), bt, 0.55 if bt > 1.5 else 0.3)
    for m in (38, 50, 57, 62, 65): add(dry, tone(m + 12, 3.0, "bell"), card_at + 0.1, 0.22)
    music += R.reverb(dry, 3.0, wet=0.6)[:n]
    wind = R.lowpass(R.rng.standard_normal(n), 500) * (0.5 + 0.5 * np.sin(np.arange(n) / SR * 0.5)) * 0.25
    music += wind.astype(np.float32)
    f = int(1.2 * SR); music[:f] *= np.linspace(0.3, 1, f)
    add(sfx, R.boom(), card_at, 0.5)

    cov = cover_base(R.grab(f"{C}/g_pass_chase.mp4", 4.6, W, H), strength=200)
    y = 640
    for wd, col in (("GECE.", CREAM), ("FAR.", CREAM), ("SİS.", CREAM), ("VE 3 KİLOMETRE.", AMBER)):
        place(cov, spaced(wd, 104, fill=col), W // 2, y); y += 135
    finish(v, music, sfx, cov, card_at=card_at, music_gain=0.9, car_gain=0.55, duck=0.1, crf=22)
    return v

# =========================================================================== 7: the challenge
def meydan():
    v = Video("7-meydan-okuma", C)
    BPM = 150; beat = 60 / BPM
    logo = K.logo_image(660)
    GOLD = 154            # Rustwall Gorge's gold time in Stages.kt, seconds
    # (clip, stage, rating, its colour, the note under it, [(camera, from, seconds)...])
    stages = [
        ("m_gorge", "RUSTWALL GORGE", "ÇOK ZOR", RED, "Uçurum bir yanda, duvar öbür yanda", [("cockpit", 2.4, 2.4), ("chase", 4.8, 1.6), ("cockpit", 6.4, 1.6)]),
        ("m_frost", "FROSTMERE", "ZOR", (230, 140, 40), "Buz. Fren yok gibi.", [("chase", 2.0, 1.6), ("cockpit", 3.6, 1.6), ("chase", 5.2, 0.8)]),
        ("m_haul", "THE LONG HAUL", "ÇOK ZOR", RED, "5,5 km. En uzun etap.", [("chase", 0.8, 1.6), ("cockpit", 2.4, 1.6), ("chase", 4.0, 0.8)]),
        ("m_gorge2", "RUSTWALL GORGE", "ÇOK ZOR", RED, "Süre işliyor.", [("chase", 1.0, 2.4)]),
    ]
    hook1 = text_layer([("Bu etabı", CREAM)], 150, stroke=4)
    hook2 = text_layer([("BİTİREBİLİR", AMBER), ("MİSİN?", AMBER)], 180, stroke=5)
    marks = []; cuts = []
    for si, (clip, name, rating, colour, note, shots) in enumerate(stages):
        rows = R.read_csv(f"{C}/{clip}.csv")[0]
        title = text_layer([(name, CREAM)], 108, stroke=4, maxw=760)
        chip = pill(rating, 70, bg=colour, fg=CREAM if colour == RED else INK)
        sub = text_layer([(note, CREAM)], 58, stroke=3, maxw=780)
        seg0 = v.total; marks.append(seg0)
        first = shots[0][1]
        for ci, (cam, a, d) in enumerate(shots):
            src = Src(f"{C}/{clip}_{cam}.mp4", a, W, H)
            def draw(lt, t, src=src, a=a, d=d, rows=rows, title=title, chip=chip, sub=sub, si=si, ci=ci, seg0=seg0, cam=cam):
                frame = zoomed(src.get(lt), 1 + 0.10 * math.exp(-lt / 0.08) + 0.04 * lt / d).convert("RGBA")
                shade(frame, 0, 620, 170)
                e = rows[min(len(rows) - 1, int((a + lt) * FPS))]["elapsed"]
                place(frame, R.clock(e, 150), TEXT_CX, 330)
                k = t - seg0
                if si == 0 and k < 2.4:
                    o = 1 - ease_out((k - 2.0) / 0.3)
                    shade(frame, 380, 700, int(120 * o))
                    place(frame, hook1, TEXT_CX, 560, alpha=o)
                    place(frame, hook2, TEXT_CX, 800, scale=1.06 - 0.06 * ease_back(k / 0.3), alpha=o)
                else:
                    kk = k - (2.4 if si == 0 else 0.0)
                    shade(frame, 1100, 440, 200, up=True)
                    x = -700 * (1 - ease_out(kk / 0.25))
                    place(frame, chip, 70 + x, 1270, anchor="left")
                    place(frame, title, 50 + x, 1370, anchor="left")
                    place(frame, sub, 56, 1470, anchor="left", alpha=ease_out((kk - 0.25) / 0.25))
                if lt < 0.07 and t > 0.1: tint(frame, (255, 255, 255), 170 * (1 - lt / 0.07))
                return frame
            st = v.seg(d, draw, [src])
            cuts.append(st)
            v.car(clip, a, st, d)
    # The dare: the gold time itself.
    ask = text_layer([("Altın süreyi", CREAM), ("geçebilir misin?", CREAM)], 112, shadow=False, maxw=800)
    gold = text_layer([(f"{GOLD // 60}:{GOLD % 60:02d}", AMBER)], 420, shadow=False)
    where = text_layer([("Rustwall Gorge · altın madalya süresi", (190, 184, 172))], 50, shadow=False, body=True, maxw=780)
    medal = K.medal(150)
    def draw_dare(lt, t):
        frame = Image.new("RGBA", (W, H), INK + (255,))
        place(frame, ask, W // 2, 520, alpha=ease_out(lt / 0.25))
        s = ease_back((lt - 0.45) / 0.3)
        place(frame, gold, W // 2, 900, scale=s * (1 + 0.02 * math.sin(lt * 2 * math.pi * BPM / 60 / 2)), alpha=min(1, s))
        m = ease_back((lt - 0.8) / 0.3)
        place(frame, medal, W // 2, 1230, scale=m, alpha=min(1, m))
        place(frame, where, W // 2, 1400, alpha=ease_out((lt - 1.0) / 0.3))
        return frame
    dare_at = v.seg(3.2, draw_dare)
    bg = R.blurred_bg(R.grab(f"{C}/m_gorge_chase.mp4", 7.0, W, H))
    card_at = v.seg(2.6, lambda lt, t: R.brand_card(lt, logo, "Cesaretin varsa gel.", bg, pulse_bpm=BPM / 2))

    # Sound: 150 bpm in B flat minor, a saw bass in eighths, and a clock that never stops ticking.
    n = int((v.total + 1) * SR)
    music = np.zeros(n, np.float32); sfx = np.zeros(n, np.float32)
    roots = [34, 34, 37, 32]
    b = 0
    while b * 4 * beat < dare_at - 0.01:
        t0 = b * 4 * beat; root = roots[b % 4]
        full = t0 >= 2.4 - 0.01
        for q in range(8):
            play(music, t0, BPM, [(q * .5, root + (12 if q % 4 == 3 else 0), .42)], "saw", 1.2 if full else 0.8)
        for q in range(4):
            add(music, R.kick(48, 120, 0.11), t0 + q * beat, 1.0 if full or q == 0 else 0.0)
            if full and q in (1, 3): add(music, R.snare(), t0 + q * beat, 0.9)
            if full:
                for h in range(4): add(music, R.hat(0.01, 0.2), t0 + q * beat + h * beat / 4, 1.0 if h % 2 == 0 else 0.5)
        if full and b % 2 == 1: play(music, t0, BPM, [(2.5, (70, 73, 77), .3), (3, (70, 73, 77), .3), (3.5, (68, 72, 75), .3)], "organ", 0.5)
        b += 1
    tk = 0.0
    while tk < card_at + 1.2:
        add(sfx, R.tick(2600 if int(round(tk / beat)) % 2 == 0 else 2000), tk, 0.9 if tk >= dare_at else 0.45); tk += beat
    for m in marks[1:]:
        add(sfx, R.whoosh(0.4), m - 0.4, 0.6); add(sfx, R.boom(), m, 0.6)
    add(sfx, R.riser(1.6), dare_at - 1.6, 0.6)
    add(sfx, R.boom(), dare_at, 1.0)
    for x in (34, 46, 58, 65, 70): add(music, tone(x, 3.0, "pad"), dare_at, 1.6)
    add(sfx, R.boom(), dare_at + 0.45, 0.8)
    add(sfx, R.boom(), card_at, 0.6)
    for x in (46, 58, 61, 65): add(music, tone(x, 2.4, "organ"), card_at, 0.4)

    cov = cover_base(R.grab(f"{C}/m_gorge_cockpit.mp4", 7.4, W, H))
    place(cov, text_layer([("Bu etabı", CREAM), ("BİTİREBİLİR", AMBER), ("MİSİN?", AMBER)], 170, stroke=5, maxw=940), W // 2, 760)
    place(cov, pill("ÇOK ZOR", 100, bg=RED, fg=CREAM), W // 2, 1130)
    finish(v, music, sfx, cov, card_at=dare_at, music_gain=0.6)
    return v

# =========================================================================== 5: the right-hand seat
def pov():
    v = Video("5-pov", C)
    BPM = 92; beat = 60 / BPM
    logo = K.logo_image(660)
    rows, _ = R.read_csv(f"{C}/pov.csv")
    T0 = 0.3; take = rows[-1]["t"] - T0 - 0.05
    seat = Src(f"{C}/pov_passenger.mp4", T0, W, H); drv = Src(f"{C}/pov_cockpit.mp4", T0, W, HALF)
    TY = 610                                     # where the tablet's 1080x960 sheet sits in the tall frame
    calls = [(r["t"] - T0, R.call_tr(r["call"])) for r in rows if r["call"] and r["t"] > T0 and R.call_tr(r["call"])]
    answers = ["Soldayım.", "Yavaşladım.", "Gördüm!", "Frendeyim!"]
    said = [(t, bubble("“" + text[0].upper() + text[1:] + "!”", 78, bg=AMBER, tail="right", who="SEN OKUYORSUN", who_fg=(110, 74, 0), maxw=760)) for t, text in calls]
    replies = [(t + 1.15, bubble(answers[i % len(answers)], 58, bg=CREAM, tail="left", who="SÜRÜCÜ")) for i, (t, _) in enumerate(calls)]
    hook1 = pill("POV:", 120)
    hook2 = text_layer([("Sürücü sana", CREAM), ("güveniyor.", CREAM)], 124, stroke=4, maxw=780)
    pip_tag = K.tag("SÜRÜCÜNÜN GÖRDÜĞÜ", 34)
    fog = text_layer([("Sis var. Yolu o değil, sen görüyorsun.", CREAM)], 50, stroke=3, body=True, maxw=800)
    end1 = text_layer([("Sen susarsan,", CREAM)], 120, stroke=4); end2 = text_layer([("YOL BİTER.", AMBER)], 170, stroke=5)
    PW, PH = 400, 300
    def draw(lt, t):
        frame = seat.get(lt).convert("RGBA")
        frame.alpha_composite(tablet_only("pov", seat.frame(lt)), (0, TY))
        shade(frame, H - 420, 420, 235, up=True, power=1.0)          # the tablet runs off into the dark, under the app's buttons
        shade(frame, 0, 520, 150)
        d = drv.get(lt)
        # The hook, whole from the first frame.
        o = 1 - ease_out((lt - 1.9) / 0.3)
        if o > 0:
            place(frame, hook1, 70, 300, anchor="left", alpha=o)
            place(frame, hook2, 60, 470, anchor="left", alpha=o, scale=1.08 - 0.08 * ease_out(lt / 0.25))
        # The driver's own view, small: fog.
        k = ease_out((lt - 2.2) / 0.35)
        if k > 0:
            small = R.rounded(R.cover_fit(d.crop((170, 150, 910, 705)), PW, PH), 22)
            x = 60 - int(500 * (1 - k))
            ImageDraw.Draw(frame).rounded_rectangle((x - 6, 250 - 6, x + PW + 6, 250 + PH + 6), radius=26, fill=INK + (255,), outline=AMBER, width=5)
            R.paste(frame, small, x, 250)
            place(frame, pip_tag, x, 250 + PH + 34, anchor="left")
        fade(frame, fog, 60, 660, lt - 4.9, hold=1.9, anchor="left")
        fade(frame, fog, 60, 660, lt - 9.0, hold=0.0, inn=0.01, out=0.01, anchor="left")
        for (ct, layer), (rt, rep) in zip(said, replies):
            pop(frame, layer, 870 - layer.width, 800, lt - ct, hold=min(2.0, take - ct - 0.25), anchor="left")
            pop(frame, rep, 480, 380, lt - rt, hold=min(1.3, max(0.1, take - rt - 0.25)), anchor="left")
        keep["last"] = frame
        return frame
    keep = {}
    v.seg(take, draw, [seat, drv])
    v.car("pov", T0, 0.0, take, gain=0.9, tail=0.6)
    # The thought to leave with, over the last frame as it dims.
    END = 2.0
    def draw_end(k, t):
        if "dim" not in keep: keep["dim"] = keep["last"].filter(ImageFilter.GaussianBlur(6))
        frame = zoomed(keep["dim"], 1 + 0.03 * k).convert("RGBA")
        tint(frame, INK, 170 * ease_out(k / 0.3))
        pop(frame, end1, TEXT_CX, 760, k - 0.05, hold=9); pop(frame, end2, TEXT_CX, 920, k - 0.35, hold=9)
        return frame
    end_at = v.seg(END, draw_end)
    bg = R.blurred_bg(R.grab(f"{C}/pov_cockpit.mp4", 6.0, W, HALF), darkness=190)
    card_at = v.seg(3.0, lambda lt, t: R.brand_card(lt, logo, "Sağ koltuk seni bekliyor.", bg, pulse_bpm=BPM))

    # Sound: held breath. A pulse, a ticking hat, a low E; every call you read rings.
    n = int((v.total + 1) * SR)
    music = np.zeros(n, np.float32); sfx = np.zeros(n, np.float32)
    t = 0.0
    while t < card_at:
        for m, g in ((28, 0.9), (40, 0.8), (47, 0.5), (52, 0.35)): add(music, tone(m, 6.0, "pad"), t, g)
        t += 4.8
    b = 0
    while b * beat < card_at - 0.2:
        t0 = b * beat
        add(music, R.heartbeat(), t0, 0.9 if b % 2 == 0 else 0.0)
        add(music, R.hat(0.008, 0.16), t0 + beat / 2, 0.8); add(music, R.hat(0.006, 0.1), t0 + beat / 4, 0.5); add(music, R.hat(0.006, 0.1), t0 + 3 * beat / 4, 0.5)
        if t0 > 2.0: play(music, t0, BPM, [(0, 64 if b % 4 < 2 else 62, .25, 0.5), (.5, 71, .25, 0.35)], "pluck", 0.7)
        b += 1
    for i, (ct, _) in enumerate(calls):
        add(sfx, R.whoosh(0.25), ct - 0.25, 0.35)
        dry = np.zeros(int(2.5 * SR), np.float32)
        for j, m in enumerate((76, 79, 83)): add(dry, tone(m + (i % 2) * 2, 0.9, "bell"), j * 0.07, 0.4)
        add(sfx, R.reverb(dry, 1.5, wet=0.4), ct, 1.0)
        add(sfx, R.woodblock(600), ct + 1.15, 0.5)
    add(sfx, R.riser(1.5), end_at - 1.5, 0.45)
    add(sfx, R.boom(), end_at + 0.05, 0.9); add(sfx, R.boom(), end_at + 0.35, 0.7)
    add(sfx, R.boom(), card_at, 0.5)
    for x in (40, 52, 59, 64, 68): add(music, tone(x, 2.6, "pad"), card_at, 2.0)
    add(sfx, R.ding(88), card_at + 0.9, 0.35)

    ct = calls[-1][0] + T0 + 0.3
    cov = R.grab(f"{C}/pov_passenger.mp4", ct, W, H).convert("RGBA")
    cov.alpha_composite(tablet_only("pov", int(ct * FPS)), (0, TY))
    shade(cov, H - 420, 420, 235, up=True, power=1.0)
    cov = cover_base(cov, logo_y=290, logo_w=460, top=900)
    place(cov, pill("POV:", 150), W // 2, 560)
    place(cov, text_layer([("Sağ koltuktasın.", CREAM), ("Sürücü sana güveniyor.", AMBER)], 124, stroke=5, maxw=960), W // 2, 800)
    finish(v, music, sfx, cov, card_at=end_at, music_gain=0.75, car_gain=0.8, duck=0.15)
    return v

# =========================================================================== 8: how to play
def logo_ink(width):
    """The logo for a light background: its cream letters in ink."""
    import cairosvg, io
    x = open(K.RES + "/drawable/logo_lockup.xml").read()
    vw = float(re.search(r'viewportWidth="([\d.]+)"', x).group(1)); vh = float(re.search(r'viewportHeight="([\d.]+)"', x).group(1))
    body = ""
    for p in re.findall(r"<path(.*?)/>", x, re.S):
        a = dict(re.findall(r'android:(\w+)="([^"]*)"', p))
        fill = a.get("fillColor", "none")
        if fill.upper() == "#F3EBDD": fill = "#12161B"
        elif fill.upper() == "#12161B": fill = "#F3EBDD"
        body += f'<path d="{a["pathData"]}" fill="{fill}" fill-rule="{"evenodd" if a.get("fillType") == "evenOdd" else "nonzero"}"/>'
    svg = f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {vw} {vh}" width="{vw}" height="{vh}">{body}</svg>'
    return Image.open(io.BytesIO(cairosvg.svg2png(bytestring=svg.encode(), output_width=width, output_height=round(width * vh / vw)))).convert("RGBA")

def nasil():
    v = Video("8-nasil-oynanir", C)
    BPM = 100; beat = 60 / BPM
    SC = os.path.join(os.path.dirname(C), "screens")
    scr = {nm: Image.open(f"{SC}/{nm}.png").convert("RGB") for nm in ("menu", "online", "host-code", "join-empty", "join-typed", "host-ready", "guest-ready")}
    code = open(f"{SC}/code.txt").read().strip()
    PWID = 880; PX = 30; YA, YB = 560, 1040
    sw = PWID - 36; k_scr = sw / 2400
    phones = {nm: R.phone(im, PWID) for nm, im in scr.items()}
    PAPER = CREAM
    grain = Image.new("RGBA", (W, H), PAPER + (255,))
    gd = ImageDraw.Draw(grain)
    for y in range(0, H, 64): gd.line((0, y, W, y), fill=(232, 223, 207, 255), width=2)     # faint ruled paper, like a roadbook
    def paper(): return grain.copy()
    def badge(num):
        im = Image.new("RGBA", (190, 190)); d = ImageDraw.Draw(im)
        d.ellipse((8, 12, 186, 190), fill=INK + (60,)); d.ellipse((4, 4, 182, 182), fill=AMBER)
        d.text((93, 86), str(num), font=font(140), fill=INK, anchor="mm")
        return im
    def step_text(lines, size=84): return text_layer([(x, INK) for x in lines], size, shadow=False, align="left", maxw=640, spacing=1.0)
    def ring(frame, py, box, pulse=0.0, colour=AMBER):
        """An outline round part of a phone's screen; `box` is in the screen's own 2400x1080 pixels."""
        x0, y0, x1, y1 = [int(c * k_scr) for c in box]
        g = int(6 + 5 * pulse)
        ImageDraw.Draw(frame).rounded_rectangle((PX + 24 + x0 - g, py + 24 + y0 - g, PX + 24 + x1 + g, py + 24 + y1 + g), radius=14, outline=colour, width=7)
    tag1 = K.tag("1. TELEFON", 36); tag2 = K.tag("2. TELEFON", 36)
    def put_phones(frame, a, b, lt=9.0, tags=(tag1, tag2)):
        for i, (im, y, tg) in enumerate(((a, YA, tags[0]), (b, YB, tags[1]))):
            e = ease_out((lt - 0.08 * i) / 0.35)
            x = PX + int((1 - e) * (W if i == 0 else -W))
            R.paste(frame, im, x, y)
            if e > 0.95: place(frame, tg, PX + 40, y - 10, anchor="left")
    def header(frame, num, lines, lt):
        b = ease_back(lt / 0.3)
        place(frame, badges[num], 140, 345, scale=b, alpha=min(1, b))
        place(frame, texts[num], 250, 345, anchor="left", alpha=ease_out((lt - 0.1) / 0.2))
    badges = {i: badge(i) for i in (1, 2, 3)}
    texts = {1: step_text(["Oyunu ikiniz de", "indirin"]), 2: step_text(["Biri oda açsın,", "kodu paylaşsın"]), 3: step_text(["Biri sürsün,", "biri yolu okusun"])}
    title = text_layer([("NASIL OYNANIR?", INK)], 150, shadow=False, maxw=800)
    sub = pill("15 saniyede · 3 adım", 70, bg=INK, fg=CREAM)
    free = pill("ÜCRETSİZ", 60)
    lg = logo_ink(380)
    marks = []
    # 0: the title, the two phones arriving.
    def draw_title(lt, t):
        frame = paper()
        place(frame, lg, W // 2, 300, scale=0.8)
        place(frame, title, W // 2, 455, scale=1.1 - 0.1 * ease_out(lt / 0.2))
        put_phones(frame, phones["menu"], phones["menu"], lt + 0.5, tags=(tag1, tag2))
        pop(frame, sub, W // 2, 1500, lt - 0.3, hold=9)
        return frame
    v.seg(1.6, draw_title)
    def draw_one(lt, t):
        frame = paper(); header(frame, 1, None, lt)
        put_phones(frame, phones["menu"], phones["menu"])
        pop(frame, free, 760, YA + 60, lt - 0.5, hold=9); pop(frame, free, 760, YB + 60, lt - 0.75, hold=9)
        return frame
    marks.append(v.seg(2.6, draw_one))
    MAKE = (72, 739, 500, 885); FIELD = (1174, 744, 2071, 886); CODE = (230, 290, 700, 425)
    big_code = pill(code, 150)
    lbl = text_layer([("ODA KODU", INK)], 50, shadow=False)
    def draw_two(lt, t):
        frame = paper(); header(frame, 2, None, lt)
        a = phones["online"] if lt < 1.0 else phones["host-code"] if lt < 4.4 else phones["host-ready"]
        b = phones["join-empty"] if lt < 2.9 else phones["join-typed"] if lt < 4.4 else phones["guest-ready"]
        put_phones(frame, a, b)
        pulse = 0.5 + 0.5 * math.sin(lt * 9)
        if 0.25 < lt < 1.0: ring(frame, YA, MAKE, pulse)
        if 1.0 <= lt < 4.4: ring(frame, YA, CODE, pulse if lt < 2.2 else 0)
        if 2.9 <= lt < 4.4: ring(frame, YB, FIELD, pulse)
        # The code leaves the first phone and lands on the second.
        k = lt - 1.5
        if 0 <= k and lt < 4.4:
            g = ease_out((k - 0.9) / 0.5)
            x = 330 + (640 - 330) * g; y = (YA + 150) + (YB + 345 - (YA + 150)) * g
            s = ease_back(k / 0.25) * (1 - 0.45 * g)
            place(frame, big_code, x, y, scale=s, alpha=min(1, s * 2) * (1 - ease_out((lt - 4.1) / 0.25)))
        if lt >= 4.4:
            for i, y in enumerate((YA, YB)): pop(frame, ready, 700, y + 60, lt - 4.4 - 0.15 * i, hold=9)
        return frame
    ready = pill("HAZIR ✓".replace(" ✓", ""), 60, bg=(46, 157, 87), fg=CREAM)
    marks.append(v.seg(5.6, draw_two))
    # 3: both phones in the stage: the driver's and the navigator's, as the app draws them.
    rows, _ = R.read_csv(f"{C}/how.csv")
    G0 = 0.4; GD = 5.2
    ck = Src(f"{C}/how_cockpit.mp4", G0, W, 486); ps = Src(f"{C}/how_passenger.mp4", G0, W, 486)
    hud_n = len(os.listdir(f"{C}/how_hud"))
    calls = [(r["t"] - G0, R.call_tr(r["call"])) for r in rows if r["call"] and G0 < r["t"] < G0 + GD - 0.8 and R.call_tr(r["call"])]
    say = [(t, bubble("“" + x[0].upper() + x[1:] + "!”", 58, bg=AMBER, tail="right", maxw=700)) for t, x in calls]
    tagd = K.tag("SÜRÜCÜ", 36); tagn = K.tag("YARDIMCI PİLOT", 36)
    def draw_three(lt, t):
        frame = paper(); header(frame, 3, None, lt)
        f = ck.frame(lt)
        a = ck.get(lt).convert("RGBA"); a.alpha_composite(Image.open(f"{C}/how_hud/{min(f, hud_n - 1):04d}.png").convert("RGBA"))
        b = ps.get(lt).convert("RGBA"); b.alpha_composite(tablet("how", f))
        put_phones(frame, R.phone(a, PWID), R.phone(b, PWID), tags=(tagd, tagn))
        for ct, layer in say: pop(frame, layer, 860 - layer.width, YB - 40, lt - ct, hold=1.7, anchor="left")
        return frame
    m3 = v.seg(GD, draw_three, [ck, ps]); marks.append(m3)
    v.car("how", G0, m3, GD, gain=0.55, fade=0.3, tail=0.3)
    lg2 = logo_ink(660)
    def draw_card(lt, t):
        return R.brand_card(lt, lg2, "Hepsi bu. İyi yarışlar!", paper(), dark=False, pulse_bpm=BPM)
    card_at = v.seg(2.4, draw_card)

    # Sound: a marimba in C, a soft kick, and a bell for every step, each a little higher.
    n = int((v.total + 1) * SR)
    music = np.zeros(n, np.float32); sfx = np.zeros(n, np.float32)
    prog = [(48, (60, 64, 67)), (53, (60, 65, 69)), (55, (62, 67, 71)), (48, (64, 67, 72))]
    b = 0
    while b * 4 * beat < card_at - 0.1:
        t0 = b * 4 * beat; root, ch = prog[b % 4]
        play(music, t0, BPM, [(0, ch[0], .5), (.5, ch[1], .5), (1, ch[2], .5), (1.5, ch[1], .5), (2, ch[0] + 12, .5), (2.5, ch[2], .5), (3, ch[1], .5), (3.5, ch[2], .5)], "marimba", 0.8)
        play(music, t0, BPM, [(0, root, 1.5), (2, root, .8), (3, root + 7, .8)], "pluck", 1.1)
        for q in range(4):
            add(music, R.kick(55, 70, 0.08, 0.7), t0 + q * beat, 0.8 if q % 2 == 0 else 0.0)
            add(music, R.shaker(), t0 + q * beat + beat / 2, 0.7); add(music, R.rim(), t0 + q * beat, 0.5 if q % 2 else 0.0)
        b += 1
    for i, m in enumerate(marks):
        add(sfx, R.whoosh(0.3), m - 0.3, 0.3)
        add(sfx, R.ding(84 + (0, 4, 7)[i]), m + 0.05, 0.6)
    two = marks[1]
    add(sfx, R.woodblock(900), two + 1.0, 0.5); add(sfx, R.slide(500, 1200, 0.4), two + 2.4, 0.3); add(sfx, R.woodblock(1100), two + 2.9, 0.5)
    add(sfx, R.ding(91), two + 4.4, 0.5)
    play(music, card_at, BPM, [(0, (48, 60, 64, 67), 4), (.5, 72, 3), (1, 76, 3), (1.5, 79, 3), (2, 84, 3)], "marimba", 1.0)

    cov = paper()
    place(cov, logo_ink(520), W // 2, 330)
    place(cov, text_layer([("NASIL OYNANIR?", INK)], 170, shadow=False, maxw=940), W // 2, 560)
    y = 760
    for i, x in enumerate(("Oyunu ikiniz de indirin", "Biri oda açsın, kodu paylaşsın", "Biri sürsün, biri yolu okusun")):
        place(cov, badge(i + 1), 150, y, scale=0.75)
        place(cov, text_layer([(x, INK)], 66, shadow=False, align="left", maxw=760), 240, y, anchor="left"); y += 170
    cov.alpha_composite(phones["host-code"], ((W - phones["host-code"].width) // 2, 1300))
    finish(v, music, sfx, cov, card_at=card_at, music_gain=0.8, car_gain=0.5, duck=0.1, crf=21)
    return v

# =========================================================================== main
VIDEOS = {"2": arkadas, "3": kazalar, "4": gece, "5": pov, "6": arabalar, "7": meydan, "8": nasil}

def main():
    global C, WORK, OUT
    ap = argparse.ArgumentParser()
    scratch = "/tmp/claude-0/s/620681595775/scratchpad/reels"
    ap.add_argument("--clips", default=f"{scratch}/tr/clips")
    ap.add_argument("--work", default=f"{scratch}/tr/work")
    ap.add_argument("--out", default=ROOT + "/store/reels/tr")
    ap.add_argument("--only", default="")
    a = ap.parse_args()
    C, WORK, OUT = a.clips, a.work, a.out
    os.makedirs(WORK, exist_ok=True); os.makedirs(OUT, exist_ok=True)
    for key, make in VIDEOS.items():
        if a.only and key not in a.only.split(","): continue
        make()

if __name__ == "__main__":
    main()
