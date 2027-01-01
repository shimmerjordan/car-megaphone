"""海岸的贴图：从画里抠出两棵棕榈和小木屋，和旅馆墙面、霓虹招牌、路灯、光晕、栏杆拼成一张 props.webp；sky.webp 是晚霞。
用法：python tools/art/coast.py tools/art/src <输出目录>（要 opencv）。画是怎么来的写在 wall.json 的 coast 里；wall.webp 是跑起来以后截的图。
src 里的原稿压缩过，重做出来叶子边会和现在用的差一两个像素"""
import sys
import cv2, numpy as np
IN, OUT = sys.argv[1] + '/', sys.argv[2] + '/'


# 棕榈：先按没有树的地方把天空补满，再看每个点离天空差多远
def fill(im, hole):                                              # 从洞外往洞里一层层补颜色
    h, w = hole.shape; a = (~hole).astype(np.float32); c = im * a[..., None]; lv = [(c, a)]
    while min(lv[-1][1].shape) > 2:
        c, a = lv[-1]; lv.append((cv2.resize(cv2.GaussianBlur(c, (5, 5), 1), None, fx=.5, fy=.5, interpolation=cv2.INTER_AREA), cv2.resize(cv2.GaussianBlur(a, (5, 5), 1), None, fx=.5, fy=.5, interpolation=cv2.INTER_AREA)))
    o = lv[-1][0] / np.maximum(lv[-1][1], 1e-4)[..., None]
    for c, a in lv[-2::-1]: o = cv2.resize(o, (a.shape[1], a.shape[0]), interpolation=cv2.INTER_CUBIC); k = np.clip(a, 0, 1)[..., None]; o = np.where(k > 1e-3, c / np.maximum(a, 1e-3)[..., None], 0) * k + o * (1 - k)
    return o
def cut(src, box, trunk, lo=.055, hi=.17):
    im = cv2.imread(src).astype(np.float32) / 255; x0, y0, x1, y1 = box; m = 40; X0, Y0, X1, Y1 = max(0, x0 - m), max(0, y0 - m), min(im.shape[1], x1 + m), min(im.shape[0], y1 + m); c = im[Y0:Y1, X0:X1]; s = 3; c = cv2.resize(c, None, fx=s, fy=s, interpolation=cv2.INTER_CUBIC); H, W = c.shape[:2]
    L = c @ np.array([.114, .587, .299], np.float32); G = c[..., 1]; R = c[..., 2]; B = c[..., 0]
    loc = cv2.resize(cv2.GaussianBlur(cv2.resize(L, None, fx=.125, fy=.125, interpolation=cv2.INTER_AREA), (0, 0), 45 * s / 16), (W, H), interpolation=cv2.INTER_LINEAR); dark = (L < np.minimum(loc * .80, .42)) | ((G > R * .98) & (G > B * 1.02) & (L < .6)); hole = cv2.dilate(dark.astype(np.uint8), np.ones((7, 7))) > 0
    bg = fill(c, hole); d = np.sqrt((((c - bg) * [.9, 1.2, 1.0]) ** 2).sum(-1)); al = np.clip((d - lo) / (hi - lo), 0, 1); al = np.where(L > bg @ np.array([.114, .587, .299], np.float32) + .05, al * ((G > R * .92)).astype(np.float32), al)
    keep = np.zeros((H, W), np.uint8)
    for kind, *q in trunk:
        q = [(int((p[0] - X0) * s), int((p[1] - Y0) * s)) for p in q]
        if kind == 'poly': cv2.fillPoly(keep, [np.array(q)], 255)
    al *= keep / 255.; al = cv2.GaussianBlur(al, (0, 0), .8)
    n, lab, st, _ = cv2.connectedComponentsWithStats((al > .22).astype(np.uint8)); big = 1 + np.argmax(st[1:, 4]); ok = cv2.dilate((lab == big).astype(np.uint8), np.ones((5, 5))) > 0; al *= ok
    fg = np.where(al[..., None] > .02, (c - bg * (1 - al[..., None])) / np.maximum(al[..., None], .25), c); fg = np.clip(np.where(al[..., None] > .85, c, np.minimum(fg, c * 1.05)), 0, 1)
    return np.dstack([fg, al])
