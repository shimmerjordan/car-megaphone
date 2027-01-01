/* 三维车：读模型、摆姿态、开关灯和门。所有主题共用，主题只改风格参数。
   只有看得见的东西变了才画：draw() 先把要画的样子写成一串字，和上次一样就不画。 */
'use strict';
const LOOKS = {
  /* 材质：颜色、金属、清漆、粗糙、两面都画 */
  paint: ['#e9ebee', 0, 1, .32, 0], glass: ['#06080a', 0, 1, .02, 1], black: ['#121416', 0, .25, .55, 0], chrome: ['#c9ced4', 1, 0, .16, 0], rubber: ['#0c0d0e', 0, 0, .95, 0],
  rim: ['#2a2d31', .8, .4, .34, 0], inside: ['#1b1d20', 0, 0, .9, 1], lamp: ['#0b0c0e', .3, 1, .1, 1], drl: ['#cfd6dc', 0, 1, .2, 0], low: ['#aab4bd', .3, 1, .08, 0], high: ['#aab4bd', .3, 1, .08, 0],
  turnL: ['#8a5a1c', 0, 1, .2, 0], turnR: ['#8a5a1c', 0, 1, .2, 0], tail: ['#5a0a0c', 0, 1, .2, 0], brake: ['#6a0b0d', 0, 1, .2, 0], back: ['#b9bfc4', 0, 1, .2, 0], plate: ['#d9e6dd', 0, .3, .5, 0],
  chassis: ['#34383d', .6, 0, .55, 0], drive: ['#8d949b', .9, 0, .3, 0], battery: ['#1f7a5a', .2, .5, .4, 0], caliper: ['#b3261e', .2, .6, .4, 0], seat: ['#3a2f28', 0, 0, .8, 0],
  lockF: ['#5b6168', .8, 0, .4, 0], lockC: ['#5b6168', .8, 0, .4, 0], lockR: ['#5b6168', .8, 0, .4, 0], engine: ['#7b828a', .8, 0, .4, 0], motor: ['#3f7fb0', .7, .3, .35, 0], trim: ['#17191b', 0, .15, .62, 0],
  steel: ['#3a3f45', .35, .3, .42, 0], plastic: ['#2a2c2f', 0, .12, .7, 0], tyre: ['#2c2d2f', 0, 0, .95, 0], cloth: ['#57543f', 0, 0, .9, 0]
};
const EMIT = {drl: ['#eaf6ff', 2.6], low: ['#fff4e0', 3.4], high: ['#f2f8ff', 3.6], turnL: ['#ff8a10', 2.8], turnR: ['#ff8a10', 2.8], tail: ['#ff1410', 1.5], brake: ['#ff1812', 3.2], back: ['#ffffff', 2.6]};
/* 显存被系统收走，画布里的东西全没了：重新打开这一页最省事。十分钟里最多三次，免得一直闪 */
function glAgain() { const l = (window.name.match(/^gl (.*)$/) || ['', ''])[1].split(' ').filter(t => t && Date.now() - t < 6e5); if (l.length > 2) return; window.name = 'gl ' + l.concat(Date.now()).join(' '); location.reload(); }
/* 反光查的那张小图：天空、地平线、地面三种颜色，头顶两条灯带，一点太阳。圆心是正上方，往外是四周和脚下。太阳单独放在不透明度里。
   颜色存的是除以 2 再开方，取出来平方乘 2 */
