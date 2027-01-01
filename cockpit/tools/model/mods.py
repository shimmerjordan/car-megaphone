"""坦克 400 的改装件：钢杠、绞盘、行李架、长条灯、侧边帐、涉水喉、宽轮眉、侧踏、散热口、外挂箱、侧梯、越野胎、天线。

都是照着 model.bin 的车身表面自己画的，没有用谁的模型和图，不带牌子。一样一个字母，写在每块网格的 opt 里，网页上单独开关（见 web/js/car3d.js）。

用法：blender -b --factory-startup -t 4 -P tools/model/mods.py -- web/models/tank400/model.bin web/models/tank400/mods.bin [只做哪几个字母]
model.bin 的外形改了，要重新跑一遍。
坐标：x 向右，y 向前，z 向上，单位米，两轴中点是 0，地面 z=0。导出时换成网页用的。
"""
import json, math, os, struct, sys, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import bmesh
import numpy as np
from mathutils import Vector
from mathutils.bvhtree import BVHTree
from mathutils.geometry import delaunay_2d_cdt
import pack, shape

SRC, OUT, *REST = sys.argv[sys.argv.index('--') + 1:]; T0 = time.time()
say = lambda *m: print(f'[{time.time() - T0:5.1f}s]', *m, flush=True)
A = np.array
AX, TRACK = 1.41, .795                          # 前后轴到中点，轮子中心到车中线
TYRE, UP = .445, .075                           # 越野胎的半径；装上以后车身一共抬多少


# ------------------------------------------------------------ 原车：表面在哪儿

def read(path):
    b = open(path, 'rb').read(); n = struct.unpack('<I', b[4:8])[0]; h = json.loads(b[8:8 + n]); v = 8 + n; i = v + sum(m['v'] * (16 if m.get('uv') else 12) for m in h['mesh']); out = []
    for m in h['mesh']:
        st = 16 if m.get('uv') else 12; p = np.frombuffer(b, np.uint8, m['v'] * st, v).reshape(-1, st)[:, :6].copy().view('<i2') * 1e-4; f = np.frombuffer(b, '<u2', m['i'], i).reshape(-1, 3).astype(int)
        if m['part'] != 'wheel': p = p + A(h['pivot'].get(m['part'], [0, 0, 0]))
        out.append((m['part'], m['mat'], np.stack([p[:, 0], -p[:, 2], p[:, 1]], -1), f)); v += m['v'] * st; i += m['i'] * 2 + m['i'] % 2 * 2
    return h, out


def tree(l):
    P, F, k = [], [], 0
    for p, f in l: P.append(p); F.append(np.asarray(f) + k); k += len(p)
    return BVHTree.FromPolygons(np.concatenate(P).tolist(), np.concatenate(F).tolist(), all_triangles=True)


HEAD, STOCK = read(SRC); PIVOT = {k: A([p[0], -p[2], p[1]]) for k, p in HEAD['pivot'].items()}
CAR = tree([(p, f) for pt, m, p, f in STOCK if pt not in ('wheel', 'chassis', 'steer')])


def hit(o, d, t=CAR):
    h = t.ray_cast(Vector(o), Vector(d).normalized()); return None if h[0] is None else A(h[0])


def side(s, y, z):
    """车身侧面离中线多远。s 是 1 右边，-1 左边。轮拱里面量不到，给 None"""
    h = hit((s * 3, y, z), (-s, 0, 0)); return None if h is None or abs(h[0]) < .6 else abs(h[0])


def top(x, y): return hit((x, y, 4), (0, 0, -1))[2]
def nose(x, z): return hit((x, 5, z), (0, -1, 0))[1]
def back(x, z): return hit((x, -5, z), (0, 1, 0))[1]


# ------------------------------------------------------------ 造型

# 做好的块：[字母, 部件, 材质, 点, 法线, 三角]。材质后面写 *.3 是压暗成三成，孔和缝用：少一种材质，车上就少画一次
PIECES = []; OPT = ''; PART = 'body'


def put(part, mat, v, n, f): PIECES.append([OPT, part, mat, np.asarray(v, float), np.asarray(n, float), np.asarray(f, int)])


shape.put = put


def part(opt, name='body'):
    global OPT, PART
    OPT, PART = opt, name


def mirrored(f):
    """右边做好，左边照着翻过去"""
    k = len(PIECES); f()
    for o, p, m, v, n, t in PIECES[k:]: PIECES.append([o, p, m, v * [-1, 1, 1], n * [-1, 1, 1], t[:, ::-1]])


def emit(mat, V, F, deg=50):
    """算好法线放进去。折角小于 deg 的当圆滑的，按面积加权：倒了角的大平面还是平的，只有那条倒角看着是圆的"""
    V, F = np.asarray(V, float), np.asarray(F, int); t = V[F]; shape.flat_or(PART, mat, V, F, np.cross(t[:, 1] - t[:, 0], t[:, 2] - t[:, 0]), deg)


def solid(mat, V, polys, bevel=.006, deg=50, sharp=25, keep=None):
    """实心的多面体，凸的棱都倒一刀。keep(棱的中点) 说不倒就不倒"""
    bm = bmesh.new(); vs = [bm.verts.new(p) for p in V]
    for p in polys: bm.faces.new([vs[i] for i in p])
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces); bm.normal_update()
    if bevel:
        mid = lambda e: (A(e.verts[0].co) + A(e.verts[1].co)) / 2
        cut = [e for e in bm.edges if e.is_convex and e.calc_face_angle(0) > math.radians(sharp) and not (keep and keep(mid(e)))]
        bmesh.ops.bevel(bm, geom=cut, offset=bevel, offset_type='OFFSET', segments=1, profile=.5, affect='EDGES', clamp_overlap=False)
    bmesh.ops.triangulate(bm, faces=bm.faces); bm.verts.index_update()
    V, F = A([tuple(v.co) for v in bm.verts]), A([[v.index for v in f.verts] for f in bm.faces]); bm.free()
    # 倒角出来的先后每次不一样，排一下，同样的脚本做出来的文件才一个字节都不差
    o = np.lexsort(V.round(6).T); F = np.argsort(o)[F]; F = np.stack([np.roll(f, -f.argmin()) for f in F]); emit(mat, V[o], F[np.lexsort(F.T)], deg)


