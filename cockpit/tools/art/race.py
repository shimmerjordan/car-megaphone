"""赛道：铝合金面板、碳纤维、一排换挡灯，窗口里是夜场赛道。"""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from kit import *


def carbon(name='carbon', cell=11):
    """2×2 斜纹编织，外面一层清漆"""
    n = 256; k = n // 8; y, x = np.mgrid[0:n, 0:n]; i, j = x // k, y // k; over_ = ((i + j) % 4) < 2; fx, fy = (x % k) / k, (y % k) / k; t = np.where(over_, np.sin(fx * math.pi), np.sin(fy * math.pi)); l = np.where(over_, .030, .010) * (.45 + .75 * t); c = np.stack([l * .95, l, l * 1.08, np.ones_like(l)], -1)
    im = bpy.data.images.new(name, n, n, float_buffer=True); im.pixels.foreach_set(c.astype(np.float32).ravel()); m = mat(name, '#111111', .3, .36, coat=1); nt = m.node_tree; b = next(q for q in nt.nodes if q.type == 'BSDF_PRINCIPLED'); tx = nt.nodes.new('ShaderNodeTexImage'); tx.image = im; tc = nt.nodes.new('ShaderNodeTexCoord'); mp = nt.nodes.new('ShaderNodeMapping'); mp.inputs['Scale'].default_value = (100 / (cell * 8),) * 3; nt.links.new(tc.outputs['Object'], mp.inputs[0]); nt.links.new(mp.outputs[0], tx.inputs[0]); nt.links.new(tx.outputs[0], b.inputs['Base Color'])
    bp = nt.nodes.new('ShaderNodeBump'); bp.inputs['Strength'].default_value = .25; bp.inputs['Distance'].default_value = .02; nt.links.new(tx.outputs[0], bp.inputs['Height']); nt.links.new(bp.outputs[0], b.inputs['Normal']); return m


ONLY = [a for a in ARGS if a in ('scene', 'frame', 'props')] or ['scene', 'frame', 'props']
WIN = rounded([(196, 168), (604, 168), (604, 560), (240, 560), (196, 516)], 14)
if 'scene' in ONLY:
    W, H = 640, 460; s = start(W, H, 100, '#0b1430', .8, view=1); eye((0, -13, 2.6), (0, 40, 3.2), 56); asp = mat('asp', '#1b1e23', 0, .45, .25, 6, vary=.2); plate([(-900, -30000), (900, -30000), (900, 3000), (-900, 3000)], -2, 0, asp, .1); plate([(-30000, -30000), (30000, -30000), (30000, 3000), (-30000, 3000)], -6, -2.5, mat('grass', '#16301c', 0, .9, .4, 3, vary=.4), .1)
    r, w = mat('kr', '#c8201c', 0, .5), mat('kw', '#e8e8e8', 0, .5)
    for i in range(60): [plate([(sd * 900 - 45, -i * 200 - 200), (sd * 900 + 45, -i * 200 - 200), (sd * 900 + 45, -i * 200), (sd * 900 - 45, -i * 200)], -1, 6, r if i % 2 else w, .5) for sd in (-1, 1)]
    st, seat = mat('st', '#39424f', .4, .6), [mat('p' + str(i), c, 0, .8) for i, c in enumerate(('#d23b30', '#2f6fd8', '#e6e6e6', '#f0b429', '#2b2f38'))]; random.seed(4)
    for b in range(6):                                  # 看台
        y = 1200 + b * 1500; [plate([(-1500 - k * 120 - 60, -y - 1200), (-1500 - k * 120 + 60, -y - 1200), (-1500 - k * 120 + 60, -y), (-1500 - k * 120 - 60, -y)], 0, 60 + k * 70, st, 2) for k in range(7)]; [ball(-1500 - k * 120, y + random.uniform(20, 1180), 60 + k * 70 + 26, 26, random.choice(seat), seg=8) for k in range(7) for _ in range(16)]
        plate([(-2500, -y - 1200), (-1300, -y - 1200), (-1300, -y), (-2500, -y)], 760, 784, st, 3); rod([(-1310, y + 100, 756), (-1310, y + 1100, 756)], 9, glow('l1', '#dfeaff', 9), 2, smooth=False)
    for i in range(7): y = 900 + i * 1300; rod([(1350, y, 0), (1350, y, 1150)], 11, st, 3, smooth=False); plate([(1200, -y - 20), (1500, -y - 20), (1500, -y + 20), (1200, -y + 20)], 1120, 1200, glow('l2', '#eaf2ff', 14), 2)
    fogged('#22345e', 130, .5); sun(30, 50, 1.1, '#9fb8ff', 10); a = shoot('out', True); yy, xx = np.mgrid[0:H, 0:W]; v = yy / H; sky = np.stack([np.interp(v, [0, .48], [lin('#050a1c')[i], lin('#2d4378')[i]]) for i in range(3)], -1); finish(np.concatenate([a[..., :3] + sky * (1 - a[..., 3:4]), np.ones((H, W, 1))], -1), 'scene.webp', 2.1, .45, 8, .8, .25, .005, 1.1, 1.05, quality=86)
