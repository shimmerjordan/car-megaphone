/* 一块屏的画面，从下往上叠：会动的背景（默认关着，是一段循环的小视频）、只挪位置的几块（充电画面、自己的照片）、整屏的一张（不动的底子加慢变的字）、三维车、压在车上的字、会动的小块、自绘的组件。仪表和 HUD 都用它。
   规矩只有一条：看得见的东西变了才画。车停着没事的时候，一笔都不画。
   仪表可以只用主题，也可以在主题上、背景上或者透明底上摆组件；HUD 只有组件。 */
'use strict';
const THEMES = {};
function Theme(id, d) { d.id = id; THEMES[id] = d; }
const ART = 'web/art/';
/* 空走一遍：不真画，只把每一笔写下来，交回一串字。两次一样，画出来就一样 */
function Tape() {
  const g = document.createElement('canvas').getContext('2d'), RUN = {save: 1, restore: 1, measureText: 1, createLinearGradient: 1, createRadialGradient: 1}, ids = new WeakMap(), fn = {}; let l = [], n = 0;
  const name = v => { if (v === null || typeof v !== 'object') return v; let i = ids.get(v); if (!i) ids.set(v, i = ++n); return '#' + i + (v.k || ''); };
  const call = k => function () {
    l.push(k); for (let i = 0; i < arguments.length; i++) l.push(name(arguments[i])); if (!RUN[k]) return; const r = g[k].apply(g, arguments); if (k[0] !== 'c') return r;
    /* 渐变每次都是新的，认它的颜色，不认它自己 */
    ids.set(r, 'g'); const add = r.addColorStop; r.addColorStop = (a, c) => { l.push(a, c); add.call(r, a, c); }; return r;
  };
  const me = new Proxy(g, {get: (o, k) => typeof o[k] === 'function' ? fn[k] || (fn[k] = call(k)) : o[k], set: (o, k, v) => { l.push(k, name(v)); o[k] = v; return true; }});
  return f => { l = []; f(me); return l.join(); };
}
function Stage(host, which, opt) {
  opt = opt || {}; const hud = which === 'hud', W = hud ? 480 : 1920, H = hud ? 240 : 720, base = opt.base || '/', D = Live.D, me = {which, W, H, fps: 0, host, D, set: {}, view: 'drive', edit: !!opt.edit, fine: hud && opt.edit ? 2 : 1, sweep: 0, boot: 1, draws: 0, idle: false, charging: false, wallError: ''};
  const el = (t, c) => { const e = document.createElement(t); e.className = c; e.style.position = 'absolute'; e.style.left = e.style.top = '0'; host.appendChild(e); return e; }, cv = (c, w, h) => { const e = el('canvas', c); e.width = w || 16; e.height = h || 16; return e; }, log = t => { if (window.Bridge && Bridge.log) Bridge.log(t); };
  const ask = (n, v) => { if (!me.edit && window.Bridge && Bridge[n]) Bridge[n](v); };
  host.style.cssText += ';position:relative;z-index:0;width:' + W + 'px;height:' + H + 'px;overflow:hidden';
  const reelEl = el('div', 'reel'), flowEl = el('div', 'flow'), pageEl = cv('page'), glEl = cv('gl'), overEl = cv('over'), bitsEl = el('div', 'bits');
  const pageV = Soft.view(pageEl, false, true), glV = Soft.view(glEl, true), overV = Soft.view(overEl), put = v => { if (v.push) v.push(); me.draws++; };
  const board = me.board = Board(host, me), TW = hud ? 40 : 104, TH = hud ? 16 : 20, tagEl = cv('tag', TW, TH), tagV = Soft.view(tagEl);
  reelEl.style.cssText = 'position:absolute;left:0;top:0;width:' + W + 'px;height:' + H + 'px;overflow:hidden;display:none'; pageV.style.display = glV.style.display = overV.style.display = tagV.style.display = 'none'; tagV.style.zIndex = 60; tagV.style.left = hud ? '170px' : (W - TW) / 2 + 'px'; tagV.style.top = hud ? '58px' : '100px';
  const pad = document.createElement('canvas'), gb = pad.getContext('2d'), gp = pageEl.getContext('2d'), go = overEl.getContext('2d'), tape = Tape(); let car = null, dress = null, th = null, L = null, bg = 'none', file = null, cuts = [], cutKey = '', themeKey = '', ok = false, used = {}; const imgs = {};
  const img = (src, f) => { if (imgs[src]) { if (imgs[src].ok) f(imgs[src]); else imgs[src].wait.push(f); return; } const i = new Image(); i.wait = [f]; imgs[src] = i; i.onload = () => { i.ok = true; i.wait.forEach(g => g(i)); }; i.onerror = () => { log('图片打不开 ' + src); i.wait.forEach(g => g(null)); delete imgs[src]; }; i.src = base + src; };
  /* dials：主题自己的表也画；scenic：主题的背景要画；face：底子上画的是哪种表，变了要重画底子 */
  const face = () => D.pw.id + D.split, dials = () => !hud && bg === 'theme', scenic = () => dials() || !hud && bg === 'scene', pick = v => typeof v === 'function' ? v(D, me) : v, reel = () => scenic() && !!th && !!th.photo && me.set.photoSrc === 'list' && (me.set.mediaList || []).length > 0;

  /* ---- 图片、视频、摄像头。车机上它们在网页底下，网页让出位置；编辑时画个样子代替 */
  const place = r => { const k = hud ? me.set.hudZoom || 1 : 1, dx = hud ? me.set.hudX || 0 : 0, dy = hud ? me.set.hudY || 0 : 0; return [Math.round((r.x - W / 2) * k + W / 2 + dx), Math.round((r.y - H / 2) * k + H / 2 + dy), Math.round(r.w * k), Math.round(r.h * k)]; }, solid = () => !hud && bg !== 'none';
  const deck = window.MediaDeck ? MediaDeck(which, base, {edit: me.edit, place, changed: () => { looked = 0; }}) : null, unseen = () => document.hidden || !!window.held;
  /* 没人看了（屏灭了、窗口藏起来了）：解码器和摄像头都让出来，看得见了再打开 */
  me.rest = () => { ft = looked = 0; if (deck) deck.pause(unseen()); if (unseen() && camKey) { camKey = ''; ask('cam', ''); } }; if (document.addEventListener) document.addEventListener('visibilitychange', me.rest);
  let lead = 0; function syncMedia() {
    if (!deck) return; const cams = board.all('cam'), l = board.all('media').map(o => Object.assign({host: o.box, z: o.i, solid: solid(), over: cams.some(c => c.i < o.i)}, o.q)), own = loop(), r = own && dials() && th.scene || {x: 0, y: 0, w: W, h: H}; lead = own || reel() ? 1 : 0;
    reelEl.style.display = lead ? '' : 'none'; if (lead) { for (const [k, v] of [['left', r.x], ['top', r.y], ['width', r.w], ['height', r.h]]) reelEl.style[k] = v + 'px'; l.unshift({host: reelEl, x: r.x, y: r.y, w: r.w, h: r.h, z: -1, solid: true, own}); }
    deck.sync(l, me.set.mediaList || [], {sec: me.set.mediaSec, ver: me.set.mediaVer, dim: hud ? me.set.hudDim : 1, at: hud ? place({x: 0, y: 0, w: W, h: H}) : 0, old: me.set.videoOld === true, paused: unseen()});
  }
  const seat = {left: '左侧', right: '右侧', front: '前面', rear: '后面'}, camSay = {}; window.camState = (slot, t) => { camSay[slot] = t; looked = 0; }; let camKey = '', looked = 0, stale = true;
  function fake(o) {
    o.fake = (g, w, h) => { Factory.road(g, w, h, {run: D.run}, D.t); const f = Math.min(24, h * .12); P2.t(g, (seat[(o.q.p || {}).seat] || '左侧') + '摄像头', w / 2, h * .16, f, '#fff', {line: ['rgba(0,0,0,.6)', 4]}); };
  }
  function natives() {
    const cams = board.all('cam'), live = deck ? deck.live() : -1, films = board.all('media'); films.forEach((o, i) => { o.on = live >= 0 && live - lead === i; }); reelEl.style.background = reel() && live !== 0 ? '#000' : ''; const r = !!lead && !reel() && deck.shown(); if (r !== rolling) { rolling = r; stale = true; }
    cams.forEach((o, i) => { if (me.edit) { if (!o.fake) fake(o); o.stamp = '' + Math.floor(D.t * 2); return; } const s = camSay[i]; o.on = s === ''; board.hint(o, s == null ? (window.Bridge && Bridge.cam ? '正在打开摄像头' : '车机上才有摄像头') : s); });
    if (!me.edit) { const s = cams.length ? JSON.stringify(cams.map((o, i) => { const r = place(o.q), z = solid(); return {slot: i, seat: (o.q.p || {}).seat || 'left', x: r[0], y: r[1], w: r[2], h: r[3], opacity: z ? 100 : o.q.a, feather: z ? 0 : o.q.f, sides: o.q.fs || '', z: o.i}; })) : ''; if (s !== camKey && !unseen()) { camKey = s; for (const k in camSay) delete camSay[k]; ask('cam', s); } }
    return board.under();
  }
  /* 谁亮着、洞开在哪、画的是哪种表。一秒看十次就够，不用每帧看 */
  function look(t0) {
    if (looked && t0 - looked < 90 && !opt.now) return; looked = t0; const f = face(); if (f !== unit) { unit = f; stale = true; }
    const l = natives(), k = JSON.stringify(l.map(n => [n.i, n.x, n.y, n.w, n.h, n.a, n.f, n.fs])); if (k !== cutKey) { cutKey = k; cuts = l; clip(); again(); }
  }

  /* ---- 会动的背景，默认关着：电脑上先画好的几秒循环片（web/loop），当视频放，垫在网页底下，不占网页的时间。
     画面还没出来、带不动、或者组件要放视频（一块屏同时只放一个）的时候，是那张不动的画。自己的照片没法先画好，主题里的 flow 来挪 */
  let rolling = false, tired = 0, tries = 0, lag = 0, late = 0, bootAt = 0; const wallDef = () => scenic() && th && th.wall && !reel() ? pick(th.wall) : null;
  const films = () => { const l = me.set.mediaList || []; return board.all('media').some(o => { const one = l.filter(q => q.n === (o.q.p || {}).file); return (one.length ? one : l).some(q => q.k === 'v'); }); };
  const lively = () => scenic() && !!th && me.set.motion === true && !tired && !me.edit && !opt.now && !reel(), loop = () => lively() && pick(th.loop) && !films() ? '@' + th.id : '';
  /* 0 没有整屏的背景，1 只有不动的画，2 打开开关就能动 */
  me.moving = () => th && (th.loop || th.drift) ? 2 : th && th.wall ? 1 : 0;
  /* 车机两秒报一次视频跟不跟得上。一直慢，就停在不动的画上；过五分钟再试，三次都不行就不试了 */
  me.film = f => { late = rolling && f && f.fps < f.want * .7 ? late + 1 : 0; if (late > 4) tire('一秒只放出 ' + f.fps + ' 帧'); };
  function tire(why) { tired = performance.now(); tries++; lag = late = 0; me.wallError = '车机带不动。关掉再打开，可以重试'; log('背景动起来太慢，' + why + '，换成不动的'); restart(); }
  function restart() { syncMedia(); pieces(); again(); }

  /* ---- 不动的底子：底图、压暗、边框、主题画的表盘。画在 pad 里，不直接上屏 */
  let fresh = false, frame = null, unit = '', wait = 0, turn = 0;
  function still() {
    const g = gb, on = bg === 'black' || scenic(), all = dials(), s = me.scene, d = wallDef(), q = th.scene; stale = false; fresh = on; slowKey = ''; pageV.style.display = on ? '' : 'none'; for (const c of [pad, pageEl]) if (c.width !== (on ? W : 16)) { c.width = on ? W : 16; c.height = on ? H : 16; } if (!on) return; g.clearRect(0, 0, W, H);
    if (bg === 'black') { g.fillStyle = '#000'; g.fillRect(0, 0, W, H); } else if (s && !rolling && !reel() && !(flow && flow.back)) {
      if (d || !all) { const k = Math.max(W / s.width, H / s.height) / (1 - 2 * (d && d.over || 0)); g.drawImage(s, (W - s.width * k) / 2, (H - s.height * k) / 2, s.width * k, s.height * k); } else g.drawImage(s, q.x, q.y, q.w, q.h);
    }
    if (all && th.wall && me.set.wallDim) { g.fillStyle = 'rgba(0,0,0,' + me.set.wallDim + ')'; g.fillRect(0, 0, W, H); }
    if (all) { if (frame) g.drawImage(frame, 0, 0, W, H); if (th.base) { g.save(); th.base(g, D, me); g.restore(); } }
  }
  function clip() { const l = reel() ? cuts : []; reelEl.style.clipPath = l.length ? 'polygon(evenodd,0 0,' + W + 'px 0,' + W + 'px ' + H + 'px,0 ' + H + 'px,0 0' + l.map(m => ',' + [[m.x, m.y], [m.x, m.y + m.h], [m.x + m.w, m.y + m.h], [m.x + m.w, m.y], [m.x, m.y]].map(p => p[0] + 'px ' + p[1] + 'px').join() + ',0 0').join('') + ')' : ''; }

  /* ---- 慢变的字。平时比一下 key，每秒再空走一遍，真的有一笔不一样才重画 */
  let slowKey = '', slowAt = 0, slowWas = '', read = 0; const words = g => { g.save(); if (th.slow) th.slow(g, D, me); g.restore(); warm(g); };
  function slow(t0) {
    if (slowKey && t0 - read < 80) return; read = t0; const k = (th.key || P2.key)(D, me) + '|' + me.view; if (k === slowKey && t0 - slowAt < 1000) return; slowKey = k; slowAt = t0; const n = tape(words); if (n !== slowWas) { slowWas = n; fresh = true; }
  }
  /* 底子和字合成整屏的一张：车机合成画面时，整屏的画布每多一张都慢一截。压在车上的那块字另外放，和车一样大，盖在车上面 */
  let over = null;
  function lift(b) { if (b === over) return; over = b; stale = true; overV.style.display = b ? '' : 'none'; overEl.width = b ? b[2] : 16; overEl.height = b ? b[3] : 16; if (b) { overV.style.left = b[0] + 'px'; overV.style.top = b[1] + 'px'; } }
  function page() {
    const holes = (g, x, y) => cuts.forEach(n => Fade.cut(g, n, x, y)); fresh = false; gp.clearRect(0, 0, W, H); gp.drawImage(pad, 0, 0); if (dials()) words(gp);
    if (over) { const [x, y, w, h] = over; gp.clearRect(x, y, w, h); gp.drawImage(pad, x, y, w, h, x, y, w, h); go.save(); go.clearRect(0, 0, w, h); go.translate(-x, -y); words(go); go.restore(); holes(go, x, y); put(overV); } holes(gp, 0, 0); put(pageV);
  }
  /* 主题上：方向盘加热开着时亮一个小标 */
  function warm(g) { if (!D.steerHeat) return; const x = 1326, y = 586; P2.pill(g, x, y, 84, 28, 'rgba(18,14,10,.78)', 'rgba(255,154,46,.78)', 1.4, 14); P2.icon(g, 'steerHeat', x - 26, y, 18, '#ff9a2e'); P2.t(g, '加热', x + 12, y + 1, 15, '#ffd7a3'); }

  /* ---- 会动的小块：指针、车速、横条，每块一张刚好装得下的小画布。主题里写 {box: [x, y, 宽, 高], key, draw}，坐标还是整块屏的；
     key(D, S) 是取整以后写成的字，没变就不画，空的是现在不用显示 */
  let bits = [], flow = null, level = null;
  function pieces() {
    bitsEl.innerHTML = flowEl.innerHTML = ''; flow = scenic() && th.flow && (!th.drift || lively()) ? th.flow(flowEl, D, me) : null; level = null; if (flow && flow.back && me.scene) flow.back(me.scene); bits = (dials() && pick(th.fast) || []).map(p => { const c = document.createElement('canvas'), b = p.box; c.width = b[2]; c.height = b[3]; c.style.cssText = 'position:absolute;display:none;left:' + b[0] + 'px;top:' + b[1] + 'px'; bitsEl.appendChild(c); return {p, g: c.getContext('2d'), v: Soft.view(c), k: ''}; });
  }
  function moves() {
    for (const b of bits) {
      const p = b.p, [x, y, w, h] = p.box; let k = p.key(D, me); if (k && me.sweep > 0) k += '|' + me.sweep.toFixed(3); if (k === b.k) continue; if (!k !== !b.k) b.v.style.display = k ? '' : 'none'; b.k = k; if (!k) continue;
      const f = g => { g.save(); g.clearRect(0, 0, w, h); g.translate(-x, -y); p.draw(g, D, me); g.restore(); cuts.forEach(n => Fade.cut(g, n, x, y)); }; if (b.v.each) { b.v.each(f); me.draws++; } else { f(b.g); put(b.v); }
    }
  }
  /* 页面底下只挪位置的几块。充电画面里电在走才挪，不走的时候，电量变了再摆一次 */
  function run() { const s = !me.charging || D.chg.flow ? D.dt : 0; if (!flow || !s && D.soc === level) return false; level = D.soc; flow(s, D); return true; }
  /* 全部重画一遍：洞变了，字体刚装好 */
  const again = () => { stale = true; for (const b of bits) b.k = b.k && '?'; };

  /* ---- 三维车 */
  function carOn(box, item, i) {
    if (!box) { glV.style.display = 'none'; me.box = null; return; } glV.style.display = ''; glV.style.left = box[0] + 'px'; glV.style.top = box[1] + 'px'; glV.style.width = box[2] + 'px'; glV.style.height = box[3] + 'px'; glV.style.zIndex = item ? 10 + i : ''; Fade.css(glV, item); me.box = box;
    const k = Soft.three ? .5 : me.edit ? .5 * me.fine * me.fine : 1, w = Math.round(box[2] * k), h = Math.round(box[3] * k); if (glEl.width !== w || glEl.height !== h) { glEl.width = w; glEl.height = h; }
    if (!car) try { car = me.car = Car3D(glEl, {gl: opt.gl}); if (car) { dress = Wrap(car, base); car.onready = () => dress(me.set); file = CarFile(base, car, () => 0, (id, e) => log('车模打不开 ' + id + '：' + e.message)); } } catch (e) { car = null; log('三维画面打不开：' + e.message); me.glError = e.message; } if (car) file(me.set.car || 'tank400');
  }
  function dress3d() {
    const o = board.find('car3d'), q = o && o.q, t = !o && dials() && th.car; lift(t ? t.box : null); if (o) carOn([q.x, q.y, q.w, q.h], q, o.i); else carOn(t && t.box); if (!car) { if (o) board.hint(o, '三维画面打不开'); return; } if (!o && !t) return;
    const c = o && hud ? Parts.look(L.skin, (q.p || {}).c || L.c, hud) : null, l = c ? {style: 'holo', line: c.ac, fill: .9, sky: '#0a2a3a', hor: c.ac, gnd: '#04121a', keyDir: [-.4, .6, .6], shadow: 0, box: 1} : o ? bg === 'scene' && th.car && th.car.look || {sky: '#4a6078', hor: '#c3d2e0', gnd: '#20262c', keyDir: [.45, .75, .4]} : t.look || {}; Object.assign(car.look, LOOK0, {mats: {}}, l); if (me.set.paint && !hud && !l.paint) car.look.paint = me.set.paint; car.mods = me.set.mods || '';
  }
  /* 换成没有车的画面三十秒以后，网格和贴图还给显卡（二十到四十兆），再用到时重新读。充电画面只是临时的，不算 */
  let away = 0; function park3d(t0) { if (!car || me.box || me.charging) { away = 0; return; } if (!away) away = t0; else if (away > 0 && t0 - away > 30000) { away = -1; file(''); car.free(); glEl.width = glEl.height = 16; } }
  const LOOK0 = {style: 'real', sky: '#8fa6bd', hor: '#d9e2ea', gnd: '#4a4d50', key: '#ffffff', keyDir: [-.45, .75, .35], box: 1.5, exposure: 1, shadow: 1, line: '#58e0ff', fill: 1, paint: null, outline: 0};
  /* 镜头站着不动。开了哪扇门就转到哪一边，关上再转回来，转完又停住。框换了地方就直接摆好，不转 */
  const SIDE = {doorFL: -2.25, doorRL: -.95, doorFR: 2.25, doorRR: .95, tail: .5, hood: 2.75}, VIEW = {fl: -2.5, fr: 2.5, side: 1.571, back: 0}; let cam = null, from = null, to = null, toKey = '', turnAt = 0, carAt = 0, spot = '';
  function shoot(t0, c) {
    const open = Object.keys(D.doors).find(k => D.doors[k]), n = Object.assign({yaw: .52, pitch: hud ? .14 : .1, dist: 13.5, away: 0, hor: hud ? .28 : .42}, c, me.set.carView in VIEW ? {yaw: VIEW[me.set.carView]} : null, open ? {yaw: SIDE[open]} : null), k = JSON.stringify([n, me.box]);
    /* 没定视角大小的自动取：近处的车轮不出下沿，车身横过来也放得下 */
    if (k !== toKey) { toKey = k; if (!n.fov) { const dn = n.dist * Math.cos(n.pitch) - 2.5, h = n.dist * Math.sin(n.pitch) + 1.15; n.fov = 2 * Math.atan(Math.max(h / (1 - n.hor) / dn, 6.3 * me.box[3] / me.box[2] / n.dist) / 2); } const b = me.box.join(); from = cam && !opt.now && b === spot ? cam : null; spot = b; to = n; turnAt = t0; }
    const u = from ? Math.min(1, (t0 - turnAt) / 900) : 1, e = u * u * (3 - 2 * u); if (u === 1) { from = null; cam = to; } else { cam = Object.assign({}, to); for (const k of ['pitch', 'dist', 'away', 'fov', 'hor']) cam[k] = from[k] + (to[k] - from[k]) * e; cam.yaw = from.yaw + (((to.yaw - from.yaw + Math.PI) % TAU + TAU) % TAU - Math.PI) * e; } Object.assign(car.cam, cam, {at: [Math.sin(cam.yaw) * cam.away, .95, Math.cos(cam.yaw) * cam.away]});
  }
  function drive(t0) {
    if (!car || !car.ready || !me.box || t0 - carAt < 30) return; carAt = t0; const o = board.find('car3d'), b = me.box, i = o ? o.i : -1;
    for (const k in D.open) car.open[k] = D.open[k]; for (const k in D.lamp) car.lamp[k] = D.lamp[k]; car.steer = -D.wheelDeg * RAD; car.pose(D, me.view === 'drive'); car.wheelTint = D.tyre.map(q => q.bad); shoot(t0, o ? null : th.car.cam);
    car.holes = cuts.filter(n => n.i > i).map(n => [(n.x - b[0]) / b[2], (n.y - b[1]) / b[3], (n.x + n.w - b[0]) / b[2], (n.y + n.h - b[1]) / b[3]]); if (car.draw() && glV.push) glV.push();
  }

  /* ---- 换主题、换设置 */
  /* 刚投上和换主题时先藏起来（透出原厂画面），图片、车模、字体都好了再亮，不让人看到半成品。哪样坏了，等 4 秒也要亮 */
  let veil = 0; const light = () => { host.style.opacity = veil ? 0 : hud && me.set.hudDim || 1; };
  const full = me.full = () => !(document.fonts && document.fonts.status === 'loading') && !(me.box && car && !car.ready) && !wait && !(reel() && deck && deck.wait());
  me.use = function () {
    const id = THEMES[me.set.theme] ? me.set.theme : Object.keys(THEMES)[0]; L = me.charging ? null : Templates.now(which, me.set); bg = hud ? 'none' : L ? L.bg : 'theme'; board.set(L); me.id = hud ? me.set.hud : id; me.layout = L; looked = moved = 0;
    const s = me.set, k = hud ? 'hud' : JSON.stringify([id, bg, s.photo, s.photoSrc, s.photoSkin, s.photoFx, s.wallDim, s.motion === true, s.clusterNav, me.charging, reel()]); if (k !== themeKey) { if (!opt.now && !me.edit) { veil = performance.now(); host.style.transition = 'none'; light(); } themeKey = k; th = me.th = hud ? {} : me.charging ? Charge(id) : THEMES[id]; cuts = []; cutKey = ''; P2.flush(); retheme(); tidy(); } dress3d(); syncMedia();
  };
  /* 上一个主题的图不留着，一张底图摊开有五兆多。充电画面只是临时换一下，主题的图还要用 */
  function tidy() { if (!me.charging) for (const k in imgs) if (!used[k]) delete imgs[k]; }
  function retheme() {
    used = {}; const n = ++turn, d = dials(), pic = (src, f) => { wait++; used[src] = 1; img(src, i => { if (n !== turn) return; wait--; stale = true; f(i); }); }; wait = 0; cam = me.scene = frame = null; pieces(); again(); ok = true; if (hud) return;
    clip(); if (!scenic()) return; const w = wallDef(); if (w || th.scene) pic(w && w.at != null ? w.at + w.pic : ART + th.id + '/' + (w ? w.pic : 'scene.webp'), i => { me.scene = i; if (i && flow && flow.back) flow.back(i); }); if (d && th.frame) pic(ART + th.id + '/' + th.frame, i => { frame = i; });
  }
  /* 字体用到了才装。装好以前写的字是系统字体，装好后重画一遍 */
  if (document.fonts && document.fonts.addEventListener) document.fonts.addEventListener('loadingdone', () => { P2.flush(); board.flush(); again(); });
  let given = null, text = ''; me.config = function (s) {
    if (s === given && th) return; given = s; const n = JSON.stringify(s); if (n === text && th) return; text = n; if (s.motion !== true || me.set.motion !== true) { tired = tries = 0; me.wallError = ''; } me.set = s; if (dress) dress(s);
    if (hud) { host.style.transformOrigin = '50% 50%'; host.style.transform = 'translate(' + (s.hudX || 0) + 'px,' + (s.hudY || 0) + 'px) scale(' + (s.hudZoom || 1) + ')'; light(); camKey = null; } me.use();
  };
  /* 转向提示：设置里没关，而且真的有导航数据。倒车时换成后方距离 */
  const back = {on: true, icon: 'rear', dist: 0, road: ''}, rear = () => { if (!D.revs || D.rear == null) return null; back.dist = D.rear / 100; back.road = D.rear < 50 ? '太近了' : '后方'; return back; };
  me.nav = () => rear() || (me.set.clusterNav !== 'off' && D.nav.on ? D.nav : null); const forParts = Object.create(me); forParts.nav = () => rear() || (D.nav.on ? D.nav : null); board.stage = forParts;
  /* 取起来费事、现在又真的用得到的数：rpm pedal throttle torque steer tilt gps slow。主题和组件各自写明 need，没写到的车机就不用去取。
     slow 里有水温、变速箱油温：过热不管投着哪种画面都要提醒，所以总是要 */
  const gauge = () => th.photo ? SKINS[me.set.photoSkin] || SKINS.dial : th;
  me.need = function () {
    const s = {slow: 1}, add = l => (l || []).forEach(k => { s[k] = 1; }), m = me.set.meter || 'auto', p = n => { add(typeof n.need === 'function' ? n.need(n.q || {}) : n.need); }, auto = m === 'auto' || m === 'rpm';
    if (dials()) { p(gauge()); s.rpm = 1; } if (me.box) add(['steer', 'tilt']); board.items.forEach(o => { p({need: o.d.need, q: o.q.p}); if (o.d.pw && auto) s.rpm = 1; }); return Object.keys(s);
  };

  /* ---- 每一帧 */
  let drawn = 0, moved = 0, tag = '', asked = false, swap = false;
  /* 屏刷新两次画一次，一秒 27 次：针和条一步只走一两个点，再密也看不出来，省下的显卡留给原厂画面。跟不上时刷新三次画一次。只有亮起来那一下跟着屏走 */
  me.due = function () { const t = performance.now(); ticks++; pace(t); asked = opt.now || veil || me.boot < 1 || t - drawn >= (me.edit && window.calm || (me.slow ? 46 : 28)); return asked; };
  /* 充电画面画不出来就算了，退回主题，以后也不再换 */
  let odd = false; me.frame = function () { try { once(); } catch (e) { if (!me.charging) throw e; odd = true; log('充电画面出错：' + e.message); me.charging = false; me.use(); } };
  function once() {
    const go = asked || me.due(), t0 = performance.now(); asked = false; if (!go || !th || !ok) return; drawn = t0;
    const was = me.draws, n = car ? car.drawn : 0, rough = me.rough = D.off && D.real < (me.rough ? 48 : 40); me.view = me.force || (D.gear === 'P' || D.gear == null || D.anyOpen && D.real < 4 ? 'park' : rough ? 'trail' : 'drive');
    /* 插上枪、停稳了，仪表换成充电画面；拔了、要走了马上换回来。什么时候算，看 live.js 的 charging */
    const c = !hud && !me.edit && !me.test && !odd && D.chg.on && me.set.charge !== false; if (c !== me.charging) { me.charging = c; swap = true; me.use(); }
    look(t0); if (stale) still(); drive(t0); park3d(t0); if (dials()) { slow(t0); moves(); } if (fresh) page(); const b = run() | board.frame(D); label(); remind(t0); beside();
    if (b || me.draws !== was || car && car.drawn !== n || !moved) moved = t0; me.idle = t0 - moved > 3000;
    /* 亮起来的头一秒多：表走一个来回。写出来的数不跟着走。和充电画面换来换去时不走 */
    me.boot = opt.now || me.edit || !bootAt ? 1 : Math.min(1, (t0 - bootAt) / 1700); me.sweep = me.boot < 1 ? Math.sin(Math.PI * me.boot) : 0; if (veil) me.boot = 0; if (veil && (full() || t0 - veil > 4000)) { veil = 0; bootAt = swap ? t0 - 1700 : t0; swap = false; host.style.transition = 'opacity .3s'; light(); } busy += performance.now() - t0; done++;
  }
  /* 刚投上的头八秒，仪表底下写一行小字，过了就拿掉。平常在两排字中间，主题那里有东西的，自己用 note 说放多高 */
  let note = null, noteAt = 0; function remind(t0) {
    if (noteAt < 0 || hud || me.edit || opt.now || opt.quiet || !bootAt) return;
    if (!note) { noteAt = t0; const c = cv('note', 376, 26), g = c.getContext('2d'); note = Soft.view(c); P2.rr(g, 0, 0, 376, 26, 8); g.fillStyle = 'rgba(8,12,16,.95)'; g.fill(); P2.t(g, '仅供参考，请以原车仪表为准', 188, 14, 17, '#e8edf2'); Object.assign(note.style, {left: '772px', zIndex: 60, transition: 'opacity .6s'}); put(note); }
    const y = (dials() && gauge().note || 588) - 13 + 'px', ms = t0 - noteAt; if (note.style.top !== y) note.style.top = y; if (ms > 8000) note.style.opacity = '0'; if (ms > 8700) { host.removeChild(note); note = null; noteAt = -1; }
  }
  /* 转向小窗是原生的，盖在网页上面，turnWin 是它的左边、上边、宽、高。它把车速压住了，就在它上沿补一条，和它一样宽，不留半截字。底下透明的，还露着原厂右边那块车速表 */
  const KH = 50, kmEl = cv('kmh', 450, KH), kmV = Soft.view(kmEl); kmV.style.display = 'none'; kmV.style.zIndex = 60; let km = '';
  const under = (b, r) => Math.max(0, Math.min(b[0] + b[2], r[0] + r[2]) - Math.max(b[0], r[0])) * Math.max(0, Math.min(b[1] + b[3], r[1] + r[3]) - Math.max(b[1], r[1])) > b[2] * b[3] * .3;
  const speeds = () => dials() ? bits.filter(b => /D\.kmh/.test(b.p.key)).map(b => b.p.box) : board.all('speed').map(o => [o.q.x, o.q.y, o.q.w, o.q.h]).concat(bg === 'none' ? [[1341, 166, 380, 380]] : []);
  function beside() {
    const w = hud || me.edit || me.charging ? null : Live.get('turnWin'), r = w ? w.split(',').map(Number) : null, l = r ? speeds() : [], k = l.length && l.every(b => under(b, r)) ? [w, D.kmh, D.over].join() : ''; if (k === km) return;
    if (!k !== !km) kmV.style.display = k ? '' : 'none'; km = k; if (!k) return; if (kmEl.width !== r[2]) kmEl.width = r[2]; kmV.style.left = r[0] + 'px'; kmV.style.top = Math.max(108, r[1] - KH - 4) + 'px';
    const g = kmEl.getContext('2d'), m = Math.round(r[2] / 2); g.clearRect(0, 0, r[2], KH); P2.rr(g, 0, 0, r[2], KH, 14); g.fillStyle = '#0a0e12'; g.fill(); P2.t(g, D.kmh, m + 8, KH / 2 + 2, 44, D.over ? '#ff5a46' : '#ffffff', {a: 'r'}); P2.t(g, 'km/h', m + 20, KH / 2 + 6, 22, '#b9c3cc', {a: 'l', w: 600}); put(kmV);
  }
  let old = false; /* 连不上车时，留着的油量、里程是旧的：整个画面暗下来 */
  function label() {
    const o = D.faded && !opt.quiet; if (o !== old) { old = o; host.style.filter = o ? 'brightness(.6)' : ''; } const t = me.edit || opt.quiet ? '' : D.demo ? '演示数据' : !D.live && Live.mode && !hud ? '没有实车数据' : ''; if (t === tag) return; tag = t; tagV.style.display = t ? '' : 'none'; if (!t) return;
    const g = tagEl.getContext('2d'); g.clearRect(0, 0, TW, TH); P2.rr(g, 0, 0, TW, TH, TH / 2); g.fillStyle = D.demo ? 'rgba(255,170,30,.94)' : 'rgba(20,26,33,.8)'; g.fill(); P2.t(g, hud ? '演示' : t, TW / 2, TH / 2 + 1, hud ? 12 : 14, D.demo ? '#231500' : '#fff'); put(tagV);
  }
  /* 每秒数一次帧，歇着的时候不数。车机一秒 55 帧，连着三秒不到 45 就改成一秒画 18 次，过一分钟再放开试试；试两回还不行，就十分钟试一回。
     会动的背景开着还是很慢，就换成不动的 */
  let ticks = 0, done = 0, busy = 0, ft = 0, bad = 0, low = 0, told = 0, falls = 0, fell = 0;
  function pace(t0) {
    if (me.idle) ft = 0; if (!ft) { ft = t0; ticks = done = busy = 0; } if (t0 - ft <= 1000) return; const n = me.fps = Math.round(ticks * 1000 / (t0 - ft)); me.cost = busy / Math.max(1, done); ft = t0; ticks = done = busy = 0; low = low ? Math.min(low, n) : n; if (opt.now || me.edit || me.test || veil || t0 - bootAt < 5000) return;
    bad = n < 45 ? bad + 1 : 0; if (me.slow) { if (t0 - fell > (falls < 3 ? 60000 : 600000)) { me.slow = false; bad = 0; } } else if (bad > 2) { me.slow = true; falls++; fell = t0; log('画面跟不上，一秒只有 ' + n + ' 帧，先按一秒 18 次画，' + (falls < 3 ? '一' : '十') + '分钟后再试'); } else if (falls && t0 - fell > 120000) falls = 0;
    lag = (rolling || flow && th.drift) && n < 25 ? lag + 1 : 0; if (lag > 5) tire('画面一秒只有 ' + n + ' 帧'); if (tired && tries < 3 && t0 - tired > 300000) { tired = 0; me.wallError = ''; restart(); }
  }
  /* 从上次问到现在：帧数、最差的一秒、一帧要算多久，平均每秒画了几张画布、几次三维车、几个组件 */
  me.stat = function () { const t = performance.now(), s = Math.max(.1, (t - told) / 1000), per = n => +(n / s).toFixed(1), r = {fps: me.fps, low: low || me.fps, ms: +(me.cost || 0).toFixed(1), draws: per(me.draws), gl: per(car ? car.drawn : 0), paint: per(board.paints())}; told = t; low = me.draws = 0; if (car) car.drawn = 0; return r; };
  return me;
}
