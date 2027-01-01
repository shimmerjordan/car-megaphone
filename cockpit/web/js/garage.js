/* “做车模”那一页。只在电脑的仿真器里用。 */
'use strict';
const $ = s => document.querySelector(s), RAD = Math.PI / 180, esc = s => String(s == null ? '' : s).replace(/[&<>"]/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;'}[c]));
const say = (t, bad) => { const e = $('#say'); e.textContent = t || ''; e.className = bad ? 'bad' : ''; };
const call = o => fetch('/call', {method: 'POST', body: JSON.stringify(o)}).then(r => r.json()).then(r => { if (r && r.error) throw new Error(r.error); return r; }, () => { throw new Error('仿真器没有在运行'); });
let car = null, raw = null, key = '', sel = new Set(), back = [], only = '', busy = 0, shift = [0, 0, 0], lend = null, mark = null, opt = {flip: false, length: 0}, tpl = {name: '', credit: '', link: '', tail: '', paint: '#e9ebee'}, note = '';
new EventSource('/sim/here');      // 让仿真器知道还有人在用，不要自己退出
const cv = $('#c'), view = Car3D(cv, {}), test = {}, need = ['doorFL', 'doorFR', 'doorRL', 'doorRR', 'tail', 'hood', 'wheel'];
Object.assign(view.look, {sky: '#5b7188', hor: '#d3dee8', gnd: '#20262c', keyDir: [-.45, .8, .4], box: 1.4});

/* ---------------------------------------------------------------- 打开 */
async function open(ab, name) {
  if (busy) return; busy = 1; try {
    const h = await crypto.subtle.digest('SHA-1', ab.byteLength > 4e6 ? new Blob([ab.slice(0, 2e6), ab.slice(-2e6)]).size && await new Blob([ab.slice(0, 2e6), ab.slice(-2e6)]).arrayBuffer() : ab); key = 'garage:' + [...new Uint8Array(h)].slice(0, 8).map(x => x.toString(16).padStart(2, '0')).join('') + ab.byteLength.toString(36); raw = ab; let old = null; try { old = JSON.parse(localStorage.getItem(key)); } catch (e) { /* 没存过 */ }
    opt = old && old.opt || {flip: false, length: 0}; await parse(); const x = car.info || {}, by = String(x.author || '').replace(/\s*\(.*$/, '').replace(/:.*$/, '').trim(), lic = String(x.license || '').replace(/\s*\(.*$/, '');
    tpl = Object.assign({name: x.title || name.replace(/\.glb$/i, ''), credit: by ? '车模：' + by + (lic ? '，' + lic.replace(/-/g, ' ') : '') + '，有改动' : '', link: x.source || '', tail: car.spare ? 'right' : 'lift', paint: '#e9ebee'}, old && old.tpl); note = !lic ? '文件里没写许可。没有作者允许，不要转发给别人。' : /NC|ND|standard|editorial/i.test(lic) ? '许可是 ' + lic + '，只能自己用，不要转发给别人。' : '';
    if (old && old.set) for (const [k, p, m] of old.set) if (car.bits[k]) { car.bits[k].part = p; car.bits[k].mat = m; } $('#empty').style.display = 'none'; sel.clear(); back = []; only = ''; for (const k in test) delete test[k]; await show(); say('已打开，' + Math.round(car.bits.reduce((q, e) => q + e.tri.length, 0) / 1000) + ' 千个面');
  } catch (e) { say(e.message, true); console.error(e); } finally { busy = 0; draw(); }
}
async function parse() { say('读文件…'); await new Promise(r => setTimeout(r, 20)); car = await Glb.open(raw.slice(0), opt, say); }
const keep = () => { if (car) try { localStorage.setItem(key, JSON.stringify({opt, tpl, set: car.bits.map((e, k) => e.part !== e.part0 || e.mat !== e.mat0 ? [k, e.part, e.mat] : 0).filter(Boolean)})); } catch (e) { /* 存不下就算了 */ } };
/* 编辑时的样子：不减面、不算阴影，快 */
let wait = 0, first = true; async function show() { if (!lend) lend = await fetch('/web/models/suv/model.bin').then(r => r.arrayBuffer()); const r = await Glb.build(car, tpl, {quick: true, only, lend}); shift = r.shift; await new Promise(ok => { view.onready = ok; view.load(r.file, {}); }); view.wheels = r.wheels; if (first) first = false; dirty = true; }
const soon = () => { keep(); clearTimeout(wait); wait = setTimeout(() => show().then(draw), 60); };

/* ---------------------------------------------------------------- 选零件 */
let dirty = true, bufs = [];
function mats(ms, part) { const p = view.meta.pivot[part], S = M4.move(-shift[0], -shift[1], -shift[2]); return part === 'wheel' || !p || !ms[part] ? M4.mul(ms.body, S) : M4.all(ms[part], M4.move(-p[0], -p[1], -p[2]), S); }
view.after = function (vp, ms) {
  view.ms = ms; const gl = view.G.gl; if (dirty) { dirty = false; for (const b of bufs) gl.deleteBuffer(b.b); bufs = []; const by = {}; for (const k of sel) { const e = car.bits[k]; if (only && e.part !== only) continue; (by[e.part] = by[e.part] || []).push(e); } for (const part in by) { let n = 0; for (const e of by[part]) n += e.tri.length * 9; const P = new Float32Array(n); let o = 0; for (const e of by[part]) { const p = car.prims[e.prim]; for (const t of e.tri) for (let c = 0; c < 3; c++) { const v = p.I[t + c] * 3; P[o++] = p.P[v]; P[o++] = p.P[v + 1]; P[o++] = p.P[v + 2]; } } bufs.push({part, n: n / 3, b: view.G.buf(gl.ARRAY_BUFFER, P)}); } }
  if (!bufs.length) return; const p = view.G.prog('pick', 'attribute vec3 aP;uniform mat4 uVP,uM;void main(){gl_Position=uVP*uM*vec4(aP,1.);gl_Position.z-=.0006*gl_Position.w;}', 'uniform vec4 uC;void main(){gl_FragColor=uC;}'); gl.useProgram(p.p); gl.uniformMatrix4fv(p.u.uVP, false, vp); for (let k = 0; k < 4; k++) if (k !== p.a.aP) gl.disableVertexAttribArray(k); gl.enableVertexAttribArray(p.a.aP); gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ONE_MINUS_SRC_ALPHA); gl.depthMask(false);
  for (const b of bufs) { if (b.part === 'none') continue; gl.bindBuffer(gl.ARRAY_BUFFER, b.b); gl.vertexAttribPointer(p.a.aP, 3, gl.FLOAT, false, 0, 0); gl.uniformMatrix4fv(p.u.uM, false, mats(ms, b.part)); gl.disable(gl.DEPTH_TEST); gl.uniform4f(p.u.uC, .14, .09, .02, .16); gl.drawArrays(gl.TRIANGLES, 0, b.n); gl.enable(gl.DEPTH_TEST); gl.depthFunc(gl.LEQUAL); gl.uniform4f(p.u.uC, .62, .36, .06, .66); gl.drawArrays(gl.TRIANGLES, 0, b.n); gl.depthFunc(gl.LESS); } gl.depthMask(true);
};
function tap(x, y, more) {
  if (!car || !view.view) return; const c = view.cam, eye = view.view.eye, f = V3.unit(V3.sub(c.at, eye)), r = V3.unit(V3.cross(f, [0, 1, 0])), u = V3.cross(r, f), t = Math.tan(c.fov / 2), w = cv.clientWidth, h = cv.clientHeight, a = (x / w * 2 - 1) * t * w / h, b = (1 - y / h * 2) * t, d = [0, 1, 2].map(i => f[i] + r[i] * a + u[i] * b);
  const k = Glb.pick(car, part => { if (only && part !== only) return null; const M = mats(view.ms, part), q = [eye[0] - M[12], eye[1] - M[13], eye[2] - M[14]], T = v => [M[0] * v[0] + M[1] * v[1] + M[2] * v[2], M[4] * v[0] + M[5] * v[1] + M[6] * v[2], M[8] * v[0] + M[9] * v[1] + M[10] * v[2]]; return [T(q), T(d)]; });
  if (k == null) { if (!more) sel.clear(); } else if (more) sel.has(k) ? sel.delete(k) : sel.add(k); else { sel.clear(); sel.add(k); } dirty = true; draw();
}
const EXT = {
  mat: () => { const s = new Set([...sel].map(k => car.prims[car.bits[k].prim].mat)); car.bits.forEach((e, k) => { if (s.has(car.prims[e.prim].mat)) sel.add(k); }); },
  same: () => { const s = new Set([...sel].map(k => car.bits[k].prim)); car.bits.forEach((e, k) => { if (s.has(e.prim)) sel.add(k); }); },
  box: () => { const b = Glb.box([...sel].map(k => car.bits[k])); car.bits.forEach((e, k) => { if (e.part !== 'none' && Glb.inside(e, b, .02)) sel.add(k); }); },
  twin: () => { for (const k of [...sel]) { const a = car.bits[k]; car.bits.forEach((e, i) => { if (Math.abs(e.lo[0] + a.hi[0]) < .02 && Math.abs(e.hi[0] + a.lo[0]) < .02 && [1, 2].every(q => Math.abs(e.lo[q] - a.lo[q]) < .02 && Math.abs(e.hi[q] - a.hi[q]) < .02)) sel.add(i); }); } }
};
function put(what, v) { const old = []; for (const k of sel) { const e = car.bits[k]; old.push([k, e.part, e.mat]); e[what] = v; } back.push(old); dirty = true; soon(); draw(); }

/* ---------------------------------------------------------------- 右边 */
const btn = (a, v, t, on, x) => '<button data-' + a + '="' + v + '"' + (on ? ' class="' + (on === true ? 'on' : on) + '"' : '') + (x || '') + '>' + t + '</button>';
let shown = ''; function draw() {
  $('#undo').disabled = !back.length; $('#reset').disabled = !car || !car.bits.some(e => e.part !== e.part0 || e.mat !== e.mat0); $('#test').style.display = $('#view').style.display = car ? '' : 'none'; $('#view').innerHTML = [['f', '车头'], ['l', '左侧'], ['r', '右侧'], ['b', '车尾'], ['t', '俯视']].map(q => btn('view', q[0], q[1])).join('');
  $('#test').innerHTML = [['doorFL', '左前门'], ['doorFR', '右前门'], ['doorRL', '左后门'], ['doorRR', '右后门'], ['hood', '机盖'], ['tail', '尾门'], 0, ['drl', '日行灯'], ['low', '近光'], ['high', '远光'], ['turnL', '左转'], ['turnR', '右转'], ['brake', '刹车'], ['back', '倒车'], 0, ['spin', '车轮转'], ['steer', '打方向']].map(q => q ? btn('test', q[0], q[1], !!test[q[0]]) : '<i></i>').join('');
  if (!car) { $('#side').innerHTML = '<section><h2>怎么做</h2><p>1. 打开一个 GLB 车模。<br>2. 看车门、车灯认得对不对，不对的点一下改掉。<br>3. 存到仿真器里试，再导出 .car 文件放进车机的 Download 文件夹。</p></section>'; return; }
  const n = {}, s = [...sel].map(k => car.bits[k]); for (const e of car.bits) n[e.part] = (n[e.part] || 0) + 1; const one = (k) => s.length && s.every(e => e[k] === s[0][k]) ? s[0][k] : '';
  const h = '<section><h2>基本信息</h2><div class=f><label>名字</label><input type=text data-in=name value="' + esc(tpl.name) + '"><label>车长（米）</label><input type=number data-in=length step=.01 min=2 max=8 value="' + car.len.toFixed(2) + '"><label>尾门</label><div class=row style="margin:0">' + [['lift', '往上掀'], ['right', '右边合页'], ['left', '左边合页']].map(q => btn('tail', q[0], q[1], tpl.tail === q[0])).join('') + '</div><label>车头</label><div>' + btn('do', 'flip', '前后反了，调头') + '</div><label>作者</label><input type=text data-in=credit value="' + esc(tpl.credit) + '"><label>出处</label><input type=text data-in=link value="' + esc(tpl.link) + '"></div>' + (note ? '<p>' + esc(note) + '</p>' : '') + '</section>'
    + '<section><h2>零件</h2><div id=parts>' + Object.keys(Glb.PARTS).map(k => btn('part', k, Glb.PARTS[k] + '<small>' + (n[k] || (need.includes(k) ? '没有' : 0)) + '</small>', only === k ? true : need.includes(k) && !n[k] ? 'miss' : '')).join('') + '</div><p>' + (only ? '只显示' + Glb.PARTS[only] + '。再点一次显示全部。' : '点一个部件，单独看它包含了什么。') + '</p></section>'
    + (s.length ? '<section><h2>选中 ' + s.length + ' 块</h2><p>' + (s.length === 1 ? esc(Glb.PARTS[s[0].part] + '，' + Glb.MATS[s[0].mat] + '。原名：' + (car.mats[car.prims[s[0].prim].mat].name || '没有')) : '') + '</p><div class=row>' + btn('ext', 'box', '范围内全选') + btn('ext', 'same', '同一个零件') + btn('ext', 'mat', '同一种材质') + btn('ext', 'twin', '另一侧对称的') + btn('do', 'none', '取消选择') + '</div><div class=lb>属于哪个部件</div><div class=row>' + Object.keys(Glb.PARTS).map(k => btn('put', k, Glb.PARTS[k], one('part') === k)).join('') + '</div><div class=lb>是什么</div><div class=row>' + Object.keys(Glb.MATS).map(k => btn('mat', k, Glb.MATS[k], one('mat') === k)).join('') + '</div></section>' : '<section><h2>改零件</h2><p>在左边点一下零件就选中，按住 Shift 可以多选。拖动转车，滚轮放大。</p></section>')
    + '<section><h2>完成</h2><div class=row>' + btn('do', 'save', '存到仿真器', 'go') + btn('do', 'file', '导出 .car 文件') + '</div><p>导出的文件放进车机的 Download 文件夹，再到「座舱 → 设置 → 我的车」点“导入车模”。</p><div id=bar></div></section>';
  if (h !== shown) { const y = $('#side').scrollTop; $('#side').innerHTML = shown = h; $('#side').scrollTop = y; }
}
/* 出正式文件：去掉看不见的面、减面、算阴影 */
async function finish() { if (busy) return null; busy = 1; try { const id = (tpl.name.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '').slice(0, 24) || 'car') + '-' + key.slice(7, 11), miss = need.filter(k => !car.bits.some(e => e.part === k)); const r = await Glb.build(car, Object.assign({id}, tpl), {lend, say: t => say(t + '…'), max: 120000}); say('做好了：' + Math.round(r.tris / 1000) + ' 千个面，' + (r.file.byteLength / 1048576).toFixed(1) + ' MB' + (miss.length ? '。没有' + miss.map(k => Glb.PARTS[k]).join('、') + '，对应的动作不会动' : '')); return {id, r}; } catch (e) { say(e.message, true); console.error(e); return null; } finally { busy = 0; } }
const b64 = u => new Promise(ok => { const f = new FileReader(); f.onload = () => ok(f.result.slice(f.result.indexOf(',') + 1)); f.readAsDataURL(new Blob([u])); });
const DO = {
  async save() { const x = await finish(); if (!x) return; const u = new Uint8Array(x.r.file), N = 750000; try { for (let at = 0; at < u.length; at += N) { $('#bar').style.width = Math.round(at / u.length * 100) + '%'; await call({act: 'save', kind: 'model', id: x.id, at, data: await b64(u.subarray(at, at + N)), last: at + N >= u.length}); } await call({act: 'web', set: {car: 'my.' + x.id}}); say('已存到仿真器，三块屏都换成这辆车了'); } catch (e) { say(e.message, true); } $('#bar').style.width = 0; },
  async file() { const x = await finish(); if (!x) return; const a = document.createElement('a'); a.href = URL.createObjectURL(new Blob([x.r.file])); a.download = tpl.name.replace(/[\\/:*?"<>|]/g, ' ').trim() + '.car'; a.click(); setTimeout(() => URL.revokeObjectURL(a.href), 60000); },
  async flip() { opt.flip = !opt.flip; if (busy) return; busy = 1; try { await parse(); sel.clear(); back = []; await show(); keep(); say(''); } catch (e) { say(e.message, true); } finally { busy = 0; draw(); } },
  none() { sel.clear(); dirty = true; draw(); }
};
document.body.addEventListener('click', e => {
  const x = e.target.closest('button'); if (!x) return; const d = x.dataset; if (x.id === 'open') { const i = document.createElement('input'); i.type = 'file'; i.accept = '.glb'; i.onchange = () => i.files[0] && i.files[0].arrayBuffer().then(b => open(b, i.files[0].name)); i.click(); return; }
  if (!car || busy) return; if (x.id === 'undo') { for (const q of back.pop() || []) { car.bits[q[0]].part = q[1]; car.bits[q[0]].mat = q[2]; } dirty = true; soon(); return draw(); } if (x.id === 'reset') { back.push(car.bits.map((q, k) => [k, q.part, q.mat])); for (const q of car.bits) { q.part = q.part0; q.mat = q.mat0; } dirty = true; soon(); return draw(); }
  if (d.view) { const v = {f: [2.75, .12], l: [-1.57, .06], r: [1.57, .06], b: [.42, .14], t: [0, 1.3]}[d.view]; to.yaw = cam.yaw + ((v[0] - cam.yaw + Math.PI) % 6.2832 + 6.2832) % 6.2832 - Math.PI; to.pitch = v[1]; } if (d.test) { test[d.test] = !test[d.test]; draw(); } if (d.part) { only = only === d.part ? '' : d.part; sel.clear(); show().then(draw); } if (d.ext) { EXT[d.ext](); dirty = true; draw(); } if (d.put) put('part', d.put); if (d.mat) put('mat', d.mat); if (d.tail) { tpl.tail = d.tail; soon(); draw(); } if (d.do) DO[d.do]();
});
$('#side').addEventListener('change', e => { const k = e.target.dataset.in; if (!k) return; if (k === 'length') { opt.length = Math.max(2, Math.min(8, +e.target.value || 4.8)); if (!busy) { busy = 1; const set = car.bits.map(q => [q.part, q.mat]); parse().then(() => { car.bits.forEach((q, i) => { q.part = set[i][0]; q.mat = set[i][1]; }); return show(); }).then(() => { keep(); say(''); }, x => say(x.message, true)).then(() => { busy = 0; draw(); }); } } else { tpl[k] = e.target.value.trim().slice(0, 200); keep(); } });
addEventListener('keydown', e => { if (/INPUT/.test(e.target.tagName)) return; if (e.key === 'Escape') DO.none(); if (e.ctrlKey && e.key === 'z') $('#undo').click(); });
const M = $('#m'); M.addEventListener('dragover', e => { e.preventDefault(); M.className = 'drop'; }); M.addEventListener('dragleave', () => M.className = ''); M.addEventListener('drop', e => { e.preventDefault(); M.className = ''; const f = e.dataTransfer.files[0]; if (f) f.arrayBuffer().then(b => open(b, f.name)); });

/* ---------------------------------------------------------------- 转和放大 */
const cam = {yaw: 2.4, pitch: .16, dist: 9.4, at: [0, .85, 0], fov: .5, sx: 0, sy: 0, hor: null}, to = Object.assign({}, cam, {at: [0, .85, 0]}); let grab = null;
cv.addEventListener('pointerdown', e => { grab = {x: e.clientX, y: e.clientY, far: 0, b: e.button}; cv.setPointerCapture(e.pointerId); }); cv.addEventListener('contextmenu', e => e.preventDefault());
cv.addEventListener('pointermove', e => { if (!grab) return; const dx = e.clientX - grab.x, dy = e.clientY - grab.y; grab.x = e.clientX; grab.y = e.clientY; grab.far += Math.abs(dx) + Math.abs(dy); if (grab.far < 5) return; if (grab.b || e.ctrlKey) { const k = cam.dist * .00055, c = Math.cos(cam.yaw), s = Math.sin(cam.yaw); to.at[0] -= dx * k * c; to.at[2] += dx * k * s; to.at[1] = Math.max(0, Math.min(2.4, to.at[1] + dy * k)); } else { to.yaw -= dx * .006; to.pitch = Math.max(-.2, Math.min(1.5, to.pitch + dy * .005)); } });
cv.addEventListener('pointerup', e => { const r = cv.getBoundingClientRect(); if (grab && grab.far < 5 && !grab.b) tap(e.clientX - r.left, e.clientY - r.top, e.shiftKey); grab = null; }); cv.addEventListener('wheel', e => { to.dist = Math.max(1.2, Math.min(18, to.dist * (e.deltaY > 0 ? 1.1 : .91))); e.preventDefault(); }, {passive: false});
let last = 0; function frame(t) {
  requestAnimationFrame(frame); const dt = Math.min(.1, (t - last) / 1000); last = t; if (!car || !view.ready || document.hidden) return; const w = Math.round(cv.clientWidth * devicePixelRatio), h = Math.round(cv.clientHeight * devicePixelRatio); if (cv.width !== w || cv.height !== h) { cv.width = w; cv.height = h; }
  const f = 1 - Math.exp(-dt / .07), g = 1 - Math.exp(-dt / .16); for (const k of ['yaw', 'pitch', 'dist']) cam[k] += (to[k] - cam[k]) * f; for (let i = 0; i < 3; i++) cam.at[i] += (to.at[i] - cam.at[i]) * f; Object.assign(view.cam, cam); for (const k in view.open) view.open[k] += ((test[k] ? 1 : 0) - view.open[k]) * g; for (const k in view.lamp) view.lamp[k] = test[k] ? 1 : 0; const on = Math.floor(t / 360) % 2; view.lamp.turnL *= on; view.lamp.turnR *= on; if (test.brake) view.lamp.tail = 1; if (test.spin) view.spin += dt * 6; view.steer += ((test.steer ? .45 : 0) - view.steer) * g; view.look.paint = tpl.paint; view.draw(t / 1000);
}
requestAnimationFrame(frame); draw();
