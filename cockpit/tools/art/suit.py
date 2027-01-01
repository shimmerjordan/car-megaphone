"""机甲舱的座舱：左右两个操纵台带握把，中间仪表罩，头顶设备箱。外面透明（全景屏由着色器画）。同一个场景换灯渲染四遍：外面的晚霞、屏幕的薄荷光、红色警报、推进器的闪光，后三样存成 light.webp 的红绿蓝。
用法：blender -b --factory-startup -P tools/art/suit.py -- <输出目录> [draft] [one]"""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from kit import *
from room import *
from mathutils import Matrix

FO, HY = 912., 290.
def W(x, y, d): return ((x - 960) * d / FO, d, (HY - y) * d / FO)
s = start(1920, 720, 170, '#0a0d14', .30, '#1c2234', view=1); random.seed(5); c = s.camera; c.data.type = 'PERSP'; c.data.sensor_fit = 'HORIZONTAL'; c.data.sensor_width = 36; c.data.lens = 36 * FO / 1920; c.data.shift_y = (HY - 360) / 1920; c.location = (0, 0, 0); c.rotation_euler = (math.pi / 2, 0, 0); c.data.clip_start = .02; c.data.clip_end = 60
arm = mat('arm', '#6d747c', .15, .42, .05, 24, wear=.55, wearc='#d6dce2', vary=.12, coat=.25); dark = mat('dark', '#1f2329', .25, .46, .035, 60, wear=.45, wearc='#7b838c', vary=.2); rub = mat('rub', '#0c0d0f', 0, .62, .25, 60, vary=.2); met = mat('met', '#8f959c', 1, .30, .06, 20, wear=.4, wearc='#ffffff', vary=.2); yel = mat('yel', '#c98a12', .1, .45, .06, 18, wear=.5, wearc='#f4d9a0', vary=.15); red = mat('red', '#8e1510', .05, .38, coat=.5); blk = mat('blk', '#050607', .1, .35, coat=.6); blu = mat('blu', '#24477c', .1, .40, .05, 20, wear=.5, wearc='#a9bcd8', vary=.12)
scr, amb, dot = glow('scr', '#8dffd8', 0.), glow('amb', '#ffb648', 0.), glow('dot', '#ff4030', 0.)


def group(f, loc, rot=(0, 0, 0), flip=False):
    """f 里在自己的坐标里摆好，再整个放到位；flip 左右镜像"""
    old = set(bpy.data.objects); f(); e = bpy.data.objects.new('g', None); s.collection.objects.link(e); m = Matrix.Translation(loc) @ Matrix.Rotation(rot[2], 4, 'Z') @ Matrix.Rotation(rot[0], 4, 'X') @ Matrix.Rotation(rot[1], 4, 'Y'); m = m if not flip else Matrix.Scale(-1, 4, (1, 0, 0)) @ m
    bpy.context.view_layer.update()
    for o in set(bpy.data.objects) - old - {e}: o.matrix_world = m @ o.matrix_world
def wedge(prof, x0, x1, m, bev=.006, seg=3):
    """侧面轮廓 (y, z) 沿 x 拉成一块，棱边倒圆"""
    bm = bmesh.new(); a = [bm.verts.new((x0, y, z)) for y, z in prof]; b = [bm.verts.new((x1, y, z)) for y, z in prof]; n = len(prof); bm.faces.new(a); bm.faces.new(b[::-1]); [bm.faces.new((a[i], b[i], b[(i + 1) % n], a[(i + 1) % n])) for i in range(n)]
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces); bmesh.ops.bevel(bm, geom=bm.edges[:], offset=bev, segments=seg, affect='EDGES', profile=.6, clamp_overlap=True); return link(bm, 'wedge', m, True, auto=35)
def cap(x, y, z, r, h, m, n=24): return lathe(x, y, [(0, z + h), (r * .82, z + h), (r, z + h * .75), (r, z)], m, n)
def screw(x, y, z, r=.0035): cap(x, y, z, r, .0015, met, 16)


def grip():
    """握把：橡胶波纹套、杆、带指槽的把手、拇指键、扳机"""
    lathe(0, 0, [(.034, 0), (.036, .006), (.028, .010), (.032, .016), (.025, .021), (.028, .027), (.021, .032), (.024, .038), (.016, .043), (.013, .06)], rub, 40); bm = bmesh.new(); rows = []; n, k = 32, 40
    for j in range(k + 1):
        t = j / k; z = .052 + .112 * t; rx = .0175 + .0035 * math.sin(t * 3.0) + .0008 * math.cos(t * 30) * (1 if .12 < t < .72 else 0) + .008 * max(0, t - .80) * 5 * .5; ry = rx * (1.28 + .22 * t); off = -.012 * t + .012 * math.sin(t * 2.4)
        if t > .93: q = (t - .93) / .07; rx *= math.sqrt(max(.02, 1 - q * q * .9)); ry *= math.sqrt(max(.02, 1 - q * q * .9))
        rows.append([bm.verts.new((rx * math.cos(2 * math.pi * i / n), off + ry * math.sin(2 * math.pi * i / n), z)) for i in range(n)])
    for j in range(k): [bm.faces.new((rows[j][i], rows[j][(i + 1) % n], rows[j + 1][(i + 1) % n], rows[j + 1][i])) for i in range(n)]
    bm.faces.new(rows[-1]); bm.faces.new(rows[0][::-1]); bmesh.ops.recalc_face_normals(bm, faces=bm.faces); link(bm, 'grip', dark, auto=60)
    box(-.012, .012, -.040, -.022, .128, .160, arm, .004); [stud(p, r, m) for p, r, m in (((-.006, -.042, .152), .0042, red), ((.006, -.042, .152), .0042, amb), ((0, -.043, .139), .0052, blk))]; tube([(0, .030, .150), (0, .044, .140), (0, .040, .122)], .0045, red, 5, sm=True); lathe(0, 0, [(.0215, .050), (.0255, .052), (.0255, .060), (.0215, .062)], met, 32); box(-.0135, .0135, .012, .0315, .078, .150, arm, .006)


