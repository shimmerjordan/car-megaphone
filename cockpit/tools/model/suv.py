"""建车模。用法：blender -b --factory-startup -P tools/model/suv.py -- 细的.bin，再用 light.py 减成 web/models/suv/model.bin

整车由一块块“面板”拼成：每块面板是二维轮廓，贴到车身曲面上，再给一圈倒角。面板之间天然有缝，车门能单独打开。
坐标：x 向右，y 向前，z 向上，单位米。导出时换成网页用的 x 向右、y 向上、-z 向前。
外形是照尺寸（长 4985、宽 1960、高 1900、轴距 2850）自己画的，没有用任何厂家的模型和图。
"""
import json
import math
import struct
import sys

import os

import numpy as np
from mathutils import Vector
from mathutils.bvhtree import BVHTree

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import pack
from shape import *
from shape import buckets

AX = 1.425          # 前后轴到中点
R = 0.392           # 轮胎半径
TRACK = 0.815       # 轮子中心到车中线

MATS = ['paint', 'glass', 'black', 'chrome', 'rubber', 'rim', 'inside', 'lamp', 'drl', 'low', 'high', 'turnL', 'turnR', 'tail', 'brake',
        'back', 'plate', 'chassis', 'drive', 'battery', 'caliper', 'seat', 'lockF', 'lockC', 'lockR', 'engine', 'motor', 'trim']
# ------------------------------------------------------------ 车身曲面

W = curve([.36, .46, .56, .66, .80, .92, 1.00, 1.055, 1.10, 1.17, 1.20, 1.45, 1.70, 1.77, 1.815, 1.84],
          [.875, .905, .925, .922, .914, .918, .930, .936, .926, .900, .888, .822, .752, .725, .690, .650])
YF = curve([.36, .46, .56, .68, .78, .90, 1.03, 1.10, 1.17], [2.17, 2.26, 2.325, 2.345, 2.337, 2.324, 2.306, 2.276, 2.21])
YR = curve([.36, .50, .70, 1.00, 1.18, 1.50, 1.76, 1.84], [-2.20, -2.265, -2.285, -2.285, -2.270, -2.215, -2.135, -2.08])
FA, FB, FN = .60, .30, 2.3      # 车头圆角：前后多长、左右多深、多方
RA, RB, RN = .24, .20, 2.6


def side(y, z):
    """车身侧面：给前后位置和高度，返回离中线多远"""
    y, z = np.broadcast_arrays(np.asarray(y, float), np.asarray(z, float))
    x = W(z) - .022 * step(-.4, -2.2, y) * step(1.1, 1.3, z)
    t = np.clip((y - (YF(z) - FA)) / FA, 0, .9999)
    x = x - FB * (1 - (1 - t ** FN) ** (1 / FN))
    t = np.clip(((YR(z) + RA) - y) / RA, 0, .9999)
    return x - RB * (1 - (1 - t ** RN) ** (1 / RN))


def front(x, z):
    x, z = np.broadcast_arrays(np.abs(np.asarray(x, float)), np.asarray(z, float))
    w = W(z)
    t = np.clip((x - (w - FB)) / FB, 0, .9999)
    return YF(z) - FA * (1 - (1 - t ** FN) ** (1 / FN)) - .035 * (x / .65) ** 2 * (x < 9)


def rear(x, z):
    x, z = np.broadcast_arrays(np.abs(np.asarray(x, float)), np.asarray(z, float))
    t = np.clip((x - (W(z) - RB)) / RB, 0, .9999)
    return YR(z) + RA * (1 - (1 - t ** RN) ** (1 / RN)) - .02 * (1 - np.minimum(x / .7, 1) ** 2)


LC = .36            # 后转角展开后的长度


def wrap(s):
    """侧面绕过后转角到车尾的一整张面。u<0 在侧面，0..LC 是转角，再往后是车尾"""
    def P(u, v):
        u, v = np.broadcast_arrays(np.asarray(u, float), np.asarray(v, float))
        w0, t = W(v) - .022 * step(1.1, 1.3, v), np.clip(u / LC, 0, 1) * math.pi / 2
        x = np.where(u > LC, w0 - RB - (u - LC), w0 - RB + RB * np.abs(np.cos(t)) ** (2 / RN))
        y = np.where(u < 0, YR(v) + RA - u, YR(v) + RA - RA * np.abs(np.sin(t)) ** (2 / RN)) - .02 * (1 - np.minimum(np.abs(x) / .7, 1) ** 2)
        x = np.where(u < 0, W(v) - .022 * step(-.4, -2.2, y) * step(1.1, 1.3, v), x)
        return np.stack([s * x, y, v], -1)
    return P


ws = lambda y, z: (float(YR(z)) + RA - y, z)                     # 侧面的点 -> 展开坐标
wr = lambda x, z: (LC + float(W(z)) - .022 * float(step(1.1, 1.3, z)) - RB - x, z)      # 车尾的点 -> 展开坐标


