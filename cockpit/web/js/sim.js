/* 仿真器页面：摆三块屏、叠原厂的层、控制虚拟车。车和日志都在 Java 那边跑。 */
'use strict';
const $ = s => document.querySelector(s), $$ = s => Array.from(document.querySelectorAll(s)), post = (u, b) => fetch(u, {method: 'POST', body: JSON.stringify(b)}).then(r => r.json().then(j => { if (!r.ok || j && j.error) throw new Error(j && j.error || r.status); return j; }));
const say = (t, ms) => { $('#say').textContent = t; clearTimeout(say.t); say.t = setTimeout(() => $('#say').textContent = '', ms || 4000); }, act = b => post('/sim/do', b).catch(e => say(e.message)), call = b => post('/call', b).catch(e => { say(e.message); return null; });

/* ---------------------------------------------------------------- 数据：几块屏共用一条连接 */
const Feed = window.Feed = (function () {
  const subs = new Map(), all = {}; let head = {}, got = 0, cnt = 0, rate = 0, at = 0;
  const one = m => { if (m.clear) for (const k in all) delete all[k]; Object.assign(all, m.v); if (m.set) head.set = m.set; for (const k of ['now', 'seq', 'run', 'link', 'beat']) if (m[k] != null) head[k] = m[k]; got = performance.now(); cnt += Object.keys(m.v).length; if (got - at > 1000) { rate = cnt * 1000 / (got - at); cnt = 0; at = got; } for (const [k, f] of subs) try { f(m); } catch (e) { subs.delete(k); } };
  const go = () => { const e = new EventSource('/live'); e.onmessage = x => one(JSON.parse(x.data)); e.onerror = () => { e.close(); setTimeout(go, 700); }; }; go();
  return {join(f, key) { subs.set(key, f); if (head.seq) f(Object.assign({}, head, {now: head.now + performance.now() - got, clear: true, v: Object.assign({}, all)})); }, all, head: () => head, rate: () => rate, now: () => head.now + performance.now() - got};
})();

