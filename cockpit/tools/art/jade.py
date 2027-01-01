"""国风：玉雕表盘、鎏金云纹和回纹、墨色漆面，窗外是水墨远山。"""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from kit import *

ONLY = [a for a in ARGS if a in ('scene', 'frame', 'props')] or ['scene', 'frame', 'props']
if 'scene' in ONLY:                                     # 水墨山水直接用公式画：一层一层的山，越远越淡，山脚化进雾里
    W, H = 1000, 470; start(16, 16); yy, xx = np.mgrid[0:H, 0:W]; u = xx / W; v = yy / H; paper = noise(H, W, 40, 7, 3); wash = noise(H, W, 4, 2, 5)
    top, low = np.array(lin('#0f1c2b')), np.array(lin('#5e7178')); t = smooth(0, .72, v)[..., None]; img = top * (1 - t) + low * t; img = img * (.82 + .36 * wash[..., None])
    mx, my = .70, .24; d = np.hypot((u - mx) * W / H, v - my); moon = smooth(.108, .100, d)[..., None]; halo = np.exp(-(d / .22) ** 2)[..., None]; gold = np.array(lin('#f1d9a4')); img = img + gold * halo * .30; img = img * (1 - moon) + gold * (.82 + .25 * noise(H, W, 14, 31, 4))[..., None] * moon
    for k, (base, amp, dark, sd) in enumerate([(.50, .20, .30, 3), (.545, .24, .22, 14), (.60, .26, .14, 25), (.66, .24, .08, 37)]):
        r = noise(4, W, 3 + k, sd, 7, .52, True)[1]; r2 = noise(4, W, 9 + 3 * k, sd + 5, 5)[1]; mid = .45 + .75 * np.abs(u[0] - .5) ** .8 * 1.5; ridge = base - amp * (r - .45) * 1.5 * mid - .03 * (r2 - .5); dy = v - ridge[None]; m = smooth(-.002, .004, dy)[..., None]
        tex = noise(H, W, 26, sd + 9, 5, .6, True); cun = (.75 + .7 * (noise(H, W * 1, 60, sd + 2, 4) - .5) + .5 * (tex - .5)); ink = np.array(lin('#0c151b')) * (1 - dark * 1.4) + np.array(lin('#6d8087')) * dark * 1.4; body = ink * cun[..., None]; fade = np.exp(-np.clip(dy, 0, 1) / .10)[..., None]; mist = np.array(lin('#8fa0a2'))
        lay = body * (.30 + .7 * fade) + mist * (1 - fade) * (.42 + .15 * k * 0); img = img * (1 - m) + lay * m; edge = np.exp(-(dy / .0022) ** 2)[..., None] * smooth(.35, .7, tex)[..., None]; img = img * (1 - edge * .55)
    fl = smooth(.66, .86, v)[..., None]; img = img * (1 - fl) + np.array(lin('#26343a')) * (.8 + .5 * wash[..., None]) * fl
    for cx, cy, w, h_ in ((.18, .57, .26, .018), (.60, .60, .34, .016), (.90, .545, .20, .013), (.38, .52, .20, .010)): q = np.exp(-((u - cx) / w) ** 2 * 3 - ((v - cy - .012 * np.sin(u * 21)) / h_) ** 2)[..., None] * (.4 + .8 * wash[..., None]); img = img * (1 - q * .7) + np.array(lin('#c4cfcd')) * q * .7
    random.seed(2)                                      # 远处一行飞鸟
    for i in range(9): bx, by = int((.30 + i * .018 + .01 * (i % 2)) * W), int((.20 + .012 * abs(i - 4)) * H); [img.__setitem__((slice(by + int(abs(j) ** .8 * -.7) + 2, by + int(abs(j) ** .8 * -.7) + 4), bx + j), np.array(lin('#0a1117'))) for j in range(-6, 7)]
    img = img * (.93 + .14 * paper[..., None]); finish(np.concatenate([img, np.ones((H, W, 1))], -1), 'scene.webp', 1.55, .06, 20, .9, .12, .006, 1.05, 1.06, quality=88)


