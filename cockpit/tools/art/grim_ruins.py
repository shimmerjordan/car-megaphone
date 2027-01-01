"""黑堂窗外往后退的残城：哥特尖塔、断墙、烟囱、空了窗的教堂、吊车、飞艇。全是剪影，背后是火光，所以只有边上一圈亮。每样 512 见方，四列两行。
用法：python tools/art/grim_ruins.py <输出文件.webp>（要 opencv）"""
import math, random, sys
import cv2, numpy as np
S, N = 3, 512
A = np.zeros((2 * N, 4 * N, 4), np.float32)


class Cell:
    def __init__(s, seed): s.a = np.zeros((N * S, N * S), np.uint8); s.l = np.zeros((N * S, N * S), np.uint8); s.r = random.Random(seed)
    def _p(s, q): return [np.round(np.array(q, float) * S * 16).astype(np.int32)]
    def poly(s, q, v=255): cv2.fillPoly(s.a, s._p(q), v, cv2.LINE_AA, 4)
    def cut(s, q): s.poly(q, 0)
    def line(s, a, b, w, v=255): cv2.line(s.a, (int(a[0] * S), int(a[1] * S)), (int(b[0] * S), int(b[1] * S)), v, max(1, int(w * S)), cv2.LINE_AA)
    def lamp(s, x, y, w, h): cv2.rectangle(s.l, (int((x - w / 2) * S), int(y * S)), (int((x + w / 2) * S), int((y + h) * S)), 255, -1)
    def lancet(s, x, y0, y1, w, cut=True):                                     # 尖拱的洞
        h = y1 - y0; q = [(x - w / 2, y1), (x - w / 2, y0 + w * .9), (x - w * .3, y0 + w * .38), (x, y0), (x + w * .3, y0 + w * .38), (x + w / 2, y0 + w * .9), (x + w / 2, y1)]; s.poly(q, 0 if cut else 255)
    def spire(s, x, y, w, h):                                                 # 塔尖，两边一溜小疙瘩
        s.poly([(x - w / 2, y), (x - w * .06, y - h), (x + w * .06, y - h), (x + w / 2, y)]); n = max(3, int(h / 11))
        for i in range(1, n): t = i / n; e = w / 2 * (1 - t); k = max(1.2, w * .07 * (1 - t * .6)); [s.poly([(x + d * e, y - h * t - k), (x + d * (e + k * 1.5), y - h * t - k * 1.5), (x + d * e, y - h * t + k)]) for d in (-1, 1)]
        s.line((x, y - h), (x, y - h - w * .34), max(.7, w * .035)); s.line((x - w * .10, y - h - w * .16), (x + w * .10, y - h - w * .16), max(.7, w * .03))
    def tower(s, x, y, w, h, lv=3, broken=False, lit=.5):
        """一层层收窄，每层四角有小尖塔；返回顶上的高度"""
        for k in range(lv):
            hh = h * (.46 if k == 0 else .30 if k == 1 else .24); w2 = w * .93; s.poly([(x - w / 2, y), (x - w2 / 2, y - hh), (x + w2 / 2, y - hh), (x + w / 2, y)]); b = max(1.6, w * .10)
            for d in (-1, 1): s.poly([(x + d * w * .5, y), (x + d * (w * .5 + b * 1.6), y), (x + d * (w * .5 + b), y - hh * .55), (x + d * w * .5, y - hh * .66)]); s.poly([(x + d * w2 * .5 - b * .7, y - hh * .9), (x + d * w2 * .5 + b * .7, y - hh * .9), (x + d * w2 * .5 + b * .7, y - hh * 1.06), (x + d * w2 * .5 - b * .7, y - hh * 1.06)]); s.spire(x + d * w2 * .5, y - hh * 1.05, b * 1.5, hh * .34)
            for q in (.32, .97): s.poly([(x - w * .54, y - hh * q), (x + w * .54, y - hh * q), (x + w * .52, y - hh * q - b * .5), (x - w * .52, y - hh * q - b * .5)])
            m = 3 if w > 46 else 2 if w > 24 else 1
            for i in range(m): cx = x + (i - (m - 1) / 2) * w * .27; y0, y1 = y - hh * .86, y - hh * .42; s.lancet(cx, y0, y1, w * .13); (s.lamp(cx, y0 + (y1 - y0) * .42, w * .075, (y1 - y0) * .5) if s.r.random() < lit else None)
            y -= hh
            if broken and k == lv - 2: s.jag(x - w * .6, x + w * .6, y - 4, y + hh * .42); return y
            w *= .74
        s.spire(x, y, w * 1.12, h * .46); return y
    def jag(s, x0, x1, y0, y1, n=9):                                           # 上沿咬成断茬，露几根钢筋
        q = [(x0 - 2, y0 - 60)] + [(x0 + (x1 - x0) * i / n, y0 + (y1 - y0) * s.r.random() ** .8) for i in range(n + 1)] + [(x1 + 2, y0 - 60)]; s.cut(q)
        for i in range(2, n - 1, 2): x, y = q[i]; s.line((x, y + 8), (x + s.r.uniform(-4, 4), y - s.r.uniform(6, 20)), .9)
    def ridge(s, x0, x1, y, h, n=26):                                           # 瓦砾堆
        s.poly([(x0, N)] + [(x0 + (x1 - x0) * i / n, y - h * max(0, math.sin(math.pi * i / n)) ** .6 * (.55 + .6 * s.r.random())) for i in range(n + 1)] + [(x1, N)])
        for i in range(8): x = s.r.uniform(x0 + 20, x1 - 20); a = s.r.uniform(-.5, .5); L = s.r.uniform(12, 34); s.line((x, y - h * .3), (x + L * math.sin(a), y - h * .3 - L * math.cos(a)), s.r.uniform(.9, 2.2))
    def out(s, c, r):
        a = s.a.astype(np.float32) / 255; l = s.l.astype(np.float32) / 255; l = l * cv2.dilate(a, np.ones((9, 9))); al = cv2.resize(np.maximum(a, l), (N, N), interpolation=cv2.INTER_AREA); l = cv2.resize(l, (N, N), interpolation=cv2.INTER_AREA); yy = np.linspace(0, 1, N)[:, None]
        e = np.clip(al - cv2.GaussianBlur(al, (0, 0), 1.6), 0, 1) * 1.5 + np.clip(al - cv2.GaussianBlur(al, (0, 0), 5), 0, 1) * .45; n = cv2.GaussianBlur(np.random.default_rng(c + r * 9).normal(0, 1, (N, N)).astype(np.float32), (0, 0), 2.4); n = .5 + n / (n.std() * 5)
        body = np.stack([.060 + .02 * yy, .046 + .05 * yy, .064 + .17 * yy], -1) * (.7 + .6 * n[..., None]); rgb = body + e[..., None] * np.array([.10, .36, .92]) * (.45 + .55 * yy[..., None]) + l[..., None] * np.array([.16, .60, 1.25]); g = cv2.GaussianBlur(l, (0, 0), 3.2); rgb += (g * al)[..., None] * np.array([.05, .26, .7]) * 1.4
        A[r * N:(r + 1) * N, c * N:(c + 1) * N] = np.dstack([np.clip(rgb, 0, 1), al])


