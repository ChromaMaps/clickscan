"""Old (current app) vs new page-corner detectors, scored on the synthetic set."""
import json, sys, math
import numpy as np, cv2

WORK = 640

def order(pts):
    pts = np.array(pts, np.float32)
    c = pts.mean(0)
    a = np.arctan2(pts[:, 1] - c[1], pts[:, 0] - c[0])
    pts = pts[np.argsort(a)]  # clockwise from left-ish in image coords
    s = pts.sum(1)
    k = int(np.argmin(s))  # top-left first
    return np.roll(pts, -k, axis=0)

def shrink(img):
    h, w = img.shape[:2]
    s = min(1.0, WORK / max(h, w))
    return cv2.resize(img, (int(w * s), int(h * s)), interpolation=cv2.INTER_AREA)

# ---------------------------------------------------------------- old (as in app v0.6.1)
def old_detect(img):
    small = shrink(img)
    h, w = small.shape[:2]
    gray = cv2.cvtColor(small, cv2.COLOR_BGR2GRAY)
    gray = cv2.GaussianBlur(gray, (5, 5), 0)
    gray = cv2.morphologyEx(gray, cv2.MORPH_CLOSE, cv2.getStructuringElement(cv2.MORPH_RECT, (9, 9)))
    edges = cv2.Canny(gray, 50, 150)
    edges = cv2.dilate(edges, cv2.getStructuringElement(cv2.MORPH_RECT, (3, 3)))
    cs, _ = cv2.findContours(edges, cv2.RETR_LIST, cv2.CHAIN_APPROX_SIMPLE)
    if not cs: return None
    minA = w * h * 0.15
    cands = sorted(cs, key=cv2.contourArea, reverse=True)[:15]
    best, bestA = None, 0
    for c in cands:
        ap = cv2.approxPolyDP(c, 0.02 * cv2.arcLength(c, True), True)
        if len(ap) == 4:
            a = abs(cv2.contourArea(ap))
            if a > minA and a > bestA and cv2.isContourConvex(ap):
                best, bestA = ap.reshape(4, 2), a
    if best is None:
        if cv2.contourArea(cands[0]) > minA:
            best = cv2.boxPoints(cv2.minAreaRect(cands[0]))
    if best is None: return None
    return order(best / np.array([w, h], np.float32))

# ---------------------------------------------------------------- new
def _quad_from_contour(c, w, h):
    """Convex hull reduced to 4 corners: tries growing epsilons, then a hull-corner fallback."""
    hull = cv2.convexHull(c)
    peri = cv2.arcLength(hull, True)
    for eps in (0.015, 0.02, 0.03, 0.04, 0.05, 0.07):
        ap = cv2.approxPolyDP(hull, eps * peri, True)
        if len(ap) == 4:
            return ap.reshape(4, 2).astype(np.float32)
        if len(ap) < 4:
            break
    # Fallback: the 4 hull points extreme along the diagonals (robust to clipped corners).
    p = hull.reshape(-1, 2).astype(np.float32)
    if len(p) < 4: return None
    s, d = p.sum(1), p[:, 0] - p[:, 1]
    q = np.array([p[np.argmin(s)], p[np.argmax(d)], p[np.argmax(s)], p[np.argmin(d)]])
    if len({tuple(x) for x in q}) < 4: return None
    return q

def _angles_ok(q):
    for i in range(4):
        a, b, c = q[i - 1], q[i], q[(i + 1) % 4]
        v1, v2 = a - b, c - b
        cosv = np.dot(v1, v2) / (np.linalg.norm(v1) * np.linalg.norm(v2) + 1e-6)
        ang = math.degrees(math.acos(np.clip(cosv, -1, 1)))
        if ang < 45 or ang > 135: return False
    return True

_T = np.linspace(0.05, 0.95, 60)
def _edge_support(q, edges):
    """Fraction of points along the quad's sides that sit on (dilated) edge pixels.
    The weakest side counts double, so one strong side can't carry a wrong quad."""
    h, w = edges.shape
    per = []
    for i in range(4):
        a, b = q[i], q[(i + 1) % 4]
        pts = a[None, :] + (b - a)[None, :] * _T[:, None]
        xi = np.round(pts[:, 0]).astype(int); yi = np.round(pts[:, 1]).astype(int)
        inside = (xi >= 0) & (xi < w) & (yi >= 0) & (yi < h)
        if inside.sum() < 5:
            per.append(0.5); continue  # side outside the frame: neutral
        per.append(float((edges[yi[inside], xi[inside]] > 0).mean()))
    return (sum(per) + min(per)) / 5.0

def _refine(q, edges):
    """Fit a line to edge pixels near each side and intersect neighbours: sharper corners,
    and corners hidden by a finger or folded over are rebuilt from the straight sides."""
    h, w = edges.shape
    ys, xs = np.nonzero(edges)
    if len(xs) < 50: return q
    P = np.stack([xs, ys], 1).astype(np.float32)
    lines = []
    for i in range(4):
        a, b = q[i], q[(i + 1) % 4]
        d = b - a
        L = np.linalg.norm(d)
        if L < 10: return q
        u = d / L
        nrm = np.array([-u[1], u[0]])
        rel = P - a
        along = rel @ u
        across = rel @ nrm
        sel = (np.abs(across) < max(4.0, L * 0.015)) & (along > L * 0.1) & (along < L * 0.9)
        pts = P[sel]
        if len(pts) < 15:
            lines.append(None); continue
        vx, vy, x0, y0 = cv2.fitLine(pts, cv2.DIST_HUBER, 0, 0.01, 0.01).ravel()
        lines.append((np.array([x0, y0]), np.array([vx, vy])))
    out = q.copy()
    for i in range(4):
        l1, l2 = lines[i - 1], lines[i]
        if l1 is None or l2 is None: continue
        (p1, d1), (p2, d2) = l1, l2
        A = np.array([d1, -d2]).T
        if abs(np.linalg.det(A)) < 1e-6: continue
        t = np.linalg.solve(A, p2 - p1)
        x = p1 + d1 * t[0]
        if np.linalg.norm(x - q[i]) < 0.08 * max(w, h):  # sanity: stay near the raw corner
            out[i] = x
    return out