def cloud(x, y, s, m, flip=1, z=2, w=2.6, rot=0.):
    """如意云头：三个旋涡加一条飘带"""
    c, n = math.cos(rot), math.sin(rot); P = lambda a, b, h=0: (x + (a * flip * c - b * n) * s, y + (a * flip * n + b * c) * s, z + h)
    def curl(cx, cy, r, a0, turns, d=1): return [P(cx + r * (1 - .80 * t) * math.cos(a0 + d * t * turns * TAU), cy + r * (1 - .80 * t) * math.sin(a0 + d * t * turns * TAU), 3 * t) for t in np.linspace(0, 1, 42)]
    rod(curl(-.62, .05, .42, .2, 1.6), w, m, 4); rod(curl(.62, .05, .42, math.pi - .2, 1.6, -1), w, m, 4); rod(curl(0, -.42, .46, math.pi / 2, 1.5), w, m, 4)
    rod([P(-1.9, .62), P(-1.3, .40), P(-.7, .52), P(0, .42), P(.7, .54), P(1.4, .40), P(2.3, .66)], w * .9, m, 4, taper=[.2, .8, 1, 1.1, 1, .8, .15])


TAU = math.pi * 2
if 'frame' in ONLY:
    s = start(1920, 720, 180, '#0b1014', .9, '#a9b6bd'); lac = mat('lacquer', '#0a141d', .1, .28, .04, 6, coat=.7, vary=.25); gold = mat('gold', '#d9a94e', 1, .24, .06, 24, wear=.5, wearc='#ffe7b0'); old = mat('oldgold', '#8f6a2c', 1, .42, .15, 18, vary=.3); jade = mat('jade', '#3f8f6d', 0, .22, .05, 5, coat=.6, sss=.55, vary=.42, detail=9); deep = mat('deep', '#17493a', 0, .2, .03, 7, coat=.8, sss=.3, vary=.3); ink = mat('ink', '#05090c', 0, .4)
    def corner(x0, y0, x1, y1, r):                      # 海棠角：四角往里凹
        q = []
        for cx, cy, a in ((x0, y0, 90), (x1, y0, 180), (x1, y1, 270), (x0, y1, 360)): q += [(cx + r * math.cos(math.radians(a - t)), cy + r * math.sin(math.radians(a - t))) for t in np.linspace(0, 90, 12)]
        return q
    WIN = corner(606, 138, 1308, 568, 40); SL = [corner(286, 598, 640, 638, 8), corner(668, 598, 1246, 638, 8), corner(1274, 598, 1628, 638, 8)]; TOP = corner(560, 44, 1212, 110, 12)
    plate([(0, 0), (1920, 0), (1920, 720), (0, 720)], -30, 0, lac, 1, [WIN, circle(CL, CY, 200, 128), circle(CR, CY, 200, 128), TOP] + SL)
    for q, w in ((WIN, 5), (corner(594, 126, 1320, 580, 44), 2.4), (TOP, 3), *[(k, 2.6) for k in SL]): rod([(p[0], p[1], 3) for p in q], w, gold, 5, True, False)
    plate(corner(540, 30, 1232, 120, 14), -34, -26, ink, .5); plate([(270, 590), (1640, 590), (1640, 650), (270, 650)], -34, -27, ink, .5)
    for cx in (CL, CR):
        plate(circle(cx, CY, 199, 160), -34, -10, jade, 5); revolve([(236, -2), (236, 6), (232, 12), (227, 12), (224, 7), (198, 7), (195, 12), (190, 13), (187, 6), (186, -12)], cx, CY, gold, 200); revolve([(224, 5), (224, 8.4), (198, 8.4), (198, 5)], cx, CY, old, 160)
        for i in range(36):                              # 表圈上的回纹
            a = i * 10; q = [(-7.4, 9), (-7.4, -9), (6.6, -9), (6.6, 6), (-3, 6), (-3, -4), (2.4, -4), (2.4, 1.6)]; r = math.radians(a); rod([(cx + (211 + y_) * math.sin(r) + x_ * math.cos(r), CY - (211 + y_) * math.cos(r) + x_ * math.sin(r), 10) for x_, y_ in q], 1.35, gold, 3, smooth=False)
        for i in range(72): r = math.radians(i * 5 + 2.5); ball(cx + 191 * math.sin(r), CY - 191 * math.cos(r), 14, 3.4, gold, seg=14)
        revolve([(126, -11), (125, -4), (120, 0), (115, 0), (111, -4), (110, -12)], cx, CY, gold, 160); plate(circle(cx, CY, 112, 96), -20, -6, deep, 2)
        for k in range(4): r = math.radians(45 + 90 * k); cloud(cx + 84 * math.sin(r), CY - 84 * math.cos(r), 13, jade, 1, -7, 1.8, r)
        for k in range(3): r = math.radians(180 + (k - 1) * 28); cloud(cx + 158 * math.sin(r), CY - 158 * math.cos(r), 13, gold, 1, -10, 1.6, r + math.pi)
    for x, y, z, f in ((212, 120, 30, 1), (1704, 120, 30, -1), (150, 480, 24, 1), (1768, 480, 24, -1), (650, 88, 0, 1), (268, 60, 22, -1), (1640, 60, 22, 1)):
        if z: cloud(x, y, z, gold, f, 1, 2.2)
    for x, f in ((646, 1), (1268, -1)): cloud(x - f * 14, 612, 0.01, gold, f)
    for x, y, r in ((449, 128, 34), (216, 568, 30), (1348, 128, 35), (1744, 268, 27), (1701, 521, 32)): plate(circle(x, y, r, 48), -4, 6, ink, 1.5); rod([(p[0], p[1], 6) for p in circle(x, y, r, 48)], 2.4, gold, 4, True, False)
    area(500, -900, 900, 900, 1500, '#ffe9c8', (700, 330, 0)); area(2700, 200, 800, 600, 700, '#bcd8ff', (1400, 380, 0)); area(960, 1300, 500, 1300, 160, '#ffcf8a', (960, 560, 0), 160); a = shoot('frame', True); finish(a, 'frame.webp', 1.1, .12, 10, .95, 0, .003, 1.08, 1.06, quality=90)