def hood(x, y):
    x, y = np.broadcast_arrays(np.abs(np.asarray(x, float)), np.asarray(y, float))
    z = 1.210 - .070 * np.clip((y - .95) / 1.3, 0, None) ** 1.5
    z = z - .075 * np.clip((x - .55) / .36, 0, 1) ** 2.4 - .012 * (x / .9) ** 2
    return z + .034 * step(.56, .47, x) * step(2.22, 2.10, y)


def roof(x, y):
    x, y = np.broadcast_arrays(np.abs(np.asarray(x, float)), np.asarray(y, float))
    return 1.862 - .030 * (x / .7) ** 2 - .040 * np.clip((x - .52) / .2, 0, 1) ** 2 - .018 * step(-.6, -2.2, y) - .030 * step(.0, .32, y) \
        - .012 * step(.30, .26, x) * step(-2.1, -1.9, y) * 0


on_side = lambda s: (lambda u, v: np.stack([s * side(u, v), u, v], -1))
on_front = lambda u, v: np.stack([u, front(u, v), v], -1)
on_rear = lambda u, v: np.stack([u, rear(u, v), v], -1)
on_hood = lambda u, v: np.stack([u, v, hood(u, v)], -1)
on_roof = lambda u, v: np.stack([u, v, roof(u, v)], -1)


def shield(u, v):
    """前风挡：u 左右 -1..1，v 从下到上 0..1"""
    u, v = np.broadcast_arrays(np.asarray(u, float), np.asarray(v, float))
    half = .815 + (.672 - .815) * v
    x = u * half
    return np.stack([x, .955 - .70 * v - .055 * v * v * 0 - .115 * u * u, 1.196 + .628 * v - .012 * u * u + .012 * np.sin(v * math.pi)], -1)


# ------------------------------------------------------------ 车轮，中心在原点，外侧朝 +x

def wheel(part, tread=True):
    w = .132
    spin(part, 'rubber', [(-w * .80, .245), (-w * .98, .275), (-w, .325), (-w * .93, .366), (-w * .72, R - .012), (w * .72, R - .012), (w * .93, .366), (w, .325), (w * .98, .275), (w * .80, .245)], 48)
    if tread:
        n = 34
        for k in range(n):
            a = k * 2 * math.pi / n
            for x, wd, sk, da in ((.098, .062, .30, 0), (-.098, .062, -.30, .5), (.033, .050, -.22, .25), (-.033, .050, .22, .75)):
                b = a + da * 2 * math.pi / n
                m = np.array(rotx(b)) @ np.array(rotz(sk))
                box(part, 'rubber', np.array(rotx(b)) @ np.array([x, 0, R - .006]), (wd, .046, .018), .003, m)
    # 轮辋：外圈、深盆、六组双辐条
    spin(part, 'rim', [(w * .80, .247), (w * .90, .243), (w * .88, .226), (w * .55, .218), (-w * .7, .214), (-w * .8, .245)], 48)
    spin(part, 'chrome', [(w * .905, .2465), (w * .935, .241), (w * .905, .2335)], 48)
    for k in range(6):
        a = k * math.pi / 3
        for d in (-.155, .155):
            m = np.array(rotx(a + d * .55))
            p = [np.array([w * .62, -.017, .052]), np.array([w * .62, .017, .052]), np.array([w * .80, .013 + d * .10, .225]), np.array([w * .80, -.013 + d * .10, .225])]
            lo = [q - np.array([.030, 0, 0]) for q in p]
            loft(part, 'rim', [np.array(lo) @ m.T, np.array(p) @ m.T], smooth=15)
    spin(part, 'rim', [(w * .20, .070), (w * .62, .068), (w * .70, .058), (w * .72, .034), (w * .72, .001)], 24)
    spin(part, 'black', [(w * .725, .030), (w * .745, .026), (w * .745, .001)], 18)
    for k in range(6):
        a = k * math.pi / 3 + math.pi / 6
        spin(part, 'chrome', [(w * .64, .0085), (w * .73, .0085), (w * .74, .001)], 6, (0, .050 * math.cos(a), .050 * math.sin(a)))
    spin(part, 'chassis', [(-.02, .165), (-.02, .06), (-.034, .06), (-.034, .165), (-.02, .165)], 36)


wheel('wheel')

# ------------------------------------------------------------ 车头

def mirror(pts): return [(-p[0], *p[1:]) for p in pts][::-1]