def block(mat, rings, bevel=.006, deg=50, **k):
    """几圈同样点数的轮廓连成的实心体"""
    m, n = len(rings[0]), len(rings); wall = [[a * m + i, a * m + (i + 1) % m, (a + 1) * m + (i + 1) % m, (a + 1) * m + i] for a in range(n - 1) for i in range(m)]
    solid(mat, np.concatenate([A(r, float) for r in rings]), [list(range(m))[::-1], list(range((n - 1) * m, n * m))] + wall, bevel, deg, **k)


def box(mat, c, size, bevel=.006, rot=None, taper=1., **k):
    x, y, z = A(size) / 2; r = A(rot) if rot is not None else np.eye(3); sq = lambda q, h: A([(a * x * q, b * y * q, h) for a, b in ((-1, -1), (1, -1), (1, 1), (-1, 1))]) @ r.T + A(c)
    block(mat, [sq(1, -z), sq(taper, z)], bevel, **k)


def rows(mat, R, close=False, caps=(0, 0), deg=50, flip=False):
    """一排排点连成的面。一排里从前往后、排与排从下往上，正面朝右。close 每排首尾相接，caps 两头封不封"""
    m, n = len(R[0]), len(R); F = []
    for a in range(n - 1):
        for i in range(m if close else m - 1): j = (i + 1) % m; F += [(a * m + i, a * m + j, (a + 1) * m + j), (a * m + i, (a + 1) * m + j, (a + 1) * m + i)]
    if caps[0]: F += [(0, i + 1, i) for i in range(1, m - 1)]
    if caps[1]: F += [((n - 1) * m, (n - 1) * m + i, (n - 1) * m + i + 1) for i in range(1, m - 1)]
    F = A(F); emit(mat, np.concatenate([A(r, float) for r in R]), F[:, ::-1] if flip else F, deg)


def bend(pts, r, seg=3):
    """折线的拐角换成弧。点可以带第四个数，单独指定这个弯的半径"""
    P = [A(p[:3], float) for p in pts]; out = [P[0]]
    for i in range(1, len(P) - 1):
        u, v = P[i - 1] - P[i], P[i + 1] - P[i]; lu, lv = np.linalg.norm(u), np.linalg.norm(v); u, v = u / lu, v / lv; half = math.acos(np.clip(u @ v, -1, 1)) / 2; q = pts[i][3] if len(pts[i]) > 3 else r
        if q < 1e-4 or half > 1.55: out.append(P[i]); continue
        d = min(q / math.tan(half), lu * .48, lv * .48); q = d * math.tan(half); c = P[i] + (u + v) / np.linalg.norm(u + v) * q / math.sin(half); s, e = P[i] + u * d - c, P[i] + v * d - c; w = math.pi - 2 * half
        out += [c + (s * math.sin((1 - t) * w) + e * math.sin(t * w)) / math.sin(w) for t in np.linspace(0, 1, seg + 1)]
    return A(out + [P[-1]])


def ribs(P, prof, up=(0, 0, 1)):
    """截面沿折线排开，拐角处斜着切。截面里的点是（路径左手边多远，up 那边多远），可以每一站给一个"""
    P = A(P, float); n = len(P); d = np.diff(P, axis=0); d /= np.linalg.norm(d, axis=1, keepdims=True); prof = prof if np.ndim(prof[0]) > 1 else [prof] * n; out = []
    for i in range(n):
        p, q = d[max(i - 1, 0)], d[min(i, n - 2)]; t = (p + q) / np.linalg.norm(p + q); a = np.cross(up, t); a /= np.linalg.norm(a); b = np.cross(t, a); w = q - p; l = np.linalg.norm(w)
        if l > 1e-6: w = w / l; k = 1 / max(.4, math.sqrt((1 + p @ q) / 2)) - 1; a, b = a + w * (w @ a) * k, b + w * (w @ b) * k
        out.append(A([P[i] + a * x + b * y for x, y in prof[i]]))
    return out


def sweep(mat, pts, prof, r=0., seg=3, up=(0, 0, 1), caps=(1, 1), deg=50):
    """截面沿折线扫过去"""
    rows(mat, ribs(bend(pts, r, seg), prof, up), True, caps, deg)


ring = lambda r, n, a0=0.: [(r * math.cos(a0 + k * 2 * math.pi / n), r * math.sin(a0 + k * 2 * math.pi / n)) for k in range(n)]


def pipe(mat, pts, r, n=8, turn=0., seg=3, **k): sweep(mat, pts, ring(r, n, math.pi / n), turn, seg, **k)


def basis(n, up=(0, 0, 1)):
    """站在外面朝着它看：右、上、朝外"""
    n = A(n, float) / np.linalg.norm(n); u = np.cross(up, n); u /= np.linalg.norm(u); return u, np.cross(n, u), n


def turn(mat, c, n, prof, k=16, up=(0, 0, 1), deg=40, arc=None):
    """绕朝外的轴 n 转出来的形体。prof 是（沿轴多远，半径），从里面沿外壁走到顶上再收进来；半径 0 收成一个点。arc 只做一段"""
    u, v, w = basis(n, up); an = np.linspace(arc[0], arc[1], k) if arc else np.arange(k) * 2 * math.pi / k; V, R, F = [], [], []
    for h, r in prof: R.append(len(V)); V += [A(c) + w * h + (u * math.cos(a) + v * math.sin(a)) * r for a in an]
    for p, q in zip(R, R[1:]):
        for i in range(k - 1 if arc else k): j = (i + 1) % k; F += [(p + i, p + j, q + j), (p + i, q + j, q + i)]
    emit(mat, V, F, deg)


def inset(q, d):
    """逆时针的轮廓往里收 d"""
    a, b = q - np.roll(q, 1, 0), np.roll(q, -1, 0) - q; a, b = a / np.linalg.norm(a, axis=1, keepdims=True), b / np.linalg.norm(b, axis=1, keepdims=True)
    na, nb = np.stack([-a[:, 1], a[:, 0]], -1), np.stack([-b[:, 1], b[:, 0]], -1); m = na + nb; return q + m * (d / np.maximum((m * na).sum(1), .35))[:, None]


