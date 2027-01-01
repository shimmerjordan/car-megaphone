"""坦克 400：把网上下载的整块车模切成能动的部件。

原模型：Sketchfab “Tank 400”，作者 teenlin3，CC BY 4.0，https://sketchfab.com/3d-models/5029bd364aa9408aace2e4254fb93e95
改动：按真车尺寸校正比例；沿门缝切出四个车门、尾门（带备胎）、机盖和车轮；分出玻璃、灯和车牌；抹平乱码文字；补门板、门框和内饰；减面。

用法：blender -b --factory-startup -P tools/model/tank400.py -- 下载的.glb 细的.bin，再用 light.py 减成 web/models/tank400/model.bin
坐标（切割时）：车头朝 -y，z 向上，+x 是驾驶员一侧，单位米。
"""
import math, os, sys, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import bpy, bmesh
import numpy as np
from mathutils import Vector
from mathutils.bvhtree import BVHTree
import pack

SRC, OUT, *REST = sys.argv[sys.argv.index('--') + 1:]; CACHE = REST[0] if REST else ''; T0 = time.time()      # 第三个参数：缓存文件，第一遍只做精简就退出
say = lambda *m: print(f'[{time.time() - T0:5.1f}s]', *m, flush=True)
FRONT, REAR, RW = -1.500, 1.320, .405            # 前后轴位置、轮半径


# ------------------------------------------------------------ 读入，校正比例

def load():
    bpy.ops.wm.read_factory_settings(use_empty=True); bpy.ops.import_scene.gltf(filepath=SRC, merge_vertices=False)
    P, F, U, k = [], [], [], 0
    for o in [o for o in bpy.context.scene.objects if o.type == 'MESH']:
        me = o.data; n = len(me.vertices); v = np.empty(n * 3, np.float32); me.vertices.foreach_get('co', v); M = np.array(o.matrix_world); v = v.reshape(-1, 3) @ M[:3, :3].T + M[:3, 3]
        l = np.empty(len(me.loops), np.int32); me.loops.foreach_get('vertex_index', l); u = np.empty(len(me.loops) * 2, np.float32); me.uv_layers[0].data.foreach_get('uv', u)
        P.append(v); F.append(l.reshape(-1, 3) + k); U.append(u.reshape(-1, 3, 2)); k += n
    P, F, U = np.concatenate(P), np.concatenate(F), np.concatenate(U); im = {i.name: i for i in bpy.data.images}
    _, first, back = np.unique(np.round(P * 2e5).astype(np.int64), axis=0, return_index=True, return_inverse=True); P, F = P[first], back.ravel()[F]
    ok = (F[:, 0] != F[:, 1]) & (F[:, 1] != F[:, 2]) & (F[:, 0] != F[:, 2]); F, U = F[ok], U[ok]
    lo, hi = P.min(0), P.max(0); b = P[(P[:, 2] > .14) & (P[:, 2] < .27)][:, 0]; w0, w1 = np.percentile(b, [.05, 99.95])
    P = (P - [(w0 + w1) / 2, (lo[1] + hi[1]) / 2, lo[2]]) * [1.96 / (w1 - w0), 4.985 / (hi[1] - lo[1]), 1.905 / (hi[2] - lo[2])]
    return P, F, U, im


def thin(P, F, U, target):
    """整体先减到 target 个面，后面才跑得快"""
    me = bpy.data.meshes.new('a'); me.vertices.add(len(P)); me.vertices.foreach_set('co', P.astype(np.float32).ravel()); me.loops.add(F.size); me.loops.foreach_set('vertex_index', F.astype(np.int32).ravel()); me.polygons.add(len(F)); me.polygons.foreach_set('loop_start', np.arange(0, F.size, 3, dtype=np.int32)); me.update()
    me.uv_layers.new(name='u').data.foreach_set('uv', U.astype(np.float32).ravel()); o = bpy.data.objects.new('a', me); bpy.context.scene.collection.objects.link(o); d = o.modifiers.new('d', 'DECIMATE'); d.ratio = target / len(F); q = o.evaluated_get(bpy.context.evaluated_depsgraph_get()).to_mesh(); q.calc_loop_triangles()
    t = np.empty(len(q.loop_triangles) * 3, np.int32); q.loop_triangles.foreach_get('loops', t); vi = np.empty(len(q.loops), np.int32); q.loops.foreach_get('vertex_index', vi); co = np.empty(len(q.vertices) * 3, np.float32); q.vertices.foreach_get('co', co); uv = np.empty(len(q.loops) * 2, np.float32); q.uv_layers[0].data.foreach_get('uv', uv)
    return co.reshape(-1, 3).astype(np.float64), vi[t].reshape(-1, 3), uv.reshape(-1, 2)[t].reshape(-1, 3, 2)


def pixels(im):
    w, h = im.size; a = np.empty(w * h * 4, np.float32); im.pixels.foreach_get(a); return a.reshape(h, w, 4)


if CACHE and os.path.exists(CACHE):
    z = np.load(CACHE); P, F, U, ALB, MR = (z[k] for k in 'PFUAM'); P = P.astype(np.float64); bpy.ops.wm.read_factory_settings(use_empty=True)
else:
    P, F, U, IM = load(); say('点', len(P), '面', len(F)); ALB, MR = [pixels(IM[k]) for k in sorted(IM) if IM[k].size[0] > 0][:2]; P, F, U = thin(P, F, U, 520000)
    if CACHE: np.savez(CACHE, P=P.astype(np.float32), F=F.astype(np.int32), U=U.astype(np.float32), A=ALB.astype(np.float16), M=MR.astype(np.float16)); say('精简到', len(F), '面，已缓存'); sys.exit()
say('面', len(F))


# ------------------------------------------------------------ 轮廓。侧面 (y, z)，正面和背面 (x, z)，俯视 (x, y)

def rounded(poly, r=.03, seg=5):
    out, n = [], len(poly)
    for i in range(n):
        p, a, b = (np.array(q[:2], float) for q in (poly[i], poly[i - 1], poly[(i + 1) % n])); q = poly[i][2] if len(poly[i]) > 2 else r; la, lb = np.linalg.norm(a - p), np.linalg.norm(b - p); q = min(q, la * .48, lb * .48)
        s, e = p + (a - p) / la * q, p + (b - p) / lb * q; out += [(1 - t) ** 2 * s + 2 * t * (1 - t) * p + t * t * e for t in np.linspace(0, 1, seg + 1)]
    return np.array(out)