/* ---------------------------------------------------------------- 三块屏 */
const SCR = {
  hud: {name: 'HUD', w: 480, h: 240, src: 'out.html?s=hud', disp: 3, layers: ['road', 'ours', 'over']},
  cluster: {name: '仪表', w: 1920, h: 720, src: 'out.html?s=cluster', disp: 2, layers: ['under', 'hole', 'ours', 'over', 'mask']},
  center: {name: '中控', w: 2880, h: 1080, src: 'center.html', disp: 0, layers: ['dock', 'ours']}
};
let truth = null, view = localStorage.view || 'all'; const show = Object.assign({under: 1, ours: 1, over: 1, mask: 1}, JSON.parse(localStorage.show || '{}')), stats = {}, holes = {};
/* 页面里的 Bridge：车机里由安卓提供，这里由仿真器顶上 */
window.bridge = q => { const s = /s=hud/.test(q) ? 'hud' : /s=cluster/.test(q) ? 'cluster' : 'center'; return {ready() {}, stat(j) { stats[s] = JSON.parse(j); }, log(t) { console.warn(s, t); say(SCR[s].name + '：' + t, 9000); }, hole(j) { holes[s] = j ? JSON.parse(j) : null; }, cam(j) { ask(s, j ? JSON.parse(j) : []); }}; };
for (const k in SCR) {
  const s = SCR[k], d = s.el = document.createElement('div'), n = s.in = document.createElement('div'), c = s.cap = document.createElement('div'); d.className = 'scr'; n.className = 'in'; n.style.width = s.w + 'px'; n.style.height = s.h + 'px'; c.className = 'cap'; d.appendChild(n); $('#m').appendChild(d); $('#m').appendChild(c); s.ctx = {};
  for (const l of s.layers) { if (l === 'ours') { const f = s.frame = document.createElement('iframe'); f.width = k === 'center' ? 2736 : s.w; f.height = s.h; if (k === 'center') f.style.left = '144px'; f.src = s.src; n.appendChild(f); if (k === 'hud') f.style.mixBlendMode = 'screen'; continue; } const e = document.createElement('canvas'); e.width = s.w; e.height = s.h; e.dataset.l = l; n.appendChild(e); s.ctx[l] = e.getContext('2d'); if (k === 'hud' && l === 'over') e.style.mixBlendMode = 'screen'; }
  d.addEventListener('dblclick', () => pick(view === k ? 'all' : k));
}
{ const g = SCR.cluster.ctx.mask; g.fillStyle = '#050607'; g.beginPath(); g.rect(0, 0, 1920, 720); Factory.EDGE.forEach((p, i) => i ? g.lineTo(p[0], p[1]) : g.moveTo(p[0], p[1])); g.closePath(); g.fill('evenodd'); }
{ const g = SCR.center.ctx.dock; g.fillStyle = '#0b0d0f'; g.fillRect(0, 0, 144, 1080); g.fillStyle = '#252b30'; for (let i = 0; i < 6; i++) { P2.rr(g, 36, 60 + i * 168, 72, 72, 18); g.fill(); } }
function place() {
  const M = $('#m'), W = M.clientWidth, H = M.clientHeight, P = 14, C = 24, put = (k, x, y, w) => { const s = SCR[k], z = w / s.w; s.el.classList.remove('hide'); s.cap.style.display = ''; Object.assign(s.el.style, {left: x + 'px', top: y + 'px', width: w + 'px', height: s.h * z + 'px'}); s.in.style.transform = 'scale(' + z + ')'; Object.assign(s.cap.style, {left: x + 2 + 'px', top: y - 20 + 'px'}); s.on = true; };
  for (const k in SCR) { SCR[k].on = false; SCR[k].el.classList.add('hide'); SCR[k].cap.style.display = 'none'; }
  if (view !== 'all') { const s = SCR[view], w = Math.min(W - 2 * P, (H - C - 2 * P) * s.w / s.h); put(view, (W - w) / 2, C + (H - C - w * s.h / s.w) / 2, w); return; }
  /* 全部：上面仪表，旁边 HUD，下面中控。按窗口大小取最合适的比例 */
  let best = null; for (let k = .4; k < .8; k += .01) { const a = (W - 3 * P) * k, b = W - 3 * P - a, ha = a * .375, hb = b * .5, top = Math.max(ha, hb), hc = H - 2 * C - 2 * P - top, wc = Math.min(W - 2 * P, hc * 2880 / 1080), sc = a * a * .375 + b * b * .5 + wc * wc * .375; if (hc > 60 && (!best || sc > best[0])) best = [sc, a, b, top, wc]; }
  if (!best) return; put('cluster', P, C, best[1]); put('hud', 2 * P + best[1], C, best[2]); put('center', P, 2 * C + best[3], best[4]);
}
function pick(v) { view = localStorage.view = v; $$('#view button').forEach(b => b.classList.toggle('on', b.dataset.v === v)); place(); }
$$('#view button').forEach(b => b.onclick = () => pick(b.dataset.v)); $$('#lay button').forEach(b => { const k = b.dataset.l; b.classList.toggle('on', !!show[k]); b.onclick = () => { show[k] = show[k] ? 0 : 1; b.classList.toggle('on', !!show[k]); localStorage.show = JSON.stringify(show); }; });
new ResizeObserver(place).observe($('#m')); pick(view);

