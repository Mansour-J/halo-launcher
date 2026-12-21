"""Builds Halo's demo: eight made-up titles with artwork drawn here, no real films or posters.

    python tools/build_demo.py

It writes docs/demo/ (deck.json and the pictures, which `feed/halo_feed.py --demo` serves to a TV) and
docs/index.html (the web demo, from site/template.html). Needs Pillow: pip install pillow.
"""
import colorsys
import json
import math
import pathlib
import random
import shutil

from PIL import Image, ImageChops, ImageDraw, ImageFilter, ImageFont

ROOT = pathlib.Path(__file__).resolve().parent.parent
DOCS = ROOT / "docs"
DEMO = DOCS / "demo"
FONTS = ROOT / "app" / "src" / "main" / "assets" / "fonts"
POSTER = (480, 720)
ART = (640, 360)

TITLES = [
    dict(id="9001", title="Low Orbit", year=2024, genres=["Science Fiction", "Drama"], rating="PG-13", minutes=126,
         watched=.37, motif="orbit", sky=("#02040c", "#13234a"), glow="#ff8a3d", tagline="SIXTEEN SUNRISES A DAY",
         summary="A maintenance engineer on a failing space station has ninety minutes of daylight per orbit to fix what "
                 "the last crew left behind, and one radio channel back to the daughter she hasn't spoken to in years."),
    dict(id="9002", title="The Glass Orchard", season=2, episode=4, episodeTitle="Frost Line", genres=["Drama", "Mystery"],
         rating="TV-14", minutes=52, watched=.62, motif="glasshouse", sky=("#03100c", "#1d4a3a"), glow="#9dffcf",
         tagline="A SERIES", summary="An early frost threatens the whole crop, and Ines finally opens the greenhouse "
                                     "ledgers her father kept locked away for thirty years."),
    dict(id="9003", title="The Salt Road", year=2021, genres=["Adventure", "Drama"], rating="PG-13", minutes=118,
         watched=.12, motif="road", sky=("#f3c98b", "#e9e4da"), glow="#ff9b4a", tagline="SOME ROADS ONLY GO ONE WAY",
         summary="Two estranged brothers drive their late mother's truck across the salt flats to scatter her ashes "
                 "where she was born, with a stowaway neither of them expected."),
    dict(id="9004", title="Paper Lanterns", year=2019, genres=["Animation", "Family"], rating="PG", minutes=94,
         watched=.71, motif="lanterns", sky=("#0b0620", "#3a1d5c"), glow="#ffc069", tagline="MAKE A WISH. FOLLOW IT.",
         summary="On the night of the lantern festival, a shy girl follows the one lantern that refuses to rise, and "
                 "finds the town's lost wishes waiting where the river ends."),
    dict(id="9005", title="Northbound", season=1, episode=7, episodeTitle="Whiteout", genres=["Thriller", "Crime"],
         rating="TV-MA", minutes=48, watched=.28, motif="snow", sky=("#0a1420", "#5d7f9c"), glow="#cfe9ff",
         tagline="A SERIES", summary="A storm closes the only road out of Kessler Bay, leaving the investigation, and "
                                     "the suspect, snowed in at the same motel."),
    dict(id="9006", title="Signal Fires", year=2023, genres=["Thriller", "Science Fiction"], rating="R", minutes=112,
         watched=.55, motif="lighthouse", sky=("#12030a", "#5a0f2e"), glow="#ff4d5e", tagline="THE COAST WENT QUIET",
         summary="When every phone on the coast goes silent at once, a lighthouse keeper with an old radio becomes the "
                 "only voice anyone can hear."),
    dict(id="9007", title="Tidewater", year=2018, genres=["Drama", "Romance"], rating="PG-13", minutes=109,
         watched=.08, motif="waves", sky=("#061c26", "#1f6b7a"), glow="#ffd27a", tagline="EVERYTHING COMES BACK",
         summary="A marine biologist returns to the island where she grew up to count the last of the tidal turtles, "
                 "and finds the boy she left behind running the ferry."),
    dict(id="9008", title="Kite Season", season=3, episode=1, episodeTitle="Updraft", genres=["Comedy", "Family"],
         rating="TV-PG", minutes=24, watched=.45, motif="kites", sky=("#3aa0e8", "#bfe6ff"), glow="#ffe066",
         tagline="A SERIES", summary="The Okafor family's kite shop has one summer to win the beach back from the "
                                     "jet-ski rental that opened next door."),
]