up = lambda q: [(p[0], .70 + (p[1] - .70) * 1.14 if p[1] > .70 else p[1]) + tuple(p[2:]) for p in q]     # 面罩整体拉高
GR = up([(-.50, 1.018), (.50, 1.018), (.605, .915), (.525, .806), (-.525, .806), (-.605, .915)])
HL = up([(.535, 1.022), (.800, 1.040), (.868, 1.020), (.866, .930), (.815, .884), (.665, .884), (.628, .925)])
SLOT = [(-.50, .756), (.50, .756), (.53, .700), (-.53, .700)]
FOG = [(.605, .660), (.790, .672), (.828, .640), (.822, .575), (.640, .560), (.600, .590)]
grow = lambda q, d: [tuple(np.array(p[:2]) + d * (lambda v: v / max(np.linalg.norm(v), 1e-9))(np.array(p[:2]) - np.mean([t[:2] for t in q], 0))) + tuple(p[2:]) for p in q]

# 面罩：整块车身色，挖出格栅、大灯和下进气口
patch('body', 'paint', on_front, up([(-.885, 1.045), (-.60, 1.034), (.60, 1.034), (.885, 1.045), (.895, .70), (.80, .690), (-.80, .690), (-.895, .70)]),
      [grow(GR, .010), grow(HL, .008), grow(mirror(HL), .008), SLOT], h=.05, r=.012, deep=.05,
      lift=lambda u, v: .020 * step(.60, .70, np.abs(u)) * step(.89, .82, v) * step(.69, .74, v))
patch('body', 'black', on_front, grow(GR, .02), h=.09, r=.01, lift=-.055, deep=0)
for k in range(-9, 10):                                                     # 格栅竖条
    x = k * .058
    if abs(x) < .03: continue
    top, bot = 1.052, .831
    z = np.linspace(bot, top, 5)
    loft('body', 'black', [[(x - .005, front(x, a) - .012, a), (x + .005, front(x, a) - .012, a), (x + .005, front(x, a) - .055, a), (x - .005, front(x, a) - .055, a)] for a in z], smooth=10)
for z0, hw in ((1.000, .555), (.889, .565)):                                   # 两组横条
    patch('body', 'chrome', on_front, [(-hw, z0 + .020), (hw, z0 + .020), (hw + .012, z0), (hw - .008, z0 - .020), (-hw + .008, z0 - .020), (-hw - .012, z0)],
          [[(-hw + .07, z0 + .006), (-.12, z0 + .006), (-.12, z0 - .007), (-hw + .07, z0 - .007)], [(.12, z0 + .006), (hw - .07, z0 + .006), (hw - .07, z0 - .007), (.12, z0 - .007)]],
          h=.06, r=.006, lift=.004, deep=.04, bevel=.005)
patch('body', 'black', on_front, up([(-.045, .985), (.045, .985), (.078, .915), (.045, .845), (-.045, .845), (-.078, .915)]), h=.05, r=.010, lift=.016, deep=.06)
patch('body', 'chrome', on_front, up([(-.038, .973), (.038, .973), (.065, .915), (.038, .857), (-.038, .857), (-.065, .915)]),
      [up([(-.026, .952), (.026, .952), (.043, .915), (.026, .878), (-.026, .878), (-.043, .915)])], h=.05, r=.008, lift=.022, deep=.012, bevel=.003)
patch('body', 'black', on_front, grow(SLOT, .01), h=.1, r=.008, lift=-.04, deep=0)
for k in range(-6, 7): patch('body', 'black', on_front, [(k * .078 - .006, .752), (k * .078 + .006, .752), (k * .078 + .006, .704), (k * .078 - .006, .704)], h=.1, r=.001, lift=-.006, deep=.03, bevel=.002)

# 大灯
for s, m in ((1, lambda q: q), (-1, mirror)):
    t = 'turnR' if s > 0 else 'turnL'
    patch('body', 'lamp', on_front, m(HL), h=.05, r=.010, lift=-.030, deep=0)
    patch('body', 'black', on_front, m(HL), [m(up([(.572, 1.006), (.800, 1.022), (.848, 1.004), (.846, .936), (.806, .902), (.676, .902), (.648, .932)]))], h=.05, r=.010, lift=-.004, deep=.03, bevel=.003)
    patch('body', 'drl', on_front, m(up([(.545, 1.019), (.800, 1.036), (.862, 1.017), (.860, .955), (.846, .955), (.846, 1.005), (.797, 1.019), (.560, 1.004)])), h=.04, r=.004, lift=.001, deep=.012, bevel=.003)
    patch('body', t, on_front, m(up([(.660, .899), (.808, .899), (.846, .934), (.858, .930), (.814, .886), (.667, .886)])), h=.04, r=.003, lift=.000, deep=.012, bevel=.002)
    for (a, b), mt in (((.672, .752), 'low'), ((.764, .832), 'high')):
        patch('body', 'black', on_front, m(up([(a - .006, .990), (b + .006, .995), (b + .006, .918), (a + .002, .915)])), h=.05, r=.008, lift=-.016, deep=.014, bevel=.003)
        patch('body', mt, on_front, m(up([(a + .004, .980), (b - .004, .985), (b - .004, .928), (a + .010, .926)])), h=.04, r=.010, lift=-.008, deep=.008, bevel=.004)