if 'props' in ONLY:
    bark, need, stone = lambda: mat('bark', '#4a423a', 0, .9, .8, 8), lambda: mat('need', '#4f8f77', 0, .9, .6, 20, vary=.5), lambda: mat('stone', '#7d8d92', 0, .95, .9, 2.4, vary=.5)
    def pine(f): return lambda: (rod([(0, 0, 0), (12 * f, 0, 45), (-8 * f, 0, 92), (16 * f, 0, 140), (6 * f, 0, 168)], 7, bark(), 4, taper=[1.3, 1, .8, .5, .3]), [rod([(x0 * f, 0, z), (x1 * f, 0, z + 8)], 3, bark(), 3) for x0, x1, z in ((0, 56, 104), (0, -58, 124), (8, 44, 150))], [lump(need(), .30 * q, (x * f, -.05, z), (1.6, 1, .34), .35, 4, int(z * 9), 4) for x, z, q in ((.60, 1.16, 1.1), (-.60, 1.36, 1.1), (.44, 1.60, .9), (.02, 1.78, .95), (-.24, 1.55, .8), (.24, 1.32, .7))])
    def stones(): lump(stone(), .52, (-.1, 0, .30), (1, .9, 1.05), .55, 1.6, 4, 5, None, False); lump(stone(), .30, (.52, -.1, .16), (1, .9, .8), .5, 1.8, 8)
    def lantern():
        m = mat('lamp', '#59635f', 0, .8, .5, 10, vary=.3); [plate(circle(0, 0, r, n, 45 if n == 4 else 0, 405 if n == 4 else 360), z0, z1, m, 2) for r, n, z0, z1 in ((36, 24, 0, 10), (13, 24, 8, 62), (30, 6, 60, 70), (50, 4, 104, 112), (30, 4, 110, 120))]; plate(circle(0, 0, 25, 6), 70, 104, glow('fire', '#ffc56b', 5), 2); ball(0, 0, 126, 8, m)
    sprites([pine(1), pine(-1), stones, lantern], 256, 64, '#a9bcc6', 1.0, '#ffe6bd', 3.2, 40, 40, 1.0, .9)
