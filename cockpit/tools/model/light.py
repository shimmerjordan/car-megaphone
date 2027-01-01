"""把做好的车模减成车机用的轻量版：面少，明暗和细节烤进一张贴图，画的时候不用再算光。

读 model.bin（tank400.py、suv.py 做出来的），每个部件减面，重新排贴图，再从原来的细网格上把颜色、遮蔽和棱角的明暗抄到新贴图上。
车漆的地方仍然是纯绿，绿的深浅就是明暗，网页里换成选的颜色。灯、玻璃、底盘还是分开的。

用法：blender -b --factory-startup -P tools/model/light.py -- 细的.bin 轻的.bin [贴图边长]
"""
import json, math, os, struct, sys, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import bpy
import numpy as np
from mathutils import Vector
from mathutils.bvhtree import BVHTree
import pack

SRC, OUT, *REST = sys.argv[sys.argv.index('--') + 1:]; SIZE = int(REST[0]) if REST else 1024; T0 = time.time()
say = lambda *m: print(f'[{time.time() - T0:5.1f}s]', *m, flush=True)

LAMPS = ('drl', 'low', 'high', 'turnL', 'turnR', 'tail', 'brake', 'back')
# 每个部件的车壳减到多少个面。别的材质按比例减
SHELL = {'body': 12000, 'hood': 900, 'tail': 2200, 'doorFL': 2800, 'doorFR': 2800, 'doorRL': 2400, 'doorRR': 2400, 'wheel': 2400}
REST_K = {'black': .22, 'trim': .25, 'inside': .5, 'seat': .5, 'chrome': .3, 'paint': .5, 'plate': .3, 'glass': .45, 'rubber': .11, 'rim': .6, 'chassis': .6, 'lamp': .5}
LAMP_K = {'tail': .35, 'drl': .5, 'low': .5, 'high': .5, 'turnL': .5, 'turnR': .5, 'brake': .5, 'back': .5}
# 看不清的地方贴图给得少，轮子给得多
SMALL = 40                                                                 # 贴图上不到这么多个点的碎块只给一种颜色
DENSE = {'inside': .25, 'seat': .25, 'black': .45, 'chassis': .4, 'plate': .6}
COLOR = {'paint': (0, 1, 0), 'black': '#121416', 'chrome': '#a9afb5', 'rubber': '#101112', 'rim': '#3a3e43', 'inside': '#1b1d20', 'seat': '#3a2f28', 'plate': '#d9e6dd', 'trim': '#17191b', 'chassis': '#34383d', 'lamp': '#0b0c0e',
         'drl': '#cfd6dc', 'low': '#aab4bd', 'high': '#aab4bd', 'turnL': '#8a5a1c', 'turnR': '#8a5a1c', 'tail': '#7a1216', 'brake': '#8a1216', 'back': '#b9bfc4'}


def rgb(c): return np.array(c, float) if isinstance(c, tuple) else np.array([int(c[i:i + 2], 16) / 255 for i in (1, 3, 5)])


def read(path):
    b = open(path, 'rb').read(); n = struct.unpack('<I', b[4:8])[0]; h = json.loads(b[8:8 + n]); v = 8 + n; i = v + sum(m['v'] * (16 if m.get('uv') else 12) for m in h['mesh']); out = []
    for m in h['mesh']:
        t = [('p', '<i2', 3), ('a', '<u2'), ('n', 'i1', 3), ('q', 'i1')] + ([('t', '<u2', 2)] if m.get('uv') else []); r = np.frombuffer(b, t, m['v'], v); f = np.frombuffer(b, '<u2', m['i'], i).reshape(-1, 3).astype(np.int64)
        out.append({'part': m['part'], 'mat': m['mat'], 'P': r['p'] * 1e-4, 'A': r['a'] / 65535, 'N': r['n'] / 127, 'T': r['t'] / 65535 if m.get('uv') else None, 'F': f}); v += m['v'] * (16 if m.get('uv') else 12); i += m['i'] * 2 + (2 if m['i'] % 2 else 0)
    return h, out, b[i:i + h['tex'][0]['size']] if h.get('tex') else None


def image(data):
    p = OUT + '.src.webp'; open(p, 'wb').write(data); im = bpy.data.images.load(p); im.colorspace_settings.name = 'Non-Color'; w, h = im.size; a = np.empty(w * h * 4, np.float32); im.pixels.foreach_get(a); os.remove(p); return a.reshape(h, w, 4)[..., :3]