def inside(p, poly):
    c = np.zeros(len(p), bool); lo, hi = poly.min(0), poly.max(0); k = np.nonzero((p[:, 0] >= lo[0]) & (p[:, 0] <= hi[0]) & (p[:, 1] >= lo[1]) & (p[:, 1] <= hi[1]))[0]; x, y = p[k, 0], p[k, 1]; r = np.zeros(len(k), bool)
    for (x0, y0), (x1, y1) in zip(poly, np.roll(poly, -1, 0)):
        if y0 != y1: r ^= ((y0 > y) != (y1 > y)) & (x < (x1 - x0) * (y - y0) / (y1 - y0) + x0)
    c[k] = r; return c


both = lambda q: q + [(-x, z) for x, z in q[::-1]]
DOORF = rounded([(.118, 1.752), (-.36, 1.748), (-.46, 1.722), (-.60, 1.628), (-.80, 1.468), (-.955, 1.335), (-.972, 1.22), (-.978, 1.03), (-.960, .87), (-.905, .745), (-.832, .612), (.118, .612)], .035)
DOORR = rounded([(.118, 1.752), (.790, 1.752), (.860, 1.690), (1.045, 1.425), (1.135, 1.325), (1.142, 1.20), (1.095, 1.09), (.990, 1.0), (.935, .905), (.862, .765), (.772, .612), (.118, .612)], .035)
WINF = rounded([(.050, 1.706), (-.385, 1.688), (-.475, 1.640), (-.700, 1.462), (-.880, 1.315), (-.84, 1.291), (.004, 1.320)], .02); WINR = rounded([(.246, 1.712), (.752, 1.716), (.982, 1.384), (.246, 1.334)], .02)
WINQ = rounded([(1.085, 1.716), (1.722, 1.728), (1.828, 1.442), (1.42, 1.457), (1.25, 1.502), (1.150, 1.590), (1.098, 1.670)], .02)
TAIL = rounded(both([(.603, 1.742), (.655, 1.41), (.640, 1.37), (.640, .955), (.690, .925), (.690, .868), (.600, .790)]), .03); WINB = rounded(both([(.545, 1.706), (.552, 1.452)]), .04)
HOOD = rounded(both([(.790, -1.105), (.795, -1.95), (.762, -2.125), (.505, -2.300), (.400, -2.345), (.0, -2.362)])[:11] + [(0, -1.337)] if False else [(.0, -1.337), (.50, -1.292), (.66, -1.237), (.790, -1.105), (.797, -1.95), (.765, -2.118), (.505, -2.296), (.400, -2.342), (.0, -2.362), (-.400, -2.342), (-.505, -2.296), (-.765, -2.118), (-.797, -1.95), (-.790, -1.105), (-.66, -1.237), (-.50, -1.292)], .02)
SHIELD = rounded(both([(.695, 1.700), (.752, 1.372), (.715, 1.338)]), .05)
DRL = rounded([(.405, 1.128), (.415, 1.158), (.795, 1.208), (.805, 1.165), (.760, 1.158)], .006); LOW = rounded([(.598, 1.142), (.690, 1.142), (.690, 1.062), (.598, 1.062)], .012); HIGH = rounded([(.505, 1.128), (.585, 1.138), (.585, 1.064), (.545, 1.050)], .012)
TURN = rounded([(.752, 1.150), (.792, 1.156), (.730, 1.008), (.590, 1.006), (.580, 1.018), (.712, 1.022)], .006); LENS = rounded([(.648, 1.372), (.820, 1.366), (.822, 1.05), (.648, .940)], .01)
TOPB = rounded([(-.055, 1.835), (.055, 1.835), (.055, 1.782), (-.055, 1.782)], .01); FOGR = rounded([(.575, .722), (.800, .722), (.800, .665), (.575, .665)], .008); PLF = rounded([(-.207, .738), (.207, .738), (.207, .584), (-.207, .584)], .012); PLB = rounded([(-.012, .662), (.548, .662), (.548, .510), (-.012, .510)], .012)


# ------------------------------------------------------------ 沿轮廓把跨线的三角切开，切口才是齐的

# 备胎连着尾门开，它下面的保险杠留在车身上：备胎下沿以上、y 2.235 以后的算尾门
SPARE = np.array([(-.52, .84), (-.40, .84), (-.36, .815), (-.30, .775), (-.20, .725), (-.10, .695), (0, .688), (.10, .695), (.20, .725), (.30, .775), (.36, .815), (.40, .84), (.52, .84), (.52, 1.53), (-.52, 1.53)]); BEHIND = np.array([(2.235, .60), (2.80, .60), (2.80, 1.60), (2.235, 1.60)])

MIR = np.array([(.845, 1.255), (.845, 1.300), (.830, 1.315), (.830, 1.56), (1.20, 1.56), (1.20, 1.255)])              # 后视镜 (|x|, z)，和车门皮之间的空隙从这里断开


def cross(a, b): return a[..., 0] * b[..., 1] - a[..., 1] * b[..., 0]


