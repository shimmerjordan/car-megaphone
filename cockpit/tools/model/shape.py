"""造型工具：把二维轮廓贴到曲面上做成面板，加上盒子、放样、圆管、旋转体。suv.py 和 tank400.py 共用。

坐标：x 向右，y 向前，z 向上，单位米。
"""
import math

import numpy as np
from mathutils import Vector
from mathutils.geometry import delaunay_2d_cdt

buckets = {}        # (部件, 材质) -> [顶点块, 法线块, 三角块]


def put(part, mat, v, n, f):
    b = buckets.setdefault((part, mat), [[], [], [], 0])
    b[0].append(np.asarray(v, float)); b[1].append(np.asarray(n, float)); b[2].append(np.asarray(f, int) + b[3])
    b[3] += len(v)


def curve(xs, ys):
    """过点的平滑曲线，不会冲过头"""
    xs, ys = np.array(xs, float), np.array(ys, float)
    d = np.diff(ys) / np.diff(xs)
    m = np.zeros(len(xs)); m[0], m[-1] = d[0], d[-1]
    for i in range(1, len(xs) - 1):
        m[i] = 0 if d[i - 1] * d[i] <= 0 else 2 * d[i - 1] * d[i] / (d[i - 1] + d[i])

    def f(x):
        x = np.clip(np.asarray(x, float), xs[0], xs[-1])
        i = np.clip(np.searchsorted(xs, x) - 1, 0, len(xs) - 2)
        h = xs[i + 1] - xs[i]; t = (x - xs[i]) / h
        return ((1 + 2 * t) * (1 - t) ** 2 * ys[i] + t * (1 - t) ** 2 * h * m[i] + t * t * (3 - 2 * t) * ys[i + 1] + t * t * (t - 1) * h * m[i + 1])
    return f


def step(a, b, t):
    t = np.clip((np.asarray(t, float) - a) / (b - a), 0, 1)
    return t * t * (3 - 2 * t)


# ------------------------------------------------------------ 面板

def rounded(poly, r, seg=3):
    """把轮廓的角倒圆。poly 里每个点可以带第三个数，单独指定圆角"""
    out = []
    n = len(poly)
    for i in range(n):
        p = np.array(poly[i][:2], float); a = np.array(poly[i - 1][:2], float); b = np.array(poly[(i + 1) % n][:2], float)
        q = poly[i][2] if len(poly[i]) > 2 else r
        la, lb = np.linalg.norm(a - p), np.linalg.norm(b - p)
        q = min(q, la * .48, lb * .48)
        if q < 1e-4: out.append(p); continue
        s, e = p + (a - p) / la * q, p + (b - p) / lb * q
        for k in range(seg + 1):
            t = k / seg
            out.append((1 - t) ** 2 * s + 2 * t * (1 - t) * p + t * t * e)
    return np.array(out)


def area(p): return .5 * np.sum(p[:, 0] * np.roll(p[:, 1], -1) - np.roll(p[:, 0], -1) * p[:, 1])


def inside(p, poly):
    x, y = p[:, 0], p[:, 1]
    c = np.zeros(len(p), bool)
    a, b = poly, np.roll(poly, -1, 0)
    for (x0, y0), (x1, y1) in zip(a, b):
        if y0 == y1: continue
        k = ((y0 > y) != (y1 > y)) & (x < (x1 - x0) * (y - y0) / (y1 - y0) + x0)
        c ^= k
    return c


def dense(poly, h):
    out = []
    for a, b in zip(poly, np.roll(poly, -1, 0)):
        k = max(1, int(math.ceil(np.linalg.norm(b - a) / h)))
        out += [a + (b - a) * i / k for i in range(k)]
    return np.array(out)


def normals(P, u, v, e=1e-3):
    n = np.cross(P(u + e, v) - P(u - e, v), P(u, v + e) - P(u, v - e))
    return n / np.maximum(np.linalg.norm(n, axis=-1, keepdims=True), 1e-9)