/* 小窗：车机上是单独的窗口，这里摆在同样的位置上。数据和点、拖都走应用那边 */
const PANES = {}; function windows(l) {
  const have = {}; for (const p of l) {
    if (p.where.startsWith('slot:')) continue;
    const id = p.where + p.what + p.cam + p.title + p.w + 'x' + p.h, s = SCR[p.where === 'cluster' ? 'cluster' : 'center']; have[p.where] = 1; let e = PANES[p.where];
    if (e && e.id !== id) { e.el.remove(); e = null; }
    if (!e) {
      const d = document.createElement('div'); e = PANES[p.where] = {id, el: d, p}; d.className = 'pane ' + p.where; Object.assign(d.style, {width: p.w + 'px', height: p.h + 'px', borderRadius: (p.what === 'text' ? p.h / 2 : p.h * .05) + 'px'});
      if (p.what === 'text') { d.textContent = p.title; d.style.font = '600 ' + p.h * .46 + 'px/' + p.h + 'px sans-serif'; }
      else if (p.what === 'gauge') { d.innerHTML = '<iframe src=float.html width=640 height=320 style="transform:scale(' + p.w / 640 + ')"></iframe>'; }
      else { d.innerHTML = '<img alt=""><b></b>'; const b = d.lastChild, z = p.h * .062; b.textContent = p.title; Object.assign(b.style, {left: p.h * .03 + 'px', top: p.h * .03 + 'px', font: '600 ' + z + 'px/' + p.h * .1 + 'px sans-serif', padding: '0 ' + z * .7 + 'px', borderRadius: p.h * .02 + 'px'}); const im = d.firstChild, next = () => { if (d.parentNode) im.src = '/cam/' + p.cam + '?where=' + p.where + '&t=' + Date.now(); }; im.onload = () => setTimeout(next, 60); im.onerror = () => setTimeout(next, 500); setTimeout(next, 0); }
      if (p.where === 'float') { const u = document.createElement('u'), z = Math.max(56, p.h * .17); u.textContent = '×'; Object.assign(u.style, {width: z + 'px', font: z * .7 + 'px/' + z + 'px sans-serif'}); d.appendChild(u); }
      if (p.where !== 'note') { let g = null; d.onpointerdown = v => { d.setPointerCapture(v.pointerId); g = {x: v.clientX, y: v.clientY, px: e.p.x, py: e.p.y, go: false}; }; d.onpointermove = v => { if (!g || p.where !== 'float') return; const k = s.w / s.el.getBoundingClientRect().width, dx = (v.clientX - g.x) * k, dy = (v.clientY - g.y) * k; if (!g.go && Math.hypot(dx, dy) < 24) return; g.go = true; e.hold = performance.now() + 400; g.nx = Math.max(0, Math.min(2736 - p.w, Math.round(g.px + dx))); g.ny = Math.max(0, Math.min(1080 - p.h, Math.round(g.py + dy))); put(e, s, g.nx, g.ny); }; d.onpointerup = v => { const q = g; g = null; if (!q) return; if (q.go) act({do: 'paneMove', where: p.where, x: q.nx, y: q.ny}); else if (p.where !== 'float' || v.target.tagName === 'U' || document.elementsFromPoint(v.clientX, v.clientY).some(z => z.tagName === 'U' && z.parentNode === d && z.style.display === 'block')) act({do: 'paneClose', where: p.where}); else { const u = d.querySelector('u'); u.style.display = u.style.display === 'block' ? '' : 'block'; } }; }
      if (s === SCR.cluster) s.in.insertBefore(d, s.ctx.over.canvas); else s.in.appendChild(d);
    }
    e.p = p; if (!(e.hold > performance.now())) put(e, s, p.x, p.y);
  }
  for (const k in PANES) if (!have[k]) { PANES[k].el.remove(); delete PANES[k]; }
}
const put = (e, s, x, y) => { e.el.style.left = x + (s === SCR.center ? 144 : 0) + 'px'; e.el.style.top = y + 'px'; };

/* 网页画面里要的摄像头（Bridge.cam）：车机上铺在网页底下，这里也是。应用重开以后要再说一遍 */
const SLOTS = {cluster: {}, hud: {}}, asked = {}; let up = false; function ask(o, l) {
  const S = SCR[o], old = SLOTS[o], now = SLOTS[o] = {}, w = S.frame.contentWindow; for (const p of l.splice(4)) if (w.camState) w.camState(p.slot, '一次最多放 4 块摄像头'); asked[o] = l; act({do: 'cam', out: o, list: l});
  for (const p of l) {
    const e = now[p.slot] = old[p.slot] || {at: 'slot:' + o + '/' + p.slot, seen: 0}, on = p.w > 0 && p.h > 0; delete old[p.slot]; e.said = null;
    if (e.im && !on) { e.im.remove(); e.im = null; e.seen = 0; } if (!on) continue;
    if (!e.im) { const im = e.im = new Image(), next = () => { if (im.parentNode) im.src = '/cam/slot?where=' + encodeURIComponent(e.at) + '&t=' + Date.now(); }; im.onload = () => { e.seen = performance.now(); setTimeout(next, 60); }; im.onerror = () => setTimeout(next, 200); S.in.insertBefore(im, S.frame); next(); }
    const f = Math.min(p.w, p.h) * (p.feather || 0) / 100, m = a => `linear-gradient(${a},transparent,#000 ${f}px,#000 calc(100% - ${f}px),transparent)`;
    Object.assign(e.im.style, {position: 'absolute', left: p.x + 'px', top: p.y + 'px', width: p.w + 'px', height: p.h + 'px', opacity: (p.opacity == null ? 100 : p.opacity) / 100, webkitMaskImage: !f ? '' : p.sides === 'lr' ? m('90deg') : p.sides === 'tb' ? m('180deg') : m('90deg') + ',' + m('180deg'), webkitMaskComposite: 'source-in'});
  }
  for (const k in old) if (old[k].im) old[k].im.remove();
}
function slots(s) {
  const app = !!(s && s.app); if (app && !up) for (const o in asked) ask(o, asked[o]); up = app;
  for (const o in SLOTS) for (const k in SLOTS[o]) { const e = SLOTS[o][k], f = SCR[o].frame, w = f.contentWindow, ok = !e.im || performance.now() - e.seen < 1500, t = s && s.said && s.said[e.at] || (ok ? '' : e.seen ? '画面停了' : '正在打开'); if (e.im) e.im.style.visibility = ok && f.style.visibility !== 'hidden' ? '' : 'hidden'; if (t !== e.said) { e.said = t; if (w && w.camState) w.camState(k, t); } }
}

