"""Cuts the vertical promo reel (1080x1920, 30 fps) from the game's own footage.

The footage comes from the tests, not from a screen recorder:
  1. render/  ReelTest        drives stages with the bot and the computer navigator and renders
                              each clip with the real renderer (chase, cockpit, passenger seat),
                              plus a CSV of the car frame by frame and a replay of every input;
  2. app/     ReelTabletTest  replays the same runs and draws the navigator's real tablet;
  3. audio/   ReelSoundTest   plays the same runs through the game's engine synth and mixer.
`store/reels/render_footage.sh` runs all three. This script then edits the clips together,
draws the captions, synthesises the beat, whooshes and hits, and writes the Turkish and English
videos and the cover image to store/.

    python3 store/reels/make_reel.py [--clips DIR] [--only tr|en] [--out DIR]
"""
import argparse, io, math, os, re, subprocess, sys, wave
import numpy as np
from PIL import Image, ImageDraw, ImageFont, ImageFilter

R = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
RES = R + "/app/src/main/res"
FONT = RES + "/font/barlow_condensed_semibold.ttf"
FONT2 = RES + "/font/barlow_medium.ttf"
INK, AMBER, CREAM = (18, 22, 27), (245, 168, 0), (243, 235, 221)
W, H, FPS, SR = 1080, 1920, 30, 44100
HALF = H // 2
# Reels/TikTok/Shorts safe area: nothing important above 220 px, below 1920-380, or in the
# right-hand column where the like and comment buttons sit.
SAFE_TOP, SAFE_BOTTOM, SAFE_RIGHT = 220, H - 380, 900
TEXT_CX = 480  # captions are centred inside 60..900

# --------------------------------------------------------------------------- the edit
# (kind, clip, seconds into the clip, duration). Every cut lands on a beat of the 120 bpm track.
EDIT = [
    ("tall", "slide", 0.5, 2.5),        # 0.0  the hook: thrown sideways and wide onto the grass
    ("split", "split_farm", 0.3, 6.0),  # 2.5  the idea: driver on top, navigator below; rock, square left
    ("split", "split_night", 1.2, 3.5), # 8.5  the same at night: hairpin right
    ("tall", "night", 0.2, 1.0),        # 12.0 variety
    ("tall", "snow", 1.8, 1.0),         # 13.0
    ("tall", "rain", 0.9, 1.0),         # 14.0
    ("tall", "gorge", 1.5, 1.0),        # 15.0
    ("tall", "coast", 1.0, 1.0),        # 16.0
    ("split", "split_jump", 3.9, 2.0),  # 17.0 a moorland jump from both seats; online, voice
    ("tall", "finish", 0.4, 3.0),       # 19.0 over the line inside gold
    ("card", None, 0.0, 3.5),           # 22.0 end card
]
BPM = 120.0

TEXT = {
    "tr": {
        "hook1": "Arkadaşın virajı", "hook2": "GEÇ SÖYLERSE…",
        "you": "SEN SÜR.", "mate": "ARKADAŞIN VİRAJI SÖYLESİN.",
        "driver": "SÜRÜCÜ", "codriver": "YARDIMCI PİLOT", "night": "GECE",
        "stages": "9 ETAP · 3 ARABA",
        "cuts": ["GECE", "KAR VE BUZ", "YAĞMUR", "KANYON", "SAHİL"],
        "online1": "ODA KODUYLA ONLINE", "online2": "+ SESLİ SOHBET",
        "solo": "Tek başına mı? Bilgisayar okur.",
        "finish": "BİTİŞ", "gold": "ALTIN MADALYA",
        "tag": "İki telefon. Tek araba.", "free": "Google Play'de ücretsiz",
        "co_say": "Yardımcı pilot:",
    },
    "en": {
        "hook1": "When your mate calls", "hook2": "THE CORNER\nTOO LATE…",
        "you": "YOU DRIVE.", "mate": "YOUR MATE\nCALLS THE CORNERS.",
        "driver": "DRIVER", "codriver": "CO-DRIVER", "night": "NIGHT",
        "stages": "9 STAGES · 3 CARS",
        "cuts": ["NIGHT", "SNOW AND ICE", "RAIN", "CANYON", "COAST"],
        "online1": "ONLINE WITH A ROOM CODE", "online2": "+ VOICE CHAT",
        "solo": "Solo? The computer reads the notes.",
        "finish": "FINISH", "gold": "GOLD MEDAL",
        "tag": "Two phones. One car.", "free": "Free on Google Play",
        "co_say": "Co-driver:",
    },
}