J = IN + 'coast-road.webp'
palmA = cut(J, (118, 0, 430, 480), [('poly', (118, 60), (222, 22), (252, 24), (330, 10), (372, 8), (430, 60), (430, 285), (392, 284), (380, 276), (345, 290), (330, 292), (318, 288), (300, 302), (284, 300), (268, 215), (240, 215), (200, 296), (118, 250)), ('poly', (253, 200), (281, 200), (262, 262), (253, 300), (247, 360), (241, 420), (237, 455), (236, 478), (190, 478), (205, 455), (221, 415), (235, 360), (245, 300))])
palmC = cut(J, (1000, 0, 1366, 474), [('poly', (1000, 0), (1366, 0), (1366, 330), (1215, 330), (1205, 400), (1226, 470), (1176, 470), (1184, 400), (1172, 330), (1000, 330))])


# 小木屋
a = cv2.imread(IN + 'coast-hut.webp').astype(np.float32) / 255; H, W = a.shape[:2]
# 底色是很淡的渐变：取四边拟合一个二次面，差得多的就是东西
yy, xx = np.mgrid[0:H, 0:W].astype(np.float32); X, Y = xx / W, yy / H; B = np.stack([np.ones_like(X), X, Y, X * X, Y * Y, X * Y], -1)
m = np.zeros((H, W), bool); m[:int(H * .05)] = 1; m[:, :int(W * .05)] = 1; m[:, int(W * .95):] = 1
C = np.linalg.lstsq(B[m], a[m], rcond=None)[0]; bg = B @ C; d = np.abs(a - bg).max(-1); al = np.clip((d - .05) / .09, 0, 1)
n, lb, st, _ = cv2.connectedComponentsWithStats((al > .35).astype(np.uint8)); big = np.isin(lb, [i for i in range(1, n) if st[i, 4] > 900]); al *= cv2.dilate(big.astype(np.uint8), np.ones((5, 5)))
inv = (al < .35).astype(np.uint8); n, lb, st, _ = cv2.connectedComponentsWithStats(inv); hole = np.isin(lb, [i for i in range(1, n) if st[i, 4] < 1500 and st[i, 0] > 0 and st[i, 1] > 0]); al = np.maximum(al, cv2.GaussianBlur(hole.astype(np.float32), (0, 0), .8))
cut = int(H * .775); al[cut:] = 0
c = np.clip((a - bg * (1 - al[..., None])) / np.maximum(al[..., None], .05), 0, 1)
c = c * np.array([.62, .46, .60]) + np.array([.035, .012, .025]); e = cv2.GaussianBlur(al, (0, 0), 5); c += np.clip(al - e, 0, 1)[..., None] * np.array([.25, .45, .85]) * .8
o = np.dstack([np.clip(c, 0, 1), al]); ys, xs = np.where(al > .3); o = o[ys.min():ys.max() + 1, xs.min():xs.max() + 1]; hutA = o


# 拼成一张
rd = lambda f: cv2.imread(f, cv2.IMREAD_UNCHANGED).astype(np.float32) / 255
def pre(a): a = a.copy(); a[..., :3] *= a[..., 3:4]; return a
def un(a): a = a.copy(); a[..., :3] = np.clip(a[..., :3] / np.maximum(a[..., 3:4], 1e-3), 0, 1); return a
def rs(a, w, h): return cv2.resize(a, (int(w), int(h)), interpolation=cv2.INTER_AREA if w < a.shape[1] else cv2.INTER_CUBIC)
AT = np.zeros((1024, 2048, 4), np.float32)                        # 预乘透明
def put(a, x, y): h, w = a.shape[:2]; AT[y:y + h, x:x + w] = np.clip(a, 0, 1)
def palm(a, x, w=480, h=1000, split=.52, warm=1.):
    al = a[..., 3]; ys, xs = np.where(al > .3); a = a[max(0, ys.min() - 6):ys.max() + 1, max(0, xs.min() - 6):xs.max() + 6]
    if ys.min() < 8:                                              # 上沿被画框切平的叶子收成尖
        H, W = a.shape[:2]; yy, xx = np.mgrid[0:H, 0:W]; e = 34 + 70 * ((xx / W - .5) * 2) ** 2 + 16 * np.sin(xx * .31) + 11 * np.sin(xx * .83); a[..., 3] *= np.clip((yy - e * .55) / 26, 0, 1)
    c = a[..., :3]; L = c.mean(-1, keepdims=True); c = c * 1.42 + np.array([.050, .022, .036]); c = c + (c - c.mean(-1, keepdims=True)) * .45; e = cv2.GaussianBlur(a[..., 3], (0, 0), 7); rim = np.clip(a[..., 3] - e, 0, 1)[..., None]; c = c + rim * np.array([.22, .42, .85]) * warm; a[..., :3] = np.clip(c, 0, 1); a = pre(a)
    k = w / a.shape[1]; ch = int(a.shape[0] * split); top = rs(a[:ch], w, ch * k); bot = rs(a[ch:], w, h - top.shape[0]); put(np.vstack([top, bot]), x, 8)