/* 重放采集时虚拟车是停着的，原厂那几层改按录像里的值画 */
const LEVER = {P: 0, D: 5, N: 6, R: 7, M: 8}, MODES = ['std', '4h', 'snow', 'mud', 'sand', 'low'], tape = {run: 0, x: 0, y: 0};
function taped(s, dt) {
  const a = Feed.all, v = (k, d, max) => a[k] && !(max && Feed.now() - a[k][1] > max) ? a[k][0] : d, real = v('speed', 0), h = v('heading', 0), step = v('speed', 0, 2000) / 3.6 * dt, n = {};
  tape.run += step; tape.x += step * Math.sin(h * Math.PI / 180); tape.y += step * Math.cos(h * Math.PI / 180);
  for (const [k, d] of [['soc', 0], ['fuel', 0], ['belt', 0], ['hyb', 0], ['four', 2], ['espOff', 0], ['pos', 0], ['hudSw', 1], ['hudDrv', 1], ['hudNavi', 1], ['acc', 0]]) n[k] = v(k, d);
  n.lever = LEVER[String(v('gear', 'P'))[0]] || 0; n.mode = Math.max(0, MODES.indexOf(v('mode', 'std')));
  return Object.assign({}, s, tape, {on: true, shown: real < .3 ? 0 : Math.floor(real * 1.03 + 1.25), kw: v('power', 0, 2500), odo: v('odo', 0), heading: h, limit: v('limit', 0, 20000), others: v('tgt', [], 700), eng: v('eng', 0), in: n});
}

/* 每一帧：原厂的层、窗口在不在、画面有没有冻住 */
let last = 0; function frame(t) {
  requestAnimationFrame(frame); if (t - last < 30) return; const s = truth && truth.replay ? taped(truth, Math.min(.2, (t - last) / 1000)) : truth; last = t;
  for (const k of ['cluster', 'hud']) {
    const x = SCR[k], w = x.frame.contentWindow, open = !s || s.windows.includes(k), ice = s && (s.frozen.includes(x.disp) || s.jam === x.disp), low = s && s.hidden && s.hidden.includes(k); x.frame.style.visibility = show.ours && (open || ice) && !low ? '' : 'hidden'; if (w) w.held = !x.on || !open || !!ice;
    for (const l in x.ctx) if (l !== 'mask') { const g = x.ctx[l]; g.clearRect(0, 0, x.w, x.h); if (!x.on) continue; g.save(); if (l === 'under' && show.under) Factory.clusterUnder(g, s); else if (l === 'over' && show.over) (k === 'hud' ? Factory.hudOver : Factory.clusterOver)(g, s); else if (l === 'road') { Factory.road(g, x.w, x.h, s, t); if (holes.hud && show.ours) { const h = holes.hud; Factory.map(g, h[0], h[1], h[2], h[3], s); } } else if (l === 'hole' && holes.cluster && show.ours && open) { const h = holes.cluster; Factory.map(g, h[0], h[1], h[2], h[3], s); } g.restore(); }
    const q = stats[k] || {}; x.cap.innerHTML = '<b>' + x.name + '</b><span>' + (ice ? '<i>画面冻住了</i>' : low ? '<i>投到了原厂画面下面的那块屏，看不见</i>' : !open ? '没有投屏' : (q.fps || 0) + ' 帧/秒　每帧 ' + (q.ms || 0) + ' 毫秒') + '</span>' + (q.err ? '<i>' + q.err + '</i>' : '');
  }
  SCR.cluster.ctx.mask.canvas.style.display = show.mask ? '' : 'none'; windows(s && show.ours && s.panes || []); slots(s); SCR.center.cap.innerHTML = '<b>中控</b>'; SCR.center.frame.style.visibility = s && !s.app ? 'hidden' : '';
}
requestAnimationFrame(frame);

