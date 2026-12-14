"""Old vs new 'Auto enhance' on warped pages from the synthetic set."""
import json, sys
import numpy as np, cv2
from detect import order

def odd(v, lo): v = max(v, lo); return v if v % 2 else v + 1

def remove_shadow_old(plane):
    small = cv2.resize(plane, None, fx=0.25, fy=0.25, interpolation=cv2.INTER_AREA)
    side = min(small.shape[:2])
    dk = odd(side // 80, 3)
    dil = cv2.dilate(small, cv2.getStructuringElement(cv2.MORPH_RECT, (dk, dk)))
    blur = cv2.medianBlur(dil, odd(side // 45, 5))
    bg = cv2.resize(blur, (plane.shape[1], plane.shape[0]), interpolation=cv2.INTER_LINEAR)
    return cv2.divide(plane, bg, scale=255)

def pct(g, p):
    return float(np.percentile(g, p * 100))

def old_magic(bgr):
    flat = cv2.merge([remove_shadow_old(c) for c in cv2.split(bgr)])
    g = cv2.cvtColor(flat, cv2.COLOR_BGR2GRAY)
    lo = min(max(pct(g, 0.01), 0), 120); hi = min(max(pct(g, 0.90), lo + 60), 255)
    a = 255 / (hi - lo)
    out = cv2.convertScaleAbs(flat, alpha=a, beta=-lo * a)
    hsv = cv2.cvtColor(out, cv2.COLOR_BGR2HSV)
    hsv[..., 1] = cv2.convertScaleAbs(hsv[..., 1], alpha=1.25)
    return cv2.cvtColor(hsv, cv2.COLOR_HSV2BGR)

# ------------------------------------------------------------------ new
def background(ch, side_frac=0.02):
    """Paper brightness/colour without the print: shrink, max-filter (removes dark text),
    then a wide blur. Done at ~400 px so it costs almost nothing."""
    h, w = ch.shape
    s = 400.0 / max(h, w)
    small = cv2.resize(ch, (max(8, int(w * s)), max(8, int(h * s))), interpolation=cv2.INTER_AREA)
    k = odd(int(max(small.shape) * side_frac), 3)
    m = cv2.dilate(small, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (k, k)))
    m = cv2.medianBlur(m, odd(k * 2 + 1, 5))
    m = cv2.GaussianBlur(m, (0, 0), k)
    return cv2.resize(m, (w, h), interpolation=cv2.INTER_CUBIC).astype(np.float32)


def background2(ch):
    """v0.8 paper light (mirrors DocEnhancer.backgroundLight): shaded boxes, banners and
    pictures keep their tone; only deep (>~25 %) darkening is treated as shadow."""
    def ss(e0, e1, x):
        t = np.clip((x - e0) / (e1 - e0), 0, 1); return t * t * (3 - 2 * t)
    h, w = ch.shape; s = 400.0 / max(h, w)
    sm = cv2.resize(ch, (max(8, int(w * s)), max(8, int(h * s))), interpolation=cv2.INTER_AREA)
    n = max(sm.shape); k = odd(int(n * 0.015), 3)
    el = lambda d: cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (d, d))
    env = cv2.dilate(sm, el(k))
    env = cv2.erode(env, el(odd(int(k * 0.7), 3)))
    env = cv2.medianBlur(env, odd(int(k * 0.5) * 2 + 1, 3)).astype(np.float32)
    env = cv2.GaussianBlur(env, (0, 0), max(0.5, k * 0.15))
    K = odd(int(n * 0.15), 9)
    big = cv2.morphologyEx(env, cv2.MORPH_CLOSE, el(K))
    big = np.maximum(cv2.GaussianBlur(big, (0, 0), K * 0.1), env)
    ws = 1 - ss(0.6, 0.8, env / np.maximum(big, 1))
    ws = cv2.GaussianBlur(ws, (0, 0), k)
    bg = cv2.GaussianBlur(big + (env - big) * ws, (0, 0), max(0.5, k * 0.15))
    return cv2.resize(bg, (w, h), interpolation=cv2.INTER_CUBIC)

def new_magic(bgr, gamma=1.5, chroma=1.35, sharpen=1.5, bgfn=background2, lift=(0.35, 0.85), gate=4):
    """v0.8 defaults; pass bgfn=background, lift=None for the v0.7 behaviour."""
    lab = cv2.cvtColor(bgr, cv2.COLOR_BGR2Lab).astype(np.float32)
    L, A, B = cv2.split(lab)
    # 1. Even lighting: divide by the paper's own brightness -> paper = 255 everywhere.
    bg = np.maximum((bgfn or background)(L.astype(np.uint8)), 1)
    Ln = np.clip(L / bg * 255.0, 0, 255)
    # 2. Remove the light's colour cast: subtract the paper's local tint from a/b.
    #    (background() on a/b is a plain blur of the paper colour; text barely moves it.)
    # Paper tint: median at low resolution, so wide coloured marks (a highlighter line,
    # a stamp) don't get mistaken for paper colour and erased.
    def tint(ch):
        sm = cv2.resize(ch, None, fx=0.08, fy=0.08, interpolation=cv2.INTER_AREA).astype(np.uint8)
        k = odd(int(max(sm.shape) * 0.12), 5)
        sm = cv2.medianBlur(sm, k).astype(np.float32)
        sm = cv2.GaussianBlur(sm, (0, 0), 2)
        return cv2.resize(sm, (L.shape[1], L.shape[0]), interpolation=cv2.INTER_CUBIC)
    bgA, bgB = tint(A), tint(B)
    dA, dB = A - bgA, B - bgB
    # How "coloured" each pixel is once the paper tint is removed (highlighter, stamps, pen).
    col = np.sqrt(dA * dA + dB * dB)
    colorw = np.clip((col - 4.0) / 8.0, 0, 1)
    # Colour boost: stronger on clearly coloured ink (pen, highlighter, stamps).
    boost = chroma + 0.6 * colorw
    A2 = 128 + dA * boost
    B2 = 128 + dB * boost
    # 3. Tone: black point from the darkest ink, near-white greys pushed to white, then a
    #    gamma that darkens thin/faint strokes while paper stays white.
    lo = min(pct(Ln, 0.005), 110.0)
    hi = 245.0
    x = np.clip((Ln - lo) / (hi - lo), 0, 1)
    Lt = x ** gamma
    if lift:  # light greys (shaded boxes, pictures) stay close to linear
        t = np.clip((x - lift[0]) / (lift[1] - lift[0]), 0, 1); t = t * t * (3 - 2 * t)
        Lt = Lt * (1 - t) + x * t
    Lt = Lt * 255.0
    # Coloured ink keeps its own brightness: no gamma darkening (red stays red, not maroon),
    # no push to white (yellow highlighter survives).
    Lc = np.clip(Ln * 0.9, 0, 245)
    Lt = Lt * (1 - colorw) + Lc * colorw
    # 4. Crisp text: unsharp mask on brightness only (no colour fringes).
    blur = cv2.GaussianBlur(Lt, (0, 0), 1.2 * max(L.shape) / 2000.0 + 0.6)
    detail = Lt - blur
    if gate:  # sharpen real edges only: flat paper noise below a few levels is left alone
        detail = detail * np.clip((np.abs(detail) - gate) / gate, 0, 1)
    Ls = np.clip(Lt + sharpen * detail, 0, 255)
    # 5. Plain paper: neutral white. Coloured pixels are left alone.
    paper = np.clip((Ls - 225) / 25.0, 0, 1) * (1 - colorw)
    A2 = A2 * (1 - paper) + 128 * paper
    B2 = B2 * (1 - paper) + 128 * paper
    out = cv2.merge([Ls, np.clip(A2, 0, 255), np.clip(B2, 0, 255)]).astype(np.uint8)
    return cv2.cvtColor(out, cv2.COLOR_Lab2BGR)

def warp(img, quad):
    h, w = img.shape[:2]
    q = (order(np.array(quad)) * [w, h]).astype(np.float32)
    ww = int(max(np.linalg.norm(q[1] - q[0]), np.linalg.norm(q[2] - q[3])))
    hh = int(max(np.linalg.norm(q[3] - q[0]), np.linalg.norm(q[2] - q[1])))
    M = cv2.getPerspectiveTransform(q, np.float32([[0, 0], [ww, 0], [ww, hh], [0, hh]]))
    return cv2.warpPerspective(img, M, (ww, hh))

if __name__ == "__main__":
    meta = json.load(open(sys.argv[1] + "/meta.json"))
    picks = [int(x) for x in sys.argv[2].split(",")]
    rows = []
    for i in picks:
        m = meta[i]
        pg = warp(cv2.imread(m["file"]), m["quad"])
        trio = [pg, old_magic(pg), new_magic(pg)]
        H = 700
        trio = [cv2.resize(t, (int(t.shape[1] * H / t.shape[0]), H), interpolation=cv2.INTER_AREA) for t in trio]
        rows.append(np.hstack(trio))
    W = max(r.shape[1] for r in rows)
    rows = [cv2.copyMakeBorder(r, 0, 10, 0, W - r.shape[1], cv2.BORDER_CONSTANT, value=(40, 40, 40)) for r in rows]
    cv2.imwrite(sys.argv[3], np.vstack(rows))