palm(palmA, 8); palm(palmC, 504, split=.60)
m = np.zeros(AT.shape[:2], np.uint8); cv2.fillPoly(m, [np.array([(330, 484), (352, 470), (362, 452), (402, 446), (404, 486), (372, 504), (330, 506)])], 255); AT *= (1 - cv2.GaussianBlur(m, (0, 0), 1.2).astype(np.float32) / 255)[..., None]
def hue(c, d, sat=1., val=1.):
    h = cv2.cvtColor(np.clip(c, 0, 1).astype(np.float32), cv2.COLOR_BGR2HSV); h[..., 0] = (h[..., 0] + d) % 360; h[..., 1] = np.clip(h[..., 1] * sat, 0, 1); h[..., 2] = np.clip(h[..., 2] * val, 0, 1); return cv2.cvtColor(h, cv2.COLOR_HSV2BGR)
def front(f, box, x, y, d=0, sat=1.1, val=1., w=504, h=368, flip=False):
    q = rd(f)[box[1]:box[3], box[0]:box[2], :3]; q = q[:, ::-1] if flip else q; q = rs(q, w, h); L = q.max(-1, keepdims=True); m = np.clip((L - .52) / .3, 0, 1); wall = hue(q, d, sat, val) * .80; q = wall * (1 - m) + q * m
    yy = np.linspace(0, 1, h)[:, None, None]; q = q * (1.06 - .22 * yy); put(np.dstack([np.clip(q, 0, 1), np.ones(q.shape[:2], np.float32)]), x, y)
front(IN + 'coast-inn2.webp', (40, 0, 1180, 832), 1000, 8); front(IN + 'coast-inn1.webp', (112, 0, 1106, 826), 1520, 8, 14); front(IN + 'coast-inn2.webp', (150, 0, 1180, 832), 1000, 384, 118, .72, 1.12, flip=True)
# 霓虹招牌：一只火烈鸟和半个落日，没有字
def neon(w, h, S=3):
    base = np.zeros((h * S, w * S, 3), np.float32); hot = base.copy(); P = lambda *a: np.array([[p[0] * S, p[1] * S] for p in a], np.int32)
    def tube(pts, c, t=4, closed=False):
        n = np.array(pts, float); n = np.vstack([n, n[:1]]) if closed else n; k = [n[0]]
        for i in range(len(n) - 1):
            p0, p1, p2, p3 = n[max(0, i - 1)], n[i], n[i + 1], n[min(len(n) - 1, i + 2)]; k += [.5 * ((2 * p1) + (p2 - p0) * u + (2 * p0 - 5 * p1 + 4 * p2 - p3) * u * u + (3 * p1 - p0 - 3 * p2 + p3) * u ** 3) for u in np.linspace(0, 1, 14)[1:]]
        q = P(*k); cv2.polylines(base, [q], False, c, int(t * S), cv2.LINE_AA); cv2.polylines(hot, [q], False, (1, 1, 1), max(1, int(t * S * .38)), cv2.LINE_AA)
    pk, cy, og = (.66, .20, 1.), (1., .86, .16), (.18, .55, 1.)
    for i in range(6): y = 168 - i * 17; r = 92; hw = (max(0, r * r - (168 - y) ** 2)) ** .5; tube([(150 - hw, y), (150 + hw, y)], og if i < 4 else (.35, .72, 1.), 4)
    tube([(150 + 92 * np.cos(a), 168 - 92 * np.sin(a)) for a in np.linspace(0, np.pi, 9)], og, 4)
    tube([(362, 66), (378, 54), (396, 62), (396, 82), (380, 98), (366, 116), (372, 134), (394, 142), (420, 146), (446, 160), (424, 172), (394, 174), (368, 164), (354, 142), (352, 118), (364, 98), (378, 84), (380, 72), (368, 72), (354, 88), (358, 74), (362, 66)], pk, 4)
    tube([(388, 173), (386, 198), (390, 224)], pk, 3.4); tube([(402, 173), (414, 194), (398, 200)], pk, 3.4); tube([(398, 146), (416, 152), (432, 162)], pk, 3)
    for i in range(3): tube([(262, 176 + i * 15), (284, 170 + i * 15), (306, 176 + i * 15), (328, 170 + i * 15), (346, 176 + i * 15)], cy, 3.4)
    for q in ([(10, 14), (w - 10, 14)], [(w - 10, 14), (w - 10, h - 12)], [(w - 10, h - 12), (10, h - 12)], [(10, h - 12), (10, 14)]): cv2.line(base, tuple(P(q[0])[0]), tuple(P(q[1])[0]), cy, 4 * S, cv2.LINE_AA); cv2.line(hot, tuple(P(q[0])[0]), tuple(P(q[1])[0]), (1, 1, 1), S, cv2.LINE_AA)
    g = cv2.GaussianBlur(base, (0, 0), 7 * S) * 1.5 + cv2.GaussianBlur(base, (0, 0), 2.2 * S) * .9; o = np.array([.115, .055, .085]) + g + base + hot * .8; return rs(np.dstack([np.clip(o, 0, 1), np.ones(o.shape[:2], np.float32)]).astype(np.float32), w, h)