def plate(mat, P, poly, t=.02, bevel=.005, holes=(), r=0., seg=2, rear=False, deg=50):
    """一块板：poly 轮廓，holes 开孔，t 厚，朝外那面的边倒一刀，rear 背面也要。P(右, 上, 外) 给出空间里的点，见 flat"""
    L = [shape.rounded(q, r, seg) if r else A(q, float)[:, :2] for q in (poly, *holes)]; L = [q if (shape.area(q) > 0) == (i == 0) else q[::-1] for i, q in enumerate(L)]; I = [inset(q, bevel) for q in L]
    at = lambda q, w: A([P(a, b, w) for a, b in q]); V, F, k = [], [], 0

    def face(loops, w, back):
        nonlocal k
        e, m = [], 0
        for q in loops: e += [(m + i, m + (i + 1) % len(q)) for i in range(len(q))]; m += len(q)
        v, _, f, *_ = delaunay_2d_cdt([Vector(p) for p in np.concatenate(loops)], e, [], 0, 1e-7); v = A([tuple(p) for p in v]); f = A([x for x in f if len(x) == 3]); c = v[f].mean(1); ok = shape.inside(c, loops[0])
        for q in loops[1:]: ok &= ~shape.inside(c, q)
        f = f[ok]; x, y = v[f[:, 1]] - v[f[:, 0]], v[f[:, 2]] - v[f[:, 0]]; cw = (x[:, 0] * y[:, 1] - x[:, 1] * y[:, 0] < 0) != back; f[cw] = f[cw][:, ::-1]; V.append(at(v, w)); F.append(f + k); k += len(v)
    face(I, 0, False)
    if rear: face(L, -t, True)
    for q, i in zip(L, I):
        m = len(q); j = np.arange(m); n = (j + 1) % m
        for a, b, wa, wb in ((i, q, 0, -bevel), (q, q, -bevel, -t)): V += [at(a, wa), at(b, wb)]; F.append(np.concatenate([np.stack([j, j + m, n + m], -1), np.stack([j, n + m, n], -1)]) + k); k += 2 * m
    emit(mat, np.concatenate(V), np.concatenate(F), deg)


def flat(c, n, up=(0, 0, 1)):
    """以 c 为原点、朝 n 的平面"""
    u, v, w = basis(n, up); c = A(c, float); return lambda a, b, d=0.: c + u * a + v * b + w * d


def bolt(c, n, r=.0115, h=.007, k=6, mat='drive', flat=False):
    """螺钉。只有几个像素大，圆头的六个面就够；flat 是平头六角的"""
    turn(mat, c, n, [(0, r), (h, r * .8), (h, 0)] if flat else [(0, r), (h, 0)], k, up=(0, .1, 1) if abs(A(n)[2]) < .9 else (0, 1, 0), deg=30 if flat else 180)


def smooth(q, n):
    """过这几个点的光滑曲线，匀着取 n 个点"""
    q = A(q, float); p = np.concatenate([[2 * q[0] - q[1]], q, [2 * q[-1] - q[-2]]]); t = np.linspace(0, 1, 8, endpoint=False)[:, None]
    l = np.concatenate([((2 * b) + (c - a) * t + (2 * a - 5 * b + 4 * c - d) * t ** 2 + (3 * b - a - 3 * c + d) * t ** 3) / 2 for a, b, c, d in zip(p, p[1:], p[2:], p[3:])] + [q[-1:]])
    s = np.r_[0, np.cumsum(np.linalg.norm(np.diff(l, axis=0), axis=1))]; return np.stack([np.interp(np.linspace(0, s[-1], n), s, x) for x in l.T], -1)


# ------------------------------------------------------------ b 钢前杠和绞盘

def front_bumper():
    part('b')
    # 杠体：中间矮，两边翼板高，从中间往外走
    mid = [(-.17, .430), (-.032, .500), (0, .568), (0, .694), (-.028, .734), (-.15, .742)]      # .34 那一站是给明暗用的：.455 那站埋在立柱里，是黑的
    half = [((.340, 2.478), mid), ((.455, 2.478), mid),
            ((.520, 2.440), [(-.17, .465), (-.036, .540), (0, .606), (0, .800), (-.034, .850), (-.18, .874)]),
            ((.900, 2.172), [(-.15, .500), (-.036, .566), (0, .628), (0, .806), (-.034, .853), (-.13, .874)]),
            ((.974, 2.055), [(-.08, .530), (-.030, .588), (0, .642), (0, .806), (-.030, .852), (-.08, .870)]),
            ((.988, 1.886), [(-.06, .560), (-.025, .606), (0, .652), (0, .806), (-.028, .850), (-.06, .866)])]
    st = [((-x, y), q) for (x, y), q in half[::-1]] + half
    block('steel', ribs([(x, y, 0) for (x, y), _ in st], [q for _, q in st]), .010)

    def right():
        # 立柱：贴着中段正面往上，到格栅前面往后靠
        side2 = [(2.40, .462), (2.452, .468), (2.500, .535), (2.500, .742), (2.404, 1.090), (2.350, 1.082), (2.418, .760), (2.40, .70)]
        block('steel', [[(x, y, z) for y, z in side2] for x in (.400, .458)], .007)
        # 雾灯
        n = (.576, .817, 0); c = A([.712, 2.306, .712]); turn('plastic*.6', c, n, [(0, .076), (.018, .076), (.022, .070), (.022, .060), (.008, .056)], 16); turn('drive', c, n, [(.0215, .0665), (.027, .063), (.0215, .0575)], 16); turn('low', c, n, [(.009, .0575), (.016, 0)], 16, deg=180)
        for a, b in ((-.150, .052), (-.150, -.046), (.150, .052), (.150, -.046)): bolt(c + basis(n)[0] * a + A([0, 0, b]), n)
        # 拖车耳和红色卸扣
        plate('steel', flat((.345, 2.50, .545), (1, 0, 0)), [(-.05, -.045), (.03, -.045), (.055, -.02), (.055, .02), (.03, .045), (-.05, .045)], .030, .004, rear=True)
        shackle((.345 - .015, 2.528, .545))
    mirrored(right)
    pipe('steel', [(-.429, 2.377, 1.060), (-.429, 2.357, 1.172), (.429, 2.357, 1.172), (.429, 2.377, 1.060)], .025, 8, .075, up=(0, 1, 0), caps=(0, 0))
    winch()
    # 底下的护板
    plate('drive', lambda a, b, d: A([a, 2.452 - .88 * b + .42 * d, .492 - .40 * b - .9 * d]), [(-.40, 0), (.40, 0), (.33, .27), (-.33, .27)], .012, .004, r=.02)