# What the computer navigator really said in each clip, from the CSV, said the way a co-driver
# would shout it. Keyed by the note's kind, side and grade.
def shout(tag, call, lang):
    kind, side, grade = tag.split(":")
    left = side == "LEFT"
    brake = "prepare to brake" in call
    if lang == "tr":
        s = "SOL" if left else "SAĞ"
        if kind == "TURN": out = f"{s} {grade}!" + (" FREN!" if brake and int(grade) <= 2 else "")
        elif kind == "HAIRPIN": out = f"{s} FİRKETE!"
        elif kind == "ROCK": out = "DİKKAT — KAYA " + ("SOLDA!" if left else "SAĞDA!")
        elif kind == "JUMP": out = "ATLAMA!"
        elif kind == "LOG": out = "KÜTÜK — " + ("SOLDAN!" if left else "SAĞDAN!")
        elif kind == "WATER": out = "SU!"
        else: out = None
        say = re.sub(r"(\d+) metres", r"\1", call.split("|")[0]).replace(";", ",")
    else:
        s = "LEFT" if left else "RIGHT"
        if kind == "TURN": out = f"{s} {grade}!" + (" BRAKE!" if brake and int(grade) <= 2 else "")
        elif kind == "HAIRPIN": out = f"HAIRPIN {s}!"
        elif kind == "ROCK": out = f"CAUTION — ROCK {s}!"
        elif kind == "JUMP": out = "JUMP!"
        elif kind == "LOG": out = f"LOG — KEEP {s}!"
        elif kind == "WATER": out = "WATER!"
        else: out = None
        say = call.split("|")[0].replace(";", ",")
    return out, say

# Turkish for the co-driver's own words under the shout, e.g. "100, sol 1, fren".
def say_tr(tag, call):
    kind, side, grade = tag.split(":")
    s = "sol" if side == "LEFT" else "sağ"
    m = re.search(r"(\d+) metres", call)
    d = m.group(1) if m else ""
    if kind == "TURN": core = f"{s} {grade}"
    elif kind == "HAIRPIN": core = f"{s} firkete"
    elif kind == "ROCK": core = f"dikkat, kaya {s}da" if s == "sol" else "dikkat, kaya sağda"
    elif kind == "JUMP": core = "atlama"
    else: core = ""
    tail = ", frene hazır" if "prepare to brake" in call else ""
    return f"“{d}, {core}{tail}”" if d else f"“{core}{tail}”"

# --------------------------------------------------------------------------- helpers
def font(size, body=False): return ImageFont.truetype(FONT2 if body else FONT, size)

