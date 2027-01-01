"""画主题底图用的工具：在 Blender 里搭小场景，渲染成 1920×720 的图。

坐标直接用仪表的像素：px(x, y, 高度)。1 个 Blender 单位 = 100 像素，相机从正上方平着看，所以渲染出来和像素一一对应。
用法：blender -b --factory-startup -P tools/art/<主题>.py -- <输出目录> [draft]
"""
import math
import os
import random
import sys
import time

import bmesh
import bpy
import numpy as np

ARGS = sys.argv[sys.argv.index('--') + 1:] if '--' in sys.argv else ['.']
OUT, DRAFT = os.path.abspath(ARGS[0]), 'draft' in ARGS
T0 = time.time()
CL, CR, CY = 383, 1531, 356          # 左右两个大表的圆心，避开原厂指示灯
EDGE = [(126, 393), (127, 289), (143, 231), (183, 191), (240, 147), (297, 104), (360, 64), (405, 49), (474, 42), (715, 40), (1341, 41), (1446, 48), (1517, 65), (1594, 97), (1660, 138), (1714, 185),
        (1756, 226), (1781, 273), (1791, 326), (1794, 397), (1792, 480), (1775, 545), (1741, 599), (1700, 628), (1664, 641), (1292, 644), (963, 645), (567, 643), (250, 638), (210, 620), (170, 585), (142, 538), (130, 486)]


def log(m): print(f'[{time.time() - T0:5.1f}s] {m}', flush=True)


def px(x, y, z=0.): return (x / 100, -y / 100, z)


def lin(c):
    if isinstance(c, str):
        n = int(c[1:], 16); c = [(n >> 16 & 255) / 255, (n >> 8 & 255) / 255, (n & 255) / 255]
        return tuple(v / 12.92 if v <= .04045 else ((v + .055) / 1.055) ** 2.4 for v in c)
    return tuple(c)


def start(w=1920, h=720, samples=128, world='#20252b', strength=.6, top=None, view=None):
    bpy.ops.wm.read_factory_settings(use_empty=True)
    s = bpy.context.scene; s.render.engine = 'CYCLES'
    p = bpy.context.preferences.addons['cycles'].preferences
    for kind in ('OPTIX', 'CUDA'):
        try:
            p.compute_device_type = kind; p.get_devices(); on = [d for d in p.devices if d.type == kind]
            if on:
                for d in p.devices: d.use = d.type == kind
                s.cycles.device = 'GPU'; break
        except Exception: pass
    s.cycles.samples = 24 if DRAFT else samples; s.cycles.use_denoising = True; s.cycles.max_bounces = 6; s.cycles.use_adaptive_sampling = True
    s.render.resolution_x, s.render.resolution_y, s.render.resolution_percentage = w, h, 100
    s.view_settings.view_transform = 'Raw' if 'Raw' in [i.identifier for i in s.view_settings.bl_rna.properties['view_transform'].enum_items] else s.view_settings.view_transform
    c = bpy.data.cameras.new('cam'); o = bpy.data.objects.new('cam', c); s.collection.objects.link(o); s.camera = o
    if view is None: c.type = 'ORTHO'; c.ortho_scale = max(w, h) / 100; o.location = (w / 200, -h / 200, 40); c.clip_end = 200
    wd = bpy.data.worlds.new('w'); s.world = wd; wd.use_nodes = True; nt = wd.node_tree; bg = next(n for n in nt.nodes if n.type == 'BACKGROUND')
    if top is None: bg.inputs[0].default_value = (*lin(world), 1)
    else:                                                                    # 上下两种颜色的环境，金属边才有明暗
        tc = nt.nodes.new('ShaderNodeTexCoord'); sp = nt.nodes.new('ShaderNodeSeparateXYZ'); rp = nt.nodes.new('ShaderNodeValToRGB'); ma = nt.nodes.new('ShaderNodeMapRange')
        ma.inputs[1].default_value = -1; ma.inputs[2].default_value = 1
        nt.links.new(tc.outputs['Generated'], sp.inputs[0]); nt.links.new(sp.outputs[1], ma.inputs[0]); nt.links.new(ma.outputs[0], rp.inputs[0]); nt.links.new(rp.outputs[0], bg.inputs[0])
        rp.color_ramp.elements[0].color = (*lin(world), 1); rp.color_ramp.elements[1].color = (*lin(top), 1)
    bg.inputs[1].default_value = strength
    return s