def shackle(c, s=1.):
    """卸扣：一根弯成马蹄形的圆钢，两头一根横销"""
    c = A(c); q = [(-.030, 0), (-.034, -.045), (-.044, -.082), (-.026, -.116), (.026, -.116), (.044, -.082), (.034, -.045), (.030, 0)]
    pipe('caliper', [c + A([x * s, .010 - z * .25 * s, z * s]) for x, z in q], .0115 * s, 6, up=(0, 1, .25)); turn('caliper', c + A([-.046 * s, .010, 0]), (1, 0, 0), [(0, 0), (0, .016), (.092 * s, .016), (.092 * s, 0)], 6)


def winch():
    y, z = 2.432, .806
    for s in (1, -1): turn('steel', (s * .165, y, z), (s, 0, 0), [(0, .066), (.022, .066), (.027, .058), (.060, .058), (.066, .067), (.172, .067), (.182, .056), (.182, .0)], 12)
    turn('drive', (-.166, y, z), (1, 0, 0), [(.332 * k / 10, .048 - .006 * (k % 2)) for k in range(11)], 7, arc=(-.6, 2.4), deg=70)
    pipe('steel', [(-.17, y + .052, z + .052), (.17, y + .052, z + .052)], .009, 5, caps=(0, 0))
    plate('drive', flat((0, 2.492, .632), (0, 1, 0)), [(-.135, -.040), (.135, -.040), (.135, .040), (-.135, .040)], .014, .005, [[(-.085, -.014), (.085, -.014), (.085, .014), (-.085, .014)]], r=.012)
    plate('plastic*.3', flat((0, 2.482, .632), (0, 1, 0)), [(-.09, -.018), (.09, -.018), (.09, .018), (-.09, .018)], .004, .001)
    pipe('drive', [(-.02, 2.484, .632), (-.05, 2.508, .630), (-.19, 2.524, .600), (-.305, 2.540, .540)], .0065, 5, .03, 2); pipe('caliper', [(-.300, 2.542, .545), (-.318, 2.546, .520), (-.345, 2.548, .505), (-.366, 2.548, .520), (-.360, 2.546, .548)], .010, 5, .015, 2)


front_bumper()


# ------------------------------------------------------------ f 宽轮眉

# 轮拱开口的边（前后，高），从后往前量的右边；宽度：每个点往外盖多少
ARCH_F = [(.905, .500), (.918, .600), (.945, .705), (.985, .815), (1.055, .898), (1.150, .932), (1.400, .942), (1.640, .926), (1.755, .880), (1.822, .800), (1.850, .690), (1.864, .500)]
ARCH_R = [(-1.890, .480), (-1.868, .590), (-1.848, .700), (-1.822, .830), (-1.755, .912), (-1.660, .946), (-1.440, .950), (-1.200, .944), (-1.105, .890), (-1.040, .795), (-.992, .685), (-.955, .530)]


def flare(arch, wide, lip, n=16):
    q = smooth(arch, n); d = np.gradient(q, axis=0); d /= np.linalg.norm(d, axis=1, keepdims=True); o = np.stack([-d[:, 1], d[:, 0]], -1); o *= np.sign((o * (q - q.mean(0))).sum(1))[:, None]; R = []
    wide = np.interp(np.arange(n), np.linspace(0, n - 1, len(wide)), wide)[:, None]; lip = np.interp(np.arange(n), np.linspace(0, n - 1, len(lip)), lip)
    edge = q + o * wide; x = A([side(1, *e) for e in edge]); x = np.convolve(np.pad(x, 1, 'edge'), [.25, .5, .25], 'valid').clip(x - .006, x + .02); put3 = lambda yz, x: np.c_[x, yz]
    face = lambda k: (edge + (q - edge) * k, x + .018 + (lip - x - .018) * k ** .8)
    R = [put3(edge + o * .004, x - .012), put3(edge, x + .008), put3(edge - o * .009, x + .018), put3(*face(.55)), put3(*face(.93)), put3(q - o * .010, lip - .010), put3(q - o * .012, lip - .075)]
    rows('plastic', np.swapaxes(A(R), 0, 1), caps=(1, 1))
    for k in np.linspace(.7, n - 1.7, 8):
        i = int(k); w = k - i; c = [(1 - w) * r[i] + w * r[i + 1] for r in (R[2], R[3], A(R[2]))]; m = c[0] * .52 + c[1] * .48; u = R[2][i + 1] - R[2][i]; h = np.cross(u, c[1] - c[0]); h *= np.sign(h[0]); bolt(m - h / np.linalg.norm(h) * .001, h)


def liner():
    """原车前轮拱是空的，平着看能看到对面：两个前轮拱里各补一块黑板，轮子打满也碰不到"""
    emit('plastic*.3', [(.50, 1.00, .70), (.50, 1.84, .70), (.50, 1.84, .935), (.50, 1.00, .935)], [(0, 1, 2), (0, 2, 3)])


def flares():
    part('f'); liner()
    flare(ARCH_F, (.070, .072, .085, .080, .070), (.975, .992, .992, .985, .965))
    flare(ARCH_R, (.080, .085, .085, .060, .048), (.975, 1.005, 1.008, 1.004, .982))


mirrored(flares)


# ------------------------------------------------------------ t 越野胎：轮子中心在原点，外侧朝 +x

