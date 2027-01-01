"""机甲舱窗外：四面亮着灯的高楼、路灯、护栏灯带、跨路的光门、飞行器，拼成一张 city.webp；桥下的街区 streets.webp（四边接得上）；再把座舱的几遍灯光拼成 cabin.webp（带透明）和 light.webp。
用法：python tools/art/suit_city.py <suit.npz> tools/art/src/suit-sky.webp <输出目录>（要 opencv）"""
import sys
import cv2, numpy as np
AT = np.zeros((1024, 2048, 4), np.float32)                                    # 预乘透明，蓝绿红
def put(a, x, y): h, w = a.shape[:2]; AT[y:y + h, x:x + w] = np.clip(a, 0, 1)
def sm(a, b, x): t = np.clip((x - a) / (b - a), 0, 1); return t * t * (3 - 2 * t)


def tower(seed, cols, rows, tone, fins=0, neon=None, crown=None, W=384, H=768):
    r = np.random.default_rng(seed); S = 2; w, h = W * S, H * S; yy, xx = np.mgrid[0:h, 0:w].astype(np.float32); u, v = xx / w, yy / h; o = np.empty((h, w, 3), np.float32)
    top, bot = np.array(tone, np.float32), np.array([.20, .17, .24], np.float32); o[:] = (top * (1 - v[..., None]) + bot * v[..., None]); cx, cy = u * cols, v * rows; i, j = np.floor(cx).astype(int), np.floor(cy).astype(int); fx, fy = cx - i, cy - j
    lit = r.random((rows + 1, cols + 1)); fl = r.random(rows + 1); p = np.where(fl < .10, .92, np.where(fl > .78, .06, .30))[:, None]; on = lit < p; warm = r.random((rows + 1, cols + 1)); val = r.uniform(.35, 1., (rows + 1, cols + 1)); val[fl < .10] = r.uniform(.75, 1.)
    cw = np.where(warm[..., None] < .62, np.array([.42, .72, 1.]), np.where(warm[..., None] < .9, np.array([1., .92, .74]), np.array([.95, .80, .30]))).astype(np.float32); cw[fl < .10] = np.array([1., .95, .80]) if seed % 2 else np.array([.55, .80, 1.])
    pane = sm(.10, .20, fx) * sm(.94, .84, fx) * sm(.20, .32, fy) * sm(.95, .84, fy); g = (.55 + .8 * r.random((rows + 1, cols + 1)))[j, i]; o = o * (1 - pane[..., None]) * .55 + o * pane[..., None] * g[..., None] * 1.25; l = (on * val)[j, i] * pane * (.72 + .28 * sm(1., .3, fy)); o += (cw[j, i] * l[..., None])
    if fins:
        q = u * fins; d = np.abs(q - np.round(q)) * w / fins; m = sm(5., 3., d)[..., None]; o = o * (1 - m) + (np.array(tone) * 1.9 + .03) * m * (1.1 - .4 * v[..., None])
    for k in range(3): b = int(h * (.25 + .25 * k)); o[b:b + 14] *= .35
    glow_ = np.zeros((h, w, 3), np.float32)
    if neon:
        for x0 in neon[1]: glow_[:, int(x0 * w) - 3:int(x0 * w) + 3] = neon[0]
    if crown: glow_[int(.012 * h):int(.020 * h)] = crown; glow_[int(.046 * h):int(.050 * h)] = np.array(crown) * .7
    o += glow_ * .9 + cv2.GaussianBlur(glow_, (0, 0), 16) * 1.6; e = l[..., None] * cw[j, i]; o += cv2.GaussianBlur(e.astype(np.float32), (0, 0), 7) * .55; o[:, :6] = o[:, :6] * .4 + np.array([.30, .34, .62]) * .5; o[:, -6:] = o[:, -6:] * .4 + np.array([.30, .34, .62]) * .5
    return np.dstack([cv2.resize(np.clip(o, 0, 1), (W, H), interpolation=cv2.INTER_AREA), np.ones((H, W), np.float32)])