def a():                                                                     # 双塔的大教堂
    s = Cell(1); s.poly([(120, 512), (120, 330), (392, 330), (392, 512)]); s.poly([(170, 334), (256, 214), (342, 334)]); s.lancet(256, 300, 430, 74); s.line((256, 300), (256, 430), 4); s.line((219, 372), (293, 372), 4)
    for x, h, w in ((132, 292, 62), (380, 318, 64)): s.tower(x, 512, w, h, 3)
    for d in (-1, 1): [s.line((256 + d * (138 + 30 * k), 420 + 26 * k), (256 + d * (182 + 30 * k), 512), 5) for k in range(2)]
    s.spire(256, 222, 26, 70); s.ridge(60, 460, 506, 26); s.out(0, 0)
def b(): s = Cell(5); s.tower(300, 512, 112, 640, 3, True, .35); s.tower(168, 512, 46, 260, 3, False, .3); s.poly([(60, 512), (60, 380), (250, 350), (250, 512)]); [s.lancet(92 + i * 34, 402, 480, 18) for i in range(4)]; s.jag(58, 144, 352, 420, 6); s.jag(196, 246, 330, 400, 4); s.ridge(20, 500, 500, 40); s.out(1, 0)
def c():                                                                     # 烟囱和管道
    s = Cell(7)
    for x, h, w in ((110, 300, 30), (190, 420, 38), (276, 356, 34), (352, 456, 40), (420, 250, 28)):
        s.poly([(x - w * .62, 512), (x - w * .40, 512 - h), (x + w * .40, 512 - h), (x + w * .62, 512)]); [s.poly([(x - w * .60, 512 - h * q), (x + w * .60, 512 - h * q), (x + w * .60, 512 - h * q - 5), (x - w * .60, 512 - h * q - 5)]) for q in (.42, .68, .90, .985)]; s.lamp(x, 512 - h * .82, 2.4, 3); [s.line((x + w * .52, 512 - h * q), (x + w * .66, 512 - h * q), 1.2) for q in np.arange(.1, .95, .035)]
    s.poly([(50, 512), (50, 432), (120, 432), (140, 404), (300, 404), (320, 424), (470, 424), (470, 512)]); [s.lamp(70 + i * 26, 452, 6, 14) for i in range(15) if s.r.random() < .55]; [s.line((x0, y0), (x1, y1), 8) for x0, y0, x1, y1 in ((110, 340, 190, 322), (190, 300, 276, 316), (276, 262, 352, 250))]; s.ridge(20, 496, 508, 22); s.out(2, 0)
