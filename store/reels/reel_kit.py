"""Shared pieces for the Turkish series of reels (`make_reels_tr.py`): footage readers, caption
shapes, a small synthesiser and the mixer. Everything heard is made here from sine waves and noise,
or is the game's own engine sound from `ReelSoundTest`; nothing is sampled.
"""
import math, os, subprocess, wave
import numpy as np
from PIL import Image, ImageDraw, ImageFilter

import make_reel as K
from make_reel import INK, AMBER, CREAM, W, H, FPS, SR, font, text_layer, pill, zoomed, ease_out, ease_back, logo_image

RED = (224, 88, 74)      # the stage list's "very hard"
HALF = H // 2
TEXT_CX = 480            # captions are centred inside 90..870: clear of the buttons on the right
SAFE_TOP, SAFE_BOTTOM = 220, H - 380

# --------------------------------------------------------------------------- footage
class Src:
    """Frames of one clip, read in order. `tf` maps seconds into the segment to seconds into the
    clip after `start` (for slow motion and freezes); it must not go backwards."""
    def __init__(self, path, start, w, h, tf=None):
        self.path, self.start, self.w, self.h, self.tf = path, start, w, h, tf
        self.p = None; self.i = 0; self.last = None
    def get(self, lt):
        if self.p is None:
            self.p = subprocess.Popen(["ffmpeg", "-loglevel", "error", "-ss", f"{self.start:.4f}", "-i", self.path, "-f", "rawvideo",
                                       "-pix_fmt", "rgb24", "-"], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
        target = int((self.tf(lt) if self.tf else lt) * FPS + 1e-4)
        while self.i <= target:
            b = self.p.stdout.read(self.w * self.h * 3)
            if len(b) == self.w * self.h * 3:
                self.last = Image.frombuffer("RGB", (self.w, self.h), b, "raw", "RGB", 0, 1)
            self.i += 1
        return self.last
    def frame(self, lt):
        """The clip's frame number shown at `lt`, for the tablet drawn over it."""
        return int(round(self.start * FPS)) + int((self.tf(lt) if self.tf else lt) * FPS + 1e-4)
    def close(self):
        if self.p: self.p.stdout.close(); self.p.kill(); self.p.wait(); self.p = None

def grab(path, t, w, h):
    return K.grab(path, t, w, h)

class Seg:
    def __init__(self, dur, draw, srcs=()):
        self.dur, self.draw, self.srcs = dur, draw, list(srcs)

class Video:
    """A list of segments, the car sounds under them, and the effects; `render` writes the picture."""
    def __init__(self, name, clips):
        self.name, self.clips = name, clips
        self.segs = []; self.cars = []; self.total = 0.0
    def seg(self, dur, draw, srcs=()):
        at = self.total
        self.segs.append(Seg(dur, draw, srcs)); self.total += dur
        return at
    def car(self, clip, src, at, dur, gain=1.0, fade=0.015, tail=0.0):
        self.cars.append((clip, src, at, dur, gain, fade, tail))
    def render(self, path, post=None, crf=23):
        enc = subprocess.Popen(["ffmpeg", "-y", "-loglevel", "error", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", f"{W}x{H}", "-r", str(FPS),
                                "-i", "-", "-c:v", "libx264", "-preset", "medium", "-crf", str(crf), "-maxrate", "5500k", "-bufsize", "11000k",
                                "-pix_fmt", "yuv420p", "-movflags", "+faststart", path], stdin=subprocess.PIPE)
        nframes = int(round(self.total * FPS))
        starts = []; t0 = 0.0
        for s in self.segs: starts.append(t0); t0 += s.dur
        i = -1
        for n in range(nframes):
            t = n / FPS
            while i + 1 < len(self.segs) and t >= starts[i + 1] - 1e-6:
                if i >= 0:
                    for s in self.segs[i].srcs: s.close()
                i += 1
            frame = self.segs[i].draw(t - starts[i], t)
            if post: frame = post(frame, t) or frame
            enc.stdin.write(frame.convert("RGB").tobytes())
        for s in self.segs[i].srcs: s.close()
        enc.stdin.close(); enc.wait()
        return starts

def read_csv(path):
    rows, meta = [], ""
    for line in open(path).read().splitlines()[1:]:
        if line.startswith("#"): meta = line; continue
        c = line.split(",")
        rows.append({"t": float(c[1]), "s": float(c[2]), "lat": float(c[3]), "kmh": int(c[5]), "gear": int(c[6]), "hb": c[10] == "1",
                     "drift": float(c[12]), "surface": c[13], "air": c[17] == "1", "elapsed": float(c[18]), "phase": c[19],
                     "events": c[20], "call": c[21]})
    return rows, meta

def first_event(rows, name, after=0.0):
    return next((r["t"] for r in rows if name in r["events"] and r["t"] >= after), None)

def call_tr(call):
    """A call of the computer co-driver ("Square left; 100 metres; prepare to brake|TURN:LEFT:1") the
    way a Turkish co-driver reads it: distance first, then the note."""
    import re
    text, tag = call.split("|")
    kind, side, grade = tag.split(":")
    s = "sol" if side == "LEFT" else "sağ"
    m = re.search(r"(\d+) metres", text)
    d = m.group(1) if m else ""
    core = {"TURN": f"{s} {grade}", "HAIRPIN": f"{s} firkete", "ROCK": f"kaya {s}da", "JUMP": "atlama", "WATER": "su",
            "CREST": "tepe", "LOG": f"kütük, {s}dan geç", "GATE": f"kapı, {s}dan", "FORK": f"çatal, {s}dan", "NARROW": "yol daralıyor",
            "ANIMALS": "dikkat, hayvanlar"}.get(kind)
    if kind == "SURFACE":
        core = {"snow": "kar", "ice": "buz", "mud": "çamur", "gravel": "çakıl", "tarmac": "asfalt", "wet tarmac": "ıslak asfalt"}.get(text.split(";")[0].replace("Onto ", "").strip().lower(), "zemin değişiyor")
    if core is None: return None
    if "tightens" in text: core += ", daralıyor"
    m2 = re.search(r"into (\w+) (left|right)", text)
    if m2: core += ", ardından " + ("sol" if m2.group(2) == "left" else "sağ")
    if "prepare to brake" in text: core += ", frene hazır"
    return (f"{d}, " if d else "") + core

# --------------------------------------------------------------------------- picture helpers
def paste(frame, layer, x, y):
    """alpha_composite that may hang off any edge of the frame, or miss it altogether."""
    x, y = int(x), int(y)
    sx, sy = max(0, -x), max(0, -y)
    if sx >= layer.width or sy >= layer.height or x >= frame.width or y >= frame.height: return
    frame.alpha_composite(layer, (max(0, x), max(0, y)), (sx, sy))

def place(frame, layer, cx, cy, scale=1.0, alpha=1.0, anchor="center"):
    """A layer centred on (cx, cy), or with its left edge at cx; scaled and faded."""
    if alpha <= 0.01 or scale <= 0.01: return
    if abs(scale - 1) > 0.01:
        layer = layer.resize((max(1, int(layer.width * scale)), max(1, int(layer.height * scale))), Image.BICUBIC)
    if alpha < 0.99:
        a = layer.split()[3].point(lambda v: int(v * alpha)); layer = layer.copy(); layer.putalpha(a)
    paste(frame, layer, cx - layer.width / 2 if anchor == "center" else cx, cy - layer.height / 2)

def cover_fit(img, w, h, fx=0.5, fy=0.5, resample=Image.BILINEAR):
    s = max(w / img.width, h / img.height)
    nw, nh = max(w, int(img.width * s + 0.5)), max(h, int(img.height * s + 0.5))
    img = img.resize((nw, nh), resample)
    x = int((nw - w) * fx); y = int((nh - h) * fy)
    return img.crop((x, y, x + w, y + h))

_shades = {}
def shade(frame, y0, height, strength=170, up=False, power=1.5, color=INK):
    """Darkens a band so text reads: strongest at the top (or the bottom with `up`)."""
    key = (height, strength, up, power, color)
    if key not in _shades:
        g = Image.new("L", (1, height))
        for y in range(height):
            k = (y / height) if up else (1 - y / height)
            g.putpixel((0, y), int(strength * k ** power))
        im = Image.new("RGBA", (W, height), color + (255,)); im.putalpha(g.resize((W, height)))
        _shades[key] = im
    frame.alpha_composite(_shades[key], (0, y0))

def tint(frame, color, alpha):
    if alpha > 0: frame.alpha_composite(Image.new("RGBA", frame.size, tuple(color) + (int(alpha),)))

_vig = {}
def vignette(frame, strength=140):
    if strength not in _vig:
        y, x = np.mgrid[0:H // 8, 0:W // 8]
        d = np.sqrt(((x - W / 16) / (W / 16)) ** 2 + ((y - H / 16) / (H / 16)) ** 2) / 1.414
        a = (np.clip((d - 0.35) / 0.65, 0, 1) ** 1.6 * strength).astype(np.uint8)
        im = Image.new("RGBA", (W, H), (0, 0, 0, 255)); im.putalpha(Image.fromarray(a).resize((W, H), Image.BILINEAR))
        _vig[strength] = im
    frame.alpha_composite(_vig[strength])

def rounded(img, radius):
    m = Image.new("L", img.size, 0)
    ImageDraw.Draw(m).rounded_rectangle((0, 0, img.width - 1, img.height - 1), radius=radius, fill=255)
    out = img.convert("RGBA"); out.putalpha(m)
    return out

def bubble(text, size=62, bg=CREAM, fg=INK, tail="left", maxw=640, who=None, who_fg=None):
    """A speech bubble with a tail at the bottom left or right, and optionally who is talking."""
    f = font(size)
    words = text.split(" "); lines = [""]
    for w_ in words:
        trial = (lines[-1] + " " + w_).strip()
        if f.getbbox(trial)[2] > maxw - int(size * 0.9) and lines[-1]: lines.append(w_)
        else: lines[-1] = trial
    tw = max(f.getbbox(l)[2] for l in lines)
    px, py = int(size * 0.45), int(size * 0.28)
    lh = int(size * 1.0)
    wh = int(size * 0.62) if who else 0
    w = tw + px * 2; h = lh * len(lines) + py * 2 + wh
    tail_h = int(size * 0.42)
    img = Image.new("RGBA", (w + 16, h + tail_h + 20))
    d = ImageDraw.Draw(img)
    r = int(size * 0.42)
    for off, col in ((8, INK + (140,)), (0, bg + (255,))):
        d.rounded_rectangle((8, 4 + off, w + 8, h + 4 + off), radius=r, fill=col)
        tx = 8 + int(size * 0.7) if tail == "left" else w + 8 - int(size * 0.7)
        sgn = -1 if tail == "left" else 1
        d.polygon([(tx - int(size * 0.3), h + off), (tx + int(size * 0.3), h + off), (tx + sgn * int(size * 0.35), h + tail_h + off)], fill=col)
    y = 4 + py
    if who:
        d.text((8 + px, y - int(size * 0.08)), who, font=font(int(size * 0.5)), fill=who_fg or (120, 110, 95))
        y += wh
    for i, l in enumerate(lines):
        d.text((8 + px, y + i * lh - int(size * 0.12)), l, font=f, fill=fg)
    return img

def sticker(text, size=110, bg=CREAM, fg=INK, rot=-4, maxw=760, border=AMBER):
    """A label slapped on at an angle, for the punchlines."""
    lines = text.split("\n")
    f = font(size)
    while max(f.getbbox(l)[2] for l in lines) > maxw - int(size * 0.9) and size > 40:
        size = int(size * 0.94); f = font(size)
    tw = max(f.getbbox(l)[2] for l in lines)
    px, py = int(size * 0.42), int(size * 0.22)
    lh = int(size * 0.98)
    w, h = tw + px * 2, lh * len(lines) + py * 2
    img = Image.new("RGBA", (w + 40, h + 40))
    d = ImageDraw.Draw(img)
    d.rectangle((20 + 10, 20 + 12, w + 20 + 10, h + 20 + 12), fill=INK + (150,))
    d.rectangle((20, 20, w + 20, h + 20), fill=bg)
    if border: d.rectangle((20, 20, w + 20, h + 20), outline=border, width=max(4, size // 14))
    for i, l in enumerate(lines):
        lw = f.getbbox(l)[2]
        d.text((20 + (w - lw) // 2, 20 + py + i * lh - int(size * 0.12)), l, font=f, fill=fg)
    return img.rotate(rot, expand=True, resample=Image.BICUBIC) if rot else img

def spaced(text, size, fill=CREAM, gap=0.22, stroke=0, shadow=True):
    """Letter-spaced capitals, for the quiet titles."""
    f = font(size)
    widths = [f.getbbox(ch)[2] if ch != " " else int(size * 0.3) for ch in text]
    g = int(size * gap)
    w = sum(widths) + g * (len(text) - 1)
    pad = int(size * 0.4)
    img = Image.new("RGBA", (w + pad * 2, int(size * 1.3) + pad * 2))
    d = ImageDraw.Draw(img); x = pad
    for ch, cw in zip(text, widths):
        d.text((x, pad), ch, font=f, fill=fill, stroke_width=stroke, stroke_fill=INK); x += cw + g
    if shadow:
        a = img.split()[3].filter(ImageFilter.GaussianBlur(size * 0.14))
        sh = Image.new("RGBA", img.size, INK + (0,)); sh.putalpha(a.point(lambda v: int(v * 0.9)))
        out = Image.new("RGBA", img.size); out.alpha_composite(sh); out.alpha_composite(img); img = out
    return img

_clock_cache = {}
def clock(seconds, size=120, fill=CREAM, bg=None):
    """A stage clock, 1:23.4, with every digit in its own cell so it does not jitter."""
    text = f"{int(seconds // 60)}:{seconds % 60:04.1f}"
    key = (text, size, fill, bg)
    if key in _clock_cache: return _clock_cache[key]
    f = font(size)
    cell = max(f.getbbox(ch)[2] for ch in "0123456789")
    widths = [cell if ch.isdigit() else int(cell * 0.5) for ch in text]
    pad = int(size * 0.3)
    img = Image.new("RGBA", (sum(widths) + pad * 2, int(size * 1.2) + pad))
    d = ImageDraw.Draw(img)
    if bg: d.rounded_rectangle((0, 0, img.width - 1, img.height - 1), radius=int(size * 0.2), fill=bg)
    x = pad
    for ch, cw in zip(text, widths):
        gw = f.getbbox(ch)[2]
        d.text((x + (cw - gw) // 2, pad // 2), ch, font=f, fill=fill, stroke_width=0 if bg else 3, stroke_fill=INK); x += cw
    if len(_clock_cache) > 400: _clock_cache.clear()
    _clock_cache[key] = img
    return img

def phone(screen, width, bezel=18, radius=46):
    """A phone held sideways with `screen` on it."""
    sw = width - bezel * 2
    sh = int(sw * screen.height / screen.width)
    body = Image.new("RGBA", (width + 24, sh + bezel * 2 + 24))
    d = ImageDraw.Draw(body)
    d.rounded_rectangle((12, 20, width + 12, sh + bezel * 2 + 20), radius=radius, fill=(0, 0, 0, 70))
    d.rounded_rectangle((6, 6, width + 6, sh + bezel * 2 + 6), radius=radius, fill=(8, 10, 13, 255), outline=(60, 66, 74, 255), width=3)
    scr = rounded(screen.resize((sw, sh), Image.LANCZOS), radius - bezel + 4)
    body.alpha_composite(scr, (6 + bezel, 6 + bezel))
    return body

def pop(frame, layer, cx, cy, k, hold=1.2, inn=0.22, out=0.18, anchor="center", rise=0):
    """Pops a caption in at k = 0 and fades it after `hold` seconds."""
    if k < 0 or k > hold + out: return
    s = ease_back(k / inn)
    a = min(1.0, s * 1.5) * (1 - ease_out((k - hold) / out))
    if anchor == "left": cx = cx + layer.width * (1 - s) / 2
    place(frame, layer, cx, cy + rise * (1 - ease_out(k / inn)), scale=s, alpha=a, anchor=anchor)

def fade(frame, layer, cx, cy, k, hold=1.2, inn=0.3, out=0.3, dy=0, anchor="center"):
    if k < 0 or k > hold + out: return
    a = ease_out(k / inn) * (1 - ease_out((k - hold) / out))
    place(frame, layer, cx, cy + dy * (1 - ease_out(k / inn)), alpha=a, anchor=anchor)

def brand_card(lt, logo, line, bg, free="Google Play'de ücretsiz", dark=True, pulse_bpm=100):
    """The closing card: the logo, one line for this video, and where to get the game."""
    frame = bg.copy()
    s = ease_back((lt - 0.05) / 0.4)
    place(frame, logo, W // 2, 690, scale=(0.82 + 0.18 * s) * (1 + 0.025 * lt), alpha=min(1, s))
    a = ease_out((lt - 0.4) / 0.25)
    place(frame, text_layer([(x, CREAM if dark else INK) for x in line.split("\n")], 92, stroke=0, shadow=dark, maxw=700), W // 2, 1030 + 20 * (1 - a), alpha=a)
    b = ease_back((lt - 0.75) / 0.3)
    pulse = 1 + 0.025 * math.sin(max(0.0, lt - 1.0) * 2 * math.pi * pulse_bpm / 60 / 2)
    place(frame, pill(free, 74, maxw=660), W // 2, 1235, scale=b * pulse, alpha=min(1, b))
    return frame

def blurred_bg(img, darkness=205, blur=7):
    bg = cover_fit(img, W // 4, H // 4).filter(ImageFilter.GaussianBlur(blur)).resize((W, H), Image.BILINEAR).convert("RGBA")
    bg.alpha_composite(Image.new("RGBA", (W, H), INK + (darkness,)))
    return bg

# --------------------------------------------------------------------------- sound
rng = np.random.default_rng(11)
add, env, bandish, load_wav = K.add, K.env, K.bandish, K.load_wav

def mtof(m): return 440.0 * 2 ** ((m - 69) / 12)

_tones = {}
def tone(midi, dur, kind):
    """One note. Kinds: pluck, marimba, bell, saw, square, sub, pad, organ."""
    key = (round(midi, 3), round(dur, 3), kind)
    if key in _tones: return _tones[key]
    f = mtof(midi); n = int(dur * SR); t = np.arange(n) / SR
    if kind == "pluck":
        x = sum(np.sin(2 * np.pi * f * k * t) / k * np.exp(-t * (2.5 + 1.8 * k) / max(dur, 0.2) * 1.3) for k in range(1, 8) if f * k < 9000)
        x *= np.minimum(1, t / 0.002) * 0.5
    elif kind == "marimba":
        x = (np.sin(2 * np.pi * f * t) + 0.45 * np.sin(2 * np.pi * f * 4 * t) * np.exp(-t / 0.03) + 0.2 * np.sin(2 * np.pi * f * 10 * t) * np.exp(-t / 0.01))
        x *= np.minimum(1, t / 0.002) * np.exp(-t / 0.22) * 0.6
    elif kind == "bell":
        x = np.sin(2 * np.pi * f * t + 1.8 * np.exp(-t / 0.4) * np.sin(2 * np.pi * f * 3.51 * t)) * np.minimum(1, t / 0.003) * np.exp(-t / (dur * 0.35)) * 0.5
    elif kind == "saw":
        x = sum(np.sin(2 * np.pi * f * k * t) / k for k in range(1, 14) if f * k < 2600)
        x *= np.minimum(1, t / 0.004) * np.minimum(1, (dur - t) / 0.02).clip(0) * (0.55 + 0.45 * np.exp(-t / 0.12)) * 0.4
    elif kind == "square":
        x = sum(np.sin(2 * np.pi * f * k * t) / k for k in range(1, 12, 2) if f * k < 1800)
        x *= np.minimum(1, t / 0.012) * np.minimum(1, (dur - t) / 0.03).clip(0) * 0.45
    elif kind == "sub":
        x = np.sin(2 * np.pi * f * t) * np.minimum(1, t / 0.01) * np.minimum(1, (dur - t) / 0.05).clip(0) * 0.7
    elif kind == "pad":
        x = sum(np.sin(2 * np.pi * f * k * (1 + dt) * t + ph) / k for k in range(1, 7) for dt, ph in ((-0.004, 0.0), (0.0, 1.3), (0.005, 2.1)) if f * k < 3000)
        a = min(0.8, dur * 0.3)
        x *= np.minimum(1, t / a) * np.minimum(1, (dur - t) / a).clip(0) * 0.12
    elif kind == "organ":
        x = (np.sin(2 * np.pi * f * t) + 0.5 * np.sin(2 * np.pi * 2 * f * t) + 0.25 * np.sin(2 * np.pi * 3 * f * t))
        x *= np.minimum(1, t / 0.008) * np.minimum(1, (dur - t) / 0.03).clip(0) * 0.3
    else: raise ValueError(kind)
    x = x.astype(np.float32)
    if len(_tones) < 4000: _tones[key] = x
    return x

def play(buf, t0, bpm, notes, kind, gain=1.0, octave=0, swing=0.0):
    """notes: (beat, midi or tuple of midis, beats long[, gain])."""
    beat = 60 / bpm
    for ev in notes:
        b, m, d = ev[0], ev[1], ev[2]
        g = ev[3] if len(ev) > 3 else 1.0
        if swing and abs((b * 2) % 2 - 1) < 1e-6: b += swing
        for mm in (m if isinstance(m, tuple) else (m,)):
            add(buf, tone(mm + 12 * octave, d * beat, kind), t0 + b * beat, gain * g)

def kick(f0=45, drop=110, decay=0.12, gain=0.9):
    n = int(0.35 * SR); t = np.arange(n) / SR; f = f0 + drop * np.exp(-t / 0.035)
    return np.sin(2 * np.pi * np.cumsum(f) / SR) * env(n, 0.002, decay) * gain
def snare():
    n = int(0.22 * SR); t = np.arange(n) / SR
    return (bandish(rng.standard_normal(n), 1200, 8000) * env(n, 0.001, 0.06) * 0.45 + np.sin(2 * np.pi * 190 * t) * env(n, 0.001, 0.04) * 0.4)
def hat(decay=0.015, gain=0.25):
    n = int(0.08 * SR); return bandish(rng.standard_normal(n), 7000, 16000) * env(n, 0.0005, decay) * gain
def shaker():
    n = int(0.09 * SR); return bandish(rng.standard_normal(n), 4000, 11000) * env(n, 0.02, 0.025) * 0.2
def rim():
    n = int(0.05 * SR); t = np.arange(n) / SR
    return (np.sin(2 * np.pi * 1700 * t) + 0.6 * np.sin(2 * np.pi * 2450 * t)) * env(n, 0.0005, 0.008) * 0.3
def tick(f=2400, gain=0.25):
    n = int(0.03 * SR); t = np.arange(n) / SR
    return np.sin(2 * np.pi * f * t) * env(n, 0.0003, 0.004) * gain
def woodblock(f=880):
    n = int(0.12 * SR); t = np.arange(n) / SR
    return (np.sin(2 * np.pi * f * t) + 0.5 * np.sin(2 * np.pi * f * 2.7 * t)) * env(n, 0.0005, 0.02) * 0.5
def bonk():
    """A cartoon knock on the head: a hollow block that drops in pitch."""
    n = int(0.28 * SR); t = np.arange(n) / SR
    f = 330 + 420 * np.exp(-t / 0.025)
    return (np.sin(2 * np.pi * np.cumsum(f) / SR) + 0.4 * np.sin(2 * np.pi * np.cumsum(f * 2.4) / SR) * np.exp(-t / 0.03)) * env(n, 0.001, 0.07) * 0.8
def scratch(dur=0.42):
    """A record dragged back under the needle: a tone and hiss whose pitch lurches down and up."""
    n = int(dur * SR); t = np.arange(n) / SR
    speed = np.exp(-t / 0.09) * 1.6 - 0.9 * np.exp(-((t - 0.24) / 0.06) ** 2) + 0.15
    ph = np.cumsum(np.abs(speed) * 700) / SR * 2 * np.pi
    x = np.sign(np.sin(ph)) * 0.25 + np.sin(ph * 2.01) * 0.3
    hiss = bandish(rng.standard_normal(n), 1500, 7000) * np.abs(speed) * 0.5
    return (x + hiss) * np.minimum(1, t / 0.004) * np.minimum(1, (dur - t) / 0.05) * 0.6
def slide(f0=1300, f1=280, dur=0.55, vib=0.0):
    n = int(dur * SR); t = np.arange(n) / SR
    f = f0 * (f1 / f0) ** (t / dur) * (1 + vib * np.sin(2 * np.pi * 7 * t))
    ph = 2 * np.pi * np.cumsum(f) / SR
    return (np.sin(ph) + 0.15 * np.sin(2 * ph)) * np.minimum(1, t / 0.02) * np.minimum(1, (dur - t) / 0.06) * 0.35
def wah(midi, dur):
    """One note of a muted trombone: a low square with a closing filter and a wobble."""
    n = int(dur * SR); t = np.arange(n) / SR
    f = mtof(midi) * (1 + 0.012 * np.sin(2 * np.pi * 5.5 * t) * np.minimum(1, t / 0.2))
    ph = 2 * np.pi * np.cumsum(f) / SR
    x = sum(np.sin(k * ph) / k * np.exp(-t * k * 0.9) for k in range(1, 9))
    return x * np.minimum(1, t / 0.03) * np.minimum(1, (dur - t) / 0.08).clip(0) * 0.42
def ding(midi=88, dur=1.2): return tone(midi, dur, "bell") * 0.8
def heartbeat():
    out = np.zeros(int(0.5 * SR)); k = kick(38, 40, 0.09, 0.9)
    add(out, k, 0.0); add(out, k, 0.17, 0.7)
    return out
def boom(): return K.boom()
def whoosh(dur=0.45, rev=True): return K.whoosh(dur, rev)
def riser(dur): return K.riser(dur)
def crash_noise(dur=1.2):
    n = int(dur * SR); return bandish(rng.standard_normal(n), 3000, 12000) * env(n, 0.002, dur * 0.3) * 0.3

def reverb(x, seconds=2.2, wet=0.35, lo=200, hi=5000):
    n = int(seconds * SR)
    ir = bandish(np.random.default_rng(3).standard_normal(n), lo, hi) * np.exp(-np.arange(n) / SR / (seconds * 0.28))
    ir /= np.sqrt(np.sum(ir ** 2)) + 1e-9
    m = len(x) + n - 1
    size = 1 << (m - 1).bit_length()
    y = np.fft.irfft(np.fft.rfft(x, size) * np.fft.rfft(ir, size), size)[: len(x)]
    return x + y * wet

def lowpass(x, hz): return bandish(x, 0, hz)

def mix(video, clips, music, sfx, path, car_gain=0.9, music_gain=0.6, sfx_gain=0.8, duck=0.3, card_at=None, drive=1.15):
    """The car from the game's own synth for every stretch of footage, the music under it and the
    effects on top; a soft limiter; mono 44.1 kHz WAV."""
    total = video.total
    n = int(total * SR) + SR
    car = np.zeros(n, np.float32)
    for (clip, src, at, dur, gain, fd, tail) in video.cars:
        w = load_wav(f"{clips}/{clip}.wav")
        a = int(src * SR); piece = w[a:a + int((dur + tail) * SR)].copy()
        if len(piece) < 200: continue
        f = min(int(fd * SR), len(piece) // 2); piece[:f] *= np.linspace(0, 1, f)
        fo = max(f, min(int(tail * SR), len(piece) // 2)); piece[-fo:] *= np.linspace(1, 0, fo)
        add(car, piece, at, gain)
    def fit(x):
        y = np.zeros(n, np.float32); y[: min(n, len(x))] = x[: min(n, len(x))]; return y
    music, sfx = fit(music), fit(sfx)
    if card_at is not None:
        e0 = int(card_at * SR); fl = int(0.5 * SR)
        g = np.ones(n, np.float32); g[e0:e0 + fl] = np.linspace(1, 0, fl); g[e0 + fl:] = 0
        car *= g
    cenv = np.convolve(np.abs(car), np.ones(2048) / 2048, mode="same")
    d = 1 - duck * np.clip(cenv / (cenv.max() + 1e-9), 0, 1)
    out = car * car_gain + music * music_gain * d + sfx * sfx_gain
    out = out[: int(total * SR)]
    def db(x): return 20 * np.log10(np.sqrt(np.mean(x[: int(total * SR)] ** 2)) + 1e-9)
    print(f"  {video.name}: car {db(car * car_gain):.1f} dB, music {db(music * music_gain * d):.1f} dB, effects {db(sfx * sfx_gain):.1f} dB")
    tail = int(0.35 * SR); out[-tail:] *= np.linspace(1, 0, tail)
    out = np.tanh(out * drive) / np.tanh(drive)
    out *= 0.89 / (np.abs(out).max() + 1e-9)
    with wave.open(path, "wb") as w_:
        w_.setnchannels(1); w_.setsampwidth(2); w_.setframerate(SR); w_.writeframes((out * 32767).astype(np.int16).tobytes())

def mux(silent, wav, out):
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", silent, "-i", wav, "-c:v", "copy", "-c:a", "aac", "-b:a", "160k",
                    "-ac", "2", "-ar", "44100", "-shortest", "-movflags", "+faststart", out], check=True)
