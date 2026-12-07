"""Writes the Left Six brand resources: launcher foreground + monochrome, menu lockup, and SVG
previews of each. The mark: a leaning 6 whose stroke is a road. Its far end is on the horizon at
top right; it sweeps left and down, the centre line coming toward you, and you are at the bottom."""
import numpy as np, cairosvg
from geo import *
from candidates import text_d

INK, AMBER, CREAM = "#12161B", "#F5A800", "#F3EBDD"
LEAN = 0.16
JOIN = -140
RES = "/home/user/RightRightRight/app/src/main/res"


def lean(P, base):
    P = np.array(P, float).copy(); P[:, 0] += LEAN * (base - P[:, 1]); return P


def six(cx, cy, r, W, tail_end, c1, join=JOIN):
    """One stroke: the road comes off the horizon (narrow), meets the bowl tangentially at its
    upper left, and runs once round it, closing over where it joined."""
    j = np.radians(join)
    p3 = np.array([cx + r * np.cos(j), cy + r * np.sin(j)])
    direction = np.array([np.sin(j), -np.cos(j)])
    tail = bez(tail_end, c1, p3 - direction * r * 0.9, p3, 90)
    bowl = arc(cx, cy, r, join, join - 372, 260)
    line = chain(tail, bowl)
    n = 480
    pts, total = resample(line, n)
    lt = resample(tail, 10)[1]
    s = np.linspace(0, total, n)
    w = W * 0.2 + W * 0.8 * np.minimum(s / lt, 1) ** 0.75
    nm = normals(pts)
    ink = [np.concatenate([pts + nm * w[:, None] / 2, (pts - nm * w[:, None] / 2)[::-1]])]
    # the centre line comes down the road and round to the bottom of the bowl, where you are
    path = chain(tail, arc(cx, cy, r, join, -268, 60))
    dash = dashes(path, W * 0.06, W * 0.2, W * 0.52, W * 0.34, start=W * 0.35, ease=lambda u: u ** 0.9)
    # Where the bowl closes over the road a dash would vanish in the one-colour icon: leave it out.
    cover = arc(cx, cy, r, join - 360, join - 372, 30)
    def clear(p):
        dd = np.hypot(p[:, None, 0] - cover[None, :, 0], p[:, None, 1] - cover[None, :, 1])
        return dd.min() > 0.6
    return ink, [p for p in dash if clear(p)]


def icon_mark():
    """In the 108 dp adaptive canvas, centred in the 66 dp safe circle."""
    H = 50.0
    W = H * 0.2; r = H * 0.25
    base = 100.0
    cy = base - r - W / 2; cx = 50
    tail_end = (cx + 1.35 * r, base - H); c1 = (cx + 0.05 * r, tail_end[1])
    ink, dash = six(cx, cy, r, W, tail_end, c1)
    ink = [lean(p, base) for p in ink]; dash = [lean(p, base) for p in dash]
    allp = np.concatenate(ink)
    lo, hi = allp.min(0), allp.max(0)
    off = np.array([54, 54]) - (lo + hi) / 2 + [-0.5, 0]  # optical: the bowl is heavier
    return [p + off for p in ink], [p + off for p in dash]


def lockup(C=23.0, ox=0.0, oy=0.0):
    base = 80.0
    lead = C * 1.2
    H = C + lead
    W = H * 0.2; r = (H - W) / 2 * 0.7
    cy = base - r - W / 2; cx = r + W / 2 + 1
    tail_end = (cx + 1.2 * r, base - H - 0.5); c1 = (cx + 0.05 * r, tail_end[1])
    ink, dash = six(cx, cy, r, W, tail_end, c1)
    tx = cx + r + W / 2 + C * 0.2
    t1, e1 = text_d("LEFT", tx - ox, base - lead - oy, C, skew=LEAN, track=C * 0.03)
    t2, e2 = text_d("SIX", tx - ox, base - oy, C, skew=LEAN, track=C * 0.03)
    e1 += ox; e2 += ox
    ink = [lean(p, base) for p in ink]; dash = [lean(p, base) for p in dash]
    allp = np.concatenate(ink)
    x0 = min(allp[:, 0].min(), 0) - 0.5
    y0 = min(allp[:, 1].min(), base - H) - 0.5
    x1 = max(allp[:, 0].max(), e1, e2) + 1
    y1 = base + 0.8
    return ink, dash, glyphs(t1) + glyphs(t2), (x0, y0, x1, y1)