def pod():
    """操纵台，朝里的一面是 +x"""
    wedge([(-.42, -.10), (.10, -.10), (.150, -.055), (.150, -.012), (.115, .006), (-.42, .020)], -.098, .098, arm, .012, 4); wedge([(-.42, -.105), (.09, -.105), (.13, -.065), (.13, -.050), (-.42, -.050)], -.110, .110, dark, .008); wedge([(-.40, .016), (.072, .003), (.072, .011), (-.40, .026)], -.066, .066, rub, .004)
    for sg in (-1, 1): wedge([(-.40, -.012), (.12, -.024), (.12, -.017), (-.40, -.004)], sg * .099 - .003, sg * .099 + .003, yel, .0015); [box(sg * .099 - .004, sg * .099 + .004, y, y + .009, -.086, -.060, blk, .002) for y in np.arange(-.10, .05, .017)]; [screw(sg * .082, y, .0165 - (y + .40) * .0247) for y in (-.05, .02, .09)]
    # 前头斜着的小屏
    wedge([(.070, .004), (.128, -.004), (.128, .030), (.104, .064), (.092, .064)], -.070, .070, dark, .006); m = Matrix; a = math.atan2(.060, .022)
    f = bpy.data.objects
    old = set(f); box(-.058, .058, -.0265, .0265, 0, .002, blk, .001); box(-.053, .053, -.0225, .0225, .0018, .0026, scr, 0); bpy.context.view_layer.update()
    for o in set(f) - old: o.matrix_world = Matrix.Translation((0, .0785, .0355)) @ Matrix.Rotation(a, 4, 'X') @ o.matrix_world
    # 一排按键、旋钮、拨杆
    for i in range(5): x = -.050 + i * .025; box(x - .009, x + .009, -.012, .002, .006, .0135, blk, .002); box(x - .006, x + .006, -.009, -.001, .0133, .0141, amb if i in (1, 4) else scr if i != 3 else dot, 0)
    for x, m_ in ((-.046, met), (.046, met)): lathe(x, .038, [(.0, .024), (.0085, .024), (.0095, .021), (.0095, .012), (.013, .010), (.013, .006)], m_, 28)
    [(tube([(x, .040, .008), (x, .043, .022)], .0022, met, 4), stud((x, .0435, .0235), .0034, red if x > 0 else met)) for x in (-.016, 0, .016)]
    # 粗管和活塞臂
    tube([(-.112, -.42, -.03), (-.118, -.1, -.036), (-.104, .06, -.05), (-.085, .12, -.075)], .010, rub, 6, sm=True); tube([(-.124, -.42, -.052), (-.130, -.1, -.058), (-.112, .05, -.074), (-.09, .11, -.095)], .008, blu, 6, sm=True); [tube([(-.1175, y - .006, -.0352), (-.1177, y + .006, -.0357)], .0135, met, 6) for y in (-.2, -.08)]
    wedge([(-.42, -.075), (.02, -.080), (.05, -.095), (.02, -.110), (-.42, -.105)], -.205, -.135, blu, .008); wedge([(-.42, -.068), (.0, -.074), (.0, -.079), (-.42, -.073)], -.190, -.150, met, .002); tube([(.02, .02, -.11), (.10, .20, -.30)], .022, met, 8); tube([(.02, .02, -.11), (.055, .10, -.196)], .032, dark, 8)


for fl in (False, True):
    group(pod, (-.365, .555, -.292), (math.radians(4), 0, math.radians(-13)), fl); group(grip, (-.338, .600, -.284), (math.radians(-6), math.radians(9), math.radians(-13)), fl)
