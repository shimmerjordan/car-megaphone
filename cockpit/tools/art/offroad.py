"""越野：铸铝表圈、六角螺栓、刻了等高线的面板，中间窗口外面是黄昏的戈壁。"""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from kit import *

# ---------------- 外景：天空、远山、雅丹
W, H = 900, 560
s = start(W, H, 96, strength=1.0, view=1)
nt = s.world.node_tree; bg = next(n for n in nt.nodes if n.type == 'BACKGROUND')
eye((0, -14, 2.6), (0, 40, 5.4), 46)
n = 420; Y, X = np.mgrid[0:n, 0:n]; x = X / (n - 1) * 2 - 1; y = Y / (n - 1)
base = noise(n, n, 5, 3, 6) ; rid = noise(n, n, 4, 9, 6, .5, True); mesa = noise(n, n, 6, 21, 4)
hgt = base * 1.2 + smooth(.30, .55, y) * (smooth(.52, .60, mesa) * 7.5 + smooth(.62, .66, mesa) * 4.) * (.35 + .65 * smooth(.05, .35, np.abs(x))) + smooth(.62, 1., y) * rid ** 2 * 26 * (.55 + .45 * np.abs(x))
strat = .5 + .5 * np.sin(hgt * 5.2 + base * 9)
c1, c2, c3 = (np.array(lin(k)) for k in ('#b5713f', '#7c4429', '#d9a066'))
col = c1 * (1 - strat[..., None]) + c2 * strat[..., None]; flat = smooth(.8, 2.2, hgt)[..., None]; col = c3 * (1 - flat) + col * flat
terrain(hgt, -75, 75, -6, 150, vcol('land', .95, .55, 1.6), colors=col)
sun(-62, 9, 5.2, '#ffb06a', 1.2); bg.inputs[0].default_value = (*lin('#6d7fa6'), 1); bg.inputs[1].default_value = .55
s.view_layers[0].use_pass_z = True
a = shoot('out', True)
# 天空和雾用公式画，和地形叠在一起
yy, xx = np.mgrid[0:H, 0:W]; v = yy / H; u = xx / W - .5; hor = .60
sky = np.zeros((H, W, 3)); stops = [(0, '#1d2b4a'), (.28, '#4a5278'), (.44, '#a76a72'), (.54, '#f0a05c'), (.62, '#ffd49a')]
for i in range(3): sky[..., i] = np.interp(v, [q for q, _ in stops], [lin(k)[i] for _, k in stops])
sky += np.exp(-((u + .30) ** 2 * 14 + (v - .565) ** 2 * 60))[..., None] * np.array([1.5, .75, .28])
cl = noise(H, W, 5, 5, 6); cl2 = noise(H, W * 4, 6, 8, 5)[:, :W]; band = smooth(.55, .75, cl * .6 + cl2 * .4) * smooth(.52, .30, v) * smooth(.02, .16, v)
sky = sky * (1 - band[..., None] * .55) + np.array([1.0, .52, .36]) * band[..., None] * (.25 + .7 * smooth(.1, .5, v))[..., None]
haze = smooth(.40, .62, v) * smooth(.80, .60, v); land = a[..., :3] * (1 - haze[..., None] * .55) + np.array([1., .60, .34]) * a[..., 3:4] * haze[..., None] * .42
img = np.concatenate([land + sky * (1 - a[..., 3:4]), np.ones((H, W, 1))], -1)
finish(img, 'scene.webp', 1.05, .25, 20, .9, .25, .006, 1.06, 1.04, quality=86)