def cut(poly, i, j, ok):
    """切完以后每个三角要么整个在轮廓里，要么整个在外面。(i, j) 是投影的两个轴，ok 是参与的三角"""
    global P, F, U
    poly = poly + np.random.default_rng(1).uniform(-1e-6, 1e-6, poly.shape); t = P[F][:, :, [i, j]]; k = ok & (t.max(1) > poly.min(0)).all(1) & (t.min(1) < poly.max(0)).all(1); f, u, V = F[k], U[k], P; was = len(f)

    def swap(m, nf, nu):                                                   # 去掉 m 这些三角，换上新的
        nonlocal f, u
        keep = np.ones(len(f), bool); keep[m] = False; f, u = np.concatenate([f[keep], *nf]), np.concatenate([u[keep], *nu])
    for p in poly:                                                         # 拐点插进它所在的三角
        t = V[f][:, :, [i, j]]; m = np.nonzero((t.min(1) < p).all(1) & (t.max(1) > p).all(1))[0]; a, b, c = (t[m, n] for n in range(3)); ar = cross(b - a, c - a); m, a, b, c, ar = (x[np.abs(ar) > 1e-10] for x in (m, a, b, c, ar))
        w = np.stack([cross(b - p, c - p), cross(c - p, a - p), cross(a - p, b - p)], -1) / ar[:, None]; g = (w > 1e-7).all(1); m, w = m[g], w[g]
        if not len(m): continue
        n = len(V) + np.arange(len(m)); V = np.concatenate([V, (V[f[m]] * w[..., None]).sum(1)]); x, y = f[m], u[m]; z = (y * w[..., None]).sum(1); swap(m, [np.stack([x[:, e], x[:, (e + 1) % 3], n], -1) for e in range(3)], [np.stack([y[:, e], y[:, (e + 1) % 3], z], 1) for e in range(3)])
    for a, b in zip(poly, np.roll(poly, -1, 0)):                           # 每条轮廓线和三角边的交点
        t = V[f][:, :, [i, j]]; m = np.nonzero((t.max(1) > np.minimum(a, b)).all(1) & (t.min(1) < np.maximum(a, b)).all(1))[0]
        if not len(m): continue
        d = b - a; l = np.linalg.norm(d); e, back = np.unique(np.sort(f[m][:, [[0, 1], [1, 2], [2, 0]]], -1).reshape(-1, 2), axis=0, return_inverse=True); q0, q1 = V[e[:, 0]][:, [i, j]], V[e[:, 1]][:, [i, j]]; h0, h1 = cross(d, q0 - a) / l, cross(d, q1 - a) / l; h0[np.abs(h0) < 1e-9] = 0; h1[np.abs(h1) < 1e-9] = 0
        x = h0 * h1 < 0; w = np.where(x, h0 / np.where(x, h0 - h1, 1), 0); s = ((q0 + (q1 - q0) * w[:, None] - a) @ d) / (l * l); x &= (s > 0) & (s < 1); no = np.where(x, len(V) + np.cumsum(x) - 1, -1); V = np.concatenate([V, V[e[x, 0]] * (1 - w[x, None]) + V[e[x, 1]] * w[x, None]])
        back = back.reshape(-1, 3); n = no[back]; c = (n >= 0).sum(1); w = np.where(f[m] == e[back, 0], w[back], 1 - w[back]); ff, uu = f[m], u[m]; un = uu * (1 - w[..., None]) + uu[:, [1, 2, 0]] * w[..., None]; nf, nu = [], []
        for r in range(3):
            y, z = (r + 1) % 3, (r + 2) % 3; g = (c == 1) & (n[:, r] >= 0); A = lambda *o: (nf.append(np.stack([v[g] for v, _ in o], -1)), nu.append(np.stack([v[g] for _, v in o], 1))); K = lambda q: (ff[:, q], uu[:, q]); N = lambda q: (n[:, q], un[:, q])
            A(K(r), N(r), K(z)); A(N(r), K(y), K(z)); g = (c == 2) & (n[:, r] < 0); A(K(z), N(z), N(y)); A(K(r), K(y), N(y)); A(K(r), N(y), N(z))
        swap(m[c > 0], nf, nu)
    P, F, U = V, np.concatenate([F[~k], f]), np.concatenate([U[~k], u]); return len(f) - was


flip = lambda q: (q * [-1, 1])[::-1]; at = lambda: P[F].mean(1); add = 0
for q in (DOORF, DOORR, WINF, WINR, WINQ): add += cut(q, 1, 2, np.abs(at()[:, 0]) > .50)
for q in (TAIL, WINB): add += cut(q, 0, 2, at()[:, 1] > 1.75)
for q in (MIR, flip(MIR)): add += cut(q, 0, 2, (at()[:, 1] > -1.02) & (at()[:, 1] < -.62))
add += cut(SPARE, 0, 2, at()[:, 1] > 2.0) + cut(BEHIND, 1, 2, np.abs(at()[:, 0]) < .60)
add += cut(HOOD, 0, 1, at()[:, 2] > 1.05) + cut(SHIELD, 0, 2, (at()[:, 1] < -.30) & (at()[:, 2] > 1.25))
for q in (LOW, HIGH, DRL, TURN, PLF): add += cut(q, 0, 2, at()[:, 1] < -1.85) + (cut(flip(q), 0, 2, at()[:, 1] < -1.85) if q is not PLF else 0)
for q in (LENS, TOPB, PLB): add += cut(q, 0, 2, at()[:, 1] > 1.90) + (cut(flip(q), 0, 2, at()[:, 1] > 1.90) if q is LENS else 0)
say('沿轮廓切开，多出', add, '个面')
C = P[F].mean(1); FN = np.cross(P[F[:, 1]] - P[F[:, 0]], P[F[:, 2]] - P[F[:, 0]]); FN /= np.maximum(np.linalg.norm(FN, axis=1, keepdims=True), 1e-12)
uvc = U.mean(1); th, tw = MR.shape[:2]; tx = (np.clip(uvc[:, 0], 0, .9999) * tw).astype(int), (np.clip(uvc[:, 1], 0, .9999) * th).astype(int)
METAL, ALBF = MR[tx[1], tx[0], 2], ALB[tx[1], tx[0], :3]

side = np.where(C[:, 0] > 0, 1, -1); ax = np.abs(C[:, 0]); part = np.array(['body'] * len(F), dtype='<U7'); mat = np.array(['skin'] * len(F), dtype='<U6')
yz, xz, xy = C[:, [1, 2]], C[:, [0, 2]], C[:, [0, 1]]; axz = np.stack([ax, C[:, 2]], -1)
MIRROR = (C[:, 1] > -1.02) & (C[:, 1] < -.62) & inside(axz, MIR)


def outer(q, d, ok, step=.012):
    """从外面看过去最外一层的深度，返回每个面离最外层多远"""
    g = np.floor((q - [-3, -3]) / step).astype(int); m = np.full((520, 520), -1e9); k = ok; np.maximum.at(m, (g[k, 0], g[k, 1]), d[k]); n = m.copy()
    for a, b in ((1, 0), (-1, 0), (0, 1), (0, -1)): n = np.maximum(n, np.roll(m, (a, b), (0, 1)))
    return n[np.clip(g[:, 0], 0, 519), np.clip(g[:, 1], 0, 519)] - d


# 车轮
for k, (cy, s) in enumerate(((FRONT, 1), (FRONT, -1), (REAR, 1), (REAR, -1))):
    r = np.hypot((C[:, 1] - cy) / 1.036, C[:, 2] - RW); part[(side == s) & (r < .412) & (ax > .655) & (ax < .96)] = f'wheel{k}'
free = part == 'body'
for s in (1, -1):
    q = free & (side == s) & ~MIRROR; dep = outer(yz, ax, q)
    shell = q & (dep < .075)
    for name, poly, win in (('doorF', DOORF, WINF), ('doorR', DOORR, WINR)):
        k = shell & inside(yz, poly); part[k] = name + ('L' if s > 0 else 'R'); mat[k & inside(yz, win)] = 'glass'
    part[free & (side == s) & MIRROR] = 'doorF' + ('L' if s > 0 else 'R'); mat[shell & inside(yz, WINQ)] = 'glass'