def wheel():
    part('t', 'wheel'); X, n = (1, 0, 0), 24; R, W = TYRE, .150
    at = lambda x, r, a: A([x, r * math.cos(a), r * math.sin(a)])
    # 胎体
    turn('tyre', (0, 0, 0), X, [(-.120, .252), (-.150, .335), (-.136, R - .030), (-.120, R - .020), (.120, R - .020), (.138, R - .032), (.152, .345), (.146, .285), (.128, .250)], n, deg=45)
    # 花纹：两边的肩块往侧面包下来，中间两排斜的
    m = 18; p = 2 * math.pi / m
    for k in range(m):
        for s, off in ((1, 0), (-1, .5)):
            a0 = (k + off) * p; w = .31 * p; deep = .372 if k % 2 else .395; low = R - .024
            sec = [(.052, low), (.050, R), (.122, R - .002), (.148, R - .026), (.163, deep + .008), (.152, deep)] if s > 0 else [(.052, low), (.050, R), (.130, R - .004), (.158, deep)]; tw = [-.10, -.10, .0, .03, .03, .03]
            lo, hi = [[at(s * x, r, a0 + e * w + t * p * s) for (x, r), t in zip(sec, tw)] for e in (-1, 1)]; lo, hi = (A(hi), A(lo)) if s > 0 else (A(lo), A(hi))
            V = np.concatenate([lo, hi]); c = len(sec); F = [(i, i + 1, c + i + 1) for i in range(c - 1)] + [(i, c + i + 1, c + i) for i in range(c - 1)] + [(0, i + 1, i) for i in range(1, c - 1)][::1] + [(c, c + i, c + i + 1) for i in range(1, c - 1)]; emit('tyre', V, F, 30)
            a1 = (k + off + .5) * p; x0, x1 = s * .006, s * .046; h = [at(x0, R - .001, a1 - .24 * p), at(x1, R - .001, a1 - .30 * p + .10 * p), at(x1, R - .001, a1 + .30 * p + .10 * p), at(x0, R - .001, a1 + .24 * p)]; g = [v * [1, (R - .024) / R, (R - .024) / R] for v in h]; f = [(0, 1, 2), (0, 2, 3)] + [t for i in range(4) for t in ((i, 4 + i, 4 + (i + 1) % 4), (i, 4 + (i + 1) % 4, (i + 1) % 4))]; f = A(f); emit('tyre', h + g, f if s > 0 else f[:, ::-1], 30)
    # 轮圈：外面一道压环带螺钉，里面很深，八根辐条
    turn('rim', (0, 0, 0), X, [(.128, .252), (.150, .250), (.156, .244), (.156, .224), (.148, .218), (.070, .212), (.020, .200)], n, deg=40)
    for k in range(12): a = (k + .5) * math.pi / 6; bolt(at(.1555, .234, a), X, .0085, .007, 5)
    for k in range(8):
        a = k * math.pi / 4; c, s = math.cos(a), math.sin(a); spin = lambda x, r, t: A([x, r * c - t * s, r * s + t * c]); R_ = []
        for r, x, w, d in ((.070, .100, .030, .05), (.150, .088, .024, .045), (.216, .096, .034, .04)): R_.append([spin(x - d, r, -w), spin(x - .010, r, -w), spin(x, r, -w * .55), spin(x, r, w * .55), spin(x - .010, r, w), spin(x - d, r, w)])
        rows('rim', R_, deg=50, flip=True)
    turn('rim', (0, 0, 0), X, [(.04, .092), (.096, .088), (.104, .080), (.104, .046), (.128, .042), (.134, .034), (.134, 0)], 16, deg=40)
    for k in range(6): a = (k + .5) * math.pi / 3; bolt(at(.103, .065, a), X, .0095, .016, flat=True)
    turn('drive', (0, 0, 0), X, [(.000, .175), (.004, .175), (.004, .085)], 16)


wheel(); part('t'); mirrored(liner)


# ------------------------------------------------------------ h 钢后杠

def about(f):
    """照着车头的样子做，再整个转到车尾"""
    k = len(PIECES); f()
    for q in PIECES[k:]: q[3], q[4] = q[3] * [-1, -1, 1], q[4] * [-1, -1, 1]


def rear_bumper():
    part('h'); low, high = [(-.14, .440), (-.036, .468), (0, .512), (0, .664), (-.024, .688), (-.15, .690)], [(-.14, .440), (-.036, .468), (0, .512), (0, .728), (-.026, .756), (-.13, .760)]; side2 = [(-.07, .500), (-.030, .522), (0, .556), (0, .728), (-.024, .754), (-.07, .758)]
    half = [((.120, 2.430), low), ((.290, 2.430), high), ((.470, 2.424), high), ((.720, 2.338), high), ((.862, 2.236), high), ((.944, 2.085), side2), ((.966, 1.915), side2)]
    st = [((-x - (.035 if x < .3 else 0), y), q) for (x, y), q in half[::-1]] + half; about(lambda: block('steel', ribs([(x, y, 0) for (x, y), _ in st], [q for _, q in st]), .009))

    def right():
        # 两角的踏板，带防滑条
        P = lambda a, b, d: A([a, -2.412 + max(0, a - .46) * .33 + b * .150, .7605 + d]); plate('drive', P, [(.385, .07), (.665, .07), (.665, .60), (.385, .94)], .004, .002)
        for k in range(3): a = .445 + k * .080; sweep('drive', [P(a, .12, .004), P(a, .62, .004)], [(-.010, 0), (.010, 0), (.005, .005), (-.005, .005)], caps=(0, 0))
        # 拖车耳和红色卸扣
        eye = lambda: (plate('steel', flat((.590, 2.425, .530), (1, 0, 0)), [(-.05, -.045), (.03, -.045), (.055, -.02), (.055, .02), (.03, .045), (-.05, .045)], .030, .004, rear=True), shackle((.575, 2.453, .530)))
        about(eye)
    mirrored(right)
    # 车牌、拖车方口和球头
    plate('plate', flat((-.290, -2.438, .578), (0, -1, 0)), [(-.22, -.066), (.22, -.066), (.22, .066), (-.22, .066)], .014, .003); box('steel', (0, -2.395, .415), (.082, .13, .082), 0); box('steel*.15', (0, -2.461, .415), (.056, .008, .056), 0)
    box('steel', (0, -2.515, .405), (.048, .11, .030), 0); turn('drive', (0, -2.545, .420), (0, 0, 1), [(0, .012), (.012, .012), (.026, .026), (.046, .025), (.062, 0)], 8, up=(0, 1, 0), deg=80)


rear_bumper()


# ------------------------------------------------------------ r 车顶平台