def patch(part, mat, P, poly, holes=(), h=.07, r=.02, lift=0., deep=.035, bevel=.006, flip=False, rim=None, seg=3, out=None):
    """一块面板。lift 沿法线抬起多少（可以是函数），deep 侧边往里收多深，rim 侧边另用一种材质。out 指明外侧方向"""
    loops = [dense(rounded(poly, r, seg), h)] + [dense(rounded(q, r, seg), h) for q in holes]
    if area(loops[0]) < 0: loops[0] = loops[0][::-1]
    loops[1:] = [q if area(q) < 0 else q[::-1] for q in loops[1:]]
    lo, hi = loops[0].min(0), loops[0].max(0)
    gx, gy = np.meshgrid(np.arange(lo[0] + h / 2, hi[0], h), np.arange(lo[1] + h / 2, hi[1], h))
    g = np.stack([gx.ravel(), gy.ravel()], -1)
    ok = inside(g, loops[0]) if len(g) else np.zeros(0, bool)
    for q in loops[1:]: ok &= ~inside(g, q)
    ring = np.concatenate(loops)
    if len(g):
        g = g[ok]
        if len(g): g = g[np.min(np.linalg.norm(g[:, None] - ring[None], axis=-1), 1) > h * .42]
    pts = np.concatenate([ring, g]) if len(g) else ring
    edges, k = [], 0
    for q in loops:
        edges += [(k + i, k + (i + 1) % len(q)) for i in range(len(q))]; k += len(q)
    v2, _, f, *_ = delaunay_2d_cdt([Vector(p) for p in pts], edges, [], 0, 1e-6)
    v2 = np.array([tuple(p) for p in v2]); f = np.array([t for t in f if len(t) == 3])
    c = v2[f].mean(1)
    ok = inside(c, loops[0])
    for q in loops[1:]: ok &= ~inside(c, q)
    f = f[ok]
    n = normals(P, v2[:, 0], v2[:, 1])
    s = 1.
    mid = v2.mean(0)
    want = np.array(out if out is not None else P(*mid) - np.array([0, 0 if abs(P(*mid)[1]) < 1.6 else np.sign(P(*mid)[1]) * 1.2, .8]))
    if np.dot(n.mean(0), want) < 0: s = -1.
    if flip: s = -s
    up = (lambda u, v: lift(u, v)) if callable(lift) else (lambda u, v: np.full(np.shape(u), lift))
    at = lambda u, v: P(u, v) + s * normals(P, u, v) * up(u, v)[..., None]
    if callable(lift): n = normals(at, v2[:, 0], v2[:, 1])
    v = at(v2[:, 0], v2[:, 1])
    tri = v[f]
    fn = np.cross(tri[:, 1] - tri[:, 0], tri[:, 2] - tri[:, 0])
    if np.sum(fn * (s * n)[f[:, 0]]) < 0: f = f[:, ::-1]
    put(part, mat, v, s * n, f)
    if deep <= 0: return
    for q in loops:
        m = len(q)
        t = np.roll(q, -1, 0) - np.roll(q, 1, 0); t /= np.maximum(np.linalg.norm(t, axis=1, keepdims=True), 1e-9)
        o2 = np.stack([t[:, 1], -t[:, 0]], -1)
        p0 = at(q[:, 0], q[:, 1]); nn = s * normals(at if callable(lift) else P, q[:, 0], q[:, 1])
        o3 = at(q[:, 0] + o2[:, 0] * 2e-3, q[:, 1] + o2[:, 1] * 2e-3) - p0
        o3 -= nn * np.sum(o3 * nn, 1, keepdims=True); o3 /= np.maximum(np.linalg.norm(o3, axis=1, keepdims=True), 1e-9)
        k = .7071
        rows = [(p0, nn), (p0 + o3 * bevel * k - nn * bevel * (1 - k), (nn + o3) * k), (p0 + o3 * bevel - nn * bevel, o3), (p0 + o3 * bevel - nn * deep, o3)]
        V, N, F = np.concatenate([a for a, _ in rows]), np.concatenate([b for _, b in rows]), []
        for a in range(3):
            for i in range(m):
                j = (i + 1) % m
                F += [(a * m + i, (a + 1) * m + i, (a + 1) * m + j), (a * m + i, (a + 1) * m + j, a * m + j)]
        F = np.array(F)
        tri = V[F]; fn = np.cross(tri[:, 1] - tri[:, 0], tri[:, 2] - tri[:, 0])
        if np.sum(fn * N[F].mean(1)) < 0: F = F[:, ::-1]
        put(part, rim or mat, V, N, F)


# ------------------------------------------------------------ 基本形体