# ------------------------------------------------------------ 材质

def mat(name, color='#808080', metal=0., rough=.5, bump=0., scale=8., wear=0., wearc='#c8ccd0', dirt=0., emit=None, power=1., alpha=1., coat=0., sss=0., stretch=None, spec=None, vary=0., trans=0., ior=1.45, detail=6.):
    """通用材质。bump 表面起伏，wear 棱边磨亮，dirt 缝里积灰，vary 颜色深浅变化，stretch 拉丝方向"""
    m = bpy.data.materials.get(name)
    if m: return m
    m = bpy.data.materials.new(name); m.use_nodes = True; nt = m.node_tree; b = next(n for n in nt.nodes if n.type == 'BSDF_PRINCIPLED'); I = b.inputs; N = nt.nodes.new; L = nt.links.new
    I['Base Color'].default_value = (*lin(color), 1); I['Metallic'].default_value = metal; I['Roughness'].default_value = rough
    if alpha < 1: I['Alpha'].default_value = alpha
    if coat: I['Coat Weight'].default_value = coat; I['Coat Roughness'].default_value = .06
    if sss: I['Subsurface Weight'].default_value = sss; I['Subsurface Radius'].default_value = (.12, .10, .08); I['Subsurface Scale'].default_value = .5
    if trans: I['Transmission Weight'].default_value = trans; I['IOR'].default_value = ior
    if spec is not None: I['Specular IOR Level'].default_value = spec
    if emit: I['Emission Color'].default_value = (*lin(emit), 1); I['Emission Strength'].default_value = power
    tc = N('ShaderNodeTexCoord'); mp = N('ShaderNodeMapping'); L(tc.outputs['Object'], mp.inputs[0])
    if stretch: mp.inputs['Scale'].default_value = stretch
    col = None
    if bump or vary:
        ns = N('ShaderNodeTexNoise'); ns.inputs['Scale'].default_value = scale; ns.inputs['Detail'].default_value = detail; L(mp.outputs[0], ns.inputs['Vector']); fac = next(o for o in ns.outputs if o.name in ('Fac', 'Factor', 'Height'))
        if bump: bp = N('ShaderNodeBump'); bp.inputs['Strength'].default_value = bump; bp.inputs['Distance'].default_value = .05; L(fac, bp.inputs['Height']); L(bp.outputs[0], I['Normal'])
        if vary:
            r = N('ShaderNodeValToRGB'); k = lin(color); r.color_ramp.elements[0].position = .3; r.color_ramp.elements[1].position = .72
            r.color_ramp.elements[0].color = (*[v * (1 - vary) for v in k], 1); r.color_ramp.elements[1].color = (*[min(1, v * (1 + vary * .7) + vary * .01) for v in k], 1); L(fac, r.inputs[0]); col = r.outputs[0]
    if wear or dirt:
        g = N('ShaderNodeNewGeometry'); r = N('ShaderNodeValToRGB'); L(g.outputs['Pointiness'], r.inputs[0]); r.color_ramp.elements[0].position = .505; r.color_ramp.elements[1].position = .56
        mx = N('ShaderNodeMix'); mx.data_type = 'RGBA'; cin = [i for i in mx.inputs if i.type == 'RGBA']; cout = next(o for o in mx.outputs if o.type == 'RGBA')
        ml = N('ShaderNodeMath'); ml.operation = 'MULTIPLY'; ml.inputs[1].default_value = wear; L(r.outputs[0], ml.inputs[0]); L(ml.outputs[0], mx.inputs[0])
        if col: L(col, cin[0])
        else: cin[0].default_value = (*lin(color), 1)
        cin[1].default_value = (*lin(wearc), 1); col = cout
    if col: L(col, I['Base Color'])
    return m