def glyphs(dstr):
    """One path per letter (fontTools starts each with M), numbers to 0.01 dp."""
    import re
    dstr = re.sub(r"-?\d+\.\d+", lambda m: ("%.2f" % float(m.group())).rstrip("0").rstrip("."), dstr)
    return [p.strip() for p in re.split(r"(?=M)", dstr) if p.strip()]


def shift_d(dstr, dx, dy):
    """Move absolute path data (from fontTools: M/L/Q/C/Z only, absolute) by dx, dy."""
    import re
    toks = re.findall(r"[MLQCZ]|-?\d*\.?\d+(?:e-?\d+)?", dstr)
    out, i, cmd = [], 0, None
    nums = []
    for t in toks:
        if t in "MLQCZ":
            out.append(t); continue
        nums.append(float(t))
        out.append(None)
    # rebuild alternating x,y
    res, k = [], 0
    for t in out:
        if t is not None:
            res.append(t); continue
        v = nums[k]; v = v + (dx if k % 2 == 0 else dy); k += 1
        res.append(("%.2f" % v).rstrip("0").rstrip("."))
    s = ""
    for t in res:
        s += (t if t in "MLQCZ" else (" " + t if s and s[-1] not in "MLQCZ" else t))
    return s


def vector(w, h, vw, vh, paths, comment):
    body = "\n".join(
        f'    <path\n        android:fillColor="{c}"\n        android:pathData="{pd}" />' for c, pd in paths)
    return f'''<?xml version="1.0" encoding="utf-8"?>
<!-- {comment} -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="{w}dp"
    android:height="{h}dp"
    android:viewportWidth="{vw}"
    android:viewportHeight="{vh}">
{body}
</vector>
'''


def svg(vw, vh, paths, bg=None, px=None, vb=None):
    vb = vb or f"0 0 {vw} {vh}"
    px = px or vw
    rect = f'<rect x="-500" y="-500" width="2000" height="2000" fill="{bg}"/>' if bg else ""
    body = "".join(f'<path d="{pd}" fill="{c}"/>' for c, pd in paths)
    return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{vb}" width="{px}" height="{px * vh / vw:.0f}">{rect}{body}</svg>'


if __name__ == "__main__":
    ink, dash = icon_mark()
    ink_d = " ".join(d(p) for p in ink)
    dash_d = " ".join(d(p) for p in dash)
    holes_d = " ".join(d(p[::-1]) for p in dash)
    fg = [(INK, ink_d), (AMBER, dash_d)]
    mono = [("#FFFFFF", ink_d + " " + holes_d)]
    open(f"{RES}/drawable/ic_launcher_foreground.xml", "w").write(vector(108, 108, 108, 108, fg,
        "Left Six: a 6 whose stroke is a road, bending left from the horizon down to you."))
    open(f"{RES}/drawable/ic_launcher_monochrome.xml", "w").write(vector(108, 108, 108, 108, mono,
        "Left Six, one colour (Android 13 themed icons): the centre line is cut out of the 6."))
    open("icon_fg.svg", "w").write(svg(108, 108, fg, bg=AMBER, px=432))
    open("icon_mono.svg", "w").write(svg(108, 108, [(INK, mono[0][1])], bg=None, px=432))

    ink, dash, text, (x0, y0, x1, y1) = lockup()
    w, h = x1 - x0, y1 - y0
    ink_d = " ".join(d(p - [x0, y0]) for p in ink)
    dash_d = " ".join(d(p - [x0, y0]) for p in dash)
    text_dd = lockup(ox=x0, oy=y0)[2]
    lk = [(AMBER, ink_d), (INK, dash_d)] + [(CREAM, g) for g in text_dd]
    W, Hh = round(w, 1), round(h, 1)
    open(f"{RES}/drawable/logo_lockup.xml", "w").write(vector(W, Hh, W, Hh, lk,
        "The menu's Left Six lockup: the road 6 beside LEFT over SIX, leaning as one."))
    open("lockup.svg", "w").write(svg(W, Hh, lk, px=W * 4))
    for n in ("icon_fg", "icon_mono", "lockup"):
        cairosvg.svg2png(url=f"{n}.svg", write_to=f"{n}.png")
    print("lockup dp", W, Hh)
