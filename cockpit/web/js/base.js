/* 仪表、HUD、影像、设置四页共用的：和车机说话、弹层、提示条、按钮和滑条。
   颜色、字号、按钮都在鸣野的 ui.css 里，类名和那边一样；css/center.css 只摆版面。
   每一页自己要有：
     paint()          照 S 画一遍。内容没变的不会动，所以随便叫
     DO               点了什么办什么：名字写在 data-do 里，值在 data-v 里
     leaf()           返回键：这一页里有下一层就退回去，返回 true
     hold(on)         有自己在动的东西才要：换到别的页了先停下，换回来接着动 */
'use strict';

const PAGE = (/[?&]page=(cluster|hud|eyes|set)\b/.exec(location.search) || [])[1] || 'cluster';
/** 鸣野那边的功能：换页、整屏、去给权限。单独打开这一页时没有 */
const Mega = (() => { try { return parent !== window && parent.Mega || null; } catch (e) { return null; } })();

const $ = (s, el) => (el || document).querySelector(s);
const esc = s => String(s == null ? '' : s).replace(/[&<>"']/g, c => '&#' + c.charCodeAt(0) + ';');
/** 内容变了才重画，滚到哪不变。滚动的位置只在滚过时才动：读一次、写一次，浏览器都要把整页排一遍 */
const put = (el, html) => { if (!el || el.h === html) return; const y = el.h ? el.scrollTop : 0; el.h = html; el.innerHTML = html; if (y) el.scrollTop = y; };
const dress = (el, c) => { if (el.className !== c) el.className = c; };
const unit = () => parseFloat(document.documentElement.style.fontSize);

/* 1rem 多大跟着鸣野的窗口走；单独打开时照 2736×980 自己算 */
function fit() {
  let up = ''; try { up = parent !== window && parent.document.documentElement.style.fontSize; } catch (e) { /* 不是同一家的页面 */ }
  document.documentElement.style.fontSize = up || Math.min(innerWidth / 27.36, innerHeight / 9.8) + 'px';
}
fit();
addEventListener('resize', fit);
window.setDark = dark => { document.body.classList.toggle('dark', dark); document.body.classList.toggle('light', !dark); };

// ------------------------------------------------------------------ 和车机说话

const waits = {};
let askN = 0;
window.got = (n, r) => { const f = waits[n]; delete waits[n]; if (f) f(r); };
/** 办一件事。办不成时 reject 一个 {error} */
const call = o => new Promise((ok, no) => {
  const end = r => r && r.error ? no(r) : ok(r);
  if (window.Bridge && Bridge.ask) { waits[++askN] = end; Bridge.ask(askN, JSON.stringify(o)); return; }
  fetch('/call', {method: 'POST', body: JSON.stringify(o)}).then(r => r.json()).then(end, () => no({error: '座舱没有在运行'}));
});

/* S 是车机那边的全部状况；PICKS 是有哪些主题、颜色可以挑；lost 是从什么时候起问不到的 */
let S = null, PICKS = null, busy = 0, pollAt = 0, told = null, lost = 0;
/* 改了还没送到的设置：这时候问回来的是旧值，先不听它的 */
const fresh = {};
const names = k => (PICKS[k] || []).map(q => [q.id, q.name]);

function poll() {
  clearTimeout(pollAt); if (held) return Promise.resolve();
  return Promise.all([call({act: 'state'}), PICKS || call({act: 'looks'})]).then(a => {
    if (held) return;
    S = a[0]; PICKS = a[1]; lost = 0;
    S.set = Object.assign({}, S.set, fresh);
    if (S.say[0] !== told) { if (told != null && S.say[1]) say(S.say[1]); told = S.say[0]; }
    draw(); cover('');
  }, e => {
    /* 界面不在前面时座舱自己歇着，不算；刚叫起来要几秒，先等着 */
    if (held || e.rest) return;
    if (!lost) lost = Date.now();
    if (Date.now() - lost > 5000) { S = null; cover(window.Bridge ? SPIN : '<div class=b>座舱没有在运行</div>' + esc(e.error || '') + btn('再试一次', 'retry')); }
  }).catch(e => setTimeout(() => { throw e; })).then(() => { clearTimeout(pollAt); if (!held) pollAt = setTimeout(poll, S && hurry() ? 300 : 1000); });
}
/* 换到别的页去了，鸣野把这一页先留着：弹层收掉，不再问车机，也不画。换回来时鸣野接着会叫 megaChanged，那里重新问。
   @return 能不能留。还没问到过状况的不用留，下次从头打开 */
let held = false, hold = () => {};
window.panelHold = on => {
  if (held === on) return !!S; held = on; clearTimeout(pollAt);
  hold(on); if (on) { loose(); while (Sheet.close()); }
  return !!S;
};
const SPIN = '<i class=spin></i>';
/** 问不到车机时盖在上面的一层，空的是揭开。底下那页留着，问到了接着用。没起来的原因和「再试一次」由鸣野写在下面。有东西可看了，就让鸣野把这一页露出来 */
function cover(html) {
  let b = $('#gone');
  if (!b) { b = document.createElement('div'); b.id = 'gone'; b.className = 'empty'; document.body.appendChild(b); }
  put(b, html); if (b.hidden === !!html) b.hidden = !html;
  if ((S || lost) && window.Bridge && Bridge.ready) Bridge.ready();
}
cover(SPIN);
/** 正在办一件有进度的事，问得勤一点 */
const hurry = () => S.outs.some(o => o.state === 'trial') || S.job && !S.job.over || S.bench && S.bench.on || S.steerHeat && S.steerHeat.busy || S.cams && S.cams.ring && S.cams.ring.busy || S.importing >= 0;

/** 办完说一句，再问一遍状况 */
const run = (o, text) => call(o).then(r => { if (text || r && r.msg) say(text || r.msg); poll(); return r; }, e => { say(e.error); poll(); return null; });
/** 改画面的设置。先当它已经改好了，画面马上跟着变 */
function web(set) {
  Object.assign(fresh, set);
  S.set = Object.assign({}, S.set, set);
  draw();
  const done = () => { for (const k in set) if (fresh[k] === set[k]) delete fresh[k]; };
  return run({act: 'web', set}).then(r => { done(); return r; });
}
function draw() { if (!S || !PICKS || held) return; paint(); Sheet.paint(); }

const SAFE = '座舱刚才连着几次没开起来，先不投屏、不连车。解除后再试，还是这样就上报问题';
const source = n => S.sources.filter(q => q.name === n)[0];
/** 缺系统权限的，去鸣野的权限那里给；别的数据来源自己知道怎么办 */
const PERM = {'定位': 'place', '存储': 'store', '音乐': 'song'};
const mend = n => PERM[n] && Mega ? Mega.perm(PERM[n]).then(poll) : run({act: 'source', name: n});
/** 联网找歌词：会把什么发给谁。开关旁边、问车主的时候都写这一句 */
const lyricNote = () => '播放器不给歌词时才找。歌名、歌手、时长会发给 ' + S.song.at;

// ------------------------------------------------------------------ 弹层和提示条

/* 只有一个框，可以叠着开：关掉上面的，底下那个接着显示。
   Sheet.open({id, title, html, foot, on, size, lock, back, closed})
     html()    里面画什么；foot() 底下的按钮 [[写什么, 名字, 样子], …]；on 点了办什么，没写的去找这一页的 DO
     size      wide 最宽，big 宽，不写是平常的；lock 没有叉，点外面也不关
     back()    按返回键先问它；closed() 关掉以后叫一次 */
const Sheet = (function () {
  const me = {esc}, list = [], mask = document.createElement('div'), box = document.createElement('section');
  let now = null, out = false;
  mask.id = 'mask'; box.id = 'sheet'; mask.appendChild(box); document.body.appendChild(mask);
  const top = () => list[list.length - 1];
  function paint() {
    const q = top();
    if (!q) { now = null; mask.className = ''; box.innerHTML = ''; return; }
    const o = q.o, keys = o.foot ? o.foot() : [], title = typeof o.title === 'function' ? o.title() : o.title;
    if (now !== q) {
      if (now && now.body) now.y = now.body.scrollTop;
      now = q;
      box.innerHTML = '<header><h2></h2>' + (o.lock ? '' : '<button class=x data-do=close>' + svg('x') + '</button>') + '</header><div class=body></div>';
      q.body = $('.body', box); q.fresh = true;
    }
    if ($('h2', box).textContent !== title) $('h2', box).textContent = title;
    put(q.body, (o.html ? o.html() : '') + (keys.length ? '<div class=foot>' + keys.map(k => btn(esc(k[0]), k[1], '', k[2])).join('') + '</div>' : ''));
    if (q.fresh) { q.fresh = false; q.body.scrollTop = q.y || 0; }
    dress(mask, 'show ' + (o.size || '') + ($('input,textarea', q.body) ? ' type' : ''));
  }
  function shut(q) { const i = list.indexOf(q); if (i < 0) return; list.splice(i, 1); if (document.activeElement) document.activeElement.blur(); paint(); if (q.o.closed) q.o.closed(); }
  me.open = o => { const old = list.filter(q => q.o.id === o.id)[0]; if (old) list.splice(list.indexOf(old), 1); list.push({o, y: old ? old.y : 0}); paint(); return top().body; };
  me.paint = () => { if (list.length && !busy) paint(); };
  me.is = id => id ? list.some(q => q.o.id === id) : list.length > 0;
  me.close = id => { const q = id ? list.filter(x => x.o.id === id)[0] : top(); if (q) shut(q); return !!q; };
  me.back = () => { const q = top(); if (!q) return false; if (!(q.o.back && q.o.back()) && !q.o.lock) shut(q); return true; };
  /** 问一句。keys = [[写什么, 做什么, 样子], …]，自动带一个“取消”。没答就关掉的叫一次 not()，换到别的页收起来的不算 */
  me.ask = (title, text, keys, no, not) => {
    const on = {}; let hit = false; keys.forEach((k, i) => { on['k' + i] = () => { hit = true; me.close('ask'); if (k[1]) k[1](); }; });
    me.open({id: 'ask', title, on, closed: () => { if (not && !hit && !held) not(); }, html: () => text ? '<p class=para>' + esc(text).replace(/\n/g, '<br>') + '</p>' : '', foot: () => (no === null ? [] : [[no || '取消', 'close', '']]).concat(keys.map((k, i) => [k[0], 'k' + i, k[2] || '']))});
  };
  /** 让人写几个字 */
  me.type = (title, value, hint, done) => {
    const ok = () => { const v = $('.field', body).value.trim(); me.close('type'); done(v); }, body = me.open({id: 'type', title, on: {ok}, html: () => '<input class=field maxlength=60 placeholder="' + esc(hint) + '" value="' + esc(value) + '">', foot: () => [['取消', 'close', ''], ['好', 'ok', 'hi']]}), e = $('.field', body);
    e.focus(); e.addEventListener('keydown', x => { if (x.key === 'Enter') ok(); });
  };
  /* 按下和松开都在外面才算点外面：打字时弹层会往上挪，松手时手指底下可能已经是外面了 */
  mask.addEventListener('pointerdown', e => { out = e.target === mask; });
  mask.addEventListener('click', e => {
    e.stopPropagation(); const q = top(); if (!q) return;
    if (e.target === mask) { if (out && !q.o.lock) shut(q); return; }
    const b = e.target.closest('[data-do]'); if (!b || b.disabled) return; const d = b.dataset.do, f = q.o.on && q.o.on[d] || (d === 'close' ? () => shut(q) : DO[d]); if (f) f(b.dataset.v || '', b);
  });
  return me;
})();
const ask = Sheet.ask;

let sayT = 0;
function say(text) {
  if (!text) return; let e = $('#toast'); if (!e) { e = document.createElement('div'); e.id = 'toast'; document.body.appendChild(e); }
  e.textContent = text; e.className = 'show'; clearTimeout(sayT); sayT = setTimeout(() => { e.className = ''; }, 2200 + text.length * 90);
}
Sheet.say = window.say = say;

// ------------------------------------------------------------------ 页面上的零件

const ICON = {
  x: 'M5.5 3.7L12 10.2l6.5-6.5 1.8 1.8-6.5 6.5 6.5 6.5-1.8 1.8-6.5-6.5-6.5 6.5-1.8-1.8 6.5-6.5-6.5-6.5z',
  go: 'M9 4l8 8-8 8-1.8-1.8 6.200-6.200-6.200-6.200z',
  back: 'M15 4l1.800 1.800-6.200 6.200 6.200 6.200L15 20l-8-8z',
  edit: 'M16.2 2.5l5.3 5.3L8 21.3 2 22l.7-6zM14.7 7.3L5.2 16.8l-.3 2.3 2.3-.3 9.500-9.500z',
  pulse: 'M1 10.8h4.7L9 3l5.2 13.7 2.2-5.900H23v2.400h-4.900L14.2 23 9 9.300l-1.600 3.900H1z',
  cast: 'M2 4h20v14h-7v-2.400h4.600V6.400H4.400V9H2zM2 11a9 9 0 0 1 9 9H8.600A6.600 6.600 0 0 0 2 13.400zM2 15.500A4.500 4.500 0 0 1 6.500 20H2z',
  way: 'M12 1.500L21.500 21l-9.500-4.300L2.500 21zM12 7.200L7.500 16.300l4.500-2 4.500 2z',
  car: 'M4.6 5.200A2.600 2.600 0 0 1 7 3.500h10a2.600 2.600 0 0 1 2.400 1.700L21.300 10a2.500 2.500 0 0 1 1.200 2.200V20.500h-3.600v-2.300H5.100v2.300H1.500v-8.300A2.500 2.500 0 0 1 2.700 10zM7.200 5.900L5.700 9.700h12.600l-1.500-3.800zM5.600 12.200a1.600 1.600 0 1 0 0 3.200 1.600 1.600 0 0 0 0-3.200zM18.400 12.200a1.600 1.600 0 1 0 0 3.200 1.600 1.600 0 0 0 0-3.200z',
  wheel: 'M12 1.500a10.500 10.500 0 1 0 0 21 10.500 10.500 0 0 0 0-21zm0 2.400a8.100 8.100 0 0 1 7.700 5.600l-5.200.5a3.300 3.300 0 0 0-5 0l-5.200-.5A8.100 8.100 0 0 1 12 3.900zM3.900 12l5 .900a3.300 3.300 0 0 0 1.900 2.300v4.800A8.100 8.100 0 0 1 3.900 12zm9.300 8v-4.800a3.300 3.300 0 0 0 1.900-2.300l5-.900a8.100 8.100 0 0 1-6.900 8z',
  phone: 'M7.500 1.500h9A1.500 1.500 0 0 1 18 3v18a1.500 1.500 0 0 1-1.500 1.500h-9A1.500 1.500 0 0 1 6 21V3a1.500 1.500 0 0 1 1.500-1.500zM8.300 4.500v13h7.400v-13zM10.700 19h2.600v1.500h-2.600z',
  pic: 'M2 4h20v16H2zM4.400 6.400v8.900L9 10.500l4.600 4.700 2.200-2.200 3.800 3.700V6.400zM15.700 8a1.700 1.700 0 1 1 0 3.400 1.700 1.700 0 0 1 0-3.400z',
  file: 'M2 4h8l2.200 2.600H22V20H2zM4.400 6.400v11.200h15.200V9h-8.500L8.900 6.400z',
  find: 'M10 2a8 8 0 1 1 0 16 8 8 0 0 1 0-16zm0 2.500a5.500 5.500 0 1 0 0 11 5.500 5.500 0 0 0 0-11zM15.200 17l1.800-1.800 5 5-1.800 1.800z',
  film: 'M2 4h20v16H2zM4.400 6.400v11.200h15.200V6.400zM9.500 8.300l6.300 3.700-6.300 3.700z'
};
const svg = n => '<svg viewBox="0 0 24 24"><path fill-rule="evenodd" d="' + ICON[n] + '"/></svg>';
const val = v => v === '' || v == null ? '' : ' data-v="' + esc(v) + '"';
/** 按钮：写什么（可以是 HTML）、办什么、值、样子、点不了、图标 */
const btn = (t, d, v, c, off, icon) => '<button class="btn ' + (c || '') + '" data-do=' + d + val(v) + (off ? ' disabled' : '') + '>' + (icon ? svg(icon) : '') + t + '</button>';
/** 一行：标题、说明，右边放按钮或开关。tap 是整行点了办什么，右边画个箭头 */
const row = (t, note, right, tap, v) => '<div class="line' + (tap ? ' tap" data-do=' + tap + val(v) : '"') + '><div><div class=t>' + esc(t) + '</div>' + (note ? '<div class=d>' + esc(note) + '</div>' : '') + '</div>' + (right || '') + (tap ? svg('go') : '') + '</div>';
/** 标题在上、控件在下的一块，控件宽的时候用 */
const opt = (t, x, note) => '<div class=opt><div class=t>' + t + '</div>' + x + (note ? '<div class=d>' + esc(note) + '</div>' : '') + '</div>';
/** 几选一。d 办什么，k 是哪一项，v 现在的，l = [[值, 写什么, 点不了], …] */
const many = (c, d, k, v, l) => '<div class="' + c + '">' + l.map(q => '<button data-do=' + d + ' data-k="' + k + '" data-v="' + esc(q[0]) + '"' + (q[2] ? ' disabled' : '') + ('' + q[0] === '' + v ? ' class=cur' : '') + '>' + q[1] + '</button>').join('') + '</div>';
const seg = (k, v, l, d) => many('seg', d || 'set', k, v, l), pick = (k, v, l, n, d) => many('pick c' + (n || 4), d || 'set', k, v, l);
const sw = (k, on, d) => '<button class="sw' + (on ? ' on' : '') + '" data-do=' + (d || 'sw') + val(k) + '></button>';
const sub = t => '<div class=sub>' + t + '</div>', empty = (t, note, more) => '<div class=empty><div class=b>' + t + '</div>' + (note || '') + (more || '') + '</div>';

/* 滑条：整块都能拖。LVL[名字] = {text(v) 怎么写, go(v, 松手了没有) 怎么改}，没有 go 的是画面设置里的同名一项 */
const LVL = {}, pct = v => Math.round(v * 100) + '%', way = (a, b) => v => (v > 0 ? b + ' ' : v < 0 ? a + ' ' : '') + Math.abs(v);
const share = (v, a, b) => Math.max(0, Math.min(100, (v - a) / (b - a) * 100));
const lvl = (k, t, a, b, s, v) => '<div class=lvl data-lvl="' + k + '" data-a=' + a + ' data-b=' + b + ' data-s=' + s + '><i style="width:' + share(v, a, b) + '%"></i><span>' + t + '</span><b>' + (LVL[k] ? LVL[k].text(v) : v) + '</b></div>';
let drag = null, sentAt = 0;
function slide(e, done) {
  const el = drag.el, q = el.dataset, a = +q.a, b = +q.b, s = +q.s, r = el.getBoundingClientRect(), z = .2 * unit(), p = Math.max(0, Math.min(1, (e.clientX - r.left - z) / (r.width - 2 * z)));
  const v = +(Math.round((a + p * (b - a)) / s) * s).toFixed(3);
  if (v !== drag.v) { drag.v = v; $('i', el).style.width = share(v, a, b) + '%'; $('b', el).textContent = LVL[drag.k] ? LVL[drag.k].text(v) : v; }
  /* 拖着的时候先送过去看效果，一秒最多十来次 */
  if (!done && performance.now() - sentAt < 80) return; sentAt = performance.now();
  const go = LVL[drag.k] && LVL[drag.k].go; if (go) return go(v, done);
  if (done) return web({[drag.k]: v});
  S.set = Object.assign({}, S.set, {[drag.k]: v}); if (window.sliding) sliding(drag.k); call({act: 'web', set: {[drag.k]: v}}).catch(() => 0);
}
/* 横着拖才算，竖着拖还是滚页面；点一下也算。
   按着的那一条中途被重画换掉了，松手就收不到：又有手指按下来时，上一次的先了结，不然滑条就再也拖不动 */
const loose = () => { if (drag && drag.on) busy--; drag = null; };
document.addEventListener('pointerdown', e => { if (e.isPrimary) loose(); const el = e.target.closest && e.target.closest('[data-lvl]'); if (el && !drag) drag = {el, k: el.dataset.lvl, id: e.pointerId, x: e.clientX, v: null, on: false}; });
document.addEventListener('pointermove', e => { if (!drag || drag.id !== e.pointerId) return; if (!drag.on) { if (Math.abs(e.clientX - drag.x) < 8) return; drag.on = true; busy++; } slide(e); });
const drop = e => { if (!drag || drag.id !== e.pointerId) return; const q = drag; if (q.on) busy--; if (q.on || e.type === 'pointerup') slide(e, true); drag = null; };
document.addEventListener('pointerup', drop);
document.addEventListener('pointercancel', e => { if (drag && drag.id === e.pointerId && drag.on) { /* 系统把手势收走了，停在刚才那里 */ const v = drag.v, k = drag.k; busy--; drag = null; const go = LVL[k] && LVL[k].go; if (v != null) { if (go) go(v, true); else web({[k]: v}); } } else if (drag && drag.id === e.pointerId) drag = null; });

// ------------------------------------------------------------------ 每一页都有的动作

const DO = {
  retry: () => { lost = 0; cover(SPIN); poll(); },
  set: (v, el) => web({[el.dataset.k]: v}),
  sw: v => web({[v]: !S.set[v]}),
  mend, page: v => { if (Mega) Mega.go(v); },
  safeOff: () => run({act: 'safeOff'}, '已经解除')
};
document.addEventListener('click', e => { const b = e.target.closest('[data-do]'); if (!b || b.disabled || !S && b.dataset.do !== 'retry') return; const f = DO[b.dataset.do]; if (f) f(b.dataset.v || '', b); });

let leaf = () => false;
window.goBack = () => Sheet.back() || leaf();
/** 鸣野那边变了。权限可能刚给过，重新看一遍 */
window.megaChanged = () => { if (S || lost) poll(); };