if 'frame' in ONLY:
    s = start(1920, 720, 170, '#10141a', .95, '#a9b6c6'); cf = carbon('cf', 9); alu = mat('alu', '#8d959e', 1, .34, .10, 60, wear=.4, stretch=(1, 26, 1)); an = mat('an', '#1c2026', .8, .36, .06, 40, wear=.5, wearc='#8893a0'); blk = mat('blk', '#050709', .1, .5); red = mat('red', '#c3231d', .4, .28, .03, 30, coat=.8); st = mat('st', '#c4cbd2', 1, .2); led = mat('led', '#20262c', 0, .1, coat=1)
    LEDS = rounded([(600, 122), (1314, 122), (1300, 158), (614, 158)], 8); MID = rounded([(640, 176), (1274, 176), (1274, 560), (640, 560)], 18); RT = [rounded([(1310, 168), (1716, 168), (1716, 356), (1310, 356)], 12), rounded([(1310, 374), (1716, 374), (1716, 516), (1672, 560), (1310, 560)], 12)]; TOP = rounded([(556, 48), (1214, 48), (1194, 106), (576, 106)], 8); BOT = rounded([(250, 598), (1664, 598), (1640, 638), (274, 638)], 8)
    plate([(0, 0), (1920, 0), (1920, 720), (0, 720)], -30, 0, cf, 1, [WIN, LEDS, MID, TOP, BOT] + RT); plate([(560, 30), (1760, 30), (1760, 680), (620, 680), (620, 590), (616, 160), (560, 160)], -46, -22, blk, .5); plate([(230, 590), (700, 590), (700, 660), (230, 660)], -46, -22, blk, .5)
    grow = lambda q, d: (lambda cx, cy: [(x + d * (1 if x > cx else -1), y + d * (1 if y > cy else -1)) for x, y in q])(sum(p[0] for p in q) / len(q), sum(p[1] for p in q) / len(q))
    for q, m, h in ((WIN, alu, 14), (MID, an, 20), (LEDS, an, 12), (RT[0], alu, 14), (RT[1], alu, 14), (TOP, an, 10), (BOT, an, 10)): plate(grow(q, 11 if h > 11 else 7), -3, h, m, 4, [q])
    plate(rounded([(690, 214), (936, 214), (936, 520), (690, 520)], 26), -30, 2, an, 5, [rounded([(700, 224), (926, 224), (926, 510), (700, 510)], 20)]); [plate(q, -2, 7, red, 2) for q in ([(684, 208), (760, 208), (752, 216), (692, 216), (692, 290), (684, 298)], [(942, 526), (866, 526), (874, 518), (934, 518), (934, 444), (942, 436)])]
    for i in range(15): x = 634 + i * 46.2; revolve([(17, -16), (17, -4), (14, -1), (12.5, -4), (12.5, -16)], x, 140, st, 40); ball(x, 140, -14, 12.5, led, (1, 1, .7), 28)
    for q in (WIN, RT[0], RT[1]): xs, ys = [p[0] for p in q], [p[1] for p in q]; [bolt(x, y, 13, 4.6, st, blk) for x in (min(xs) - 5, max(xs) + 5) for y in (min(ys) - 5, (min(ys) + max(ys)) / 2, max(ys) + 5) if not (x < 220 and y > 540) and not (x > 1700 and y > 540)]
    for sd in (0, 1): f = (lambda x: x) if not sd else (lambda x: 1914 - x); [plate([(f(150 + k * 12), 230), (f(156 + k * 12), 230), (f(156 + k * 12), 470), (f(150 + k * 12), 470)], -4, 5, an, 1) for k in range(2)]
    for x, y, r in ((449, 128, 31), (216, 568, 29), (1348, 128, 31), (1744, 268, 25), (1701, 521, 31)): revolve([(r + 5, -2), (r + 5, 17), (r, 19), (r - 2, 12)], x, y, an, 64); plate(circle(x, y, r, 48), -4, 15, blk, .5)
    area(600, -950, 900, 1100, 3000, '#ffffff', (800, 320, 0)); area(2700, 100, 800, 600, 1500, '#cfe0ff', (1450, 340, 0)); area(960, 1400, 500, 1500, 240, '#ff8a6a', (960, 560, 0), 160); a = shoot('frame', True); finish(a, 'frame.webp', 1.22, .14, 9, .95, 0, .003, 1.05, 1.1, quality=90)
if 'props' in ONLY:
    pole = lambda: mat('pole', '#6b7683', .7, .4)
    def flood(): rod([(0, 0, 0), (0, 0, 160)], 3.6, pole(), 3, smooth=False); [plate(rounded([(x - 13, -5), (x + 13, -5), (x + 13, 5), (x - 13, 5)], 2), z, z + 14, glow('fl', '#eef4ff', 3), 1) for x in (-28, 0, 28) for z in (158, 176)]
    def board(c, t): return lambda: (plate([(-92, -6), (92, -6), (92, 6), (-92, 6)], 10, 72, mat('bd' + c, c, 0, .5, coat=.4), 2), [plate([(x, 5), (x + 16, 5), (x + 16, 8), (x, 8)], 22 + 0, 60, mat('wt', '#f2f2f2', 0, .5), .2) for x in t], [rod([(x, 0, 0), (x, 0, 14)], 4, pole(), 3, smooth=False) for x in (-70, 70)])
    def tyres():
        m = [mat('t' + str(i), c, 0, .85, .3, 12) for i, c in enumerate(('#16181b', '#b9201c', '#e6e6e6'))]; [revolve([(12, z), (22, z), (26, z + 4), (26, z + 14), (22, z + 18), (12, z + 18), (12, z)], x, y, m[(i + k) % 3 if k == 1 else 0], 40) for i, x in enumerate((-54, 0, 54)) for k, z in enumerate((0, 18, 36)) for y in (0,)]
    sprites([flood, board('#c3231d', (-70, -40, 24, 54)), board('#1f4fae', (-60, -10, 40)), tyres], 256, 64, '#8fa2c8', .9, '#e8f0ff', 2.6, 40, 40, 1.0, 1.05)