# 保险杠
bump = lambda u, v: .052 * step(.70, .66, v) * step(.500, .535, v)
patch('body', 'trim', on_front, [(-.845, .678), (-.60, .690), (.60, .690), (.845, .678), (.880, .600), (.868, .520), (.56, .500), (-.56, .500), (-.868, .520), (-.880, .600)],
      [FOG, mirror(FOG)], h=.05, r=.014, lift=lambda u, v: .050 + 0 * u, deep=.085, bevel=.010)
for m in (lambda q: q, mirror):
    patch('body', 'black', on_front, grow(m(FOG), .01), h=.07, r=.01, lift=-.005, deep=0)
    patch('body', 'chrome', on_front, m([(.625, .645), (.775, .655), (.782, .640), (.640, .630), (.632, .596), (.800, .612), (.804, .597), (.622, .577), (.612, .592)]), h=.05, r=.004, lift=.030, deep=.03, bevel=.004)
    patch('body', 'drl', on_front, m([(.672, .624), (.768, .631), (.768, .618), (.674, .611)]), h=.05, r=.004, lift=.018, deep=.01, bevel=.002)
patch('body', 'plate', on_front, [(-.222, .667), (.222, .667), (.222, .530), (-.222, .530)], h=.12, r=.010, lift=.062, deep=.012, bevel=.004)
skid = lambda u, v: np.stack([u, front(u, .50) + .040 - .26 * v - .02 * (u / .7) ** 2, .505 - .135 * v], -1)
patch('body', 'black', skid, [(-.80, .0), (.80, .0), (.60, 1.), (-.60, 1.)], h=.10, r=.02, deep=.03, out=(0, 1, -.6))
for k in range(-4, 5):
    x = k * .125
    loft('body', 'chrome', [[(x - .008, float(front(x, .5)) + .048 - .26 * a, .505 - .135 * a - .004), (x + .008, float(front(x, .5)) + .048 - .26 * a, .505 - .135 * a - .004),
                             (x + .008, float(front(x, .5)) + .020 - .26 * a, .505 - .135 * a), (x - .008, float(front(x, .5)) + .020 - .26 * a, .505 - .135 * a)] for a in (.10, .5, .92)], smooth=10)

# ------------------------------------------------------------ 机盖和前风挡

hy = lambda x: float(front(x, 1.118)) - .010
edge = [(x, hy(x)) for x in np.linspace(-.845, .845, 23)]
patch('hood', 'paint', on_hood, [(.845, .990), (-.845, .990)] + edge, h=.06, r=.015, deep=.035, bevel=.010, out=(0, 0, 1))
patch('hood', 'black', on_hood, [(-.80, .985), (.80, .985), (.79, .930), (-.79, .930)], h=.09, r=.01, lift=-.006, deep=.02, out=(0, 0, 1))
patch('body', 'glass', shield, [(-.955, .035), (.955, .035), (.955, .985), (-.955, .985)], h=.16, r=.05, deep=.012, bevel=.004, out=(0, 1, 1))
patch('body', 'black', shield, [(-1.0, .0), (1.0, .0), (1.0, 1.02), (-1.0, 1.02)], [[(-.945, .05), (.945, .05), (.945, .965), (-.945, .965)]], h=.12, r=.03, lift=-.006, deep=.02, out=(0, 1, 1))
for s in (1, -1):                                                           # A 柱
    a = np.linspace(-.02, 1.03, 9); rings = []
    for v in a:
        p = shield(s * 1.0, v); z = p[2]
        y2 = p[1] - .062 - .03 * (1 - v); q = np.array([s * float(side(y2, z)), y2, z])
        n = np.array([s * .75, .55, .35])
        rings.append([p + np.array([-s * .012, .010, .008]), (p + q) / 2 + n * .018, q + np.array([s * .001, .018, 0]), q + np.array([-s * .010, -.020, 0]), p + np.array([-s * .05, -.05, -.02])])
    loft('body', 'paint', rings, smooth=50)
    box('hood', 'black', (s * .30, .965, 1.217), (.44, .016, .010), .004, rotz(s * .10))   # 雨刮

# ------------------------------------------------------------ 侧面

def arch(c, k=1.0, top=.0, lo=.36):
    """轮拱：五边形，和真车一样有棱角"""
    q = [(.500, lo), (.492, .52), (.400, .765), (.255, .892), (-.255, .892), (-.400, .765), (-.492, .52), (-.500, lo)]
    return [(c + y * k, (z - R) * k + R + top if z > lo else z) for y, z in q]