/* ---------------------------------------------------------------- 右边的控制 */
const DOORS = [['dFL', 'M46 66H34V108H46Z'], ['dFR', 'M104 66H116V108H104Z'], ['dRL', 'M46 114H34V154H46Z'], ['dRR', 'M104 114H116V154H104Z'], ['dT', 'M50 186H100L97 206H53Z', '尾门', 75, 200], ['dH', 'M52 18H98V54H52Z', '机盖', 75, 40]];
const side = $('#side'); side.innerHTML = `
<section><h2>场景</h2><div class=row id=scene><button data-s=city>市区</button><button data-s=highway>高速</button><button data-s=trail>越野</button><button data-s=park>停车</button><button data-s="">自己开</button></div>
<div class=row><select id=cap><option value="">重放实车采集…</option></select><button id=capgo>重放</button></div></section>
<section><h2>驾驶　<kbd>↑</kbd> 油门 <kbd>↓</kbd> 刹车 <kbd>←</kbd><kbd>→</kbd> 方向</h2>
<div class=row id=lever><button data-v=0>P</button><button data-v=7>R</button><button data-v=6>N</button><button data-v=5>D</button><button data-v=8>M</button></div>
<div class=row><label>油门</label><input type=range data-k=throttle min=0 max=1 step=.01><output></output></div><div class=row><label>刹车</label><input type=range data-k=brake min=0 max=1 step=.01><output></output></div><div class=row><label>方向盘</label><input type=range data-k=wheel min=-500 max=500 step=1><output></output></div>
<div class=row><button data-t=acc>自适应巡航</button></div></section>
<section><h2>车身</h2><svg class=car width=150 height=214 viewBox="0 0 150 214"><rect x=46 y=10 width=58 height=196 rx=14 /><rect x=54 y=60 width=42 height=22 rx=5 /><rect x=54 y=96 width=42 height=74 rx=5 />${DOORS.map(d => `<path class=p data-t=${d[0]} d="${d[1]}"/>` + (d[2] ? `<text x=${d[3]} y=${d[4]}>${d[2]}</text>` : '')).join('')}</svg>
<div class=row><button data-t=pos>示宽灯</button><button data-t=low>近光</button><button data-t=high>远光</button></div><div class=row id=turn><button data-v=2>左转</button><button data-v=3>双闪</button><button data-v=1>右转</button></div><div class=row><button data-t=lock>锁车</button><button data-t=belt>没系安全带</button><button data-t=power>点火</button></div>
<div class=row><button data-t=wFL data-n=26>左前窗</button><button data-t=wFR data-n=26>右前窗</button><button data-t=wRL data-n=26>左后窗</button><button data-t=wRR data-n=26>右后窗</button><button data-t=roof data-n=100>天窗</button></div></section>
<section><h2>车况</h2><div class=row><label>油量</label><input type=range data-k=fuel min=0 max=100 step=.1><output></output></div><div class=row><label>电量</label><input type=range data-k=soc min=0 max=100 step=1><output></output></div>
<div class=row><label>驾驶模式</label><select data-k=mode><option value=0>标准 (2H)<option value=1>标准四驱 (4H)<option value=2>雪地<option value=3>泥地<option value=4>沙地<option value=5>4L 低速</select><select data-k=four><option value=2>2H<option value=3>4H<option value=4>4L</select></div>
<div class=row><label>动力</label><select data-k=hyb><option value=0>混动<option value=1>纯电<option value=2>智能</select><button data-t=lockR>后锁</button><button data-t=espOff>关 ESP</button></div>
<div class=row><button data-t=steerHeat>方向盘加热</button><button data-t=acOn>空调</button><button data-t=plug data-n=6.6>插着充电</button><button data-t=v2l data-n=2>对外放电</button></div>
<div class=row><label>左前胎压</label><input type=range data-k=tp0 min=120 max=360 step=1><output></output></div><div class=row><label>坡度</label><input type=range data-k=pitch min=-35 max=35 step=.5><output></output></div><div class=row><label>侧倾</label><input type=range data-k=roll min=-35 max=35 step=.5><output></output></div>
<div class=row><button data-t=nav>正在导航</button><button data-t=music>正在放歌</button></div></section>
<section><h2>原厂 HUD 的开关</h2><div class=row><button data-t=hudSw>总开关</button><button data-t=hudDrv>辅助驾驶显示</button><button data-t=hudNavi>导航显示</button><button id=hudmid>只留车速和限速</button></div></section>
<section><h2>摄像头和小窗</h2><div class=row><button data-m=none>一路都没有</button><button data-m=allow>没给摄像头权限</button><button data-m=window>没给悬浮窗权限</button><button data-m=broken>右边坏了</button></div></section>
<section><h2>故障</h2><div class=row><button id=cut>日志停了</button><button data-d=drop>连接断开</button><button data-d=crash>应用崩溃</button><button data-d=reboot>车机重启</button></div><div class=row><button data-j=2>仪表冻住</button><button data-j=3>HUD 冻住</button><button data-c=restore>恢复原厂</button><button data-c=project>重新投屏</button></div>
<div class=row><label>适配服务</label><select id=adp><option value="">正常<option value=none>没有这个服务<option value=deny>不让读<option value=slow>不回答<option value=dead>断了<option value=odd>回答看不懂</select></div></section>`;
let hold = {}; const send = (k, v) => { hold[k] = performance.now() + 500; act({set: {[k]: +v}}); }, TX = {wheel: v => Math.round(v) + '°', throttle: v => Math.round(v * 100) + '%', brake: v => Math.round(v * 100) + '%', fuel: v => (+v).toFixed(1) + '%', soc: v => Math.round(v) + '%', tp0: v => (v / 100).toFixed(1), pitch: v => (+v).toFixed(0) + '°', roll: v => (+v).toFixed(0) + '°'};
$$('#side [data-k]').forEach(e => { let w = 0; e.oninput = () => { const t = performance.now(); if (e.nextElementSibling && e.nextElementSibling.tagName === 'OUTPUT') e.nextElementSibling.textContent = TX[e.dataset.k](e.value); hold[e.dataset.k] = t + 700; clearTimeout(w); w = setTimeout(() => send(e.dataset.k, e.value), 30); }; if (/throttle|brake|wheel/.test(e.dataset.k)) e.onchange = () => { clearTimeout(w); setTimeout(() => send(e.dataset.k, 0), 60); }; });
$$('#side [data-t]').forEach(e => e.onclick = () => { const k = e.dataset.t, v = truth && truth.in[k] > 0 ? 0 : +(e.dataset.n || 1); send(k, v); });
/* 辅助驾驶和导航的显示都关掉，原厂 HUD 就只在中间留车速和限速。再点一次都打开 */
const hudMid = n => !(n.hudDrv > 0 || n.hudNavi > 0); $('#hudmid').onclick = () => { const v = truth && hudMid(truth.in) ? 1 : 0; hold.hudDrv = hold.hudNavi = performance.now() + 500; act({set: {hudDrv: v, hudNavi: v}}); };
$$('#scene button').forEach(b => b.onclick = () => act({do: 'scene', id: b.dataset.s})); $$('#lever button').forEach(b => b.onclick = () => send('lever', b.dataset.v)); $$('#turn button').forEach(b => b.onclick = () => send('turn', truth && truth.in.turn === +b.dataset.v ? 0 : b.dataset.v));
$$('[data-d]').forEach(b => b.onclick = () => act({do: b.dataset.d})); $$('[data-j]').forEach(b => b.onclick = () => act({do: 'jam', display: truth && truth.jam === +b.dataset.j ? -1 : +b.dataset.j})); $('#cut').onclick = () => act({do: 'cut', on: !(truth && truth.logOff)}); $('#adp').onchange = e => act({do: 'keys', fault: e.target.value});
const cams = {none: 0, allow: 0, window: 0, broken: 0}; $$('[data-m]').forEach(b => b.onclick = () => { const k = b.dataset.m; cams[k] = 1 - cams[k]; b.classList.toggle('on', !!cams[k]); act({do: 'cams', none: !!cams.none, allow: !cams.allow, window: !cams.window, broken: !!cams.broken}); });
$('[data-c=restore]').onclick = () => call({act: 'restore'}); $('[data-c=project]').onclick = async () => { for (const [out, k] of [['cluster', 2], ['hud', 3]]) { await call({act: 'unlock', out}); if (await call({act: 'project', out, display: k, parked: true})) await call({act: 'confirm', out}); } };
post('/sim/do', {do: 'caps'}).then(l => { for (const c of l) $('#cap').add(new Option(c.id + '　' + c.mb + ' MB', c.id)); }); $('#capgo').onclick = () => truth && truth.replay ? act({do: 'stopReplay'}) : $('#cap').value ? act({do: 'replay', id: $('#cap').value}) : say('先选一个采集');
/* 键盘开车 */
const keys = {}; let drive = {throttle: 0, brake: 0, wheel: 0}; const KEY = {ArrowUp: 1, ArrowDown: 1, ArrowLeft: 1, ArrowRight: 1};
addEventListener('keydown', e => { if (KEY[e.key] && !/INPUT|SELECT/.test(e.target.tagName)) { keys[e.key] = 1; e.preventDefault(); } }); addEventListener('keyup', e => { delete keys[e.key]; }); addEventListener('blur', () => { for (const k in keys) delete keys[k]; });
setInterval(() => { const d = drive, go = (v, to, s) => v < to ? Math.min(to, v + s) : Math.max(to, v - s), n = {throttle: go(d.throttle, keys.ArrowUp ? .8 : 0, .08), brake: go(d.brake, keys.ArrowDown ? .6 : 0, .1), wheel: go(d.wheel, (keys.ArrowRight ? 1 : 0) * 300 - (keys.ArrowLeft ? 1 : 0) * 300, 26)}, set = {}; for (const k in n) if (n[k] !== d[k]) set[k] = n[k]; drive = n; if (Object.keys(set).length) act({set}); }, 50);