put(tower(1, 15, 58, (.24, .13, .09), 0, None, (1., .80, .30)), 0, 0); put(tower(2, 20, 64, (.28, .16, .09), 10, ((1., .75, .15), (.012, .988)), (.35, .60, 1.)), 384, 0); put(tower(3, 12, 48, (.20, .12, .12), 6, None, (.55, .25, 1.)), 768, 0); put(tower(4, 18, 70, (.26, .17, .12), 0, ((.45, .35, 1.), (.5,)), None), 1152, 0)
S = 4
def cv(w, h): return np.zeros((h * S, w * S, 4), np.float32)
def done(o, w, h): return cv2.resize(o, (w, h), interpolation=cv2.INTER_AREA)
P = lambda *q: np.array([[int(a * S), int(b * S)] for a, b in q], np.int32)
# 路灯
o = cv(112, 432); c = (.30, .24, .20, 1); cv2.fillPoly(o, [P((22, 430), (26, 60), (33, 60), (37, 430))], c, cv2.LINE_AA); cv2.fillPoly(o, [P((26, 62), (32, 30), (104, 16), (106, 24), (40, 40), (34, 66))], c, cv2.LINE_AA); cv2.fillPoly(o, [P((52, 27), (104, 17), (106, 25), (56, 36))], (1., .95, .85, 1), cv2.LINE_AA); cv2.line(o, tuple(P((25, 428))[0]), tuple(P((28, 62))[0]), (.62, .50, .62, 1), 6, cv2.LINE_AA); put(done(o, 112, 432), 1544, 0)
# 光晕：暖、青、红
yy, xx = np.mgrid[0:128, 0:128]; r = np.clip(1 - np.hypot(xx - 63.5, yy - 63.5) / 63, 0, 1); r = r ** 2.4 + .5 * r ** 14
for i, k in enumerate(((.80, .90, 1.), (1., .92, .45), (.25, .22, 1.))): put(np.dstack([np.clip(r * q, 0, 1) for q in (*k, 1.)]).astype(np.float32), 1664 + i * 128, 0)
# 护栏：灰墙，上沿一条灯带
o = cv(512, 64); cv2.fillPoly(o, [P((0, 64), (0, 16), (512, 16), (512, 64))], (.30, .22, .19, 1), cv2.LINE_AA); [cv2.line(o, tuple(P((x, 18))[0]), tuple(P((x, 64))[0]), (.16, .12, .11, 1), 6) for x in range(0, 513, 64)]; cv2.rectangle(o, tuple(P((0, 8))[0]), tuple(P((512, 15))[0]), (.92, 1., .60, 1), -1); cv2.rectangle(o, tuple(P((0, 15))[0]), tuple(P((512, 20))[0]), (.55, .48, .30, 1), -1); put(done(o, 512, 64), 1536, 448)
# 跨路的光门：斜切的框，上面一排向前的箭头
o = cv(512, 256); c = (.34, .26, .22, 1); cv2.fillPoly(o, [P((14, 256), (30, 60), (74, 14), (438, 14), (482, 60), (498, 256), (478, 256), (464, 72), (428, 36), (84, 36), (48, 72), (34, 256))], c, cv2.LINE_AA); lit = cv(512, 256); q = P((26, 250), (41, 66), (79, 26), (433, 26), (471, 66), (486, 250)); cv2.polylines(lit, [q], False, (1., .86, .30, 1), 14, cv2.LINE_AA)
for i in range(5): x = 256 + (i - 2) * 46; cv2.polylines(lit, [P((x - 14, 62), (x, 48), (x + 14, 62))], False, (.40, .72, 1., 1), 20, cv2.LINE_AA)
g = cv2.GaussianBlur(lit, (0, 0), 20) * 1.4; o = o * (1 - lit[..., 3:]) + lit; o[..., :3] += g[..., :3]; o[..., 3] = np.clip(o[..., 3] + g[..., 3] * .4, 0, 1); put(done(o, 512, 256), 1536, 520)
# 飞行器：两只，剪影加灯
for k, y0 in ((0, 784), (1, 896)):
    o = cv(256, 104); c = (.24, .18, .17, 1); body = [P((18, 56), (60, 40), (150, 34), (214, 44), (246, 30), (240, 62), (190, 72), (80, 74)), P((40, 62), (100, 46), (170, 48), (228, 60), (200, 76), (120, 84), (56, 78))][k]; cv2.fillPoly(o, [body], c, cv2.LINE_AA); cv2.fillPoly(o, [P((96, 58), (150, 60), (176, 96), (142, 96))] if k == 0 else [P((20, 66), (70, 64), (64, 90), (12, 84)), P((190, 64), (244, 66), (250, 86), (196, 90))], (.30, .23, .20, 1), cv2.LINE_AA)
    lit = cv(256, 104); [cv2.circle(lit, tuple(P(a)[0]), int(R * S), b, -1, cv2.LINE_AA) for a, R, b in (((22, 56), 4, (.25, .25, 1., 1)), ((232, 52), 6, (1., .88, .55, 1)), ((120, 40 + 8 * k), 3, (.95, 1., .9, 1)))]; g = cv2.GaussianBlur(lit, (0, 0), 14) * 2.2; o = o * (1 - lit[..., 3:]) + lit; o[..., :3] += g[..., :3]; o[..., 3] = np.clip(o[..., 3] + g[..., 3] * .5, 0, 1); cv2.line(o, tuple(P((60, 41))[0]), tuple(P((150, 35))[0]), (.45, .50, .95, 1), 5, cv2.LINE_AA); put(done(o, 256, 104), 1536, y0)