# ---------------- 面板和表圈
s = start(1920, 720, 160, '#0c1016', 1.0, '#8d9bb0')
cast = mat('cast', '#767c84', 1, .42, .22, 22, wear=.55, wearc='#dfe5ea', vary=.18); dark = mat('dark', '#2a2f35', .85, .46, .14, 26, wear=.45, wearc='#8a929b', vary=.15); face = mat('face', '#0a0e11', .2, .55, .05, 40)
steel = mat('steel', '#a9afb6', 1, .28, .08, 30, wear=.4); blackm = mat('blackm', '#0d1013', .3, .5, .1, 30); glass = mat('lens', '#040607', 0, .12, coat=1); brass = mat('bolt', '#8b8f94', 1, .32, .1, 40, wear=.6)
# 等高线底板
pan = mat('panel', '#14191d', .55, .5); nt = pan.node_tree; b = next(q for q in nt.nodes if q.type == 'BSDF_PRINCIPLED'); N, L = nt.nodes.new, nt.links.new
tc = N('ShaderNodeTexCoord'); ns = N('ShaderNodeTexNoise'); ns.inputs['Scale'].default_value = .42; ns.inputs['Detail'].default_value = 2.2; L(tc.outputs['Object'], ns.inputs['Vector']); fac = next(o for o in ns.outputs if o.name in ('Fac', 'Factor', 'Height'))
m1 = N('ShaderNodeMath'); m1.operation = 'MULTIPLY'; m1.inputs[1].default_value = 15; L(fac, m1.inputs[0]); m2 = N('ShaderNodeMath'); m2.operation = 'PINGPONG'; m2.inputs[1].default_value = .5; L(m1.outputs[0], m2.inputs[0])
rp = N('ShaderNodeValToRGB'); rp.color_ramp.elements[0].position = .0; rp.color_ramp.elements[1].position = .07; rp.color_ramp.elements[0].color = (*lin('#2b3533'), 1); rp.color_ramp.elements[1].color = (*lin('#12171b'), 1); L(m2.outputs[0], rp.inputs[0]); L(rp.outputs[0], b.inputs['Base Color'])
bp = N('ShaderNodeBump'); bp.inputs['Strength'].default_value = .35; bp.inputs['Distance'].default_value = .02; L(m2.outputs[0], bp.inputs['Height']); L(bp.outputs[0], b.inputs['Normal'])
WIN = [(700, 122), (1214, 122), (1312, 214), (1312, 470), (1232, 572), (682, 572), (602, 470), (602, 214)]
BOT = [(270, 640), (330, 584), (640, 584), (668, 592), (1246, 592), (1274, 584), (1584, 584), (1644, 640), (1644, 700), (270, 700)]
SLOTS = [rounded([(560, 50), (1210, 50), (1186, 104), (584, 104)], 10), rounded([(402, 112), (498, 112), (498, 144), (402, 144)], 8), rounded([(190, 552), (244, 552), (244, 584), (190, 584)], 8), circle(1348, 128, 32, 64), circle(1744, 268, 24, 64), circle(1701, 521, 29, 64),
         rounded([(300, 636), (342, 596), (632, 596), (632, 636)], 8), rounded([(676, 602), (1238, 602), (1238, 638), (676, 638)], 8), rounded([(1282, 596), (1572, 596), (1614, 636), (1282, 636)], 8)]
plate([(0, 0), (1920, 0), (1920, 720), (0, 720)], -30, 0, pan, 1, [rounded(WIN, 14), circle(CL, CY, 187, 160), circle(CR, CY, 187, 160)] + SLOTS)
# 中间窗口的框，两层
grow = lambda q, d: [(957 + (x - 957) * (1 + d / 357), 347 + (y - 347) * (1 + d / 225)) for x, y in q]
plate(rounded(grow(WIN, 26), 18), 0, 16, dark, 5, [rounded(WIN, 14)]); plate(rounded(grow(WIN, 10), 15), 12, 24, cast, 4, [rounded(grow(WIN, -1), 14)])
for x, y in ((1330, 196), (584, 196), (1330, 488), (584, 488)): bolt(x, y, 16, 8, brass, blackm, dark)
# 两个大表
for cx in (CL, CR):
    for k in range(4):
        a = 45 + 90 * k; q = circle(cx, CY, 238, 16, a - 9.5, a + 9.5) + circle(cx, CY, 190, 16, a - 14, a + 14)[::-1]; plate(rounded(q, 9), 0, 30, cast, 6)
        ra = math.radians(a); bolt(cx + 221 * math.cos(ra), CY + 221 * math.sin(ra), 30, 11, brass, blackm, steel)
    revolve([(228, 0), (228, 12), (224, 20), (217, 24), (214, 34), (208, 40), (200, 40), (194, 34), (190, 20), (187, 6), (186, -14)], cx, CY, cast, 200)
    revolve([(189, 14), (187, 17), (184, 14), (183, -14)], cx, CY, steel, 200); plate(circle(cx, CY, 186, 128), -24, -12, face, .5)
    revolve([(126, -13), (125, -4), (121, 1), (116, 1), (113, -4), (112, -13)], cx, CY, steel, 160); plate(circle(cx, CY, 113, 96), -14, -9, blackm, .5)