free = part == 'body'
yp = np.interp(C[:, 2], [.6, .8, 1.30, 1.45, 1.75], [2.14, 2.13, 2.12, 2.08, 1.93]) - .06
k = free & (C[:, 1] > yp) & inside(xz, TAIL); part[k] = 'tail'; part[free & (C[:, 1] > 2.235) & inside(xz, SPARE)] = 'tail'
mat[(part == 'tail') & (C[:, 1] < 2.20) & inside(xz, WINB) & (outer(xz, C[:, 1], (part == 'tail') & (C[:, 1] < 2.2)) < .04)] = 'glass'
free = part == 'body'; k = free & (C[:, 2] > 1.10) & inside(xy, HOOD) & (outer(xy, C[:, 2], free) < .06); part[k] = 'hood'
free = part == 'body'; dep = outer(xz, -C[:, 1], free); k = free & (dep < .05) & (C[:, 1] < -.35) & inside(xz, SHIELD); mat[k] = 'glass'
nose = (C[:, 1] < -1.85) & (dep < .06) & (part != 'hood') & (np.char.find(part, 'wheel') < 0)
for q, m in ((LOW, 'low'), (HIGH, 'high'), (DRL, 'drl'), (TURN, 'turn')): k = nose & inside(axz, q) & (mat == 'skin'); mat[k] = m
mat[nose & inside(xz, PLF)] = 'plate'
rear = (C[:, 1] > 1.95) & (part == 'body') & (outer(xz, C[:, 1], (part == 'body')) < .10); red = (ALBF[:, 0] > ALBF[:, 1] * 1.9) & (ALBF[:, 0] > .16)
k = (part == 'body') & (C[:, 1] > 1.95) & inside(axz, LENS); mat[k] = 'tail'
mat[rear & inside(xz, TOPB)] = 'brake'; mat[rear & inside(xz, PLB)] = 'plate'
turn = mat == 'turn'; mat[turn] = np.where(side[turn] > 0, 'turnL', 'turnR')
# 车厢内侧那层壁不要，自己另画内饰
ins = np.stack([-C[:, 0], 0 * ax, 1.12 - C[:, 2]], -1); ins /= np.maximum(np.linalg.norm(ins, axis=1, keepdims=True), 1e-9); wallin = np.isin(part, ('body', 'doorFL', 'doorFR', 'doorRL', 'doorRR')) & (mat == 'skin') & ~MIRROR & (C[:, 1] > -1.10) & (C[:, 1] < 2.12) & (C[:, 2] > .66) & (C[:, 2] < 1.80) & (ax < .93) & ((FN * ins).sum(1) > .35)
wallin |= (part == 'body') & (mat == 'skin') & (C[:, 1] > -2.12) & (C[:, 1] < -1.15) & (C[:, 2] > .72) & (inside(xy, HOOD * [.97, 1]) | (ax > .60) & (ax < .86) & (C[:, 2] < 1.30) & (-side * FN[:, 0] > .4))      # 机盖底下的也不要
F, U, part, mat, C, FN, side, ax = (a[~wallin] for a in (F, U, part, mat, C, FN, side, ax)); say('去掉内壁', int(wallin.sum()), '个面')
for p in np.unique(part): say(p, {m: int(((part == p) & (mat == m)).sum()) for m in np.unique(mat[part == p])})


# ------------------------------------------------------------ 把切口上的点挪到轮廓线上，边就齐了

def snap(a, poly, i, j, lim=.012, gap=0.):
    """a 里外两侧共用的点，移到轮廓上最近的位置"""
    va, vb = np.zeros(len(P), bool), np.zeros(len(P), bool); va[F[a].ravel()] = True; vb[F[~a].ravel()] = True; k = np.nonzero(va & vb)[0]; q = P[k][:, [i, j]].copy(); s = np.ones(len(k))
    if i == 0 and poly[:, 0].min() >= 0: s = np.sign(q[:, 0]); q[:, 0] = np.abs(q[:, 0])
    best = np.full(len(k), 1e9); to = q.copy()
    for p0, p1 in zip(poly, np.roll(poly, -1, 0)):
        d = p1 - p0; t = np.clip(((q - p0) @ d) / max(d @ d, 1e-12), 0, 1); n = p0 + t[:, None] * d; e = np.linalg.norm(q - n, axis=1); m = e < best; best[m] = e[m]; to[m] = n[m]
    m = best < lim; to[:, 0] *= s; P[k[m], i] = to[m, 0]; P[k[m], j] = to[m, 1]; return m.sum()


for s, e in ((1, 'L'), (-1, 'R')):
    for n, d, w in (('doorF', DOORF, WINF), ('doorR', DOORR, WINR)): snap(part == n + e, d, 1, 2); snap((part == n + e) & (mat == 'glass'), w, 1, 2)
    snap((mat == 'glass') & (part == 'body') & (C[:, 1] > .9) & (side == s), WINQ, 1, 2)
snap(part == 'tail', TAIL, 0, 2); snap((part == 'tail') & (mat == 'glass'), WINB, 0, 2); snap(part == 'hood', HOOD, 0, 1); snap((mat == 'glass') & (part == 'body') & (C[:, 1] < .5), SHIELD, 0, 2)
for m, q in (('low', LOW), ('high', HIGH), ('drl', DRL), ('turnL', TURN), ('turnR', TURN)): snap(mat == m, q, 0, 2)
snap(mat == 'plate', PLF, 0, 2); say('切口对齐')

# ------------------------------------------------------------ 抹平乱码文字：尾门牌子、侧面车标，用周围的面拟合出光滑面

def flatten(i, j, d, box, keep, deg=2):
    k = keep & (P[:, i] > box[0]) & (P[:, i] < box[1]) & (P[:, j] > box[2]) & (P[:, j] < box[3]); q = P[k]; A = lambda p: np.stack([p[:, i] ** a * p[:, j] ** b for a in range(deg + 1) for b in range(deg + 1 - a)], -1); w = np.ones(len(q), bool)
    for _ in range(6): c = np.linalg.lstsq(A(q[w]), q[w, d], rcond=None)[0]; r = q[:, d] - A(q) @ c; w = np.abs(r) < max(np.median(np.abs(r)) * 2, .0008)
    m = np.minimum.reduce([(P[k, i] - box[0]) / .02, (box[1] - P[k, i]) / .02, (P[k, j] - box[2]) / .02, (box[3] - P[k, j]) / .02]).clip(0, 1); P[k, d] = q[:, d] * (1 - m) + (A(q) @ c) * m; return k


bad = [flatten(0, 2, 1, (-.43, .33, 1.045, 1.205), P[:, 1] > 2.36)]
for s in (1, -1): bad.append(flatten(1, 2, 0, (1.17, 1.84, 1.285, 1.405), P[:, 0] * s > .80))
badf = np.logical_or.reduce([b[F].all(1) for b in bad]); say('抹平', int(badf.sum()), '个面')

# ------------------------------------------------------------ 遮蔽：从 96 个方向看过来，数每个点有多少个方向看得见

