"""黑堂的贴图收尾：画铅条彩窗（中间一朵玫瑰，四周菱形小格，边上一圈红金小块），垫到渲染好的石头窗框后面，再把几遍灯光拼成 light.webp。
用法：python tools/art/grim_glass.py <hall.npz> <输出目录>（要 opencv）"""
import sys
import cv2, numpy as np
S = 3; W, H = 1920 * S, 230 * S; yy, xx = np.mgrid[0:H, 0:W].astype(np.float32); X, Y = (xx + .5) / S, (yy + .5) / S


def lancet(cx, w, spring, apex):
    """尖拱里面是真，返回遮罩和离边多远"""
    a, h = w / 2, spring - apex; r = (a * a + h * h) / (2 * a); inside = np.where(Y > spring, np.abs(X - cx) < a, (np.hypot(X - (cx - a + r), Y - spring) < r) & (np.hypot(X - (cx + a - r), Y - spring) < r)); return inside
def ha(i, j, k=0): v = np.sin(i * 127.1 + j * 311.7 + k * 74.7) * 43758.5453; return v - np.floor(v)
def noise(s, seed): n = cv2.GaussianBlur(np.random.default_rng(seed).normal(0, 1, (H // S, W // S)).astype(np.float32), (0, 0), s); n = cv2.resize(n / n.std(), (W, H), interpolation=cv2.INTER_CUBIC); return n


COL = np.zeros((H, W, 3), np.float32); LEAD = np.zeros((H, W), np.float32); MASK = np.zeros((H, W), np.float32)
RUBY, WINE, GOLD, COB, SEA, PLUM = [np.array(c, np.float32) for c in ((.62, .045, .03), (.30, .02, .045), (.86, .44, .07), (.05, .17, .44), (.05, .33, .27), (.17, .05, .22))]
def pick(h, cols, cut): o = np.empty(h.shape + (3,), np.float32); o[:] = cols[-1]; [o.__setitem__(h < c, q) for c, q in reversed(list(zip(cut, cols)))]; return o
def line(d, w=1.0): return np.clip((w - np.abs(d)) * 1.6 + .5, 0, 1)


def window(cx, w, spring, apex, bottom, rose):
    m = lancet(cx, w, spring, apex) & (Y < bottom); x0, x1 = int((cx - w / 2 - 6) * S), int((cx + w / 2 + 6) * S); d = np.zeros((H, W), np.float32); d[:, x0:x1] = cv2.distanceTransform(np.pad(m[:, x0:x1], ((S * 2, 0), (0, 0)), constant_values=False).astype(np.uint8), cv2.DIST_L2, 5)[S * 2:] / S
    # 菱形小格
    a, b = X / 11. + Y / 15., X / 11. - Y / 15.; i, j = np.floor(a), np.floor(b); h = ha(i, j); c = pick(h, [WINE, RUBY, PLUM, COB, WINE], [.40, .66, .80, .90]) * (.55 + .85 * ha(i, j, 1))[..., None]; ld = np.maximum(line((a - np.round(a)) * 8.9, .75), line((b - np.round(b)) * 8.9, .75))
    # 边上一圈小块
    e = d < 11; t = np.floor(np.where(np.abs(X - cx) > w * .30, Y, X) / 12.); q = pick(ha(t, np.sign(X - cx)), [GOLD, RUBY], [.45]) * (.6 + .6 * ha(t, 5.))[..., None]; c = np.where(e[..., None], q, c); f = np.where(np.abs(X - cx) > w * .30, Y, X) / 12.; ld = np.where(e, line((f - np.round(f)) * 12., .8), ld); ld = np.maximum(ld, line(d - 11, 1.))
    # 玫瑰：芯、八瓣、十六瓣
    rx, ry, R = rose; u, v = X - rx, Y - ry; r, th = np.hypot(u, v), np.degrees(np.arctan2(v, u)) % 360
    for r0, r1, n, cs in ((0, .20, 1, [GOLD]), (.20, .56, 8, [COB, RUBY]), (.56, .98, 16, [RUBY, GOLD * .8, WINE, GOLD * .62])):
        k = (r >= r0 * R) & (r < r1 * R); s = th / 360 * n + (.5 if n == 16 else 0); g = np.floor(s).astype(int) % n; pc = np.array([cs[z % len(cs)] for z in range(n)], np.float32)[g] * (.75 + .5 * ha(g, r1 * 9.))[..., None]; mid = np.abs((s - np.floor(s)) - .5) * 2; petal = (r / R - r0) / (r1 - r0); w_ = np.clip((1 - petal) * 2.1, 0, 1) ** .5; tip = mid > w_ if n > 1 else np.zeros_like(k)
        pc = np.where((tip & (n > 1))[..., None], SEA * .55 if n == 16 else PLUM * 1.2, pc); c = np.where(k[..., None], pc, c); al = np.where(k, 0, ld); ds = (s - np.round(s)) * 2 * np.pi * np.maximum(r, 1) / n; al = np.maximum(al, np.where(k, np.maximum(line(ds, .8) if n > 1 else 0, line((mid - w_) * 6 + (petal < .5) * 9, .8) if n > 1 else 0), 0)); ld = np.maximum(al, line(r - r1 * R, 1.1))
    MASK[m] = 1; COL[m] = c[m]; LEAD[m] = ld[m]


window(960, 330, 232, 26, 206, (960, 118, 58)); [window(c, 132, 168, 52, 167, (c, 124, 30)) for c in (712, 1208)]
g = COL * (1. + .20 * noise(2.2, 1) + .16 * noise(14, 2))[..., None] * (.62 + .55 * np.clip(Y / 206, 0, 1))[..., None]; g = np.clip(g, 0, 1); g = g * (1 - LEAD[..., None]) + np.array([.016, .012, .014]) * LEAD[..., None]; ga = MASK * (.80 + .20 * LEAD)
g = cv2.resize(np.dstack([g * MASK[..., None], ga]).astype(np.float32), (1920, 230), interpolation=cv2.INTER_AREA); gl = np.zeros((720, 1920, 4), np.float32); gl[:230] = g; cov = np.zeros((720, 1920, 1), np.float32); cov[:230, :, 0] = cv2.resize(MASK, (1920, 230), interpolation=cv2.INTER_AREA); gl[..., :3] = gl[..., :3] / np.maximum(cov, .02)

film = lambda c: (lambda c: np.clip(c * (2.51 * c + .03) / (c * (2.43 * c + .59) + .14), 0, 1))(np.maximum(c, 0)); srgb = lambda c: np.where(c <= .0031308, c * 12.92, 1.055 * np.maximum(c, 1e-8) ** (1 / 2.4) - .055)
z = np.load(sys.argv[1]); w, c, f, k = (z[n].astype(np.float32) for n in ('win', 'can', 'fur', 'cold')); al = np.clip(w[..., 3:4], 0, 1); rgb = srgb(film(w[..., :3] / np.maximum(al, .02) * 3.3)); L = rgb.mean(-1, keepdims=True); rgb = np.clip(L + (rgb - L) * 1.12, 0, 1)
G, ga = srgb(film(gl[..., :3] * .62)), gl[..., 3:4]; oa = al + ga * (1 - al); o = (rgb * al + G * ga * (1 - al)) / np.maximum(oa, 1e-3); cv2.imwrite(sys.argv[2] + '/hall.webp', (np.dstack([np.clip(o, 0, 1)[..., ::-1], oa]) * 255 + .5).astype(np.uint8), [cv2.IMWRITE_WEBP_QUALITY, 66])
def part(q, g, b=0.): q = q[..., :3].mean(-1); q = q + (cv2.GaussianBlur(np.minimum(q, 6), (0, 0), 9) * b + cv2.GaussianBlur(np.minimum(q, 6), (0, 0), 34) * b * .8 if b else 0); return srgb(film(q * g))
# 存成蓝、绿、红 = 冷光、炉火、烛光
l = cv2.resize(np.dstack([part(k, 1., .5), part(f, 1.1), part(c, 1.25)]).astype(np.float32), (1280, 480), interpolation=cv2.INTER_AREA); cv2.imwrite(sys.argv[2] + '/light.webp', (np.clip(l, 0, 1) * 255 + .5).astype(np.uint8), [cv2.IMWRITE_WEBP_QUALITY, 86])
