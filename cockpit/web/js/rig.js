/* 能转能放大的三维车：中控“车辆”页的左边，手机上在最上面。开了门自动转过去看，手指能转能放大。没变就不画。
   Rig(放哪儿) 返回 {show(要不要), frame(现在几毫秒，返回动没动), set(画面设置), see(看哪边), wrapSee(车衣贴哪儿)}。第一次显示时才去开三维 */
'use strict';
function Rig(host) {
  const TAU2 = Math.PI * 2, D2 = Math.PI / 180, me = {on: false, mode: 'auto'}, mk = (t, c) => { const e = document.createElement(t); e.className = c; host.appendChild(e); return e; };
  host.classList.add('rig'); const hold = mk('div', 'hold'), cv = document.createElement('canvas'), tags = mk('div', 'tags'), head = mk('div', 'rhead'), spd = mk('div', 'rspd'), foot = mk('div', 'rfoot'); cv.className = 'c'; hold.appendChild(cv);
  foot.innerHTML = '<div class=rview></div><div class=rinfo></div>'; const views = foot.firstChild, info = foot.lastChild;
  const LOOK = {sky: '#667f98', hor: '#dce6f0', gnd: '#1b2026', key: '#fffaf2', keyDir: [-.48, .78, .42], box: 1.55, exposure: 1.06, shadow: 1};
  let car = null, dress = null, load = null, face = cv, hand = -1e9, xray = 0, set = null, last = 0, textAt = 0, tagAt = 0, bad = ''; const cam = {yaw: .7, pitch: .13, dist: 9.6, at: [0, .92, 0], fov: .5, hor: null, sx: 0, sy: .16}, to = Object.assign({}, cam);
  const VIEWS = [['auto', '自动'], ['front', '车头'], ['left', '左侧'], ['right', '右侧'], ['back', '车尾'], ['top', '俯视'], ['xray', '底盘']], POSE = {front: [2.75, .1], left: [-1.57, .05], right: [1.57, .05], back: [.42, .12], top: [.0, 1.25], xray: [.8, .42]};
  const near = (a, b) => a + ((b - a + Math.PI) % TAU2 + TAU2) % TAU2 - Math.PI, mark = () => Array.from(views.children).forEach(b => { b.className = b.dataset.v === me.mode ? 'on' : ''; });
  views.innerHTML = VIEWS.map(v => '<button data-v=' + v[0] + '>' + v[1] + '</button>').join(''); views.onclick = e => { if (e.target.dataset.v) { seen = ''; me.see(e.target.dataset.v); } };
  me.see = v => { me.mode = v; hand = -1e9; if (POSE[v]) { to.yaw = near(cam.yaw, POSE[v][0]); to.pitch = POSE[v][1]; to.dist = v === 'top' ? 13 : 9.6; } mark(); };
  /* 调车衣、装改装件时转到看得见的那一面。自己点了别的视角就不动 */
  let seen = ''; const turn = v => { if (me.mode === 'auto' || me.mode === 'free' || me.mode === seen) me.see(seen = v); };
  me.wrapSee = h => turn(h === 'hood' ? 'front' : h === 'tile' ? 'back' : 'left');
  me.modSee = k => turn('bvln'.indexOf(k) >= 0 ? 'front' : k === 'h' ? 'back' : k === 'r' ? 'top' : k === 's' || k === 'a' ? 'right' : 'left');
  /* 手指：一根转，两根放大 */
  const pts = {}; let gap = 0, vel = 0; const free = () => { if (me.mode === 'auto') { me.mode = 'free'; mark(); } }, zoom = k => { to.dist = Math.max(5.4, Math.min(16, to.dist * k)); };
  hold.addEventListener('pointerdown', e => { pts[e.pointerId] = [e.clientX, e.clientY]; hold.setPointerCapture(e.pointerId); gap = 0; vel = 0; free(); });
  hold.addEventListener('pointermove', e => { const p = pts[e.pointerId]; if (!p) return; const dx = e.clientX - p[0], dy = e.clientY - p[1], k = Object.keys(pts), z = 1100 / Math.max(500, hold.clientWidth); p[0] = e.clientX; p[1] = e.clientY; hand = performance.now(); if (k.length === 1) { to.yaw -= dx * .006 * z; vel = -dx * .006 * z; to.pitch = Math.max(.02, Math.min(1.4, to.pitch + dy * .005 * z)); } else { const a = pts[k[0]], b = pts[k[1]], g = Math.sqrt((a[0] - b[0]) * (a[0] - b[0]) + (a[1] - b[1]) * (a[1] - b[1])); if (gap) zoom(gap / g); gap = g; } });
  const up = e => { delete pts[e.pointerId]; gap = 0; }; hold.addEventListener('pointerup', up); hold.addEventListener('pointercancel', up); hold.addEventListener('wheel', e => { zoom(e.deltaY > 0 ? 1.08 : .926); hand = performance.now(); free(); e.preventDefault(); }, {passive: false}); hold.addEventListener('dblclick', () => me.see('auto'));
  function open() {
    if (car || bad) return; try { face = Soft.view(cv, true); face.style.width = face.style.height = ''; car = Car3D(cv); if (!car) throw new Error('这台机器的网页内核不支持三维'); dress = Wrap(car, '/'); load = CarFile('/', car, () => 0, (id, e) => Sheet.say('车模打不开：' + e.message)); } catch (e) { car = null; bad = e.message; hold.innerHTML = '<p class=rbad>三维车显示不了：' + Sheet.esc(e.message) + '</p>'; }
  }
  function size() { const q = Soft.three ? .5 : 1, w = Math.round(hold.clientWidth * q), h = Math.round(hold.clientHeight * q); if (cv.width !== w || cv.height !== h) { cv.width = w; cv.height = h; } }
  const SIDE = {doorFL: -2.25, doorRL: -.95, doorFR: 2.25, doorRR: .95, tail: .5, hood: 2.75};
  /* 自动：站在车后侧方，开了哪扇门就转到哪一边 */
  function shoot(D, dt, now) {
    const idle = !Object.keys(pts).length; if (me.mode === 'free' && now - hand > 25000 && idle) { me.mode = 'auto'; mark(); }
    if (me.mode === 'auto') { const o = Object.keys(D.doors).find(k => D.doors[k]); to.yaw = near(cam.yaw, o ? SIDE[o] : .7); to.pitch = o ? .14 : .13; to.dist = 9.6; } else if (idle) { if (Math.abs(vel) > .0005) { to.yaw += vel; vel *= .93; } else vel = 0; }
    const f = 1 - Math.exp(-dt / (me.mode === 'free' ? .07 : .5)); for (const k of ['yaw', 'pitch', 'dist']) { const e = to[k] - cam[k]; cam[k] = Math.abs(e) < .002 ? to[k] : cam[k] + e * f; } const top = Math.max(0, Math.min(1, (cam.pitch - .3) / .7)); /* 画面横着能放下几米：手机上字挤，车小一点 */ cam.fov = 2 * Math.atan((Sheet.phone ? 8.6 : 7.3) * hold.clientHeight / hold.clientWidth / 9.6 / 2 * (1 + top * .25)); cam.sy = .16 + .1 * top; Object.assign(car.cam, cam);
  }
  const TAGS = {}, tag = (k, c) => { let e = TAGS[k]; if (!e) { e = TAGS[k] = document.createElement('div'); e.className = 'tag ' + (c || ''); tags.appendChild(e); e.k = ''; } return e; }, putTag = (e, p, html, on) => { if (e.k !== html) { e.innerHTML = html; e.k = html; } const v = on && p ? 1 : 0; if (e.v !== v) { e.style.opacity = v; e.v = v; } if (v) e.style.transform = 'translate(' + Math.round(p[0]) + 'px,' + Math.round(p[1]) + 'px) translate(-50%,-50%)'; };
  const NM = {doorFL: ['左前门', -1.15, 1.5, -.3], doorFR: ['右前门', 1.15, 1.5, -.3], doorRL: ['左后门', -1.15, 1.5, .75], doorRR: ['右后门', 1.15, 1.5, .75], tail: ['尾门', 0, 2.15, 2.4], hood: ['机盖', 0, 1.7, -1.9]};
  function three(D, dt, now) {
    if (!car || !car.ready) return false; size(); shoot(D, dt, now); Object.assign(car.look, LOOK, {paint: set && set.paint || null});
    for (const k in D.open) car.open[k] = D.open[k]; for (const k in D.lamp) car.lamp[k] = D.lamp[k]; car.steer = -D.wheelDeg * D2; car.pose(D, D.real > 3); const e = (me.mode === 'xray' ? 1 : 0) - xray; xray = Math.abs(e) < .004 ? xray + e : xray + e * Math.min(1, dt / .25);
    car.mods = set && set.mods || ''; car.xray = xray; car.lock = {F: D.lockF ? 1 : 0, C: D.all4 ? 1 : 0, R: D.lockR ? 1 : 0}; car.drive.engine = D.engOn ? 1 : 0; car.drive.motor = D.pwr != null ? Math.min(1, Math.abs(D.pwr) / 60) : 0; car.wheelTint = D.tyre.map(q => q.bad); const moved = car.draw(); if (moved) { if (face.push) face.push(); } else if (now - tagAt < 200) return false; tagAt = now;
    const m = car.meta, ax = Array.isArray(m.axle) ? m.axle : [-m.axle, m.axle], still = !(D.real > 3); for (let i = 0; i < 4; i++) { const y = D.tyre[i], s = i % 2 ? 1 : -1, front = i < 2, vis = s * Math.sin(cam.yaw) > -.35, e = tag('t' + i), p = car.project([s * (m.track + .95), .42, ax[front ? 0 : 1] + (front ? -.25 : .25)]); e.className = 'tag' + (y.bad ? ' bad' : ''); putTag(e, p, '<b>' + (y.p == null ? '--' : y.p.toFixed(1)) + '</b>' + (y.t == null ? '' : '<small>' + y.t + '°</small>'), still && y.p != null && (vis || cam.pitch > .7)); }
    putTag(tag('rear', 'door'), D.rear == null ? null : car.project([0, .15, 2.55 + Math.min(2.5, D.rear / 100) / 2]), D.rear == null ? '' : (D.rear / 100).toFixed(1) + ' m', D.revs && D.rear != null); for (const k in NM) { const n = NM[k]; putTag(tag(k, 'door'), car.project([n[1], n[2], n[3]]), n[0] + '开着', D.doors[k]); } return moved;
  }
  const n0 = (v, d) => v == null ? '--' : v.toFixed(d || 0), was = {}, put = (e, k, h) => { if (was[k] !== h) { was[k] = h; e.innerHTML = h; } }, AVM = {front: '前', rear: '后', left: '左', right: '右'};
  /* 左上角的车况、右上角的车速、底下一排数 */
  function text(D) {
    const b = [], ac = D.acOn || D.acRearOn; if (D.live) { if (D.lock != null) b.push(D.lock ? '已上锁' : '没上锁'); if (D.mode) b.push(D.mode); if (D.four) b.push(D.four); if (D.hyb) b.push(D.hyb); if (D.engOn) b.push('发动机在转'); if (D.steerHeat) b.push('方向盘加热开'); if (ac) b.push('空调' + (D.acOn && D.acFan > 0 ? ' ' + D.acFan + ' 档' : '开')); if (D.avmOn) b.push('环视' + (AVM[D.avmView] || '开')); if (D.wins && D.wins.length) b.push((D.wins.length > 3 ? '四扇' : D.wins.join('、')) + '窗开着'); if (D.roof) b.push('天窗开着'); }
    put(head, 'h', '<h1>' + Sheet.esc(me.name ? me.name() : '') + '</h1><p>' + (D.live ? b.map(t => '<b>' + t + '</b>').join('') : '没有实车数据') + '</p>' + (D.demo ? '<p class=demo>演示数据</p>' : D.warn.length ? '<p class=w>' + D.warn.slice(0, 3).join('　') + '</p>' : ''));
    put(spd, 's', D.live ? '<b>' + D.kmh + '</b><span>km/h</span><i>' + (D.gear || '') + (D.gearN || '') + '</i>' : '');
    const E = D.el, O = D.ot, no = t => t.replace('-', ''), wide = (l, v, u, s) => '<div class=wide><label>' + l + '</label><b>' + v + '</b><small>' + u + '</small>' + (s ? '<small>' + s + '</small>' : '') + '</div>';
    /* 混动开着时转速和电功率都在，能量输出写在旁边；别的时候只有一块表 */
    const power = D.split ? wide('转速', D.rp.text, 'rpm') + wide(E.word || '电功率', E.word ? no(E.text) : E.text, 'kW', O.on ? (O.text[0] === '-' ? '回收 ' : '输出 ') + no(O.text) + '%' : '') : wide(D.pw.name, D.pw.text, D.pw.u);
    const bar = (v, c) => '<div class=bar><i style="width:' + (v || 0) + '%;background:' + c + '"></i></div>', old = D.faded ? ' class=old' : '';
    put(info, 'i', '<div' + old + '><label>油</label><b>' + n0(D.fuel) + '</b><small>%</small><small>' + n0(D.dte) + ' km</small>' + bar(D.fuel, D.fuel <= 10 ? 'var(--no)' : 'var(--ac)') + '</div><div' + old + '><label>电</label><b>' + n0(D.soc) + '</b><small>%</small><small>' + n0(D.ev) + ' km</small>' + bar(D.soc, D.soc <= 10 ? 'var(--no)' : 'var(--ok)') + '</div><div' + old + '><label>总续航</label><b>' + n0(D.range) + '</b><small>km</small></div>' + power + '<div class="wide' + (D.faded ? ' old' : '') + '"><label>总里程</label><b>' + n0(D.odo) + '</b><small>km</small></div>');
  }
  me.set = s => { set = s; }; /* 第一次打开三维要一会儿，先让这一页的字出来 */
  let soon = 0; me.show = on => { me.on = on; host.style.display = on ? '' : 'none'; if (!on) return; last = 0; if (!car && !bad && !soon) soon = requestAnimationFrame(() => setTimeout(() => { soon = 0; if (me.on) open(); }, 0)); };
  me.frame = function (now, D) {
    /* 手指转着时跟着屏走，平时一秒最多三十次 */
    const hands = Object.keys(pts).length > 0 || !!vel; if (!me.on || document.hidden || !hands && now - last < 30) return false; const dt = Math.min(.1, (now - last) / 1000 || .016); last = now;
    if (set && car) { load(set.car || 'tank400'); dress(set); } const moved = three(D, dt, now); if (now - textAt > 200) { textAt = now; text(D); } return moved || hands;
  };
  mark(); host.style.display = 'none'; return me;
}