# 楼顶：从上往下看，一圈亮边，停机坪、空调、天窗、水池
for k in range(4):
    r = np.random.default_rng(40 + k); o = cv(256, 256); o[:] = (.30, .21, .18, 1); o[..., :3] *= (.82 + .36 * cv2.GaussianBlur(r.random((256 * S, 256 * S)).astype(np.float32), (0, 0), 30) ** 1.)[..., None]; lit = cv(256, 256); R = lambda x, y, w, h, c, t=-1, q=o: cv2.rectangle(q, (int(x * S), int(y * S)), (int((x + w) * S), int((y + h) * S)), c, t if t < 0 else t * S, cv2.LINE_AA); C = lambda x, y, r_, c, t=-1, q=o: cv2.circle(q, (int(x * S), int(y * S)), int(r_ * S), c, t if t < 0 else t * S, cv2.LINE_AA)
    R(5, 5, 246, 246, (.46, .35, .31, 1), 9); R(13, 13, 230, 230, (.13, .10, .09, 1), 3)
    if k == 0: C(128, 128, 84, (.36, .26, .22, 1)); C(128, 128, 80, (1., .93, .60, 1), 5, lit); [C(128 + 98 * np.cos(q), 128 + 98 * np.sin(q), 4, (.45, .75, 1., 1), -1, lit) for q in np.arange(8) * np.pi / 4]; [R(*q, (.86, .78, .72, 1)) for q in ((94, 92, 12, 72), (150, 92, 12, 72), (94, 122, 68, 12))]
    if k == 1:
        for i in range(4):
            for j in range(3):
                x, y = 34 + i * 50, 40 + j * 64; R(x + 5, y + 6, 38, 44, (.10, .08, .07, 1)); R(x, y, 38, 44, (.50, .40, .36, 1)); C(x + 19, y + 22, 14, (.16, .12, .11, 1)); C(x + 19, y + 22, 4, (.40, .32, .30, 1))
    if k == 2: R(44, 52, 168, 152, (.10, .08, .07, 1)); [R(48 + i * 41, 56 + j * 37, 37, 33, (.42 * q, .72 * q, 1. * q, 1), -1, lit) for i in range(4) for j in range(4) for q in (r.uniform(.45, 1.),)]
    if k == 3: R(40, 44, 104, 168, (.56, .46, .42, 1)); R(50, 54, 84, 148, (.95, .80, .22, 1), -1, lit); R(166, 44, 50, 74, (.44, .34, .30, 1)); R(176, 54, 30, 54, (.14, .11, .10, 1)); C(190, 176, 26, (.10, .08, .07, 1)); C(187, 172, 25, (.52, .42, .38, 1)); C(187, 172, 17, (.40, .32, .29, 1))
    [C(x, y, 5, (.22, .20, 1., 1), -1, lit) for x in (22, 234) for y in (22, 234)]; g = cv2.GaussianBlur(lit, (0, 0), 22) * 1.3; o = o * (1 - lit[..., 3:]) + lit; o[..., :3] += g[..., :3]; o[..., 3] = 1; put(done(o, 256, 256), k * 256, 768)


