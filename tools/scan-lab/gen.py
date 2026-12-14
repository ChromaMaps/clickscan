"""Synthetic document photos with known page corners, for tuning detection and enhancement."""
import json, math, os, random, sys
import numpy as np, cv2
from PIL import Image, ImageDraw, ImageFont

OUT = sys.argv[1] if len(sys.argv) > 1 else "/home/claude/lab/set"
N = int(sys.argv[2]) if len(sys.argv) > 2 else 60
os.makedirs(OUT, exist_ok=True)
FONT = "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"
SERIF = "/usr/share/fonts/truetype/dejavu/DejaVuSerif.ttf"
MONO = "/usr/share/fonts/truetype/dejavu/DejaVuSansMono.ttf"
WORDS = ("site inspection slope piezometer pipeline survey report culvert erosion drainage invoice total "
         "quantity amount meeting notes action items review approved receipt subtotal gst payment card "
         "monitoring station borehole casing depth water level recommended repair schedule contractor").split()

def page_image(kind, rnd):
    if kind == "receipt":
        W, H = 600, rnd.randint(1300, 1900)
    else:
        W, H = 1275, 1650
    paper = (rnd.randint(238, 252), rnd.randint(236, 250), rnd.randint(228, 246))
    im = Image.new("RGB", (W, H), paper)
    d = ImageDraw.Draw(im)
    if kind == "receipt":
        f = ImageFont.truetype(MONO, 26)
        ink = (rnd.randint(70, 120),) * 3  # faded thermal print
        y = 60
        d.text((W // 2 - 90, y), "SHELL CANADA", font=ImageFont.truetype(MONO, 34), fill=ink); y += 70
        while y < H - 120:
            line = f"{rnd.choice(WORDS).upper():<16}{rnd.uniform(1, 90):>8.2f}"
            d.text((40, y), line, font=f, fill=ink); y += rnd.randint(34, 44)
        d.text((40, H - 100), f"TOTAL{rnd.uniform(20, 200):>19.2f}", font=ImageFont.truetype(MONO, 32), fill=ink)
    else:
        title = ImageFont.truetype(SERIF, 46)
        body = ImageFont.truetype(rnd.choice([FONT, SERIF]), rnd.choice([22, 24, 28]))
        ink = (rnd.randint(10, 40),) * 3
        d.text((110, 110), " ".join(rnd.sample(WORDS, 3)).title(), font=title, fill=ink)
        y = 210
        while y < H - 160:
            if rnd.random() < 0.08:
                y += 40; continue
            words = " ".join(rnd.choice(WORDS) for _ in range(rnd.randint(6, 11)))
            d.text((110, y), words, font=body, fill=ink); y += int(body.size * 1.6)
        if rnd.random() < 0.6:  # blue pen signature / stamp
            pts = [(700 + i * 12, 1450 + 25 * math.sin(i / 2.0)) for i in range(30)]
            d.line(pts, fill=(25, 50, 170), width=4)
        if rnd.random() < 0.5:  # yellow highlighter
            d.rectangle([105, 400, 900, 428], fill=(250, 240, 110))
        if rnd.random() < 0.4:  # red stamp box
            d.rectangle([880, 140, 1160, 230], outline=(200, 30, 30), width=5)
            d.text((900, 165), "RECEIVED", font=ImageFont.truetype(FONT, 40), fill=(200, 30, 30))
    return np.array(im)[:, :, ::-1].copy()  # BGR

def background(kind, w, h, rnd):
    if kind == "wood":
        base = np.zeros((h, w, 3), np.float32)
        x = np.linspace(0, 40, w)[None, :] + np.random.RandomState(rnd.randint(0, 9999)).randn(h, 1) * 0.3
        g = (np.sin(x + np.linspace(0, 3, h)[:, None]) * 0.5 + 0.5)
        base[..., 0] = 60 + 30 * g; base[..., 1] = 95 + 40 * g; base[..., 2] = 140 + 50 * g
    elif kind == "dark":
        base = np.full((h, w, 3), (45, 42, 40), np.float32)
    elif kind == "grey":
        base = np.full((h, w, 3), (165, 168, 170), np.float32)
    elif kind == "white":  # white paper on light table: the hard case
        base = np.full((h, w, 3), (205, 208, 210), np.float32)
    else:  # cluttered: desk with other objects
        base = np.full((h, w, 3), (95, 105, 115), np.float32)
        for _ in range(6):
            x0, y0 = rnd.randint(0, w), rnd.randint(0, h)
            c = [rnd.randint(20, 230) for _ in range(3)]
            cv2.rectangle(base, (x0, y0), (x0 + rnd.randint(80, 400), y0 + rnd.randint(40, 300)), c, -1)
    noise = np.random.RandomState(rnd.randint(0, 9999)).randn(h, w, 1) * 6
    return np.clip(base + noise, 0, 255)

def make(i, rnd):
    portrait = rnd.random() < 0.75
    W, H = (1200, 1600) if portrait else (1600, 1200)
    kind = "receipt" if rnd.random() < 0.25 else "doc"
    page = page_image(kind, rnd)
    ph, pw = page.shape[:2]
    bgk = rnd.choice(["wood", "dark", "grey", "white", "clutter"])
    img = background(bgk, W, H, rnd)
    # target quad: page fills 35..80% of frame, perspective jitter
    scale = rnd.uniform(0.55, 0.85) * min(W / pw, H / ph)
    cx, cy = W / 2 + rnd.uniform(-0.08, 0.08) * W, H / 2 + rnd.uniform(-0.08, 0.08) * H
    hw, hh = pw * scale / 2, ph * scale / 2
    ang = math.radians(rnd.uniform(-14, 14))
    base = [(-hw, -hh), (hw, -hh), (hw, hh), (-hw, hh)]
    quad = []
    for (x, y) in base:
        jx, jy = rnd.uniform(-0.07, 0.07) * pw * scale, rnd.uniform(-0.05, 0.05) * ph * scale
        xr = x * math.cos(ang) - y * math.sin(ang) + cx + jx
        yr = x * math.sin(ang) + y * math.cos(ang) + cy + jy
        quad.append((xr, yr))
    src = np.float32([[0, 0], [pw, 0], [pw, ph], [0, ph]])
    M = cv2.getPerspectiveTransform(src, np.float32(quad))
    warped = cv2.warpPerspective(page.astype(np.float32), M, (W, H))
    mask = cv2.warpPerspective(np.ones((ph, pw), np.float32), M, (W, H))
    mask = cv2.GaussianBlur(mask, (3, 3), 0)[..., None]
    img = img * (1 - mask) + warped * mask
    # page shadow on desk (drop shadow)
    # lighting: gradient + soft shadow blob + warm tint
    yy, xx = np.mgrid[0:H, 0:W].astype(np.float32)
    gx, gy = rnd.uniform(-1, 1), rnd.uniform(-1, 1)
    light = 1.0 - 0.28 * rnd.random() * ((xx / W - 0.5) * gx + (yy / H - 0.5) * gy + 0.5)
    if rnd.random() < 0.6:  # phone/hand shadow
        sx, sy = rnd.uniform(0, W), rnd.uniform(0, H)
        r = rnd.uniform(0.2, 0.45) * W
        blob = np.exp(-(((xx - sx) ** 2 + (yy - sy) ** 2) / (2 * r * r)))
        light *= 1 - rnd.uniform(0.25, 0.5) * blob
    tint = np.array([rnd.uniform(0.80, 0.95), rnd.uniform(0.92, 1.0), 1.0], np.float32)  # warm (BGR)
    img = img * light[..., None] * tint
    occluded = False
    if rnd.random() < 0.25:  # finger over an edge
        k = rnd.randint(0, 3)
        (x1, y1), (x2, y2) = quad[k], quad[(k + 1) % 4]
        t = rnd.uniform(0.3, 0.7)
        fx, fy = x1 + (x2 - x1) * t, y1 + (y2 - y1) * t
        cv2.ellipse(img, (int(fx), int(fy)), (45, 90), rnd.uniform(0, 180), 0, 360, (120, 150, 205), -1)
        occluded = True
    img = cv2.GaussianBlur(img, (0, 0), rnd.uniform(0.6, 1.6))
    img = np.clip(img + np.random.RandomState(i).randn(*img.shape) * rnd.uniform(2, 6), 0, 255).astype(np.uint8)
    ok, enc = cv2.imencode(".jpg", img, [cv2.IMWRITE_JPEG_QUALITY, rnd.randint(70, 92)])
    path = f"{OUT}/{i:03d}.jpg"
    open(path, "wb").write(enc.tobytes())
    return {"file": path, "quad": [[x / W, y / H] for x, y in quad], "bg": bgk, "kind": kind, "occluded": occluded}

rnd = random.Random(int(os.environ.get("SEED", "7")))
meta = [make(i, rnd) for i in range(N)]
json.dump(meta, open(f"{OUT}/meta.json", "w"), indent=1)
from collections import Counter
print(N, "images", Counter(m["bg"] for m in meta), Counter(m["kind"] for m in meta), "occluded", sum(m["occluded"] for m in meta))