BELT = 1.178
for s in (1, -1):
    P = on_side(s)
    low = lambda u, v: .016 * step(.70, .62, v) * step(.44, .50, v) + 0 * u     # 门下沿那道凸台
    af, ar = arch(AX), arch(-AX)
    sd = 'r' if s > 0 else 'l'
    # 前翼子板
    patch('body', 'paint', P, [(.965, 1.156), (1.30, 1.150), (1.70, 1.132), (2.02, 1.103), (2.115, 1.085), (2.15, .70), (2.05, .60)] + [p for p in af if p[1] > .55] + [(.945, .50), (.945, 1.0)],
          h=.055, r=.010, deep=.05, lift=low)
    # 车门。门框和窗框是一体的
    FD = [(.925, .500), (.925, 1.150), (.880, 1.196), (.300, 1.768), (-.085, 1.788), (-.085, .500)]
    FW = [(.770, 1.206), (.315, 1.682), (-.045, 1.706), (-.045, 1.206)]
    RD = [(-.100, .500), (-.100, 1.788), (-.780, 1.782), (-1.040, 1.500), (-1.075, 1.150), (-1.040, .905), (-.930, .790), (-.905, .500)]
    RW = [(-.140, 1.206), (-.140, 1.706), (-.735, 1.698), (-.965, 1.410), (-.905, 1.206)]
    for name, D, G in (('doorF', FD, FW), ('doorR', RD, RW)):
        part = name + sd.upper()
        patch(part, 'paint', P, D, [G], h=.06, r=.018, deep=.055, lift=low)
        patch(part, 'black', P, grow(G, .004), [grow(G, -.022)], h=.07, r=.02, lift=-.004, deep=.02, bevel=.003)
        patch(part, 'glass', P, grow(G, -.012), h=.10, r=.02, lift=-.014, deep=0)
        # 门里侧
        ins = lambda u, v, P=P, s=s: P(u, v) - np.array([s * .060, 0, 0])
        lowD = [p for p in D if p[1] < 1.17] + ([(D[3][0] + 0 if name == 'doorF' else D[0][0], 1.17)] if False else [])
        zz = [(y, min(z, 1.185)) for y, z in D if z < 1.3]
        patch(part, 'inside', ins, zz if len(zz) > 3 else D, h=.12, r=.02, deep=0, flip=True)
        hy0 = (.030 if name == 'doorF' else -.890)
        patch(part, 'black', P, [(hy0 - .015, 1.075), (hy0 + .175, 1.075), (hy0 + .175, 1.030), (hy0 - .015, 1.030)], h=.07, r=.015, lift=-.006 + 0, deep=.004, bevel=.002)
        patch(part, 'chrome' if False else 'paint', P, [(hy0, 1.066), (hy0 + .160, 1.066), (hy0 + .160, 1.043), (hy0, 1.043)], h=.06, r=.010, lift=.030, deep=.026, bevel=.007)
    # 后侧围，带三角窗
    QW = [(-1.255, 1.688), (-1.835, 1.676), (-1.950, 1.330), (-1.560, 1.330)]
    tl = lambda f, z: ((1 - f) * wr(.737, z)[0] + f * ws(-2.115, z)[0], z)              # 尾灯里的位置：0 靠尾门，1 靠侧面
    TL = [tl(0, 1.165), tl(1, 1.150), tl(1, .800), tl(0, .800)]
    Q = [ws(-1.055, 1.530), ws(-.800, 1.788), ws(-1.40, 1.790), ws(-2.0, 1.778), wr(.668, 1.772), wr(.668, 1.735), wr(.728, 1.150), wr(.728, .640), ws(-2.10, .640), ws(-2.03, .60)]
    Q += [ws(*p) for p in sorted([p for p in ar if p[1] > .55], key=lambda p: p[0])] + [ws(-.945, .800), ws(-1.055, .905), ws(-1.090, 1.150)]
    patch('body', 'paint', wrap(s), Q, [[ws(*p) for p in QW], TL], h=.06, r=.012, deep=.05)
    patch('body', 'black', P, grow(QW, .004), [grow(QW, -.022)], h=.07, r=.02, lift=-.004, deep=.02, bevel=.003)
    patch('body', 'glass', P, grow(QW, -.012), h=.10, r=.02, lift=-.014, deep=0)
    # 门槛和踏板
    patch('body', 'black', P, [(.945, .490), (-.930, .490), (-.930, .385), (.945, .385)], h=.12, r=.01, lift=-.012, deep=.05)
    box('body', 'black', (s * .935, 0, .395), (.150, 1.66, .040), .014)
    box('body', 'chrome', (s * .948, 0, .4165), (.090, 1.46, .006), .002)
    # 轮眉：抬高的一圈，带螺钉
    for c in (AX, -AX):
        o, i = arch(c, 1.0, 0, .50), arch(c, 1.0, 0, .50)
        out_ = [(c + (y - c) * 1.205, z if z < .53 else (z - R) * 1.165 + R) for y, z in o]
        ring = out_ + [(c + (y - c) * .985, z if z < .53 else (z - R) * .985 + R) for y, z in i][::-1]
        patch('body', 'paint', P, ring, h=.05, r=.012, lift=lambda u, v, c=c: .046 + 0 * u, deep=.075, bevel=.012)
        for y, z in ((.525, .640), (.445, .830), (.300, .958), (-.300, .958), (-.445, .830), (-.525, .640)):
            q = P(c + y, z); n = np.array([s, 0, 0.])
            spin('body', 'black', [(s * .043, .012), (s * .051, .012), (s * .054, .007), (s * .054, .001)], 8, q)
        # 轮拱内衬
        a = np.linspace(-.12, math.pi + .12, 15)
        loft('body', 'black', [[(s * x, c + .505 * math.cos(t), R + .505 * math.sin(t)) for x in (.52, .70, .90)] for t in a], smooth=60, close=False, cap=False)
    # 后视镜
    part = 'doorF' + sd.upper()
    loft(part, 'black', [np.array([(s * 1.000, .700, 1.150), (s * 1.000, .770, 1.150), (s * 1.000, .780, 1.330), (s * 1.000, .690, 1.330)]),
                         np.array([(s * 1.040, .672, 1.135), (s * 1.040, .800, 1.140), (s * 1.040, .800, 1.350), (s * 1.040, .672, 1.352)]),
                         np.array([(s * 1.175, .680, 1.150), (s * 1.175, .770, 1.155), (s * 1.175, .770, 1.340), (s * 1.175, .680, 1.340)]),
                         np.array([(s * 1.205, .690, 1.180), (s * 1.205, .735, 1.180), (s * 1.205, .735, 1.310), (s * 1.205, .690, 1.310)])], smooth=30)
    loft(part, 'black', [np.array([(s * .880, .700, 1.175), (s * .880, .770, 1.175), (s * .880, .770, 1.215), (s * .880, .700, 1.215)]), np.array([(s * 1.020, .705, 1.170), (s * 1.020, .765, 1.170), (s * 1.020, .765, 1.205), (s * 1.020, .705, 1.205)])], smooth=20)
    patch(part, 'turnR' if s > 0 else 'turnL', lambda u, v, s=s: np.stack([s * (1.06 + u), .803 - .32 * u * u - .06 * u, v], -1), [(0, 1.262), (.115, 1.262), (.115, 1.244), (0, 1.244)], h=.05, r=.004, deep=.006, bevel=.002, out=(0, 1, 0))
    patch(part, 'glass', lambda u, v, s=s: np.stack([s * (1.05 + u), .674 + 0 * u, v], -1), [(0, 1.335), (.118, 1.325), (.118, 1.165), (0, 1.155)], h=.09, r=.02, deep=0, out=(0, -1, 0))
    # 车顶行李架
    y = np.linspace(.02, -1.94, 13)
    zr = lambda v: float(roof(.655, v)) + .052 - .038 * (abs((v + .96) / .98) ** 6)
    loft('body', 'black', [[(s * .640, v, zr(v) - .013), (s * .678, v, zr(v) - .013), (s * .678, v, zr(v) + .010), (s * .668, v, zr(v) + .018), (s * .650, v, zr(v) + .018), (s * .640, v, zr(v) + .010)] for v in y], smooth=25)
    for v in (.0, -.96, -1.92): box('body', 'black', (s * .659, v, float(roof(.655, v)) + .012), (.036, .16, .055), .01, None, .8)