def d():                                                                     # 只剩空窗的中殿
    s = Cell(9); s.poly([(24, 512), (24, 190), (488, 190), (488, 512)])
    for i in range(4): x = 84 + i * 114; s.lancet(x, 236, 440, 66); s.line((x, 262), (x, 440), 3); s.line((x - 33, 340), (x + 33, 340), 3); [s.line((x + k * 16.5, 290), (x + k * 16.5, 440), 1.6) for k in (-1, 1)]
    for i in range(5): x = 27 + i * 114; s.poly([(x - 9, 512), (x - 7, 178), (x + 7, 178), (x + 9, 512)]); s.spire(x, 182, 15, 62)
    s.jag(250, 500, 120, 330, 12); s.jag(22, 140, 130, 236, 7); s.ridge(0, 512, 504, 44); s.out(3, 0)
def e():                                                                     # 一整片尖塔长成的山
    s = Cell(12)
    for x, h, w in sorted([(60, 170, 34), (112, 250, 40), (170, 330, 48), (226, 400, 54), (286, 452, 60), (346, 372, 50), (398, 286, 44), (448, 200, 36), (256, 300, 40), (320, 300, 40), (140, 200, 32), (420, 180, 30)], key=lambda q: q[1]): s.tower(x, 512, w, h * .72, 3, False, .6)
    s.ridge(0, 512, 480, 110, 34); s.out(0, 1)