# 桥下的街区：256 米见方，四边接得上。斜着看下去的画法：先远后近，楼顶往前推，朝我们的一面亮着窗
N = 1024; r = np.random.default_rng(7); g0 = np.empty((N, N, 3), np.float32); g0[:] = (.17, .12, .11); hot = np.zeros((N, N, 3), np.float32)
def road(c0, w, k):                                                            # 竖街横街，灯黄，车是一串白点红点
    for ax in (0, 1):
        for y in range(-w, w + 1):
            t = max(0, 1 - abs(y) / w); s = np.array([.16, .34, .62], np.float32) * (.25 + .75 * t) * k; q = (c0 + y) % N
            if ax: g0[q] = np.maximum(g0[q], s)
            else: g0[:, q] = np.maximum(g0[:, q], s)
        for _ in range(int(150 * k)):
            a, y = r.integers(N), r.integers(2, w - 2) * r.choice((-1, 1)); q = (c0 + y) % N; c = np.array((1., .97, .90) if y > 0 else (.16, .16, 1.), np.float32) * r.uniform(.6, 1.2); L = r.integers(3, 8)
            for i in range(L): hot[(q, (a + i) % N) if ax else ((a + i) % N, q)] = c; hot[((q + 1) % N, (a + i) % N) if ax else ((a + i) % N, (q + 1) % N)] = c