# 中间的仪表罩：一整条横屏，两边一排键
Y0 = .66; z = lambda y, d=Y0: (HY - y) * d / FO; x = lambda q, d=Y0: (q - 960) * d / FO
def console():
    wedge([(Y0, z(646)), (Y0, z(586)), (Y0 + .010, z(581)), (Y0 + .066, z(583)), (Y0 + .11, z(612)), (Y0 + .11, -.40), (Y0, -.40)], x(652), x(1268), dark, .006); wedge([(Y0 - .010, z(642)), (Y0 - .010, z(592)), (Y0 + .004, z(588)), (Y0 + .004, z(646))], x(684), x(1236), arm, .005); box(x(696), x(1224), Y0 - .0125, Y0 - .004, z(638), z(595), blk, .004)
    for sg in (-1, 1):
        for i in range(3): q = 960 + sg * (290 - 0); box(x(q) - .010, x(q) + .010, Y0 - .004, Y0 + .004, z(609 + i * 14) - .0036, z(609 + i * 14) + .0036, amb if i == 1 else scr, .001)
        a, b = sorted((x(960 + sg * 308), x(960 + sg * 352))); wedge([(Y0 + .02, z(600)), (Y0 + .09, z(596)), (Y0 + .12, z(640)), (Y0 + .12, -.36), (Y0 + .02, -.36)], a, b, arm, .010); [screw((a + b) / 2, Y0 + y, z(599) + .0002) for y in (.03, .07)]
        box(x(960 + sg * 250) - .02, x(960 + sg * 250) + .02, Y0 + .020, Y0 + .052, z(582), z(582) + .012, arm, .004); wedge([(Y0 + .022, z(582) + .010), (Y0 + .050, z(582) + .010), (Y0 + .050, z(582) + .021), (Y0 + .030, z(582) + .021)], x(960 + sg * 250) - .014, x(960 + sg * 250) + .014, red, .002)
    for i in range(12): q = x(870 + i * 16.4); box(q - .003, q + .003, Y0 + .018, Y0 + .056, z(582) - .001, z(582) + .0022, blk, .001)
console()
# 头顶的设备箱和两根斜撑
D1 = .74; zz = lambda y: (HY - y) * D1 / FO; xx = lambda q: (q - 960) * D1 / FO
wedge([(D1, zz(-30)), (D1, zz(16)), (D1 + .03, zz(30)), (D1 + .12, zz(22)), (D1 + .12, zz(-30))], xx(700), xx(1220), dark, .008); wedge([(D1 - .012, zz(-30)), (D1 - .012, zz(4)), (D1 + .02, zz(14)), (D1 + .02, zz(-30))], xx(760), xx(1160), arm, .006)
for i in range(9): q = xx(800 + i * 40); box(q - .006, q + .006, D1 - .015, D1 - .011, zz(0), zz(-9), (scr, amb, scr, scr, dot, scr, amb, scr, scr)[i], .001)
for sg in (-1, 1):
    a = W(960 + sg * 262, 6, D1); b = W(960 + sg * 900, -70, .62); tube([a, b], .020, dark, 8); tube([W(960 + sg * 262, -6, D1 - .02), W(960 + sg * 900, -92, .60)], .010, met, 8); [tube([tuple(np.array(a) * (1 - t) + np.array(b) * t), tuple(np.array(a) * (1 - t - .02) + np.array(b) * (t + .02))], .027, arm, 8) for t in (.10, .42, .74)]
# 灯
G = {'dusk': [lamp((0, 3.2, .9), (0, .5, -.25), 5, 1.6, 150, '#ffb08a'), lamp((-2.6, 1.8, 1.5), (-.3, .6, -.25), 1.6, 1.6, 60, '#8aa8ff'), lamp((2.6, 1.8, 1.5), (.3, .6, -.25), 1.6, 1.6, 60, '#a894ff'), lamp((0, -.7, 1.0), (0, .7, -.3), 1.2, .5, 3.0, '#b9c8e8')],
     'ui': [spot((sg * .30, .52, -.17), .12, '#8dffd8') for sg in (-1, 1)] + [lamp((0, .52, -.10), (0, .9, -.3), .5, .10, .35, '#8dffd8')],
     'alarm': [lamp((sg * .55, .10, .55), (sg * .2, .7, -.3), .16, .16, 9, '#ff2a18') for sg in (-1, 1)] + [lamp((0, .9, .30), (0, .6, -.3), .5, .06, 3, '#ff2a18')],
     'thrust': [lamp((sg * .9, 1.9, -.75), (sg * .3, .5, -.15), .9, .5, 60, '#ffffff') for sg in (-1, 1)]}
E0 = {o.name: o.data.energy for q in G.values() for o in q}; em = {k: next(n for n in bpy.data.materials[k].node_tree.nodes if n.type == 'EMISSION').inputs[1] for k in ('scr', 'amb', 'dot')}; bg = next(n for n in s.world.node_tree.nodes if n.type == 'BACKGROUND'); res = {}
for k in ('dusk',) if 'one' in ARGS else ('dusk', 'ui', 'alarm', 'thrust'):
    for q, v in G.items():
        for o in v: o.data.energy = E0[o.name] if q == k else 0
    bg.inputs[1].default_value = .30 if k == 'dusk' else 0; em['scr'].default_value = .25 if k == 'dusk' else 3 if k == 'ui' else 0; em['amb'].default_value = .5 if k == 'dusk' else 3.5 if k == 'ui' else 0; em['dot'].default_value = .4 if k == 'dusk' else 8 if k == 'alarm' else 0; res[k] = shoot(k, True)
np.savez_compressed(os.path.join(OUT, 'suit.npz'), **{k: v.astype(np.float16) for k, v in res.items()}); log('存好了')