def rack():
    part('r'); x, y0, y1, z = .660, -1.78, .285, 1.960
    sweep('steel', [(0, y0, z), (-x, y0, z), (-x, y1, z), (x, y1, z), (x, y0, z), (0, y0, z)], [(-.036, -.021), (-.008, -.021), (0, -.013), (0, .013), (-.008, .021), (-.036, .021)], .09, 2, caps=(0, 0))
    for y in np.linspace(.165, -1.66, 10): sweep('steel', [(-.630, y, z + .008), (.630, y, z + .008)], [(.056, -.008), (.056, .003), (.050, .008), (-.050, .008), (-.056, .003), (-.056, -.008)], caps=(0, 0))

    def right():
        for y in (.06, -.78, -1.60): h = top(.63, y); block('steel', [[(.632 + a * .034 * q, y + b * .062 * q, w) for a, b in ((-1, -1), (1, -1), (1, 1), (-1, 1))] for q, w in ((1, h - .012), (1, h + .006), (.62, z - .019))], 0, deg=20)
        pipe('steel', [(.642, .235, z + .018), (.642, .165, 2.036), (.642, -1.660, 2.036), (.642, -1.730, z + .018)], .0135, 6, .05, seg=2, caps=(0, 0))
        for y in (-.44, -1.05): pipe('steel', [(.642, y, z + .018), (.642, y, 2.034)], .010, 5, up=(0, 1, 0), caps=(0, 0))
    mirrored(right)


rack()


# ------------------------------------------------------------ l 长条灯和两头的小方灯，跟着远光亮

def cells(c, n, w, h, k, d=.006):
    """一排灯珠：每颗一个四面的小尖，灭着的时候也有反光"""
    P = flat(c, n)
    for i in range(k): a, b = (-.5 + i / k) * w + .002, (-.5 + (i + 1) / k) * w - .002; emit('high', [P(a, -h / 2), P(b, -h / 2), P(b, h / 2), P(a, h / 2), P((a + b) / 2, 0, d)], [(0, 1, 4), (1, 2, 4), (2, 3, 4), (3, 0, 4)], 5)


def light_bar():
    part('l'); z = 1.866; X = np.linspace(-.54, .54, 5); bow = lambda x: .482 - .145 * x * x; path = [(x, bow(x), z) for x in X]
    sweep('plastic*.6', path, [(-.076, -.016), (-.058, -.037), (-.008, -.040), (0, -.032), (0, .032), (-.008, .040), (-.058, .037), (-.076, .016)])
    for p, q in zip(path, path[1:]): d = A(q) - A(p); n = A([-d[1], d[0], 0]); cells((A(p) + A(q)) / 2 + n / np.linalg.norm(n) * .004, n, np.linalg.norm(d), .050, 4)

    def right():
        box('plastic*.6', (.549, bow(.55) - .036, z), (.018, .088, .092), .005); h = top(.40, .42); box('steel', (.40, .425, (h + z - .03) / 2 - .004), (.030, .055, z - .03 - h + .012), 0)
        c = A([.632, .408, 1.866]); box('plastic*.6', c, (.084, .066, .084), .008); cells(c + [0, .037, 0], (0, 1, 0), .066, .066, 1, .008); h = top(.632, .40); box('steel', (.632, .398, (h + 1.828) / 2 - .003), (.036, .034, 1.828 - h + .010), 0)
    mirrored(right)


light_bar()


# ------------------------------------------------------------ a 侧边帐：收在袋子里，挂在右边

def awning():
    part('a'); x, z = .778, 1.895; y0, y1 = .105, -1.865; w, h = .066, .058
    sec = lambda g=0., dw=0., dh=0.: [((w + g + dw) * a, (h + g + dh) * b) for a, b in ((1, -.42), (1, .42), (.62, .92), (0, 1), (-.62, .92), (-1, .42), (-1, -.42), (-.62, -.92), (0, -1), (.62, -.92))]
    Y = [y0 - .03, -.33, -.80, -1.32, y1 + .03]; rows('cloth', ribs([(x, y, z) for y in Y], [sec(0, a, b) for a, b in ((0, 0), (.003, -.004), (-.002, .003), (.003, -.003), (0, 0))]), True)
    for a, b in ((y0, y0 - .034), (y1 + .034, y1)): sweep('plastic*.6', [(x, a, z), (x, b, z)], sec(.006))
    for y in (-.20, -.88, -1.56): sweep('plastic*.6', [(x, y + .017, z), (x, y - .017, z)], sec(.005), caps=(0, 0)); bolt((x + w + .005, y, z - .004), (1, 0, 0), .020, .006, 4)
    for y in (-.36, -1.36): h1 = top(.63, y) + .004; sweep('steel', [(.598, y, h1), (.702, y, h1), (.702, y, 1.842)], [(0, -.028), (0, .028), (-.007, .028), (-.007, -.028)], up=(0, 1, 0))


awning()


# ------------------------------------------------------------ s 涉水喉：从翼子板上沿沿着 A 柱上去，门和后视镜转开都碰不到