# ------------------------------------------------------------ 车顶

patch('body', 'paint', on_roof, [(-.655, .235), (0, .272), (.655, .235), (.690, .10), (.690, -2.02), (.640, -2.105), (-.640, -2.105), (-.690, -2.02), (-.690, .10)],
      [[(-.47, .10), (.47, .10), (.47, -1.30), (-.47, -1.30)]], h=.08, r=.03, deep=.03, bevel=.010, out=(0, 0, 1))
patch('body', 'glass', on_roof, [(-.462, .092), (.462, .092), (.462, -1.292), (-.462, -1.292)], h=.16, r=.03, lift=-.001, deep=.01, bevel=.004, out=(0, 0, 1))
for s in (1, -1):                                                           # 车顶边沟
    y = np.linspace(.20, -2.07, 12)
    loft('body', 'black', [[(s * .688, v, float(roof(.688, v)) - .012), (s * .722, v, 1.788 - .010 * float(step(-.6, -2.2, v))), (s * .700, v, 1.755), (s * .66, v, 1.77)] for v in y], smooth=20)
loft('body', 'black', [[(x, -2.085 - z0, 1.838 - .02 * (x / .6) ** 2 - .10 * z0) for x in np.linspace(-.60, .60, 9)] for z0 in (0, .06, .115)], smooth=40, close=False, cap=False)
loft('body', 'black', [[(x, -2.085 - z0, 1.822 - .02 * (x / .6) ** 2 - .10 * z0) for x in np.linspace(-.60, .60, 9)] for z0 in (0, .06, .115)][::-1], smooth=40, close=False, cap=False)
patch('body', 'brake', lambda u, v: np.stack([u, -2.202 + .0 * u, v], -1), [(-.20, 1.822), (.20, 1.822), (.20, 1.808), (-.20, 1.808)], h=.1, r=.003, deep=.01, bevel=.002, out=(0, -1, 0))