road(0, 26, 1.); road(512, 20, .8); road(256, 11, .55); road(768, 11, .55); g0 += cv2.GaussianBlur(np.tile(g0, (3, 3, 1)), (0, 0), 16)[N:2 * N, N:2 * N] * .35
big = np.tile(g0, (3, 3, 1)); hb = np.tile(hot, (3, 3, 1)); houses = []
for bx in range(4):
    for by in range(4):
        x0, y0 = bx * 256 + (32 if bx % 2 == 0 else 16), by * 256 + (32 if by % 2 == 0 else 16); w, h = 256 - 32 - 18, 256 - 32 - 18; nx, ny = r.integers(2, 4), r.integers(2, 4)
        for i in range(nx):
            for j in range(ny): houses.append((x0 + i * w // nx + 3, y0 + j * h // ny + 3, w // nx - 8, h // ny - 8, int(r.choice((14, 22, 34, 60, 96), p=(.3, .3, .2, .14, .06))), r.random(), r.integers(1 << 30)))
houses.sort(key=lambda q: q[1])                                                # 图里往上是远处
for x, y, w, h, t, k, sd in houses:
    q = np.random.default_rng(sd); tone = np.array((.30, .20, .17), np.float32) * (.6 + .7 * k); face = np.empty((t, w, 3), np.float32); face[:] = tone * .55
    if t > 8:
        ww = q.random((t // 5 + 1, w // 5 + 1)); on = ww < (.42 if k < .7 else .16); col = np.where(q.random(ww.shape)[..., None] < .72, np.array([.40, .70, 1.]), np.array([1., .92, .70])) * q.uniform(.35, 1.1, ww.shape)[..., None]; yy, xx = np.mgrid[0:t, 0:w]; m = (yy % 5 > 1) & (yy % 5 < 5) & (xx % 5 > 1); face += (on[..., None] * col)[yy // 5, xx // 5] * m[..., None]
    roof = np.empty((h, w, 3), np.float32); roof[:] = tone * 1.15; roof[:2] = roof[-2:] = tone * 2.1; roof[:, :2] = roof[:, -2:] = tone * 2.1
    for _ in range(q.integers(1, 5)): a, b = q.integers(4, max(5, w - 14)), q.integers(4, max(5, h - 14)); roof[b:b + q.integers(5, 12), a:a + q.integers(5, 12)] = tone * q.uniform(.5, 1.9)
    if k > .86: roof[4:-4, 4:-4] = roof[4:-4, 4:-4] * .5 + np.array(((.95, .85, .25), (.45, .30, 1.), (.40, .75, 1.))[q.integers(3)]) * .55
    for ox in (0, 1, 2):
        for oy in (0, 1, 2):
            X, Y = x + ox * N, y + oy * N
            for im, z_ in ((big, 1.), (hb, 0.)):
                a = im[max(0, Y + h - t):Y + h, X:X + w]; a[:] = face[-a.shape[0]:, :a.shape[1]] * z_ if a.size else a; a = im[max(0, Y - t):max(0, Y + h - t), X:X + w]; a[:] = roof[-a.shape[0]:, :a.shape[1]] * z_ if a.size else a
big += cv2.GaussianBlur(hb, (0, 0), .8) * 1.5 + cv2.GaussianBlur(hb, (0, 0), 6) * 1.6; e = np.maximum(big - .55, 0); big += cv2.GaussianBlur(e, (0, 0), 7) * .9; tile = np.clip(big[N:2 * N, N:2 * N], 0, 1); cv2.imwrite(sys.argv[3] + '/streets.webp', (tile * 255 + .5).astype(np.uint8), [cv2.IMWRITE_WEBP_QUALITY, 50])

D = sys.argv[3] + '/'; un = AT.copy(); un[..., :3] = np.clip(un[..., :3] / np.maximum(un[..., 3:], 1e-3), 0, 1); cv2.imwrite(D + 'city.webp', (un * 255 + .5).astype(np.uint8), [cv2.IMWRITE_WEBP_QUALITY, 72])

film = lambda c: (lambda c: np.clip(c * (2.51 * c + .03) / (c * (2.43 * c + .59) + .14), 0, 1))(np.maximum(c, 0)); srgb = lambda c: np.where(c <= .0031308, c * 12.92, 1.055 * np.maximum(c, 1e-8) ** (1 / 2.4) - .055)
z = {k: v.astype(np.float32) for k, v in np.load(sys.argv[1]).items()}; a = np.clip(z['dusk'][..., 3:4], 0, 1); c = np.clip(srgb(film(z['dusk'][..., :3] / np.maximum(a, .02) * 1.5)), 0, 1)
# 全景屏的接缝也画在这张上：一条黑缝，两边一丝亮边，舱里的东西盖在它上面
yy, xx = np.mgrid[0:720, 0:1920] + .5; k = np.sqrt(1 + ((xx - 960) / 880) ** 2); sd = np.min([np.abs(xx - q) for q in (195, 640, 1280, 1725)] + [np.abs(yy - 290 + 160 * k), np.abs(yy - 290 - 280 * k)], 0); dk, ed = .82 * sm(4.4, 2., sd), .30 * sm(1.7, .3, np.abs(sd - 5.4)); sa = (dk + ed)[..., None]; sc = np.array([.50, .82, .79]) * (ed / np.maximum(dk + ed, 1e-4))[..., None]
o = a + sa * (1 - a); c = (c * a + sc * sa * (1 - a)) / np.maximum(o, 1e-3); a = o; cv2.imwrite(D + 'cabin.webp', (np.dstack([np.clip(c, 0, 1)[..., ::-1], a]) * 255 + .5).astype(np.uint8), [cv2.IMWRITE_WEBP_QUALITY, 84])
def part(k, g, b=.35): q = np.minimum(z[k][..., :3].mean(-1), 5); return srgb(film((q + cv2.GaussianBlur(q, (0, 0), 7) * b) * g))
# 蓝、绿、红 = 推进、警报、屏幕光
l = cv2.resize(np.dstack([part('thrust', 1.1), part('alarm', 1.3), part('ui', 1.15)]).astype(np.float32), (1280, 480), interpolation=cv2.INTER_AREA); cv2.imwrite(D + 'light.webp', (np.clip(l, 0, 1) * 255 + .5).astype(np.uint8), [cv2.IMWRITE_WEBP_QUALITY, 86])
s = cv2.imread(sys.argv[2])[0:246]; cv2.imwrite(D + 'sky.webp', cv2.resize(s, (2048, 328), interpolation=cv2.INTER_LANCZOS4), [cv2.IMWRITE_WEBP_QUALITY, 84])