def f():                                                                     # 吊车和断桥
    s = Cell(15)
    for dx in (-15, 15): s.line((150 + dx, 512), (150 + dx * .5, 120), 4)
    for i in range(14): y = 512 - i * 28; w = 15 - i * .55; s.line((150 - w, y), (150 + w, y - 28), 1.7); s.line((150 + w, y), (150 - w, y - 28), 1.7)
    s.line((60, 142), (452, 96), 4); s.line((60, 128), (440, 82), 2.2); [s.line((64 + i * 26, 140 - i * 3.05), (77 + i * 26, 126 - i * 3.05), 1.5) for i in range(15)]; s.line((150, 66), (150, 130), 4); s.line((150, 66), (420, 86), 1.2); s.line((150, 66), (66, 130), 1.2); s.poly([(58, 140), (94, 137), (94, 168), (58, 170)]); s.line((388, 102), (388, 250), 1.2); s.poly([(372, 250), (404, 250), (400, 280), (376, 280)]); s.lamp(150, 60, 4, 5); s.lamp(446, 84, 4, 5)
    s.poly([(230, 392), (512, 372), (512, 398), (230, 416)]); [s.poly([(x, 512), (x + 4, 392), (x + 22, 392), (x + 26, 512)]) for x in (300, 420)]; s.jag(214, 268, 380, 430, 5); s.ridge(20, 500, 508, 30); s.out(1, 1)
def g():                                                                     # 装甲飞艇
    s = Cell(18); t = np.linspace(0, 2 * math.pi, 60); s.poly([(256 + 214 * math.cos(q), 236 + 52 * math.sin(q) * (1 - .10 * math.cos(q))) for q in t]); s.poly([(440, 214), (506, 168), (498, 232), (506, 304), (440, 258)]); s.poly([(150, 280), (330, 280), (312, 318), (170, 318)]); s.poly([(300, 188), (336, 188), (330, 160), (306, 160)]); s.line((318, 160), (318, 130), 1.6)
    for x in (120, 372): s.poly([(x - 20, 296), (x + 22, 296), (x + 26, 312), (x - 24, 312)]); s.line((x, 280), (x, 298), 4); s.line((x + 28, 286), (x + 28, 322), 2)
    for i in range(9): s.lamp(172 + i * 17, 292, 6, 8)
    for i in range(7): x = 92 + i * 56; h = 52 * math.sqrt(max(0, 1 - ((x - 256) / 214) ** 2)); s.line((x, 236 - h - 1.6), (x, 236 - h + 2), 5)
    s.lamp(44, 234, 5, 5); s.lamp(318, 126, 4, 4); s.out(2, 1)
def h():                                                                     # 近处的瓦砾、拒马、破旗
    s = Cell(21); s.ridge(-30, 542, 470, 90, 40); s.ridge(60, 360, 440, 70, 22)
    for x, y, k in ((90, 420, 40), (190, 400, 52), (430, 420, 46)): [s.line((x - k * math.cos(q), y + k * math.sin(q) * .9), (x + k * math.cos(q), y - k * math.sin(q) * .9), 5) for q in (.7, 2.4)]; s.line((x, y - k * .7), (x, y + k), 5)
    for x, y0, w in ((300, 150, 60), (384, 210, 44)): s.line((x, 460), (x, y0), 3.4); s.spire(x, y0, 6, 14); s.poly([(x, y0 + 8), (x + w, y0 + 16), (x + w * .86, y0 + 54), (x + w * .98, y0 + 78), (x + w * .66, y0 + 70), (x + w * .5, y0 + 96), (x + w * .28, y0 + 74), (x, y0 + 84)])
    [s.lamp(x, y, 5, 5) for x, y in ((140, 452), (262, 470), (350, 462), (470, 470))]; s.out(3, 1)


for q in (a, b, c, d, e, f, g, h): q()
cv2.imwrite(sys.argv[1], (np.clip(A, 0, 1) * 255 + .5).astype(np.uint8), [cv2.IMWRITE_WEBP_QUALITY, 66]); v = A[..., :3] * A[..., 3:] + np.array([.22, .42, .82]) * (1 - A[..., 3:]); cv2.imwrite(sys.argv[1].replace('.webp', '.jpg'), (v * 255).astype(np.uint8))