# The dock in the web demo. The icons are simple stand-ins drawn here, not the apps' own logos.
APPS = [
    ("YouTube", (255, 48, 48), '<path d="M17 11.5 37 24 17 36.5Z" fill="#ff3030" stroke="#ff3030" stroke-width="4" '
                               'stroke-linejoin="round"/>'),
    ("Plex", (235, 175, 0), '<g fill="#ebaf00"><rect x="9" y="10" width="7" height="28" rx="2"/><rect x="19" y="10" '
                            'width="7" height="28" rx="2"/><rect x="29" y="12" width="7" height="27" rx="2" '
                            'transform="rotate(-16 32 25)"/></g>'),
    ("SmartTube", (230, 52, 46), '<g fill="none" stroke="#e6342e" stroke-width="4" stroke-linejoin="round">'
                                 '<rect x="7" y="13" width="34" height="23" rx="5"/><path d="M18 5l6 7 6-7"/></g>'),
    ("SeerrTV", (124, 77, 255), '<g fill="none" stroke="#9a7bff" stroke-width="4"><circle cx="21" cy="21" r="12"/>'
                                '<path d="M30 30l10 10" stroke-linecap="round"/></g>'),
]


def rgb(h):
    h = h.lstrip("#")
    return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4))


def mix(a, b, t):
    return tuple(round(a[i] + (b[i] - a[i]) * t) for i in range(3))


def font(name, size, weight):
    f = ImageFont.truetype(str(FONTS / f"{name}.ttf"), size)
    f.set_variation_by_axes([weight])
    return f


def gradient(w, h, top, bottom):
    im = Image.new("RGB", (w, h))
    d = ImageDraw.Draw(im)
    for y in range(h):
        d.line([(0, y), (w, y)], fill=mix(top, bottom, y / (h - 1)))
    return im


def glow_layer(w, h, shapes, radius):
    """Bright shapes, blurred: light that spills."""
    layer = Image.new("RGB", (w, h))
    d = ImageDraw.Draw(layer)
    for kind, box, colour in shapes:
        getattr(d, kind)(box, fill=colour)
    return layer.filter(ImageFilter.GaussianBlur(radius))


def add(base, layer):
    return ImageChops.add(base, layer)


def stars(d, w, h, rng, n, top=1.0, colour=(235, 242, 255)):
    for _ in range(n):
        x, y = rng.random() * w, rng.random() ** 1.6 * h * top
        r = rng.choice((.6, .8, 1.1, 1.6)) * w / 480
        a = rng.uniform(.35, 1)
        d.ellipse((x - r, y - r, x + r, y + r), fill=tuple(round(c * a) for c in colour))