def weld(P, F):
    _, first, back = np.unique(np.round(P * 2e4).astype(np.int64), axis=0, return_index=True, return_inverse=True); f = back.ravel()[F]; ok = (f[:, 0] != f[:, 1]) & (f[:, 1] != f[:, 2]) & (f[:, 0] != f[:, 2]); return P[first], f[ok]


def mesh(P, F):
    me = bpy.data.meshes.new('m'); me.vertices.add(len(P)); me.vertices.foreach_set('co', P.astype(np.float32).ravel()); me.loops.add(F.size); me.loops.foreach_set('vertex_index', F.astype(np.int32).ravel()); me.polygons.add(len(F)); me.polygons.foreach_set('loop_start', np.arange(0, F.size, 3, dtype=np.int32)); me.update(calc_edges=True); me.validate(); return me


def thin(P, F, target):
    """减到 target 个面，只动位置。边上的点不多就锁住：门缝、窗洞的边不变，旁边的部件才对得上"""
    P, F = weld(P, F); o = bpy.data.objects.new('m', mesh(P, F)); bpy.context.scene.collection.objects.link(o)
    if len(F) > target:
        d = o.modifiers.new('d', 'DECIMATE'); d.ratio = target / len(F); e, c = np.unique(np.sort(np.concatenate([F[:, [0, 1]], F[:, [1, 2]], F[:, [2, 0]]]), 1), axis=0, return_counts=True); rim = np.unique(e[c == 1])
        if 0 < len(rim) < target * .45: g = o.vertex_groups.new(name='g'); g.add(np.setdiff1d(np.arange(len(P)), rim).tolist(), 1., 'REPLACE'); d.vertex_group = 'g'
    q = o.evaluated_get(bpy.context.evaluated_depsgraph_get()).to_mesh(); q.calc_loop_triangles(); t = np.empty(len(q.loop_triangles) * 3, np.int32); q.loop_triangles.foreach_get('vertices', t); c = np.empty(len(q.vertices) * 3, np.float32); q.vertices.foreach_get('co', c); bpy.data.objects.remove(o)
    return weld(c.reshape(-1, 3).astype(float), t.reshape(-1, 3))


def frames(m, glass, face):
    """黑件里挨着玻璃的那几圈窗框，和剩下的。窗框离车壳只有几毫米，减多了就陷进去，所以只减一半，还往外挪几毫米"""
    P, F = weld(m['P'], m['F']); lab = np.arange(len(P))
    while True:                                                            # 连在一起的算一块
        was = lab.copy(); low = lab[F].min(1); np.minimum.at(lab, F.ravel(), np.repeat(low, 3)); lab = lab[lab]
        if (lab == was).all(): break
    if not len(glass): return P, F[:0], F
    d = [np.linalg.norm(glass - p, axis=1) for p in P]; far = np.array([x.min() for x in d]) > .08; out = np.isin(lab, lab[far]); loose = out[F[:, 0]]; P = P + face[[x.argmin() for x in d]] * ((.009 if m['part'] == 'body' else .005) * ~out)[:, None]; return P, F[~loose], F[loose]


bpy.ops.wm.read_factory_settings(use_empty=True)
HEAD, MESHES, TEX = read(SRC); TEX = image(TEX) if TEX else None; TEX is None and (SHELL.update(tail=2600), REST_K.update(black=.34, rubber=.15)); PARTS = list(dict.fromkeys(m['part'] for m in MESHES)); say('细网格', sum(len(m['F']) for m in MESHES), '个面')

# ------------------------------------------------------------ 每个部件的细网格：抄颜色的时候从它上面取