def light(P, N, pts, K=64, cell=.016, bias=.03):
    i = np.arange(K) + .5; ph = np.arccos(1 - 2 * i / K); th = math.pi * (1 + 5 ** .5) * i; D = np.stack([np.cos(th) * np.sin(ph), np.sin(th) * np.sin(ph), np.cos(ph)], -1); acc = np.zeros(len(P)); tot = np.zeros(len(P)); ever = np.zeros(len(P), bool)
    for d in D:
        u = np.cross(d, [0, 0, 1.] if abs(d[2]) < .9 else [1., 0, 0]); u /= np.linalg.norm(u); w = np.cross(d, u); g = lambda q: (np.floor((q @ u + 3.2) / cell).astype(np.int32) * 460 + np.floor((q @ w + 3.2) / cell).astype(np.int32)); m = np.full(460 * 460 + 1, -9., np.float32); np.maximum.at(m, g(pts), (pts @ d).astype(np.float32))
        see = P @ d > m[g(P)] - bias; c = np.clip(N @ d, 0, 1); k = 1. if d[2] > -.05 else .30; acc += c * see * k; tot += c; ever |= see & (c > .05)
    return acc / np.maximum(tot, 1e-6), ever


def vnormals(P, F, it=0):
    a, b, c = P[F[:, 0]], P[F[:, 1]], P[F[:, 2]]; fn = np.cross(b - a, c - a); n = np.zeros_like(P)
    for k in range(3):
        for j in range(3): n[:, j] += np.bincount(F[:, k], fn[:, j], len(P))
    n /= np.maximum(np.linalg.norm(n, axis=1, keepdims=True), 1e-12); e = np.concatenate([F[:, [0, 1]], F[:, [1, 2]], F[:, [2, 0]]]); e = np.concatenate([e, e[:, ::-1]])
    for _ in range(it):                                                    # 只和朝向接近的邻居平均，棱线不会糊掉
        w = np.clip((n[e[:, 0]] * n[e[:, 1]]).sum(1), 0, 1) ** 10; m = n.copy()
        for j in range(3): m[:, j] += np.bincount(e[:, 0], w * n[e[:, 1], j], len(P))
        n = m / np.maximum(np.linalg.norm(m, axis=1, keepdims=True), 1e-12)
    return n


def fit(k, i, j, d, deg):
    q = P[np.unique(F[k])]; A = lambda a, b: np.stack([a ** m * b ** n for m in range(deg + 1) for n in range(deg + 1 - m)], -1); w = np.ones(len(q), bool)
    for _ in range(8): c = np.linalg.lstsq(A(q[w, i], q[w, j]), q[w, d], rcond=None)[0]; r = np.abs(q[:, d] - A(q[:, i], q[:, j]) @ c); w = r < max(np.median(r) * 2.5, .002)
    return lambda a, b, off=0.: np.stack([(A(np.ravel(a), np.ravel(b)) @ c).reshape(np.shape(a)) + off if x == d else (a if x == i else b) for x in range(3)], -1)


G = mat == 'glass'; GLASS = []                       # (部件, 曲面, 轮廓, 朝外方向)
for s, e in ((1, 'L'), (-1, 'R')):
    GLASS += [('doorF' + e, fit(G & (part == 'doorF' + e), 1, 2, 0, 2), WINF, (s, 0, 0)), ('doorR' + e, fit(G & (part == 'doorR' + e), 1, 2, 0, 2), WINR, (s, 0, 0)), ('body', fit(G & (part == 'body') & (C[:, 1] > .9) & (side == s), 1, 2, 0, 2), WINQ, (s, 0, 0))]
GLASS += [('tail', fit(G & (part == 'tail'), 0, 2, 1, 2), WINB, (0, 1, 0)), ('body', fit(G & (part == 'body') & (C[:, 1] < .3), 0, 2, 1, 3), SHIELD, (0, -1, .6))]
F, U, part, mat, badf = F[~G], U[~G], part[~G], mat[~G], badf[~G]; say('玻璃曲面')
N0 = vnormals(P, F); wh = np.char.startswith(part, 'wheel'); say('法线'); AO, ever = light(P, N0, np.concatenate([P[F].mean(1)[::2]] + [f(*np.meshgrid(np.arange(q[:, 0].min(), q[:, 0].max(), .012), np.arange(q[:, 1].min(), q[:, 1].max(), .012))).reshape(-1, 3) for _, f, q, _ in GLASS]), 128); keep = ever[F].any(1) | wh; say('看得见的面', int(keep.sum()), '/', len(F))
F, U, part, mat, badf = F[keep], U[keep], part[keep], mat[keep], badf[keep]; say('遮蔽')


# ------------------------------------------------------------ 减面，再从原来的细网格上取法线和遮蔽

LUM = ALB[..., :3] @ [.3, .59, .11]


def reseam(c, uv, T, UT):
    """减面后有些三角的贴图坐标跨到了别的贴图块上，颜色就错了。这些三角换一套坐标：照细网格上最近那个面的贴法铺开，或者整个用那个面的颜色，挑和原来颜色最接近的"""
    from mathutils.kdtree import KDTree
    nr = lambda t: (lambda n: n / np.maximum(np.linalg.norm(n, axis=1, keepdims=True), 1e-12))(np.cross(t[:, 1] - t[:, 0], t[:, 2] - t[:, 0])); uv = uv.reshape(-1, 3, 2); m, N, um, H, W = T.mean(1), nr(T), UT.mean(1), *LUM.shape; edge = lambda a: np.linalg.norm(a - np.roll(a, -1, 1), axis=2)
    s0 = np.median(edge(UT).sum(1) / np.maximum(edge(T).sum(1), 1e-9)); r = np.nonzero((edge(uv) > edge(c) * s0 * 2 + 6 / W).any(1))[0]
    if not len(r): return uv.reshape(-1, 2)
    tone = lambda q: (lambda i, j: np.stack([np.clip((MR[i, j, 2] - .35) / .3, 0, 1), LUM[i, j]], -1))(np.clip((q[..., 1] * H).astype(int), 0, H - 1), np.clip((q[..., 0] * W).astype(int), 0, W - 1)); kd = KDTree(len(T)); [kd.insert(x, i) for i, x in enumerate(m.tolist())]; kd.balance(); n = nr(c[r])
    near = lambda p: np.array([next((i for _, i, _ in g if N[i] @ n[k] > .3), g[0][1]) for k, g in enumerate(kd.find_n(x, 5) for x in p.tolist())]); B = np.array([(a, b, 4 - a - b) for a in range(5) for b in range(5 - a)]) * .85 / 4 + .05; want = np.stack([tone(um[near(np.einsum('ijk,j->ik', c[r], w))]) for w in B], 1)
    f = near(c[r].mean(1)); e1, e2 = T[f, 1] - T[f, 0], T[f, 2] - T[f, 0]; d = c[r] - T[f, 0][:, None]; a, b, g = (e1 * e1).sum(1), (e1 * e2).sum(1), (e2 * e2).sum(1); q = np.maximum(a * g - b * b, 1e-18); x, y = (d * e1[:, None]).sum(2), (d * e2[:, None]).sum(2); u, v = (g[:, None] * x - b[:, None] * y) / q[:, None], (a[:, None] * y - b[:, None] * x) / q[:, None]
    lay = UT[f, 0][:, None] + u[..., None] * (UT[f, 1] - UT[f, 0])[:, None] + v[..., None] * (UT[f, 2] - UT[f, 0])[:, None]; lay = np.where((edge(lay) > edge(c[r]) * s0 * 3).any(1)[:, None, None], um[f][:, None], lay); opt = np.stack([uv[r], lay, np.repeat(um[f][:, None], 3, 1)])
    err = np.stack([np.abs(tone(np.einsum('ijk,wj->iwk', o, B)) - want).max(2).mean(1) for o in opt]); err[0] -= .02; k = err.argmin(0); uv[r] = opt[k, np.arange(len(r))]; say('  贴图坐标跨块', len(r), '/', len(c), '，铺开', int((k == 1).sum()), '，单色', int((k == 2).sum())); return uv.reshape(-1, 2)