/* ---------------------------------------------------------------- 真值 */
(function go() {
  const e = new EventSource('/sim/live'); e.onmessage = x => { truth = JSON.parse(x.data); panel(); }; e.onerror = () => { e.close(); truth = null; say('和仿真器断开了，正在重连'); setTimeout(go, 1000); };
})();
let pt = 0; function panel() {
  const t = performance.now(), s = truth, n = s.in; if (t - pt < 90) return; pt = t; const on = (e, v) => e.classList.toggle('on', !!v);
  $$('#side [data-t]').forEach(e => { if (!(hold[e.dataset.t] > t)) on(e, n[e.dataset.t] > 0); }); $$('#side [data-k]').forEach(e => { const k = e.dataset.k; if (hold[k] > t || document.activeElement === e && e.tagName === 'SELECT') return; let v = n[k]; if (k === 'wheel' && s.scene) v = s.steer; e.value = v; if (e.nextElementSibling && e.nextElementSibling.tagName === 'OUTPUT') e.nextElementSibling.textContent = TX[k](v); });
  on($('#hudmid'), hudMid(n)); $$('#scene button').forEach(b => on(b, !s.replay && b.dataset.s === s.scene)); $$('#lever button').forEach(b => on(b, +b.dataset.v === n.lever)); $$('#turn button').forEach(b => on(b, +b.dataset.v === n.turn)); $$('[data-j]').forEach(b => on(b, s.jam === +b.dataset.j)); on($('#cut'), s.logOff); $('#capgo').textContent = s.replay ? '停止 ' + s.replay.at + ' 秒' : '重放'; on($('#capgo'), s.replay); if (s.replay && s.replay.error) say(s.replay.error);
  const sp = Feed.all.speed, age = sp && sp[1] ? Feed.now() - sp[1] : null, head = Feed.head(), live = head.link && Feed.now() - head.link < 6000;
  $('#foot').innerHTML = [['应用', s.app ? '在运行' : '<span class=bad>没在运行　' + (s.why || '') + '</span>'], ['日志', live ? '在走' : '<span class=bad>停了</span>'], ['虚拟车', s.speed.toFixed(1) + ' km/h　表显 ' + s.shown + '　' + s.kw.toFixed(0) + ' kW'], ['页面收到', sp ? (+sp[0]).toFixed(1) + ' km/h　' + (age < 3000 ? Math.max(0, Math.round(age)) + ' 毫秒前' : '过期') : '没有'], ['每秒数据', Math.round(Feed.rate()) + ' 个'], ['QNX 登录', s.logins + ' 个'], ['里程', s.odo.toFixed(2) + ' km']].map(q => '<span>' + q[0] + ' <b>' + q[1] + '</b></span>').join('');
}