function studio(L) {
  const N = 128, px = new Uint8Array(N * N * 4), sky = lin(L.sky), hor = lin(L.hor), gnd = lin(L.gnd), key = lin(L.key).map(x => x * L.exposure * L.box), sun = V3.unit(L.keyDir), st = (a, b, x) => { x = Math.max(0, Math.min(1, (x - a) / (b - a))); return x * x * (3 - 2 * x); };
  const strip = (x, z, cx, cz, hx, hz) => st(.06, -.06, Math.max(Math.abs(x - cx) - hx, Math.abs(z - cz) - hz));
  for (let j = 0, o = 0; j < N; j++) for (let i = 0; i < N; i++) {
    /* 球面投影倒着算：图上一点对着哪个方向 */
    const u = ((i + .5) / N - .5) / .36, v = ((j + .5) / N - .5) / .36, q = u * u + v * v, y = (1 - q) / (1 + q), x = u * (1 + y), z = v * (1 + y), a = st(0, .85, y), b = st(.03, -.11, y);
    let l = 0; if (y > .03) { const p = x / y, r = z / y; l = strip(p, r, -1.25, 0, .2, 3.6) + strip(p, r, 1.25, 0, .2, 3.6) + .55 * strip(p, r, 0, -2.1, .8, .22) + .55 * strip(p, r, 0, 2.1, .8, .22); }
    for (let k = 0; k < 3; k++) { let c = hor[k] + (sky[k] - hor[k]) * a; c += (gnd[k] - c) * b; px[o++] = 255 * Math.sqrt(Math.min(1, (c + key[k] * l) / 2)); } px[o++] = 255 * Math.pow(Math.max(0, x * sun[0] + y * sun[1] + z * sun[2]), 90);
  }
  return {N, px};
}
function Car3D(canvas, opt) {
  opt = opt || {};
  const G = Gl(canvas, opt.gl); if (!G) return null;
  const gl = G.gl;
  const me = {
    G, ready: false, tris: 0, calls: 0, drawn: 0,
    open: {doorFL: 0, doorFR: 0, doorRL: 0, doorRR: 0, tail: 0, hood: 0},
    lamp: {drl: 0, low: 0, high: 0, turnL: 0, turnR: 0, tail: 0, brake: 0, back: 0},
    lock: {F: 0, C: 0, R: 0}, drive: {engine: 0, motor: 0}, wheelTint: {}, holes: [],
    steer: 0, spin: 0, pitch: 0, roll: 0, tiltX: 0, tiltZ: 0, lift: 0, xray: 0, mods: '',
    cam: {yaw: .6, pitch: .16, dist: 7.6, at: [0, .85, 0], fov: .5, sx: 0, sy: 0},
    look: {style: 'real', sky: '#8fa6bd', hor: '#d9e2ea', gnd: '#4a4d50', key: '#ffffff', keyDir: [-.45, .75, .35], box: 1.5, exposure: 1, shadow: 1, line: '#58e0ff', fill: 1, paint: null, mats: {}, outline: 0},
    view: null
  };
  let meshes = [], sets = {body: [], glass: [], chassis: []}, meta = null, data = null, skin = null, env = null, envKey = '', pad = null, dress = null, mask = 0, was = '', force = 0, home = {}, kit = null, extra = [], worn = '', asked = '', big = null;
  /* 下一次一定画：车模、贴图、车衣换了 */
  me.dirty = () => { force++; };

  /* ---- 着色程序，用到哪种才编译哪种 */
  function prog(kind, m) {
    const d = [kind]; if (kind !== 'FLAT') { if (m.uv) d.push('SKIN'); if (dress && m.coat) d.push('WRAP'); if (m.inner && kind !== 'HOLO') d.push('INNER'); if (me.xray > .01 && kind === 'REAL' && m.part !== 'chassis') d.push('XRAY'); } return G.prog(d.join('+'), GLSL.carV, GLSL.carF, d);
  }
  function texture(unit, t) { gl.activeTexture(gl.TEXTURE0 + unit); gl.bindTexture(gl.TEXTURE_2D, t); }
  function smooth(mip, edge) {
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, mip ? gl.LINEAR_MIPMAP_LINEAR : gl.LINEAR); if (edge) { gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE); }
    if (mip) { gl.generateMipmap(gl.TEXTURE_2D); const an = gl.getExtension('EXT_texture_filter_anisotropic'); if (an && mip > 1) gl.texParameterf(gl.TEXTURE_2D, an.TEXTURE_MAX_ANISOTROPY_EXT, Math.min(4, gl.getParameter(an.MAX_TEXTURE_MAX_ANISOTROPY_EXT) || 1)); }
  }
  function light(L) {
    const k = [L.sky, L.hor, L.gnd, L.key, L.keyDir, L.box, L.exposure].join(); if (k === envKey) return; envKey = k; const s = studio(L); if (!env) env = gl.createTexture(); texture(2, env); gl.pixelStorei(gl.UNPACK_FLIP_Y_WEBGL, false); gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, s.N, s.N, 0, gl.RGBA, gl.UNSIGNED_BYTE, s.px); smooth(1, true); gl.activeTexture(gl.TEXTURE0);
  }

  /* ---- 模型 */
  /* 拆开模型文件，每一块：说明、点、序号 */
  function unpack(ab) {
    const n = new DataView(ab).getUint32(4, true), h = JSON.parse(new TextDecoder().decode(new Uint8Array(ab, 8, n))), list = []; let v = 8 + n, i = v; h.mesh.forEach(m => { i += m.v * (m.uv ? 16 : 12); });
    h.mesh.forEach(m => { const st = m.uv ? 16 : 12; list.push([m, new Uint8Array(ab, v, m.v * st), new Uint8Array(ab, i, m.i * 2)]); v += m.v * st; i += m.i * 2 + (m.i % 2 ? 2 : 0); }); return {h, list, end: i};
  }
  /* 一块网格。改装件合用一份点和序号，off 是从第几个序号画起 */
  function solid(h, m, vb, ib, n, off) {
    const k = m.mat === 'skin' ? 'paint' : m.mat, wheel = m.part === 'wheel', inner = !!m.uv && !!h.inner && !wheel && m.mat !== 'glass';
    return {part: m.part, mat: m.mat, col: m.col || null, uv: !!m.uv, st: m.uv ? 16 : 12, n, off: off * 2, wheel, inner, coat: !wheel && k === 'paint', two: inner || (m.col ? m.col[4] : (LOOKS[k] || LOOKS.paint)[4]) ? 1 : 0, lit: m.mat === 'tail' || m.mat === 'brake' ? 1 : 0, tint: wheel && (m.mat === 'rubber' || m.mat === 'tyre' || m.mat === 'rim' || m.mat === 'skin'), vb, ib};
  }
  const drop = l => { for (const m of l) { gl.deleteBuffer(m.vb); gl.deleteBuffer(m.ib); } };
  /* 排好先画谁：改装件没有贴图，排在车身前面，它挡住的车身就不用算了。装了越野胎，原来的车轮不画 */
  function sort() {
    big = extra.some(m => m.wheel) ? kit.h : null; sets = {body: [], glass: [], chassis: []}; const l = (big ? meshes.filter(m => !m.wheel) : meshes).concat(extra);
    for (const m of l) (m.part === 'chassis' ? sets.chassis : m.mat === 'glass' ? sets.glass : sets.body).push(m); l.forEach((m, i) => { m.no = i; }); for (const k in sets) sets[k].sort((a, b) => a.two - b.two || a.uv - b.uv || a.no - b.no); me.tris = l.reduce((q, m) => q + m.n / 3, 0); me.dirty();
    /* 只要外形的时候不分材质：同一个部件挨着的并成一次画 */
    const edge = sets.edge = []; for (const m of sets.body) { const p = edge[edge.length - 1]; if (p && p.vb === m.vb && p.part === m.part && p.two === m.two && p.off + p.n * 2 === m.off) p.n += m.n; else edge.push(Object.assign({}, m)); }
  }
  /* 改装件：me.mods 里一个字母装一样，车型的 template.json 里有的才算。第一次装才去取 mods.bin；同一个部件、同一种材质的并成一块画，点全放在一起，换着画不用重新绑 */
  function fit(then) {
    const t = home, on = (t.at && me.tpl.mods || []).map(q => q[0]).filter(k => me.mods.indexOf(k) >= 0).join(''); asked = me.mods;
    if (on && !kit) { if (t.busy) return; t.busy = true; const got = ab => { if (t !== home) return; kit = ab ? unpack(ab) : {h: {}, list: []}; fit(then); }; fetch(t.at + 'mods.bin').then(r => r.ok ? r.arrayBuffer() : null).then(got, () => got(null)); return; }
    if (on !== worn) {
      const l = on ? kit.list.filter(q => on.indexOf(q[0].opt) >= 0) : [], sum = k => l.reduce((n, q) => n + q[0][k], 0), v = new Uint8Array(sum('v') * 12), ix = new Uint16Array(sum('i')), g = {}; let a = 0, e = 0;
      worn = on; drop(extra); for (const q of l) { const k = q[0].part + ' ' + q[0].mat; (g[k] = g[k] || []).push(q); }
      const cut = Object.keys(g).sort().map(k => {
        const from = e; for (const q of g[k]) { const s = new Uint16Array(q[2].buffer, q[2].byteOffset, q[0].i); v.set(q[1], a * 12); for (let i = 0; i < s.length; i++) ix[e++] = s[i] + a; a += q[0].v; } return [g[k][0][0], e - from, from];
      }), vb = a && G.buf(gl.ARRAY_BUFFER, v), ib = a && G.buf(gl.ELEMENT_ARRAY_BUFFER, ix); extra = cut.map(([m, n, off]) => solid(kit.h, m, vb, ib, n, off)); sort();
    }
    if (then) then();
  }
  /* turn：贴图是后到的，到的时候已经换了车或者不用车了，就不要了 */
  let turn = 0; me.load = function (ab, tpl, at) {
    if (me.dead) return glAgain(); const n = ++turn; data = ab; const r = unpack(ab); meta = me.meta = r.h; me.tpl = Object.assign({}, meta.template, tpl); home = {at}; kit = null; worn = ''; drop(meshes); drop(extra); extra = []; meshes = r.list.map(([m, v, i]) => solid(r.h, m, G.buf(gl.ARRAY_BUFFER, v), G.buf(gl.ELEMENT_ARRAY_BUFFER, i), m.i, 0)); sort();
    const done = () => fit(() => { me.ready = true; me.dirty(); if (me.onready) me.onready(); }); if (skin) gl.deleteTexture(skin); skin = null; if (!(meta.tex || []).length) return done();
    const im = new Image(), u = URL.createObjectURL(new Blob([new Uint8Array(ab, r.end, meta.tex[0].size)], {type: 'image/webp'}));
    im.onload = () => { if (n !== turn) return URL.revokeObjectURL(u); skin = gl.createTexture(); texture(0, skin); gl.pixelStorei(gl.UNPACK_FLIP_Y_WEBGL, true); gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGB, gl.RGB, gl.UNSIGNED_BYTE, im); smooth(2); URL.revokeObjectURL(u); done(); };
    im.src = u;
  };
  /* 这辆车先不用了：网格、贴图都还给显卡。再用时重新 load */
  me.free = function () { turn++; home = {}; drop(meshes); drop(extra); meshes = []; extra = []; sets = {body: [], glass: [], chassis: [], edge: []}; for (const t of [skin, env, pad, dress && dress.tex]) if (t) gl.deleteTexture(t); skin = env = pad = dress = data = kit = meta = me.meta = bound = null; envKey = worn = was = ''; me.ready = false; };
  /* 车漆占的范围，单位米：左右各多宽、上下、前后。车衣照它铺 */
  me.extent = function () {
    if (meta.extent) return meta.extent; const e = {x: 0, y0: 0, y1: 0, z0: 9, z1: -9}, k = 3.2767 / 32767; let v = 8 + new DataView(data).getUint32(4, true);
    for (const m of meta.mesh) { const st = m.uv ? 16 : 12, p = meta.pivot[m.part] || [0, 0, 0]; if (m.part !== 'wheel' && (m.mat === 'paint' || m.mat === 'skin')) { const a = new Int16Array(data.slice(v, v + m.v * st)); for (let i = 0; i < a.length; i += st / 2) { const z = a[i + 2] * k + p[2]; e.x = Math.max(e.x, Math.abs(a[i] * k + p[0])); e.y1 = Math.max(e.y1, a[i + 1] * k + p[1]); e.z0 = Math.min(e.z0, z); e.z1 = Math.max(e.z1, z); } } v += m.v * st; }
    e.y0 = e.y1 * .1; return meta.extent = e;
  };
  /* 车衣：一张拼好的展开图，见 wrap.js。传 null 就揭掉 */
  me.wrap = function (sheet, e) {
    if (!sheet && !dress) return; if (dress) gl.deleteTexture(dress.tex); dress = null; me.dirty(); if (!sheet) return;
    const tex = gl.createTexture(); texture(1, tex); gl.pixelStorei(gl.UNPACK_FLIP_Y_WEBGL, false); gl.pixelStorei(gl.UNPACK_PREMULTIPLY_ALPHA_WEBGL, true); gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, sheet); gl.pixelStorei(gl.UNPACK_PREMULTIPLY_ALPHA_WEBGL, false); smooth(2, true); gl.activeTexture(gl.TEXTURE0);
    dress = {tex, a: [e.x, .5 / e.x, 1 / (e.y1 - e.y0), e.y1], b: [e.z0, 1 / (e.z1 - e.z0), 0, 0]};
  };
  canvas.addEventListener('webglcontextlost', e => { e.preventDefault(); me.ready = false; me.lost = true; if (!data) me.dead = true; setTimeout(() => { if (me.lost && data) glAgain(); }, 4000); });
  canvas.addEventListener('webglcontextrestored', () => { me.lost = false; if (data) glAgain(); });

  /* ---- 姿态。车身在轮子上面歪，坡连轮子一起歪；go 是跑着，坡度减半再滤掉颠簸。歪得多时抬一点，低的那头不出画面 */
  me.pose = function (D, go) {
    const k = Math.PI / 180, p = (go ? D.hill.p : D.pitchF) * k, r = (go ? D.hill.r : D.rollF) * k; me.pitch = D.sway.p * k; me.roll = -D.sway.r * k; me.tiltX = p; me.tiltZ = -r; me.lift = go ? 0 : Math.abs(Math.sin(p)) * 1.4 + Math.abs(Math.sin(r)) * .8;
  };
  /* 一点点的变化不算：差不到一格就还用上次的数，车停着时传感器抖也不重画 */
  const kept = {}, hold = (k, v, step) => { const o = kept[k]; if (o != null && Math.abs(v - o) < step * .75) return o; return kept[k] = Math.round(v / step) * step; }, DEG = Math.PI / 180;
  function now() {
    const q = {open: {}, lamp: {}, pitch: hold('p', me.pitch, DEG / 4), roll: hold('r', me.roll, DEG / 4), tiltX: hold('x', me.tiltX, DEG / 4), tiltZ: hold('z', me.tiltZ, DEG / 4), lift: hold('l', me.lift, .01), steer: hold('s', me.steer, DEG), spin: hold('n', me.spin, DEG), engine: me.xray > .01 ? hold('e', me.drive.engine, .1) : 0, motor: me.xray > .01 ? hold('m', me.drive.motor, .1) : 0, yaw: hold('y', me.cam.yaw, DEG / 10), cam: {}};
    for (const k in me.open) q.open[k] = hold('o' + k, me.open[k], .01); for (const k in me.lamp) q.lamp[k] = hold('i' + k, me.lamp[k], .125); for (const k of ['pitch', 'dist', 'fov', 'hor', 'sx', 'sy']) q.cam[k] = me.cam[k] == null ? null : +me.cam[k].toFixed(3); q.cam.at = me.cam.at.map(v => +v.toFixed(2)); return q;
  }
  const I = M4.id();
  function parts(base, q) {
    const rad = big ? big.radius : meta.radius, on = up => M4.all(base, M4.move(0, .5 + up, 0), M4.rz(q.roll), M4.rx(q.pitch), M4.move(0, -.5, 0)), body = on(big ? big.up : 0), at = (k, r) => M4.all(body, M4.move(meta.pivot[k][0], meta.pivot[k][1], meta.pivot[k][2]), r);
    const A = Object.assign({doorFL: -64, doorFR: 64, doorRL: -66, doorRR: 66, hood: 48, tail: 88}, me.tpl.open || {}), R = k => k === 'hood' || (me.tpl.lift && k === 'tail') ? M4.rx(A[k] * DEG * q.open[k]) : M4.ry(A[k] * DEG * q.open[k]);
    const m = {body, chassis: big ? on(rad - meta.radius) : body, steer: meta.pivot.steer ? at('steer', M4.all(M4.rx(-.42), M4.rz(q.steer * 9), M4.rx(.42))) : body}; for (const k in A) m[k] = meta.pivot[k] ? at(k, R(k)) : body;
    const ax = z => Array.isArray(meta.axle) ? meta.axle[z < 0 ? 0 : 1] : z * meta.axle, w = (x, z, st) => M4.all(base, M4.move(x * meta.track, rad, ax(z)), M4.ry(st), x < 0 ? M4.ry(Math.PI) : I, M4.rx(x < 0 ? q.spin : -q.spin));
    m.wheels = [w(-1, -1, -q.steer), w(1, -1, -q.steer), w(-1, 1, 0), w(1, 1, 0)]; return m;
  }
  function camera(q) {
    const c = q.cam, cp = Math.cos(c.pitch), eye = [c.at[0] + c.dist * cp * Math.sin(q.yaw), c.at[1] + c.dist * Math.sin(c.pitch), c.at[2] + c.dist * cp * Math.cos(q.yaw)], sy = c.hor == null ? c.sy : 1 - 2 * c.hor - Math.tan(c.pitch) / Math.tan(c.fov / 2), p = M4.persp(c.fov, canvas.width / canvas.height, .3, 160); p[8] = -c.sx; p[9] = -sy;
    return {eye, vp: M4.mul(p, M4.look(eye, c.at))};
  }
  me.project = function (q) {
    if (!me.view) return null; const p = M4.at(me.view.vp, M4.at(me.view.tilt, q)); if (p[3] <= 0) return null;
    return [(p[0] / p[3] * .5 + .5) * (canvas.clientWidth || canvas.width), (.5 - p[1] / p[3] * .5) * (canvas.clientHeight || canvas.height), p[3]];
  };

  /* ---- 画 */
  const ZERO = [0, 0, 0], HOT = [1.2, .08, .04]; let last = null, bound = null, L = null, V = null, Q = null;
  const arrays = want => { for (let l = 0; l < 4; l++) { const b = 1 << l; if ((want & b) !== (mask & b)) if (want & b) gl.enableVertexAttribArray(l); else gl.disableVertexAttribArray(l); } mask = want; };
  function attr(p, m) {
    if (m.vb === bound) return; bound = m.vb; gl.bindBuffer(gl.ARRAY_BUFFER, m.vb); gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, m.ib); let want = 0; const a = p.a;
    for (const [k, n, t, at] of [['aP', 3, gl.SHORT, 0], ['aA', 1, gl.UNSIGNED_SHORT, 6], ['aN', 3, gl.BYTE, 8], ['aT', 2, gl.UNSIGNED_SHORT, 12]]) if (a[k] >= 0) { want |= 1 << a[k]; gl.vertexAttribPointer(a[k], n, t, true, m.st, at); } arrays(want);
  }
  /* 一个程序里不随部件变的东西，换程序时给一次 */
  function use(p) {
    if (p === last) return p.u; last = p; bound = null; gl.useProgram(p.p); const u = p.u, f3 = (n, v) => { if (u[n]) gl.uniform3fv(u[n], v); };
    gl.uniformMatrix4fv(u.uVP, false, V.vp); f3('uEye', V.eye); f3('uKey', V3.unit(L.keyDir)); f3('uSky', lin(L.sky)); f3('uHor', lin(L.hor)); f3('uGnd', lin(L.gnd)); f3('uKeyC', lin(L.key).map(x => x * L.exposure)); f3('uXc', lin(L.line)); if (u.uGrow) gl.uniform2f(u.uGrow, 0, 0); if (u.uTex) gl.uniform1i(u.uTex, 0); if (u.uEnv) gl.uniform1i(u.uEnv, 2); if (u.uDeep) gl.uniform1f(u.uDeep, meta.baked ? 0 : .6);
    if (u.uWrap) { gl.uniform1i(u.uWrap, 1); gl.uniform4fv(u.uWa, dress.a); gl.uniform4fv(u.uWb, dress.b); } return u;
  }
  function emit(m, i) {
    const k = m.mat, e = EMIT[k], l = Q.lamp; if (m.tint && me.wheelTint[i]) return HOT; if (e) { const v = k === 'tail' ? Math.max(l.tail * .55, l.brake * 1.5) : l[k]; return v > 0 ? lin(e[0]).map(x => x * e[1] * v) : ZERO; } if (m.part !== 'chassis') return ZERO;
    if (k === 'lockF' || k === 'lockC' || k === 'lockR') { const v = me.lock[k[4]]; return v ? [2.2 * v, .55 * v, .04 * v] : ZERO; } return k === 'engine' ? [.7 * Q.engine, .22 * Q.engine, .02 * Q.engine] : k === 'motor' ? [.02, .35 * Q.motor, .8 * Q.motor] : ZERO;
  }
  function look(k) { const b = LOOKS[k] || LOOKS.paint, o = L.mats[k]; return o ? b.map((v, i) => o[i] == null ? v : o[i]) : b; }
  /* kind 见 gl.js。x 是透视、线框的深浅，grow 是描边往外挪多少 */
  function pass(kind, list, ms, alpha, x, grow) {
    for (const m of list) {
      if (m.uv && !skin) continue; const u = use(prog(kind, m)), q = m.col || look(m.mat === 'skin' ? 'paint' : m.mat); attr(last, m);
      if (u.uBase) gl.uniform3fv(u.uBase, grow ? grow.col : srgb(m.mat === 'skin' || m.mat === 'paint' ? L.paint || (m.mat === 'skin' || meta.baked) && me.tpl.paint || q[0] : q[0])); if (grow) gl.uniform2f(u.uGrow, grow.x, grow.y); if (u.uMat) gl.uniform4f(u.uMat, q[1], q[2], q[2] > .8 && !q[1] ? 0 : q[3] * 5, 0); if (u.uTwo) gl.uniform1f(u.uTwo, m.two); if (u.uLit) gl.uniform1f(u.uLit, m.lit); if (u.uAlpha) gl.uniform1f(u.uAlpha, alpha); if (u.uX) gl.uniform1f(u.uX, x || 0); if (u.uPv) gl.uniform3fv(u.uPv, meta.pivot[m.part] || ZERO);
      if (m.two || grow) gl.disable(gl.CULL_FACE); else gl.enable(gl.CULL_FACE);
      for (let i = 0; i < (m.wheel ? 4 : 1); i++) { if (u.uEmit) gl.uniform3fv(u.uEmit, emit(m, i)); gl.uniformMatrix4fv(u.uM, false, m.wheel ? ms.wheels[i] : ms[m.part] || ms.body); gl.drawElements(gl.TRIANGLES, m.n, gl.UNSIGNED_SHORT, m.off); me.calls++; }
    }
  }
  /* 车底下的影子：一张渐变小图 */
  function shade(tilt) {
    if (!pad) { const W = 64, H = 128, px = new Uint8Array(W * H), st = (a, b, x) => { x = Math.max(0, Math.min(1, (x - a) / (b - a))); return x * x * (3 - 2 * x); }; for (let j = 0, o = 0; j < H; j++) for (let i = 0; i < W; i++) { const x = Math.abs((i + .5) / W * 2 - 1) * 1.6 - .55, y = Math.abs((j + .5) / H * 2 - 1) * 3.1 - 2.01, b = Math.hypot(Math.max(x, 0), Math.max(y, 0)) + Math.min(Math.max(x, y), 0) - .35; px[o++] = 255 * (st(.62, -.30, b) * .8 + st(.1, -.1, b) * .12); } pad = gl.createTexture(); texture(0, pad); gl.pixelStorei(gl.UNPACK_FLIP_Y_WEBGL, false); gl.pixelStorei(gl.UNPACK_ALIGNMENT, 1); gl.texImage2D(gl.TEXTURE_2D, 0, gl.ALPHA, W, H, 0, gl.ALPHA, gl.UNSIGNED_BYTE, px); gl.pixelStorei(gl.UNPACK_ALIGNMENT, 4); smooth(0, true); }
    const p = G.prog('pad', GLSL.padV, GLSL.padF), u = p.u; last = null; gl.useProgram(p.p); texture(0, pad); gl.uniform1i(u.uTex, 0); gl.uniformMatrix4fv(u.uVP, false, M4.mul(V.vp, tilt)); gl.uniform2f(u.uSz, 1.6, 3.1); gl.uniform1f(u.uA, L.shadow * .85); gl.bindBuffer(gl.ARRAY_BUFFER, G.quad); arrays(1 << p.a.aQ); gl.vertexAttribPointer(p.a.aQ, 2, gl.FLOAT, false, 0, 0); gl.disable(gl.CULL_FACE); gl.depthMask(false); gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4); gl.depthMask(true); me.calls++;
  }
  /* 给网页底下的原生画面让位：holes 里每块是 [左, 上, 右, 下]，0 到 1，擦成透明 */
  function dig() {
    const w = canvas.width, h = canvas.height; gl.enable(gl.SCISSOR_TEST); for (const r of me.holes) { const x = Math.max(0, Math.round(r[0] * w)), y = Math.max(0, Math.round((1 - r[3]) * h)), a = Math.min(w, Math.round(r[2] * w)) - x, b = Math.min(h, Math.round((1 - r[1]) * h)) - y; if (a > 0 && b > 0) { gl.scissor(x, y, a, b); gl.clear(gl.COLOR_BUFFER_BIT); } } gl.disable(gl.SCISSOR_TEST);
  }
  /* 画一次，没变就不画。返回画了没有 */
  me.draw = function () {
    if (!me.ready || me.lost) return false; if (me.mods !== asked) fit(); L = me.look; Q = now(); const k = JSON.stringify([Q, L, me.lock, +me.xray.toFixed(2), [0, 1, 2, 3].map(i => me.wheelTint[i] ? 1 : 0), me.holes, canvas.width, canvas.height, worn, force]); if (k === was && !me.after) return false; was = k;
    V = me.view = camera(Q); const tilt = V.tilt = M4.all(M4.move(0, Q.lift, 0), M4.rx(Q.tiltX), M4.rz(Q.tiltZ)), ms = parts(tilt, Q), B = sets.body, kind = L.style === 'toon' ? 'TOON' : L.style === 'holo' ? 'HOLO' : 'REAL', out = me.xray > .01; me.calls = 0; me.drawn++; last = null; light(L);
    gl.viewport(0, 0, canvas.width, canvas.height); gl.clearColor(0, 0, 0, 0); gl.depthMask(true); gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT | gl.STENCIL_BUFFER_BIT); gl.enable(gl.DEPTH_TEST); gl.cullFace(gl.BACK); gl.blendFunc(gl.ONE, gl.ONE_MINUS_SRC_ALPHA); gl.disable(gl.BLEND); if (L.shadow > 0) shade(tilt); if (skin) texture(0, skin); if (dress) texture(1, dress.tex); texture(2, env);
    if (out) { pass('REAL', sets.chassis, ms, 1); gl.enable(gl.BLEND); gl.depthMask(false); pass(kind, B.filter(m => m.mat !== 'inside' && m.mat !== 'seat'), ms, 1, me.xray); gl.depthMask(true); }
    else if (kind === 'HOLO') {
      /* 车身是半透明的：先只占深度，再画最靠前的那一层 */
      gl.colorMask(false, false, false, false); gl.enable(gl.POLYGON_OFFSET_FILL); gl.polygonOffset(1, 1); pass('FLAT', sets.edge, ms, 1); gl.disable(gl.POLYGON_OFFSET_FILL); gl.colorMask(true, true, true, true); gl.enable(gl.BLEND); gl.depthFunc(gl.LEQUAL); pass(kind, B, ms, 1, L.fill); gl.depthMask(false); pass(kind, sets.glass, ms, 1, L.fill * .5); gl.depthMask(true); gl.depthFunc(gl.LESS);
    } else {
      /* 卡通描边：先记下车占的像素，再把挪开一点的车画在这些像素之外，只留外轮廓 */
      const ol = kind === 'TOON' && L.outline > 0; if (ol) { gl.enable(gl.STENCIL_TEST); gl.stencilFunc(gl.ALWAYS, 1, 255); gl.stencilOp(gl.KEEP, gl.KEEP, gl.REPLACE); } pass(kind, B, ms, 1);
      gl.enable(gl.BLEND); gl.depthMask(false); pass(kind === 'REAL' ? 'GLASS' : kind, sets.glass, ms, kind === 'REAL' ? .8 : .92); gl.depthMask(true); gl.disable(gl.BLEND);
      if (ol) { gl.stencilFunc(gl.NOTEQUAL, 1, 255); gl.stencilOp(gl.KEEP, gl.KEEP, gl.KEEP); const col = srgb(L.outlineColor || '#2b2140'); for (const o of [[1, 1], [-1, 1], [1, -1], [-1, -1]]) pass('FLAT', sets.edge, ms, 1, 0, {col, x: o[0] * L.outline * 2 / canvas.width, y: o[1] * L.outline * 2 / canvas.height}); gl.disable(gl.STENCIL_TEST); }
    }
    gl.disable(gl.CULL_FACE); gl.enable(gl.BLEND); if (me.holes.length) dig(); if (me.after) me.after(V.vp, ms); return true;
  };
  return me;
}
/* 读车型文件。自己导入的只在车机里，手机没连着时先用坦克 400 顶着，过几秒再去要。
   CarFile(前缀, 车, 好了(车型的文字), 不行(原因)) 返回 load(编号)，每一帧都可以叫 */
function CarFile(base, car, done, bad) {
  let want = '', have = '', t = 0; const mine = id => id.slice(0, 3) === 'my.';
  const read = id => { const at = base + (mine(id) ? 'cars/' + id.slice(3) : 'web/models/' + id) + '/'; return Promise.all([fetch(at + 'model.bin').then(r => { if (!r.ok) throw new Error(r.status); return r.arrayBuffer(); }), mine(id) ? {} : fetch(at + 'template.json').then(r => r.json()).catch(() => ({})), at]); };
  const put = (id, r) => { have = id; car.load(r[0], r[1], r[2]); done(r[1]); };
  const go = id => read(id).then(r => { if (want === id) put(id, r); }, e => {
    if (want !== id) return; if (!mine(id)) return bad(id, e); t = setTimeout(() => { if (want === id) go(id); }, 8000);
    if (have !== 'tank400') return read('tank400').then(r => { if (want === id && have !== id) put('tank400', r); });
  }).catch(e => bad(id, e));
  /* 空的是先不用了 */
  return id => { if (want === id) return; want = id; clearTimeout(t); if (id) go(id); else have = ''; };
}
