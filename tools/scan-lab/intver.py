"""Integer (8U/16S) version of new_magic, op-for-op what the Kotlin port does.
Keeps memory low on 12 MP pages: no full-size float images."""
import numpy as np, cv2

def odd(v, lo): v = max(v, lo); return v if v % 2 else v + 1

def pct(img8, p):
    hist = cv2.calcHist([img8], [0], None, [256], [0, 256]).ravel()
    c = np.cumsum(hist); return float(np.searchsorted(c, c[-1] * p))

def bg_light(L):
    h, w = L.shape; s = 400.0 / max(h, w)
    sm = cv2.resize(L, (max(8, int(w * s)), max(8, int(h * s))), interpolation=cv2.INTER_AREA)
    k = odd(int(max(sm.shape) * 0.02), 3)
    sm = cv2.dilate(sm, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (k, k)))
    sm = cv2.medianBlur(sm, odd(k * 2 + 1, 5))
    sm = cv2.GaussianBlur(sm, (0, 0), k)
    return cv2.resize(sm, (w, h), interpolation=cv2.INTER_CUBIC)

def bg_tint(C):
    h, w = C.shape
    sm = cv2.resize(C, (max(4, int(w * 0.08)), max(4, int(h * 0.08))), interpolation=cv2.INTER_AREA)
    k = odd(int(max(sm.shape) * 0.12), 5)
    sm = cv2.medianBlur(sm, k)
    sm = cv2.GaussianBlur(sm, (0, 0), 2)
    return cv2.resize(sm, (w, h), interpolation=cv2.INTER_CUBIC)

def tone_lut(lo, hi, gamma):
    v = np.arange(256, dtype=np.float64)
    x = np.clip((v - lo) / (hi - lo), 0, 1)
    return np.clip(np.round((x ** gamma) * 255), 0, 255).astype(np.uint8)

def kt_enhance(bgr, gamma=1.5, chroma=1.35, color_boost=0.6, hi=245.0, sharpen=0.7, ink_l=0.9, neutral_paper=True):
    lab = cv2.cvtColor(bgr, cv2.COLOR_BGR2Lab)
    L, A, B = cv2.split(lab); del lab
    # 1. even lighting
    Ln = cv2.divide(L, bg_light(L), scale=255)  # 8U saturating, like Core.divide
    del L
    # 2. colour weight 0..255 from |A-bgA|+|B-bgB|
    bgA = bg_tint(A); bgB = bg_tint(B)
    col = cv2.add(cv2.absdiff(A, bgA), cv2.absdiff(B, bgB))
    # w = clip((col-4)/8)*255
    # Mat.convertTo(CV_8U, a, b) saturates negatives to 0 (cv2.convertScaleAbs would take abs).
    w = np.clip(np.round(col.astype(np.float32) * (255.0 / 8.0) - 4.0 * 255.0 / 8.0), 0, 255).astype(np.uint8)
    del col
    # 3. tone: text LUT vs ink LUT, blended by w
    lo = min(pct(Ln, 0.005), 110.0)
    Lt = cv2.LUT(Ln, tone_lut(lo, hi, gamma))
    ink = np.clip(np.round(np.arange(256) * ink_l), 0, 245).astype(np.uint8)
    Lc = cv2.LUT(Ln, ink)
    d = cv2.subtract(Lc.astype(np.int16), Lt.astype(np.int16))           # 16S
    d = cv2.multiply(d, w.astype(np.int16), scale=1 / 255.0, dtype=cv2.CV_16S)
    Lt = cv2.add(Lt.astype(np.int16), d).clip(0, 255).astype(np.uint8)   # convertTo 8U saturates
    del d, Lc, Ln
    # 4. sharpen
    sig = 1.2 * max(Lt.shape) / 2000.0 + 0.6
    blur = cv2.GaussianBlur(Lt, (0, 0), sig)
    Ls = cv2.addWeighted(Lt, 1 + sharpen, blur, -sharpen, 0)
    del blur, Lt
    # 5. chroma: d*(chroma + boost*w/255), then pulled to neutral on plain paper
    inv = cv2.subtract(np.full_like(w, 255), w)
    if neutral_paper:
        ramp = np.clip(np.round((np.arange(256) - 225) * 255 / 25.0), 0, 255).astype(np.uint8)
        paper = cv2.multiply(cv2.LUT(Ls, ramp), inv, scale=1 / 255.0)      # 8U
        keep = cv2.subtract(np.full_like(w, 255), paper)                    # 255 = keep colour
    else:
        keep = np.full_like(w, 255)
    out = []
    for C, bg in ((A, bgA), (B, bgB)):
        dC = cv2.subtract(C.astype(np.int16), bg.astype(np.int16))
        t1 = cv2.convertScaleAbs  # (unused, for clarity of port)
        boosted = cv2.add(cv2.multiply(dC, 1.0, scale=chroma, dtype=cv2.CV_16S),
                          cv2.multiply(dC, w.astype(np.int16), scale=color_boost / 255.0, dtype=cv2.CV_16S))
        boosted = cv2.multiply(boosted, keep.astype(np.int16), scale=1 / 255.0, dtype=cv2.CV_16S)
        out.append(cv2.add(boosted, np.full_like(boosted, 128)).clip(0, 255).astype(np.uint8))
    lab = cv2.merge([Ls, out[0], out[1]])
    return cv2.cvtColor(lab, cv2.COLOR_Lab2BGR)

if __name__ == "__main__":
    import json, sys
    sys.path.insert(0, "/home/claude/lab")
    from enhance import warp, new_magic
    meta = json.load(open("/home/claude/lab/set/meta.json"))
    diffs = []
    for i in range(0, 60, 6):
        m = meta[i]; pg = warp(cv2.imread(m["file"]), m["quad"])
        a = new_magic(pg).astype(int); b = kt_enhance(pg).astype(int)
        diffs.append(np.abs(a - b).mean())
    print("mean abs diff float vs int (0-255):", np.round(diffs, 2))
    m = meta[9]; pg = warp(cv2.imread(m["file"]), m["quad"])
    H = 700
    tiles = [cv2.resize(x, (int(x.shape[1] * H / x.shape[0]), H)) for x in (new_magic(pg), kt_enhance(pg))]
    cv2.imwrite("/home/claude/lab/intcmp.jpg", np.hstack(tiles))