def loft(part, mat, rings, smooth=True, close=True, cap=True):
    """一串同样点数的圈连成的形体"""
    rings = [np.asarray(q, float) for q in rings]
    m = len(rings[0])
    V = np.concatenate(rings)
    F = []
    for a in range(len(rings) - 1):
        for i in range(m if close else m - 1):
            j = (i + 1) % m
            F += [(a * m + i, a * m + j, (a + 1) * m + j), (a * m + i, (a + 1) * m + j, (a + 1) * m + i)]
    if cap and close:
        for a in (0, len(rings) - 1): F += [(a * m, a * m + i, a * m + i + 1) if a else (a * m, a * m + i + 1, a * m + i) for i in range(1, m - 1)]
    F = np.array(F)
    c = V.mean(0)
    tri = V[F]; fn = np.cross(tri[:, 1] - tri[:, 0], tri[:, 2] - tri[:, 0])
    if np.sum(fn * (tri.mean(1) - c)) < 0: F = F[:, ::-1]; fn = -fn
    if smooth is True: flat_or(part, mat, V, F, fn, 38)
    else: flat_or(part, mat, V, F, fn, smooth or 1)


def flat_or(part, mat, V, F, fn, deg):
    """按折角算法线：小于 deg 的边算圆滑，大的保持棱角"""
    ln = np.linalg.norm(fn, axis=1); keep = ln > 1e-10
    F, fn, ln = F[keep], fn[keep], ln[keep]
    un = fn / ln[:, None]
    key = {}
    for i, p in enumerate(np.round(V, 5)): key.setdefault(tuple(p), []).append(i)
    at = {}
    ids = np.array([key[tuple(p)][0] for p in np.round(V, 5)])
    for t, f in enumerate(F):
        for i in f: at.setdefault(ids[i], []).append(t)
    co = math.cos(math.radians(deg))
    out, on, of, seen = [], [], [], {}
    for t, f in enumerate(F):
        q = []
        for i in f:
            near = [k for k in at[ids[i]] if np.dot(un[k], un[t]) > co]
            n = np.sum(fn[near], 0); n /= max(np.linalg.norm(n), 1e-9)
            k = (ids[i],) + tuple(np.round(n, 2))
            if k not in seen: seen[k] = len(out); out.append(V[i]); on.append(n)
            q.append(seen[k])
        of.append(q)
    put(part, mat, np.array(out), np.array(on), np.array(of))


def box(part, mat, c, size, chamfer=.01, rot=None, taper=1.):
    x, y, z = np.array(size) / 2; q = min(chamfer, x * .49, y * .49, z * .49)
    def ring(zz, ins, k):
        a, b = (x - ins) * k, (y - ins) * k
        return [(a - q, -b, zz), (a, -b + q, zz), (a, b - q, zz), (a - q, b, zz), (-a + q, b, zz), (-a, b - q, zz), (-a, -b + q, zz), (-a + q, -b, zz)]
    r = [np.array(ring(-z, q, 1)), np.array(ring(-z + q, 0, 1)), np.array(ring(z - q, 0, taper)), np.array(ring(z, q, taper))]
    if rot is not None: r = [a @ np.array(rot).T for a in r]
    loft(part, mat, [a + np.array(c) for a in r], smooth=20)


def rotx(a): c, s = math.cos(a), math.sin(a); return [[1, 0, 0], [0, c, -s], [0, s, c]]
def roty(a): c, s = math.cos(a), math.sin(a); return [[c, 0, s], [0, 1, 0], [-s, 0, c]]
def rotz(a): c, s = math.cos(a), math.sin(a); return [[c, -s, 0], [s, c, 0], [0, 0, 1]]


def tube(part, mat, pts, r, n=10):
    pts = np.array(pts, float); rings = []
    for i, p in enumerate(pts):
        t = pts[min(i + 1, len(pts) - 1)] - pts[max(i - 1, 0)]; t /= np.linalg.norm(t)
        a = np.cross(t, [0, 0, 1.]) if abs(t[2]) < .9 else np.cross(t, [1., 0, 0]); a /= np.linalg.norm(a); b = np.cross(t, a)
        q = r[i] if isinstance(r, (list, tuple)) else r
        rings.append([p + (a * math.cos(k * 2 * math.pi / n) + b * math.sin(k * 2 * math.pi / n)) * q for k in range(n)])
    loft(part, mat, rings)


def spin(part, mat, prof, n=40, c=(0, 0, 0), deg=35, axis='x'):
    """绕横轴转一圈的形体，prof 是（横向，半径）"""
    rings = []
    for a, r in prof:
        q = [(a, r * math.cos(k * 2 * math.pi / n), r * math.sin(k * 2 * math.pi / n)) for k in range(n)]
        if axis == 'y': q = [(y, x, z) for x, y, z in q]
        rings.append(np.array(q) + np.array(c))
    loft(part, mat, rings, smooth=deg, cap=False)


