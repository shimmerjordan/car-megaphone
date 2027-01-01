"""黑堂的厅：尖拱大窗、束柱、肋拱、铸铁墙、黄铜管风琴、烛架。同一个场景换灯渲染四遍：窗光（带透明，窗格是空的，彩色玻璃由 grim_glass.py 补上）、烛光、炉火、冷光，后三样存成一张图的红绿蓝，由着色器按实时数据调亮暗。
窗外的残塔在 grim_ruins.py。用法：blender -b --factory-startup -P tools/art/grim_hall.py -- <输出目录> [draft]"""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from kit import *
from room import *

FO, HY, CZ = 1144., 430., 1.7                                                    # 焦距（像素）、地平线在第几行、眼睛高
def W(x, y, d): return ((x - 960) * d / FO, d, CZ + (HY - y) * d / FO)            # 屏上的一点，放到离眼睛 d 米的地方
def K(d): return d / FO                                                          # 那里 1 像素是多少米


def lancet(cx, w, sill, spring, apex, n=18):
    """尖拱的外形，像素，顺时针"""
    a, h = w / 2, spring - apex; r = (a * a + h * h) / (2 * a); t = math.asin(min(1, h / r)); L_ = [(cx - a + r - r * math.cos(t * i / n), spring - r * math.sin(t * i / n)) for i in range(n + 1)]
    return [(cx - a, sill)] + L_ + [(2 * cx - x, y) for x, y in L_[::-1][1:]] + [(cx + a, sill)]


def wall(poly, d0, d1, m, holes=(), bevel=1.5, seg=2):
    """竖着的板，形状是屏上的像素（按 d0 处的比例），从 d0 到 d1 米"""
    k = K(d0); c = bpy.data.curves.new('wall', 'CURVE'); c.dimensions = '2D'; c.fill_mode = 'BOTH'
    for q in [poly] + list(holes):
        sp = c.splines.new('POLY'); sp.points.add(len(q) - 1); sp.use_cyclic_u = True
        for i, p in enumerate(q): sp.points[i].co = ((p[0] - 960) * k, CZ + (HY - p[1]) * k, 0, 1)
    b = bevel * k; c.extrude = max(.001, (d1 - d0) / 2 - b); c.bevel_depth = b; c.bevel_resolution = seg; c.offset = -b; o = bpy.data.objects.new('wall', c); bpy.context.scene.collection.objects.link(o); o.rotation_euler = (math.pi / 2, 0, 0); o.location = (0, (d0 + d1) / 2, 0); c.materials.append(m); return o


def edge(q, d, r, m, cyc=False): return tube([W(x, y, d) for x, y in q], r * K(d), m, 5, cyc)


# 烛台上每支蜡烛的位置，着色器里用同一个式子算火苗：第 i 支在 x = 664 + 25·i，烛头在 y = 541 − 40·fract(i·0.618 + 0.2)，右边对称
CAN = [(664 + 25 * i, 541 - 40 * ((i * .618 + .2) % 1)) for i in range(8)]