# ------------------------------------------------------------ 车尾，尾门铰链在右边

TG = [(-.715, .640), (.715, .640), (.715, 1.150), (.655, 1.735), (.60, 1.782), (-.60, 1.782), (-.655, 1.735), (-.715, 1.150)]
TW = [(-.575, 1.262), (.575, 1.262), (.525, 1.690), (-.525, 1.690)]
patch('tail', 'paint', on_rear, TG, [TW], h=.07, r=.03, deep=.05)
patch('tail', 'black', on_rear, grow(TW, .006), [grow(TW, -.024)], h=.09, r=.03, lift=-.004, deep=.02, bevel=.003)
patch('tail', 'glass', on_rear, grow(TW, -.012), h=.14, r=.03, lift=-.012, deep=0)
patch('tail', 'inside', lambda u, v: on_rear(u, v) + np.array([0, .06, 0]), [(-.70, .66), (.70, .66), (.70, 1.20), (-.70, 1.20)], h=.2, r=.03, deep=0, flip=True)
c0 = np.array([0, -2.300, .955])                                             # 备胎和罩
sq = lambda r, y, k=2.9, n=40: [(c0[0] + r * math.copysign(abs(math.cos(a)) ** (2 / k), math.cos(a)), y, c0[2] + r * math.copysign(abs(math.sin(a)) ** (2 / k), math.sin(a))) for a in np.arange(n) * 2 * math.pi / n]
loft('tail', 'black', [sq(.355, -2.270), sq(.372, -2.300), sq(.374, -2.435), sq(.362, -2.468), sq(.330, -2.482)], smooth=40)
loft('tail', 'paint', [sq(.318, -2.470), sq(.316, -2.492), sq(.300, -2.503), sq(.215, -2.506)], smooth=30)
loft('tail', 'black', [sq(.205, -2.500), sq(.200, -2.512), sq(.10, -2.514)], smooth=30)
box('tail', 'chrome', (0, -2.516, .955), (.24, .008, .030), .003)
box('tail', 'black', (-.610, -2.300, 1.090), (.10, .045, .17), .012)
for z in (.80, 1.15): box('tail', 'black', (.735, -2.262, z), (.075, .045, .060), .012)
for s, m in ((1, lambda q: q), (-1, mirror)):
    t = 'turnR' if s > 0 else 'turnL'
    L = wrap(s); tl = lambda f, z: ((1 - f) * wr(.737, z)[0] + f * ws(-2.115, z)[0], z)
    q = lambda f0, f1, z0, z1: [tl(f0, z1), tl(f1, z1 - .008 * (f1 - f0)), tl(f1, z0), tl(f0, z0)]
    patch('body', 'black', L, [tl(-.03, 1.170), tl(1.03, 1.155), tl(1.03, .795), tl(-.03, .795)], h=.05, r=.012, lift=-.012, deep=0)
    patch('body', 'tail', L, [tl(.02, 1.156), tl(.98, 1.142), tl(.98, 1.112), tl(.15, 1.124), tl(.15, .842), tl(.98, .840), tl(.98, .810), tl(.02, .810)], h=.04, r=.006, lift=.012, deep=.024, bevel=.004)
    patch('body', 'brake', L, q(.19, .96, 1.016, 1.108), h=.04, r=.008, lift=.008, deep=.020, bevel=.004)
    patch('body', t, L, q(.19, .96, .936, 1.004), h=.04, r=.008, lift=.008, deep=.020, bevel=.004)
    patch('body', 'back', L, q(.19, .96, .856, .924), h=.04, r=.008, lift=.008, deep=.020, bevel=.004)
patch('body', 'black', on_rear, [(-.905, .632), (.905, .632), (.890, .455), (.60, .420), (-.60, .420), (-.890, .455)], h=.07, r=.02, lift=.060, deep=.10, bevel=.012)
patch('body', 'trim', on_rear, [(-.56, .585), (.56, .585), (.50, .468), (-.50, .468)], h=.10, r=.02, lift=.070, deep=.02, bevel=.006)
for s in (1, -1): patch('body', 'tail', on_rear, [(s * .66, .560), (s * .82, .565), (s * .82, .545), (s * .66, .540)][::s], h=.06, r=.004, lift=.066, deep=.01, bevel=.002)
patch('body', 'plate', on_rear, [(-.222, .600) if False else (-.222, .595), (.222, .595), (.222, .470), (-.222, .470)], h=.12, r=.010, lift=.078, deep=.012, bevel=.004)

cabin()
under(AX, R)

# ------------------------------------------------------------ 环境遮蔽：每个顶点朝外射线，看有多少被挡住

