"""萌猫：奶油色和粉色的软陶，猫耳朵表圈、肉垫，窗外是糖果色的小山坡。"""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from kit import *

ONLY = [a for a in ARGS if a in ('scene', 'frame', 'props')] or ['scene', 'frame', 'props']
clay = lambda n, c, **k: mat(n, c, 0, k.pop('rough', .42), k.pop('bump', .05), k.pop('scale', 9), sss=k.pop('sss', .25), coat=k.pop('coat', .25), **k)
puff = lambda m, x, y, z, r, n=6, seed=1, sq=(1, 1, 1): [lump(m, r * (1 - .32 * (i > 0) * random.random()), (x + (random.random() - .5) * r * 1.7 * (i > 0), y + (random.random() - .5) * r * (i > 0), z + (random.random() - .35) * r * (i > 0)), sq, .06, 1.5, i, 4) for i in range(n)]

if 'scene' in ONLY:
    W, H = 1000, 470; s = start(W, H, 110, '#cfe6ff', 1.25, view=1); eye((0, -13, 3.1), (0, 40, 4.6), 50); random.seed(5)
    n = 260; Y, X = np.mgrid[0:n, 0:n]; x = X / (n - 1) * 2 - 1; y = Y / (n - 1); hl = noise(n, n, 3, 12, 2); h = hl * .5 + smooth(.12, .7, y) * (hl * 9 + 3.2 * np.sin(x * 7 + 1)) * smooth(.06, .5, np.abs(x) + y * .25)
    g1, g2 = np.array(lin('#a9dcb0')), np.array(lin('#d8efb4')); t = smooth(.2, .8, noise(n, n, 6, 3, 2))[..., None]; terrain(h, -60, 60, -4, 110, vcol('hill', .8, .05, 2), colors=g1 * (1 - t) + g2 * t)
    def height(px_, py_): i = int((py_ + 4) / 114 * (n - 1)); j = int((px_ + 60) / 120 * (n - 1)); return h[max(0, min(n - 1, i)), max(0, min(n - 1, j))]
    tr = clay('trunk', '#b98a72'); cols = [clay('t1', '#f7b3c8'), clay('t2', '#8fd0b0'), clay('t3', '#ffd3a8'), clay('t4', '#bfa8e6')]
    for i in range(46):
        a = random.choice([-1, 1]); py_ = random.uniform(8, 80); px_ = a * random.uniform(5 + py_ * .10, 14 + py_ * .55); z = height(px_, py_); r = random.uniform(1.0, 1.9); o = rod([(px_ * 100, -py_ * 100, z * 100 - 30), (px_ * 100, -py_ * 100, z * 100 + 190)], 20, tr, 3, smooth=False); puff(random.choice(cols), px_, py_, z + 1.9 + r * .7, r, 5)
    cl = clay('cloud', '#ffffff', sss=.5, coat=0); [puff(cl, x, 85, z, r, 9, sq=(1.5, 1, .8)) for x, z, r in ((-33, 17, 3.6), (22, 19.5, 4.2), (-6, 22, 2.8), (40, 14, 3.0), (-16, 15, 2.0))]
    # 远处的小房子和一只猫耳朵山
    hw, rf = clay('wall', '#fff3e4'), clay('roof', '#ff9fb5')
    for x, y_ in ((-17, 46), (20, 52), (-28, 60)):
        z = height(x, y_); plate([(x * 100 - 170, -y_ * 100 - 150), (x * 100 + 170, -y_ * 100 - 150), (x * 100 + 170, -y_ * 100 + 150), (x * 100 - 170, -y_ * 100 + 150)], z * 100 - 60, z * 100 + 250, hw, 30); lump(rf, 2.3, (x, y_, z + 2.7), (1, .9, .75), .02, 1, 1, 4)
    sun(-40, 42, 3.4, '#fff0d8', 8); a = shoot('out', True); yy, xx = np.mgrid[0:H, 0:W]; v = yy / H; sky = np.stack([np.interp(v, [0, .35, .62], [lin(k)[i] for k in ('#9fd0f7', '#cfe9ff', '#fff1e2')]) for i in range(3)], -1); hz = (smooth(.36, .58, v) * smooth(.80, .58, v))[..., None]
    land = a[..., :3] * (1 - hz * .45) + np.array(lin('#fff0e4')) * a[..., 3:4] * hz * .45; finish(np.concatenate([land + sky * (1 - a[..., 3:4]), np.ones((H, W, 1))], -1), 'scene.webp', .74, .1, 18, .95, 0, 0, 1.45, 1.05, quality=86)