# 上面的灯槽：原厂图标正好落在里面
plate(rounded([(474, 20), (1446, 20), (1392, 112), (520, 112)], 12), 0, 18, dark, 5, [rounded([(560, 50), (1210, 50), (1186, 104), (584, 104)], 10)])
plate(rounded([(556, 46), (1214, 46), (1190, 108), (580, 108)], 10), -8, 4, glass, 1)
for q in ([(396, 106), (504, 106), (504, 150), (396, 150)], [(184, 546), (250, 546), (250, 590), (184, 590)]): plate(rounded(q, 12), 0, 10, dark, 3, [rounded([(x + (6 if x < sum(p[0] for p in q) / 4 else -6), y + (6 if y < sum(p[1] for p in q) / 4 else -6)) for x, y in q], 8)]); plate(rounded(q, 12), -4, 3, glass, 1)
for x, y, r in ((1348, 128, 34), (1744, 268, 26), (1701, 521, 31)): revolve([(r + 7, 0), (r + 6, 8), (r + 2, 10), (r - 1, 6), (r - 2, -4)], x, y, dark, 72); plate(circle(x, y, r, 48), -8, -3, blackm, .5)
# 下面的三联显示槽
plate(rounded(BOT, 10), 0, 16, dark, 5, [rounded(q, 8) for q in ([(300, 636), (342, 596), (632, 596), (632, 636)], [(676, 602), (1238, 602), (1238, 638), (676, 638)], [(1282, 596), (1572, 596), (1614, 636), (1282, 636)])]); plate(rounded([(290, 590), (1630, 590), (1630, 700), (290, 700)], 4), -6, 3, glass, 1)
for x in (654, 1260): bolt(x, 618, 16, 7, brass, blackm)
area(300, -500, 900, 900, 900, '#ffe2c0', (700, 300, 0)); area(1900, 200, 700, 500, 260, '#9fc4ff', (1300, 400, 0)); area(960, 1200, 600, 1400, 150, '#ffb070', (960, 500, 0), 200)
a = shoot('frame', True); finish(a, 'frame.webp', 1.15, .15, 12, .9, .0, .004, .95, 1.08, quality=90)

# ---------------- 路边的石头和骆驼刺
def rock(seed, sq, r): return lambda: (lump(vm(), r, (0, 0, r * sq[2] * .55), sq, .42, 1.3, seed, 5, None, True), lump(vm(), r * .34, (r * .8, -.2, .1), (1, 1, .8), .4, 1.8, seed + 5))
def vm(): return mat('rock', '#a5673f', 0, .95, .8, 2.2, vary=.45)
def bush():
    g = mat('twig', '#6f6a3a', 0, .9, vary=.5); random.seed(4)
    for i in range(150):
        a, e = random.random() * 6.28, random.uniform(.25, 1.45); l = random.uniform(.45, .95); d = (math.cos(a) * math.cos(e), math.sin(a) * math.cos(e), math.sin(e)); p = [(d[0] * l * t * 100 + random.uniform(-4, 4) * t, -d[1] * l * t * 100, d[2] * l * t * 130 + random.uniform(-5, 5) * t) for t in (0, .35, .7, 1)]; rod(p, 1.5, g, 1, taper=[1, .8, .6, .3])
    lump(mat('leaf', '#7d7a45', 0, .9, .8, 9, vary=.5), .55, (0, 0, .42), (1.15, 1, .72), .5, 3.2, 3)
def spire():
    m = mat('spire', '#a4623a', 0, .95, .7, 1.4, vary=.5, stretch=(1, 1, 4.5)); [lump(m, r, (x, 0, z), (1, 1, h), .30, 1.5, i) for i, (r, x, z, h) in enumerate([(.42, 0, .75, 2.0), (.34, .32, .45, 1.5), (.30, -.36, .35, 1.4), (.55, .05, .12, .55)])]
sprites([rock(2, (1.25, 1, .72), .62), bush, spire, rock(9, (1.4, 1, .5), .5)], 256, 64, '#7a86a8', .7, '#ffb878', 4.6, -65, 22, 1.1)
