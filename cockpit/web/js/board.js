/* 自绘画面：照着排法把组件一个个摆上。每个组件一块自己的画布，谁盖着谁就是清单里的先后。
   视频、摄像头在车机上是网页底下的原生画面：排在它们下面的组件，会被挖掉相应的一块。 */
'use strict';
const Fade = (function () {
  const wide = z => Math.min(z.w, z.h) * Math.max(0, Math.min(50, z.f || 0)) / 100; let masks = {};
  /* 画布的边慢慢变透明 */
  function edge(c, z, w, h) {
    const f = wide(z); if (f <= 0) return; c.save(); c.setTransform(1, 0, 0, 1, 0, 0); c.globalCompositeOperation = 'destination-in';
    for (let i = 0; i < 2; i++) { if (z.fs === (i ? 'lr' : 'tb')) continue; const k = Math.min(.5, f / (i ? z.h : z.w)), q = c.createLinearGradient(0, 0, i ? 0 : w, i ? h : 0); q.addColorStop(0, 'rgba(0,0,0,0)'); q.addColorStop(k, '#000'); q.addColorStop(1 - k, '#000'); q.addColorStop(1, 'rgba(0,0,0,0)'); c.fillStyle = q; c.fillRect(0, 0, w, h); } c.restore();
  }
  /* 网页元素（图片、三维车）用样式来淡。两张遮罩取都有的地方；最底下那张只能写 source-over，写成 source-in 的话 Chrome 66 一点都不显示 */
  function css(el, z) {
    const f = z ? wide(z) : 0, g = (d, n) => 'linear-gradient(to ' + d + ',transparent,#000 ' + n + '%,#000 ' + (100 - n) + '%,transparent)', m = []; el.style.opacity = z && z.a != null ? '' + z.a / 100 : '';
    if (f > 0) { if (z.fs !== 'tb') m.push(g('right', Math.min(50, 100 * f / z.w))); if (z.fs !== 'lr') m.push(g('bottom', Math.min(50, 100 * f / z.h))); } el.style.webkitMaskImage = m.length ? m.join() : 'none'; el.style.webkitMaskComposite = m.length > 1 ? 'source-in, source-over' : '';
  }
  /* 在 g 上挖掉原生画面 z 的那一块，淡到哪、挖到哪。x、y 是 g 的左上角在屏上的位置。边要淡的先做一张遮罩，整屏的一张五兆多，换了排法就不留 */
  function cut(g, z, x, y) {
    let c = null; if (z.f) { const k = [z.w, z.h, z.f, z.fs].join(); c = masks[k]; if (!c) { c = masks[k] = document.createElement('canvas'); c.width = z.w; c.height = z.h; const q = c.getContext('2d'); q.fillRect(0, 0, z.w, z.h); edge(q, z, z.w, z.h); } }
    g.save(); g.globalCompositeOperation = 'destination-out'; g.globalAlpha = (z.a == null ? 100 : z.a) / 100; if (c) g.drawImage(c, z.x - x, z.y - y); else g.fillRect(z.x - x, z.y - y, z.w, z.h); g.restore();
  }
  return {edge, css, cut, wide, flush() { masks = {}; }};
})();
const LIVE = {media: 1, cam: 1, car3d: 1};
/* S 是 Stage。S.fine 是一格画几个点，HUD 的预览放得大，画细一点。返回 {set(排法), frame(D), find(组件), slots, cams} */
function Board(host, S) {
  const Z = S.fine || 1, me = {items: [], layout: null}, layer = document.createElement('div'); let was = '', all = [], cutKey = '', slow = 0; layer.className = 'board'; host.appendChild(layer);
  const css = (el, q, i) => { el.style.cssText = 'position:absolute;left:' + q.x + 'px;top:' + q.y + 'px;width:' + q.w + 'px;height:' + q.h + 'px;z-index:' + (10 + i) + ';pointer-events:none'; };
  me.set = function (L) {
    const was0 = me.under(), now = L ? JSON.stringify([L.skin, L.c, L.items]) : ''; me.layout = L; if (now === was) return false; was = now; Fade.flush(); const old = {}; const same = o => o.kind === 'live' ? o.q.k : 'draw'; all.forEach(o => { const k = same(o); (old[k] = old[k] || []).push(o); }); all = []; me.items = [];
    const nat = was0.length > 0, sig = q => JSON.stringify([q.k, q.w, q.h, q.f, q.fs, q.p, L.skin, L.c, nat ? [q.x, q.y] : 0]), make = []; (L ? L.items : []).forEach((q, i) => { const d = Parts.all[q.k]; q.i = i; if (!d || q.hide) return; const o = {q, i, d, kind: LIVE[q.k] ? 'live' : 'draw', key: null, sig: sig(q)}, l = old[same(o)] || [], n = l.findIndex(r => r.sig === o.sig); if (n >= 0) o.old = l.splice(n, 1)[0]; make.push(o); });
    make.forEach(o => {
      const q = o.q, i = o.i, k = same(o), kept = o.old, r = kept || old[k] && old[k].shift(); o.old = null;
      /* 只挪了位置的，画好的不用重画 */
      if (kept) { o.key = r.key; o.blank = r.blank; o.fake = r.fake; o.stamp = r.stamp; o.say = r.say; }
      /* 画布和里面的图片、视频能留就留，拖着改大小时不闪 */
      if (r) { o.box = r.box; o.cv = r.cv; o.view = r.view; } else { if (o.kind === 'live') { o.box = document.createElement('div'); layer.appendChild(o.box); } o.cv = document.createElement('canvas'); layer.appendChild(o.cv); o.view = null; }
      if (o.box) { css(o.box, q, i); o.box.style.overflow = 'hidden'; Fade.css(o.box, q); }
      if (o.cv.width !== q.w * Z) { o.cv.width = q.w * Z; o.key = null; } if (o.cv.height !== q.h * Z) { o.cv.height = q.h * Z; o.key = null; } css(o.cv, q, i); if (!o.view) o.view = Soft.view(o.cv); if (o.view !== o.cv) css(o.view, q, i); o.view.style.opacity = q.a == null ? '' : '' + q.a / 100; o.view.style.overflow = 'hidden'; all.push(o); me.items.push(o);
    });
    for (const k in old) old[k].forEach(o => { if (o.box) layer.removeChild(o.box); layer.removeChild(o.view || o.cv); }); return true;
  };
  me.find = k => { for (const o of me.items) if (o.q.k === k && o.q.a !== 0) return o; return null; };
  me.all = k => me.items.filter(o => o.q.k === k && o.q.a !== 0);
  /* 现在真的在屏底下亮着的原生画面 */
  me.under = () => { const l = []; me.items.forEach(o => { if (LIVE[o.q.k] && o.on) l.push(o.q); }); return l; };
  me.hint = (o, t) => { if (o.say !== t) { o.say = t; o.key = null; } };
  /* 一个组件坏了不影响别的，也只记一次 */
  const fail = (o, e) => { o.bad = 1; const t = '组件 ' + o.q.k + ' 画不出来：' + e.message; if (window.Bridge && Bridge.log) Bridge.log(t); else console.error(t); };
  const over = (a, b) => a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h;
  function paint(o, D, nat) {
    const q = o.q, g = o.cv.getContext('2d'); g.setTransform(Z, 0, 0, Z, 0, 0); g.clearRect(0, 0, q.w, q.h); g.save();
    if (o.kind === 'draw') { try { Parts.draw(g, q, D, me.layout.skin, me.layout.c, me.stage || S); } catch (e) { fail(o, e); } }
    else frame(g, q, o);
    g.restore(); Fade.edge(g, q, q.w * Z, q.h * Z); for (const n of nat) if (n.i > q.i && over(n, q)) Fade.cut(g, n, q.x, q.y); if (o.view.push) o.view.push();
  }
  /* 画面类的组件：四个角描一描，没有画面时写句话。玻璃上看不清小灰字，HUD 上就空着，编辑时才写 */
  function frame(g, q, o) {
    const p = q.p || {}, L = Parts.look(me.layout.skin, p.c || me.layout.c, S.which === 'hud', p.b), w = q.w, h = q.h; if (L.hud && o.say && !S.edit) return; if (o.fake) o.fake(g, w, h); else if (o.say && !L.hud) { g.fillStyle = 'rgba(12,17,23,.72)'; g.fillRect(0, 0, w, h); }
    if (p.b) { const c = Math.min(w, h) * .16, m = L.hud ? 1 : 1.5; g.lineWidth = m; g.strokeStyle = P2.rgba(L.ac, .45); g.strokeRect(m / 2, m / 2, w - m, h - m); g.lineWidth = m * 2.4; g.strokeStyle = L.ac; g.beginPath(); for (const [x, y, a, b] of [[m, m, 1, 1], [w - m, m, -1, 1], [w - m, h - m, -1, -1], [m, h - m, 1, -1]]) { g.moveTo(x, y + b * c); g.lineTo(x, y); g.lineTo(x + a * c, y); } g.stroke(); }
    if (o.say) { const f = L.hud ? Math.min(13, h * .2) : Math.min(24, h * .1, w * .06); P2.icon(g, {media: 'note', cam: 'door', car3d: 'wheel'}[q.k], w / 2, h / 2 - f * 1.1, f * 1.7, L.dm); P2.t(g, o.say, w / 2, h / 2 + f * .9, f, L.dm, {max: w * .92}); }
  }
  /* 返回这一次画了几个 */
  me.frame = function (D) {
    const n0 = slow; const nat = me.under(), k = nat.map(n => [n.i, n.x, n.y, n.w, n.h, n.a, n.f, n.fs].join()).join(';'); if (k !== cutKey) { cutKey = k; all.forEach(o => { o.key = null; }); }
    for (const o of all) { if (o.bad) continue; let n; try { n = o.kind === 'live' ? (o.say || '') + (o.fake ? o.stamp || '' : '') : o.d.key ? o.d.key(D, o.q.p || {}, me.stage || S) : ''; } catch (e) { fail(o, e); continue; } if (n === o.key) continue; o.key = n; if (o.kind === 'live' && !o.say && !o.fake && !(o.q.p && o.q.p.b)) { if (!o.blank) { o.blank = 1; o.cv.getContext('2d').clearRect(0, 0, o.q.w, o.q.h); if (o.view.push) o.view.push(); } continue; } o.blank = 0; paint(o, D, nat); slow++; } return slow - n0;
  };
  me.flush = () => { all.forEach(o => { o.key = null; }); };
  me.show = on => { layer.style.display = on ? '' : 'none'; };
  me.paints = () => { const n = slow; slow = 0; return n; };
  return me;
}
