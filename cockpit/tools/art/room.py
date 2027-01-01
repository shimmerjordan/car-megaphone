"""透视场景用的零件，单位是米：圆管、方块、车出来的圆柱、铆钉、方灯。平面仪表架用的像素坐标零件在 kit.py"""
from kit import *
from mathutils import Vector


def tube(pts, r, m, res=5, cyc=False, sm=False, taper=None):
    """米为单位的圆管"""
    c = bpy.data.curves.new('tube', 'CURVE'); c.dimensions = '3D'; c.bevel_depth = r; c.bevel_resolution = res; c.use_fill_caps = True; sp = c.splines.new('NURBS' if sm else 'POLY'); sp.points.add(len(pts) - 1); sp.use_cyclic_u = cyc
    for i, p in enumerate(pts): sp.points[i].co = (*p, 1); sp.points[i].radius = taper[i] if taper else 1
    if sm: sp.use_endpoint_u = not cyc; sp.order_u = min(4, len(pts))
    o = bpy.data.objects.new('tube', c); bpy.context.scene.collection.objects.link(o); c.materials.append(m); return o


def box(x0, x1, y0, y1, z0, z1, m, bev=.012):
    bm = bmesh.new(); bmesh.ops.create_cube(bm, size=1)
    for v in bm.verts: v.co = ((x0 + x1) / 2 + v.co.x * (x1 - x0), (y0 + y1) / 2 + v.co.y * (y1 - y0), (z0 + z1) / 2 + v.co.z * (z1 - z0))
    if bev: bmesh.ops.bevel(bm, geom=bm.edges[:], offset=bev, segments=2, affect='EDGES', profile=.6)
    return link(bm, 'box', m, False)


def lathe(x, y, prof, m, n=40):
    bm = bmesh.new(); rows = [[bm.verts.new((x + r * math.cos(2 * math.pi * i / n), y + r * math.sin(2 * math.pi * i / n), z)) for r, z in prof] for i in range(n)]
    for i in range(n):
        for j in range(len(prof) - 1): bm.faces.new((rows[i][j], rows[(i + 1) % n][j], rows[(i + 1) % n][j + 1], rows[i][j + 1]))
    bmesh.ops.remove_doubles(bm, verts=bm.verts, dist=1e-6); bmesh.ops.recalc_face_normals(bm, faces=bm.faces); return link(bm, 'lathe', m)


def slot(x, pts, m):
    bm = bmesh.new(); bm.faces.new([bm.verts.new((x, y, z)) for y, z in pts]); return link(bm, 'slot', m, False)


def stud(p, r, m): bm = bmesh.new(); bmesh.ops.create_uvsphere(bm, u_segments=12, v_segments=8, radius=r); return link(bm, 'stud', m, loc=p)


def lamp(p, to, w, h, e, col):
    """方灯，从 p 照向 to，w×h 米"""
    l = area(0, 0, 0, 100, e, col, None, 100); l.location = p; l.data.size = w; l.data.size_y = h; l.rotation_euler = (Vector(to) - Vector(p)).to_track_quat('-Z', 'Y').to_euler(); return l


def spot(p, e, col, r=.03): return point(p[0] * 100, -p[1] * 100, p[2] * 100, e, col, r * 100)