def text_layer(lines, size, fill=CREAM, stroke=0, stroke_fill=INK, shadow=True, body=False, spacing=0.92, align="center", maxw=780):
    """Lines of text as one RGBA image, shrunk to fit maxw, with a soft drop shadow."""
    while True:
        f = font(size, body)
        widths = [f.getbbox(t, stroke_width=stroke)[2] for t, _ in lines]
        if max(widths) <= maxw or size < 30: break
        size = int(size * 0.94)
    lh = int(size * spacing)
    pad = int(size * 0.35)
    w = max(widths) + pad * 2
    h = lh * (len(lines) - 1) + int(size * 1.15) + pad * 2
    img = Image.new("RGBA", (w, h))
    d = ImageDraw.Draw(img)
    for i, (t, col) in enumerate(lines):
        tw = widths[i]
        x = pad + ((w - 2 * pad - tw) // 2 if align == "center" else 0)
        d.text((x, pad + i * lh), t, font=f, fill=col or fill, stroke_width=stroke, stroke_fill=stroke_fill)
    if shadow:
        a = img.split()[3].filter(ImageFilter.GaussianBlur(size * 0.12))
        sh = Image.new("RGBA", img.size, INK + (0,))
        sh.putalpha(a.point(lambda v: int(v * 0.85)))
        out = Image.new("RGBA", img.size)
        out.alpha_composite(sh, (0, int(size * 0.04)))
        out.alpha_composite(img)
        img = out
    return img

def pill(text, size, bg=AMBER, fg=INK, pad=(0.45, 0.16), maxw=780):
    f = font(size)
    while f.getbbox(text)[2] > maxw - 2 * int(size * pad[0]) and size > 30:
        size = int(size * 0.94); f = font(size)
    l, t, r, b = f.getbbox(text)
    px, py = int(size * pad[0]), int(size * pad[1])
    w, h = r + px * 2, int(size * 1.0) + py * 2
    img = Image.new("RGBA", (w + 16, h + 16))
    d = ImageDraw.Draw(img)
    d.rounded_rectangle((8, 14, w + 8, h + 14), radius=int(size * 0.18), fill=INK + (150,))
    d.rounded_rectangle((8, 8, w + 8, h + 8), radius=int(size * 0.18), fill=bg)
    d.text((8 + px, 8 + py - int(size * 0.1)), text, font=f, fill=fg)
    return img

def tag(text, size=40):
    """A small amber flag with ink text, for which seat is which."""
    f = font(size)
    w = f.getbbox(text)[2] + 36
    img = Image.new("RGBA", (w + 10, int(size * 1.25)))
    d = ImageDraw.Draw(img)
    d.polygon([(0, 0), (w + 10, 0), (w, img.height), (0, img.height)], fill=AMBER)
    d.text((18, int(size * 0.06)), text, font=f, fill=INK)
    return img

def ease_out(x): x = min(max(x, 0.0), 1.0); return 1 - (1 - x) ** 3
def ease_back(x):
    x = min(max(x, 0.0), 1.0); c = 1.9
    return 1 + (c + 1) * (x - 1) ** 3 + c * (x - 1) ** 2

def place(frame, layer, cx, cy, scale=1.0, alpha=1.0, anchor="center"):
    if alpha <= 0.01 or scale <= 0.01: return
    if abs(scale - 1) > 0.01:
        layer = layer.resize((max(1, int(layer.width * scale)), max(1, int(layer.height * scale))), Image.BICUBIC)
    if alpha < 0.99:
        a = layer.split()[3].point(lambda v: int(v * alpha)); layer = layer.copy(); layer.putalpha(a)
    x = int(cx - layer.width / 2) if anchor == "center" else int(cx)
    y = int(cy - layer.height / 2)
    frame.alpha_composite(layer, (max(0, x), max(0, y)), (max(0, -x), max(0, -y)))

def zoomed(img, scale, dx=0, dy=0):
    """Scales a frame up about its centre (and nudges it) without leaving black edges."""
    if scale <= 1.0005 and dx == 0 and dy == 0: return img
    w, h = img.size
    nw, nh = int(w * scale + 0.5), int(h * scale + 0.5)
    big = img.resize((nw, nh), Image.BILINEAR)
    x = (nw - w) // 2 - dx; y = (nh - h) // 2 - dy
    x = min(max(x, 0), nw - w); y = min(max(y, 0), nh - h)
    return big.crop((x, y, x + w, y + h))

class Reader:
    """Frames of one clip from ffmpeg, from a start time on."""
    def __init__(self, path, start, frames, w, h):
        self.w, self.h = w, h
        self.p = subprocess.Popen(["ffmpeg", "-loglevel", "error", "-ss", f"{start:.4f}", "-i", path, "-frames:v", str(frames),
                                   "-f", "rawvideo", "-pix_fmt", "rgb24", "-"], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
        self.last = None
    def next(self):
        b = self.p.stdout.read(self.w * self.h * 3)
        if len(b) == self.w * self.h * 3:
            self.last = Image.frombuffer("RGB", (self.w, self.h), b, "raw", "RGB", 0, 1)
        return self.last
    def close(self):
        self.p.stdout.close(); self.p.wait()

def read_csv(path):
    rows, meta = [], ""
    for line in open(path).read().splitlines()[1:]:
        if line.startswith("#"): meta = line; continue
        c = line.split(",")
        rows.append({"t": float(c[1]), "kmh": int(c[5]), "gear": int(c[6]), "air": c[17] == "1", "elapsed": float(c[18]),
                     "phase": c[19], "events": c[20], "call": c[21]})
    return rows, meta

def logo_image(width):
    import cairosvg
    x = open(RES + "/drawable/logo_lockup.xml").read()
    vw = float(re.search(r'viewportWidth="([\d.]+)"', x).group(1)); vh = float(re.search(r'viewportHeight="([\d.]+)"', x).group(1))
    body = ""
    for p in re.findall(r"<path(.*?)/>", x, re.S):
        a = dict(re.findall(r'android:(\w+)="([^"]*)"', p))
        body += f'<path d="{a["pathData"]}" fill="{a.get("fillColor", "none")}" fill-rule="{"evenodd" if a.get("fillType") == "evenOdd" else "nonzero"}"/>'
    svg = f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {vw} {vh}" width="{vw}" height="{vh}">{body}</svg>'
    png = cairosvg.svg2png(bytestring=svg.encode(), output_width=width, output_height=round(width * vh / vw))
    return Image.open(io.BytesIO(png)).convert("RGBA")

def medal(size):
    img = Image.new("RGBA", (size, int(size * 1.35)))
    d = ImageDraw.Draw(img)
    r = size // 2
    cy = int(size * 0.85)
    d.polygon([(r - size * 0.32, 0), (r - size * 0.08, 0), (r + size * 0.05, cy - r * 0.6), (r - size * 0.15, cy - r * 0.5)], fill=(200, 54, 43))
    d.polygon([(r + size * 0.32, 0), (r + size * 0.08, 0), (r - size * 0.05, cy - r * 0.6), (r + size * 0.15, cy - r * 0.5)], fill=(31, 111, 208))
    d.ellipse((0, cy - r, size, cy + r), fill=(176, 118, 0))
    d.ellipse((size * 0.07, cy - r + size * 0.07, size * 0.93, cy + r - size * 0.07), fill=(245, 190, 40))
    f = font(int(size * 0.5))
    d.text((r, cy), "1", font=f, fill=(176, 118, 0), anchor="mm")
    return img

# --------------------------------------------------------------------------- video
def build_video(lang, clips, out_path):
    T = TEXT[lang]
    total = sum(s[3] for s in EDIT)
    nframes = int(round(total * FPS))
    starts, t0 = [], 0.0
    for s in EDIT: starts.append(t0); t0 += s[3]

    # Captions made once.
    L = {
        "hook1": text_layer([(T["hook1"], CREAM)], 104, stroke=3),
        "hook2": text_layer([(x, AMBER) for x in T["hook2"].split("\n")], 150, stroke=4),
        "you": text_layer([(T["you"], CREAM)], 150, stroke=4),
        "mate": text_layer([(x, CREAM) for x in T["mate"].split("\n")], 92, stroke=3),
        "driver": tag(T["driver"]), "codriver": tag(T["codriver"]),
        "stages": text_layer([(T["stages"], CREAM)], 96, stroke=3),
        "online1": pill(T["online1"], 84), "online2": text_layer([(T["online2"], CREAM)], 84, stroke=3),
        "solo": text_layer([(T["solo"], CREAM)], 74, stroke=3),
        "finish": pill(T["finish"], 170), "gold": text_layer([(T["gold"], AMBER)], 96, stroke=3),
        "medal": medal(190),
    }
    cut_words = [text_layer([(w, CREAM)], 150, stroke=4) for w in T["cuts"]]
    bar = Image.new("RGBA", (W, 10), AMBER + (255,))
    grad = Image.new("L", (1, 760))
    for y in range(760): grad.putpixel((0, y), int(170 * (1 - y / 760) ** 1.5))
    top_shade = Image.new("RGBA", (W, 760), INK + (255,)); top_shade.putalpha(grad.resize((W, 760)))

    # The co-driver's calls inside each split segment, from that clip's CSV.
    calls = []  # (reel time, shout layer, say layer)
    finish_info = None
    for i, (kind, clip, src, dur) in enumerate(EDIT):
        if clip is None: continue
        rows, meta = read_csv(f"{clips}/{clip}.csv")
        for r in rows:
            if kind == "split" and r["call"] and src <= r["t"] < src + dur - 0.4:
                text, tagv = r["call"].split("|")
                big, say = shout(tagv, text, lang)
                if lang == "tr": say = say_tr(tagv, text)
                else: say = "“" + re.sub(r"(\d+) metres", r"\1", say).replace(", prepare to brake", ", brake") + "”"
                if big:
                    calls.append((starts[i] + r["t"] - src, pill(big, 150), text_layer([(T["co_say"] + " " + say, CREAM)], 50, stroke=2, body=True)))
            if clip == "finish" and "STAGE_END" in r["events"]:
                m = re.search(r"total ([\d.]+) medal (\w+)", meta)
                finish_info = (starts[i] + r["t"] - src, float(m.group(1)), m.group(2))
    assert finish_info and finish_info[2] == "GOLD", finish_info
    ft = finish_info[1]
    time_text = f"{int(ft // 60)}:{ft % 60:04.1f}"
    L["time"] = text_layer([(time_text, CREAM)], 150, stroke=4)

    logo = logo_image(660)
    enc = subprocess.Popen(["ffmpeg", "-y", "-loglevel", "error", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", f"{W}x{H}", "-r", str(FPS),
                            "-i", "-", "-c:v", "libx264", "-preset", "slow", "-crf", "17", "-pix_fmt", "yuv420p", "-movflags", "+faststart", out_path],
                           stdin=subprocess.PIPE)
    seg = -1
    readers = []
    tablets = None
    impact_at = None
    for n in range(nframes):
        t = n / FPS
        while seg + 1 < len(EDIT) and t >= starts[seg + 1] - 1e-6:
            seg += 1
            for r in readers: r.close()
            readers = []
            kind, clip, src, dur = EDIT[seg]
            frames = int(round(dur * FPS)) + 2
            if kind == "tall":
                readers = [Reader(f"{clips}/{clip}_chase.mp4", src, frames, W, H)]
            elif kind == "card":
                readers = [Reader(f"{clips}/gorge_chase.mp4", 0.0, frames, W, H)]
            elif kind == "split":
                readers = [Reader(f"{clips}/{clip}_cockpit.mp4", src, frames, W, HALF), Reader(f"{clips}/{clip}_passenger.mp4", src, frames, W, HALF)]
                tablets = f"{clips}/{clip}_tablet"
            if clip == "slide":
                rows, _ = read_csv(f"{clips}/slide.csv")
                hit = next(r["t"] for r in rows if "IMPACT" in r["events"])
                impact_at = starts[seg] + hit - src
        kind, clip, src, dur = EDIT[seg]
        lt = t - starts[seg]           # time into this segment
        sf = int(round((src + lt) * FPS))  # frame of the clip
        punch = 1 + 0.10 * math.exp(-lt / 0.09)  # a quick push-in on every cut

        if kind == "tall":
            base = readers[0].next()
            dx = dy = 0
            if impact_at is not None and 0 <= t - impact_at < 0.35:
                k = 1 - (t - impact_at) / 0.35
                dx = int(26 * k * math.sin(n * 2.7)); dy = int(30 * k * math.cos(n * 3.3))
            frame = zoomed(base, punch * (1 + 0.035 * lt / dur) + (0.02 if dx else 0), dx, dy).convert("RGBA")
        elif kind == "split":
            top = readers[0].next(); bottom = readers[1].next().convert("RGBA")
            tab = Image.open(f"{tablets}/{min(sf, len(os.listdir(tablets)) - 1):04d}.png").convert("RGBA")
            bottom.alpha_composite(tab)
            frame = Image.new("RGBA", (W, H))
            frame.paste(zoomed(top, punch), (0, 0))
            frame.paste(zoomed(bottom, punch), (0, HALF))
            frame.alpha_composite(bar, (0, HALF - 5))
        else:
            frame = end_card(lt, dur, logo, T, readers[0].next())

        # ---- captions
        if clip == "slide":
            # On screen from the very first frame: the feed shows it before anything plays.
            frame.alpha_composite(top_shade)
            place(frame, L["hook1"], TEXT_CX, 360, scale=1.12 - 0.12 * ease_out(lt / 0.2))
            b = ease_back((lt - 0.3) / 0.3)
            place(frame, L["hook2"], TEXT_CX, 500 + (L["hook2"].height - 276) // 2, scale=b, alpha=min(1, b * 2))
        if kind == "split":
            # Which seat is which; out of the way while a call or a caption sits on the seam.
            busy = any(-0.15 <= t - c[0] < 1.6 for c in calls) or clip == "split_jump"
            tag_alpha = 0.0 if busy else 1.0
            place(frame, L["driver"], 0, 260, anchor="left", alpha=tag_alpha)
            place(frame, L["codriver"], 0, HALF + 60, anchor="left", alpha=tag_alpha)
        if clip == "split_farm":
            a = ease_back(lt / 0.3)
            fade = 1 - ease_out((lt - 1.1) / 0.25)
            place(frame, L["you"], TEXT_CX, 400, scale=a, alpha=min(1, a) * fade)
            b = ease_back((lt - 0.35) / 0.3)
            place(frame, L["mate"], TEXT_CX, HALF + 190 + (L["mate"].height - 169) // 2, scale=b, alpha=min(1, b) * fade)
        if clip == "split_night":
            a = ease_out(lt / 0.2) * (1 - ease_out((lt - 0.9) / 0.2))
            place(frame, text_layer([(T["night"], CREAM)], 130, stroke=4), TEXT_CX, 400, alpha=a)
        for (ct, big, say) in calls:
            if 0 <= t - ct < 1.5:
                k = t - ct
                s = ease_back(k / 0.22)
                a = 1 - ease_out((k - 1.3) / 0.2)
                place(frame, big, TEXT_CX, HALF, scale=s, alpha=min(1, s) * a)
                place(frame, say, TEXT_CX, HALF + 125, alpha=ease_out((k - 0.15) / 0.2) * a)
        if 12.0 <= t < 17.0:
            i = int(t - 12.0)
            k = t - 12.0 - i
            place(frame, L["stages"], TEXT_CX, 330, alpha=ease_out((t - 12.0) / 0.2))
            s = ease_back(k / 0.2)
            place(frame, cut_words[i], TEXT_CX, 1380, scale=s, alpha=min(1, s))
        if clip == "split_jump":
            s = ease_back(lt / 0.25)
            place(frame, L["online1"], TEXT_CX, HALF - 20, scale=s, alpha=min(1, s))
            place(frame, L["online2"], TEXT_CX, HALF + 105, alpha=ease_out((lt - 0.3) / 0.2))
        if clip == "finish":
            fe, _, _ = finish_info
            a = ease_out(lt / 0.2) * (1 - ease_out((t - fe + 0.3) / 0.2))
            place(frame, L["solo"], TEXT_CX, 360, alpha=a)
            if t >= fe:
                k = t - fe
                s = ease_back(k / 0.25)
                place(frame, L["finish"], TEXT_CX, 420, scale=s, alpha=min(1, s))
                place(frame, L["time"], TEXT_CX, 600, alpha=ease_out((k - 0.15) / 0.2))
                m = ease_back((k - 0.45) / 0.3)
                place(frame, L["medal"], TEXT_CX, 1350, scale=m, alpha=min(1, m))
                place(frame, L["gold"], TEXT_CX, 1520, alpha=ease_out((k - 0.65) / 0.2))

        # A white flash on every cut.
        if kind != "card" and lt < 0.1 and seg > 0:
            fl = Image.new("RGBA", (W, H), (255, 255, 255, int(150 * (1 - lt / 0.1))))
            frame.alpha_composite(fl)
        if impact_at is not None and 0 <= t - impact_at < 0.15:
            frame.alpha_composite(Image.new("RGBA", (W, H), (255, 60, 30, int(90 * (1 - (t - impact_at) / 0.15)))))
        rgb = frame.convert("RGB")
        enc.stdin.write(rgb.tobytes())
    for r in readers: r.close()
    enc.stdin.close(); enc.wait()
    return total, starts, impact_at, calls, finish_info

def end_card(lt, dur, logo, T, bg_frame):
    """The logo, the line and where to get it, over a dark, blurred stretch of the gorge."""
    k = ease_out(lt / 0.35)
    bg = bg_frame.resize((W // 4, H // 4), Image.BILINEAR).filter(ImageFilter.GaussianBlur(2 + 5 * k)).resize((W, H), Image.BILINEAR).convert("RGBA")
    bg.alpha_composite(Image.new("RGBA", (W, H), INK + (int(150 + 70 * k),)))
    s = ease_back((lt - 0.05) / 0.4)
    place(bg, logo, W // 2, 700, scale=(0.8 + 0.2 * s) * (1 + 0.03 * lt), alpha=min(1, s))
    a = ease_out((lt - 0.45) / 0.25)
    place(bg, text_layer([(T["tag"], CREAM)], 96, stroke=0, shadow=False, maxw=660), W // 2, 1040 + 20 * (1 - a), alpha=a)
    b = ease_back((lt - 0.8) / 0.3)
    pulse = 1 + 0.025 * math.sin(max(0.0, lt - 1.1) * 2 * math.pi * BPM / 60 / 2)
    place(bg, pill(T["free"], 76, maxw=660), W // 2, 1230, scale=b * pulse, alpha=min(1, b))
    return bg

def grab(path, t, w, h):
    raw = subprocess.run(["ffmpeg", "-loglevel", "error", "-ss", f"{t:.3f}", "-i", path, "-frames:v", "1", "-f", "rawvideo", "-pix_fmt", "rgb24", "-"],
                         capture_output=True, check=True).stdout
    return Image.frombuffer("RGB", (w, h), raw, "raw", "RGB", 0, 1)

def make_cover(clips, lang, path):
    """The cover: both seats at the square left on Hollow Farm, the call on the seam, the logo on top."""
    T = TEXT[lang]
    t = 3.4
    img = Image.new("RGBA", (W, H))
    img.paste(grab(f"{clips}/split_farm_cockpit.mp4", t, W, HALF), (0, 0))
    bottom = grab(f"{clips}/split_farm_passenger.mp4", t, W, HALF).convert("RGBA")
    bottom.alpha_composite(Image.open(f"{clips}/split_farm_tablet/{int(round(t * FPS)):04d}.png").convert("RGBA"))
    img.paste(bottom, (0, HALF))
    grad = Image.new("L", (1, 760))
    for y in range(760): grad.putpixel((0, y), int(240 * min(1.0, 1.5 * (1 - y / 760)) ** 1.1))
    shade = Image.new("RGBA", (W, 760), INK + (255,)); shade.putalpha(grad.resize((W, 760)))
    img.alpha_composite(shade, (0, 0))
    img.alpha_composite(Image.new("RGBA", (W, 10), AMBER + (255,)), (0, HALF - 5))
    place(img, logo_image(560), W // 2, 420)
    place(img, pill("SOL 1!" if lang == "tr" else "LEFT 1!", 190), W // 2, HALF)
    place(img, text_layer([(T["tag"], CREAM)], 100, stroke=3), W // 2, HALF + 190)
    img.convert("RGB").save(path)

# --------------------------------------------------------------------------- audio
def load_wav(path):
    with wave.open(path) as w:
        return np.frombuffer(w.readframes(w.getnframes()), dtype=np.int16).astype(np.float32) / 32768

rng = np.random.default_rng(7)

def env(n, a, d):
    t = np.arange(n) / SR
    return np.minimum(1, t / max(a, 1e-4)) * np.exp(-t / d)

def kick(): n = int(0.35 * SR); t = np.arange(n) / SR; f = 45 + 110 * np.exp(-t / 0.035); return np.sin(2 * np.pi * np.cumsum(f) / SR) * env(n, 0.002, 0.12) * 0.9
def bandish(x, lo, hi):
    X = np.fft.rfft(x); f = np.fft.rfftfreq(len(x), 1 / SR); X[(f < lo) | (f > hi)] = 0; return np.fft.irfft(X, len(x))
def clap():
    n = int(0.25 * SR); x = bandish(rng.standard_normal(n), 900, 5000)
    e = env(n, 0.001, 0.07); e[: int(0.02 * SR)] *= (1 + 0.6 * np.sin(np.arange(int(0.02 * SR)) / SR * 2 * np.pi * 150))
    return x * e * 0.35
def hat(): n = int(0.06 * SR); return bandish(rng.standard_normal(n), 7000, 16000) * env(n, 0.0005, 0.015) * 0.25
def bass_note(freq, dur):
    n = int(dur * SR); t = np.arange(n) / SR
    x = np.sin(2 * np.pi * freq * t) + 0.35 * np.sin(2 * np.pi * freq * 2 * t) + 0.12 * np.sign(np.sin(2 * np.pi * freq * t))
    return x * env(n, 0.005, dur * 0.7) * 0.32
def whoosh(dur=0.45, rev=True):
    n = int(dur * SR); x = rng.standard_normal(n)
    out = np.zeros(n); seg = 512
    for i in range(0, n, seg):
        p = i / n; p = p if rev else 1 - p
        lo, hi = 300 + 5000 * p ** 2, 1200 + 9000 * p ** 2
        out[i:i + seg] = bandish(x[i:i + seg], lo, hi)
    e = (np.arange(n) / n) ** 2.2 if rev else (1 - np.arange(n) / n) ** 2
    return out * e * 0.5
def boom():
    n = int(0.9 * SR); t = np.arange(n) / SR; f = 32 + 70 * np.exp(-t / 0.06)
    return (np.sin(2 * np.pi * np.cumsum(f) / SR) * env(n, 0.002, 0.3) + bandish(rng.standard_normal(n), 60, 3000) * env(n, 0.001, 0.05) * 0.5) * 0.9
def riser(dur):
    n = int(dur * SR); t = np.arange(n) / SR; f = 200 * (8 ** (t / dur))
    return (np.sin(2 * np.pi * np.cumsum(f) / SR) * 0.15 + bandish(rng.standard_normal(n), 2000, 9000) * 0.25) * (t / dur) ** 2

def add(buf, x, at, gain=1.0):
    i = int(at * SR)
    if i < 0: x = x[-i:]; i = 0
    j = min(len(buf), i + len(x)); buf[i:j] += x[: j - i] * gain

def build_audio(clips, starts, impact_at, finish_at, total, path):
    n = int(total * SR) + SR
    car = np.zeros(n, np.float32); music = np.zeros(n, np.float32); sfx = np.zeros(n, np.float32)
    # The car: each segment's own engine and tyres, from the game's synth, with short fades.
    for (kind, clip, src, dur), st in zip(EDIT, starts):
        if clip is None: continue
        w = load_wav(f"{clips}/{clip}.wav")
        a = int(src * SR); piece = w[a:a + int(dur * SR) + int(0.03 * SR)].copy()
        f = int(0.012 * SR); piece[:f] *= np.linspace(0, 1, f); piece[-f:] *= np.linspace(1, 0, f)
        add(car, piece, st)
    # The beat: 120 bpm, four on the floor, claps on two and four, hats on the offbeats; a bass
    # line in A minor. Sparse under the hook, full from the split screen, out on the end card.
    beat = 60 / BPM
    K, C, Hh = kick(), clap(), hat()
    bass = [55.0, 55.0, 65.41, 49.0]  # A1 A1 C2 G1, a bar each
    end = starts[-1]
    b = 0
    while b * beat < total:
        t = b * beat; bar = b // 4; pos = b % 4
        full = t >= starts[1]
        if t < total - 0.6:
            add(music, K, t, 1.0 if full else 0.8)
            if full:
                if pos in (1, 3): add(music, C, t)
                add(music, Hh, t + beat / 2)
                if pos == 0: add(music, bass_note(bass[bar % 4], beat * 3.6), t)
                add(music, bass_note(bass[bar % 4] * 2, beat * 0.45), t + beat * 0.5, 0.5)
            else:
                add(music, Hh, t + beat / 2, 0.6)
        b += 1
    # The end card: a last hit and a ringing chord.
    add(sfx, boom(), end, 0.9)
    n2 = int(3.2 * SR); tt = np.arange(n2) / SR
    chord = sum(np.sin(2 * np.pi * f * tt) for f in (220.0, 261.63, 329.63, 440.0)) * env(n2, 0.01, 1.2) * 0.08
    add(music, chord, end)
    # Whooshes into every cut, a riser into the split screen, a boom on the big ones.
    for i, st in enumerate(starts[1:], 1):
        add(sfx, whoosh(0.4), st - 0.4, 0.5)
    add(sfx, riser(1.0), starts[1] - 1.0, 0.6)
    for st in (starts[1], starts[3], starts[8]): add(sfx, boom(), st, 0.55)
    if impact_at is not None: add(sfx, boom(), impact_at, 0.8)
    add(sfx, boom(), finish_at, 0.7)
    # Mix: the car on top, the music under it, ducked a little while the engine is loud.
    car_env = np.convolve(np.abs(car), np.ones(2048) / 2048, mode="same")
    duck = 1 - 0.35 * np.clip(car_env / (car_env.max() + 1e-9), 0, 1)
    # Fade the car out over the end card.
    e0 = int(end * SR); fade = int(0.6 * SR)
    car_tail = np.ones(n); car_tail[e0:e0 + fade] = np.linspace(1, 0, fade); car_tail[e0 + fade:] = 0
    mix = car * 0.95 * car_tail + music * 0.55 * duck + sfx * 0.8
    mix = mix[: int(total * SR)]
    def rms(x): return 20 * np.log10(np.sqrt(np.mean(x[: int(end * SR)] ** 2)) + 1e-9)
    print(f"stems before the card: car {rms(car * 0.95):.1f} dB, music {rms(music * 0.55 * duck):.1f} dB, effects {rms(sfx * 0.8):.1f} dB")
    tail = int(0.4 * SR); mix[-tail:] *= np.linspace(1, 0, tail)
    mix = np.tanh(mix * 1.2) / np.tanh(1.2)
    mix *= 0.89 / (np.abs(mix).max() + 1e-9)
    pcm = (mix * 32767).astype(np.int16)
    with wave.open(path, "wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(SR); w.writeframes(pcm.tobytes())

# --------------------------------------------------------------------------- main
def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--clips", default="/tmp/claude-0/s/620681595775/scratchpad/reels/clips")
    ap.add_argument("--work", default="/tmp/claude-0/s/620681595775/scratchpad/reels/work")
    ap.add_argument("--out", default=R + "/store")
    ap.add_argument("--only", default="")
    a = ap.parse_args()
    os.makedirs(a.work, exist_ok=True)
    for lang in ("tr", "en"):
        if a.only and lang != a.only: continue
        silent = f"{a.work}/reels-{lang}-video.mp4"
        if lang == "tr": make_cover(a.clips, lang, f"{a.out}/reels-cover.png")
        total, starts, impact_at, calls, finish = build_video(lang, a.clips, silent)
        wav = f"{a.work}/reels-audio.wav"
        build_audio(a.clips, starts, impact_at, finish[0], total, wav)
        out = f"{a.out}/reels-{lang}.mp4"
        subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", silent, "-i", wav, "-c:v", "copy", "-c:a", "aac", "-b:a", "192k",
                        "-ac", "2", "-ar", "44100", "-shortest", "-movflags", "+faststart", out], check=True)
        print(f"{out}: {total:.1f} s; cuts at {', '.join(f'{s:.1f}' for s in starts)}; calls at {', '.join(f'{c[0]:.2f}' for c in calls)}")

if __name__ == "__main__":
    main()