names = sorted({k[0] for k in buckets})
PIVOT = {'doorFL': (-.915, .925, 1.0), 'doorFR': (.915, .925, 1.0), 'doorRL': (-.915, -.100, 1.0), 'doorRR': (.915, -.100, 1.0), 'hood': (0, .96, 1.20), 'tail': (.735, -2.255, 1.0), 'steer': (-.40, .60, 1.06)}
wheels = [(s * TRACK, c) for c in (AX, -AX) for s in (-1, 1)]
V, F, k = [], [], 0
for (part, mat), b in buckets.items():
    if mat == 'glass' or part == 'chassis': continue
    v = np.concatenate(b[0]); f = np.concatenate(b[2])
    if part == 'steer': v = v + np.array(PIVOT['steer'])
    if part == 'wheel':
        for x, y in wheels:
            q = v * np.array([1 if x > 0 else -1, 1, 1]) + np.array([x, y, R]); V.append(q); F.append(f + k); k += len(q)
        continue
    V.append(v); F.append(f + k); k += len(v)
V = np.concatenate(V); F = np.concatenate(F)
tree = BVHTree.FromPolygons([tuple(p) for p in V], [tuple(int(i) for i in f) for f in F])
rng = np.random.default_rng(4); N = 40
i = np.arange(N) + .5; ph = np.arccos(1 - 2 * i / N); th = math.pi * (1 + 5 ** .5) * i
SPH = np.stack([np.cos(th) * np.sin(ph), np.sin(th) * np.sin(ph), np.cos(ph)], -1)


def shade(v, n, reach=.9):
    if not (np.isfinite(v).all() and np.isfinite(n).all()): raise SystemExit('顶点里有无效数字')      # 射线碰到无效数字会死循环
    o = np.zeros(len(v))
    cos = n @ SPH.T; rays = [Vector(d) for d in SPH]; dz = SPH[:, 2]
    cache = {}
    for i, key in enumerate(map(tuple, np.round(np.concatenate([v * 1e3, n * 10], 1)).astype(int))):
        if key in cache: o[i] = cache[key]; continue
        p = Vector(v[i] + n[i] * .006); got = tot = 0.
        for k in np.nonzero(cos[i] > .08)[0]:
            c = cos[i, k]; tot += c
            if dz[k] < 0 and p.z / -dz[k] < reach: got += c * .45; continue      # 地面
            h = tree.ray_cast(p, rays[k], reach)
            if h[0] is not None: got += c * (1 - h[3] / reach * .8)
        o[i] = cache[key] = 1 - got / max(tot, 1e-6)
    return o


GLOW = []          # 灯的位置：哪盏、x y z、朝前 -1 朝后 1、光晕宽高
for k, x, y, z, d, w, h in (('drl', .74, 1.060, -2.20, -1, .20, .09), ('low', .712, .991, -2.24, -1, .34, .34), ('high', .80, .993, -2.17, -1, .40, .40), ('turn', .76, .919, -2.20, -1, .30, .22), ('turn', 1.13, 1.253, -.79, -1, .13, .08),
                         ('tail', .82, .98, 2.28, 1, .22, .30), ('brake', .836, 1.06, 2.28, 1, .36, .30), ('turn', .838, .968, 2.28, 1, .32, .26), ('back', .838, .893, 2.28, 1, .30, .24)):
    for s in (-1, 1): GLOW.append([k + ('L' if s < 0 else 'R') if k == 'turn' else k, x * s, y, z, d, w, h])
GLOW.append(['brake', 0, 1.815, 2.22, 1, .42, .10])
MESH = []
for part in names:
    for mat in MATS:
        b = buckets.get((part, mat))
        if not b: continue
        v, n, f = np.concatenate(b[0]), np.concatenate(b[1]), np.concatenate(b[2]); n = n / np.maximum(np.linalg.norm(n, axis=1, keepdims=True), 1e-9)
        if part == 'wheel': ao = np.clip((np.linalg.norm(v[:, 1:], axis=1) - .03) / .3, .35, 1) * np.clip(.55 + v[:, 0] * 3.6, .28, 1)
        elif part == 'chassis': ao = np.ones(len(v))
        elif part == 'steer': ao = np.full(len(v), .5)
        else: ao = shade(v, n)
        if part in PIVOT and part != 'steer': v = v - np.array(PIVOT[part])
        MESH.append((part, mat, np.stack([v[:, 0], v[:, 2], -v[:, 1]], -1), np.stack([n[:, 0], n[:, 2], -n[:, 1]], -1), ao, None, f))
pack.write(sys.argv[sys.argv.index('--') + 1], MESH, {'pivot': {k: [p[0], p[2], -p[1]] for k, p in PIVOT.items()}, 'axle': [-AX, AX], 'track': TRACK, 'radius': R, 'size': [1.96, 1.90, 4.985], 'glow': GLOW})