def cabin():
    """车内：地板、中控台、座椅、方向盘"""

    box('body', 'inside', (0, -.60, .52), (1.50, 3.05, .10), .02)
    box('body', 'inside', (0, .905, .93), (1.60, .34, .42), .06)
    box('body', 'inside', (0, .30, .72), (.34, 1.20, .34), .05)
    box('body', 'black', (-.05, .715, 1.150), (1.36, .030, .150), .012, rotx(-.12))
    for x in (-.40, .40):
        for y, back in ((.02, 0), (-.92, 1)):
            if back and x > 0: continue
            w_ = .54 if not back else 1.36
            cx = x if not back else 0
            box('body', 'seat', (cx, y, .80), (w_, .54, .18), .06)
            box('body', 'seat', (cx, y - .30, 1.13), (w_, .15, .62), .06, rotx(-.20))
            for hx in ([cx] if not back else [-.42, .42]): box('body', 'seat', (hx, y - .395, 1.52), (.27, .10, .17), .04, rotx(-.14))
    a = np.linspace(0, 2 * math.pi, 25)[:-1]
    ring = [np.array([(-.40 + (.185 + .016 * math.cos(b)) * math.cos(t), .016 * math.sin(b), (.185 + .016 * math.cos(b)) * math.sin(t)) for b in np.linspace(0, 2 * math.pi, 7)[:-1]]) for t in a]
    rm = np.array(rotx(.42)).T
    ring = [(q - np.array([-.40, 0, 0])) @ rm for q in ring]
    loft('steer', 'black', ring + [ring[0]], smooth=60, cap=False)
    box('steer', 'black', (0, 0, 0), (.34, .03, .045), .01, rotx(.42)); box('steer', 'black', (0, .012, -.02), (.12, .05, .12), .02, rotx(.42))


def under(AX, R):
    """底盘和传动，透视时才看得清"""

    for s in (1, -1):
        box('chassis', 'chassis', (s * .43, 0, .47), (.075, 4.30, .115), .014)
    for y in (2.05, 1.05, .2, -.75, -1.9): box('chassis', 'chassis', (0, y, .47), (.82, .075, .075), .012)
    spin('chassis', 'engine', [(.0, .001), (.0, .19), (.02, .20), (.45, .20), (.47, .19), (.47, .001)], 8, (0, 1.17, .76), 30, 'y')
    box('chassis', 'engine', (0, 1.40, .78), (.40, .50, .40), .05); box('chassis', 'engine', (0, 1.40, 1.00), (.30, .46, .06), .02)
    spin('chassis', 'motor', [(0, .001), (0, .185), (.015, .195), (.12, .195), (.135, .185), (.135, .001)], 28, (0, .90, .62), 35, 'y')
    spin('chassis', 'chassis', [(0, .001), (0, .10), (.30, .16), (.62, .165), (.64, .001)], 20, (0, .28, .60), 35, 'y')
    box('chassis', 'battery', (0, -.98, .52), (.74, .98, .19), .03)
    for k in range(5): box('chassis', 'chrome', (0, -1.38 + k * .20, .617), (.70, .012, .006), .001)
    for c, lock in ((AX, 'lockF'), (-AX, 'lockR')):
        for q in (lock,):
            rings = [[(r * math.cos(t), c + .0 + y, .42 + r * math.sin(t)) for t in np.arange(20) * 2 * math.pi / 20] for y, r in ((-.17, .03), (-.15, .085), (-.06, .135), (.05, .135), (.12, .10), (.14, .03))]
            loft('chassis', q, rings, smooth=45)
        tube('chassis', 'drive', [(-.72, c, R), (-.30, c, .41), (-.12, c, .42)], .032); tube('chassis', 'drive', [(.12, c, .42), (.30, c, .41), (.72, c, R)], .032)
        for s in (1, -1): tube('chassis', 'chassis', [(s * .60, c, R - .02), (s * .43, c + .28, .47)], .024, 6); tube('chassis', 'chassis', [(s * .60, c, R - .02), (s * .43, c - .28, .47)], .024, 6)
    rings = [[(.0 + r * math.cos(t), y, .47 + r * math.sin(t)) for t in np.arange(20) * 2 * math.pi / 20] for y, r in ((-.10, .03), (-.08, .10), (.0, .135), (.13, .125), (.20, .06))]
    loft('chassis', 'lockC', rings, smooth=45)
    tube('chassis', 'drive', [(0, -.10, .46), (0, -.70, .40), (0, -1.28, .42)], .030); tube('chassis', 'drive', [(.05, .10, .44), (.10, .70, .42), (.02, 1.30, .42)], .026)
    tube('chassis', 'chassis', [(.20, .9, .40), (.30, .2, .38), (.32, -1.2, .38), (.34, -1.65, .40), (.36, -2.2, .40)], .035, 8)