if 'frame' in ONLY:
    s = start(1920, 720, 170, '#ffe9e2', .85, '#ffffff'); cream = clay('cream', '#ffeade', bump=.10, scale=5, coat=.1); pink = clay('pink', '#ff9fb6'); rose = clay('rose', '#ff7f9f'); white = clay('white', '#fffaf4'); plum = mat('plum', '#1d0f1c', 0, .35, .03, 8, coat=.25); mint = clay('mint', '#9adcc0'); inner = clay('ear', '#ffd0d8')
    WIN = rounded([(590, 148), (1324, 148), (1330, 540), (1240, 572), (674, 572), (584, 540)], 46)
    HO = [WIN, circle(CL, CY, 186, 160), circle(CR, CY, 186, 160)]; plate([(0, 0), (1920, 0), (1920, 720), (0, 720)], -40, 0, cream, 2, HO)
    rod([(p[0], p[1], 6) for p in WIN], 13, pink, 6, True, False); rod([(957 + (p[0] - 957) * 1.045, 356 + (p[1] - 356) * 1.075, 2) for p in WIN], 6, white, 5, True, False)
    for cx in (CL, CR):
        for sd in (-1, 1):                              # 耳朵：外面粉色，里面浅色，压在表圈下面
            e = lambda q, k: rounded([(cx + sd * 66 * k + sd * (1 - k) * 98, CY - 200), (cx + sd * (128 + 4 * k), CY - 196 - 78 * k), (cx + sd * (178 * k + (1 - k) * 150), CY - 104 - (1 - k) * 40)], 26 * k)
            plate(e(0, 1.), -4, 30, pink, 13, seg=6); plate(e(0, .62), 24, 38, inner, 6, seg=5)
        revolve([(222, -6), (222, 14), (218, 26), (209, 33), (199, 33), (191, 25), (187, 12), (186, -30)], cx, CY, pink, 200); plate(circle(cx, CY, 188, 128), -40, -26, white, .5); revolve([(190, 20), (188, 24), (184, 22), (183, -20)], cx, CY, white, 200)
        revolve([(127, -27), (126, -16), (121, -11), (115, -11), (111, -16), (110, -27)], cx, CY, mint if cx == CL else pink, 160)
    # 灯槽：深色，原厂图标才看得清；两头带小耳朵
    plate(rounded([(540, 44), (1230, 44), (1212, 116), (558, 116)], 34), -2, 14, plum, 7, seg=6)
    for x in (566, 1204): plate(rounded([(x - 26, 62), (x + (6 if x > 900 else -6), 24), (x + 26, 62)], 9), -2, 12, plum, 5)
    for x, y, w, h in ((449, 128, 56, 23), (216, 568, 33, 22), (1348, 128, 36, 30), (1744, 268, 26, 30), (1701, 521, 33, 32)): plate(rounded([(x - w, y - h), (x + w, y - h), (x + w, y + h), (x - w, y + h)], min(w, h)), 0, 40 if x in (449, 1348) else 13, plum, 6, seg=5)
    # 下面一条，像猫爪托盘
    plate(rounded([(250, 588), (1664, 588), (1664, 720), (250, 720)], 30), -2, 16, white, 8, [rounded([(272, 598), (640, 598), (640, 636), (272, 636)], 19), rounded([(664, 598), (1250, 598), (1250, 636), (664, 636)], 19), rounded([(1274, 598), (1642, 598), (1642, 636), (1274, 636)], 19)], seg=6); plate([(260, 592), (1654, 592), (1654, 700), (260, 700)], -12, 2, plum, .5)
    def paw(x, y, r, m, z=2, a=0): [ball(x + math.cos(a) * u - math.sin(a) * v, y + math.sin(a) * u + math.cos(a) * v, z, q, m, (1, 1.05, .45)) for u, v, q in ((0, r * .45, r * .62), (-r * .78, -r * .22, r * .27), (-r * .28, -r * .62, r * .29), (r * .28, -r * .62, r * .29), (r * .78, -r * .22, r * .27))]
    random.seed(3)
    for x, y, r, a in ((640, 122, 15, -.4), (1280, 104, 15, .4), (600, 612, 0.1, 0), (208, 176, 20, -.5), (1716, 170, 20, .5), (1770, 420, 18, .3), (150, 430, 18, -.3), (560, 566, 15, .3), (1352, 566, 15, -.3), (300, 74, 15, .2), (1590, 80, 15, -.2)): paw(x, y, r, pink, 1, a)
    for i in range(70): x, y = random.uniform(120, 1800), random.uniform(40, 640); (ball(x, y, 0, random.uniform(2.5, 5), random.choice([pink, mint, white, clay('sun', '#ffd98a')]), (1, 1, .6)) if not (584 < x < 1330 and 130 < y < 590) and min(math.hypot(x - CL, y - CY), math.hypot(x - CR, y - CY)) > 232 and y < 584 else None)
    area(400, -500, 1100, 1300, 1100, '#fff1e4', (800, 330, 0)); area(1700, 0, 900, 800, 260, '#e6f0ff', (1300, 400, 0)); a = shoot('frame', True); finish(a, 'frame.webp', .80, .06, 12, .95, 0, 0, 1.28, 1.05, quality=90)