def glow(name, color, power=6.):
    m = bpy.data.materials.get(name)
    if m: return m
    m = bpy.data.materials.new(name); m.use_nodes = True; nt = m.node_tree; nt.nodes.clear(); e = nt.nodes.new('ShaderNodeEmission'); o = nt.nodes.new('ShaderNodeOutputMaterial'); nt.links.new(e.outputs[0], o.inputs[0])
    e.inputs[0].default_value = (*lin(color), 1); e.inputs[1].default_value = power; return m


# ------------------------------------------------------------ 形体

def link(bm, name, m, smooth=True, loc=None, rot=None, scale=None, auto=40):
    me = bpy.data.meshes.new(name); bm.to_mesh(me); bm.free(); o = bpy.data.objects.new(name, me); bpy.context.scene.collection.objects.link(o)
    if m: me.materials.append(m)
    if smooth:
        me.polygons.foreach_set('use_smooth', [True] * len(me.polygons))
        try: me.set_sharp_from_angle(angle=math.radians(auto))
        except Exception: pass
    if loc: o.location = loc
    if rot: o.rotation_euler = rot
    if scale: o.scale = scale
    return o


def rounded(poly, r=0., seg=6):
    """给多边形倒圆角。点可以带第三个数，单独指定半径"""
    out, n = [], len(poly)
    for i in range(n):
        p, a, b = (np.array(q[:2], float) for q in (poly[i], poly[i - 1], poly[(i + 1) % n])); q = poly[i][2] if len(poly[i]) > 2 else r
        la, lb = np.linalg.norm(a - p), np.linalg.norm(b - p); q = min(q, la * .49, lb * .49)
        if q < .01: out.append(tuple(p)); continue
        s, e = p + (a - p) / la * q, p + (b - p) / lb * q
        out += [tuple((1 - t) ** 2 * s + 2 * t * (1 - t) * p + t * t * e) for t in np.linspace(0, 1, seg + 1)]
    return out


def circle(cx, cy, r, n=96, a0=0., a1=360.):
    full = abs(a1 - a0) >= 360; k = n if full else n + 1
    return [(cx + r * math.cos(math.radians(a0 + (a1 - a0) * i / n)), cy + r * math.sin(math.radians(a0 + (a1 - a0) * i / n))) for i in range(k)]


def sector(cx, cy, r0, r1, a0, a1, n=48):
    """环形的一段，角度：0 向右，顺时针（和画布一样）"""
    return circle(cx, cy, r1, n, a0, a1) + circle(cx, cy, r0, n, a0, a1)[::-1]


def plate(poly, z0, z1, m, bevel=3., holes=(), seg=3, name='plate', top=None):
    """像素坐标的平板，从 z0 到 z1（单位：像素），棱边倒圆。holes 是挖掉的洞"""
    c = bpy.data.curves.new(name, 'CURVE'); c.dimensions = '2D'; c.fill_mode = 'BOTH'
    for q in [poly] + list(holes):
        sp = c.splines.new('POLY'); sp.points.add(len(q) - 1); sp.use_cyclic_u = True
        for i, p in enumerate(q): sp.points[i].co = (p[0] / 100, -p[1] / 100, 0, 1)
    b = min(bevel, (z1 - z0) / 2 - .01) / 100; c.extrude = (z1 - z0) / 200 - b; c.bevel_depth = b; c.bevel_resolution = seg; c.offset = -b
    o = bpy.data.objects.new(name, c); bpy.context.scene.collection.objects.link(o); o.location.z = (z0 + z1) / 200; c.materials.append(m)
    return o


def revolve(profile, cx, cy, m, n=160, name='ring', knurl=None, a0=0., a1=360.):
    """绕圆心转一圈。profile 是 [(半径, 高)]，单位像素。knurl=(齿数, 深) 给外圈滚花"""
    bm = bmesh.new(); full = abs(a1 - a0) >= 360; k = n if full else n + 1; rows = []
    for i in range(k):
        a = math.radians(a0 + (a1 - a0) * i / n); row = []
        for j, (r, z) in enumerate(profile):
            q = r
            if knurl and len(knurl) > 2 and j in knurl[2]: q += knurl[1] * (.5 - .5 * math.cos(a * knurl[0]))
            row.append(bm.verts.new(((cx + q * math.cos(a)) / 100, -(cy + q * math.sin(a)) / 100, z / 100)))
        rows.append(row)
    for i in range(k if full else k - 1):
        a, b = rows[i], rows[(i + 1) % k]
        for j in range(len(profile) - 1):
            try: bm.faces.new((a[j], a[j + 1], b[j + 1], b[j]))
            except ValueError: pass
    bmesh.ops.remove_doubles(bm, verts=bm.verts, dist=1e-6); bmesh.ops.recalc_face_normals(bm, faces=bm.faces); return link(bm, name, m)