class Fine:
    def __init__(s, ms):
        k, P, F, N, A, T, C = 0, [], [], [], [], [], []
        for m in ms: P.append(m['P']); F.append(m['F'] + k); N.append(m['N']); A.append(m['A']); T.append(m['T'] if m['T'] is not None else np.full((len(m['P']), 2), -1.)); C.append(np.repeat(rgb(COLOR.get(m['mat'], '#808080') if m['mat'] != 'skin' else (0, 1, 0))[None], len(m['F']), 0)); k += len(m['P'])
        s.P, s.F, s.N, s.A, s.T, s.C = (np.concatenate(x) for x in (P, F, N, A, T, C)); s.tree = BVHTree.FromPolygons(s.P.tolist(), s.F.tolist(), all_triangles=True)

    def near(s, p, n, far=.03):
        """从外往里看，先碰到的那个面；碰不到就取最近的"""
        q = Vector(p); d = Vector(n); h = s.tree.ray_cast(q + d * far, -d, far * 2)
        if h[0] is None or (s.N[s.F[h[2]]].sum(0) @ n) < 0: h = s.tree.find_nearest(q)
        return h[2], np.array(h[0])

    def bary(s, f, p):
        a, b, c = s.P[s.F[f, 0]], s.P[s.F[f, 1]], s.P[s.F[f, 2]]; e, g, d = b - a, c - a, p - a; x, y, z, u, v = (e * e).sum(1), (e * g).sum(1), (g * g).sum(1), (d * e).sum(1), (d * g).sum(1); k = np.maximum(x * z - y * y, 1e-18); v1 = np.clip((z * u - y * v) / k, 0, 1); w1 = np.clip((x * v - y * u) / k, 0, 1 - v1); return np.stack([1 - v1 - w1, v1, w1], -1)


def normals(P, F, fine, crease=42):
    """每个角的法线：同一点上朝向接近的面取平均，再用细网格上的朝向校正，大平面才不会鼓"""
    fn = np.cross(P[F[:, 1]] - P[F[:, 0]], P[F[:, 2]] - P[F[:, 0]]); ar = np.linalg.norm(fn, axis=1); un = fn / np.maximum(ar, 1e-12)[:, None]; cs = math.cos(math.radians(crease)); at = [[] for _ in range(len(P))]
    for i, f in enumerate(F):
        for v in f: at[v].append(i)
    out = np.zeros((len(F), 3, 3))
    for v, l in enumerate(at):
        if not l: continue
        l = np.array(l); u = un[l]; same = u @ u.T > cs; s = (same[..., None] * (u * ar[l][:, None])[None]).sum(1); s /= np.maximum(np.linalg.norm(s, axis=1, keepdims=True), 1e-12)
        for k, i in enumerate(l): out[i, list(F[i]).index(v)] = s[k]
    if fine is None: return out
    # 往面里挪一点再取：棱上的点两边朝向不同，这样取到的是自己这一边的
    mid = P[F].mean(1)
    for i in range(len(F)):
        for k in range(3):
            n = out[i, k]; f, p = fine.near(P[F[i, k]] * .86 + mid[i] * .14, n); w = fine.bary(np.array([f]), p[None])[0]; m = w @ fine.N[fine.F[f]]; l = np.linalg.norm(m)
            if l > .5 and m @ n / l > .72: m = m / l; n = n * .1 + m * .9; out[i, k] = n / np.linalg.norm(n)
    # 同一点上差得不多的再合成一个，面和面之间才接得上
    was = out.copy()
    for v, l in enumerate(at):
        if len(l) < 2: continue
        ks = [list(F[i]).index(v) for i in l]; N = was[l, ks]; same = N @ N.T > math.cos(math.radians(16)); s = (same[..., None] * (N * ar[l][:, None])[None]).sum(1); out[l, ks] = s / np.maximum(np.linalg.norm(s, axis=1, keepdims=True), 1e-12)
    return out


# ------------------------------------------------------------ 减面