def new_detect(img, debug=False):
    small = shrink(img)
    h, w = small.shape[:2]
    blur = cv2.GaussianBlur(small, (5, 5), 0)
    lab = cv2.cvtColor(blur, cv2.COLOR_BGR2Lab)
    L = lab[..., 0]
    hsv = cv2.cvtColor(blur, cv2.COLOR_BGR2HSV)
    S = hsv[..., 1]
    k9 = cv2.getStructuringElement(cv2.MORPH_RECT, (9, 9))
    k3 = cv2.getStructuringElement(cv2.MORPH_RECT, (3, 3))
    # Text-free versions: closing removes dark print so the page is one bright blob.
    Lc = cv2.morphologyEx(L, cv2.MORPH_CLOSE, k9)
    Sc = cv2.morphologyEx(S, cv2.MORPH_OPEN, k9)

    def canny_auto(ch, lo_mul=0.66, hi_mul=1.33):
        v = float(np.median(ch))
        return cv2.Canny(ch, max(5, lo_mul * v * 0.5), max(20, hi_mul * v * 0.5))

    maps = []
    e1 = cv2.Canny(Lc, 30, 90); maps.append(e1)              # brightness edges, lowish thresholds
    e2 = cv2.Canny(Sc, 20, 60); maps.append(e2)              # colour edges: white paper vs tinted desk
    # Bright-blob mask: page is the brightest large region (Otsu on de-texted L)
    _, th = cv2.threshold(Lc, 0, 255, cv2.THRESH_BINARY + cv2.THRESH_OTSU)
    th = cv2.morphologyEx(th, cv2.MORPH_OPEN, k9)
    maps.append(th)
    # Local contrast: catches white page on light-grey table
    grad = cv2.morphologyEx(Lc, cv2.MORPH_GRADIENT, k3)
    _, g2 = cv2.threshold(grad, 0, 255, cv2.THRESH_BINARY + cv2.THRESH_OTSU)
    maps.append(g2)

    all_edges = np.zeros_like(e1)
    for m in (e1, e2):
        all_edges |= m
    all_edges = cv2.dilate(all_edges | cv2.Canny(Lc, 15, 45), k3)

    cands = []
    for idx, m in enumerate(maps):
        mm = m if idx == 2 else cv2.dilate(m, k3)
        mm = cv2.morphologyEx(mm, cv2.MORPH_CLOSE, k3)
        cs, _ = cv2.findContours(mm, cv2.RETR_LIST, cv2.CHAIN_APPROX_SIMPLE)
        for c in sorted(cs, key=cv2.contourArea, reverse=True)[:6]:
            hull_area = cv2.contourArea(cv2.convexHull(c))
            if hull_area < 0.08 * w * h:
                continue
            quads = []
            q = _quad_from_contour(c, w, h)
            if q is not None: quads.append(q)
            # Page merged with something touching it: its corners are still vertices of the
            # outline, so try every 4-vertex choice and let edge support pick.
            ap = cv2.approxPolyDP(c, 0.015 * cv2.arcLength(c, True), True).reshape(-1, 2).astype(np.float32)
            if 4 < len(ap) <= 10:
                from itertools import combinations
                for comb in combinations(range(len(ap)), 4):
                    quads.append(ap[list(comb)])
            for q in quads:
                q = order(q)
                if not cv2.isContourConvex(q.reshape(-1, 1, 2).astype(np.int32)) or not _angles_ok(q):
                    continue
                area = abs(cv2.contourArea(q))
                if area < 0.08 * w * h or area > 0.985 * w * h: continue
                sup = _edge_support(q, all_edges)
                score = sup ** 2 * math.sqrt(area / (w * h))
                cands.append((score, sup, q, idx))
    if not cands: return None
    cands.sort(key=lambda t: -t[0])
    score, sup, q, idx = cands[0]
    if sup < 0.35: return None
    q = order(_refine(q, all_edges))
    if debug: print("chosen map", idx, "support", round(sup, 2))
    return q / np.array([w, h], np.float32)

# ---------------------------------------------------------------- scoring
def err(q, gt):
    if q is None: return 1.0
    gt = order(np.array(gt, np.float32))
    return float(np.max(np.linalg.norm(q - gt, axis=1)))

if __name__ == "__main__":
    meta = json.load(open(sys.argv[1] + "/meta.json"))
    for name, fn in (("old", old_detect), ("new", new_detect)):
        errs, fails = [], []
        for m in meta:
            img = cv2.imread(m["file"])
            e = err(fn(img), m["quad"])
            errs.append(e)
            if e > 0.03: fails.append((m["file"][-7:-4], m["bg"], m["kind"], "occl" if m["occluded"] else "", round(e, 3)))
        errs = np.array(errs)
        print(f"{name}: ok(<2%)={np.mean(errs < 0.02):.0%}  ok(<3%)={np.mean(errs < 0.03):.0%}  median={np.median(errs):.4f}")
        print("   fails:", fails[:30])
