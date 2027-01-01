"""把网格写成网页用的紧凑格式。

文件：'CAR2' + 头长度 + JSON 头 + 顶点 + 序号 + 贴图。每个顶点：位置 int16×3（0.1 毫米）、遮蔽 uint16、法线 int8×3、补齐，带贴图的再加 uint16×2。
坐标：x 向右，y 向上，-z 向车头，单位米，地面 y=0，左右居中，前后以两轴中点为 0。
"""
import json
import struct

import numpy as np


def weld(v, n, ao, uv, f):
    q = [np.round(v * 1e4), np.round(n * 50), np.round(ao[:, None] * 24)] + ([np.round(uv * 4096)] if uv is not None else [])
    u, first, back = np.unique(np.concatenate(q, 1).astype(np.int64), axis=0, return_index=True, return_inverse=True); back = back.ravel(); f = back[f]
    f = f[(f[:, 0] != f[:, 1]) & (f[:, 1] != f[:, 2]) & (f[:, 0] != f[:, 2])]
    return v[first], n[first], ao[first], None if uv is None else uv[first], f


def chunks(v, n, ao, uv, f, lim=65000):
    """序号只有 16 位，点太多就分几块"""
    if len(v) <= lim: yield v, n, ao, uv, f; return
    o = np.argsort(v[f].mean(1)[:, 2], kind='stable'); f = f[o]; a = 0
    while a < len(f):
        b = len(f)
        while len(np.unique(f[a:b])) > lim: b = a + (b - a) * 3 // 4
        ids, back = np.unique(f[a:b], return_inverse=True); yield v[ids], n[ids], ao[ids], None if uv is None else uv[ids], back.reshape(-1, 3); a = b


def write(path, meshes, head, textures=()):
    """meshes: [(部件, 材质, 点, 法线, 遮蔽, 贴图坐标或 None, 三角)]，改装件后面多一个字母，见 mods.py"""
    meta, vb, ib, tri = [], [], [], 0
    for part, mat, v, n, ao, uv, f, *opt in meshes:
        n = n / np.maximum(np.linalg.norm(n, axis=1, keepdims=True), 1e-9); v, n, ao, uv, f = weld(v, n, ao, uv, f)
        for v1, n1, a1, u1, f1 in chunks(v, n, ao, uv, f):
            t = [('p', '<i2', 3), ('a', '<u2'), ('n', 'i1', 3), ('q', 'i1')] + ([('t', '<u2', 2)] if u1 is not None else [])
            r = np.zeros(len(v1), dtype=t); r['p'] = np.clip(np.round(v1 * 1e4), -32767, 32767); r['a'] = np.round(np.clip(a1, 0, 1) * 65535); r['n'] = np.round(n1 * 127)
            if u1 is not None: r['t'] = np.round(np.clip(u1, 0, 1) * 65535)
            m = {'part': part, 'mat': mat, 'v': len(v1), 'i': int(f1.size)}
            if u1 is not None: m['uv'] = 1
            if opt: m['opt'] = opt[0]
            meta.append(m); vb.append(r.tobytes()); ib.append(f1.astype('<u2').tobytes() + (b'\0\0' if f1.size % 2 else b'')); tri += len(f1)
    head = dict(head, mesh=meta, tex=[{'name': k, 'size': len(b)} for k, b in textures]); h = json.dumps(head, separators=(',', ':'), ensure_ascii=False).encode(); h += b' ' * (-len(h) % 4)
    with open(path, 'wb') as o:
        o.write(b'CAR2' + struct.pack('<I', len(h)) + h + b''.join(vb) + b''.join(ib))
        for _, b in textures: o.write(b)
    size = 8 + len(h) + sum(map(len, vb)) + sum(map(len, ib)) + sum(len(b) for _, b in textures); print(f'{path}: {tri} 个三角形，{sum(m["v"] for m in meta)} 个点，{size // 1024} KB', flush=True)
    return tri
