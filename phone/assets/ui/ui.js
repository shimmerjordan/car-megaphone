'use strict';
/*
 * 手机端界面。原生那头是 Host.java：
 *   PhoneHost.call(json)  me/… 是手机自己的，car/… 原样转给车机（和车机界面用同一套接口）
 *   PhoneHost.live(序号)  取实时音波和话筒状态
 * 有变化时原生会调 __me()，这里就来拉一次状态。
 */
var H = window.PhoneHost, Q = null, S = null, tab = 'talk';

// ------------------------------------------------------------------ 小工具

function $(s, el) { return (el || document).querySelector(s); }
/** 内容变了才重画。手指正按着、拖着的那一组先不动，放下手再画（jig.js） */
function put(el, html) { if (el && el._h !== html && !jigHolds(el)) { el._h = html; el.innerHTML = html; } }
function esc(s) { return String(s).replace(/[&<>"]/g, function (c) { return {'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;'}[c]; }); }
function clock(ms) { var s = Math.max(0, Math.floor(ms / 1000)); return Math.floor(s / 60) + ':' + ('0' + s % 60).slice(-2); }
function span(ms) { return ms < 60000 ? (ms / 1000).toFixed(1) : clock(ms); }
function mb(n) { return n >= 1073741824 ? (n / 1073741824).toFixed(1) + ' GB' : n >= 1048576 ? (n / 1048576).toFixed(1) + ' MB' : Math.max(1, Math.round(n / 1024)) + ' KB'; }
function unit() { return parseFloat(document.documentElement.style.fontSize); }
function css(name, el) { return getComputedStyle(el || document.body).getPropertyValue(name).trim(); }
function two(n) { return ('0' + n).slice(-2); }
/** 几点几分；不是今天的带上日期 */
function when(t) { var d = new Date(t), n = new Date(); return (d.toDateString() === n.toDateString() ? '' : d.getMonth() + 1 + ' 月 ' + d.getDate() + ' 日 ') + d.getHours() + ':' + two(d.getMinutes()); }

var waiting = {}, callId = 0;
window.__res = function (id, d) { var f = waiting[id]; delete waiting[id]; if (f) f(d); };

/** 出错时自动提示；quiet = 不提示（定时拉状态用） */
function api(path, body, quiet) {
  return new Promise(function (done) {
    var id = ++callId;
    waiting[id] = done;
    var r = JSON.parse(H.call(JSON.stringify({id: id, path: path, body: body || {}})));
    if (r.sync) { delete waiting[id]; done(r.data); }
  }).then(function (d) { if (!d.ok && d.error && !quiet) toast(d.error); return d; });
}

var toastTimer;
/** warn = 要当心的事：黄的，带感叹号和小叉，放在上面，不会被按着的手挡住 */
function toast(text, warn) {
  if (!text) return;
  $('#toast').innerHTML = warn ? svg('warn') + '<span>' + esc(text) + '</span>' + btn('toastOff', '', '', 'x') : '<span>' + esc(text) + '</span>';
  $('#toast').className = warn ? 'show warn' : 'show';
  clearTimeout(toastTimer);
  toastTimer = setTimeout(toastOff, warn ? 7000 : 2000 + text.length * 90);
}
/** 收起来时样子不变，只是淡掉 */
function toastOff() { clearTimeout(toastTimer); $('#toast').classList.remove('show'); }
/* 一只手按着说话，另一只手点小叉：第二根手指点的不算 click */
document.addEventListener('pointerup', function (e) { if (!e.isPrimary && e.target.closest('#toast button')) toastOff(); });
window.toast = toast;

var ICON = {
  tick: 'M9.500 18.800L2.700 12l2.200-2.200 4.600 4.600L19.100 4.800 21.300 7z',
  warn: 'M12 2L23 21.500H1zM10.800 9v6.500h2.400V9zM10.800 17v2.300h2.400V17z',
  mic: 'M12 1.500a3.600 3.600 0 0 0-3.600 3.600v5.800a3.600 3.600 0 0 0 7.200 0V5.100A3.600 3.600 0 0 0 12 1.500zM4.900 10.400h2.200a4.900 4.900 0 0 0 9.800 0h2.200a7.100 7.100 0 0 1-6 7v2.500h3v2.200H7.900v-2.200h3v-2.500a7.100 7.100 0 0 1-6-7z',
  sound: 'M3 3h8v8H3zM13 3h8v8h-8zM3 13h8v8H3zM13.500 13l7.500 4-7.500 4z',
  file: 'M2.500 4h7l2.500 3h9.500v13h-19zM5 9.500v8h14v-8z',
  setup: 'M3 5h9v2.400H3zM18 5h3v2.400h-3zM13.500 3h3v6.400h-3zM3 11h3v2.400H3zM12 11h9v2.400h-9zM7.500 9h3v6.400h-3zM3 17h9v2.400H3zM18 17h3v2.400h-3zM13.500 15h3v6.400h-3z',
  stop: 'M5 5h14v14H5z', play: 'M6.500 3.500l14 8.500-14 8.500z', pause: 'M5 4h5v16H5zM14 4h5v16h-5z',
  prev: 'M4 4h3v16H4zM20.500 4v16L8.500 12z', next: 'M17 4h3v16h-3zM3.500 4v16l12-8z',
  x: 'M5.500 3.700L12 10.200l6.500-6.500 1.800 1.800-6.500 6.500 6.500 6.500-1.800 1.800-6.500-6.500-6.500 6.500-1.800-1.800 6.500-6.500-6.500-6.500z',
  plus: 'M10.700 3h2.600v7.700H21v2.600h-7.700V21h-2.600v-7.700H3v-2.600h7.700z',
  type: 'M3 4h18v3.600h-2.300V6.400h-5.500v11.200h2.300V20H8.500v-2.400h2.300V6.400H5.300v1.200H3z',
  up: 'M12 2.500l6.500 6.700-1.800 1.800-3.400-3.500V17h-2.600V7.500L7.300 11 5.500 9.200zM3 19h18v2.500H3z',
  swap: 'M7.500 3l4.500 4.500H8.700V17H6.300V7.500H3zM16.500 21L12 16.500h3.300V7h2.400v9.500H21z',
  less: 'M3 10.700h18v2.600H3z',
  more: 'M8.500 4l8 8-8 8-1.800-1.800L12.900 12 6.700 5.800z',
  back: 'M15.500 4l-8 8 8 8 1.800-1.800L11.100 12l6.200-6.200z',
  past: 'M12 1.500a10.500 10.500 0 1 0 0 21 10.500 10.500 0 0 0 0-21zm0 2.500a8 8 0 1 1 0 16 8 8 0 0 1 0-16zM10.800 6.500h2.400v4.900l3.700 2.300-1.300 2.100-4.800-3z',
  pic: 'M2 4h20v16H2zM4.400 6.400v8.900L9 10.500l4.600 4.700 2.200-2.200 3.800 3.700V6.400zM15.700 8a1.700 1.700 0 1 1 0 3.400 1.700 1.700 0 0 1 0-3.400z',
  lock: 'M6.500 10V7.500a5.500 5.500 0 0 1 11 0V10H20v12H4V10zM9 10h6V7.500a3 3 0 0 0-6 0z',
  unlock: 'M6.500 10V6.500a5.500 5.500 0 0 1 10.800-1.400l-2.400.600A3 3 0 0 0 9 6.500V10h11v12H4V10z',
  charge: 'M13.500 1.500L4.500 14h6l-1 8.500 10-13h-6.500z',
  belt: 'M12 1.500a3.300 3.300 0 1 0 0 6.600 3.300 3.300 0 0 0 0-6.600zM5 22.500V15a5.500 5.500 0 0 1 5.500-5.500h3A5.500 5.500 0 0 1 19 15v7.500zM14.700 10.400L6.800 20.500v2h2L17.100 12z',
  low: 'M1.500 6.500h18v11h-18zM3.700 8.700v6.600h13.600V8.700zM21 9.800h1.800v4.400H21zM5 10h2.800v4H5z',
  down: 'M10.700 2h2.600v9.200l3.500-3.500 1.800 1.800L12 16.100 5.400 9.500l1.800-1.800 3.500 3.500zM3 18.500h18V21H3z',
  ajar: 'M9.300 1.500h5.400a2.300 2.300 0 0 1 2.300 2.300v16.400a2.300 2.300 0 0 1-2.300 2.300H9.300A2.300 2.300 0 0 1 7 20.200V3.800a2.300 2.300 0 0 1 2.300-2.300zM8.900 9h6.200l-.900-2.600H9.800zM9.300 16.800h5.400v-1.900H9.300zM6 9.200v2.700l-4.300 3.700-1.500-1.700zM18 9.200v2.700l4.300 3.700 1.500-1.700z',
  door: 'M5 2h14v20H5zM7.500 4.500v7h9v-7zM14 13.700h2.500V16H14z',
  left: 'M10.500 4v5H21v6H10.500v5L2.500 12z',
  right: 'M13.500 4v5H3v6h10.500v5L21.500 12z',
  hazard: 'M12 2.500L22.500 21h-21zM12 7.300L5.500 18.700h13zM12 10.600l3.600 6.200H8.400z',
  start: 'M10.700 2h2.600v9.500h-2.600zM7.300 4.300l1.300 2.300a6.900 6.900 0 1 0 6.800 0l1.300-2.300a9.500 9.500 0 1 1-9.400 0z',
  car: 'M4.600 5.200A2.600 2.600 0 0 1 7 3.500h10a2.600 2.600 0 0 1 2.400 1.700L21.300 10a2.500 2.500 0 0 1 1.200 2.200V20.500h-3.600v-2.300H5.100v2.300H1.500v-8.300A2.500 2.500 0 0 1 2.700 10zM7.200 5.900L5.700 9.700h12.600l-1.500-3.800zM5.600 12.200a1.600 1.600 0 1 0 0 3.200 1.600 1.600 0 0 0 0-3.200zM18.400 12.200a1.600 1.600 0 1 0 0 3.200 1.600 1.600 0 0 0 0-3.200z',
  phone: 'M7.500 1.500h9A1.500 1.500 0 0 1 18 3v18a1.500 1.500 0 0 1-1.500 1.500h-9A1.500 1.500 0 0 1 6 21V3a1.500 1.500 0 0 1 1.500-1.500zM8.300 4.500v13h7.400v-13zM10.700 19h2.600v1.500h-2.600z',
  info: 'M12 1.500a10.500 10.500 0 1 0 0 21 10.500 10.500 0 0 0 0-21zM10.700 6h2.600v2.600h-2.600zM10.700 10.500h2.600V18h-2.600z',
  song: 'M9 4.200L20.500 2v13.700a3.400 3.400 0 1 1-2.500-3.300V6.700l-6.500 1.250v9.700A3.400 3.400 0 1 1 9 14.400z',
  radio: 'M18.600 1.300l1 2.200L10 7.500h10a2 2 0 0 1 2 2V20a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V9.500a2 2 0 0 1 1.300-1.870zM8.200 11a4 4 0 1 0 0 8 4 4 0 0 0 0-8zM14.500 11.500h5v2.200h-5zM14.500 16.300h5v2.200h-5z',
  off: 'M10.700 2h2.600v7h-2.600zM7.300 4.300l1.300 2.300a6.900 6.900 0 1 0 6.800 0l1.300-2.300a9.500 9.500 0 1 1-9.400 0zM8.500 12.500h7v2.600h-7z',
  find: 'M10 2a8 8 0 1 1 0 16 8 8 0 0 1 0-16zm0 2.500a5.500 5.500 0 1 0 0 11 5.500 5.500 0 0 0 0-11zM15.200 17l1.800-1.800 5 5-1.800 1.800z',
  again: 'M12 3.500V.800L6.500 5 12 9.200V6.100a6.200 6.200 0 1 1-6.200 6.200H3.200A8.800 8.800 0 1 0 12 3.500z',
  top: 'M3 2.500h18V5H3zM12 7l6.500 6.700-1.800 1.800-3.400-3.500V21.500h-2.600V12l-3.400 3.500-1.800-1.800z',
  drop: 'M5 9h14l-7 8z',
  rev: 'M12 3a10.500 10.500 0 0 1 9.100 15.700l-2.200-1.300a8 8 0 1 0-13.800 0l-2.200 1.300A10.500 10.500 0 0 1 12 3zM16.600 7.400l1.500 1.500-4 4.700a2.500 2.500 0 1 1-2-2zM8 18.500h8V21H8z',
  eye: 'M12 4.500c5 0 9 3.300 11 7.500-2 4.200-6 7.500-11 7.500S3 16.200 1 12c2-4.200 6-7.500 11-7.500zm0 2.400c-3.500 0-6.500 2-8.300 5.100 1.800 3.100 4.800 5.100 8.300 5.100s6.500-2 8.300-5.100C18.500 8.900 15.500 6.900 12 6.900zM12 8.700a3.300 3.300 0 1 1 0 6.600 3.300 3.300 0 0 1 0-6.600z',
  shot: 'M8.300 3.500h7.400l1.500 2.700H22V20H2V6.200h4.800zM4.400 8.600v9h15.200v-9zM12 9.300a3.800 3.800 0 1 1 0 7.600 3.800 3.800 0 0 1 0-7.600zM12 11.400a1.700 1.700 0 1 0 0 3.400 1.700 1.700 0 0 0 0-3.400z',
  turn: 'M2 9.500h15.500v11H2zM4.400 11.900v6.200h10.700v-6.200zM11 2.800h5.500a5 5 0 0 1 5 5v2.700h2.300l-3.500 4.300-3.500-4.300h2.300V7.800a2.600 2.600 0 0 0-2.600-2.600H11z'
};
function svg(name) { return '<svg viewBox="0 0 24 24"><path fill-rule="evenodd" d="' + ICON[name] + '"/></svg>'; }

/** 按钮。act = 动作名，可带一个参数：「play:abc」 */
function btn(act, text, cls, icon) {
  return '<button class="btn ' + (cls || '') + '" data-do="' + esc(act) + '">' + (icon ? svg(icon) : '') + '<span class="cut">' + esc(text) + '</span></button>';
}
function seg(act, cur, items) {
  return '<div class="seg">' + items.map(function (x) {
    return '<button class="' + (String(x[0]) === String(cur) ? 'cur' : '') + '" data-do="' + act + ':' + x[0] + '">' + x[1] + '</button>';
  }).join('') + '</div>';
}
function sw(act, on) { return '<button class="sw ' + (on ? 'on' : '') + '" data-do="' + act + ':' + (on ? 0 : 1) + '"></button>'; }
/** 车外的音量超过 8，功率太大，可能损伤喇叭 */
function hot(key, v) { return v > 8 && /^(talk|sfx|scene|level)$/.test(key); }
function lvl(key, label, v) { return '<div class="lvl' + (hot(key, v) ? ' hot' : '') + '" data-lvl="' + key + '"><i style="width:' + v * 10 + '%"></i><span>' + label + '<em>可能损伤喇叭</em></span><b>' + v + '</b></div>'; }
/** 一行：标题、说明、右边的控件；act 不为空时整行能点，右边是现在的值 */
function row(t, d, ctl, act, icon) {
  var tag = act ? 'button' : 'div';
  return '<' + tag + ' class="row"' + (act ? ' data-do="' + esc(act) + '"' : '') + '>' + (icon ? '<div class="ic">' + icon + '</div>' : '') + '<div><div class="t cut">' + t + '</div>' + (d ? '<div class="d">' + d + '</div>' : '') + '</div>'
    + (act ? '<span class="v cut">' + (ctl || '') + '</span>' + svg('more') : ctl || '') + '</' + tag + '>';
}
/** 名字很长的一行：标题能折行，按钮竖着排在右边 */
function item(t, d, ctl) { return '<div class="row long"><div><div class="t">' + t + '</div>' + (d ? '<div class="d">' + d + '</div>' : '') + '</div>' + (ctl ? '<div class="ops">' + ctl + '</div>' : '') + '</div>'; }
/** 标题在上、控件占满一行 */
function set(t, d, ctl) { return '<div class="set"><div class="t">' + t + '</div>' + (d ? '<div class="d">' + d + '</div>' : '') + ctl + '</div>'; }
function on() { return Q && Q.phase === 'on' && S; }
function ago(t) { var m = Math.round((Date.now() - t) / 60000); return m < 1 ? '刚刚' : m < 60 ? m + ' 分钟前' : m < 1440 ? Math.round(m / 60) + ' 小时前' : Math.round(m / 1440) + ' 天前'; }
/** 要更新的是哪几个：手机 phone、车机 car。忽略过的、换过没起来的不算 */
function olds() { return ['phone', 'car'].filter(function (w) { var u = Q.up[w]; return u.ver && !u.skip && !u.fell; }); }
/** 有新版，是哪一版 */
function news() { var a = olds(); return a.length ? Q.up[a[0]].ver : ''; }

// ------------------------------------------------------------------ 弹层

var sheetPaint = null, onClose = null, sheetTick = null, sheetKind = '';
function sheet(title, paint) {
  closeSheet();
  $('#sheet').innerHTML = '<header><h2 class="cut">' + esc(title) + '</h2><button class="x" data-do="close">' + svg('x') + '</button></header><div class="body"></div>';
  $('#mask').className = 'show';
  sheetPaint = function () { put($('#sheet .body'), paint()); };
  sheetPaint();
  skin();
}
function closeSheet() {
  if (!sheetPaint) return false;
  touchAt = Date.now();          // 按返回键关的也算碰过，popUp 先等一等：正好有一次刷新在路上，里面还写着要问，会刚关掉又弹出来
  sheetPaint = sheetTick = null;
  sheetKind = '';
  $('#mask').className = '';
  skin();
  if (document.activeElement) document.activeElement.blur();
  if (onClose) { var f = onClose; onClose = null; f(); }
  return true;
}
window.goBack = function () {
  if (closeSheet() || eyeBack() || guideBack() || jigEnd()) return true;
  if (tab === 'deck' && DK.page) { Do.deckPage(''); return true; }
  if (tab === 'file' && boxBack()) return true;
  if (tab === 'setup' && page) { Do.page(above()); return true; }
  if (tab !== 'talk') { go('talk'); return true; }
  return false;
};

// ------------------------------------------------------------------ 音波（和车机端同一种画法）

var wave = [], seq = 0, pos = 0, bits = 0;
var WV = '<svg class="wv"><path/><path/></svg>', STEP = 0.1, FAT = 0.06;

function bar(x, w, h, mid) { return 'M' + x.toFixed(1) + ' ' + (mid - h / 2).toFixed(1) + 'h' + w.toFixed(1) + 'v' + h.toFixed(1) + 'h-' + w.toFixed(1) + 'z'; }
function ink(el, d, color, d2, faint) {
  [[d, color], [d2 || '', faint || '']].forEach(function (v, i) {
    var p = el.children[i];
    if (p._d !== v[0]) { p._d = v[0]; p.setAttribute('d', v[0]); }
    if (p._c !== v[1]) { p._c = v[1]; p.style.fill = v[1]; }
  });
}
function shift(el, x) { x = x.toFixed(1); if (el._x !== x) { el._x = x; el.style.transform = 'translateX(' + x + 'px)'; } }
/** 正在进行的，新的从右边进来 */
function drawLive(el, color) {
  var u = unit(), step = STEP * u, top = seq / 2 - 1, k, n, d = '';
  pos = Math.abs(top - pos) > 12 ? top : pos + (top - pos) * 0.3;
  k = Math.floor(pos);
  if (el._k !== k + color) {
    el._k = k + color;
    var w = el.clientWidth, h = el.clientHeight, b = FAT * u;
    for (n = 0; n < w / step + 2; n++) {
      var i = wave.length - (seq - (k - n) * 2), v = i >= 0 ? Math.max(wave[i] || 0, wave[i + 1] || 0) : 0;
      d += bar(w - n * step - step / 2, b, Math.max(b, v / 100 * h), h / 2);
    }
    ink(el, d, color);
  }
  shift(el, (k - pos) * step);
}
/** 没声音时的一排点 */
function drawFlat(el, color) {
  var u = unit(), step = STEP * u, b = FAT * u, w = el.clientWidth, d = '';
  for (var x = (w / 2) % step - b / 2; x < w; x += step) d += bar(x, b, b, el.clientHeight / 2);
  el._k = '';
  ink(el, d, color);
  shift(el, 0);
}
/** 下面多了按键、歌词有两行，字就会碰到音波：音波矮一点让开，放不下就不画 */
function waveFit(st, el) {
  var t = $('.txt', st), end = t.offsetTop + t.offsetHeight, was = st.clientHeight + ' ' + end;
  if (el._fit === was) return;
  el._fit = was;
  el._k = '';
  var room = st.clientHeight - parseFloat(getComputedStyle(el).bottom) - end - 0.1 * unit();
  el.style.maxHeight = Math.max(0, room).toFixed(1) + 'px';
  el.style.visibility = room < 0.2 * unit() ? 'hidden' : '';
}
/** 录好的一段；done = 已经放到哪（0~1） */
function drawTake(el, a, done, color, faint) {
  var pad = 0.2 * unit(), step = (el.clientWidth - pad * 2) / a.length, h = el.clientHeight, p = '', q = '';
  for (var i = 0; i < a.length; i++) {
    var s = bar(pad + i * step, step * 0.6, Math.max(step * 0.6, a[i] / 100 * h), h / 2);
    if (i / a.length <= done) p += s; else q += s;
  }
  el._k = '';
  ink(el, p, color, q, faint);
  shift(el, 0);
}
function tinyWave(a) {
  var top = Math.max.apply(null, a.concat(1)), d = '';
  for (var i = 0; i < a.length; i++) { var h = Math.max(0.6, a[i] / top * 9.5); d += 'M' + i + ' ' + (10 - h) + 'h.55v' + h * 2 + 'h-.55z'; }
  return '<svg viewBox="0 0 ' + a.length + ' 20" preserveAspectRatio="none"><path d="' + d + '"/></svg>';
}

// ------------------------------------------------------------------ 各页

var V = {};
function since() { return S ? Date.now() - S.at : 0; }
function held() { return press && press.live && !press.cut; }
/** 正在当 K 歌话筒：声音从车内出来；歌在车外放、话筒又是在歌曲页开的，就从车外出来（Q.sing.far） */
function singing() { return !!Q && !!Q.sing && Q.sing.on; }
/** 喊话页选了从车内出声。车机端 1.10 以前没有这一路 */
function inCar() { return on() && !!S.sing && Q.to === 'in'; }
/** 唱着歌时，大字换成歌词：正在唱的一句，下一句 */
function singWords() {
  if (!singing() || !Q.sing.ready || Q.sing.hot || !on() || !M || !M.playing || !LY.timed) return '';
  var i = lyricRow(), a = LY.lines[i], b = LY.lines[i + 1];
  return '<h1 class="ly">' + (a && esc(a[1]) || '…') + '</h1><p>' + (b ? esc(b[1]) : '') + '</p>';
}

/* ---------- 喊话 ---------- */

/** off 没连上 / code 等车机点允许 / idle / wait 接通中 / ear 在听 / rec 在录 / turn 松手了，正在变声 / air 车外在响 */
function stageState() {
  if (singing()) return !Q.sing.ready ? 'wait' : Q.sing.far ? 'air' : 'ear';
  if (Q.phase === 'pair') return 'code';
  if (!on()) return 'off';
  var talking = bits & 2;
  if (held()) return Q.defer && !Q.song ? 'rec' : Q.air || Q.song ? 'air' : 'wait';
  if (Q.always) {
    if (Q.own) return 'wait';
    if (turning()) return 'turn';
    if (Q.air || Q.busy || Q.song) return 'air';
    return talking && Q.defer ? 'rec' : 'ear';
  }
  if (S.now && S.now.kind === 'take') return 'air';
  return turning() ? 'turn' : 'idle';
}
function turning() { return S.morph && S.morph.busy; }

V.talk = {
  open: function () {
    $('#view').innerHTML = '<div id="stage"><i class="ink"></i>' + WV + '<div class="key"></div><div class="txt"></div><div class="clock n"></div><div class="top"></div><div class="more"></div></div><section class="home"><div class="quick" data-jig="home"></div><div class="ctl"></div></section>';
  },
  timer: function () { if (on() && S.ktv && singing()) songPull(false); },
  paint: function () {
    var st = $('#stage'), s = stageState(), open = Q.mode === 'open', p = Q.phase, sing = Q.song, mine = singing(), inn = inCar(), T, more = '';
    if (!st) return;
    if (mine) {
      T = !Q.sing.ready ? ['正在接通', '点一下取消'] : Q.sing.hot ? ['有啸叫', '让手机离喇叭远一点']
        : [Q.sing.far ? '车外正在响' : '话筒开着', '声音从车' + (Q.sing.far ? '外喇叭' : '内音响') + '播放' + (Q.sing.ms ? '，晚 ' + (Q.sing.ms / 1000).toFixed(2) + ' 秒' : '') + '。点一下关闭'];
    } else if (s === 'off') {
      var known = Q.cars.length > 0;
      T = p === 'guest' ? ['已有手机连接', esc(Q.why)] : p === 'none' ? [Q.why ? '没连上车机' : '没找到车机', esc(Q.why) || (Q.lan ? '车机要打开「鸣野」，手机和车机连同一个热点或 Wi-Fi' : '手机没连 Wi-Fi，请先连接车机热点')]
        : p === 'pick' ? ['找到车机了', esc(Q.why) || '点「连接」，再到车机屏幕上核对数字']
        : p === 'join' ? ['正在连接', esc(Q.car)] : ['正在找车机', esc(Q.why) || (known ? '连上车机热点或同一个 Wi-Fi 后自动连接' : '请先连接车机热点，或和车机连同一个 Wi-Fi')];
      if (p === 'pick') more = Q.found.map(function (c) { return btn('join:' + c.host + ':' + c.port, '连接' + (c.name ? '「' + c.name + '」' : ' ' + c.host), 'hi'); }).join('');
      if (p !== 'join') more += (p === 'none' ? btn('find', '重新查找', 'hi') : '') + (Q.lan ? '' : btn('wifi', '去连 Wi-Fi')) + btn('host', '手动填地址');
      if (p === 'guest') more = btn('singGo', '当 K 歌话筒', 'hi', 'mic') + btn('find', '重新连接');
      if (p === 'off') more = btn('find', '连接车机', 'hi');
      if (Q.always) more += btn('alwaysOff', '关闭麦克风', 'hi', 'stop');      // 临时掉线时常开麦还在录，要能关
      if (p === 'find' || p === 'join') T[0] = '<i class="spin"></i>' + T[0];
    } else if (s === 'code') {
      T = ['看车机屏幕', '<div class="code n">' + esc(Q.code) + '</div>「' + esc(Q.car) + '」上的数字一致，就在车机上点「允许」。只需一次'];
      more = btn('cancel', '取消');
    } else if (held()) {
      T = s === 'rec' ? (press.away ? ['松手取消', '滑回来继续说'] : ['正在录', '松手播到车外，上滑取消'])
        : s === 'air' ? [sing ? '跟着歌唱' : '车外正在响', '松手停止'] : ['请讲', '车外马上响'];
    } else if (Q.always) {
      T = Q.own ? ['车里有人在说', '说完继续听'] : sing ? ['麦克风已打开', '人声会混到歌里，点一下关闭'] : s === 'air' ? ['车外正在响', Q.busy ? '播完继续听，点一下关闭' : '停止说话就不响，点一下关闭']
        : s === 'turn' ? [TURN, '换好就播到车外，点一下关闭'] : s === 'rec' ? ['正在录', '停下来就播到车外'] : bits & 2 ? ['听到了', '车外马上响'] : ['正在听', '说话就播到车外，点一下关闭'];
    } else if (press && press.cut) {
      T = ['已停止', '松手后再按住可以继续'];
    } else if (s === 'turn') {
      T = [TURN, '换好就播到车外'];
    } else if (s === 'air') {
      T = ['车外正在响', '按住可以接着说'];
    } else if (JIG.on) {
      T = ['调整常用句', '拖动排序<br>左上角替换，右上角删除'];
    } else if (inn) {
      T = ['点一下开话筒', '声音从车内音响播放，不往车外送'];
    } else T = sing ? (open ? ['点一下开麦', '跟着唱，车外是人声加伴奏'] : ['按住唱', '跟着唱，车外是人声加伴奏'])
      : open ? ['点一下打开', '说话就播到车外，锁屏也能用'] : ['按住说话', Q.defer ? '松手后播到车外，最响' : '边说边播，松手停'];
    /* 演练、车外喇叭还没适配：声音在车里 */
    if (on() && S.sandbox && !mine && !inn) T = T.map(function (x) { return x.replace('车外', '车里'); });
    if (on() && S.noext && s === 'idle' && !JIG.on && !inn) T[1] = '车外喇叭还没适配，声音先在车里放';
    if (on() && !Q.mic && !mine) { T = ['没有麦克风权限', '允许后手机才能当话筒']; more = btn('mic', '允许麦克风', 'hi'); }
    if (s === 'air' && !Q.always && !held()) more = '';
    var no = s === 'off' || on() && !Q.mic && !mine;
    if (no) s = 'off';
    st.dataset.to = inn ? 'in' : 'out';
    if (st.dataset.s !== s) { st.dataset.s = s; V.talk.ink = getComputedStyle(st).color; }
    put($('.key', st), svg(Q.always || mine || s === 'air' && !held() ? 'stop' : 'mic'));
    V.talk.say = '<h1>' + T[0] + '</h1><p>' + T[1] + '</p>';
    put($('.txt', st), singWords() || V.talk.say);
    var song = mine && on() && S.ktv && M && M.track;
    /* 车里车外正在响的，手机上都能停：刚说的那句在右上角停，常用句再点一下就停，别的（场景音、自动播放）在下面多一个键 */
    var now = on() && S.now, take = now && now.kind === 'take' && !held(), ring = now ? now.label : on() ? S.inside : '';
    if (now && (now.kind === 'take' || !mine && !inn && S.quick.some(function (x) { return x.ref === now.id; }))) ring = '';
    var hush = ring ? btn('hush', '停止播放「' + ring + '」', now && !S.sandbox ? 'go' : 'hi', 'stop') : '';
    put($('.top', st), '<span class="cut">' + (song && M.playing ? esc(M.track.title) : on() || mine ? esc(Q.car) : s === 'code' ? '' : '鸣野') + '</span>' + (take || s === 'turn' ? '<button data-do="hush">停止' + svg('stop') + '</button>' : on() && !sing && !mine && !inn && Q.mic ? '<button data-do="defer:' + (Q.defer ? 0 : 1) + '">' + (Q.defer ? '说完再播' : '边说边播') + svg('swap') + '</button>' : ''));
    put($('.more', st), more ? '<div class="acts">' + more + '</div>' : '');
    var home = $('.home');
    home.style.display = on() || mine ? '' : 'none';
    /* 当话筒、选了车内的时候不放常用句：那是往车外放的，容易点错 */
    if (mine && !drag) {
      put($('.quick', home), '');
      put($('.ctl', home), hush + (song ? '<div class="keys">' + songKeys() + '</div>' + tones() : inn ? sides() : '') + lvl('sing', '话筒音量', Q.sing.vol));
    } else if (on() && !drag) {
      put($('.quick', home), inn ? '' : (S.takes == null ? '' : '<button class="had" data-do="takes">' + svg('past') + '<span>说过的</span></button>') + S.quick.map(function (x) {
        var playing = S.now && S.now.id === x.ref;
        return jigCell(x.ref, '<button class="chip ' + (playing ? 'play' : '') + '" data-do="say:' + esc(x.ref) + '">' + (playing ? '<i></i>' : '') + '<span class="cut">' + esc(x.name) + '</span></button>');
      }).join('') + (S.quick.length < JIG_MOST ? '<button class="add' + (S.quick.length ? '' : ' bare') + '" data-do="jigAdd">' + svg('plus') + '<span>添加</span></button>' : ''));
      put($('.ctl', home), JIG.on ? btn('jigEnd', '完成', 'hi') : hush + (S.rev && S.rev.on ? btn('revOff', '停止' + (S.rev.out ? '车外' : '') + '声浪', S.rev.out ? 'go' : '', 'stop') : '') + (inn ? sides() + lvl('sing', '话筒音量', Q.sing.vol)
        : '<div class="duo">' + (S.sing ? sides() : '') + seg('mode', Q.mode, [['hold', '按住说'], ['open', '一直开着']]) + '</div>' + lvl('talk', S.sandbox ? '喊话音量' : '车外音量', S.vol.talk)));
    }
    /* 状态栏跟着上半屏变色 */
    var top = s === 'air' ? css('--air') : /^(ear|rec|code|turn)$/.test(s) ? css('--on') : css('--stage');
    skin(top, s === 'air' ? false : /^(ear|rec|code|turn)$/.test(s) ? !Q.dark : Q.dark);
  },
  draw: function () {
    var c = $('#stage .wv'), st = $('#stage'), k = $('#stage .clock');
    if (!c) return;
    var s = st.dataset.s;
    if (s === 'code' || s === 'off') { ink(c, '', ''); put(k, ''); return; }
    waveFit(st, c);
    if (s === 'air' && !held() && S && S.now && S.now.outline) {
      var ms = S.now.sounding ? S.now.ms + since() : 0;
      drawTake(c, S.now.outline, ms / S.now.dur, V.talk.ink, css('--airS'));
      put(k, span(Math.max(0, S.now.dur - ms)));
      return;
    }
    if (singing()) put($('.txt', st), singWords() || V.talk.say);
    if (s === 'turn') { drawFlat(c, V.talk.ink); put(k, ''); return; }
    if (held() || Q.always || singing()) { drawLive(c, s === 'wait' ? css('--t3') : V.talk.ink); put(k, singWords() ? '' : clock(Date.now() - (held() ? press.at : Q.from))); }
    else { drawFlat(c, css('--s3')); put(k, ''); }
    progress();
  }
};
/** 声音从哪里出来。换到车外要先确认，见 hornSheet */
function sides() { return seg('to', inCar() ? 'in' : 'out', [['out', '车外'], ['in', '车内']]); }
function songKeys() {
  return '<button class="cap" data-do="songBack">' + svg('again') + '重唱</button><button class="main" data-do="toggle">' + svg(M.playing || M.loading ? 'pause' : 'play') + '</button><button class="cap" data-do="step:1">' + svg('next') + '切歌</button>';
}
/** 正在放的那一块，颜色从左往右走 */
function progress() {
  var i = $('.play i');
  if (i && S && S.now) i.style.width = (S.now.sounding ? Math.min(100, ((S.now.ms + since()) % (S.now.dur + (S.now.loop ? 800 : 0))) / S.now.dur * 100) : 0) + '%';
}
var skinned = '', face = null;
/** 样式里的颜色 → 安卓认的 #RRGGBB、#AARRGGBB。under = 上面还盖着一层六成的黑 */
function paintOf(c, under) {
  var v = c[0] === '#' ? [1, 3, 5].map(function (i) { return parseInt(c.substr(i, 2), 16); }).concat(1) : (c.match(/[\d.]+/g) || [0, 0, 0, 0]).map(Number).concat(1).slice(0, 4), a = v[3];
  if (under) { v[3] = 1 - (1 - a) * 0.4; for (var i = 0; i < 3; i++) v[i] *= a * 0.4 / v[3]; }
  return '#' + (v[3] === 1 ? [] : [v[3] * 255]).concat(v.slice(0, 3)).map(function (x) { return two(Math.round(x).toString(16)); }).join('');
}
/** 状态栏、导航栏跟着页面的颜色。弹层打开时，上面跟着一起变暗，下面接着弹层的颜色。引导开着时上下都是它的底色，看摄像头时上下都是黑的 */
function skin(top, dark) {
  if (top) face = [top, dark];
  if (!face) return;
  var g = EY.on ? '#000000' : GD.on ? css('background-color', $('#guide')) : '', bottom = paintOf(g || (sheetPaint ? css('--s1', $('#sheet')) : css('--bg')));
  top = paintOf(g || face[0], !g && !!sheetPaint);
  dark = EY.on || (g ? document.body.classList.contains('dark') : face[1] || !!sheetPaint);
  var k = top + bottom + dark + Q.always + singing();
  if (k === skinned) return;
  skinned = k;
  api('me/bar', {top: top, bottom: bottom, dark: dark}, true);
}

/* ---------- 声音 ---------- */

/*
 * K = K 歌：连着的话筒、三个音量，车机 1.10 起才有。
 * 1.10.2 起（S.ktv）歌在车内、车外二选一，能点歌、去原唱、升降调，两端共用的在 song.js；以前的车机打开车外放歌是车里车外一起响
 */
var SAY = {list: [], who: 'f', voice: null}, kind = 'say', M = null, K = null, mAt = 0, songs = null, songSeq;

function pullSay() { return api('car/say', null, true).then(function (d) { if (d.ok) { SAY = d; again(); } }); }
function songApi(path, b) { return api('car/music/' + path, b); }
function songPull(list) {
  var no = songNo;
  return api('car/music', {list: list, scanSeq: songs && songSeq}, true).then(function (d) {
    if (!d.ok || !on()) return;
    if (!M || no === songNo) { M = d.play; K = d.sing || null; mAt = Date.now(); }          // 问了以后又改过的不算，见 song.js
    if (d.list) { songs = d.list; songSeq = d.scanSeq; }
    if (S.ktv) lyricPull();
    songShow();
  });
}
function songShow() {
  if (tab === 'talk') V.talk.paint(); else if (tab === 'sound' && kind === 'song') V.sound.paint();
  pickPaint();
}
function again() { if (tab === 'sound') V.sound.paint(); if (tab === 'setup' && (!page || page === 'one' || page === 'fx')) V.setup.paint(); if (sheetPaint) sheetPaint(); }

function tile(ref, name, extra) {
  var playing = S.now && S.now.id === ref;
  return '<button class="say ' + (playing ? 'play' : '') + '" data-do="say:' + esc(ref) + '"' + (ref.indexOf('lib:') ? '' : ' data-hold="item:' + esc(ref.slice(4)) + '"') + '>' + (playing ? '<i></i>' : '')
    + '<div class="b cut">' + esc(name) + '</div><div class="d">' + extra + '</div></button>';
}

V.sound = {
  open: function () {
    $('#view').innerHTML = '<div class="head"></div><div class="deckbox"></div><div class="scroll"></div>';
    $('.scroll').addEventListener('scroll', function () { if (kind === 'song' && songs && rows < songs.length && this.scrollTop + this.clientHeight > this.scrollHeight - 600) { rows += 120; V.sound.paint(); } });
    if (on() && !SAY.list.length) pullSay();
    if (on() && kind === 'song') songPull(true);
  },
  timer: function () { if (on() && kind === 'song') songPull(!songs || M && M.scanning); },
  paint: function () {
    if (!$('.head')) return;
    skin(css('--bg'), Q.dark);
    if (kind === 'song' && !songsOn()) kind = 'say';
    put($('.head'), [['say', '行车语'], ['sfx', '音效'], ['song', '歌曲']].slice(0, on() && songsOn() ? 3 : 2).map(function (x) { return '<button class="t ' + (x[0] === kind ? 'cur' : '') + '" data-do="kind:' + x[0] + '">' + x[1] + '</button>'; }).join('')
      + '<div class="sp"></div>' + (on() ? '<button class="ib" data-do="add">' + svg('plus') + '</button>' : ''));
    if (!on()) { put($('.deckbox'), ''); put($('.scroll'), offline('连上车机才能放声音') + btn('voices', '先下载、导入音色', 'big')); return; }
    if (kind !== 'song') put($('.deckbox'), '');
    if (kind === 'say') {
      var own = S.sounds.filter(function (x) { return x.voice; }), groups = {}, order = [];
      SAY.list.forEach(function (x) { if (!x.group) return; if (!groups[x.group]) { groups[x.group] = []; order.push(x.group); } groups[x.group].push(x); });
      var vcard = SAY.voice
        ? '<button class="vbar" data-do="voices"><div class="vic">' + svg('swap') + '</div><div class="vm"><div class="vt b cut">内置音频音色：' + esc(voiceName() || '普通话 女声') + '</div><div class="vd cut">热门拟人、趣味角色和各地口音</div></div><span class="vg">换音色</span></button>'
        : '<button class="vbar" data-do="who:' + (SAY.who === 'f' ? 'm' : 'f') + '"><div class="vic">' + svg('swap') + '</div><div class="vm"><div class="vt b cut">内置音频音色：' + (SAY.who === 'f' ? '普通话 女声' : '普通话 男声') + '</div><div class="vd cut">点一下切换男声或女声</div></div><span class="vg">换一个</span></button>';
      put($('.scroll'), vcard
        + (own.length ? '<div class="sub"><span>我的，长按可以改名、删除、存到手机</span></div><div class="says">' + own.map(function (x) { return tile('lib:' + x.id, x.name, span(x.dur) + ' 秒'); }).join('') + '</div>' : '')
        + order.map(function (g) {
          return '<div class="sub"><span>' + g + '</span></div><div class="says">'
            + groups[g].map(function (x) { return tile('say:' + x.id, x.name, esc(x.text)); }).join('') + '</div>';
        }).join(''));
    } else if (kind === 'sfx') {
      var sfx = S.sounds.filter(function (x) { return !x.voice; });
      put($('.scroll'), sfx.length ? (drag ? $('.scroll')._h : lvl('sfx', '音效音量', S.vol.sfx) + '<div class="sub"><span>长按可以改名、删除、存到手机</span></div><div class="says">' + sfx.map(function (x) { return tile('lib:' + x.id, x.name, tinyWave(x.wave)); }).join('') + '</div>')
        : '<div class="note">还没有音效。点右上角的加号添加，也可以用自带的。</div>' + btn('builtins', '放入自带音效', 'big'));
    } else if (S.ktv) songPage();
    else {
      var t = M && M.track, busy = M && (M.playing || M.loading), here = M && M.out === 'in';
      if (M && !drag) put($('.deckbox'), '<div class="deck ' + (busy && !here ? 'air' : '') + '"><div class="hd"><div><div class="b cut">' + (t ? esc(t.title) : '选一首歌') + '</div><div class="d cut">'
        + (M.error ? esc(M.error) : M.out === 'error' ? esc(M.out_error) : M.out === 'on' ? '车里车外同步播放' : t ? esc(t.artist || t.from) : here ? '只在车里播放' : '车里车外同步播放') + '</div></div><div class="times n"></div></div><div class="bar"><i></i></div>'
        + '<div class="keys"><button data-do="step:-1">' + svg('prev') + '</button><button class="main" data-do="toggle">' + svg(busy ? 'pause' : 'play') + '</button><button data-do="step:1">' + svg('next') + '</button>'
        + (here ? btn('singGo', singing() ? '关闭话筒' : '当话筒唱', singing() ? 'hi' : '', 'mic') : btn('sing', '开麦唱', '', 'mic')) + '</div></div>');
      if (!drag) put($('.scroll'), (!M ? '' : !here ? lvl('level', '伴奏音量', M.level) : lvl('k_song', '伴奏', K.song) + (K.mics.length ? lvl('k_vol', '人声', K.vol) + lvl('k_echo', '混响', K.echo)
        + '<div class="note">连着的话筒：' + esc(K.mics.map(function (m) { return m.name; }).join('、')) + '</div>' : '')) + (songs || []).map(function (x) {
        return '<button class="row ' + (t && t.id === x.id ? 'cur' : '') + '" data-do="pickSong:' + esc(x.id) + '"><div><div class="t cut">' + esc(x.title) + '</div><div class="d cut">' + esc(x.artist || x.from) + '</div></div><span class="v n">' + (x.dur ? clock(x.dur) : '') + '</span></button>';
      }).join('') + '<div class="note">只能播放车机和 U 盘里的歌曲文件' + (here ? '，原唱不会去掉' : '') + '。手机里的歌，点右上角的加号传过去。</div>'
        + (here ? '<div class="note">最多 ' + K.most + ' 部手机一起唱，都要装手机端。伴奏也可以用车机上其他软件放。</div>' : ''));
    }
  },
  draw: function () {
    progress();
    if (kind !== 'song' || !M || !$('.bar i')) return;
    var dur = Math.max(1, M.dur), at = drag && drag.bar ? drag.v * dur : Math.min(dur, M.pos + (M.playing ? Date.now() - mAt : 0));
    $('.bar i').style.width = at / dur * 100 + '%';
    put($('.times'), M.track ? clock(at) + ' / ' + clock(dur) : '');
  }
};
/** 歌曲页，车机端 1.10.2 起的 */
function songPage() {
  if (!M || drag) return;
  var t = M.track, out = S.music;
  put($('.deckbox'), '<div class="deck ' + ((M.playing || M.loading) && out && !S.sandbox ? 'air' : '') + '"><div class="hd"><div><div class="b cut">' + (t ? esc(t.title) : '选一首歌') + '</div><div class="d cut">' + (songHow() || (t ? songBy(t) : '点歌名马上放，点加号排队')) + '</div></div><div class="times n"></div></div><div class="bar"><i></i></div>'
    + '<div class="keys">' + songKeys() + btn('singGo', singing() ? '关闭话筒' : '当话筒唱', singing() ? 'hi' : '', 'mic') + '</div>' + tones() + '</div>');
  put($('.scroll'), seg('where', out ? 'out' : 'in', [['in', '车内'], ['out', '车外']]) + (out ? lvl('level', '伴奏', M.level) : lvl('k_song', '伴奏', K.song))
    + (K.mics.length ? lvl('k_vol', '人声', K.vol) + lvl('k_echo', '混响', K.echo) + '<div class="note">连着的话筒：' + esc(K.mics.map(function (m) { return m.name; }).join('、')) + '</div>' : '')
    + '<div class="shelf">' + shelfKeys() + '</div>' + (shelf === 'wait' ? waitRows() : songRows() + '<div class="note">能放车机和 U 盘里的歌曲、MV。手机里的，点右上角的加号传过去，同名的 .lrc 歌词一起传就会显示。最多 ' + K.most + ' 部手机一起唱，都要装手机端。</div>'));
}
/** 点歌：打字找，中文、拼音首字母都行 */
function pickSheet() {
  sheet('点歌', function () { return '<input class="field" id="songQ" maxlength="20" autocomplete="off" placeholder="歌名、歌手，或拼音首字母"><div class="hits"></div>'; });
  sheetKind = 'pick';
  $('#songQ').addEventListener('input', pickPaint);
  pickPaint();
}
/** 车外放歌默认关着，在设置里打开；车里放歌、当话筒从车机端 1.10 起一直能用。车机端 1.6 以前没有这个开关，一直是开的 */
function songsOn() { return !!S && (S.music !== false || !!S.sing); }
function offline(text) { return '<div class="note">' + text + '。</div>' + btn('goTalk', '去连接', 'hi big'); }

function itemSheet(id) {
  var x = S.sounds.filter(function (s) { return s.id === id; })[0], sure = false;
  if (!x) return;
  sheet(x.name, function () {
    return '<input class="field" id="newName" maxlength="30" value="' + esc(x.name) + '"><div class="foot">' + btn('rename:' + id, '保存', 'hi') + '</div>'
      + '<div class="foot">' + btn('take:' + id, '存到手机') + btn('del:' + id, sure ? '确定删除' : '删除', sure ? 'go' : '') + '</div>';
  });
  itemSheet.sure = function () { var was = sure, n = $('#newName').value; sure = true; sheetPaint(); $('#newName').value = n; return was; };
}

function addSheet() {
  sheet('添加声音', function () {
    return '<div class="stack">' + btn('rec', '录一句', '', 'mic') + btn('tts', '打字转语音', '', 'type') + btn('pick:' + HEAR, songsOn() ? S.ktv ? '传手机里的音频、歌曲、MV' : '传手机里的音频、歌曲' : '传手机里的音频', '', 'up') + btn('packs', '导入、导出音色和声音', '', 'swap') + '</div>';
  });
}

/* 音色页要的几样，见 voice.js。没连着车机时照样能下载、导入，先存在手机上。VL = 有哪些音色 */
var VL = null;
function voiceHas() { return on() ? SAY.voice : VL && {list: VL, now: ''}; }
/** 平常由手机下好传过去；手机没在下，就看车机自己下得怎么样 */
function voiceNet() { return !on() || !SAY.voice || Q.shop.id || Q.shop.why ? Q.shop : SAY.voice.shop; }
function voiceGot(d) { if (d.voice) SAY.voice = d.voice; again(); return d; }
function voicePull() {
  if (on()) return Promise.all([pull(), api('car/voice', null, true).then(voiceGot)]);
  return api('me/voice', null, true).then(function (d) { VL = d.list; again(); }).then(pull);
}
function voiceGo(b) {
  var x = voiceOf(b.id);
  if (b.op === 'cancel' ? !Q.shop.id : x && x.have) return api('car/voice', b).then(voiceGot);
  return api('me/voice', {op: b.op === 'cancel' ? 'cancel' : 'get', id: b.id, use: b.op === 'use'}).then(pull);
}
function voiceElse() { return (Q.shop.why && on() ? btn('voiceCar:' + Q.shop.bad, '让车机自己下载', 'big') : '') + jobs('pack', true); }

/** 音色包、声音包：选文件导入，存到手机。没连着车机时先存着，连上自动传过去 */
function packSheet() {
  sheet('导入、导出', function () {
    var c = on(), v = c && SAY.voice, have = v ? v.list.filter(function (x) { return x.have; }) : [], now = have.filter(function (x) { return x.id === v.now; })[0];
    function out(what, t, d, yes) { return row(t, d, yes ? btn('packOut:' + what, '导出', 'small') : ''); }
    return (c && !v ? '<p class="para">车机端更新到 1.10.5 后才能导入、导出。</p>' : btn('packIn', '选文件导入到车机', 'hi big', 'up') + '<p class="para">音色包和声音包都是 zip 文件。' + (c ? '' : '现在没连车机，先存在手机上，连上自动传过去。') + '</p>') + jobs('pack')
      + (v ? '<div class="sub"><span>导出到手机的「下载」</span></div>' + out('mine', '我的声音', S.sounds.length ? S.sounds.length + ' 段行车语和音效' : '还没有自己的声音', S.sounds.length) + out('all', '全部音色', have.length ? '车机上有 ' + have.length + ' 个' : '还没有下载或导入', have.length)
        + (now ? out(now.id, esc(now.name), '正在用的音色', true) : '') : '') + row('音色包的下载地址', voiceUrl(), '', 'web:https://' + voiceWeb());
  });
  sheetKind = 'packs';
}

/** 录一句：按住录，松手停。满意了播出去或者存起来 */
var take = null;
function recSheet() {
  take = null;
  sheet('录一句', function () {
    var live = press && press.rec;
    return '<div class="recbox ' + (live ? 'on' : '') + '">' + WV + '<p>' + (live ? '松手停止' : take ? '按住重录' : '按住这里说话') + '</p></div>'
      + (take ? '<input class="field" id="recName" maxlength="30" placeholder="名字（可不填）" style="margin-top:.12rem"><div class="foot">' + btn('recDo:play', '试听', '', 'play') + btn('recDo:save', '存到行车语') + btn('recDo:out', '播到车外', 'go') + '</div>' : '');
  });
  sheetTick = function () {
    var c = $('.recbox .wv');
    if (press && press.rec && !press.told && Date.now() - press.at > 10000) { press.told = true; toast('已录 10 秒。' + (S && S.guard && !S.guard.usb && S.guard.most <= 60 ? '车外最多连续响 ' + lasts(S.guard.most) : '播放太久可能损伤车外喇叭'), true); }
    if (press && press.rec) drawLive(c, css('--onT')); else if (take) drawTake(c, take.wave, 1, css('--t1')); else drawFlat(c, css('--s3'));
  };
  onClose = function () { api('me/rec', {op: 'drop'}, true); };
}

function ttsSheet() {
  sheet('打字转语音', function () {
    return '<textarea class="field" id="ttsText" maxlength="120" placeholder="输入文字，最多 120 字"></textarea><div class="foot">' + btn('ttsDo:save', '存到行车语') + btn('ttsDo:play', '播到车外', 'go') + '</div>';
  });
  $('#ttsText').focus();
}

/* ---------- 座舱（deck.js）---------- */

V.deck = DeckView;

/* ---------- 文件 ---------- */

var D = null;
function pullFiles() { return api('me/ls', {kind: 'file'}, true).then(function (d) { D = d; if (tab === 'file') V.file.paint(); }); }

V.file = {
  /* 座舱开着时看得到整个存储，那一页在 disk.js；没开还是只有 Download */
  open: function (less) {
    $('#view').innerHTML = '<div class="head"></div><div class="scroll"></div><div class="boxbar"></div>';
    D = null;
    if (!less) BX.off = '';
    BX.was = !!on() && boxHas();
    if (BX.was) boxEnter(); else if (on()) pullFiles();
  },
  timer: function () { if (on() && BX.job) boxJob(); },
  paint: function () {
    if (!$('.head')) return;
    skin(css('--bg'), Q.dark);
    if (on() && boxHas() !== BX.was) V.file.open();          // 座舱刚打开，或者刚关掉
    if (on() && BX.was) return boxPaint();
    put($('.boxbar'), '');
    put($('.head'), '<h1>文件</h1>');
    if (!on()) { put($('.scroll'), jobs() + offline('连上车机才能传文件')); return; }
    put($('.scroll'), btn('pick:*/*', '传文件到车机', 'hi big', 'up') + jobs() + (deckHas() && BX.off && (!D || D.ok) ? row('现在只能看 Download', esc(BX.off), btn('boxTry', '再试', 'small')) : '')
      + '<div class="sub"><span>车机的 Download' + (D && D.free ? '，还剩 ' + mb(D.free) : '') + '</span></div>'
      + (!D ? '<div class="note">正在读取</div>' : !D.ok ? '<div class="note">' + esc(D.error) + '</div>' : D.list.length ? D.list.map(function (f, i) {
        var t = new Date(f.at);
        return row(esc(f.name), mb(f.size) + '，' + (t.getMonth() + 1) + ' 月 ' + t.getDate() + ' 日', '', 'carFile:' + i);
      }).join('') : '<div class="note">车机的 Download 里还没有文件。</div>')
      + '<div class="note">在其他软件里点「分享」，选「传到车机」也可以。</div>');
  }
};
var WHERE = {pack: '车机的「声音」', sound: '车机的音效', song: '车机的歌单', file: '车机的 Download', disk: '车机的文件夹', pic: '悬浮球'};
/** 正在传的、传好的。only = 只看这一种，left = 传完的不列 */
function jobs(only, left) {
  var list = Q.jobs.filter(function (j) { return (!only || j.kind === only) && !(left && j.state === 'ok'); });
  if (!list.length) return '';
  return '<div style="height:.06rem"></div>' + list.map(function (j) {
    var run = j.state === 'run', p = run && j.size > 0 ? j.done / j.size * 100 : 0, log = j.kind === 'log';
    return '<div class="job ' + (j.state === 'bad' ? 'bad' : '') + '"><i style="width:' + p.toFixed(1) + '%"></i><div><div class="cut">' + esc(j.name) + '</div><div class="d cut">'
      + (run ? (log ? (j.packed ? '正在发给作者' : '正在取日志') : j.done >= j.size && j.size > 0 ? '车机正在处理' : (j.up ? '正在传 ' : '正在取 ') + Math.floor(p) + '%') : j.state === 'wait' ? '排队中' : j.state === 'hold' ? '连上车机后自动传' : j.state === 'bad' ? esc(j.why) : j.kind === 'update' ? '已传到车机，' + (j.tap ? '请在车机屏幕上点「安装」' : '车机空闲时自动更新') : j.kind === 'bg' ? '车机背景已更换' : j.say ? esc(j.say) : j.up ? '已放进' + (WHERE[j.kind] || '车机') : j.no ? '已发给作者，编号 ' + esc(j.no) : j.fail ? '发送失败，' + esc(j.fail) : log && !j.kept ? '已打包，没存到「下载」' : '已存到手机的「下载」') + '</div></div>'
      + (j.open ? '<button data-do="open:' + j.id + '">打开</button>' : log && j.state === 'ok' && !j.no ? '<button data-do="share">发给别人</button>' : '') + '<button data-do="drop:' + j.id + '">' + (run || /^(wait|hold)$/.test(j.state) ? '取消' : '收起') + '</button></div>';
  }).join('');
}

/* 挑音频时让系统列哪些：有的手机不认识 ape、caf，也不把 ogg 当音频；视频也能取声音 */
var HEAR = 'audio/*,video/*,application/ogg,application/octet-stream,application/lrc,text/plain';
/* 和车机端 Formats.java 是同一份 */
var AUDIO = /\.(mp3|m4a|aac|wav|flac|ogg|opus|wma|ape|amr|aiff|aif|aifc|caf|au|snd|m4r|m4b|oga|mka|mp2|3ga|awb|mid|midi)$/i, LOCKED = /\.(ncm|kgma?|kgg|vpr|kwm|qmc\w*|mflac\w*|mgg\w*|bkc\w*|tkm|tm[0236]|x[23]?m)$/i;
/* 能当歌放的：声音、MV、歌词。也和 Formats.java 是同一份 */
var FILM = /\.(mp4|m4v|mov|3gp|mkv|webm|ts|m2ts|mts|mpg|mpeg|vob|avi|flv|wmv)$/i, TUNE = new RegExp(AUDIO.source + '|' + FILM.source + '|\\.lrc$', 'i');
/**
 * 挑好了文件：音频要问放哪，图片、视频可以当背景，别的直接放进 Download。
 * aim = 这回是为什么挑的：空 = 挑好再问 / disk 放进正看着的文件夹 / ball 悬浮球图片 / cfg 车型配置 / pack 音色包、声音包 / me、car 给手机、车机挑背景
 */
var aim = '';
function pickFor(what, type) { aim = what; api('me/pick', {type: type}); }
window.__picked = function (list, shared) {
  var to = shared ? '' : aim;           // 刚才点了选图片又取消的话，和这次分享来的没关系
  aim = '';
  function all(re, ext) { return list.every(function (f) { return re.test(f.type) || ext.test(f.name); }); }
  var many = list.length > 1 ? '这 ' + list.length + ' 个文件' : '「' + list[0].name + '」', zip = all(/^application\/(x-)?zip/, /\.zip$/i);
  var pic = list.length === 1 && all(/^image\//, /\.(jpe?g|png|webp|gif|bmp|hei[cf])$/i), film = list.length === 1 && all(/^video\//, /\.(mp4|m4v|mov|3gp|webm|mkv)$/i);
  if (/^(me|car)$/.test(to)) { if (pic || film) backTake(to, list[0].name); else toast('请选图片或视频'); return; }
  if (to === 'pack') return send('pack');
  if (to === 'disk') return boxSent();
  if (!on() && !pic && !film && !zip) { toast('请先连接车机'); return; }
  if (to === 'cfg') return Do.carOpen();
  if (to === 'ball' && on()) return send('pic');
  if (list.some(function (f) { return LOCKED.test(f.name); })) {
    sheet('加密的歌曲', function () { return '<p class="para">' + esc(many) + '里有加密的歌曲，只能在原来的音乐软件里播放。请换成 MP3、M4A 等格式。</p><div class="stack">' + btn('send:file', '只存到车机的 Download', '', 'file') + '</div>'; });
  } else if (all(/^audio\/|^application\/ogg$/, AUDIO)) {
    sheet('传到车机', function () {
      return '<p class="para">' + esc(many) + '放到哪里？</p><div class="stack">' + btn('send:sound', '音效，可用作场景音', '', 'sound') + (songsOn() ? btn('send:song', '歌曲，可以跟唱', '', 'play') : '') + btn('send:file', '只存到车机的 Download', '', 'file') + '</div>';
    });
  } else if (pic || film) {
    sheet(on() ? '传到车机' : '未连接车机', function () {
      return '<p class="para">' + esc(many) + '放到哪里？</p><div class="stack">' + (on() ? (film ? (songsOn() ? btn('send:song', '歌曲，可以跟唱', '', 'play') : '') + btn('send:sound', '取出声音，存为音效', '', 'sound') : '') + btn('send:file', '存到车机的 Download', '', 'file') + (pic ? btn('send:pic', '用作悬浮球图片', '', 'mic') : '') + (S.bg ? btn('back:car:' + list[0].name, '用作车机背景', '', 'pic') : '') : '')
        + btn('back:me:' + list[0].name, '用作手机端背景', '', 'pic') + '</div>';
    });
  } else if (zip) {
    sheet(on() ? '传到车机' : '未连接车机', function () {
      return '<p class="para">' + esc(many) + '</p><div class="stack">' + btn('send:pack', '是音色包、声音包，导入', '', 'sound') + (on() ? btn('send:file', '存到车机的 Download', '', 'file') : '') + '</div>' + (on() ? '' : '<p class="para">先存在手机上，连上车机自动传过去。</p>');
    });
  } else if (S.ktv && list.every(function (f) { return TUNE.test(f.name); })) {
    sheet('传到车机', function () { return '<p class="para">' + esc(many) + '放到哪里？</p><div class="stack">' + btn('send:song', '歌单。MV 有画面，歌词会显示', '', 'play') + btn('send:file', '只存到车机的 Download', '', 'file') + '</div>'; });
  } else if (list.length === 1 && /\.json$/i.test(list[0].name)) {
    /* 从别的软件分享过来时才刚打开，可能还没问过车机有没有车型配置 */
    (U ? Promise.resolve() : pullSetup()).then(function () {
      if (!U || !U.model) return send('file');
      sheet('传到车机', function () { return '<p class="para">' + esc(many) + '</p><div class="stack">' + btn('carOpen', '导入为车型配置', '', 'car') + btn('send:file', '存到车机的 Download', '', 'file') + '</div>'; });
    });
  } else send('file');
};
function send(where) { closeSheet(); if (where === 'file') boxHome(); api('me/send', {kind: where}).then(function () { if (where !== 'pic') go('file'); pull(); }); }

/* ---------- 设置 ---------- */

var U = null, C = null, chimes = [], page = '', hdStep = 0, scenePick = '';
function pullSetup() { return api('car/setup', null, true).then(function (d) { if (d.ok) { U = d; comeBack(); if (tab === 'setup') V.setup.paint(); if (sheetPaint) sheetPaint(); } }); }
/** 切到别的软件、信号断一下，再连上时回到刚才那一页 */
var away = '';
function comeBack() {
  var p = away;
  away = '';
  if (!p || page || tab !== 'setup') return;
  if (!SCENES.test(p)) { page = p; if (p === 'book') pullBook(); }
  else api('car/scene', null, true).then(function (d) { if (d && d.scene && !page && tab === 'setup') { page = p; gotScene(d); } });
}
function gotScene(d) { if (!d || !d.scene) return; C = jigFresh(d.scene, 'deck'); if (!C.debug && sheetKind === 'learn') closeSheet(); chimes = d.chimes; if (tab === 'setup') V.setup.paint(); if (sheetKind === 'learn') sheetPaint(); }

var FX = ['原声', '大喇叭', '对讲机', '低沉', '混响'], WAY = {send: '松手播出', live: '实时喊话', rec: '录音试听'};
var NAMES = {link: '连接', loud: '音量和音质', fx: '声音效果', way: '车机喊话方式', scene: '场景音效', one: '', sig: '车辆信号', auto: '自动播放', book: '信号记忆库', ball: '悬浮球', look: '车机通用', cars: '车型配置', bg: '背景', mind: 'AI 助手', faq: '常见问题', up: '软件更新', about: '致谢'};
/** 没连着车机也能看的页；要读场景的页 */
var ALONE = /^(link|up|about|bg|mind|faq)$/, SCENES = /^(scene|one|sig)$/;
/** 上一层是哪一页 */
function above() { return /^(fx|way)$/.test(page) ? 'loud' : page === 'book' ? 'sig' : /^(one|sig|auto)$/.test(page) ? 'scene' : ''; }
var GLYPH = {lock: svg('lock'), unlock: svg('unlock'), ajar: svg('ajar'), belt: svg('belt'), low: svg('low'), reverse: 'R', drive: 'D', park: 'P', charge: svg('charge'), door: svg('door'), left: svg('left'), right: svg('right'), hazard: svg('hazard'), start: svg('start'), off: svg('off'), neutral: 'N'};
function scene() { return C.list.filter(function (x) { return x.key === scenePick; })[0]; }

V.setup = {
  open: function () { $('#view').innerHTML = '<div class="head"></div><div class="scroll"></div><div class="askbar"></div>'; if (on()) { pullSetup(); if (!SAY.list.length) pullSay(); } },
  timer: function () {
    if (page === 'up') { if (Q.up.phone.state || Q.up.car.state || Q.jobs.length) pull(); return; }
    if (page === 'mind') mindPull();
    if (on() && page === 'auto') { autoPull(); return; }
    if (on() && (sheetKind === 'learn' || !sheetPaint && SCENES.test(page))) api('car/scene', null, true).then(gotScene);
    else if (on() && !sheetPaint && page === 'book') pullBook();
    else if (on() && !sheetPaint && page && !ALONE.test(page)) pullSetup();
  },
  paint: function () {
    if (!$('.head')) return;
    skin(css('--bg'), Q.dark);
    if (page && !ALONE.test(page) && !on()) { away = page; page = ''; }
    var mind = page === 'mind' && MD && MD.on;
    put($('.head'), (page ? '<button class="back" data-do="page:' + above() + '">' + svg('back') + '</button>' : '') + '<h1 class="cut">' + (page === 'one' ? scene().name : page ? NAMES[page] : '设置') + '</h1>'
      + (mind ? (MD.turns.length ? '<button class="tb" data-do="mindClear">清空</button>' : '') + '<button class="tb" data-do="mindSet">设置</button>' : ''));
    if (!drag) (page === 'mind' ? mindStick : put)($('.scroll'), P[page || 'root']());
    /* 输入框只画一次，打到一半的字不会丢；旁边的按钮单独画 */
    put($('.askbar'), mind ? '<input class="field" id="askText" maxlength="300" enterkeyhint="send" autocomplete="off" placeholder="例如：锁车为什么不响"><div id="askGo"></div>'
      : JIG.on ? '<p class="tip">拖动排序，左上角替换，右上角删除</p>' + (Object.keys(C.deck).length ? btn('jigBack', '还原') : '') + btn('jigEnd', '完成', 'hi') : '');
    put($('#askGo'), mind && MD.busy === 'ask' ? btn('mindStop', '停止', '', 'stop') : btn('mindSend', '发送', 'hi'));
  }
};
var P = {
  root: function () {
    var c = on();
    return row('致谢，提意见', '支持作者、进群交流与反馈', '', 'page:about')
      + row('连接', '', c ? esc(Q.car) : '未连接', 'page:link')
      + '<div class="sub"><span>手机当话筒</span></div>'
      + set('播放方式', Q.defer ? '最响，没有回声，晚几秒' : '比说话晚一两秒，音量大时可能有回声', seg('me.defer', Q.defer ? 1 : 0, [[0, '边说边播'], [1, '说完再播']]))
      + row('变声', '松手后换成另一种声音再播', esc(morphState()), 'morph')
      + set('「一直开着」的收音距离', ['只收贴近手机的声音，适合车里人多或开着窗', '正常说话都能收到', '小声也能收到，适合安静时'][Q.sense], seg('me.sense', Q.sense, [[0, '近'], [1, '适中'], [2, '远']]))
      + row('手机降噪', '减少风噪和路噪', sw('me.nr', Q.nr))
      + row('「一直开着」时屏幕常亮', '关闭后锁屏也能用', sw('me.awake', Q.awake))
      + '<div class="sub"><span>车机</span></div>'
      + (!c || !U ? '<div class="note">' + (c ? '正在读取' : '连上车机后，可以在这里改车机的设置。') + '</div>'
        : row('音量和音质', '', '喊话 ' + S.vol.talk + (U.hd.way ? '，高清' : ''), 'page:loud') + (SAY.voice ? row('内置音频音色', '方言、拟人和趣味角色', esc(voiceName() || '普通话 女声'), 'voices') : '')
          + row('场景音效', '锁车、倒车等动作自动响', '', 'page:scene') + row('悬浮球', '', U.ball.on ? '显示' : '不显示', 'page:ball') + (U.model ? row('车型配置', '', esc(U.model.short), 'page:cars') : '') + row('车机通用', '外观、演练模式、放歌和唱歌', '', 'page:look') + deckLine())
      + '<div class="sub"><span>软件</span></div>' + row('AI 助手', '查看使用方法，排查问题', Q.ai ? '已设置' : '未设置', 'page:mind') + row('背景', '手机和车机都能换', '', 'page:bg') + row('软件更新', '', news() ? '有新版 ' + esc(news()) : esc(Q.app), 'page:up')
      + row('常见问题', '喇叭、锁车没声音，先看这里', '', 'page:faq')
      + row('上报问题', Q.tell ? '把问题和日志发给作者' : '把问题和日志打包发给别人', '', 'bug')
      + row('导出日志', '车机和手机的日志打成一包', '', 'logs') + row('退出', '也能让车机端退出、紧急恢复原厂', '', 'quit') + row('使用引导', '', '', 'guideOpen');
  },
  faq: function () { return faqView('bug'); },
  link: function () {
    return row(on() ? esc(Q.car) : '没连上车机', on() ? esc(Q.host) + (Q.version ? '，车机端 ' + esc(Q.version) : '') : esc(Q.why), btn(on() ? 'leave' : 'find', on() ? '断开' : '连接', 'small ' + (on() ? '' : 'hi')))
      + row('手动填地址', '地址在车机「设置 → 手机」的二维码旁边', '', 'host')
      + (Q.cars.length ? '<div class="sub"><span>配对过的车</span></div>' + Q.cars.map(function (c) { return row(esc(c.name), esc(c.host), btn('forget:' + c.id, '移除', 'small')); }).join('') : '')
      + '<div class="note">手机和车机之间加密传输，不经过服务器。检查更新和在线配置会连 GitHub，自动播放会连电台的网站，AI 助手会连你填写的服务，变声会把说的话发给火山引擎，上报问题会把日志发给作者。</div>';
  },
  loud: function () {
    /* 1.9 和更早的车机，音量之外还有一个响度 */
    return set('音量', '', lvl('talk', '喊话、行车语', S.vol.talk) + lvl('sfx', '音效', S.vol.sfx) + (S.vol.scene == null ? '' : lvl('scene', '场景音', S.vol.scene)))
      + (U.vol_one ? '' : set('响度', '路上车多时选「最响」。「自然」接近原声，但声音小很多', seg('car.loud', U.loud, [[0, '自然'], [1, '响亮'], [2, '最响']])))
      + row('高清音质', '录音、行车语和音效更清晰' + (U.hd.way ? '' : '，要先试听'), U.hd.way ? '已打开' : '', 'hd')
      + row('声音效果', '', FX[S.fx], 'page:fx') + row('变声', '', esc(morphState()), 'morph') + row('车机喊话方式', '', WAY[S.shout_mode], 'page:way')
      + row('车机话筒降噪', '用车机喊话时有效', sw('car.nr', U.nr)) + row('车机话筒加厚', '只用于实时喊话', sw('car.vb', U.vb));
  },
  fx: function () {
    var list = [], cur = SAY.voice ? SAY.voice.now : SAY.who;
    if (SAY.voice) {
      list = PLAIN.slice();
      var have = SAY.voice.list.filter(function (x) { return x.have; });
      if (cur && !/^[fm]$/.test(cur)) {
        var hit = have.filter(function (x) { return x.id === cur; })[0];
        if (hit) list.push(hit);
      }
      have.forEach(function (x) { if (list.length < 6 && list.indexOf(x) < 0) list.push(x); });
    }
    return '<div class="note">用于喊话和录音，喊话中也能换。</div><div class="pick">' + FX.map(function (n, i) { return '<button class="' + (i === S.fx ? 'cur' : '') + '" data-do="fx:' + i + '">' + n + '</button>'; }).join('') + '</div>'
      + (SAY.voice ? '<div class="sub"><span>内置音频音色（' + esc(voiceName() || '普通话 女声') + '）</span></div><div class="pick">' + list.map(function (o) {
        return '<button class="cut ' + (o.id === cur ? 'cur' : '') + '" data-do="voiceUse:' + esc(o.id) + '">' + esc(o.name) + '</button>';
      }).join('') + '</div><div style="height:.1rem"></div>' + btn('voices', '全部内置音频音色', 'hi big', 'swap') : '');
  },
  way: function () {
    return set('车机首页的喊话键', {send: '松手后播到车外，最响', live: '边说边播，松手停', rec: '录完先在车里听，再播到车外'}[S.shout_mode], seg('way', S.shout_mode, [['send', '松手播出'], ['live', '实时'], ['rec', '录音试听']]))
      + (U.model && !U.model.wheel ? '' : row('方向盘语音键喊话', '长按说话，松手结束', sw('car.vrkey', U.vrkey)));
  },
  scene: function () {
    if (!C) { api('car/scene').then(gotScene); return '<div class="note">正在读取</div>'; }
    var p = C.past && C.past[0];
    return lvl('scene', '场景音量', C.level) + (C.now ? row('车辆信号', C.trial.on ? '试车中，还有 ' + clock(C.trial.left) : p ? '最近：' + esc(p.name) + '，' + ago(p.at) : '查看车门锁、挡位等', '', 'page:sig') : '') + (U && U.auto ? row('自动播放', '上车听新闻，到地点提醒', '', 'page:auto') : '') + C.list.map(function (s) {
      return '<div class="row"><div class="ic">' + GLYPH[s.key] + '</div><div data-do="scene:' + s.key + '"><div class="t">' + s.name + '</div><div class="d cut">' + (s.on ? esc(s.sound_name) : s.when) + '</div></div>' + sw('sceneOn.' + s.key, s.on) + '</div>';
    }).join('') + '<div class="note">点名字更换声音。</div>';
  },
  one: function () {
    var x = scene();
    function one(o) { return '<button class="cut ' + (o[0] === x.sound ? 'cur' : '') + '" data-do="sceneSound:' + esc(o[0]) + '">' + esc(o[1]) + '</button>'; }
    /* 1.9 以前的车机不记怎么排，那就只能挑 */
    function grid(title, set) {
      return '<div class="sub"><span>' + title + (set === 'say' && SAY.voice ? '（' + esc(voiceName() || '普通话 女声') + '）' : '') + '</span>' + (set === 'say' && SAY.voice ? '<button data-do="voices">换音色</button>' : '') + '</div><div class="pick"' + (C.deck ? ' data-jig="scene" data-set="' + set + '"' : '') + '>' + (set === 'chime' ? one(['default', '默认提示音']) : '') + deck[set].map(function (o) { return C.deck ? jigCell(o[0], one(o)) : one(o); }).join('') + '</div>';
    }
    if (!SAY.list.length) pullSay().then(function () { if (tab === 'setup') V.setup.paint(); });
    var says = SAY.list.filter(function (s) { return s.group; }).sort(function (a, b) { return (b.id === SUIT[x.key]) - (a.id === SUIT[x.key]); });
    var deck = jigDeck({chime: chimes.map(function (c) { return ['chime:' + c.file, c.name]; }), say: says.map(function (s) { return ['say:' + s.id, s.name]; }), own: S.sounds.map(function (s) { return ['lib:' + s.id, s.name]; })}, x.sound);
    var here = x.out === false, t = x.learn == null ? x.teach : x.learn, more = x.sig === 'ask' ? '。请在车机「场景 → ' + x.name + '」里点「去允许」' : x.sig === 'guess' && t == null ? '。可以在车机「场景 → ' + x.name + '」里识别信号' : '';
    return (TIP[x.key] ? '<div class="tell">' + svg('info') + '<p>' + TIP[x.key] + '</p></div>' : '') + row('自动响', esc(x.when + '。' + x.sig_text + more), sw('sceneOn.' + x.key, x.on))
      + (C.debug && t ? btn('learn:' + t, (C.learned[t] ? '重新识别' : '识别') + LEARN[t].name + '信号', x.sig === 'learn' || x.sig === 'guess' ? 'hi big' : 'big') : '')
      + (x.parts ? '<div class="sub"><span>现在' + (C.debug ? '（点一下识别信号）' : '') + '</span></div>' + placesView(x.parts, C.debug) : '')
      + (x.at == null ? '' : set('低于多少时提醒', '', seg('sceneAt', x.at, [10, 15, 20, 30].map(function (n) { return [n, n + '%']; }))))
      + (x.out == null ? '' : set('播放位置', '', seg('sceneOut', here ? 0 : 1, [[0, '车里'], [1, '车外']])))
      + (x.loop === null ? '' : row('循环响', rounds(x) + '。关闭后只响一次', sw('sceneLoop', x.loop)))
      + btn('sceneTest', here ? '车里试一下' : '车外试一下', here ? 'hi big' : 'go big') + grid(C.deck ? '提示音，长按可以排序、替换、删除' : '提示音', 'chime') + (deck.say.length ? grid('行车语', 'say') : '') + (deck.own.length ? grid(here && x.loop === null ? '我的声音' : '我的声音（只播放前 20 秒）', 'own') : '');
  },
  ball: function () {
    var b = U.ball;
    return row('显示悬浮球', b.on && !b.allowed ? '车机上还要允许「显示在其他应用上层」' : '在桌面和其他软件上显示，按住喊话', sw('car.ball', b.on))
      + set('形状', '', seg('car.ball_form', b.form, [['one', '单个球'], ['duo', '带两句'], ['card', '卡片']]) + seg('car.ball_sz', b.size, [['s', '小'], ['m', '中'], ['l', '大']]) + lvl('ball_op', '闲置时的深浅', b.op))
      + set('点一下', '按住始终是喊话', seg('car.ball_tap', b.tap, [['open', '打开界面'], ['talk', '直接开麦']])) + row('球面图片', b.pic ? '自己的图片' : '默认话筒图标', b.pic ? '更换' : '选图片', 'ballPic');
  },
  look: function () {
    return set('车机外观', '', seg('car.theme', S.theme, [['auto', '自动'], ['dark', '深色'], ['light', '浅色']])) + (S.noext ? row('车外喇叭', esc(S.linkReason || '还没适配，声音先在车里放'), '', 'page:cars') : row('演练模式', '声音只在车里响', sw('sandbox', S.sandbox)))
      + (!S.guard || S.guard.usb || S.noext ? '' : row('播放时长上限', guardNow(), '调整', 'guard'))
      + (S.music == null || S.noext ? '' : row('车外放歌和唱歌', S.music ? (S.ktv ? '歌从车外喇叭播放，车内不响。' : '在「声音 → 歌曲」里，') + '不要长时间大音量播放' : (S.ktv ? '歌从车内音响播放。车外喇叭长时间放歌可能损坏' : '长时间播放可能损坏车外喇叭，默认关闭'), sw('music', S.music)))
      + (U.cabin_fix == null ? '' : row('车内音效兼容', '车内声浪或演练无声时开启，可能短暂停下音乐', sw('car.cabin_fix', U.cabin_fix))
        + row('车内试听', '只在车里播放一段提示音', S.cabin === 'cabin-test' ? '停止' : '试听', 'cabinTest'))
      + row('开机自动运行', '悬浮球和场景音效需要', sw('car.autostart', U.autostart))
      + (U.debug == null ? '' : row('调试模式', '允许手动识别信号和试车，车机端重启后关闭', sw('car.debug', U.debug)))
      + row('允许其他软件触发', '广播 com.car.talk.PLAY，参数 name 或 scene', sw('car.ext_play', U.ext_play));
  },
  /* 换哪份、核对对不对由车机来，手机只管把文件拿来、发出去 */
  cars: function () {
    if (!CS) { pullCars(); return '<div class="note">正在读取</div>'; }
    var now = carNow();
    return set(esc(now.name), '正在使用。' + carKnows(now), btn('carOut', '导出')) + row('导入配置', '从手机里选 .json 文件', '', 'carPick') + row('在线配置', '其他车友分享的', '', 'carShop')
      + '<div class="sub"><span>其他配置</span></div>' + CS.list.filter(function (x) { return x !== now; }).map(function (x) { return row(esc(x.name), carKnows(x), '', 'carSee:' + x.id); }).join('');
  },
  up: function () {
    var u = Q.up.phone, n = u.ver || Q.up.car.ver;
    return part('phone') + (u.cartalk ? set('请换用 Megaphone 安装包', 'CarTalk 将于 2027 年 1 月 12 日停止更新', btn('move', '查看', 'hi')) : u.old ? set('桌面名称更新为「鸣野」', '覆盖安装后，桌面名称和图标会一起更新。设置和配对都会保留', btn('up:again', '重新安装')) : '') + part('car') + (n ? '<div class="sub"><span>' + esc(n) + ' 更新内容</span></div><div class="notes">' + esc(u.notes || Q.up.car.notes || '没有说明') + '</div>' : '')
      + (u.state === 'check' || u.state === 'bad' && !u.ver ? '' : '<div class="foot">' + btn('up:check', '检查更新', n ? 'big' : 'hi big') + '</div>')
      + '<div class="note">' + (u.at ? ago(u.at) + '检查。' : '') + '每次打开软件自动检查。' + '</div>';
  },
  auto: function () {
    if (!AU) autoPull();
    return '<div class="note">上车时或到达地点，自动播放电台、播客或自己的声音。</div>' + autoView() + (AU && AU.list.length < AU.most ? btn('autoNew', '添加', 'hi big') : '');
  },
  /* 车辆信号：现在读到什么、试车、最近认出了哪些动作 */
  sig: function () {
    if (!C || !C.now) { api('car/scene').then(gotScene); return '<div class="note">正在读取</div>'; }
    var t = C.trial;
    return (!C.debug ? '' : set('试车', t.on ? '还有 ' + clock(t.left) + '。现在去锁车、解锁、挂倒挡，识别到就报一声。没有报出来的，点一下做标记' : '持续 15 分钟，识别到动作就报一声，同时保存车外日志，方便排查',
        t.on ? '<div class="pick three">' + MARKS.map(function (m) { return '<button data-do="mark:' + m + '">' + m + '</button>'; }).join('') + '</div>' + btn('trial:0', '结束试车', 'hi') : btn('trial:1', '开始试车', 'hi')))
      + '<div class="sub"><span>现在</span></div><div class="now">' + C.now.map(function (x) { return '<div><div class="d">' + esc(x[0]) + '</div><div class="t cut">' + esc(x[1]) + '</div></div>'; }).join('') + '</div>'
      + '<div class="sub"><span>最近识别到的</span>' + (C.past.length ? '<button data-do="pastClear">清空</button>' : '') + '</div>'
      + (C.past.length ? C.past.map(function (p) { return row(esc(p.name), esc(p.did), '<span class="v n">' + when(p.at) + ':' + two(new Date(p.at).getSeconds()) + '</span>'); }).join('') : '<div class="note">还没有记录。锁一次车再回来看。</div>')
      + (S.ai == null ? '' : (!C.debug ? '' : row('信号记忆库', '识别成功的信号会保存在这里', '', 'page:book')) + (Q.ai ? row('不确定问题在哪', '让 AI 根据当前状态和记录分析', '', 'mindHelp') : ''));
  },
  /* 信号记忆库：认出来过的都在这里，哪些好使、哪些试过不对。手机里另存着一份，连上就合到一起 */
  book: function () {
    if (!C || !C.debug) return '<div class="note">请先打开调试模式。</div>';
    if (!BK) { pullBook(); return '<div class="note">正在读取</div>'; }
    return '<div class="note">识别成功的信号都在这里，下次自动使用。手机上有备份，换车机后连上手机即可恢复。</div>' + bookView(BK, item, 'small');
  },
  mind: function () {
    if (!MD) { mindPull(); return '<div class="note">正在读取</div>'; }
    if (!MD.on) return mindIntro() + btn('mindSet', '填写设置', 'hi big') + mindShare();
    return '<div class="sub"><span class="cut">' + esc(mindName()) + '</span></div>' + (MD.turns.length || MD.busy === 'ask' ? mindTalk() : mindQuick() + mindShare() + mindNote());
  },
  bg: function () {
    var b = BG && BG.on ? BG : null, c = on() && S.bg, cb = c && c.on && CB && CB.on ? CB : null;
    if (bgSeq !== Q.bg.seq + '/' + (c ? c.seq : '')) pullBack();
    /* x = 现在铺着的，没有是空。自带的那张不用取景 */
    function paper(t, d, crop, who, x, stock) {
      var mine = x && !x.own;
      return '<div class="paper">' + crop + '<div><div class="t">' + t + '</div><div class="d">' + d + '</div>' + btn('bgPick:' + who, mine ? '更换' : '选图片或视频', 'hi') + (mine && who === 'me' ? btn('bgAgain', '调整') : '')
        + (stock && !(x && x.own) ? btn('bgOwn:' + who, '用自带的') : '') + (x ? btn('bgOff:' + who, '不用背景') : '') + '</div></div>';
    }
    function none(f) { return '<div class="crop none" style="' + backSize({frame: f}, 1.5, 2.7) + '">' + svg('pic') + '</div>'; }
    return paper('手机', b && b.own ? '自带的' : b ? esc(b.name) + (b.kind === 'vid' ? '，静音循环' : '') : '选好后可以调整位置', b ? '<div class="crop" style="' + backSize(b, 1.5, 2.7) + '">' + backHtml(b, Q.dark, GHOST.phone) + '</div>' : none(Q.bg.frame), 'me', b, true)
      + (c ? paper('车机', cb && cb.own ? '自带的' : cb ? esc(cb.name) : c.on ? '自己的图片' : '选好后调整位置，再传给车机', none(c.frame), 'car', cb || (c.on ? c : null), CB && CB.stock) + jobs('bg') : '<div class="note">' + (on() ? '车机端更新到 1.7 后，也能在这里换车机的背景。' : '连上车机后，也能在这里换车机的背景。') + '</div>')
      + '<div class="note">视频只用前 60 秒，静音循环。图片和视频只保存在手机和车机里。</div>';
  },
  about: function () {
    return '<div class="gift"><img src="thanks.png"><h2>支持作者</h2><p>微信扫码，自愿打赏，不影响任何功能。</p>' + btn('thanks', '保存到相册', '', 'down') + '</div>'
      + row('交流群与提意见', '加入车友群，反馈问题或提建议', '', 'issues')
      + row('鸣野手机端 ' + esc(Q.app), '免费、开源，严禁商业盈利', '使用声明', 'notice')
      + row('写给大家的话', '2.0 做了什么，为什么做在一个软件里', '', 'letter')
      + peopleRow(credit) + '<div class="sub"><span>参考和用到的项目</span></div>' + worksRows(credit)
      + '<div class="note">居民区、学校、医院附近和夜间请少用，行驶中请由乘客操作。</div>';
  }
};

/* ---- 车型配置。文件是别人写的，名字、说明都当普通的字来放 ---- */

/* 车机上有的几份，没读到是 null */
var CS = null;
function pullCars(b) { return api('car/cars', b).then(function (d) { if (d.cars) CS = d.cars; if (tab === 'setup' && page === 'cars') V.setup.paint(); return d; }); }
/** 在线列表里的一行说明 */
function carFrom(x) { return esc([x.fits ? '适合这台车' : '', x.author, x.note].filter(Boolean).join('，')); }
function carNow() { return CS.list.filter(function (x) { return x.id === CS.now; })[0] || CS.list[0]; }
function carKnows(x) { return (x.fits ? '车机型号相符，请核对年款。' : '') + (x.ready === false ? '车外喇叭连不上时，声音先在车里放。' : '') + (x.knows.length ? '自带信号：' + esc(x.knows.join('、')) : '暂无预设信号，可上报协助适配'); }
/** 现在这份适合这台车，要换的那份不适合：换之前说清楚 */
function carLose(x) { return CS && carNow().fits && carNow().ready !== false && !x.fits ? '<p class="para">这台车适合用「' + esc(carNow().name) + '」。换了以后，锁车、解锁、倒车可能不响。</p>' : ''; }
/** 换上之前先看一眼。text = 还没导入的那份文件的内容 */
function carSheet(x, text) {
  var sure = false;
  sheet(text ? '导入配置' : '使用这份配置？', function () {
    return '<h1 class="ver">' + esc(x.name) + '</h1>' + (x.author ? '<p class="para">作者：' + esc(x.author) + '</p>' : '') + (x.note ? '<p class="para">' + esc(x.note) + '</p>' : '')
      + '<p class="para">' + carKnows(x) + '<br>车外喇叭：' + (x.ready === false ? '还没适配，先试 ' : '') + esc(x.speaker) + (x.locked ? '，要在车机上另外填密码' : '') + '</p>' + carLose(x) + (x.have ? '<p class="para">会覆盖已有的同一份配置。</p>' : '')
      + '<p class="para">使用后车机端会重启。识别过的信号按车型分开保存，换回来还在。</p>'
      + '<div class="foot">' + (text ? btn('carAdd', '只保存') + btn('carAdd:use', '保存并使用', 'hi') : (x.built ? btn('close', '取消') : btn('carDrop:' + x.id, sure ? '确定删除' : '删除', sure ? 'go' : '')) + btn('carUse:' + x.id, '使用', 'hi')) + '</div>';
  });
  sheetKind = 'cars';
  carSheet.text = text;
  carSheet.sure = function () { var was = sure; sure = true; sheetPaint(); return was; };
}
/** 拿来的一份先交给车机核对 */
function carLook(text) { return api('car/cars', {op: 'look', text: text}).then(function (d) { if (d.ok) carSheet(d.car, text); }); }
function carShopSheet() {
  var got = null;
  sheet('在线配置', function () {
    return !got ? '<p class="para">正在读取</p>' : !got.length ? '<p class="para">没有读到</p>'
      : got.map(function (x) { return row(esc(x.name), carFrom(x), '', 'carGet:' + x.id); }).join('');
  });
  sheetKind = 'cars';
  api('me/cars', {op: 'online', model: CS.model}).then(function (d) { got = d.list || []; if (sheetKind === 'cars' && sheetPaint) sheetPaint(); });
}
function carOutSheet() {
  sheet('导出配置', function () {
    return '<input class="field" id="carName" maxlength="40" placeholder="车型和年款" value="' + esc(CS.list.filter(function (x) { return x.id === CS.now; })[0].name) + '"><p class="para">包含连接参数和识别过的信号，不含密码和录音。</p><div class="foot">' + btn('carSave:save', '存到手机') + btn('carSave:share', '发给别人', 'hi') + '</div>';
  });
}

/* ---- 使用声明，内容在 credit.js ---- */

function credit(t, d, url) { return row(t, d, '', url ? 'web:https://' + url : ''); }
function noticePage() {
  return '<div class="nt"><p class="para told">' + NOTICE + '</p><p class="para told">' + DISCLAIM + '</p><p class="para told">' + ROAD + '</p><p class="para told">' + invite('设置 → 上报问题') + '</p>' + row('交流群与提意见', '加入车友群，反馈问题或提建议', '', 'issues') + row('作者主页', AUTHOR.web, '', 'web:https://' + AUTHOR.web) + row('作者邮箱', AUTHOR.mail, '复制', 'mail') + peopleRow(credit)
    + '<div class="sub"><span>参考和用到的项目</span></div>' + worksRows(credit) + '</div><div class="foot">' + btn('close', '知道了', 'hi') + '</div>';
}
function noticeSeen() { api('me/set', {noticed: true}).then(pull); }

/* ---- 作者写给大家的话，内容在 letter.js ---- */

function letterPage() {
  return '<div class="nt">' + letterText(Q.up.phone.beta) + LETTER.links.map(function (x) { return credit(x[0], x[1], x[2]); }).join('')
    + (Q.up.phone.beta ? '<p class="para">有问题请在「设置 → 上报问题」告诉作者。</p>' : '') + '</div><div class="foot">' + btn('close', '知道了', 'hi') + '</div>';
}
function letterSeen() { api('me/set', {lettered: LETTER.id}).then(pull); }

/* ---- 第一次打开的引导，怎么翻在 guide.js ---- */

function guideSteps() {
  function app(name, icon, file, here) { return '<div class="' + (here ? 'cur' : '') + '">' + svg(icon) + '<div class="b">' + name + '</div><p>' + file + '<br>-版本号.apk</p>' + (here ? '<p class="b">' + (Q.wrong ? '你装了这个' : '就是现在这个') + '</p>' : '') + '</div>'; }
  function one(icon, t, d) { return '<div class="gi">' + svg(icon) + '<div><div class="b">' + t + '</div>' + (d ? '<p>' + d + '</p>' : '') + '</div></div>'; }
  skin();
  var p = Q.phase, link = on() ? one('info', '已连上「' + esc(Q.car) + '」') : p === 'pair' ? '<div class="gc"><div class="n">' + esc(Q.code) + '</div><p>和车机上的数字一致，就在车机上点「允许」</p></div>'
    : p === 'pick' ? Q.found.map(function (c) { return btn('join:' + c.host + ':' + c.port, '连接' + (c.name ? '「' + c.name + '」' : ' ' + c.host), 'big'); }).join('') : Q.lan ? '' : btn('wifi', '去连 Wi-Fi', 'big');
  return [
    {t: Q.wrong ? '装错了，这是手机端' : '车机和手机各装一个', p: Q.wrong ? ['这台是车机，请换成车机端。'] : ['车机端必须装，车外喇叭由它控制。', '手机端用来当话筒、改设置、传文件。'],
      pic: '<div class="apps">' + app('车机端', 'car', 'car-megaphone-car') + app('手机端', 'phone', 'car-megaphone-phone', true) + '</div>'},
    {t: '连接车机', p: ['第一次连接，要在车机上点「允许」，以后自动连接。'], pic: one('car', '车机打开「鸣野」') + one('phone', '手机连接车机热点', '或和车机连同一个 Wi-Fi') + link},
    {t: '手机当话筒', p: ['大面积变成橙色，就是车外正在响。'], pic: one('mic', '按住说', '松手停止') + one('sound', '一直开着', '说话就播到车外，锁屏也能用，用完请关闭') + one('song', '车外 / 车内', '下面选声音从哪里出来。唱歌在「声音 → 歌曲」里点「当话筒唱」')},
    {t: '在手机上改车机', p: ['连上后，手机上能改车机的大部分设置。'], pic: one('sound', '声音', '行车语、音效，也能录一句或打字') + one('file', '文件', '传到车机的 Download') + one('setup', '设置', '音量、悬浮球、场景音效、车型配置')},
    {t: '场景音效', p: ['锁车、解锁、倒车等动作会自动响，在「设置 → 场景音效」里开关和更换。', ASLEEP], pic: one('radio', '自动播放', '上车听新闻，到达地点提醒，也在「场景音效」里')},
    {t: '遇到问题', p: ['以后可以在「设置 → 使用引导」里再看。'], pic: one('info', '上报问题', '「设置 → 上报问题」，连同车机和手机的日志') + one('info', '交流群与提意见', '在「设置 → 致谢」打开车友交流页，进群反馈') + one('stop', '停不下来', '「设置 → 退出」，让车机紧急恢复原厂')}
  ];
}
function guideEnd() { guided = true; skin(); api('me/set', {guided: true}).then(pull); }

/** 新版传给车机以后怎么办：0 车机端不到 1.5，只能放进 Download；1 要在车机上点安装；2 从 1.6 起自己换上 */
function carWay() { var v = Q.up.car.now; return /^1\.[0-4]\./.test(v) ? 0 : /^1\.5\./.test(v) ? 1 : 2; }

/** 一个安装包：现在是哪一版，下一步能做什么 */
function part(who) {
  var u = Q.up[who], car = who === 'car', st = u.state, text, bar = '', act = '';
  var job = car && Q.jobs.filter(function (j) { return j.up && /-car-(voices-)?[\d.]+\.apk$/.test(j.name); }).pop(), busy = job && (job.state === 'run' || job.state === 'wait');
  if (!u.now) text = '连接车机后显示版本';
  else if (st === 'check') text = '正在检查';
  else if (st === 'get') {
    var all = u.big ? u.full : u.size;
    text = '正在下载 ' + esc(u.ver) + '，' + mb(u.done) + ' / ' + mb(all);
    bar = u.done / all;
    act = btn('up:cancel:' + who, '取消下载');
  } else if (st === 'swap') {
    var wait = Q.jobs.some(function (j) { return j.state === 'run' || j.state === 'wait'; }) || Q.up.car.state === 'get' ? '等文件传完' : Q.always || singing() ? '等话筒关闭' : '';
    text = esc(u.ver) + ' 已下载，' + (wait ? wait + '后自动重启更新' : '即将重启');
    act = wait ? btn('up:now', '立即更新') : '';
  } else if (st === 'bad') { text = esc(u.why); act = btn(u.ver ? 'up:go:' + who : 'up:check', '重试', 'hi'); }
  else if (!u.ver) text = (u.at ? '已是最新' : '未检查') + (u.beta ? '。内测版，正式版发布后会自动换过去' : '');
  else if (u.fell) { text = esc(u.ver) + ' 更新失败，已退回'; act = btn('up:go:' + who, '重试'); }
  else if (st !== 'ready' || !car && !u.sys) { text = '有新版 ' + esc(u.ver) + (u.skip ? '，已忽略' : ''); act = !u.full ? btn('up:go:' + who, '更新，' + mb(u.size), 'hi', 'down') : btn('up:small:car', '更新，' + mb(u.size), u.like ? '' : 'hi', 'down') + btn('up:big:car', '更新并带全部音色，' + mb(u.full), u.like ? 'hi' : '', 'down'); }
  else if (!car) { text = esc(u.ver) + ' 已下载，需要手动安装。设置和配对会保留'; act = btn('up:install', '安装', 'hi'); }
  else if (busy) { text = '正在把 ' + esc(u.ver) + ' 传给车机'; bar = job.size > 0 ? job.done / job.size : 0; act = btn('drop:' + job.id, '取消'); }
  else if (job && job.state === 'ok') { text = job.kind !== 'update' ? '安装包已放进车机的 Download，请用沙发管家安装' : esc(u.ver) + ' 已传到车机，' + (job.tap ? '请在车机屏幕上点「安装」' : '车机空闲时自动更新'); act = btn('up:push', '重新传'); }
  else { text = (job && job.why ? esc(job.why) + '。' : '') + esc(u.ver) + ' 已下载，' + (!on() ? '连上车机后传过去' : ['传过去后，在车机上用沙发管家安装', '传过去后，在车机屏幕上点「安装」', '传过去后，车机空闲时自动更新'][carWay()]); act = on() ? btn('up:push', '传给车机', 'hi') : btn('goTalk', '去连接', 'hi'); }
  return set((car ? '车机端 ' : '手机端 ') + esc(u.now) + (car && u.now && !on() ? '（上次连接时）' : ''), text, (bar === '' ? '' : '<div class="prog"><i style="width:' + (bar * 100).toFixed(1) + '%"></i></div>') + act);
}

/** 打开软件时发现新版，弹出来问。手机和车机一起问、一起更新。关掉就是「忽略」，下次打开再问 */
var upping = null, sheetAt = 0, touchAt = 0;
function upSheet() {
  upping = null;
  sheet('软件更新', function () {
    if (upping) return upping.map(part).join('');
    var a = olds().filter(function (w) { return w === 'phone' || on(); }), p = Q.up.phone, c = Q.up.car, u = Q.up[a[0]] || p, full = a.indexOf('car') >= 0 && c.full;
    var way = ['手机下载后放进车机的 Download，再在车机上用沙发管家安装。', '手机下载后传过去，再在车机屏幕上点「安装」。', '手机下载后传过去，车机空闲时自动更新。'][carWay()];
    return '<h1 class="ver">有新版 ' + esc(u.ver) + '</h1><p class="para">'
      + (a.length > 1 ? '手机 ' + esc(p.now) + '，车机 ' + esc(c.now) + '，一起更新。' + (carWay() === 2 ? '更新后自动重启，设置会保留。' : '车机端：' + way)
        : a[0] === 'car' ? '车机当前 ' + esc(c.now) + '。' + way : '当前 ' + esc(p.now) + '。更新后自动重启，设置和配对会保留。')
      + '</p><div class="notes' + (u.notes.length > 300 ? ' long' : '') + '">' + notesText(u.notes) + '</div>' + (full ? '<p class="para small">音色单独下载：' + voiceUrl() + '</p>' : '') + btn('upGo', '更新', full && c.like ? 'big' : 'hi big', 'down') + (full ? btn('upGo:big', '更新，车机带全部音色，' + mb(c.full), c.like ? 'hi big' : 'big', 'down') : '') + '<div class="foot">' + btn('close', '忽略') + btn('upSkip', '忽略此版本') + '</div>';
  });
  $('#mask').className = 'show long';
  sheetAt = Date.now();
  sheetKind = 'up';
  onClose = function () { if (!upping) tellBoth('later'); upping = null; };
}
function tellBoth(op) { api('me/up', {op: op, who: 'car'}); return api('me/up', {op: op, who: 'phone'}).then(pull); }
/** 手上没事的时候才弹 */
function popUp() {
  if (GD.on || sheetPaint || press || drag || EY.on || Q.always || singing() || Q.busy || S && (S.now || S.talk.on) || Date.now() - touchAt < 1200) return;
  if (Q.up.phone.ask || Q.up.car.ask && on() && !Q.up.phone.state) upSheet();
  else if (Q.up.phone.move && !(S && (S.song || S.inside || S.rev && S.rev.on))) moveSheet();
}
/* 关掉后在「设置 → 软件更新」里仍可手动换包。 */
function moveSheet() {
  sheet('请更新「鸣野」安装包', function () { return moveBody(Q.up.phone, false); });
  sheetTick = function () { if (/^(copy|reload)$/.test(Q.up.phone.state)) pull(); };
  sheetAt = Date.now();
  sheetKind = 'move';
  onClose = function () { api('me/up', {op: 'moved', who: 'phone'}).then(pull); };
}

function hostSheet() {
  sheet('手动填地址', function () {
    return '<p class="para">地址在车机「设置 → 手机 → 显示二维码」旁边，填冒号前面的部分。</p><input class="field" id="hostText" inputmode="decimal" placeholder="例如 192.168.43.1" value="' + esc(Q.host || (Q.cars[0] ? Q.cars[0].host : '')) + '"><div class="foot">' + btn('hostGo', '连接', 'hi') + '</div>';
  });
  $('#hostText').focus();
}

function hdSheet() {
  hdStep = 0;
  sheet('高清音质', function () {
    if (!U) return '<p class="para">正在读取</p>';
    if (U.hd.way) return '<p class="para">录音、行车语和音效用高清播放，边说边播仍是普通音质。</p><div class="foot">' + btn('hdOp:off', '换回普通') + btn('hdOp:again', '试听一句', 'go') + '</div>';
    if (!U.hd.can) return '<p class="para">车外喇叭未接通，或车外系统不支持高清。</p><div class="foot">' + btn('close', '知道了', 'hi') + '</div>';
    if (hdStep === 3) return '<p class="para">两种方式都没有声音，这台车不支持高清。</p><div class="foot">' + btn('close', '知道了', 'hi') + '</div>';
    if (hdStep) return '<p class="para">第 ' + hdStep + ' 种方式。车外有声音吗？请到车外或开窗听。</p><div class="foot">' + btn('hdOp:no', '没有声音') + btn('hdOp:play', '再放一次') + '</div><div class="foot">' + btn('hdOp:yes', '有声音，打开高清', 'hi') + '</div>';
    return '<p class="para">高清更清晰、更响，但不是每台车都支持。先放普通的，再放高清的，听到声音再打开。</p><div class="foot">' + btn('hdOp:plain', '放普通的') + btn('hdOp:play', '放高清的', 'go') + '</div>';
  });
  sheetKind = 'hd';
}

/**
 * 话筒、唱歌换到车外前说一句：太响、太久会伤喇叭。
 * key 是哪个功能（mic、song），勾了「下次不再提示」就记下来，以后直接换。more 是这个功能自己的话，go 是确认以后做什么
 */
var horn = null;
function hornSheet(key, more, go) {
  if (Q.said[key]) return go();
  horn = {key: key, go: go, skip: false};
  sheet('换到车外播放？', function () {
    return '<p class="para big">' + svg('warn') + '音量不宜过高，时间不宜过长，否则会损伤喇叭。</p><p class="para">' + more + '</p>'
      + '<button class="tick' + (horn.skip ? ' on' : '') + '" data-do="hornSkip"><i>' + svg('tick') + '</i>下次不再提示</button>'
      + '<div class="foot">' + btn('close', '取消') + btn('hornGo', '换到车外', 'go') + '</div>';
  });
}

/** 一直开着，车里的声音都会送出去，离喇叭近了还会绕圈：头一次先说清楚，再点一次才换过去 */
function openSheet() {
  sheet('换成一直开着？', function () {
    return '<p class="para big">' + svg('warn') + '手机收到的说话声都会播到车外，用完请关闭。</p><p class="para">手机不要放在车外喇叭旁边，会产生回声。</p>'
      + '<p class="para">5 分钟没人说话、车外连续响 30 秒或打开满 30 分钟，会自动关闭。</p><div class="foot">' + btn('close', '取消', 'hi') + btn('modeOk', '打开') + '</div>';
  });
}

/** 退出。车机的屏幕点不动了，从这里也能让它退出、恢复 */
var leaving = '';
function quitSheet() {
  leaving = '';
  sheet('退出', function () {
    if (leaving === 'car') return '<p class="para">车机端已停止声音，清理完车外系统里的文件后自动关闭。在车机上重新打开后，手机会自动连接。</p><div class="foot">' + btn('close', '知道了', 'hi') + '</div>';
    if (leaving === 'ask') return '<p class="para">停止车机的所有声音和自动功能，清除放在车外系统里的文件，恢复旧版本替换过的原厂锁车音，然后退出，开机不再自动运行。</p>'
      + '<p class="para">录音、音效和已配对的手机保留，其他设置恢复默认。</p><div class="foot">' + btn('close', '取消') + btn('quitGo:factory', '紧急恢复', 'hi') + '</div>';
    var old = on() && /^1\.([0-7]|8\.0)\b/.test(Q.version);         // 车机端 1.8.1 以前没有这两样
    return '<div class="stack">' + btn('quitGo:me', '退出手机端', '', 'off') + (on() && !old ? btn('quitGo:car', '让车机端退出', '', 'off') + btn('quitGo:ask', '让车机紧急恢复原厂', '', 'warn') : '') + '</div>'
      + '<p class="para">' + (old ? '车机端更新到 1.8.1 后，可以在这里退出或紧急恢复。' : on() ? '车机端退出后，悬浮球和场景音停止工作，下次开机照常运行。乱响、卡住、停不下来时，用紧急恢复原厂。' : '连上车机后，可以在这里让车机端退出。') + '</p>';
  });
}

/**
 * 上报问题：选一个最像的，说两句（不说也行），点一下就连日志一起发给作者，换回一个编号。
 * 作者那边没开通时，打好包由人自己发出去
 */
var WHAT = ['停不下来', '不该响的响了', '该响的没响', '车外没声音', '连不上', '装不上、更新不了', '卡住、闪退', '适配新车型', '车内没声音', '喊话断续', '双闪不循环', '别的'], bug = {what: '', text: '', reach: '', go: false};
/** 仪表盘功能开着时多出来的几类，接在上面那些后面数 */
var WHAT_DECK = ['座舱数据不对', '仪表、HUD 画面不对', '摄像头没画面', '车机变卡、黑屏', '投不上、自己收回', '导航、歌词不对'];
/** 重画之前先把写了一半的收好 */
function bugKeep() { ['text', 'reach'].forEach(function (k) { var e = $('#bug_' + k); if (e) bug[k] = e.value; }); }
function logJob() { return Q.jobs.filter(function (x) { return x.kind === 'log'; }).pop(); }
var BUG_HINT = {
  '适配新车型': '车型、年款、动力，原车车外有没有喇叭',
  '车内没声音': '车内试听、声浪和车外分别有没有声音（可不填）',
  '喊话断续': '用手机还是车机喊话，什么时候卡顿（可不填）',
  '双闪不循环': '用的哪段声音、时长、是否打开循环响（可不填）',
  '座舱数据不对': '哪一项，显示多少，车上实际多少',
  '仪表、HUD 画面不对': '用的哪个模板，哪里不对（可不填）',
  '摄像头没画面': '哪一路，画面上写着什么，之前开过原车影像没有（可不填）',
  '车机变卡、黑屏': '几点，当时开着什么，多久以后好的（可不填）',
  '投不上、自己收回': '仪表还是 HUD，页面上写着什么（可不填）',
  '导航、歌词不对': '用的哪个地图、哪个播放器（可不填）'
};
function bugSheet() {
  var j = logJob();
  bug.go = !!j && j.told && (j.state === 'wait' || j.state === 'run');
  sheet('上报问题', function () {
    var j = logJob(), run = !j || j.state === 'wait' || j.state === 'run';
    if (!bug.go) return '<div class="pick">' + (deckHas() ? WHAT.concat(WHAT_DECK) : WHAT).map(function (t, i) { return '<button class="' + (t === bug.what ? 'cur' : '') + '" data-do="bugWhat:' + i + '">' + t + '</button>'; }).join('') + '</div><div style="height:.1rem"></div>'
      + '<textarea class="field" id="bug_text" maxlength="500" placeholder="' + (BUG_HINT[bug.what] || '时间、操作、听到什么（可不填）') + '">' + esc(bug.text) + '</textarea><div style="height:.1rem"></div>'
      + '<input class="field" id="bug_reach" maxlength="60" autocomplete="off" placeholder="联系方式（可不填）" value="' + esc(bug.reach) + '">'
      + '<p class="para">' + (Q.tell ? '只发给作者。' : '') + LOGS + (bug.have ? '发的是刚才导出的那一包。' : on() ? '' : '现在没连车机，只有手机的日志。') + '</p>'
      + row('交流群与提意见', '打开车友交流页，加入群聊反馈', '', 'issues')
      + '<div class="foot low">' + btn('close', '取消') + btn('bugGo', Q.tell ? '发给作者' : '打包', 'hi') + '</div>';
    if (run) return '<p class="para">' + (j && j.packed ? '已打包，正在发送。' : on() ? '正在收集车机和手机的日志，约半分钟。只读取，不改动车辆。' : '正在打包。') + (Q.tell ? '可以关掉这一页，编号在「文件」里也能看到。' : '') + '</p>';
    if (j.state === 'bad') return '<p class="para">' + esc(j.why) + '。</p><div class="foot">' + btn('bugGo', '重试', 'hi') + '</div>';
    var less = j.why ? '<p class="para">只有手机的日志，没有车机的：' + esc(j.why) + '。</p>' : '';
    if (j.no) return '<p class="para told">已发给作者，编号 <b>' + esc(j.no) + '</b></p><p class="para">询问进展时请提供编号。</p>' + less + '<div class="foot">' + btn('close', '知道了', 'hi') + '</div>';
    if (j.fail) return '<p class="para">发送失败：' + esc(j.fail) + '。日志包还在手机上。</p>' + less + '<div class="foot">' + btn('share', '发给别人') + btn('bugAgain', '重新发送', 'hi') + '</div>';
    return '<p class="para">已打包' + (j.kept ? '，并存到手机的「下载」：' + esc(j.name) : '') + '。</p>' + less + '<div class="foot">' + btn('close', '知道了') + btn('share', '发给别人', 'hi') + '</div>';
  });
}

/** 导出日志。车机上点「发到手机」时也会打开它 */
function logSheet() {
  sheet('导出日志', function () {
    var j = logJob();
    if (!j || j.state === 'wait' || j.state === 'run') return '<p class="para">' + (on() ? '正在收集车机和手机的日志，约半分钟。只读取，不改动车辆。可以关掉这一页，完成后在「文件」里。' : '正在打包') + '</p>';
    if (j.state === 'bad') return '<p class="para">' + esc(j.why) + '。</p><div class="foot">' + btn('logGo', '重试', 'hi') + '</div>';
    return '<p class="para">' + (j.kept ? '已存到手机的「下载」：' + esc(j.name) : '已打包。没有存储权限，没存到「下载」，可以直接发给别人。') + '</p>' + (j.why ? '<p class="para">只有手机的日志，没有车机的：' + esc(j.why) + '。</p>' : '')
      + '<p class="para">' + LOGS + '</p><div class="foot">' + btn('logGo', '重新导出') + btn('share', '发给别人', Q.tell ? '' : 'hi') + (Q.tell ? btn('logTell', '发给作者', 'hi') : '') + '</div>';
  });
}
window.__logs = function () { pull().then(logSheet); };

/* ---------- 最近说过的、识别信号、背景 ---------- */

/** 最近说过的 10 句：车里喊的、手机喊的都在。挑一句再听、再播、存成预设 */
var TK = null, tk = '';
function pullTakes() { return api('car/takes', null, true).then(function (d) { if (!d.ok) return; TK = d.list || []; if (sheetKind === 'takes') sheetPaint(); }); }
function theTake() { return TK.filter(function (x) { return x.id === tk; })[0] || TK[0]; }
function takesSheet() {
  TK = null;
  tk = '';
  sheet('最近说过的', function () {
    if (!TK) return '<p class="para">正在读取</p>';
    if (!TK.length) return '<p class="para">还没有。车机和手机喊的话会自动保存最近 10 句。</p>';
    var x = theTake(), k = x.name && S.sounds.filter(function (s) { return s.voice && s.name === x.name; })[0];
    return '<div class="ten">' + TK.map(function (t) {
      return '<button class="' + (t === x ? 'cur' : '') + '" data-do="had:' + t.id + '"><div class="at"><div class="n">' + when(t.at) + '</div><div class="d cut">' + esc(t.from || '车里') + (t.name ? '，已存' : '') + '</div></div>' + tinyWave(t.wave) + '<div class="n' + (t.dur < 60000 ? ' s' : '') + '">' + span(t.dur) + '</div></button>';
    }).join('') + '</div><div class="foot">' + btn('hadOp:listen', '车里听', '', 'play') + (S.now && S.now.id === 'take:' + x.id ? btn('hadOp:stop', '停止', 'go', 'stop') : btn('hadOp:out', '播到车外', 'go')) + '</div>'
      + '<div class="foot">' + btn('hadOp:drop', '删除这句') + (k ? btn('hadOp:see', '已存，去查看') : btn('hadOp:save', '存为预设', 'hi')) + '</div>';
  });
  sheetKind = 'takes';
  pullTakes();
}

/** 跟着声音做两遍动作，把真正的信号找出来。声音由车机念，车里车外都听得到。画什么、说什么在 learn.js 里 */
function learnSheet(topic) {
  if (!C || !C.debug) return toast('请先在车机「设置 → 通用」打开调试模式');
  learnSheet.topic = topic;
  learnSheet.fresh = false;
  sheet('识别' + LEARN[topic].name + '信号', function () {
    if (!on() || !C) return '<p class="para">和车机断开了。识别仍在车机上进行，按语音提示做完即可。</p>';
    return learnView(C.learn, topic, {known: C.learned[topic], own: learnOwn(C, topic), item: item, small: 'small', ai: S.ai == null ? null : Q.ai || S.ai, wait: asked && asked.topic === topic, fresh: learnSheet.fresh,
      file: '记录已保存在车机里。总是识别不对，可以在「设置 → 上报问题」发给作者。'});
  });
  sheetKind = 'learn';
}
/** 让 AI 挑：手机上填了 AI 就由手机去问，车机没连外网也行。asked = 正在问的 {topic, id} */
var asked = null;
function askPick(t) {
  function no() { asked = null; if (sheetPaint) sheetPaint(); }
  asked = {topic: t};
  sheetPaint();
  api('car/scene/learn', {op: 'prompt', topic: t}).then(function (d) {
    if (!d.ok) return no();
    return mindPull({op: 'once', messages: d.messages}).then(function (m) { if (!m.ok) return no(); asked.id = m.once.id; mindShow(); });
  });
}
/** 问完了，回答交给车机去核对 */
function askedBack(o) {
  var t = asked.topic;
  asked = null;
  if (!o.bad) return api('car/scene/learn', {op: 'answer', topic: t, text: o.text}).then(gotScene);
  toast(o.bad);
  if (sheetPaint) sheetPaint();
}

/** 信号记忆库，车机那份。手机自己存的那份由 Twin.java 去合 */
var BK = null;
function pullBook(b) { return api('car/book', b, !b).then(function (d) { if (d.ok) BK = d; if (tab === 'setup' && page === 'book') V.setup.paint(); return d; }); }

/* 现在用着的背景，没读到是 null：BG 手机的，CB 车机的；ED 正在取景的，给谁的 */
var BG = null, CB = null, bgSeq = '', ED = null;
function pullBack() {
  var c = on() && S.bg;
  bgSeq = Q.bg.seq + '/' + (c ? c.seq : '');
  function got() { if (tab === 'setup' && page === 'bg') V.setup.paint(); }
  api('me/bg', null, true).then(function (d) { BG = d.bg; got(); });
  if (c) api('car/bg', null, true).then(function (d) { CB = d.bg || null; got(); });
}
/** 挑好了：先收拾一下（转正、缩到够用），再取景。to = me 手机自己用 / car 传给车机 */
function backTake(to, name) {
  sheet(to === 'car' ? '车机的背景' : '手机的背景', function () { return '<h1 class="ver"><i class="spin"></i>正在处理</h1><p class="para">' + esc(name) + '</p>'; });
  sheetKind = 'back';
  api('me/bg/take', {to: to}).then(function (d) {
    if (sheetKind !== 'back') return;
    if (!d.ok) return closeSheet();
    if (to === 'car') { if (!on() || !S.bg) { closeSheet(); return toast('和车机断开了，请重新连接'); } d.bg.frame = S.bg.frame; }
    backSheet(d.bg, to, true);
  });
}
/** 取景。fresh = 刚挑的，点「用这个」才换上；不然是调现在这个 */
function backSheet(b, to, fresh) {
  var car = to === 'car', dark = car ? S.dark : Q.dark;
  var html = '<div class="edit"><div class="crop" style="' + backSize(b, 3.5, Math.max(2, Math.min(3.5, innerHeight / unit() - 5.3))) + '">' + backHtml(b, dark, car ? GHOST.car : GHOST.phone) + '</div></div><div class="ctl"><div class="how"></div>' + lvl('bg_z', '大小', 0) + '<div class="rest"></div>'
    + lvl('bg_show', '背景亮度', b.show) + '</div><div class="foot">' + (fresh ? btn('bgPick:' + to, '更换') : btn('close', '取消')) + btn('bgUse', car ? '传给车机' : fresh ? '用这个' : '保存', 'hi') + '</div>';
  sheet(car ? '车机的背景' : '手机的背景', function () { return html; });
  ED = backEdit($('#sheet .crop'), b, dark, function () {
    var el = $('[data-lvl=bg_z]'), gap = backGap(b);
    $('i', el).style.width = ED.at() * 100 + '%';
    $('b', el).textContent = Math.round(b.z * 100) + '%';
    put($('.how'), seg('bgFit', Math.abs(b.z - 1) < 0.004 ? '1' : Math.abs(b.z - ED.least) < 0.004 ? '0' : '', [['1', '铺满'], ['0', '完整显示']]));
    put($('.rest'), gap ? seg('bgFill', b.fill, [['soft', '模糊填边'], ['color', '纯色填边'], ['stretch', '拉伸']]) + (b.fill === 'color' ? '<div class="inks">' + [''].concat(INKS).map(function (c) {
      return '<button class="' + (c === b.color ? 'cur' : '') + '" data-do="bgInk:' + c + '" style="background:' + (c || b.auto) + '">' + (c ? '' : '自动') + '</button>'; }).join('') + '</div>' : '')
      : '<p class="para">拖动移动，双指缩放。</p>');
  });
  ED.fresh = fresh;
  ED.to = to;
  ED.draw();
}

function fileSheet(f) {
  var sure = false;
  sheet(f.name, function () {
    return '<p class="para">' + mb(f.size) + (/\.apk$/i.test(f.name) ? '。安装包要在车机的文件管理里打开安装。' : '') + '</p><div class="foot">' + btn('rmFile', sure ? '确定删除' : '从车机删除', sure ? 'go' : '') + btn('getFile:' + f.name, '存到手机', 'hi') + '</div>';
  });
  fileSheet.f = f;
  fileSheet.sure = function () { var was = sure; sure = true; sheetPaint(); return was; };
}

// ------------------------------------------------------------------ 点击

function refresh() { return pull(); }
var Do = {
  close: closeSheet, toastOff: toastOff,
  goTalk: function () { go('talk'); },
  find: function () { api('me/find').then(pull); },
  wifi: function () { api('me/wifi'); },
  join: function (v) { var i = v.lastIndexOf(':'); api('me/join', {host: v.slice(0, i), port: +v.slice(i + 1)}).then(pull); },
  cancel: function () { api('me/cancel'); },
  alwaysOff: function () { api('me/always', {on: false}).then(pull); },
  leave: function () { api('me/leave').then(pull); },
  forget: function (id) { api('me/forget', {id: id}).then(pull); },
  host: hostSheet,
  hostGo: function () { api('me/join', {host: $('#hostText').value}).then(function (d) { if (d.ok) { closeSheet(); page = ''; go('talk'); } }); },
  mic: function () { api('me/mic'); },
  mode: function (v) {
    if (v === 'open' && !Q.opened) return openSheet();
    if (Q.always) api('me/always', {on: false});
    api('me/set', {mode: v}).then(pull);
  },
  modeOk: function () { closeSheet(); api('me/set', {mode: 'open', opened: true}).then(pull); },
  /* 喊话页，声音从车外还是车内出来。演练、还没适配的本来就在车里响，不用提醒 */
  to: function (v) {
    var go = function () { api('me/set', {to: v}).then(pull); };
    if (v === (inCar() ? 'in' : 'out')) return;
    if (v === 'out' && !S.sandbox) hornSheet('mic', '说话、唱歌会从车外喇叭播出去，周围的人都能听到。音量不要超过 8。', go); else go();
  },
  hornSkip: function () { horn.skip = !horn.skip; sheetPaint(); },
  hornGo: function () {
    var h = horn, b = {};
    closeSheet();
    if (h.skip) { Q.said[h.key] = b['said_' + h.key] = true; api('me/set', b); }
    h.go();
  },
  defer: function (v) {
    api('me/set', {defer: v === '1'}).then(pull);
    toast(v === '1' ? '说完再播：最响，没有回声，车外晚几秒响' : '边说边播：比说话晚一两秒');
  },

  say: function (ref) {
    if (S.now && S.now.id === ref) return api('car/stop', {sound: true}).then(refresh);
    api('car/play', {ref: ref}).then(refresh);
  },
  who: function (v) { api('car/settings', {say_who: v}).then(pullSay); },
  kind: function (v) { kind = v; rows = 120; if (v === 'song') songPull(true); V.sound.paint(); $('.scroll').scrollTop = 0; },
  builtins: function () { api('car/sound/builtins').then(refresh); },
  add: addSheet, rec: recSheet, tts: ttsSheet,
  pick: function (type) { closeSheet(); pickFor('', type); },
  packs: packSheet, packIn: function () { pickFor('pack', 'application/zip,application/x-zip-compressed,application/octet-stream'); },
  packOut: function (what) { api('me/get', {kind: 'pack', id: what, name: '音色和声音.zip'}).then(function (d) { if (d.ok) { closeSheet(); go('file'); pull(); } }); },
  /* 手机下不了的，车机自己下 */
  voiceCar: function (id) { api('me/voice', {op: 'cancel'}).then(function () { return api('car/voice', {op: id === 'all' ? 'get' : 'use', id: id}); }).then(voiceGot).then(pull); },
  send: send,
  item: itemSheet,
  rename: function (id) { api('car/sound/rename', {id: id, name: $('#newName').value}).then(function () { closeSheet(); refresh(); }); },
  del: function (id) { if (itemSheet.sure()) api('car/sound/delete', {id: id}).then(function () { closeSheet(); refresh(); }); },
  take: function (id) {
    var x = S.sounds.filter(function (s) { return s.id === id; })[0];
    api('me/get', {kind: 'sound', id: id, name: x.name + '.wav'}).then(function (d) { if (d.ok) { closeSheet(); toast('正在存到手机的「下载」'); } });
  },
  recDo: function (op) {
    if (op === 'play') return api('me/rec', {op: 'play'});
    var n = $('#recName').value;
    toast(op === 'save' ? '正在保存' : '正在播到车外');
    api('me/rec', {op: op, name: n}).then(function (d) { if (!d.ok) return; if (op === 'save') { closeSheet(); toast('已存到「行车语 → 我的」'); } refresh(); });
  },
  ttsDo: function (op) {
    var t = $('#ttsText').value.trim();
    if (!t) return toast('请输入文字');
    $('#ttsText').blur();
    toast('正在合成');
    api('me/tts', {op: op, text: t}).then(function (d) { if (!d.ok) return; if (op === 'save') { closeSheet(); toast('已存到「行车语 → 我的」'); } refresh(); });
  },

  /* 车机上开着声浪，手机也能停 */
  revOff: function () { api('car/rev', {op: 'stop'}).then(refresh); },
  /* 车里车外正在响的都停，排着队的也不放了，歌不受影响。旧车机的 sound 只停得了车外的，车里的要全部停 */
  hush: function () { api('car/stop', S.now || S.guard ? {sound: true, inside: true} : {}).then(refresh); },

  takes: takesSheet,
  had: function (id) { tk = id; sheetPaint(); },
  hadOp: function (op) {
    var x = theTake(), ref = 'take:' + x.id;
    if (op === 'listen') return api('car/listen', {ref: ref});
    if (op === 'out') return api('car/play', {ref: ref}).then(refresh);
    if (op === 'stop') return api('car/stop', {sound: true}).then(refresh);
    if (op === 'see') { closeSheet(); kind = 'say'; go('sound'); return; }
    if (op === 'drop') return api('car/takes/drop', {id: x.id}).then(function () { tk = ''; pullTakes(); refresh(); });
    api('car/takes/save', {id: x.id}).then(function (d) { if (d.ok) toast('已存到「声音 → 行车语 → 我的」：' + d.name); refresh().then(pullTakes); });
  },

  music: function (v) {
    if (v !== '1') return api('car/settings', {music_on: false}).then(refresh);
    hornSheet('song', (S.ktv ? '换到车外后，歌和人声只从车外喇叭出来。' : '') + '唱几首歇一会儿，音量不要超过 8。' + guardSong('「设置 → 车机通用」'), function () {
      api('car/settings', {music_on: true, sure: true}).then(function (d) { if (d.ok) toast(S.ktv ? '已换到车外播放' : '已打开，在「声音 → 歌曲」里'); refresh(); if (kind === 'song') songPull(false); });
    });
  },
  toggle: function () { songSet('toggle'); },
  step: function (d) { songSet('step', {d: +d}); },
  shelf: function (v) { shelf = v; rows = 120; V.sound.paint(); },
  pickSheet: pickSheet,
  /* 当 K 歌话筒，跟着歌走：歌在车内就从车内出来，在车外就从车外出来。打开就去喊话页，那里看得到自己的音波和歌词 */
  singGo: function () {
    if (!Q.mic) { go('talk'); return api('me/mic'); }
    var yes = !singing();
    api('me/sing', {on: yes, to: 'song'}).then(function (d) { return pull().then(function () { if (d.ok && yes) go('talk'); }); });
  },
  sing: function () { go('talk'); toast(M && M.playing ? (Q.mode === 'open' ? '点一下' : '按住') + '就能唱' : '请先播放歌曲'); },

  open: function (id) { api('me/open', {id: +id}); },
  drop: function (id) { api('me/drop', {id: +id}).then(pull); },
  carFile: function (i) { fileSheet(D.list[+i]); },
  getFile: function (name) { api('me/get', {kind: 'file', name: name}).then(function (d) { if (d.ok) { closeSheet(); go('file'); pull(); } }); },
  rmFile: function () { if (fileSheet.sure()) api('me/rm', {kind: 'file', name: fileSheet.f.name}).then(function (d) { closeSheet(); if (d.ok) pullFiles(); }); },

  faqToggle: faqToggle,
  page: function (p) {
    jigEnd();
    page = p;
    if (p === 'mind') mindPull(); else if (SCENES.test(p)) api('car/scene', null, true).then(gotScene); else if (p === 'book') pullBook(); else if (p === 'auto') autoPull(); else if (p && on()) pullSetup();
    V.setup.paint();
    $('.scroll').scrollTop = p === 'mind' && MD && MD.turns.length ? 1e6 : 0;
  },
  carPick: function () { pickFor('cfg', '*/*'); },
  carOpen: function () { api('me/cars', {op: 'open'}).then(function (d) { if (d.ok) carLook(d.text); }); },
  carShop: carShopSheet, carOut: carOutSheet,
  carGet: function (id) { api('me/cars', {op: 'fetch', id: id}).then(function (d) { if (d.ok) carLook(d.text); }); },
  carSee: function (id) { carSheet(CS.list.filter(function (x) { return x.id === id; })[0]); },
  carAdd: function (use) { pullCars({op: 'add', text: carSheet.text, use: use === 'use'}).then(function (d) { if (!d.ok) return; closeSheet(); toast(use ? '车机正在重启，稍后自动连接' : '已保存'); if (!use) pullCars(); }); },
  carUse: function (id) { pullCars({op: 'use', id: id}).then(function (d) { if (d.ok) { closeSheet(); toast('车机正在重启，稍后自动连接'); } }); },
  carDrop: function (id) { if (carSheet.sure()) pullCars({op: 'drop', id: id}).then(function (d) { if (d.ok) { closeSheet(); toast('已删除'); } }); },
  carSave: function (op) { api('car/cars', {op: 'export', name: $('#carName').value}).then(function (d) { return d.ok ? api('me/cars', {op: op, text: d.text, name: d.name}) : d; }).then(function (d) { if (d.ok) { closeSheet(); if (op === 'save') toast('已存到手机的「下载」'); } }); },
  notice: noticeSheet, letter: letterSheet, guide: guideGo, guideOpen: guideOpen,
  fx: function (v) { api('car/fx', {mode: +v}).then(refresh); },
  way: function (v) { api('car/shout_mode', {mode: v}).then(refresh); },
  cabinTest: function () { api('car/listen', {ref: 'cabin-test'}); },
  sandbox: function (v) { api('car/settings', {mode: v === '1' ? 'sandbox' : 'qnx'}).then(refresh); },
  scene: function (k) { scenePick = k; Do.page('one'); },
  jigSwap: jigSwap, jigDrop: jigDrop, jigTake: jigTake, jigAdd: jigAdd, jigBack: jigBack, jigEnd: jigEnd,
  sceneSound: function (ref) { api('car/scene/set', {key: scenePick, sound: ref}).then(gotScene); },
  sceneLoop: function (v) { api('car/scene/set', {key: scenePick, loop: v === '1'}).then(gotScene); },
  sceneTest: function () { api('car/scene/test', {key: scenePick}); },
  ballPic: function () { pickFor('ball', 'image/*'); },
  sceneOut: function (v) { api('car/scene/set', {key: scenePick, out: v === '1'}).then(gotScene); },
  sceneAt: function (v) { api('car/scene/set', {key: scenePick, at: +v}).then(gotScene); },
  trial: function (v) { api('car/scene/trial', {on: v === '1'}).then(gotScene); },
  mark: function (m) { api('car/scene/trial', {mark: m}).then(gotScene); toast('已标记：' + m); },
  pastClear: function () { api('car/scene/trial', {clear: true}).then(gotScene); },
  learn: learnSheet,
  learnOp: function (op) {
    var t = learnSheet.topic, b = {op: op, topic: t};
    if (op === 'ai' && Q.ai) return askPick(t);
    if (op === 'again') { if (LEARN[t].number) { learnSheet.fresh = true; return sheetPaint(); } b.op = 'start'; }
    else if (op === 'start' && LEARN[t].number) { b.n = +$('#lowNow').value; if (!(b.n >= 1 && b.n <= 100)) return toast('请填写仪表上的电量，1 到 100'); $('#lowNow').blur(); }
    api('car/scene/learn', b).then(function (d) { learnSheet.fresh = false; gotScene(d); });
  },
  learnUse: function (i) { var again = LEARN[learnSheet.topic].again; api('car/scene/learn', {op: 'use', index: +i}).then(function (d) { if (!d.ok) return; closeSheet(); gotScene(d); toast('已保存，' + again); }); },
  bookOp: function (v) { pullBook(bookAsk(BK, v)).then(function () { api('car/scene', null, true).then(gotScene); }); },

  mindSend: function () { var el = $('#askText'), t = el.value.trim(); if (!t) return toast('请输入文字'); el.value = ''; el.blur(); mindAsk(t).then(function (d) { if (!d.ok) el.value = t; }); },
  mindHelp: function () { mindAsk(QUICK[7][1]); },
  mindKey: function () { Do.web(SITES[MF.site].key); },

  bgPick: function (to) { pickFor(to, 'image/*,video/*'); },
  back: function (v) { var i = v.indexOf(':'); backTake(v.slice(0, i), v.slice(i + 1)); },
  bgAgain: function () { api('me/bg').then(function (d) { if (d.bg.on) backSheet(d.bg, 'me', false); }); },
  bgOff: function (to) { (to === 'car' ? api('car/bg/clear') : api('me/bg/clear')).then(refresh); },
  bgOwn: function (to) { (to === 'car' ? api('car/bg/clear', {own: true}) : api('me/bg/clear', {own: true})).then(refresh); },
  bgFit: function (v) { ED.zoom(v === '1' ? 1 : ED.least); },
  bgFill: function (v) { ED.b.fill = v; ED.draw(); },
  bgInk: function (c) { ED.b.color = c; ED.draw(); },
  bgUse: function () {
    var g = backGeo(ED.b, ED.fresh);
    if (ED.to !== 'car') return api('me/bg/set', g).then(function (d) { if (!d.ok) return; closeSheet(); toast('背景已更换'); refresh(); });
    g.name = ED.b.name;
    api('me/bg/send', g).then(function (d) { if (!d.ok) return; closeSheet(); toast('正在传给车机，传完自动更换'); if (tab !== 'setup' || page !== 'bg') go('file'); refresh(); });
  },
  thanks: function () { api('me/thanks').then(function (d) { if (d.ok) toast('已存到相册，请用微信「扫一扫」从相册选择'); }); },
  web: function (url) { api('me/web', {url: url}); },
  issues: function () { Do.web(AUTHOR.community || ('https://' + AUTHOR.repo + '/issues')); },
  mail: function () {
    var t = document.createElement('textarea'), ok;
    t.value = AUTHOR.mail; t.readOnly = true;
    document.body.appendChild(t); t.select(); ok = document.execCommand('copy'); document.body.removeChild(t);
    toast(ok ? '邮箱已复制' : AUTHOR.mail);
  },
  move: moveSheet,
  up: function (v) { var a = v.split(':'); api('me/up', /^(big|small)$/.test(a[0]) ? {op: 'go', who: 'car', big: a[0] === 'big'} : {op: a[0], who: a[1] || 'phone'}).then(pull); },
  /** 弹窗里的「更新」：先叫车机的，手机自己的会等它传完 */
  upGo: function (v) {
    upping = olds().filter(function (w) { return w === 'phone' || on(); });
    upping.slice().reverse().forEach(function (w) { api('me/up', w === 'car' && Q.up.car.full ? {op: 'go', who: w, big: v === 'big'} : {op: 'go', who: w}); });
    pull();
  },
  upSkip: function () { var v = news(); closeSheet(); toast(v + ' 不再提醒，可在「设置 → 软件更新」更新'); tellBoth('skip'); },
  logs: function () { api('me/logs').then(function (d) { if (d.ok) window.__logs(); }); },
  logGo: function () { api('me/logs').then(pull); },
  share: function () { api('me/share'); },
  bug: function () { bug.have = false; bugSheet(); },
  /* 刚导出的那一包：说一下哪里不对就发，不用再收集一遍 */
  logTell: function () { bug.have = true; bugSheet(); },
  bugWhat: function (i) { bugKeep(); bug.what = WHAT.concat(WHAT_DECK)[i]; sheetPaint(); },
  bugGo: function () {
    bugKeep();
    if (!bug.what) return toast('请先选一个最接近的');
    api('me/logs', {say: {what: bug.what, text: bug.text.trim(), reach: bug.reach.trim()}, have: !!bug.have}).then(function (d) { if (d.ok) pull().then(function () { bug.go = true; if (sheetPaint) sheetPaint(); }); });
  },
  bugAgain: function () { api('me/logs', {again: true}).then(pull); },
  quit: quitSheet,
  quitGo: function (how) {
    if (how === 'me') return api('me/quit');
    if (how === 'ask') { leaving = how; return sheetPaint(); }
    api('car/quit', {factory: how === 'factory'}).then(function (d) { if (d.ok) { leaving = 'car'; if (sheetPaint) sheetPaint(); } });
  },
  hd: hdSheet,
  hdOp: function (op) {
    if (op === 'plain') return api('car/hd', {way: 0});
    if (op === 'again') return api('car/hd', {way: U.hd.way});
    if (op === 'play') { hdStep = hdStep || 1; sheetPaint(); return api('car/hd', {way: hdStep}); }
    if (op === 'no') { hdStep++; sheetPaint(); if (hdStep < 3) api('car/hd', {way: hdStep}); return; }
    api('car/hd', {way: op === 'yes' ? hdStep : 0, set: true}).then(function () { closeSheet(); toast(op === 'yes' ? '高清音质已打开' : '已换回普通音质'); pullSetup(); });
  }
};
function guardSave(b) { return api('car/settings', b).then(function (d) { return refresh().then(function () { return d; }); }); }

// ------------------------------------------------------------------ 变声，手机这一头。共用的在 morph.js

var TURN = '<i class="spin"></i>正在变声';
/** 连着车机就是车机上的，没连着是存在手机上、等着送过去的 */
function morphHas() { return on() ? S.morph || null : Q.morph; }
function morphApi(b) {
  var c = on();
  return api(c ? 'car/morph' : 'me/morph', b).then(function (d) { return b.op ? refresh().then(function () { return d; }) : d; });
}
function morphCar() { return !!on(); }
function morphWay() { return Q.defer ? null : ['边说边播', 'defer:1', '改为说完再播']; }
function morphNote() { return on() ? '' : '现在没连车机，先存在手机上，连上自动发到车机。' + (Q.morph.has && Q.morph.why ? '上次没有发成：' + esc(Q.morph.why) : ''); }
function morphWeb() { return btn('web:' + MORPH_SITE, '打开控制台', 'hi'); }
Object.assign(Do, MindDo, AutoDo, SongDo, VoiceDo, GuardDo, MorphDo, DeckDo, DiskDo);

// ------------------------------------------------------------------ 自动播放，手机这一头。共用的在 auto.js

var AUTO_HERE = false;
function autoApi(b) { return api('car/auto', b, !b.op); }
function autoShow() { if (tab === 'setup' && page === 'auto') V.setup.paint(); }
function autoItem(id, t, d, on) { return '<div class="row"><div data-do="autoEdit:' + id + '"><div class="t cut">' + t + '</div><div class="d">' + d + '</div></div>' + sw('autoOn:' + id, on) + '</div>'; }

// ------------------------------------------------------------------ AI 助手，手机这一头。共用的在 mind.js

var MIND_THERE = ['car', '车机'], MIND_SMALL = 'small', mindItem = row;
function mindApi(b) { return api('me/mind', b); }
function mindShow() {
  if (asked && asked.id === MD.once.id && MD.once.done) askedBack(MD.once);
  if (tab === 'setup' && page === 'mind') V.setup.paint();
}
function mindSee() { page = 'mind'; if (tab !== 'setup') go('setup'); else V.setup.paint(); }
function mindPages() { var o = {}; Object.keys(NAMES).forEach(function (p) { if (!/^(one|sig|auto|book|mind)$/.test(p)) o[p] = NAMES[p]; }); return o; }
function mindKey() { return btn('mindKey', '去申请密钥', 'big'); }
/** 要连着车机才做得了的 */
function far(f) { return function (v) { if (on()) return f(v); toast('请先连接车机'); }; }
/** AI 能建议的操作，点了才做。返回 true = 改了一项设置，要说一声 */
var HELP = {
  page: function (p) { if (!ALONE.test(p) && !on()) return toast('请先连接车机'); if (tab !== 'setup') go('setup'); Do.page(p); },
  scene: far(function (k) { api('car/scene').then(function (d) { gotScene(d); if (tab !== 'setup') go('setup'); Do.scene(k); }); }),
  on: far(function (k) { api('car/scene/set', {key: k, on: true}).then(gotScene); return true; }),
  learn: far(function (t) { api('car/scene').then(function (d) { gotScene(d); learnSheet(t); }); }),
  sig: far(function () { if (tab !== 'setup') go('setup'); Do.page('sig'); }),
  trial: far(function () { HELP.sig(); Do.trial('1'); }),
  auto: far(function () { pullSetup().then(function () { if (!U || !U.auto) return toast('请先更新车机端'); if (tab !== 'setup') go('setup'); Do.page('auto'); }); }),
  way: far(function (v) { Do.way(v); return true; }),
  talk: far(function (v) { level('talk', +v); return true; }),
  sfx: far(function (v) { level('sfx', +v); return true; }),
  sceneVol: far(function (v) { api('car/scene/set', {level: +v}).then(gotScene); return true; }),
  sandbox: far(function (v) { Do.sandbox(v); return true; }),
  nr: far(function (v) { act('car.nr', v); return true; }),
  logs: function () { Do.logs(); },
  report: function () { bugSheet(); },
  update: function () { HELP.page('up'); Do.up('check'); },
  issue: function () { Do.issues(); }
};

function act(name, arg) {
  var dot = name.indexOf('.');
  if (dot < 0) return Do[name](arg);
  var where = name.slice(0, dot), key = name.slice(dot + 1), b = {};
  if (where === 'sceneOn') {
    if (key === 'unlock' && arg === '1' && page === 'scene') toast('锁车较久后车机断电，解锁音不会响');
    return api('car/scene/set', {key: key, on: arg === '1'}).then(gotScene);
  }
  b[key] = key === 'loud' || key === 'sense' ? +arg : arg === '0' ? false : arg === '1' ? true : arg;
  if (where === 'me') return api('me/set', b).then(pull);
  api('car/settings', b).then(function () { refresh(); pullSetup(); });
}

var held0 = 0;          // 刚长按过，松手那一下不算点击
document.addEventListener('click', function (e) {
  if (Date.now() - held0 < 400) return;
  if (Date.now() - sheetAt < 600 && e.target.closest('#mask')) return;      // 刚弹出来的那一下，多半是本来要点别的
  if (e.target.id === 'mask') { closeSheet(); return; }
  var el = e.target.closest('[data-tab]');
  if (el) { page = away = ''; go(el.dataset.tab); return; }
  if (jigEats(e.target)) return;
  el = e.target.closest('[data-do]');
  if (!el) return;
  var s = el.dataset['do'], i = s.indexOf(':');
  at(s);
  if (i < 0) act(s); else act(s.slice(0, i), s.slice(i + 1));
});
/** 点了哪里，记进操作记录：哪一页、哪个按钮。文件名、带路径的参数不写 */
function at(s) { api('me/at', {at: (GD.on ? 'guide' + (GD.at + 1) : tab + (tab === 'setup' && page ? ' ' + page : '') + (sheetPaint ? ' ' + (sheetKind || 'sheet') : '')) + ' ' + s.replace(/^(getFile|back):.*/, '$1').replace(/:.*\/.*/, ':')}, true); }

// ------------------------------------------------------------------ 按住、拖动、长按

var drag = null, press = null, longTimer = 0;

function slide(e) {
  var r = drag.el.getBoundingClientRect(), v = Math.max(0, Math.min(1, (e.clientX - r.left) / r.width));
  if (drag.bar) { drag.v = v; return; }
  if (drag.key === 'bg_z') { ED.slide(v); return; }
  level(drag.key, Math.round(v * 10), drag.el);
}
/* 车机的音量改过几次。道理和 song.js 的 songNo 一样：改之前问的状态可能改完才回来，里面的音量是旧的 */
var volNo = 0;
function volDid(sent) { volNo++; sent.then(function () { volNo++; }); }
function level(k, v, el) {
  if (k === 'bg_show') v = Math.max(1, v);
  if (el && +$('b', el).textContent === v) return;
  if (el) { $('i', el).style.width = v * 10 + '%'; $('b', el).textContent = v; el.classList.toggle('hot', hot(k, v)); }
  var b = {};
  if (k === 'level') { M.level = v; songDid(songApi('level', {v: v})); }
  else if (k === 'sing') { Q.sing.vol = v; api('me/sing', {vol: v}); }
  else if (/^k_/.test(k)) { K[k.slice(2)] = v; songDid(api('car/sing', {op: k.slice(2), v: v})); }
  else if (k === 'scene') { S.vol.scene = v; if (C) C.level = v; volDid(api('car/scene/set', {level: v})); }
  else if (k === 'bg_show') { ED.b.show = v; ED.draw(); }
  else if (k === 'ball_op') { U.ball.op = Math.max(3, v); api('car/settings', {ball_op: U.ball.op}); }
  else { S.vol[k] = v; b[k] = v; volDid(api('car/volume', b)); }
}
/** 歌只在车里响 */
function songIn() { return S.ktv ? !S.music : M.out === 'in'; }
/** 手机的音量键 = 车外音量；选了车内、正在当 K 歌话筒时是话筒音量 */
window.volKey = function (d) {
  var mine = singing() && (tab === 'talk' || !on()) || tab === 'talk' && inCar();
  if (!on() && !mine) return;
  var k = mine ? 'sing' : tab === 'sound' && kind === 'song' && M ? songIn() ? 'k_song' : 'level' : tab === 'sound' && kind === 'sfx' ? 'sfx' : 'talk',
    now = mine ? Q.sing.vol : k === 'level' ? M.level : k === 'k_song' ? K.song : S.vol[k], v = Math.max(0, Math.min(10, now + d));
  if (v !== now) level(k, v, $('[data-lvl=' + k + ']'));
  toast({talk: '车外喊话音量 ', sfx: '音效音量 ', level: '伴奏音量 ', k_song: '伴奏音量 ', sing: '话筒音量 '}[k] + v + (hot(k, v) ? '，可能损伤喇叭' : ''), hot(k, v));
};

/** 什么时候碰的，按触摸自己记的时间算。页面一忙，轮到它处理时已经晚了，点一下会被当成按住 */
function stamp(e) { return e.timeStamp || performance.now(); }
document.addEventListener('pointerdown', function (e) {
  touchAt = Date.now();
  var el = e.target.closest('.lvl') || e.target.closest('.bar');
  if (el) {
    drag = {el: el, key: el.dataset.lvl, bar: !el.dataset.lvl, v: -1, id: e.pointerId};
    el.setPointerCapture && el.setPointerCapture(e.pointerId);
    slide(e);
    return;
  }
  if (JIG.on) { if (e.target.id === 'stage') jigEnd(); return; }        // 正排着，按大键只是排完了，不喊话
  el = e.target.closest('[data-hold]');
  if (el) {
    var s = el.dataset.hold;
    longTimer = setTimeout(function () { held0 = Date.now() + 100000; api('me/buzz', null, true); Do[s.slice(0, s.indexOf(':'))](s.slice(s.indexOf(':') + 1)); }, 480);
    return;
  }
  el = e.target.closest('.recbox');
  if (el && !press) {
    press = {rec: true, at: Date.now(), id: e.pointerId};
    el.setPointerCapture(e.pointerId);
    wave.length = 0;
    api('me/rec', {op: 'start'}).then(function (d) { if (!d.ok) press = null; sheetPaint && sheetPaint(); });
    return;
  }
  if (e.target.id !== 'stage' || press || !singing() && (!on() || !Q.mic)) return;
  /* 只有大键附近才算，上半块留给人看字，不会误碰 */
  var r = e.target.getBoundingClientRect();
  if (e.clientY < r.bottom - 2.5 * unit()) return;
  e.target.setPointerCapture(e.pointerId);
  $('#stage').classList.add('down');
  api('me/buzz', null, true);
  if (Q.mode === 'open' || singing() || inCar()) { press = {tap: true, sing: singing() || inCar(), id: e.pointerId}; return; }
  press = {live: true, at: Date.now(), t: stamp(e), y: e.clientY, id: e.pointerId};
  wave.length = 0;
  api('me/hold', {on: true}).then(function (d) { if (!d.ok) { press = null; paint(); } });
  paint();
});
document.addEventListener('pointermove', function (e) {
  if (longTimer && (Math.abs(e.movementX) > 3 || Math.abs(e.movementY) > 3)) { clearTimeout(longTimer); longTimer = 0; }
  if (drag && drag.id === e.pointerId) { slide(e); return; }
  if (!held() || press.id !== e.pointerId || !Q.defer || Q.song) return;
  var out = e.clientY < press.y - 1.6 * unit();
  if (out !== !!press.away) { press.away = out; api('me/buzz', null, true); paint(); }
});
function release(e) {
  clearTimeout(longTimer);
  longTimer = 0;
  if (held0 > Date.now()) held0 = Date.now();
  if (drag && drag.id === e.pointerId) {
    var d = drag;
    drag = null;
    if (d.bar && M && M.track) { M.pos = d.v * M.dur; mAt = Date.now(); songDid(songApi('seek', {ms: Math.round(M.pos)})); }
    paint();
    return;
  }
  if (!press || press.id !== e.pointerId) return;
  var p = press, quick = stamp(e) - p.t < 250;
  press = null;
  if ($('#stage')) $('#stage').classList.remove('down');
  if (p.rec) {
    api('me/rec', {op: 'stop'}).then(function (d) { take = d.ok ? d : null; sheetPaint && sheetPaint(); });
  } else if (p.tap) {
    if (e.type === 'pointerup') (p.sing ? api('me/sing', {on: !singing(), to: 'in'}) : api('me/always', {on: !Q.always})).then(pull);
  } else if (!p.cut) {
    api('me/hold', {on: false, drop: !!p.away || quick || e.type !== 'pointerup'}).then(pull);
    if (quick) toast('按住说话，松手停止。也可以选下面的「一直开着」');
    if (e.type === 'pointerup' && !p.away && !quick && S && S.now && S.now.kind === 'take') S.now = null;
  }
  paint();
}
document.addEventListener('pointerup', release);
document.addEventListener('pointercancel', release);
document.addEventListener('contextmenu', function (e) { if (e.target.tagName !== 'INPUT' && e.target.tagName !== 'TEXTAREA') e.preventDefault(); });

/* 长按排一排（jig.js）要用的 */
JIG.api = function (path, b) { return api('car/' + path, b).then(path === 'settings' ? pull : gotScene); };
JIG.load = function () { return Promise.all([pullSay(), api('car/scene', null, true).then(gotScene)]); };
JIG.now = scene;
JIG.buzz = function () { api('me/buzz', null, true); };

// ------------------------------------------------------------------ 主循环

/** 手机自己的状态；连着车机时把车机的状态也拉来。正在拉的时候又有变化，拉完再来一次 */
var pulling = false, more = false, wasOn = false, guided = false, saying = '';
function pull() {
  if (pulling) { more = true; return Promise.resolve(); }
  pulling = true;
  return api('me/state', null, true).then(function (q) {
    q.from = Date.now() - q.ms;
    Q = q;
    document.body.className = (q.dark ? 'dark' : 'light') + (q.bg.on ? ' pic' : '');
    if (q.phase !== 'on') { S = null; wasOn = false; return null; }
    var no = volNo;
    return api('car/state', null, true).then(function (s) {
      if (!s.ok) return;
      s.at = Date.now();
      if (S && no !== volNo) s.vol = S.vol;          // 刚改的音量，别被旧的盖掉
      S = jigFresh(s, 'quick');
    });
  }).then(function () {
    pulling = false;
    if (on() && !wasOn) {        // 刚连上，或者换了一台车
      wasOn = true;
      SAY = {list: [], who: 'f', voice: null}; U = C = D = BK = CS = AU = songs = M = null;
      deckFresh();
      boxFresh();
      V[tab].open();
      if (/^(voice|packs)$/.test(sheetKind)) pullSay().then(function () { if (sheetKind === 'voice' && on() && !SAY.voice) { closeSheet(); toast('车机端更新到 1.10.5 后才能换音色'); } });
    }
    if (on() && S.say !== saying) { saying = S.say; if (SAY.list.length) pullSay(); }          // 车机上换了音色，或者刚收下
    if (on() && deckHas() !== Q.deck) api('me/set', {deck: Q.deck = deckHas()}, true);
    paint();
    if (more) { more = false; return pull(); }
  });
}
window.__me = pull;

function paint() {
  if (!Q) return;
  if (tab === 'deck' && !deckHas()) { eyeClose(); tab = 'talk'; V.talk.open(); }          // 车机上关掉了
  [['talk', '喊话', 'mic'], ['sound', '声音', 'sound'], ['deck', '座舱', 'rev'], ['file', '文件', 'file'], ['setup', '设置', 'setup']].forEach(function (x) {
    var b = $('[data-tab=' + x[0] + ']');
    if (x[0] === 'deck') b.style.display = deckHas() ? '' : 'none';
    b.className = x[0] === tab ? 'cur' : '';
    put(b, svg(x[2]) + x[1] + (x[0] === 'setup' && news() ? '<em class="new">新</em>' : ''));
  });
  $('#view').className = tab === 'talk' ? '' : 'veil';
  if (!on()) jigEnd();
  if (!on() && /^(takes|hd|autoset|autopick|pick|guard|disk)$/.test(sheetKind)) closeSheet();          // 这几个离了车机就没内容
  V[tab].paint();
  /* 先看使用声明，再是作者的话，再是引导，最后才问更新 */
  var busy = press || drag || EY.on || Q.always || singing() || Q.busy || S && (S.now || S.talk.on);
  if (!noticeFirst(Q.noticed !== false, busy) && !letterFirst(Q.lettered, busy)) {
    if (Q.guided === false && !GD.on && !guided) guideOpen(); else guideDraw();
    popUp();
  }
  if (sheetPaint && !(document.activeElement && /INPUT|TEXTAREA/.test(document.activeElement.tagName))) sheetPaint();
}
function go(t) { if (tab !== t) at('tab:' + t); jigEnd(); tab = t; V[t].open(); paint(); }

setInterval(function () {
  if (document.hidden || !Q) return;
  if (V[tab].timer) V[tab].timer();
  if (upping && (Q.up.phone.state || Q.up.car.state || Q.jobs.length)) pull();      // 弹窗里的进度
}, 1000);
setInterval(function () { if (!document.hidden) pull(); }, 4000);

/** 还按着，车机那边先停了：点了停止、车里的人要说话、车外断了。别让人对着手机白说 */
function watch(b) {
  if (b & 4) { press.got = true; press.lost = 0; }
  else if (press.got && !press.cut && on()) {
    if (!press.lost) press.lost = Date.now();
    else if (Date.now() - press.lost > 600) { press.cut = true; api('me/hold', {on: false, drop: true}); api('me/buzz', null, true); paint(); }
  }
}
function frame() {
  try {
    if (Q && (press || Q.always || singing())) {
      var r = H.live(seq).split('|'), b = +r[2];
      if (r[1]) wave.push.apply(wave, r[1].split(',').map(Number));
      if (wave.length > 400) wave.splice(0, wave.length - 400);
      seq = +r[0];
      if (b !== bits) { bits = b; if (tab === 'talk') V.talk.paint(); }
      if (press && press.live) watch(b);
    }
    if (Q && V[tab].draw) V[tab].draw();
    if (sheetTick) sheetTick();
  } catch (e) {
    var t = String(e && e.stack || e);
    if (t !== window.__err) console.error(window.__err = t);         // 进运行记录，同一个错只记一次
  }
  requestAnimationFrame(frame);
}

go0();
/* 画出来了就说一声：刚换上的新版要靠这一声知道自己没问题 */
function go0() { V.talk.open(); pull().then(function () { requestAnimationFrame(frame); api('me/up', {op: 'shown'}, true); }); }