def reduce(k, target):
    """选中的面减到 target 个。返回 (点, 法线, 遮蔽, 贴图坐标, 三角)，每个角一个点"""
    f = F[k]; ids, back = np.unique(f, return_inverse=True); f = back.reshape(-1, 3).astype(np.int32); v = P[ids]; me = bpy.data.meshes.new('m'); me.vertices.add(len(v)); me.vertices.foreach_set('co', v.astype(np.float32).ravel()); me.loops.add(f.size); me.loops.foreach_set('vertex_index', f.ravel()); me.polygons.add(len(f))
    me.polygons.foreach_set('loop_start', np.arange(0, f.size, 3, dtype=np.int32)); me.update(); l = me.uv_layers.new(name='u'); l.data.foreach_set('uv', U[k].astype(np.float32).ravel()); o = bpy.data.objects.new('m', me); bpy.context.scene.collection.objects.link(o)
    if len(f) > target: d = o.modifiers.new('d', 'DECIMATE'); d.ratio = target / len(f)
    ev = o.evaluated_get(bpy.context.evaluated_depsgraph_get()); q = ev.to_mesh(); q.calc_loop_triangles(); t = np.empty(len(q.loop_triangles) * 3, np.int32); q.loop_triangles.foreach_get('loops', t); vi = np.empty(len(q.loops), np.int32); q.loops.foreach_get('vertex_index', vi)
    co = np.empty(len(q.vertices) * 3, np.float32); q.vertices.foreach_get('co', co); co = co.reshape(-1, 3); uv = np.empty(len(q.loops) * 2, np.float32); q.uv_layers[0].data.foreach_get('uv', uv); uv = uv.reshape(-1, 2)[t]; c = co[vi[t]].reshape(-1, 3, 3); ev.to_mesh_clear(); bpy.data.objects.remove(o)
    uv = reseam(c, uv, v[f], U[k]); n, a = tidy(c, ids, v)
    return c.reshape(-1, 3), n, a, uv, np.arange(len(c) * 3).reshape(-1, 3)


def tidy(c, ids=None, v=None, rounds=24, sig=.34, crease=38):
    """c 是每个三角的三个角。先把面朝向降噪（小起伏抹平，棱线留着），点再贴着新朝向挪一点，最后算每个角的法线。遮蔽取细网格最近点，再抹匀"""
    q, vi = np.unique(np.round(c.reshape(-1, 3) * 1e5).astype(np.int64), axis=0, return_inverse=True); vi = vi.ravel(); m = len(q); f = vi.reshape(-1, 3); p = np.zeros((m, 3)); p[vi] = c.reshape(-1, 3); nf = len(f)
    o = np.argsort(vi, kind='stable'); st = np.concatenate([[0], np.cumsum(np.bincount(vi, minlength=m))]); face = o // 3; cnt = np.diff(st); A, B = [], []           # 共用一个点的面两两成对
    for k in np.unique(cnt):
        if k < 2 or k > 40: continue
        r = np.nonzero(cnt == k)[0]; g = face[st[r][:, None] + np.arange(k)]; x, y = np.meshgrid(np.arange(k), np.arange(k)); z = x != y; A.append(g[:, x[z]].ravel()); B.append(g[:, y[z]].ravel())
    A, B = np.concatenate(A), np.concatenate(B)

    def facing(): g = np.cross(p[f[:, 1]] - p[f[:, 0]], p[f[:, 2]] - p[f[:, 0]]); l = np.linalg.norm(g, axis=1); return g / np.maximum(l, 1e-12)[:, None], l
    n, ar = facing(); ar = np.minimum(ar, np.percentile(ar, 95)); edge = np.zeros(m, bool); e = np.sort(np.concatenate([f[:, [0, 1]], f[:, [1, 2]], f[:, [2, 0]]]), 1); u, k = np.unique(e, axis=0, return_counts=True); edge[u[k == 1].ravel()] = True
    for r in range(rounds):
        w = ar[B] * np.exp(-((n[A] - n[B]) ** 2).sum(1) / (2 * sig * sig)); t = n * ar[:, None]
        for j in range(3): t[:, j] += np.bincount(A, w * n[B, j], nf)
        n = t / np.maximum(np.linalg.norm(t, axis=1, keepdims=True), 1e-12)
    for r in range(8):
        cc = p[f].mean(1); d = np.zeros((m, 3)); h = np.bincount(vi, minlength=m)
        for k in range(3): x = (n * ((cc - p[f[:, k]]) * n).sum(1, keepdims=True)); d += np.stack([np.bincount(f[:, k], x[:, j], m) for j in range(3)], -1)
        d /= np.maximum(h, 1)[:, None]; d[edge] = 0; p += np.clip(d, -.004, .004)
    c[:] = p[f]; cs = math.cos(math.radians(crease)); acc = np.repeat(n * ar[:, None], 3, 0)                                                          # 每个角：同一点上朝向接近的面取平均
    for k in np.unique(cnt):
        if k < 2 or k > 40: continue
        r = np.nonzero(cnt == k)[0]; co = o[st[r][:, None] + np.arange(k)]; g = co // 3; nn = n[g]; ww = ar[g]; dot = np.einsum('aij,akj->aik', nn, nn) > cs; acc[co.ravel()] = np.einsum('aik,akj,ak->aij', dot.astype(float), nn, ww).reshape(-1, 3)
    out = acc / np.maximum(np.linalg.norm(acc, axis=1, keepdims=True), 1e-12)
    if ids is None: return out, None
    from mathutils.kdtree import KDTree
    kd = KDTree(len(ids)); [kd.insert(x, i) for i, x in enumerate(v.tolist())]; kd.balance(); ao = AO[ids[np.array([kd.find(x)[1] for x in p.tolist()])]]
    ed = np.concatenate([u, u[:, ::-1]])
    for r in range(4): ao = ao * .5 + .5 * np.bincount(ed[:, 0], ao[ed[:, 1]], m) / np.maximum(np.bincount(ed[:, 0], minlength=m), 1)
    return out, ao[vi]