def snorkel():
    part('s'); st = [(.846, 1.452, 1.203, .018, .022), (.844, 1.400, 1.212, .034, .040), (.843, 1.130, 1.238, .040, .048), (.834, 1.015, 1.288, .040, .044), (.796, .929, 1.381, .033, .035), (.776, .833, 1.449, .031, .032), (.775, .492, 1.690, .031, .032), (.778, .416, 1.749, .031, .033), (.784, .366, 1.806, .032, .036), (.786, .356, 1.885, .032, .038)]
    C = A([s[:3] for s in st]); d = np.gradient(C, axis=0); d[0], d[-1] = C[1] - C[0], (0, 0, 1); R = []
    for c, t, (*_, a, b) in zip(C, d, st): t = A([0, t[1], t[2]]); t /= np.linalg.norm(t); u = A([0, -t[2], t[1]]) * -1; k = min(a, b) * .42; R.append([c + A([p, 0, 0]) + u * q for p, q in ((a, b - k), (a - k, b), (k - a, b), (-a, b - k), (-a, k - b), (k - a, -b), (a - k, -b), (a, k - b))])
    solid('plastic', np.concatenate(R), [list(range(8))[::-1], list(range(72, 80))] + [[8 * i + j, 8 * i + (j + 1) % 8, 8 * i + 8 + (j + 1) % 8, 8 * i + 8 + j] for i in range(9) for j in range(8)], 0, deg=60)
    # 进气头朝前，口上三道横条
    q = [(.300, 1.878), (.392, 1.878), (.432, 1.902), (.446, 1.992), (.424, 2.012), (.318, 2.006), (.288, 1.980), (.284, 1.902)]; block('plastic', [[(x, y, z) for y, z in q] for x in (.736, .836)], .009)
    P = flat((.786, .4405, 1.948), (0, .988, -.154)); plate('plastic*.6', P, [(-.040, -.036), (.040, -.036), (.040, .038), (-.040, .038)], .004, .001)
    for b in (-.022, .001, .024): sweep('plastic', [P(.040, b, .002), P(-.040, b, .002)], [(0, -.004), (.007, -.004), (.007, .002), (0, .004)], up=P(0, 1) - P(0, 0))
    for k in (.18, .80): c = C[5] + (C[6] - C[5]) * k; t = (C[6] - C[5]) / np.linalg.norm(C[6] - C[5]); u = np.cross((1, 0, 0), t); block('steel', [[c + t * e + A([p, 0, 0]) + u * q for p, q in ((-.03, -.035), (.026, -.035), (.0355, -.024), (.0355, .024), (.026, .035), (-.03, .035))] for e in (-.016, .016)], 0, deg=20)


snorkel()


# ------------------------------------------------------------ p 侧踏

def steps():
    part('p'); z = .398; pipe('steel', [(.840, .775, z + .010), (.982, .730, z), (.982, -.795, z), (.840, -.838, z + .010)], .030, 8, .09, seg=2, caps=(0, 0))
    plate('plastic', lambda a, b, d: A([a, b, z + .014 + d]), [(.880, -.700), (.962, -.700), (.962, .640), (.880, .640)], .014, .003)
    for y in (.215, -.515):
        plate('drive', lambda a, b, d: A([a, y + b, z + .019 + d]), [(.888, -.17), (.954, -.17), (.954, .17), (.888, .17)], .005, .002)
        for k in range(4): b = y - .12 + k * .080; sweep('plastic', [(.894, b, z + .019), (.948, b, z + .019)], [(.010, 0), (.005, .005), (-.005, .005), (-.010, 0)], caps=(0, 0))
    for y in (.560, -.060, -.640): box('steel', (.820, y, z - .004), (.300, .050, .030), 0)


mirrored(steps)


# ------------------------------------------------------------ v 机盖散热口：贴着机盖的弧面，跟着机盖一起开

def vents():
    part('v', 'hood'); P = lambda a, b, d: A([a, b, top(a, b) + d]); o = [(.205, 1.400), (.365, 1.360), (.385, 1.700), (.235, 1.755)]; i = [(.232, 1.428), (.340, 1.400), (.357, 1.680), (.257, 1.718)]
    plate('plastic', lambda a, b, d: P(a, b, .012 + d), o, .018, .005, [i], r=.018, seg=1)
    rows('plastic*.3', [[P(.224 + .024 * v + (.124 - .010 * v) * u, 1.416 - .030 * u + (.312 - .012 * u) * v, .0055) for u in (0, .5, 1)] for v in np.linspace(0, 1, 5)])      # 底板分几格，才贴得住机盖的弧面
    for k in range(6):
        b = 1.440 + k * .046; l, r_ = .236 + k * .0042, .338 + k * .0030; V = [P(l, b, .005), P(r_, b - .010, .005), P(r_, b + .018, .005), P(l, b + .028, .005), P(l, b + .004, .0145), P(r_, b - .006, .0145)]; solid('plastic', V, [(0, 1, 5, 4), (4, 5, 2, 3), (0, 4, 3), (1, 2, 5), (0, 3, 2, 1)], 0, deg=20)
    for a, b in ((.226, 1.405), (.352, 1.376), (.370, 1.692), (.246, 1.736)): bolt(P(a, b, .012), (0, 0, 1), .006, .004, 5, 'plastic')


mirrored(vents)


# ------------------------------------------------------------ x 右边车窗外的挂箱，左边的梯子

def case():
    part('x'); q = [(-1.925, 1.428), (-1.345, 1.428), (-1.262, 1.520), (-1.185, 1.738), (-1.880, 1.738)]; out = lambda z: .906 - (z - 1.428) * .17
    block('steel', [[((side(1, y, z) or .78) - .012, y, z) for y, z in q], [(out(z), y, z) for y, z in q]], .012)
    P = lambda a, b, d: A([out(b) + .002 + d, a, b]); i = inset(A(q), .030); plate('steel', lambda a, b, d: P(a, b, .006 + d), [tuple(p) for p in i], .010, .006, r=.02, seg=2)
    for y in (-1.74, -1.44): plate('steel*.3', lambda a, b, d: P(y + a, 1.500 + b, .011 + d), [(-.034, -.018), (.034, -.018), (.034, .018), (-.034, .018)], .006, .003); sweep('drive', [P(y - .020, 1.500, .011), P(y + .020, 1.500, .011)], [(.006, 0), (.004, .007), (-.004, .007), (-.006, 0)], up=(1, 0, 0))
    for z in (1.585, 1.630, 1.675): sweep('steel*.3', [P(-1.79, z, .006), P(-1.33, z, .006)], [(.008, 0), (.004, .004), (-.004, .004), (-.008, 0)], up=(1, 0, 0), caps=(0, 0))
    for y in (-1.72, -1.36): box('steel*.3', (out(1.738) - .002, y, 1.736), (.020, .085, .018), 0)


def ladder():
    part('x'); Y = (-1.500, -1.790); off = .050; at = lambda y, z: A([-(side(-1, y, z) + off), y, z]); Z = [1.085, 1.330, 1.460, 1.740]
    for y in Y: a = at(y, 1.085); b = at(y, 1.740); pipe('steel', [a + [off + .01, 0, -.004]] + [(*at(y, z), 0) for z in Z] + [b + [.012, 0, .090], A([-.690, y, 1.895]), A([-.628, y, top(-.63, y) + .010])], .0135, 6, .035, seg=1)
    for z in (1.170, 1.310, 1.450, 1.590, 1.730): a, b = at(Y[0], z), at(Y[1], z); sweep('steel', [a, b], [(-.019, -.010), (.019, -.010), (.019, .007), (.014, .011), (-.014, .011), (-.019, .007)], caps=(0, 0))
    for y in Y: box('plastic*.6', (-(side(-1, y, 1.085) + .005), y, 1.083), (.018, .050, .050), 0); box('plastic*.6', (-.628, y, top(-.63, y) + .006), (.050, .046, .014), 0)