def ball(x, y, z, r, m, squash=(1, 1, 1), seg=48, rot=None):
    bm = bmesh.new(); bmesh.ops.create_uvsphere(bm, u_segments=seg, v_segments=seg // 2, radius=r / 100); return link(bm, 'ball', m, loc=(x / 100, -y / 100, z / 100), scale=squash, rot=rot)


def rod(pts, r, m, res=6, cyclic=False, smooth=True, taper=None, name='rod'):
    """沿点列的圆管，点是 (x, y, z) 像素；taper 给每个点的粗细倍数"""
    c = bpy.data.curves.new(name, 'CURVE'); c.dimensions = '3D'; c.bevel_depth = r / 100; c.bevel_resolution = res; c.use_fill_caps = True; c.resolution_u = 12
    sp = c.splines.new('NURBS' if smooth and len(pts) > 2 else 'POLY'); sp.points.add(len(pts) - 1)
    for i, p in enumerate(pts): sp.points[i].co = (p[0] / 100, -p[1] / 100, (p[2] if len(p) > 2 else 0) / 100, 1); sp.points[i].radius = taper[i] if taper else 1
    sp.use_cyclic_u = cyclic
    if sp.type == 'NURBS': sp.use_endpoint_u = not cyclic; sp.order_u = min(4, len(pts))
    o = bpy.data.objects.new(name, c); bpy.context.scene.collection.objects.link(o); c.materials.append(m); return o


def bolt(x, y, z, r, m, socket=None, washer=None):
    if washer: revolve([(0, z), (r * 1.5, z), (r * 1.55, z - .6), (r * 1.55, z - 4)], x, y, washer, 48)
    revolve([(0, z + r * .45), (r * .82, z + r * .45), (r, z + r * .28), (r, z - 1)], x, y, m, 48)
    if socket: a = random.random() * 60; plate(circle(x, y, r * .52, 6, a, a + 360), z + r * .30, z + r * .455, socket, .3)


def text(s, x, y, size, m, font=None, z=2., h=1.5, align='CENTER', space=1.):
    c = bpy.data.curves.new('t', 'FONT'); c.body = s; c.size = size / 100; c.align_x = align; c.align_y = 'CENTER'; c.extrude = h / 200; c.space_character = space
    if font: c.font = bpy.data.fonts.load(font, check_existing=True)
    o = bpy.data.objects.new('t', c); bpy.context.scene.collection.objects.link(o); o.location = (x / 100, -y / 100, (z + h / 2) / 100); c.materials.append(m); return o


def area(x, y, z, size, power, color='#ffffff', to=None, sizey=None):
    l = bpy.data.lights.new('l', 'AREA'); l.energy = power; l.color = lin(color); l.size = size / 100
    if sizey: l.shape = 'RECTANGLE'; l.size_y = sizey / 100
    o = bpy.data.objects.new('l', l); bpy.context.scene.collection.objects.link(o); o.location = (x / 100, -y / 100, z / 100)
    from mathutils import Vector
    t = Vector(px(*(to or (x, y, 0)))) - o.location; o.rotation_euler = t.to_track_quat('-Z', 'Y').to_euler() if t.length > 1e-6 else (0, 0, 0); return o


def point(x, y, z, power, color='#ffffff', r=5.):
    l = bpy.data.lights.new('p', 'POINT'); l.energy = power; l.color = lin(color); l.shadow_soft_size = r / 100
    o = bpy.data.objects.new('p', l); bpy.context.scene.collection.objects.link(o); o.location = (x / 100, -y / 100, z / 100); return o


# ------------------------------------------------------------ 渲染和后期

def blur(a, s):
    """高斯模糊，直接在频域里做"""
    h, w = a.shape[:2]; p = int(min(s * 3, 200)); b = np.pad(a, ((p, p), (p, p)) + ((0, 0),) * (a.ndim - 2), 'edge'); H, W = b.shape[:2]
    g = np.exp(-2 * (math.pi * s) ** 2 * (np.fft.fftfreq(H)[:, None] ** 2 + np.fft.rfftfreq(W)[None] ** 2)); out = np.empty_like(b)
    for c in range(b.shape[2]): out[..., c] = np.fft.irfft2(np.fft.rfft2(b[..., c]) * g, (H, W))
    return out[p:p + h, p:p + w]


def shoot(tag, transparent=False):
    """渲染，返回线性颜色的数组，上面是第一行"""
    s = bpy.context.scene; s.render.film_transparent = transparent; f = os.path.join(OUT, f'_{tag}.exr'); s.render.filepath = f; s.render.image_settings.file_format = 'OPEN_EXR'; s.render.image_settings.color_depth = '16'
    s.render.image_settings.color_mode = 'RGBA'; bpy.ops.render.render(write_still=True); im = bpy.data.images.load(f); w, h = im.size; a = np.empty(w * h * 4, np.float32); im.pixels.foreach_get(a)
    bpy.data.images.remove(im); os.remove(f); log(f'渲染 {tag} {w}x{h}'); return a.reshape(h, w, 4)[::-1].copy()


def film(c, expo=1.):
    c = np.maximum(c * expo, 0); return np.clip(c * (2.51 * c + .03) / (c * (2.43 * c + .59) + .14), 0, 1)


def finish(a, name, expo=1., bloom=.0, bsize=14, bcut=.9, vignette=0., grain=0., sat=1., contrast=1., tint=None, quality=88, size=None, raw=False):
    """泛光、调色、压暗角，存成 WebP"""
    rgb, al = a[..., :3].copy(), a[..., 3:4].copy(); h, w = rgb.shape[:2]
    if bloom:
        hi = np.maximum(rgb - bcut, 0); hi = np.minimum(hi, 20); g = blur(hi, bsize * .35) * .5 + blur(hi, bsize) * .35 + blur(hi, bsize * 3.2) * .25; rgb += g * bloom
        if al.min() < 1: al = np.clip(al + (g.max(-1, keepdims=True) * bloom), 0, 1)
    c = rgb if raw else film(rgb, expo)
    if sat != 1: l = (c * [.2126, .7152, .0722]).sum(-1, keepdims=True); c = l + (c - l) * sat
    if tint is not None: c = c * np.array(tint)
    c = np.clip(c, 0, 1); c = np.where(c <= .0031308, c * 12.92, 1.055 * np.maximum(c, 1e-8) ** (1 / 2.4) - .055)
    if contrast != 1: c = np.clip(.5 + (c - .5) * contrast, 0, 1)
    if vignette: y, x = np.mgrid[0:h, 0:w]; r = np.hypot((x / w - .5) * 1.9, (y / h - .5) * 1.5); c = c * (1 - vignette * np.clip(r - .45, 0, 1)[..., None] ** 1.5 * 1.8)
    if grain: c = c + np.random.default_rng(1).normal(0, grain, (h, w, 1))
    save(np.concatenate([np.clip(c, 0, 1), np.clip(al, 0, 1)], -1), name, quality, size)


def save(a, name, quality=88, size=None):
    h, w = a.shape[:2]; im = bpy.data.images.new('o', w, h, alpha=True, float_buffer=False); im.colorspace_settings.name = 'sRGB'; im.alpha_mode = 'STRAIGHT'
    im.pixels.foreach_set(a[::-1].astype(np.float32).ravel())
    if size: im.scale(*size)
    s = bpy.context.scene; f = s.render.image_settings; f.file_format = 'WEBP'; f.color_mode = 'RGBA' if a[..., 3].min() < 1 else 'RGB'; f.quality = quality
    vt = s.view_settings.view_transform; p = os.path.join(OUT, name)
    im.file_format = 'WEBP'; im.filepath_raw = p; im.save(filepath=p, quality=quality); bpy.data.images.remove(im); log(f'{name} {os.path.getsize(p) // 1024} KB'); s.view_settings.view_transform = vt


# ------------------------------------------------------------ 地形、天空

def noise(h, w, cells, seed=0, octaves=5, gain=.5, ridge=False):
    """分形噪声，0..1。cells 是第一层横向有几个起伏"""
    r = np.random.default_rng(seed); out = np.zeros((h, w)); amp = tot = 0; k = 1.
    for o in range(octaves):
        c = max(2, int(cells * 2 ** o)); d = max(2, int(c * h / w) + 1); g = r.random((d + 3, c + 3))
        y, x = np.linspace(1, d + 1 - 1e-6, h), np.linspace(1, c + 1 - 1e-6, w); yi, xi = y.astype(int), x.astype(int); fy, fx = (y - yi)[:, None], (x - xi)[None]; fy, fx = fy ** 3 * (fy * (fy * 6 - 15) + 10), fx ** 3 * (fx * (fx * 6 - 15) + 10)
        v = (g[yi][:, xi] * (1 - fx) + g[yi][:, xi + 1] * fx) * (1 - fy) + (g[yi + 1][:, xi] * (1 - fx) + g[yi + 1][:, xi + 1] * fx) * fy
        out += (1 - np.abs(v * 2 - 1) if ridge else v) * k; tot += k; k *= gain
    return out / tot


def smooth(a, b, x): t = np.clip((x - a) / (b - a), 0, 1); return t * t * (3 - 2 * t)


def terrain(H, x0, x1, y0, y1, m, name='land', colors=None):
    """高度场变成网格，单位就是 Blender 单位。colors 是每个点的颜色 (h, w, 3)"""
    h, w = H.shape; X, Y = np.meshgrid(np.linspace(x0, x1, w), np.linspace(y0, y1, h)); v = np.stack([X, Y, H], -1).reshape(-1, 3)
    i = np.arange(h * w).reshape(h, w); f = np.stack([i[:-1, :-1], i[:-1, 1:], i[1:, 1:], i[1:, :-1]], -1).reshape(-1, 4)
    me = bpy.data.meshes.new(name); me.vertices.add(len(v)); me.vertices.foreach_set('co', v.astype(np.float32).ravel()); me.loops.add(f.size); me.loops.foreach_set('vertex_index', f.ravel().astype(np.int32)); me.polygons.add(len(f))
    me.polygons.foreach_set('loop_start', (np.arange(len(f)) * 4).astype(np.int32)); me.update(); me.polygons.foreach_set('use_smooth', [True] * len(f)); me.materials.append(m)
    if colors is not None: a = me.color_attributes.new('Col', 'FLOAT_COLOR', 'POINT'); a.data.foreach_set('color', np.concatenate([colors.reshape(-1, 3), np.ones((h * w, 1))], -1).astype(np.float32).ravel())
    o = bpy.data.objects.new(name, me); bpy.context.scene.collection.objects.link(o); return o


def vcol(name, rough=.95, bump=.4, scale=6.):
    """用顶点颜色的材质"""
    m = mat(name, '#808080', 0, rough, bump, scale); nt = m.node_tree; b = next(n for n in nt.nodes if n.type == 'BSDF_PRINCIPLED'); a = nt.nodes.new('ShaderNodeVertexColor'); a.layer_name = 'Col'; nt.links.new(a.outputs[0], b.inputs['Base Color']); return m


def sun(az, el, power, color='#ffffff', soft=.5):
    l = bpy.data.lights.new('sun', 'SUN'); l.energy = power; l.color = lin(color); l.angle = math.radians(soft); o = bpy.data.objects.new('sun', l); bpy.context.scene.collection.objects.link(o)
    from mathutils import Vector
    a, e = math.radians(az), math.radians(el); d = Vector((math.sin(a) * math.cos(e), math.cos(a) * math.cos(e), math.sin(e))); o.rotation_euler = d.to_track_quat('Z', 'Y').to_euler(); return o


def eye(pos, to, fov, clip=2000):
    """透视相机，看向 y 正方向的世界"""
    from mathutils import Vector
    c = bpy.context.scene.camera; c.data.type = 'PERSP'; c.data.angle = math.radians(fov); c.data.clip_end = clip; c.data.clip_start = .05; c.location = pos; c.rotation_euler = (Vector(to) - Vector(pos)).to_track_quat('-Z', 'Y').to_euler(); return c


def depth():
    """每个像素的距离，给雾用"""
    s = bpy.context.scene; ms = s.world.mist_settings; return ms


def over(top, under):
    a = top[..., 3:4]; return np.concatenate([top[..., :3] + under[..., :3] * (1 - a), a + under[..., 3:4] * (1 - a)], -1)


# ------------------------------------------------------------ 路边景物：一件一件单独渲染，拼成一张图

def sprites(items, size=256, samples=64, world='#8fa0b8', strength=.8, sunc='#fff1dc', sunp=3.5, az=-50, el=35, expo=1., sat=1., tilt=8, name='props.webp', cols=None):
    """items 是函数的列表，每个函数在原点周围 2×2（单位）的范围里摆东西，底部在 z=0"""
    out = []
    for k, f in enumerate(items):
        s = start(size, size, samples, world, strength, view=1); c = s.camera; c.data.type = 'ORTHO'; c.data.ortho_scale = 2; t = math.radians(tilt); c.location = (0, -20 * math.cos(t), 1 + 20 * math.sin(t)); c.rotation_euler = (math.pi / 2 - t, 0, 0); c.data.clip_end = 100
        s.render.film_transparent = True; sun(az, el, sunp, sunc, 4); random.seed(k + 1); f(); a = shoot(f'p{k}', True); r = film(a[..., :3] / np.maximum(a[..., 3:4], 1e-4), expo); l = (r * [.2126, .7152, .0722]).sum(-1, keepdims=True); r = np.clip(l + (r - l) * sat, 0, 1)
        out.append(np.concatenate([np.where(r <= .0031308, r * 12.92, 1.055 * np.maximum(r, 1e-8) ** (1 / 2.4) - .055), a[..., 3:4]], -1))
    n = cols or len(out); rows = [np.concatenate(out[i:i + n] + [np.zeros((size, size, 4))] * (n - len(out[i:i + n])), 1) for i in range(0, len(out), n)]; save(np.concatenate(rows, 0), name, 86)


def lump(m, r=1., at=(0, 0, 0), squash=(1, 1, 1), rough=.35, freq=1.6, seed=0, sub=5, cut=None, smooth_=True):
    """不规则的团块：石头、树冠、云。rough 越大越坑洼"""
    from mathutils import Vector, noise as mn
    bm = bmesh.new(); bmesh.ops.create_icosphere(bm, subdivisions=sub, radius=1.); o = Vector((seed * 7.3, seed * 3.1, seed * 5.7))
    for v in bm.verts:
        d = v.co.normalized(); h = mn.fractal(d * freq + o, .9, 2., 4); v.co = d * (1 + rough * h)
        if cut: v.co.z = max(v.co.z, cut)
    return link(bm, 'lump', m, smooth_, loc=at, scale=[r * q for q in squash], auto=50 if smooth_ else 1)


def fogged(color, dist, power=1.):
    """给场景里所有材质加上雾：越远越接近雾的颜色"""
    for m in bpy.data.materials:
        nt = m.node_tree; o = next((n for n in nt.nodes if n.type == 'OUTPUT_MATERIAL'), None)
        if not o or not o.inputs[0].links: continue
        src = o.inputs[0].links[0].from_socket; N, L = nt.nodes.new, nt.links.new; c = N('ShaderNodeCameraData'); e = N('ShaderNodeEmission'); e.inputs[0].default_value = (*lin(color), 1); e.inputs[1].default_value = power; k = N('ShaderNodeMath'); k.operation = 'DIVIDE'; k.inputs[1].default_value = -dist; L(c.outputs['View Distance'], k.inputs[0])
        x = N('ShaderNodeMath'); x.operation = 'EXPONENT'; L(k.outputs[0], x.inputs[0]); mx = N('ShaderNodeMixShader'); L(x.outputs[0], mx.inputs[0]); L(e.outputs[0], mx.inputs[1]); L(src, mx.inputs[2]); L(mx.outputs[0], o.inputs[0])