FINE = {p: Fine([m for m in MESHES if m['part'] == p and m['mat'] != 'glass']) for p in PARTS if p not in ('chassis', 'steer')}; LIGHT, KEEP = [], []
for m in MESHES:
    p, k, n = m['part'], m['mat'], len(m['F'])
    if p == 'chassis': KEEP.append(m); continue
    if k == 'glass' or p == 'steer': v, f = thin(m['P'], m['F'], n if k == 'glass' else max(40, int(n * .5))); KEEP.append(dict(m, P=v, F=f, soft=1)); continue
    if k == 'black':
        g = [np.concatenate([g[a] for g in MESHES if g['part'] == p and g['mat'] == 'glass'] or [np.zeros((0, 3))]) for a in 'PN']; v, rim, rest = frames(m, *g)
        if len(rim): a, b = thin(v, rim, len(rim) // 2); LIGHT.append({'part': p, 'mat': k, 'P': a, 'F': b}); m = dict(m, P=v, F=rest); n = len(rest)
        if not n: continue
    main = k == 'skin' or k == 'paint' and n > 1200
    t = SHELL.get(p, 800) if main else max(24, int(n * LAMP_K.get(k, REST_K.get(k, .5)))); v, f = thin(m['P'], m['F'], t); LIGHT.append({'part': p, 'mat': k, 'P': v, 'F': f})
for p in PARTS: say(p, {m['mat']: len(m['F']) for m in LIGHT + KEEP if m['part'] == p})

# ------------------------------------------------------------ 排贴图：全部放进一个物体里一起展开

k, P, F, OWN = 0, [], [], []
for i, m in enumerate(LIGHT): P.append(m['P'] + [0, 0, i * 20.]); F.append(m['F'] + k); OWN.append(np.full(len(m['F']), i)); k += len(m['P'])
P, F, OWN = np.concatenate(P), np.concatenate(F), np.concatenate(OWN); o = bpy.data.objects.new('a', mesh(P, F)); bpy.context.scene.collection.objects.link(o); bpy.context.view_layer.objects.active = o; o.select_set(True); assert len(o.data.polygons) == len(F)
bpy.ops.object.mode_set(mode='EDIT'); bpy.ops.mesh.select_all(action='SELECT'); bpy.ops.uv.smart_project(angle_limit=math.radians(75), island_margin=.0, area_weight=.3, correct_aspect=False, scale_to_bounds=False); bpy.ops.object.mode_set(mode='OBJECT')
uv = np.empty(len(o.data.loops) * 2, np.float32); o.data.uv_layers.active.data.foreach_get('uv', uv); uv = uv.reshape(-1, 3, 2).astype(float)
# 先按真实大小统一疏密，再按重要程度缩放，最后挤进一张图
area = lambda t: np.abs(np.cross(t[:, 1] - t[:, 0], t[:, 2] - t[:, 0])) if t.shape[2] == 2 else np.linalg.norm(np.cross(t[:, 1] - t[:, 0], t[:, 2] - t[:, 0]), axis=1); edge = {}
root = np.arange(len(F))


def find(a):
    while root[a] != a: root[a] = root[root[a]]; a = root[a]
    return a


for i in range(len(F)):                                                    # 边两头的贴图坐标都一样的算同一块
    for e in range(3):
        a, b = F[i, e], F[i, (e + 1) % 3]; x, y = uv[i, e], uv[i, (e + 1) % 3]
        if a > b: a, b, x, y = b, a, y, x
        q = edge.setdefault((a, b), []); [root.__setitem__(find(i), find(j)) for j, x1, y1 in q if abs(x1 - x).sum() + abs(y1 - y).sum() < 1e-5]; q.append((i, x, y))
isle = np.array([find(i) for i in range(len(F))]); au, aw = area(uv), area(P[F]); _, isle = np.unique(isle, return_inverse=True); su, sw = np.bincount(isle, au), np.bincount(isle, aw); mids = np.stack([np.bincount(isle, uv[..., j].mean(1)) / np.bincount(isle) for j in range(2)], -1)
want = np.ones(isle.max() + 1); want[isle] = [DENSE.get(LIGHT[i]['mat'], 1.) * (1.25 if LIGHT[i]['part'] == 'wheel' else 1.) for i in OWN]; s = np.sqrt(sw / np.maximum(su, 1e-12)) * want; uv = (uv - mids[isle][:, None]) * s[isle][:, None, None] * .1 + mids[isle][:, None]
# 太小的碎块不占地方：每块只给一种颜色，排在图最上面一条色板里。大的挤在下面
px = np.bincount(isle, area(uv)) / 2; total = px.sum(); FLAT = px * (SIZE * SIZE * .55 / total) < SMALL; flat = FLAT[isle]; PAL = 3; rows = math.ceil(FLAT.sum() / (SIZE // PAL)); top = (rows * PAL + 4) / SIZE
o.data.uv_layers.active.data.foreach_set('uv', uv.astype(np.float32).ravel()); o.data.polygons.foreach_set('select', ~flat); o.data.update(); bpy.context.tool_settings.mesh_select_mode = (False, False, True)
bpy.ops.object.mode_set(mode='EDIT'); bpy.ops.uv.select_all(action='SELECT'); bpy.ops.uv.pack_islands(rotate=True, scale=True, margin_method='FRACTION', margin=1.6 / SIZE, shape_method='CONCAVE'); bpy.ops.object.mode_set(mode='OBJECT')
uv = np.empty(len(o.data.loops) * 2, np.float32); o.data.uv_layers.active.data.foreach_get('uv', uv); uv = uv.reshape(-1, 3, 2).astype(float); big = uv[~flat]; lo, hi = big.min((0, 1)), big.max((0, 1)); uv[~flat] = (big - lo) / (hi - lo) * [1 - 4 / SIZE, 1 - top - 4 / SIZE] + 2 / SIZE
say('贴图', isle.max() + 1, '块，其中', FLAT.sum(), '块只用一种颜色；大的占了', f'{area(uv[~flat]).sum() / 2:.0%}', '拉伸', np.round((hi - lo) / (1, 1 - top), 2))

# ------------------------------------------------------------ 抄颜色

SPOT = np.array([[4, 1, 1], [1, 4, 1], [1, 1, 4], [2, 2, 1], [1, 2, 2], [2, 1, 2]]) / np.array([6, 6, 6, 5, 5, 5])[:, None]; SUM = np.zeros((len(FLAT), 4)); NRM = np.zeros((len(F), 3, 3)); IMG, GOT = np.zeros((SIZE, SIZE, 3)), np.zeros((SIZE, SIZE), bool); tone = lambda a: a * a * (1.6 - .6 * a)
for i, m in enumerate(LIGHT):
    k = OWN == i; fine = FINE[m['part']]; NRM[k] = normals(m['P'], m['F'], fine)
say('法线')
for i, m in enumerate(LIGHT):
    k = np.nonzero(OWN == i)[0]; fine = FINE[m['part']]; V, UV, N = m['P'][m['F']], uv[k] * SIZE, NRM[k]; X, Y, W, I = [], [], [], []
    for j in range(len(k)):
        if flat[k[j]]: X.append(np.zeros(6)); Y.append(np.full(6, -1.)); W.append(SPOT); I.append(np.full(6, j)); continue      # 碎块在面上取六个点，最后平均
        # 贴图上这个三角盖住的每个点，边上多留一点
        t = UV[j]; x0, y0 = np.floor(t.min(0) - 1).astype(int); x1, y1 = np.ceil(t.max(0) + 1).astype(int); gx, gy = np.meshgrid(np.arange(max(x0, 0), min(x1, SIZE)) + .5, np.arange(max(y0, 0), min(y1, SIZE)) + .5); a, b, c = t; d = (b[0] - a[0]) * (c[1] - a[1]) - (c[0] - a[0]) * (b[1] - a[1])
        if abs(d) < 1e-9: continue
        v = ((gx - a[0]) * (c[1] - a[1]) - (c[0] - a[0]) * (gy - a[1])) / d; w = ((b[0] - a[0]) * (gy - a[1]) - (gx - a[0]) * (b[1] - a[1])) / d; lim = .75 * max(np.linalg.norm(b - a), np.linalg.norm(c - a), np.linalg.norm(c - b)) / abs(d); g = (v > -lim) & (w > -lim) & (v + w < 1 + lim)
        X.append(gx[g]); Y.append(gy[g]); W.append(np.stack([1 - v - w, v, w], -1)[g]); I.append(np.full(g.sum(), j))
    X, Y, W, I = (np.concatenate(a) for a in (X, Y, W, I)); inside = (W > -1e-6).all(1); od = np.argsort(inside, kind='stable'); X, Y, W, I = X[od], Y[od], W[od], I[od]; c = np.clip(W, 0, 1); c /= c.sum(1, keepdims=True); p = (V[I] * c[..., None]).sum(1); n = (N[I] * c[..., None]).sum(1); n /= np.maximum(np.linalg.norm(n, axis=1, keepdims=True), 1e-9)
    hit = [fine.near(a, b) for a, b in zip(p, n)]; f = np.array([h[0] for h in hit]); q = np.array([h[1] for h in hit]); w = fine.bary(f, q); nh = (fine.N[fine.F[f]] * w[..., None]).sum(1); nh /= np.maximum(np.linalg.norm(nh, axis=1, keepdims=True), 1e-9); ao = (fine.A[fine.F[f]] * w).sum(1); col = fine.C[f].copy(); t = (fine.T[fine.F[f]] * w[..., None]).sum(1); has = fine.T[fine.F[f, 0], 0] >= 0
    if TEX is not None and has.any():
        h, wd = TEX.shape[:2]; x, y = np.clip(t[has, 0] * wd - .5, 0, wd - 1.001), np.clip(t[has, 1] * h - .5, 0, h - 1.001); a, b = x.astype(int), y.astype(int); u, z = (x - a)[:, None], (y - b)[:, None]; b1, a1 = np.minimum(b + 1, h - 1), np.minimum(a + 1, wd - 1); col[has] = (TEX[b, a] * (1 - u) + TEX[b, a1] * u) * (1 - z) + (TEX[b1, a] * (1 - u) + TEX[b1, a1] * u) * z
    # 细网格的棱角朝上还是朝下，和减面以后的差多少，当成明暗留下来；再乘上遮蔽
    d = np.clip((.62 + .38 * nh[:, 1]) / (.62 + .38 * n[:, 1]), .55, 1.35); sh = np.clip((.16 + .84 * tone(ao)) * d, 0, 1.12); lit = m['mat'] in LAMPS; col = np.clip(col ** 2.2 * (sh ** 1.0 if not lit else np.maximum(sh, .7))[:, None], 0, 1) ** (1 / 2.2)
    e = Y < 0; np.add.at(SUM, isle[k[I[e]]], np.c_[col[e], np.ones(e.sum())] * aw[k[I[e]]][:, None]); X, Y, col, inside = X[~e], Y[~e], col[~e], inside[od][~e]
    xi, yi = X.astype(int), Y.astype(int); free = ~GOT[yi, xi] | inside; IMG[yi[free], xi[free]] = col[free]; GOT[yi, xi] = True
ids = np.nonzero(FLAT)[0]; tint = SUM[ids, :3] / np.maximum(SUM[ids, 3:], 1e-12); od = np.lexsort((tint.sum(1), tint[:, 1] - tint[:, 0] > .1)); cell = np.zeros(len(FLAT), int); cell[ids[od]] = np.arange(len(ids)); n = SIZE // PAL
for i, c in zip(ids[od], tint[od]): y, x = SIZE - (cell[i] // n + 1) * PAL, cell[i] % n * PAL; IMG[y:y + PAL, x:x + PAL] = c; GOT[y:y + PAL, x:x + PAL] = True
uv[flat] = (np.stack([cell[isle[flat]] % n * PAL + PAL / 2, SIZE - (cell[isle[flat]] // n + .5) * PAL], -1) / SIZE)[:, None]
say('抄好', f'{GOT.mean():.0%}')
for _ in range(6):                                                         # 空的地方往外涂一圈，缩小以后边上不发黑
    s, c = np.zeros_like(IMG), np.zeros(GOT.shape)
    for a, b in ((1, 0), (-1, 0), (0, 1), (0, -1)): g = np.roll(GOT, (a, b), (0, 1)); s += np.roll(IMG, (a, b), (0, 1)) * g[..., None]; c += g
    e = ~GOT & (c > 0); IMG[e] = s[e] / c[e][:, None]; GOT |= e
im = bpy.data.images.new('t', SIZE, SIZE, alpha=False); im.colorspace_settings.name = 'Non-Color'; im.pixels.foreach_set(np.concatenate([IMG, np.ones((SIZE, SIZE, 1))], -1).astype(np.float32).ravel()); im.file_format = 'WEBP'; tp = OUT + '.webp'; im.save(filepath=tp, quality=88); tb = open(tp, 'rb').read(); os.remove(tp)

# ------------------------------------------------------------ 写出来：一个部件一块，灯各自一块

MESH = []
for p in PARTS:
    for g in ['skin'] + list(LAMPS):
        l = [i for i, m in enumerate(LIGHT) if m['part'] == p and (m['mat'] == g if g in LAMPS else m['mat'] not in LAMPS)]
        if not l: continue
        k = np.isin(OWN, l); v = (P[F[k]] - np.stack([0 * OWN[k], 0 * OWN[k], OWN[k] * 20.], -1)[:, None]).reshape(-1, 3); MESH.append((p, g, v, NRM[k].reshape(-1, 3), np.ones(len(v)), uv[k].reshape(-1, 2), np.arange(len(v)).reshape(-1, 3)))
for m in KEEP:
    if m.get('soft'): n = normals(m['P'], m['F'], None); MESH.append((m['part'], m['mat'], m['P'][m['F']].reshape(-1, 3), n.reshape(-1, 3), np.full(m['F'].size, .7), None, np.arange(m['F'].size).reshape(-1, 3)))
    else: MESH.append((m['part'], m['mat'], m['P'], m['N'], m['A'], None, m['F']))
HEAD = {k: v for k, v in HEAD.items() if k not in ('mesh', 'tex', 'glow')}; HEAD['baked'] = 1; HEAD['inner'] = 1
pack.write(OUT, MESH, HEAD, [('skin.webp', tb)]); say('完成')