MID = (FRONT + REAR) / 2; TRACK = .795; web = lambda v: np.stack([-v[:, 0], v[:, 2], v[:, 1]], -1)
PIV = {'doorFL': (.900, -.960, 1.0), 'doorFR': (-.900, -.960, 1.0), 'doorRL': (.900, .112, 1.0), 'doorRR': (-.900, .112, 1.0), 'hood': (0, -1.24, 1.33), 'tail': (-.66, 2.10, 1.2), 'steer': (.40, -.70, 1.15)}
SKIN = {'body': 46000, 'doorFL': 5200, 'doorFR': 5200, 'doorRL': 4200, 'doorRR': 4200, 'hood': 5200, 'tail': 11000}; SMALL = {'low': 200, 'high': 160, 'drl': 420, 'turnL': 200, 'turnR': 200, 'tail': 1500, 'brake': 160, 'plate': 200}
MESH, GLOWS = [], []
place = lambda pt, v: web(v - np.array(PIV[pt])) if pt in PIV else web(v - np.array([0, MID, 0]))
for pt in SKIN:
    for m in np.unique(mat[part == pt]):
        k = (part == pt) & (mat == m); v, n, ao, uv, f = reduce(k, SKIN[pt] if m == 'skin' else SMALL[m]); MESH.append((pt, m, place(pt, v), web(n), ao, uv if m != 'plate' else None, f))
        if m in ('low', 'high', 'drl', 'turnL', 'turnR', 'tail', 'brake'):
            for s in (1, -1):
                q = v[(v[:, 0] * s > .02) & (v[:, 2] > .95) & (v[:, 2] < 1.6)]
                if len(q): c = q.mean(0); GLOWS.append([m, *[round(float(x), 3) for x in web((c - [0, MID, 0])[None])[0]], -1 if c[1] < 0 else 1, round(float(np.ptp(q[:, 0])) * 1.6 + .10, 2), round(float(np.ptp(q[:, 2])) * 1.4 + .10, 2)])
    say('减面', pt)
k = part == 'wheel2'; aw, _ = light(P[np.unique(F[k])], N0[np.unique(F[k])], P[F[k]].mean(1), 64); AO[np.unique(F[k])] = np.clip(aw * 1.25, .12, 1); v, n, ao, uv, f = reduce(k, 9000); v = (v - [TRACK, REAR, RW]) * [1, .964, 1]; r = np.hypot(v[:, 1], v[:, 2])
MESH.append(('wheel', 'skin', np.stack([v[:, 0], v[:, 2], -v[:, 1]], -1), np.stack([n[:, 0], n[:, 2], -n[:, 1]], -1), ao, uv, f)); say('车轮')

# ------------------------------------------------------------ 门板、门框、内饰：自己画的

import shape
from shape import box, loft, patch, spin, rotx
XM, XS = {}, {}
for s in (1, -1):
    c = P[F].mean(1); k = (np.where(c[:, 0] > 0, 1, -1) == s) & (mat == 'skin') & ~wh[keep] & ~((c[:, 1] > -1.02) & (c[:, 1] < -.62) & (c[:, 2] > 1.22) & (c[:, 2] < 1.55)) & (c[:, 1] > -1.3) & (c[:, 1] < 1.4) & (c[:, 2] > .5) & (c[:, 2] < 1.80); g = np.zeros((90, 45)); np.maximum.at(g, (((c[k, 1] + 1.3) / .03).astype(int), ((c[k, 2] - .5) / .03).astype(int)), np.abs(c[k, 0]))
    for _ in range(60): n = (np.roll(g, 1, 0) + np.roll(g, -1, 0) + np.roll(g, 1, 1) + np.roll(g, -1, 1)) / 4; g = np.where(g < .5, n, g)
    for _ in range(3): g = (g * 2 + np.roll(g, 1, 0) + np.roll(g, -1, 0) + np.roll(g, 1, 1) + np.roll(g, -1, 1)) / 6
    XM[s] = g
    for _ in range(45): h = np.pad(g, 1, 'edge'); g = (g * 2 + h[:-2, 1:-1] + h[2:, 1:-1] + h[1:-1, :-2] + h[1:-1, 2:]) / 6
    XS[s] = g                                                              # 门里侧用抹平的面，不跟着外面的凹凸走


def shell(s, off, g=None):
    g = (XM if g is None else g)[s]
    def f(u, v):
        u, v = np.broadcast_arrays(np.asarray(u, float), np.asarray(v, float)); a, b = np.clip((u + 1.3) / .03 - .5, 0, 88), np.clip((v - .5) / .03 - .5, 0, 43); i, j = a.astype(int), b.astype(int); a, b = a - i, b - j
        return np.stack([s * ((g[i, j] * (1 - a) + g[i + 1, j] * a) * (1 - b) + (g[i, j + 1] * (1 - a) + g[i + 1, j + 1] * a) * b - off), u, v], -1)
    return f


def wall(pt, m, s, poly, d0, d1, inward):
    """沿轮廓的一圈侧壁，从表面下 d0 到 d1"""
    q = shape.dense(poly, .05); a, b = shell(s, d0)(q[:, 0], q[:, 1]), shell(s, d1, XS)(q[:, 0], q[:, 1]); t = np.roll(q, -1, 0) - np.roll(q, 1, 0); t /= np.maximum(np.linalg.norm(t, axis=1, keepdims=True), 1e-9); w = np.stack([np.zeros(len(q)), t[:, 1], -t[:, 0]], -1) * (1 if shape.area(poly) > 0 else -1) * (-1 if inward else 1); n = len(q)
    V = np.concatenate([a, b]); i = np.arange(n); j = (i + 1) % n; f = np.concatenate([np.stack([i, i + n, j + n], -1), np.stack([i, j + n, j], -1)]); g = np.cross(V[f[:, 1]] - V[f[:, 0]], V[f[:, 2]] - V[f[:, 0]])
    if (g * np.concatenate([w, w])[f[:, 0]]).sum() < 0: f = f[:, ::-1]
    shape.put(pt, m, V, np.concatenate([w, w]), f)