# Each motif draws a whole picture into w x h; the poster and the wide backdrop use the same one.
def orbit(t, w, h, rng):
    im = gradient(w, h, rgb(t["sky"][0]), rgb(t["sky"][1]))
    d = ImageDraw.Draw(im)
    stars(d, w, h, rng, int(w * h / 1400), .75)
    cx, cy, r = w * .5, h + w * .62, w * 1.05
    im = add(im, glow_layer(w, h, [("ellipse", (cx - r - 30, cy - r - 30, cx + r + 30, cy + r + 30), rgb(t["glow"]))], w * .05))
    d = ImageDraw.Draw(im)
    d.ellipse((cx - r, cy - r, cx + r, cy + r), fill=(10, 14, 26))
    d.arc((cx - r, cy - r, cx + r, cy + r), 200, 340, fill=mix(rgb(t["glow"]), (255, 255, 255), .4), width=max(2, w // 160))
    # the station: a body and two panels
    sx, sy, s = w * .64, h * .3, w / 480
    d.rectangle((sx - 34 * s, sy - 3 * s, sx + 34 * s, sy + 3 * s), fill=(200, 210, 230))
    for px in (-52, 30):
        d.rectangle((sx + px * s, sy - 16 * s, sx + (px + 22) * s, sy + 16 * s), fill=(60, 90, 150), outline=(150, 180, 230))
    d.ellipse((sx - 9 * s, sy - 9 * s, sx + 9 * s, sy + 9 * s), fill=(230, 236, 248))
    return im


def glasshouse(t, w, h, rng):
    im = gradient(w, h, rgb(t["sky"][0]), rgb(t["sky"][1]))
    im = add(im, glow_layer(w, h, [("ellipse", (w * .2, h * .35, w * .8, h * .95), (40, 120, 90))], w * .12))
    d = ImageDraw.Draw(im)
    line = mix(rgb(t["glow"]), (255, 255, 255), .2)
    base, top, left, right = h * .9, h * .38, w * .12, w * .88
    d.line((left, base, right, base), fill=line, width=max(2, w // 200))
    for i in range(9):
        x = left + (right - left) * i / 8
        d.line((x, base, x, top + (h * .12) * (1 - math.sin(math.pi * i / 8))), fill=line, width=max(1, w // 320))
    d.arc((left, top, right, top + h * .25), 180, 360, fill=line, width=max(2, w // 200))
    for y in range(int(top + h * .12), int(base), int(h * .07)):
        d.line((left, y, right, y), fill=mix(line, (0, 0, 0), .5), width=1)
    for _ in range(int(w * h / 3000)):  # frost
        x, y, r = rng.random() * w, rng.random() * h, rng.random() * 1.6 * w / 480
        d.ellipse((x - r, y - r, x + r, y + r), fill=(220, 255, 240))
    return im


def road(t, w, h, rng):
    horizon = h * .52
    im = gradient(w, h, rgb(t["sky"][0]), rgb(t["sky"][1]))
    d = ImageDraw.Draw(im)
    sun = w * .2 if w > h else w * .14
    im = add(im, glow_layer(w, h, [("ellipse", (w * .5 - sun, horizon - sun * 1.3, w * .5 + sun, horizon + sun * .7), (120, 60, 0))], w * .05))
    d = ImageDraw.Draw(im)
    d.ellipse((w * .5 - sun * .6, horizon - sun * 1.0, w * .5 + sun * .6, horizon + sun * .2), fill=(255, 236, 200))
    d.rectangle((0, horizon, w, h), fill=(236, 232, 224))
    for i in range(14):  # cracks in the salt
        y = horizon + (h - horizon) * (i / 14) ** 1.7
        d.line((0, y, w, y), fill=(214, 208, 198), width=1)
    d.polygon([(w * .5 - w * .01, horizon), (w * .5 + w * .01, horizon), (w * .78, h), (w * .22, h)], fill=(70, 64, 60))
    for i in range(8):
        a, b = (i / 8) ** 1.8, ((i + .5) / 8) ** 1.8
        y0, y1 = horizon + (h - horizon) * a, horizon + (h - horizon) * b
        d.polygon([(w * .5 - 1 - a * w * .012, y0), (w * .5 + 1 + a * w * .012, y0),
                   (w * .5 + 1 + b * w * .012, y1), (w * .5 - 1 - b * w * .012, y1)], fill=(250, 214, 120))
    return im


def lanterns(t, w, h, rng):
    im = gradient(w, h, rgb(t["sky"][0]), rgb(t["sky"][1]))
    d = ImageDraw.Draw(im)
    stars(d, w, h, rng, int(w * h / 2500), .6)
    warm = rgb(t["glow"])
    shapes, bodies = [], []
    for _ in range(26):
        x, y = rng.random() * w, h * (.08 + rng.random() ** 1.3 * .62)
        s = w / 480 * rng.uniform(7, 17) * (1.3 - y / h)
        shapes.append(("ellipse", (x - s * 2.2, y - s * 2.2, x + s * 2.2, y + s * 2.2), mix(warm, (0, 0, 0), .45)))
        bodies.append((x, y, s))
    im = add(im, glow_layer(w, h, shapes, w * .02))
    d = ImageDraw.Draw(im)
    for x, y, s in bodies:
        d.rounded_rectangle((x - s * .8, y - s, x + s * .8, y + s), radius=s * .4, fill=mix(warm, (255, 255, 255), .35))
    d.rectangle((0, h * .8, w, h), fill=(8, 5, 18))  # the river
    for x, y, s in bodies[:10]:
        ry = h * .8 + (h * .8 - y) * .2
        d.line((x, ry, x, min(h, ry + s * 3)), fill=mix(warm, (0, 0, 0), .55), width=max(1, int(s * .5)))
    return im


def snow(t, w, h, rng):
    im = gradient(w, h, rgb(t["sky"][0]), rgb(t["sky"][1]))
    d = ImageDraw.Draw(im)
    for layer, (shade, height) in enumerate(((60, .5), (40, .62), (22, .74))):
        pts, x = [(0, h)], 0
        while x <= w:
            pts.append((x, h * height + rng.uniform(-h * .06, h * .06)))
            x += w / rng.randint(5, 9)
        pts.append((w, h))
        d.polygon(pts, fill=(shade, shade + 14, shade + 30))
    cx, cy = w * .5, h * .84
    im = add(im, glow_layer(w, h, [("ellipse", (cx - w * .18, cy - h * .03, cx + w * .18, cy + h * .05), (120, 110, 60))], w * .04))
    d = ImageDraw.Draw(im)
    for dx in (-w * .035, w * .035):
        d.ellipse((cx + dx - w * .012, cy - w * .012, cx + dx + w * .012, cy + w * .012), fill=(255, 246, 210))
    for _ in range(int(w * h / 500)):
        x, y, l = rng.random() * w, rng.random() * h, rng.uniform(2, 9) * w / 480
        d.line((x, y, x - l * .5, y + l), fill=(230, 240, 255), width=1)
    return im


def lighthouse(t, w, h, rng):
    im = gradient(w, h, rgb(t["sky"][0]), rgb(t["sky"][1]))
    d = ImageDraw.Draw(im)
    stars(d, w, h, rng, int(w * h / 3000), .5)
    lx, top = w * (.32 if w > h else .38), h * .42
    beam = Image.new("RGB", (w, h))
    bd = ImageDraw.Draw(beam)
    bd.polygon([(lx, top), (w * 1.1, top - h * .18), (w * 1.1, top + h * .1)], fill=mix(rgb(t["glow"]), (0, 0, 0), .35))
    im = add(im, beam.filter(ImageFilter.GaussianBlur(w * .02)))
    im = add(im, glow_layer(w, h, [("ellipse", (lx - w * .06, top - w * .06, lx + w * .06, top + w * .06), rgb(t["glow"]))], w * .03))
    d = ImageDraw.Draw(im)
    s = w / 480 if w < h else h / 720 * 1.6
    d.polygon([(lx - 16 * s, top + 8 * s), (lx + 16 * s, top + 8 * s), (lx + 30 * s, h * .82), (lx - 30 * s, h * .82)], fill=(14, 6, 12))
    d.rectangle((lx - 12 * s, top - 14 * s, lx + 12 * s, top + 8 * s), fill=(255, 220, 200))
    d.polygon([(lx - 16 * s, top - 14 * s), (lx + 16 * s, top - 14 * s), (lx, top - 32 * s)], fill=(14, 6, 12))
    d.rectangle((0, h * .82, w, h), fill=(8, 3, 8))
    for i in range(6):
        y = h * (.84 + i * .025)
        d.line((w * rng.uniform(0, .3), y, w * rng.uniform(.5, 1), y), fill=(60, 14, 30), width=1)
    return im


def waves(t, w, h, rng):
    im = gradient(w, h, rgb(t["sky"][0]), rgb(t["sky"][1]))
    sun = (w * .5, h * .44)
    im = add(im, glow_layer(w, h, [("ellipse", (sun[0] - w * .2, sun[1] - w * .2, sun[0] + w * .2, sun[1] + w * .2), (110, 80, 20))], w * .06))
    d = ImageDraw.Draw(im)
    d.ellipse((sun[0] - w * .09, sun[1] - w * .09, sun[0] + w * .09, sun[1] + w * .09), fill=(255, 226, 150))
    for i in range(9):
        base = h * (.5 + i * .06)
        colour = mix((20, 90, 110), (4, 20, 30), i / 8)
        pts = [(0, h)]
        for x in range(0, int(w) + 8, 8):
            pts.append((x, base + math.sin(x / w * math.tau * (1.5 + i * .3) + i) * h * .012))
        pts.append((w, h))
        d.polygon(pts, fill=colour)
        d.line(pts[1:-1], fill=mix(colour, (255, 226, 150), .3), width=1)
    return im


def kites(t, w, h, rng):
    im = gradient(w, h, rgb(t["sky"][0]), rgb(t["sky"][1]))
    d = ImageDraw.Draw(im)
    for _ in range(5):  # clouds
        x, y, s = rng.random() * w, h * rng.uniform(.2, .6), w * rng.uniform(.08, .16)
        for k in range(4):
            dx = (k - 1.5) * s * .6
            d.ellipse((x + dx - s * .5, y - s * .3, x + dx + s * .5, y + s * .3), fill=(250, 252, 255))
    colours = [(255, 92, 92), (255, 196, 61), (61, 196, 140), (124, 92, 255), (255, 140, 200)]
    for i in range(5):
        x, y, s = w * (.15 + .7 * rng.random()), h * (.12 + .45 * rng.random()), w * rng.uniform(.05, .09)
        c = colours[i % len(colours)]
        d.polygon([(x, y - s), (x + s * .7, y), (x, y + s * 1.2), (x - s * .7, y)], fill=c)
        d.line((x, y - s, x, y + s * 1.2), fill=mix(c, (0, 0, 0), .3), width=max(1, w // 400))
        tail = [(x, y + s * 1.2)]
        for k in range(1, 7):
            tail.append((x + math.sin(k * 1.3 + i) * s * .4, y + s * 1.2 + k * s * .45))
        d.line(tail, fill=(80, 90, 120), width=max(1, w // 480))
    d.rectangle((0, h * .86, w, h), fill=(236, 214, 160))  # the beach
    return im


MOTIFS = dict(orbit=orbit, glasshouse=glasshouse, road=road, lanterns=lanterns, snow=snow, lighthouse=lighthouse,
              waves=waves, kites=kites)


def poster(t):
    w, h = POSTER[0] * 2, POSTER[1] * 2  # drawn at twice the size, then made smaller: smooth edges
    rng = random.Random(t["id"])
    im = MOTIFS[t["motif"]](t, w, h, rng)
    # A dark band at the bottom for the title.
    shade = Image.new("L", (1, h))
    for y in range(h):
        shade.putpixel((0, y), round(215 * max(0, (y / h - .55) / .45) ** 1.4))
    im = Image.composite(Image.new("RGB", (w, h), (2, 3, 8)), im, shade.resize((w, h)))
    d = ImageDraw.Draw(im)
    title = t["title"].upper()
    size = 150
    while True:
        f = font("Sora", size, 760)
        tw = d.textlength(title, font=f) if len(title) <= 12 else max(d.textlength(p, font=f) for p in title.rsplit(" ", 1))
        if tw < w * .84 or size < 70:
            break
        size -= 6
    lines = [title] if d.textlength(title, font=f) < w * .84 else title.rsplit(" ", 1)
    y = h * .9 - len(lines) * size * 1.02
    for line in lines:
        d.text(((w - d.textlength(line, font=f)) / 2, y), line, font=f, fill=(244, 246, 250))
        y += size * 1.02
    tag = " ".join(t["tagline"])
    size = 30
    while d.textlength(tag, font=font("JetBrainsMono", size, 500)) > w * .86:
        size -= 2
    small = font("JetBrainsMono", size, 500)
    # Dark letters on a light sky, light ones on a dark one.
    top = im.crop((0, 0, w, int(h * .12))).convert("L").resize((1, 1)).getpixel((0, 0))
    d.text(((w - d.textlength(tag, font=small)) / 2, h * .065), tag, font=small,
           fill=(28, 32, 44) if top > 150 else (235, 240, 250))
    return im.resize(POSTER, Image.LANCZOS)


def backdrop(t):
    rng = random.Random(t["id"] + "art")
    return MOTIFS[t["motif"]](t, ART[0], ART[1], rng)


def accent(im):
    """A vivid colour from the picture, as Halo picks one on the TV."""
    best, score = (120, 140, 200), -1
    px = im.convert("RGB").resize((32, 18)).tobytes()
    for r, g, b in (px[i:i + 3] for i in range(0, len(px), 3)):
        h, s, v = colorsys.rgb_to_hsv(r / 255, g / 255, b / 255)
        sc = s * s * v * (.4 if v < .25 else 1)
        if sc > score:
            score, best = sc, (r, g, b)
    h, s, v = colorsys.rgb_to_hsv(*(c / 255 for c in best))
    r, g, b = colorsys.hsv_to_rgb(h, min(1, s * .9 + .1), max(.75, v))
    return [round(r * 255), round(g * 255), round(b * 255)]


def main():
    DEMO.mkdir(parents=True, exist_ok=True)
    feed_items, page_items = [], []
    for t in TITLES:
        p, a = poster(t), backdrop(t)
        p.save(DEMO / f"{t['id']}-poster.jpg", quality=86, optimize=True, progressive=True)
        a.save(DEMO / f"{t['id']}-art.jpg", quality=84, optimize=True, progressive=True)
        series = "season" in t
        duration = t["minutes"] * 60_000
        offset = round(duration * t["watched"] / 1000) * 1000
        feed_items.append({
            "id": t["id"], "type": "episode" if series else "movie", "title": t["title"],
            "episodeTitle": t.get("episodeTitle", ""), "season": t.get("season"), "episode": t.get("episode"),
            "year": t.get("year"), "genres": t["genres"], "rating": t["rating"], "summary": t["summary"],
            "duration": duration, "offset": offset,
            "poster": f"/v1/img/{t['id']}/poster?v=1", "art": f"/v1/img/{t['id']}/art?v=1", "open": "",
        })
        sub = f"S{t['season']:02d}·E{t['episode']:02d} · {t['episodeTitle']}" if series else str(t["year"])
        page_items.append({"title": t["title"], "sub": sub, "dur": duration, "offset": offset,
                           "genre": ", ".join(t["genres"]), "rating": t["rating"], "summary": t["summary"],
                           "poster": f"demo/{t['id']}-poster.jpg", "art": f"demo/{t['id']}-art.jpg",
                           "accent": accent(a)})
    (DEMO / "deck.json").write_text(json.dumps({"server": {"name": "Demo", "id": "demo"}, "items": feed_items},
                                               indent=1) + "\n", encoding="utf-8")
    apps = [{"name": n, "accent": list(c),
             "icon": "data:image/svg+xml," + f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 48 48">{svg}</svg>'
             .replace("#", "%23").replace('"', "'")} for n, c, svg in APPS]
    data = "const DATA = " + json.dumps({"items": page_items, "apps": apps}, separators=(",", ":")) + ";"
    template = (ROOT / "site" / "template.html").read_text(encoding="utf-8")
    assert template.count("/*DATA*/") == 1
    (DOCS / "index.html").write_text(template.replace("/*DATA*/", data), encoding="utf-8")
    fonts = DOCS / "fonts"
    fonts.mkdir(exist_ok=True)
    for name in ("Sora", "JetBrainsMono"):
        shutil.copyfile(FONTS / f"{name}.ttf", fonts / f"{name}.ttf")
        shutil.copyfile(ROOT / "licenses" / f"{name}-OFL.txt", fonts / f"{name}-OFL.txt")
    print(f"{len(TITLES)} titles -> {DEMO.relative_to(ROOT)}, page -> docs/index.html")


if __name__ == "__main__":
    main()