put(neon(504, 256), 1000, 760)
# 路灯、光晕、栏杆
S = 4; o = np.zeros((400 * S, 104 * S, 4), np.float32); col = (.24, .17, .22, 1)
cv2.line(o, (30 * S, 398 * S), (30 * S, 60 * S), col, 7 * S, cv2.LINE_AA); cv2.line(o, (30 * S, 398 * S), (30 * S, 350 * S), col, 12 * S, cv2.LINE_AA); cv2.ellipse(o, (58 * S, 60 * S), (28 * S, 40 * S), 0, 180, 285, col, 6 * S, cv2.LINE_AA); cv2.line(o, (64 * S, 21 * S), (84 * S, 24 * S), col, 6 * S, cv2.LINE_AA); cv2.ellipse(o, (84 * S, 30 * S), (17 * S, 8 * S), 0, 180, 360, col, -1, cv2.LINE_AA); cv2.ellipse(o, (84 * S, 32 * S), (13 * S, 6 * S), 0, 0, 360, (.80, .95, 1., 1), -1, cv2.LINE_AA)
cv2.line(o, (27 * S, 396 * S), (27 * S, 64 * S), (.36, .46, .86, 1), int(1.6 * S), cv2.LINE_AA); put(rs(o, 104, 400), 1520, 384)
yy, xx = np.mgrid[0:128, 0:128]; r = np.clip(1 - np.hypot(xx - 63.5, yy - 63.5) / 63, 0, 1) ** 2.3; put(np.dstack([r * .66, r * .86, r, r]), 1632, 384)
r2 = np.clip(1 - np.hypot(xx - 63.5, yy - 63.5) / 63, 0, 1) ** 2.3; put(np.dstack([r2 * .72, r2 * .30, r2, r2]), 1776, 384)
w, h = 512, 80; o = np.zeros((h * 2, w * 2, 4), np.float32)
for i in range(16):
    x = i * 64 + 32; b = [(x - 15, 150), (x + 15, 150), (x + 15, 138), (x + 9, 124), (x + 17, 96), (x + 8, 66), (x + 13, 52), (x - 13, 52), (x - 8, 66), (x - 17, 96), (x - 9, 124), (x - 15, 138)]; cv2.fillPoly(o, [np.array(b)], (.62, .66, .86, 1), cv2.LINE_AA); cv2.line(o, (x - 9, 100), (x - 7, 124), (.70, .80, 1., 1), 5, cv2.LINE_AA)
cv2.rectangle(o, (0, 18), (w * 2, 50), (.74, .80, .98, 1), -1); cv2.rectangle(o, (0, 12), (w * 2, 24), (.80, .92, 1., 1), -1); cv2.rectangle(o, (0, 44), (w * 2, 52), (.46, .48, .68, 1), -1); cv2.rectangle(o, (0, 146), (w * 2, h * 2), (.52, .54, .76, 1), -1); put(rs(o, w, h), 1520, 800)
x, y, w, h = 1640, 520, 324, 272; a = hutA; ys, xs = np.where(a[..., 3] > .3); a = a[ys.min():ys.max() + 1, xs.min():xs.max() + 1]; k = min(w / a.shape[1], h / a.shape[0]); q = rs(pre(a), a.shape[1] * k, a.shape[0] * k); put(q, x, y + h - q.shape[0])
cv2.imwrite(OUT + 'props.webp', (un(AT) * 255 + .5).astype(np.uint8), [cv2.IMWRITE_WEBP_QUALITY, 82])
s = cv2.imread(IN + 'coast-sky.webp')[0:392]; cv2.imwrite(OUT + 'sky.webp', cv2.resize(s, (2048, 523), interpolation=cv2.INTER_LANCZOS4), [cv2.IMWRITE_WEBP_QUALITY, 84])