if 'props' in ONLY:
    def tree(c): return lambda: (rod([(0, 0, 0), (2, 0, 90)], 8, clay('trunk', '#b98a72'), 4), puff(clay('leaf' + c, c), 0, 0, 1.22, .52, 7))
    def flower(): [(rod([(x, 0, 0), (x + 3, 0, h)], 2.5, clay('stem', '#7cc79c'), 3), [ball(x + 3 + 11 * math.cos(k * 1.257), 0, h + 11 * math.sin(k * 1.257), 8.5, clay('petal' + c, c), (1, .6, 1)) for k in range(5)], ball(x + 3, 6, h, 7, clay('core', '#ffd36e'))) for x, h, c in ((-45, 66, '#ff9fb6'), (0, 96, '#ffffff'), (46, 58, '#c3a8ee'))]
    def cat():
        b = clay('fur', '#fff3e6'); o = clay('patch', '#ffbf8a'); lump(b, .46, (0, 0, .42), (1, .9, 1), .02, 1, 1, 4); ball(0, 5, 108, 40, b); ball(17, 14, 128, 17, o, (1, .8, .8)); d = mat('eye', '#4b2f47', 0, .3, coat=1); [ball(x, 39, 112, 5, d) for x in (-14, 14)]; ball(0, 42, 101, 4, clay('nose', '#ff8fa6'))
        for sd in (-1, 1): bm = bmesh.new(); bmesh.ops.create_cone(bm, segments=24, radius1=.16, radius2=.02, depth=.30); link(bm, 'ear', o if sd > 0 else b, loc=(sd * .25, -.05, 1.46), rot=(0, sd * .35, 0))
        rod([(38, 0, 20), (72, 0, 30), (78, 0, 70), (62, 0, 92)], 8, o, 5)
    sprites([tree('#f7a9c0'), tree('#86cfae'), flower, cat], 256, 64, '#dfeeff', 1.2, '#fff0d8', 3.2, -40, 42, .74, 1.4)