grow = lambda q, d: q + d * np.stack([(lambda t: t[:, 1])(np.roll(q, -1, 0) - np.roll(q, 1, 0)), -(np.roll(q, -1, 0) - np.roll(q, 1, 0))[:, 0]], -1) / np.maximum(np.linalg.norm(np.roll(q, -1, 0) - np.roll(q, 1, 0), axis=1, keepdims=True), 1e-9) * (1 if shape.area(q) > 0 else -1)
for s, e in ((1, 'L'), (-1, 'R')):
    for nm, D, W0 in (('doorF', DOORF, WINF), ('doorR', DOORR, WINR)):
        pt = nm + e; wall(pt, 'paint', s, grow(D, -.004), .002, .085, False); wall('body', 'black', s, grow(D, .004), .004, .13, True); 
        patch(pt, 'inside', shell(s, .085, XS), [tuple(p) for p in grow(D, -.006)], [[tuple(p) for p in W0]], h=.10, r=0, deep=0, out=(-s, 0, 0))
        y0 = -.42 if nm == 'doorF' else .52; x = s * .80; box(pt, 'black', (x, y0, .985), (.075, .56, .055), .02); box(pt, 'seat', (x + s * .02, y0, .80), (.04, .62, .26), .03); box(pt, 'chrome', (x + s * .005, y0 - .20, 1.12), (.03, .13, .03), .01)
    loft('body', 'black', [[(s * (shell(s, .10)(.118, z)[0] * s), .118 - .055, z), (s * (shell(s, .05)(.118, z)[0] * s), .118 - .055, z), (s * (shell(s, .05)(.118, z)[0] * s), .118 + .055, z), (s * (shell(s, .16)(.118, z)[0] * s), .118 + .055, z)] for z in np.linspace(.58, 1.75, 8)], smooth=20)
for pt, f, q, o in GLASS:
    q = [tuple(x) for x in q]; e = 0 if o[0] else 1; sg = o[e]; g = lambda d: [tuple(x) for x in grow(np.array(q), d)]
    patch(pt, 'glass', lambda a, b, f=f: f(a, b), g(.004), h=.10, r=0, deep=0, out=o); patch(pt, 'black', lambda a, b, f=f, sg=sg: f(a, b, sg * .004), g(.007), [g(-.016)], h=.06, r=0, deep=.03, bevel=.003, out=o)
# 机舱：托盘、发动机盖板、蓄电池、空滤和两根撑杆
box('body', 'inside', (0, -1.70, .925), (1.54, .98, .05), .02); box('body', 'black', (0, -1.66, 1.02), (.60, .56, .15), .05); box('body', 'chrome', (0, -1.66, 1.098), (.34, .05, .012), .005); box('body', 'black', (.54, -1.42, 1.02), (.24, .32, .15), .03); box('body', 'seat', (.54, -1.42, 1.10), (.20, .28, .02), .01)
box('body', 'black', (-.54, -1.46, 1.02), (.30, .40, .16), .05); box('body', 'black', (-.50, -1.92, 1.00), (.36, .20, .12), .03); box('body', 'black', (.50, -1.92, 1.00), (.30, .22, .12), .04); box('body', 'black', (0, -2.10, 1.03), (1.30, .07, .13), .02)
own = dict(shape.buckets); shape.buckets.clear(); shape.cabin(); shape.under(1.41, RW); inner = dict(shape.buckets)
turnv = lambda v, dz: np.stack([-v[:, 0], -v[:, 1] + MID, v[:, 2] + dz], -1)
for mine, ((pt, m), b) in [(1, x) for x in own.items()] + [(0, x) for x in inner.items()]:
    v, n, f = np.concatenate(b[0]), np.concatenate(b[1]), np.concatenate(b[2])
    if not mine and pt != 'steer': v, n = turnv(v, .09 if pt == 'body' else 0), n * [-1, -1, 1]
    if pt == 'steer': v, n = v * [-1, -1, 1], n * [-1, -1, 1]; MESH.append((pt, m, web(v), web(n), np.full(len(v), .5), None, f)); continue
    if pt == 'chassis': ao = np.ones(len(v))
    elif pt == 'body': ao = np.clip(.16 + (v[:, 2] - .5) * .34, .10, .6)
    else: ao = np.clip(.30 + (v[:, 2] - .6) * .35, .2, .75)
    MESH.append((pt, m, place(pt, v), web(n), ao, None, f))
say('内饰')

# ------------------------------------------------------------ 贴图：车漆的地方换成纯绿，绿的深浅是细节，网页里再换成选的颜色

m = MR[..., 2]; paint = np.clip((m - .35) / .3, 0, 1); lum = ALB[..., :3] @ [.3, .59, .11]; h, w = lum.shape
for t in (U[badf][:, :, 0] * w, ): pass
q = U[badf].reshape(-1, 2); i, j = np.clip((q[:, 1] * h).astype(int), 1, h - 2), np.clip((q[:, 0] * w).astype(int), 1, w - 2)
for a in (-1, 0, 1):
    for b in (-1, 0, 1): paint[i + a, j + b] = 1; lum[i + a, j + b] = .8


def blur(a, s):
    k = np.exp(-.5 * (np.arange(-3 * s, 3 * s + 1) / s) ** 2); k /= k.sum(); a = np.apply_along_axis(lambda r: np.convolve(r, k, 'same'), 0, a); return np.apply_along_axis(lambda r: np.convolve(r, k, 'same'), 1, a)


loc = blur(lum * paint, 10) / np.maximum(blur(paint, 10), 1e-3); det = np.clip(lum / np.maximum(loc, .05), .35, 1.) ; tex = ALB[..., :3] * (1 - paint[..., None]) + np.stack([0 * det, det, 0 * det], -1) * paint[..., None]
im = bpy.data.images.new('t', w, h, alpha=False); im.colorspace_settings.name = 'sRGB'; im.pixels.foreach_set(np.concatenate([tex, np.ones((h, w, 1))], -1).astype(np.float32).ravel()); im.file_format = 'WEBP'; tp = OUT + '.webp'; im.save(filepath=tp, quality=90); tb = open(tp, 'rb').read(); os.remove(tp)
head = {'pivot': {k: [round(float(x), 4) for x in web((np.array(v) - [0, MID, 0])[None])[0]] for k, v in PIV.items()}, 'axle': [round(FRONT - MID, 3), round(REAR - MID, 3)], 'track': TRACK, 'radius': RW, 'size': [1.96, 1.905, 4.985], 'glow': GLOWS, 'inner': 1}
pack.write(OUT, MESH, head, [('skin.webp', tb)]); say('完成'); print(GLOWS)