case(); ladder()


# ------------------------------------------------------------ n 天线，顶上一面小旗

def antenna():
    part('n'); x, y = .832, 1.795; z = top(x, y); n = A([.50, 0, .87]); turn('plastic*.6', A([x, y, z]) - n * .004, n, [(0, .024), (.016, .022), (.022, .014), (.022, 0)], 8); turn('drive', (x + .008, y, z + .012), (0, 0, 1), [(0, .012), (.055, .012), (.064, .006)], 6, up=(0, 1, 0))
    pipe('plastic*.6', [(x + .008, y, z + .07), (x + .008, y - .004, z + .45), (x + .010, y - .022, z + .88)], .0048, 4, caps=(0, 0)); turn('caliper', (x + .010, y - .022, z + .875), (0, 0, 1), [(0, .006), (.010, .010), (.022, 0)], 5, up=(0, 1, 0), deg=180)
    o = A([x + .010, y - .020, z + .745]); g = [(0, 0, .105), (.055, .006, .098), (.110, -.004, .088), (.165, -.010, .078), (.215, .002, .070)]; V = []
    for l, w, h in g: p = o + A([.42, -.90, 0]) * l + A([.90, .42, 0]) * w; V += [p + [0, 0, .105 / 2 - h / 2], p + [0, 0, .105 / 2 + h / 2]]
    F = [t for i in range(4) for t in ((2 * i, 2 * i + 2, 2 * i + 3), (2 * i, 2 * i + 3, 2 * i + 1))]; emit('caliper', V, F, 80); emit('caliper', V, [t[::-1] for t in F], 80)


antenna()


# ------------------------------------------------------------ 收尾：看不见的面去掉，算遮蔽，写文件

K = 128; i = np.arange(K) + .5; ph, th = np.arccos(1 - 2 * i / K), math.pi * (1 + 5 ** .5) * i; DIRS = np.stack([np.cos(th) * np.sin(ph), np.sin(th) * np.sin(ph), np.cos(ph)], -1); RAYS = [Vector(d) for d in DIRS]


def seen(v, f, t, low):
    """从外面看得见的面。大的面可能只露出一条边，所以角上和边上也要看。low 是往下最多看多斜"""
    a, b, c = v[f[:, 0]], v[f[:, 1]], v[f[:, 2]]; n = np.cross(b - a, c - a); n /= np.maximum(np.linalg.norm(n, axis=1, keepdims=True), 1e-12); ok = np.zeros(len(f), bool)
    for w in ((.34, .33, .33), (.96, .02, .02), (.02, .96, .02), (.02, .02, .96), (.02, .49, .49), (.49, .02, .49), (.49, .49, .02)):
        p = a * w[0] + b * w[1] + c * w[2] + n * .0015
        for i in np.nonzero(~ok)[0]: q = Vector(p[i]); ok[i] = any(t.ray_cast(q, RAYS[k], 8)[0] is None for k in np.nonzero((DIRS @ n[i] > .05) & (DIRS[:, 2] > low))[0])
    return ok


def shade(v, n, t, reach=.9, ground=True):
    """每个点往外射线，看有多少被挡住，越近挡得越多"""
    o = np.ones(len(v)); cos = n @ DIRS.T; done = {}
    for i, key in enumerate(map(tuple, np.round(np.c_[v * 2e3, n * 10]).astype(int))):
        if key not in done:
            p = Vector(v[i] + n[i] * .004); got = tot = 0.
            for k in np.nonzero(cos[i] > .06)[0]:
                c = cos[i, k]; tot += c
                if ground and DIRS[k, 2] < 0 and p.z / -DIRS[k, 2] < reach: got += c * .45; continue
                h = t.ray_cast(p, RAYS[k], reach); got += c * (1 - h[3] / reach * .8) if h[0] is not None else 0
            done[key] = 1 - got / max(tot, 1e-6)
        o[i] = done[key]
    return o


web = lambda v: np.stack([v[:, 0], v[:, 2], -v[:, 1]], -1)
FIXED = [(p, f) for pt, m, p, f in STOCK if pt == 'body' and m != 'glass']; ALL = [(p, f) for pt, m, p, f in STOCK if pt not in ('wheel', 'chassis', 'steer')]; MESH, COUNT = [], {}
for opt in dict.fromkeys(q[0] for q in PIECES):
    if REST and opt not in REST[0]: continue
    mine = [q for q in PIECES if q[0] == opt]; own = [(q[3], q[5]) for q in mine]; wheel = opt == 't'; near, all_ = tree(own if wheel else FIXED + own), tree(own if wheel else ALL + own); groups = {}
    for _, pt, mat, v, n, f in mine:
        f = f[seen(v, f, near, -2 if wheel else -.3)]
        mat, _, k = mat.partition('*')
        if len(f): groups.setdefault((pt, mat), []).append((v, n, f, np.full(len(v), float(k or 1))))
    for (pt, mat), l in groups.items():
        k = np.cumsum([0] + [len(v) for v, *_ in l]); v, n, f, dim = np.concatenate([q[0] for q in l]), np.concatenate([q[1] for q in l]), np.concatenate([q[2] + a for q, a in zip(l, k)]), np.concatenate([q[3] for q in l]); ids, b = np.unique(f, return_inverse=True); v, n, f, dim = v[ids], n[ids], b.reshape(-1, 3), dim[ids]
        ao = shade(v, n, all_, .25 if wheel else .9, not wheel) * dim; MESH.append((pt, mat, web(v - PIVOT.get(pt, 0)), web(n), ao, None, f, opt)); COUNT.setdefault(opt, {})[pt + ' ' + mat] = len(f)
    say(opt, sum(COUNT[opt].values()), '个面', COUNT[opt])
pack.write(OUT, MESH, {'radius': TYRE - .005, 'up': UP})