def hall():
    s = start(1920, 720, 160, '#0a0c14', .22, '#141a2c', view=1); random.seed(11); c = s.camera; c.data.type = 'PERSP'; c.data.sensor_fit = 'HORIZONTAL'; c.data.sensor_width = 36; c.data.lens = 36 * FO / 1920; c.data.shift_y = (HY - 360) / 1920; c.location = (0, 0, CZ); c.rotation_euler = (math.pi / 2, 0, 0); c.data.clip_end = 100; s.cycles.max_bounces = 5
    st = mat('st', '#2b2a30', .35, .62, .34, 5, wear=.35, wearc='#6c6a74', vary=.34); ir = mat('ir', '#1c1b20', .8, .46, .22, 7, wear=.5, wearc='#7d7682', vary=.3); dk = mat('dk', '#0d0c0f', .6, .6, .2, 9, vary=.3); br = mat('br', '#8a5a20', 1, .30, .08, 12, wear=.8, wearc='#f2c674', vary=.4); b2 = mat('b2', '#4f3214', 1, .44, .14, 14, wear=.6, wearc='#b88c46', vary=.4)
    fl = mat('fl', '#17161b', .75, .30, .16, 3, vary=.4); wx = mat('wx', '#d8c39a', 0, .42, .08, 10, sss=.4, vary=.12); wr = mat('wr', '#8c1a14', 0, .40, .08, 10, sss=.3, vary=.2); ld = mat('ld', '#0b0a0c', .7, .5); cb = mat('cb', '#0a0909', .1, .55, .3, 30)
    D0 = 9.; mid = lancet(960, 330, 474, 232, 26); sd = [lancet(c_, 132, 474, 168, 52) for c_ in (712, 1208)]
    out = [(430, -120), (1490, -120), (1490, 720), (430, 720)]
    grow = lambda q, cx, a, sill: [(cx + (x - cx) * (1 + a), y - (sill - y) * a * .5 + (a * 26 if y >= sill - 1 else 0)) for x, y in q]
    for k in range(4):                                                               # 窗洞一层层往外退
        a = .035 * k; wall(out, D0 - .17 * k - .17, D0 - .17 * k, st, [grow(mid, 960, a, 474)] + [grow(q, c_, a * 1.5, 474) for q, c_ in zip(sd, (712, 1208))], 2.2)
        for q, c_, w_ in ((mid, 960, 1), (sd[0], 712, 1.5), (sd[1], 1208, 1.5)): edge(grow(q, c_, a * w_ + .004, 474), D0 - .17 * k - .17, 3.4 if k != 1 else 5., ir if k % 2 else st)
    for x in (788, 1132): edge([(x, 474), (x, -40)], D0 - .62, 8, st); edge([(x - 9, 474), (x - 9, -40)], D0 - .56, 4, st); edge([(x + 9, 474), (x + 9, -40)], D0 - .56, 4, st)
    # 大窗上半截的花格和彩色玻璃，下半截只有细铅条
    G = D0 - .06; arc = lambda cx, cy, r, a0, a1, n=28: [(cx + r * math.cos(math.radians(a0 + (a1 - a0) * i / n)), cy + r * math.sin(math.radians(a0 + (a1 - a0) * i / n))) for i in range(n + 1)]
    edge([(795, 206), (1125, 206)], G - .05, 5.5, ir); edge(arc(960, 118, 58, 0, 360), G - .05, 6, ir); edge(arc(960, 118, 66, 0, 360), G - .02, 2.2, ir)
    for x in (850, 905, 960, 1015, 1070): edge([(x, 206), (x, 474)], G, 1.5 if x != 960 else .01, ld)
    for y in (296, 386): edge([(795, y), (1125, y)], G, 1.5, ld)
    for c_, q in zip((712, 1208), sd):
        for x in (-33, 0, 33): edge([(c_ + x, 474), (c_ + x, 168)], G, 1.5, ld)
        for y in range(168, 474, 61): edge([(c_ - 66, y), (c_ + 66, y)], G, 1.6 if y > 168 else 4., ld if y > 168 else ir)
    # 窗台、护墙、铆钉
    box(-3.3, 3.3, 8.02, 8.5, W(0, 484, 8.3)[2] - .10, W(0, 476, 8.3)[2], st, .03); box(-3.3, 3.3, 8.18, 8.42, -.6, W(0, 484, 8.3)[2], ir, .02)
    for i in range(14): x = -2.9 + i * 5.8 / 13; box(x - .02, x + .02, 8.10, 8.2, 0, 1.2, dk, .01); stud((x, 8.12, 1.10), .022, b2)
    # 管风琴：中间高两边低，刹车时喷汽
    for i in range(-6, 7):
        x = 960 + i * 15.2; y0 = 474 + abs(i) * 6.5 + (4 if i % 2 else 0); X, Y, Z = W(x, y0, 7.75); r = .046; lathe(X, Y, [(r * .7, Z + .002), (r, Z), (r * 1.08, Z - .015), (r, Z - .03), (r, Z - .52), (r * 1.12, Z - .53), (r * 1.12, Z - .56), (r * .4, Z - .74), (r * .4, 0)], br, 28); box(X - r * .5, X + r * .5, Y - r * 1.02, Y - r * .7, Z - .52, Z - .485, dk, .004)
    xx, yy, zz = W(960, 552, 7.62); box(xx - .78, xx + .78, 7.55, 7.72, zz - .05, zz + .03, b2, .012)
    # 束柱、柱头、肋拱
    def pier(px_, d, s_=1.):
        X, Y, _ = W(px_, 0, d); r = .23 * s_
        lathe(X, Y, [(r * 1.7, 0), (r * 1.7, .25), (r * 1.45, .32), (r * 1.2, .40), (r, .46), (r, 3.05), (r * 1.15, 3.10), (r * 1.1, 3.16), (r * 1.6, 3.42), (r * 1.7, 3.44), (r * 1.7, 3.52), (r * .9, 3.55), (r * .9, 7)], st, 48)
        for k in range(8): a = math.radians(k * 45 + 22.5); tube([(X + r * 1.12 * math.cos(a), Y + r * 1.12 * math.sin(a), .4), (X + r * 1.12 * math.cos(a), Y + r * 1.12 * math.sin(a), 3.15)], .058 * s_, st if k % 2 else ir)
        for z in (1.35, 2.35): lathe(X, Y, [(r * 1.02, z - .05), (r * 1.46, z - .04), (r * 1.50, z), (r * 1.46, z + .04), (r * 1.02, z + .05)], b2, 48)
        return X, Y
    P_ = []
    for sg in (-1, 1):
        for px_, d in ((960 - sg * 356, 8.25), (960 - sg * 470, 6.6), (960 - sg * 640, 5.0), (960 - sg * 930, 3.6)): P_.append((sg, *pier(px_, d)))
    for sg, X, Y in P_:
        for tx, ty, r in ((0, Y, .085), (0, Y - 1.5, .06), (0, Y + 1.5, .06)):
            pts = []
            for i in range(25): t = i / 24; a = t * math.radians(74); R_ = abs(X) * 1.38; pts.append((X + (1 if X < 0 else -1) * (R_ - R_ * math.cos(a)), Y + (ty - Y) * t, 3.5 + R_ * math.sin(a) * .95))
            tube(pts, r, st, 6)
            tube([(p[0], p[1] - .01, p[2] - r * 1.05) for p in pts], r * .42, ir, 4)
    # 两边的墙：铸铁板、铆钉、壁龛、管子
    for sg in (-1, 1):
        x0 = sg * 3.62; box(min(x0, x0 + sg * .4), max(x0, x0 + sg * .4), 1, 9.2, -.2, 7, ir, .02)
        for y in np.arange(2.2, 8.8, .8):
            box(min(x0 - sg * .05, x0), max(x0 - sg * .05, x0), y - .05, y + .05, 0, 6.6, dk, .01)
            for z in np.arange(.4, 5, .32): stud((x0 - sg * .055, y, z), .024, b2)
        for z in (1.0, 2.6, 4.0): box(min(x0 - sg * .06, x0), max(x0 - sg * .06, x0), 1, 9, z - .05, z + .05, dk, .01)
        for q, (z, r, m) in enumerate(((2.95, .085, br), (3.22, .055, b2), (.62, .10, b2), (4.2, .11, br))):
            tube([(x0 - sg * (.18 + r), 1, z), (x0 - sg * (.18 + r), 8.9, z)], r, m, 8)
            for y in np.arange(1.7 + q * .3, 8.8, 1.6): tube([(x0 - sg * (.18 + r), y - .04, z), (x0 - sg * (.18 + r), y + .04, z)], r * 1.45, br if m is b2 else b2, 8)
        for y in (7.4, 5.8, 4.3): o = lancet(0, 60, 0, -70, -120, 10); pts = [(x0 - sg * .02, y + p[0] / 100, 1.35 - p[1] / 100) for p in o]; tube(pts, .035, st, 5); slot(x0 - sg * .012, [(y + p[0] / 100, 1.35 - p[1] / 100) for p in o], glow('slit', '#ff4c0c', .7)); [tube([(x0 - sg * .05, y + q, 1.35), (x0 - sg * .05, y + q, 2.5 - abs(q) * 1.6)], .013, ld, 3) for q in (-.2, -.1, 0, .1, .2)]; [tube([(x0 - sg * .05, y - .29, q), (x0 - sg * .05, y + .29, q)], .013, ld, 3) for q in (1.6, 1.9, 2.2)]
    # 地：铁板和炉格
    box(-4, 4, .5, 9, -.12, 0, fl, .01)
    for y in np.arange(1.4, 8.4, .7): box(-4, 4, y - .012, y + .012, -.01, .008, dk, .003)
    for sg in (-1, 1):
        for x in np.arange(1.15, 2.2, .085): box(sg * x - .016, sg * x + .016, 3.2, 7.4, -.02, .03, ir, .004)
    # 顶上垂下来的缆绳、链子
    for a, b, h in (((560, -30), (840, -30), 78), ((600, -30), (760, -30), 128), ((1080, -30), (1370, -30), 70), ((1170, -30), (1330, -30), 118), ((520, -30), (650, -30), 150), ((1270, -30), (1400, -30), 146)): d = random.uniform(6.2, 7.6); tube([W(a[0] + (b[0] - a[0]) * t, a[1] + h * 4 * t * (1 - t), d) for t in np.linspace(0, 1, 22)], .022, cb, 4)
    # 烛架
    rails = []
    for sg in (-1, 1):
        f = (lambda x: x) if sg < 0 else (lambda x: 1920 - x)
        for i, (x, y) in enumerate(CAN):
            X, Y, Z = W(f(x), y, 7.3); r = .036 + .006 * ((i * 7) % 3); z0 = W(0, 578, 7.3)[2]; m = wr if i in (2, 6) else wx
            lathe(X, Y, [(0, Z - .006), (r * .7, Z - .008), (r * .95, Z + .006), (r * 1.02, Z - .02), (r * .97, Z - .1), (r, z0 + .03), (r * 1.5, z0 + .012), (r * 1.7, z0)], m, 26); tube([(X, Y, Z - .01), (X + .003, Y, Z + .028)], .0035, cb, 3)
            for k in range(5): a = random.uniform(math.pi, 2 * math.pi); q = random.uniform(.05, .22); tube([(X + r * .98 * math.cos(a), Y + r * .98 * math.sin(a), Z - .005), (X + r * 1.04 * math.cos(a), Y + r * 1.04 * math.sin(a), Z - q * .5), (X + r * 1.03 * math.cos(a), Y + r * 1.03 * math.sin(a), max(z0, Z - q))], .008, m, 4, taper=[.6, .9, 1.5])
            lathe(X, Y, [(0, z0 - .03), (.075, z0 - .012), (.08, z0 + .004), (.055, z0)], b2, 24)
        a, b = W(f(646), 583, 7.3), W(f(858), 583, 7.3); tube([a, b], .018, ir, 6); tube([(a[0], a[1], a[2] - .14), (b[0], b[1], b[2] - .14)], .014, ir, 6)
        for t in np.linspace(0, 1, 7): X = a[0] + (b[0] - a[0]) * t; tube([(X, a[1], a[2] - .3), (X, a[1], a[2])], .010, ir, 5)
    # 冷光管：窗两边各一根玻璃柱
    cold = []
    for sg in (-1, 1):
        X, Y, _ = W(960 - sg * 316, 0, 7.9); lathe(X, Y - .05, [(.022, .9), (.022, 2.95)], glow('cold', '#48ffd8', 0.), 16); lathe(X, Y, [(.052, .9), (.052, 2.95)], mat('cgl', '#0a1a1c', .3, .08, coat=1), 24)
        for z in (.9, 1.55, 2.25, 2.95): lathe(X, Y, [(.05, z - .05), (.085, z - .045), (.09, z), (.085, z + .045), (.05, z + .05)], br, 28)
        cold += [point(X * 100, -(Y - .16) * 100, z * 100, 1, '#58ffe0', 6) for z in (1.2, 1.9, 2.6)]
    # 灯
    def ar(p, to, w, h, e, col): l = area(0, 0, 0, 100, e, col, None, 100); l.location = p; l.data.size = w; l.data.size_y = h; l.rotation_euler = (Vector(to) - Vector(p)).to_track_quat('-Z', 'Y').to_euler(); return l
    win = [ar((0, 12.5, 3.6), (0, 6, 1.0), 6, 3.4, 900, '#ff7a30'), ar((-6, 1.5, 6), (-1, 8, 3), 2.2, 2.2, 620, '#6288e0'), ar((6, 1.5, 6), (1, 8, 3), 2.2, 2.2, 470, '#6288e0'), ar((0, -1, 3.4), (0, 8, 1.6), 3, 1.5, 70, '#8a7a80')]
    can = [point(960 * 0 + W(x if sg < 0 else 1920 - x, y - 14, 7.24)[0] * 100, -7.24 * 100, W(0, y - 14, 7.24)[2] * 100, 1, '#ffa040', 2.2) for sg in (-1, 1) for x, y in CAN]
    fur = [ar((sg * 1.65, 5.3, -.06), (sg * 1.9, 5.4, 3), 1.1, 4.0, 1, '#ff5a18') for sg in (-1, 1)] + [ar((0, 6.9, .05), (0, 8.2, 1.6), 2.4, .3, 1, '#ff5a18')]
    G_ = {'win': win, 'can': can, 'fur': fur, 'cold': cold}; base = {o.name: o.data.energy for q in G_.values() for o in q}; pw = {'can': 2.3, 'fur': 210, 'cold': 26}; bg = next(n for n in s.world.node_tree.nodes if n.type == 'BACKGROUND'); slit = next(n for n in bpy.data.materials['slit'].node_tree.nodes if n.type == 'EMISSION').inputs[1]; cg = next(n for n in bpy.data.materials['cold'].node_tree.nodes if n.type == 'EMISSION').inputs[1]
    res = {}
    for k in ('win', 'can', 'fur', 'cold'):
        for q, v in G_.items():
            for o in v: o.data.energy = (base[o.name] if q == 'win' else pw[q]) if q == k else 0
        bg.inputs[1].default_value = .22 if k == 'win' else 0; slit.default_value = .10 if k == 'win' else .55 if k == 'fur' else 0; cg.default_value = .012 if k == 'win' else 7 if k == 'cold' else 0
        res[k] = shoot(k, True)
    np.savez_compressed(os.path.join(OUT, 'hall.npz'), **{k: v.astype(np.float16) for k, v in res.items()}); log('存好了')


hall()
