'use strict';
/*
 * 界面逻辑。原生那头是 TalkHost.java：
 *   CarTalkHost.call(json)  发请求，立刻有结果的直接返回，慢的稍后回调 __carTalkResolve
 *   CarTalkHost.live(序号)  取实时音波，顺带一个状态签名；签名一变就来拉完整状态
 */
var H = window.CarTalkHost, S = null, tab = 'talk';

// ------------------------------------------------------------------ 小工具

function $(s, el) { return (el || document).querySelector(s); }
/** 内容变了才重画。手指正按着、拖着的那一组先不动，放下手再画（jig.js） */
function put(el, html) { if (el && el._h !== html && !jigHolds(el)) { el._h = html; el.innerHTML = html; } }
function esc(s) { return String(s).replace(/[&<>"]/g, function (c) { return {'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;'}[c]; }); }
function clock(ms) { var s = Math.max(0, Math.floor(ms / 1000)); return Math.floor(s / 60) + ':' + ('0' + s % 60).slice(-2); }
function secs(ms) { return (ms / 1000).toFixed(1); }
function span(ms) { return ms < 60000 ? secs(ms) : clock(ms); }
function unit() { return parseFloat(document.documentElement.style.fontSize); }
function css(name) { return getComputedStyle(document.body).getPropertyValue(name).trim(); }

var waiting = {}, callId = 0;
window.__carTalkResolve = function (id, s) { var f = waiting[id]; delete waiting[id]; if (f) f(JSON.parse(s)); };

/** 出错时自动提示；返回的结果里 ok=false */
function api(path, body) {
  return new Promise(function (done) {
    var id = ++callId, r = JSON.parse(H.call(JSON.stringify({id: id, path: '/api/' + path, body: body || {}})));
    if (r.sync) done(r.data); else waiting[id] = done;
  }).then(function (d) { if (!d.ok && d.error) toast(d.error); return d; });
}

var toastTimer;
/** warn = 要当心的事：黄的，带感叹号和小叉，多停一会儿，放在不挡喊话键的那头 */
function toast(text, warn) {
  var el = $('#toast'), m = warn && homeBeside(6);
  el.innerHTML = warn ? svg('warn') + '<span>' + esc(text) + '</span>' + btn('toastOff', '', '', 'x') : '<span>' + esc(text) + '</span>';
  el.className = warn ? 'show warn' : 'show';
  el.style.left = m && m.right ? 'calc(' + m.left + 'px + .4rem)' : '';
  el.style.right = m && m.right ? 'auto' : '';
  el.style.maxWidth = m ? 'calc(' + (innerWidth - m.left - m.right) + 'px - .8rem)' : '';
  clearTimeout(toastTimer);
  toastTimer = setTimeout(toastOff, warn ? 7000 : 2200 + text.length * 90);
}
function toastOff() { clearTimeout(toastTimer); $('#toast').className = ''; }
/* 一只手按着喊话键，另一只手点小叉：第二根手指点的不算 click */
document.addEventListener('pointerup', function (e) { if (!e.isPrimary && e.target.closest('#toast button')) toastOff(); });

var ICON = {
  warn: 'M12 2L23 21.500H1zM10.800 9v6.500h2.400V9zM10.800 17v2.300h2.400V17z',
  mic: 'M12 1.500a3.600 3.600 0 0 0-3.600 3.600v5.800a3.600 3.600 0 0 0 7.200 0V5.100A3.600 3.600 0 0 0 12 1.500zM4.900 10.400h2.200a4.900 4.900 0 0 0 9.800 0h2.200a7.100 7.100 0 0 1-6 7v2.500h3v2.200H7.900v-2.200h3v-2.500a7.100 7.100 0 0 1-6-7z',
  sound: 'M3 3h8v8H3zM13 3h8v8h-8zM3 13h8v8H3zM13.500 13l7.500 4-7.500 4z',
  song: 'M9 4.200L20.500 2v13.700a3.400 3.400 0 1 1-2.500-3.300V6.700l-6.500 1.250v9.700A3.400 3.400 0 1 1 9 14.400z',
  scene: 'M1 12.200l2.100-.700 2-4.100A2.600 2.600 0 0 1 7.400 6h5.700c.800 0 1.500.300 2 .900l3.700 4.200 2.700.800c.900.200 1.500 1 1.500 1.900v3.200h-2.300a2.900 2.900 0 0 0-5.700 0H8.900a2.900 2.900 0 0 0-5.700 0H1zM6.900 8.100l-1.500 3H10v-3.400H7.600c-.300 0-.600.100-.700.400zM11.800 7.700v3.400h4.300l-2.700-3.100a1 1 0 0 0-.800-.300zM6.050 15.700a1.900 1.900 0 1 1 0 3.800 1.900 1.900 0 0 1 0-3.800zM17.850 15.700a1.900 1.900 0 1 1 0 3.800 1.900 1.900 0 0 1 0-3.800z',
  setup: 'M3 5h9v2.400H3zM18 5h3v2.400h-3zM13.500 3h3v6.400h-3zM3 11h3v2.400H3zM12 11h9v2.400h-9zM7.500 9h3v6.400h-3zM3 17h9v2.400H3zM18 17h3v2.400h-3zM13.500 15h3v6.400h-3z',
  swap: 'M7.500 3l4.500 4.500H8.700V17H6.300V7.500H3zM16.500 21L12 16.500h3.300V7h2.400v9.500H21z',
  stop: 'M5 5h14v14H5z', play: 'M6.500 3.500l14 8.500-14 8.500z', pause: 'M5 4h5v16H5zM14 4h5v16h-5z',
  prev: 'M4 4h3v16H4zM20.500 4v16L8.500 12z', next: 'M17 4h3v16h-3zM3.500 4v16l12-8z',
  x: 'M5.500 3.700L12 10.200l6.500-6.500 1.800 1.800-6.500 6.500 6.500 6.500-1.800 1.800-6.500-6.500-6.500 6.500-1.800-1.800 6.500-6.500-6.500-6.500z',
  type: 'M3 4h18v3.600h-2.300V6.400h-5.500v11.200h2.300V20H8.500v-2.400h2.300V6.400H5.300v1.200H3z',
  phone: 'M7.500 1.500h9A1.500 1.500 0 0 1 18 3v18a1.500 1.500 0 0 1-1.500 1.500h-9A1.500 1.500 0 0 1 6 21V3a1.500 1.500 0 0 1 1.500-1.500zM8.300 4.500v13h7.400v-13zM10.700 19h2.600v1.500h-2.600z',
  usb: 'M7.500 9.500V2h9v7.500H19V22H5V9.500zM9.800 4.300v5.200h4.400V4.300zM10.600 5.600h1v1.800h-1zM12.500 5.600h1v1.800h-1z',
  edit: 'M16.200 2.500l5.300 5.300L8 21.300 2 22l.700-6zM14.700 7.300L5.200 16.800l-.3 2.300 2.300-.3 9.500-9.500z',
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
  off: 'M10.700 2h2.600v7h-2.600zM7.300 4.300l1.300 2.300a6.900 6.900 0 1 0 6.800 0l1.300-2.300a9.500 9.500 0 1 1-9.400 0zM8.500 12.500h7v2.600h-7z',
  move: 'M12 1.500l3.800 3.800h-2.600v5.500h5.500V8.200L22.500 12l-3.800 3.800v-2.600h-5.500v5.500h2.600L12 22.500l-3.800-3.800h2.600v-5.500H5.300v2.600L1.500 12l3.800-3.800v2.600h5.500V5.300H8.200z',
  find: 'M10 2a8 8 0 1 1 0 16 8 8 0 0 1 0-16zm0 2.500a5.500 5.500 0 1 0 0 11 5.500 5.500 0 0 0 0-11zM15.200 17l1.800-1.800 5 5-1.800 1.800z',
  again: 'M12 3.500V.800L6.500 5 12 9.200V6.100a6.200 6.200 0 1 1-6.200 6.200H3.200A8.800 8.800 0 1 0 12 3.500z',
  full: 'M3 3h7.500v2.500h-5V10H3zM13.500 3H21v7h-2.500V5.500h-5zM3 14h2.500v4.500h5V21H3zM18.500 14H21v7h-7.500v-2.500h5z',
  top: 'M3 2.500h18V5H3zM12 7l6.500 6.700-1.800 1.800-3.400-3.500V21.500h-2.600V12l-3.400 3.500-1.800-1.800z',
  drop: 'M5 9h14l-7 8z',
  erase: 'M8 5h13.500v14H8L1.500 12zM10.500 9.200l2.800 2.800-2.800 2.800 1.500 1.500 2.800-2.800 2.800 2.800 1.500-1.500-2.800-2.800 2.800-2.800-1.500-1.500-2.800 2.800-2.800-2.800z',
  star: 'M12 2l3 6.500 7 .900-5.200 4.800 1.400 7L12 17.700 5.800 21.200l1.400-7L2 9.400l7-.900z',
  heart: 'M12 21L3.200 12.300a5.500 5.500 0 0 1 7.800-7.800l1 1 1-1a5.500 5.500 0 0 1 7.800 7.800z',
  ball: 'M12 1.500a10.500 10.500 0 1 0 0 21 10.500 10.500 0 0 0 0-21zM12 6a6 6 0 1 1 0 12 6 6 0 0 1 0-12z',
  sun: 'M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20zm0 2.500v15a7.500 7.500 0 0 1 0-15z',
  horn: 'M3 8.500h4.500L16 3v18l-8.500-5.500H3zM18 8.200a5 5 0 0 1 0 7.600zM18 3.500a9.500 9.500 0 0 1 0 17v-2.400a7.300 7.300 0 0 0 0-12.200z',
  wheel: 'M12 1.500a10.500 10.500 0 1 0 0 21 10.500 10.500 0 0 0 0-21zm0 2.400a8.100 8.100 0 0 1 7.700 5.600l-5.200.5a3.300 3.300 0 0 0-5 0l-5.200-.5A8.100 8.100 0 0 1 12 3.900zM3.900 12l5 .900a3.300 3.300 0 0 0 1.900 2.300v4.800A8.100 8.100 0 0 1 3.900 12zm9.300 8v-4.800a3.300 3.300 0 0 0 1.900-2.300l5-.900a8.100 8.100 0 0 1-6.900 8z',
  car: 'M4.600 5.200A2.600 2.600 0 0 1 7 3.500h10a2.600 2.600 0 0 1 2.400 1.700L21.300 10a2.500 2.500 0 0 1 1.200 2.200V20.500h-3.600v-2.300H5.100v2.300H1.500v-8.300A2.500 2.500 0 0 1 2.700 10zM7.200 5.900L5.700 9.700h12.600l-1.500-3.800zM5.600 12.200a1.600 1.600 0 1 0 0 3.200 1.600 1.600 0 0 0 0-3.200zM18.400 12.200a1.600 1.600 0 1 0 0 3.200 1.600 1.600 0 0 0 0-3.200z',
  less: 'M3.500 10.700h17v2.600h-17z', plus: 'M10.700 3.500h2.600v7.200h7.200v2.600h-7.200v7.200h-2.600v-7.200H3.500v-2.600h7.200z',
  radio: 'M18.600 1.300l1 2.200L10 7.500h10a2 2 0 0 1 2 2V20a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V9.500a2 2 0 0 1 1.300-1.870zM8.200 11a4 4 0 1 0 0 8 4 4 0 0 0 0-8zM14.500 11.500h5v2.200h-5zM14.500 16.300h5v2.200h-5z',
  info: 'M12 1.500a10.500 10.500 0 1 0 0 21 10.500 10.500 0 0 0 0-21zM10.700 6h2.600v2.600h-2.600zM10.700 10.500h2.600V18h-2.600z',
  help: 'M12 1.500a10.500 10.500 0 1 0 0 21 10.500 10.500 0 0 0 0-21zM12 5.400a3.900 3.900 0 0 1 2.300 7c-.600.400-1 .800-1 1.400v.700h-2.600v-1c0-1.400.800-2.300 2-3a1.400 1.400 0 1 0-2.100-1.200H8.100A3.900 3.900 0 0 1 12 5.400zM10.700 16h2.600v2.600h-2.600z',
  panel: 'M2.500 3.500h19v17h-19zM5 6v12h6V6zM13.500 6v4.700H19V6zM13.500 13.200V18H19v-4.800z',
  hud: 'M3.500 3h17L23 14.500H1zM5.500 5.400L4.100 12.100h15.800L18.500 5.400zM8 17h8v1.500H8zM6 20h12v1.500H6z',
  eye: 'M12 4.500c5 0 9 3.300 11 7.500-2 4.200-6 7.500-11 7.500S3 16.200 1 12c2-4.200 6-7.500 11-7.500zm0 2.400c-3.500 0-6.500 2-8.300 5.100 1.800 3.100 4.800 5.100 8.300 5.100s6.500-2 8.300-5.100C18.500 8.900 15.500 6.900 12 6.900zM12 8.700a3.300 3.300 0 1 1 0 6.600 3.300 3.300 0 0 1 0-6.600z',
  past: 'M12 1.500a10.500 10.500 0 1 0 0 21 10.500 10.500 0 0 0 0-21zm0 2.500a8 8 0 1 1 0 16 8 8 0 0 1 0-16zM10.800 6.500h2.400v4.900l3.700 2.300-1.300 2.100-4.800-3z',
  chat: 'M2.500 3h19v14H12l-5.500 5v-5h-4zM6 6.800v2.200h12V6.800zM6 11v2.200h8V11z',
  rev: 'M12 3a10.500 10.500 0 0 1 9.100 15.700l-2.200-1.300a8 8 0 1 0-13.800 0l-2.200 1.300A10.500 10.500 0 0 1 12 3zM16.600 7.400l1.500 1.500-4 4.700a2.500 2.500 0 1 1-2-2zM8 18.500h8V21H8z',
  pulse: 'M1 10.800h4.700L9 3l5.200 13.700 2.200-5.900H23v2.400h-4.900L14.200 23 9 9.300l-1.600 3.900H1z',
  up: 'M12 5.500l9.500 9.500-2.500 2.500-7-7-7 7L2.500 15z', dn: 'M12 18.500L2.500 9 5 6.500l7 7 7-7L21.500 9z', tick: 'M9.500 18.800L2.700 12l2.200-2.200 4.600 4.600L19.100 4.800 21.300 7z',
  pic: 'M2 4h20v16H2zM4.400 6.400v8.900L9 10.500l4.600 4.700 2.200-2.200 3.800 3.700V6.400zM15.700 8a1.700 1.700 0 1 1 0 3.400 1.700 1.700 0 0 1 0-3.400z'
};
function svg(name) { return '<svg viewBox="0 0 24 24"><path fill-rule="evenodd" d="' + ICON[name] + '"/></svg>'; }

/** 按钮。act = 动作名，可带一个参数：「play:abc」 */
function btn(act, text, cls, icon) {
  return '<button class="btn ' + (cls || '') + '" data-do="' + esc(act) + '">' + (icon ? svg(icon) : '') + esc(text) + '</button>';
}
function seg(act, cur, items) {
  return '<div class="seg">' + items.map(function (x) {
    return '<button class="' + (x[0] === cur ? 'cur' : '') + '" data-do="' + act + ':' + x[0] + '">' + x[1] + '</button>';
  }).join('') + '</div>';
}
function sw(act, on) { return '<button class="sw ' + (on ? 'on' : '') + '" data-do="' + act + ':' + (on ? 0 : 1) + '"></button>'; }
/** 车外的音量超过 8，功率太大，可能损伤喇叭 */
function hot(key, v) { return v > 8 && /^(talk|sfx|scene|level|rev_out)$/.test(key); }
function lvl(key, label, v) {
  return '<div class="lvl' + (hot(key, v) ? ' hot' : '') + '" data-lvl="' + key + '"><i style="width:' + v * 10 + '%"></i><span>' + label + '<em>可能损伤喇叭</em></span><b>' + v + '</b></div>';
}
function mb(n) { return (n / 1048576).toFixed(1) + ' MB'; }
function two(n) { return ('0' + n).slice(-2); }
/** 几点几分；不是今天的带上日期 */
function when(t) { var d = new Date(t), n = new Date(); return (d.toDateString() === n.toDateString() ? '' : d.getMonth() + 1 + ' 月 ' + d.getDate() + ' 日 ') + d.getHours() + ':' + two(d.getMinutes()); }
function line(t, d, ctl) {
  return '<div class="line"><div><div class="t">' + t + '</div>' + (d ? '<div class="d">' + d + '</div>' : '') + '</div>' + (ctl || '') + '</div>';
}

// ------------------------------------------------------------------ 弹层

var sheetPaint = null, sheetTimer = 0, sheetKind = '';
/** paint 返回内容；弹层开着时每次刷新都会重画。every = 每隔多少毫秒自己刷一次；cls = wide 宽的 */
function sheet(title, paint, every, cls) {
  closeSheet();
  $('#sheet').innerHTML = '<header><h2>' + esc(title) + '</h2><button class="x" data-do="close">' + svg('x') + '</button></header><div class="body"></div>';
  $('#mask').className = 'show ' + (cls || '');
  $('#mask').style.left = $('#mask').style.right = '';
  sheetPaint = function () { put($('#sheet .body'), paint()); $('#mask').classList.toggle('type', !!$('#sheet input')); $('#mask').classList.toggle('long', !!$('#sheet .notes.long')); };      // 要打字的靠上放，按钮不会被键盘挡住
  sheetPaint();
  if (every) sheetTimer = setInterval(function () { sheetTick(); }, every);
}
var sheetTick = function () { };
function closeSheet() {
  if (!sheetPaint) return false;
  touchAt = Date.now();          // 按返回键关的也算碰过，popUp 先等一等：正好有一次刷新在路上，里面还写着要问，会刚关掉又弹出来
  sheetPaint = null;
  sheetKind = '';
  clearInterval(sheetTimer);
  sheetTick = function () { };
  $('#mask').className = '';
  if (document.activeElement) document.activeElement.blur();
  if (onClose) { var f = onClose; onClose = null; f(); }
  return true;
}
var onClose = null;
window.goBack = function () { return closeSheet() || deckBack() || guideBack() || jigEnd() || bigClose() || revWide(false); };

// ------------------------------------------------------------------ 音波

/*
 * 用 SVG 画，不用 canvas：有的安卓 WebView 里 canvas 画了也显示不出来。
 * 每 40 毫秒来一条新的才重画一次，两次之间只平移，由显卡完成，不占 JS。
 */
var wave = [], seq = 0, pos = 0;
var WV = '<svg class="wv"><path/><path/></svg>';

function bar(x, w, h, mid) { return 'M' + x.toFixed(1) + ' ' + (mid - h / 2).toFixed(1) + 'h' + w.toFixed(1) + 'v' + h.toFixed(1) + 'h-' + w.toFixed(1) + 'z'; }
/** 两层：第一层实色，第二层是还没放到的部分，画淡一点 */
function ink(el, d, color, d2, faint) {
  [[d, color], [d2 || '', faint || '']].forEach(function (v, i) {
    var p = el.children[i];
    if (p._d !== v[0]) { p._d = v[0]; p.setAttribute('d', v[0]); }
    if (p._c !== v[1]) { p._c = v[1]; p.style.fill = v[1]; }
  });
}
function shift(el, x) { x = x.toFixed(1); if (el._x !== x) { el._x = x; el.style.transform = 'translateX(' + x + 'px)'; } }

/** 正在进行的音波，新的从右边进来 */
function drawLive(el, color) {
  var u = unit(), step = 0.2 * u, top = seq / 2 - 1, k, n, d = '';
  pos = Math.abs(top - pos) > 12 ? top : pos + (top - pos) * 0.3;
  k = Math.floor(pos);
  if (el._k !== k + color) {
    el._k = k + color;
    var w = el.clientWidth, h = el.clientHeight, b = 0.12 * u;
    for (n = 0; n < w / step + 2; n++) {
      var i = wave.length - (seq - (k - n) * 2), v = i >= 0 ? Math.max(wave[i] || 0, wave[i + 1] || 0) : 0;
      d += bar(w - n * step - step / 2, b, Math.max(b, v / 100 * h * 0.96), h / 2);
    }
    ink(el, d, color);
  }
  shift(el, (k - pos) * step);
}

/** 没声音时的一排点；hole = 正中间给大键让开多宽 */
function drawFlat(el, color, hole) {
  var u = unit(), step = 0.2 * u, b = 0.12 * u, w = el.clientWidth, mid = w / 2, d = '';
  for (var x = mid % step - b / 2; x < w; x += step) if (Math.abs(x + b / 2 - mid) >= hole * u) d += bar(x, b, b, el.clientHeight / 2);
  el._k = '';
  ink(el, d, color);
  shift(el, 0);
}

/** 录好的一段；done = 已经放到哪（0~1），小于 0 = 没在放 */
function drawTake(el, outline, done, color, faint) {
  var pad = 0.7 * unit(), step = (el.clientWidth - pad * 2) / outline.length, h = el.clientHeight, a = '', b = '';
  for (var i = 0; i < outline.length; i++) {
    var s = bar(pad + i * step, step * 0.6, Math.max(step * 0.6, outline[i] / 100 * h * 0.96), h / 2);
    if (done < 0 || i / outline.length <= done) a += s; else b += s;
  }
  el._k = '';
  ink(el, a, color, b, faint);
  shift(el, 0);
}

function tinyWave(a) {
  var top = Math.max.apply(null, a.concat(1)), d = '';
  for (var i = 0; i < a.length; i++) { var h = Math.max(0.5, a[i] / top * 9.5); d += 'M' + i + ' ' + (10 - h) + 'h.55v' + h * 2 + 'h-.55z'; }
  return '<svg viewBox="0 0 ' + a.length + ' 20" preserveAspectRatio="none"><path d="' + d + '"/></svg>';
}

// ------------------------------------------------------------------ 各页

var V = {rev: RevPage, deck: DeckPage};
/** 距离上次拉状态过了多久：计时、进度都靠它往前推 */
function since() { return Date.now() - S.at; }

/* ---------- 喊话 ---------- */

var FX = [[0, '原声'], [1, '大喇叭'], [2, '对讲机'], [3, '低沉'], [4, '混响']];
var MODES = [['send', '松手播出'], ['live', '实时喊话'], ['rec', '录音试听']];
/* 这款车的车外喇叭怎么连还没试出来 */
var NOEXT = '车外喇叭还没适配，声音先在车里放';

function stageState() {
  var t = S.talk;
  if (t.on) return t.deferred ? 'send' : S.sandbox ? 'dry' : t.started ? 'air' : 'wait';
  if (S.morph.busy) return 'turn';
  if (S.rec.state === 'rec') return 'rec';
  if (S.now && S.now.kind === 'take') return S.sandbox ? 'dry' : 'take';
  if (S.shout_mode !== 'rec') return 'idle';
  return S.rec.state === 'ready' ? 'ready' : 'recidle';
}

V.talk = {
  /* 七张卡片，哪张放哪、多宽在 home.js 里算 */
  open: function () {
    homeOpen();
    if (!SAY.list.length) pullSay();
    $('#view').innerHTML = '<section class="home"><div class="tool"></div><div class="board"><i class="spot" hidden></i>' + Object.keys(CARD).map(function (id) {
      return '<div class="card" data-card="' + id + '"><div class="face">' + (id === 'stage' ? '<div id="stage"><i class="ink"></i>' + WV + '<div class="key">' + svg('mic') + '</div><div class="txt"></div><div class="clock n"></div><div class="more"></div></div>'
        : id === 'quick' ? '<div class="quick" data-jig="home"></div>' : '<div class="' + id + '"></div>') + '<div class="grab">' + svg('move') + '<b class="b cut">' + CARD[id].name + '</b></div></div></div>';
    }).join('') + '</div></section>';
  },
  paint: function () {
    var st = $('#stage'), s = stageState(), t = S.talk, far = t.on && t.src === 'phone', send = S.shout_mode === 'send';
    var end = t.kind === 'hold' ? '松手结束' : '点一下结束';
    var T = {
      idle: ['按住说话', send ? '松手后播到车外，点一下可以一直开着' : '边说边播，松手停，点一下可以一直开着'],
      turn: ['<i class="spin"></i>正在变声', '换好就' + (S.sandbox || S.noext ? '在车里播' : '播到车外')],
      send: ['正在录', (t.kind === 'hold' ? '松手' : '点一下') + (S.sandbox ? '在车里播放' : '播到车外') + (t.kind === 'hold' ? '，滑开松手取消' : '')],
      wait: ['请讲', '已经在录，车外马上响'],
      air: ['车外正在响', t.leaky ? '有回声，已自动调小。关上车窗或用「松手播出」会更响' : end + (t.kind === 'latch' ? '，25 秒没人说话自动关' : '')],
      dry: S.noext ? ['车里正在响', t.on ? end : '车外喇叭还没适配'] : ['演练中', '只在车里响' + (t.on ? '，' + end : '')],
      recidle: ['按住录音', '录完先在车里听，再播到车外'],
      rec: ['正在录音', latched ? '点一下结束' : '松手结束'],
      ready: ['录好了', '可以换个效果再听'],
      take: ['车外正在响', send ? '按住可以接着说' : '播完自动停']
    }[s];
    if (S.noext && /idle$/.test(s)) T[1] = NOEXT;
    if (away) T = ['松手取消', '滑回来继续说'];
    if (far) T = [s === 'air' ? '手机在说话' : s === 'send' ? '手机在录' : '手机接通了', '按住换车里说'];
    if (st.dataset.s !== s) { st.dataset.s = s; V.talk.ink = getComputedStyle(st).color; }
    put($('.txt', st), '<h1>' + T[0] + '</h1><p>' + T[1] + '</p>');
    put($('.more', st), s === 'ready' ? '<div class="acts">' + btn('recListen', S.rec.preview ? '停' : '听一遍', '', S.rec.preview ? 'stop' : 'play')
      + btn('recSend', '播给车外', 'go', 'horn') + btn('recRedo', '重录', '', 'mic') + btn('recSave', '存起来', '', 'star') + '</div>'
      : s === 'send' && t.kind === 'latch' && !far ? '<div class="acts one">' + btn('drop', '取消', 'ghost', 'x') + '</div>'
      : s === 'take' || s === 'turn' || (s === 'dry' && !t.on) ? '<div class="acts one">' + btn('stop', '停止', s === 'take' ? 'hi' : 'ghost', 'stop') + '</div>'
      : !S.mic ? '<div class="perm">' + btn('perm', '没有麦克风权限，点这里允许', 'hi') + '</div>' : '');
    put($('.tool'), JIG.on ? '<p class="tip">按住拖动换位置，拖竖条改宽窄</p>' + (S.home ? btn('homeBack', '恢复默认布局') : '') + btn('jigEnd', '完成', 'hi') : '');
    put($('.mode'), seg('mode', S.shout_mode, MODES));
    function wide(act, text, cls, icon) { return '<button class="btn ' + cls + '" data-do="' + act + '">' + svg(icon) + '<span class="cut">' + esc(text) + '</span></button>'; }
    var p = S.phone;
    put($('.ph'), wide('phone', p.peer || '手机当话筒', far && !S.sandbox && s === 'air' ? 'go' : p.peer ? 'hi' : '', 'phone'));
    put($('.quick'), S.quick.map(function (x) { return jigCell(x.ref, sayTile(x.ref, x.name, x.text, '')); }).join('')
      + (S.quick.length < JIG_MOST ? '<button class="say add" data-do="goPick">' + (S.quick.length ? '再加几句' : '添加常用句') + '</button>' : ''));
    if (!drag) put($('.vol'), lvl('talk', '喊话音量', S.vol.talk));
    put($('.last'), wide('takes', '最近说过的', '', 'past'));
    var turn = send && morphName();
    put($('.fx'), wide('fxs', turn ? '变声：' + turn + (S.fx ? '，' + FX[S.fx][1] : '') : '效果：' + FX[S.fx][1], turn || S.fx ? 'hi' : '', 'pulse'));
    homePaint();
  },
  draw: function () {
    var c = $('#stage .wv'), s = $('#stage').dataset.s, k = $('#stage .clock');
    if (!c || !s) return;
    if (s === 'idle' || s === 'recidle') { drawFlat(c, css('--s3'), HM.hole); put(k, ''); }
    else if (s === 'turn') { drawFlat(c, V.talk.ink, 0); put(k, ''); }
    else if (s === 'ready') {
      var at = S.rec.preview ? (S.rec.preview_ms + since()) / S.rec.dur : -1;
      drawTake(c, S.rec.outline, at, V.talk.ink, css('--s3'));
      put(k, span(S.rec.dur));
    } else if (s === 'take' || (s === 'dry' && !S.talk.on)) {
      var ms = S.now && S.now.sounding ? S.now.ms + since() : 0;
      if (S.now && S.now.outline) drawTake(c, S.now.outline, ms / S.now.dur, V.talk.ink, s === 'take' ? css('--airS') : css('--s3'));
      put(k, S.now ? span(Math.max(0, S.now.dur - ms)) : '');
    } else {
      drawLive(c, s === 'wait' ? css('--air') : V.talk.ink);
      put(k, clock((S.talk.on ? S.talk.ms : S.rec.ms) + since()));
    }
    progress();
  }
};

/** 一句话的方块。badge = 右上角的数字（挑首页常用句时用） */
function sayTile(ref, name, text, badge, cls) {
  var on = S.now && S.now.id === ref;
  return '<button class="say ' + (on ? 'play ' : '') + (cls || '') + '" data-do="say:' + esc(ref) + '">' + (on ? '<i></i>' : '') + (badge ? '<em class="n">' + badge + '</em>' : '')
    + '<div class="b">' + esc(name) + '</div>' + (text ? '<div class="d">' + esc(text) + '</div>' : '') + '</button>';
}
/** 正在放的那一块，橙色从左往右走 */
function progress() {
  var i = $('.play i');
  if (i && S.now) i.style.width = (S.now.sounding ? Math.min(100, ((S.now.ms + since()) % (S.now.dur + (S.now.loop ? 800 : 0))) / S.now.dur * 100) : 0) + '%';
}

/** 最近说过的 10 句：挑一句再听、再播、存成预设 */
var TK = null, tk = '';
function pullTakes() { return api('takes').then(function (d) { TK = d.list || []; if (sheetKind === 'takes') sheetPaint(); }); }
function theTake() { return TK.filter(function (x) { return x.id === tk; })[0] || TK[0]; }
/** 这一句存成的那段声音。改过名、删掉了就找不到 */
function kept(x) { return x.name && S.sounds.filter(function (s) { return s.voice && s.name === x.name; })[0]; }
function takesSheet() {
  TK = null;
  tk = '';
  sheet('最近说过的', function () {
    if (!TK) return '<p class="para">正在读取</p>';
    if (!TK.length) return '<p class="para">还没有。车机和手机喊的话会自动保存最近 10 句。</p>';
    var x = theTake(), k = kept(x), ref = 'take:' + x.id;
    return '<div class="takes"><div class="ten">' + TK.map(function (t) {
      return '<button class="' + (t === x ? 'cur' : '') + '" data-do="take:' + t.id + '"><div class="at"><div class="n">' + when(t.at) + '</div><div class="d cut">' + esc(t.from || '车里') + (t.name ? '，已存' : '') + '</div></div>'
        + tinyWave(t.wave) + '<div class="n' + (t.dur < 60000 ? ' s' : '') + '">' + span(t.dur) + '</div></button>';
    }).join('') + '</div><div class="acts">' + btn('listen:' + ref, '车里听', '', 'play')
      + (S.now && S.now.id === ref ? btn('stopSound', '停止', 'go', 'stop') : btn('takeOut', '播给车外', 'go', 'horn'))
      + (k ? btn('takeHome:lib:' + k.id, '放到首页', 'hi', 'star') : btn('takeSave', '存为预设', 'hi', 'star')) + btn('takeDrop', '删除这句')
      + '<p class="para">' + (k ? '已存到「声音 → 行车语 → 我的」：' + esc(k.name) : '预设在「声音 → 行车语 → 我的」，可以改名') + '</p></div></div>';
  }, 1500, 'wide');
  sheetKind = 'takes';
  sheetTick = pullTakes;
  pullTakes();
}

function fxVoices() {
  var v = voiceHas(), list = PLAIN.slice(), now = v && v.now;
  if (v) {
    var have = v.list.filter(function (x) { return x.have; });
    if (now && !/^[fm]$/.test(now)) {
      var cur = have.filter(function (x) { return x.id === now; })[0];
      if (cur) list.push(cur);
    }
    have.forEach(function (x) { if (list.length < 8 && list.indexOf(x) < 0) list.push(x); });
  }
  return list;
}
function fxSheet() {
  sheet('声音效果', function () {
    var v = voiceHas(), cur = v ? v.now : 'f', list = fxVoices();
    return '<div class="halves"><div><div class="pick big fx5">' + FX.map(function (x) {
      return '<button class="' + (x[0] === S.fx ? 'cur' : '') + '" data-do="fx:' + x[0] + '">' + x[1] + '</button>';
    }).join('') + '</div><p class="para">用于喊话和录音，喊话中也能换。</p>'
      + morphLine()
      + '</div><div><div class="sub">内置音频音色（当前：' + esc(voiceName() || '普通话 女声') + '）</div>'
      + '<div class="pick">' + list.map(function (o) {
        return '<button class="cut ' + (o.id === cur ? 'cur' : '') + '" data-do="voiceUse:' + esc(o.id) + '">' + esc(o.name) + '</button>';
      }).join('') + '</div>'
      + '<div class="foot" style="margin-top:.12rem"><button class="btn hi vbtn" data-do="voices">' + svg('swap') + '<span class="cut">全部内置音频音色</span></button></div></div></div>';
  }, 0, 'wide');
  sheetKind = 'fx';
  if (!SAY.voice) voicePull();
}

/* ---------- 声音：行车语和音效 ---------- */

var SAY = {list: [], voice: null}, kind = 'say', edit = '';      // edit: 空 = 点了就播，home = 挑首页常用的，manage = 改名删除

function pullSay() { return api('say').then(function (d) { SAY = d; voiceShow(); if (tab === 'scene') V.scene.paint(); }); }
function mine(voice) { return S.sounds.filter(function (x) { return x.voice === voice; }); }
function quickRefs() { return S.quick.map(function (x) { return x.ref; }); }
function badge(ref) { return edit === 'home' ? quickRefs().indexOf(ref) + 1 || '' : ''; }

V.sound = {
  open: function () {
    edit = '';
    $('#view').innerHTML = '<section class="lib"><header></header><div class="scroll grid"></div></section><aside class="side"></aside>';
    if (!SAY.list.length) pullSay();
  },
  paint: function () {
    var own = mine(true), sfx = mine(false);
    put($('.lib header'), seg('kind', kind, [['say', '行车语'], ['sfx', '音效']])
      + (edit === 'home' ? '<p>点一下添加，再点一下取消，数字是首页上的顺序</p>' : edit === 'manage' ? '<p>点一个改名或删除</p>'
        : kind === 'say' ? '<button class="vpick" data-do="voices">' + svg('swap') + '<span class="vl">内置音频音色</span><b class="b cut">' + esc(voiceName() || '正在读取') + '</b><span class="vg">换音色</span></button>' : ''));
    var cls = edit ? 'pickme' : '';
    if (kind === 'say') {
      var groups = {}, order = [];
      if (edit !== 'manage') SAY.list.forEach(function (x) {
        if (!x.group) return;
        if (!groups[x.group]) { groups[x.group] = []; order.push(x.group); }
        groups[x.group].push(x);
      });
      put($('.grid'), (own.length ? '<div class="sub">我的</div><div class="says">' + own.map(function (x) { return sayTile('lib:' + x.id, x.name, span(x.dur) + ' 秒', badge('lib:' + x.id), cls); }).join('') + '</div>' : '')
        + order.map(function (g) {
          return '<div class="sub">' + g + '</div><div class="says">' + groups[g].map(function (x) { return sayTile('say:' + x.id, x.name, x.text, badge('say:' + x.id), cls); }).join('') + '</div>';
        }).join(''));
    } else {
      put($('.grid'), sfx.length ? '<div class="tiles">' + sfx.map(function (x) {
        var ref = 'lib:' + x.id, on = !edit && S.now && S.now.id === ref, n = badge(ref);
        return '<button class="tile ' + (on ? 'play' : '') + '" data-do="say:' + ref + '">' + (on ? '<i></i>' : '') + (n ? '<em class="n">' + n + '</em>' : '')
          + '<div class="b">' + esc(x.name) + '</div><div class="n">' + (on && S.now.loop ? '循环' : span(x.dur)) + '</div>'
          + (edit === 'manage' ? '<svg class="ico" viewBox="0 0 24 24"><path fill-rule="evenodd" d="' + ICON.edit + '"/></svg>' : tinyWave(x.wave)) + '</button>';
      }).join('') + '</div>' : '<div class="empty"><div class="b">还没有音效</div>从右边添加，也可以用自带的' + btn('builtins', '放入自带音效') + '</div>');
    }
    if (!drag) put($('.side'), '<div class="adds">' + [['goRec', '录一段', 'mic'], ['tts', '打字转语音', 'type'], ['phone:in', '手机传入', 'phone'], ['packs', '导入、导出', 'usb']].map(function (x) {
      return '<button data-do="' + x[0] + '">' + svg(x[2]) + x[1] + '</button>';
    }).join('') + '</div><div class="grow"></div>'
      + (kind === 'say' ? '<div class="lab">内置音频音色（方言、拟人、角色）</div><button class="btn hi vbtn" data-do="voices">' + svg('swap') + '<span class="cut">换音色：' + esc(voiceName() || '正在读取') + '</span></button>'
        : '<div class="line" style="border:0"><div><div class="t">循环播放</div><div class="d">最多响 ' + lasts(S.guard.loop) + '，再点一下停止</div></div>' + sw('loop', loop) + '</div>')
      + (kind === 'say' ? lvl('talk', '喊话音量', S.vol.talk) : lvl('sfx', '音效音量', S.vol.sfx))
      + (edit ? btn('edit:', '完成', 'hi') : '<div class="two">' + btn('edit:home', '挑到首页') + ((kind === 'say' ? own : sfx).length ? btn('edit:manage', '改名、删除') : '') + '</div>'));
  },
  draw: progress
};
var loop = false;

/* ---------- 唱歌 ---------- */

/* K = K 歌：连着的话筒、三个音量，见 Sing.java。ST = 大屏的画面，见 Stage.java。两端共用的在 song.js */
var M = null, K = null, ST = {}, mAt = 0, songs = null, songSeq;

function songApi(path, b) { return api('music/' + path, b); }
function songPull(list) {
  return api('music', {list: list, scanSeq: songSeq}).then(function (d) {
    M = d.play; K = d.sing; ST = d.stage; mAt = Date.now();
    if (d.list) { songs = d.list; songSeq = d.scanSeq; }
    lyricPull();
    songShow();
  });
}
function songShow() { if (tab === 'song') V.song.paint(); }

/* 车里响或者车外响，二选一；换到车外要先确认，见 hornSheet。话筒是手机，车外放时车机的麦克风也能唱 */
V.song = {
  open: function () {
    rows = 120;
    $('#view').innerHTML = '<section class="player"><div class="where"></div><h1 class="cut"></h1><div class="by cut"></div>'
      + '<div class="bar"><i></i></div><div class="times n"><span></span><span class="st"></span><span></span></div><div class="keys"></div>'
      + '<div class="desk"></div></section><aside class="songs"><header></header><div class="scroll"></div></aside>';
    /* 歌多的时候先画一部分，滑到底再接着画 */
    $('.songs .scroll').addEventListener('scroll', function () { if (this.scrollTop + this.clientHeight > this.scrollHeight - 600 && songs && rows < songs.length) { rows += 120; V.song.shelf(); } });
    songPull(true);
  },
  timer: function () { songPull(!songs || M && M.scanning); },
  paint: function () {
    if (!M || !$('.player')) return;
    var t = M.track, busy = M.playing || M.loading, out = S.music;
    put($('.where'), btn('big', '大屏', '', 'full') + seg('where', out ? 'out' : 'in', [['in', '车内'], ['out', '车外']]));
    put($('.player h1'), t ? esc(t.title) : '选一首歌');
    put($('.player .by'), t ? songBy(t) : out ? '从右边选一首，从车外喇叭播放' : '从右边选一首，也可以用别的软件放伴奏');
    put($('.keys'), '<button data-do="song:-1">' + svg('prev') + '</button><button class="main" data-do="songToggle">' + svg(busy ? 'pause' : 'play')
      + '</button><button data-do="song:1">' + svg('next') + '</button>' + tones());
    put($('.times .st'), songHow());
    put($('.desk'), (out ? '<button id="mic" data-do="sing">' + WV + '<div class="key">' + svg('mic') + '</div><div class="b"></div><div class="sub"></div><div class="n"></div></button>' : '')
      + (out && !K.mics.length ? '' : '<div class="crew"></div>') + '<div class="lvls"></div>');
    $('.desk').className = 'desk' + (out && K.mics.length ? ' both' : '');
    if (out) V.song.outside(busy);
    if ($('.crew')) V.song.crew();
    if (!drag) put($('.lvls'), V.song.levels(out));
    V.song.shelf();
    bigPaint();
  },
  levels: function (out) {
    return out ? lvl('level', '伴奏', M.level) + lvl('talk', K.mics.length ? '车机话筒' : '人声', S.vol.talk) + (K.mics.length ? lvl('k_vol', '手机话筒', K.vol) : '')
      : lvl('k_song', '伴奏', K.song) + lvl('k_vol', '人声', K.vol) + lvl('k_echo', '混响', K.echo);
  },
  /** 右边：全部的歌，或者已经点了的 */
  shelf: function () {
    put($('.songs header'), shelfKeys() + btn('phone:in', '', 'ico', 'phone'));
    put($('.songs .scroll'), shelf === 'wait' ? waitRows() : (S.store ? '' : '<div class="perm"><p>没有存储权限，看不到 U 盘和车机里的歌</p>' + btn('perm', '去允许', 'hi') + '</div>') + songRows() + '<div class="note">能播放车机和 U 盘里的歌曲、MV，手机里的可以传过来。同名的 .lrc 歌词放在一起就会显示。</div><div class="perm">' + btn('scan', M.scanning ? '正在找' : '重新找歌') + '</div>');
  },
  /** 车外放：车机的麦克风，人声写进车外的歌里 */
  outside: function (busy) {
    var on = S.talk.on, mic = $('#mic'), st = on ? (S.sandbox ? 'dry' : 'air') : 'off';
    if (mic.dataset.s !== st) { mic.dataset.s = st; V.song.ink = getComputedStyle(mic).color; }
    put($('.b', mic), on ? '麦克风开着' : '开麦唱');
    put($('.sub', mic), on ? '点一下关麦' : !busy ? '先放歌，再开麦' : K.mics.length ? '用车机的麦克风' : '用车机的麦克风，或者手机当话筒。声音从车外出');
  },
  /** 连着的话筒 */
  crew: function () {
    var a = K.mics, el = $('.crew'), left = K.most - a.length;
    put(el, a.map(function (m) { return '<div class="singer"><div><div class="t cut">' + esc(m.name) + '</div><div class="d"></div></div><button data-do="micOff:' + esc(m.id) + '">' + svg('x') + '</button></div>'; }).join('')
      + (a.length && left ? '<div class="singer free">还能连 ' + left + ' 部手机</div>' : '')
      + (a.length ? '' : '<div class="t">手机当话筒</div><p>在手机端的「声音 → 歌曲」点「当话筒唱」，最多 ' + K.most + ' 部一起唱。人声从车内音响播放，唱的时候手机靠近嘴边。</p>' + btn('phone', '安装手机端', '', 'phone')));
    el.className = 'crew' + (a.length ? ' has' : '');
    a.forEach(function (m, i) {
      var x = el.children[i];
      x.className = 'singer' + (m.on ? ' on' : '') + (m.far ? ' far' : '');
      put($('.d', x), m.hot ? '有啸叫，拿远一点' : (m.ms ? '晚 ' + (m.ms / 1000).toFixed(2) + ' 秒' : '刚连上') + (S.music && !m.far ? '，在车里' : ''));
    });
  },
  draw: function () {
    if (!M) return;
    var dur = Math.max(1, M.dur), at = drag && drag.bar ? drag.v * dur : songAt();
    [$('.player'), $('#show aside')].forEach(function (box) {
      if (!box || !$('.bar i', box)) return;
      var s = $('.times', box).children;
      $('.bar i', box).style.width = at / dur * 100 + '%';
      put(s[0], M.track ? clock(at) : '');
      put(s[s.length - 1], M.track ? clock(dur) : '');
    });
    if (big && LY.timed) bigWords();
    if (!$('#mic')) return;
    if (S.talk.on) drawLive($('#mic .wv'), V.song.ink);
    put($('#mic .n'), S.talk.on ? clock(S.talk.ms + since()) : '');
  }
};
/** 点歌：左边按拼音首字母，也能打字；右边点一下就排上 */
function pickSheet() {
  var html = '<div class="find"><div><input class="field" id="songQ" maxlength="20" placeholder="歌名、歌手，或首字母"><div class="abc">' + 'ABCDEFGHIJKLMNOPQRSTUVWXYZ'.split('').map(function (c) { return '<button data-do="abc:' + c + '">' + c + '</button>'; }).join('')
    + '<button data-do="abc:-">' + svg('erase') + '</button><button data-do="abc:">清空</button></div></div><div class="hits"></div></div>';
  sheet('点歌', function () { return html; }, 1000, 'wide');
  sheetKind = 'pick';
  $('#songQ').addEventListener('input', pickPaint);
  sheetTick = pickPaint;
  pickPaint();
}

/* ---- 大屏：左边是画面或者歌词，右边是唱歌时要用的几个键。画面在网页下面（Stage.java），网页让出一块透明的地方 ---- */

var big = false;
function bigOpen() {
  big = true;
  $('#show').innerHTML = '<div class="film"></div><aside><header></header><div class="bar"><i></i></div><div class="times n"><span></span><span class="st"></span><span></span></div><div class="keys"></div><div class="more"></div><div class="lvls"></div><div class="foot"></div></aside>';
  document.body.classList.add('show');
  bigFit();
  bigPaint();
}
/** 画面放哪：网页里那一块占窗口的几分之几 */
function bigFit() { if (big) api('stage', {x: 0, y: 0, w: $('.film').clientWidth / innerWidth, h: 1}); }
function bigClose() {
  if (!big) return false;
  big = false;
  document.body.classList.remove('show');
  $('#show').innerHTML = '';
  api('stage', {w: 0, h: 0});
  return true;
}
function bigPaint() {
  if (!big) return;
  var t = M.track, box = $('#show aside'), next = M.wait[0], busy = M.playing || M.loading;
  put($('header', box), '<div><h2 class="cut">' + (t ? esc(t.title) : '还没有放歌') + '</h2><div class="d cut">' + (next ? '下一首：' + esc(next.title) : t ? songBy(t) : '点「点歌」选一首') + '</div></div><button class="x" data-do="bigOff">' + svg('x') + '</button>');
  put($('.st', box), songHow());
  put($('.keys', box), '<button data-do="songBack">' + svg('again') + '重唱</button><button class="main" data-do="songToggle">' + svg(busy ? 'pause' : 'play') + '</button><button data-do="song:1">' + svg('next') + '切歌</button>');
  put($('.more', box), tones());
  if (!drag) put($('.lvls', box), S.music ? lvl('level', '伴奏', M.level) + (K.mics.length ? lvl('k_vol', '人声', K.vol) : lvl('talk', '人声', S.vol.talk)) : lvl('k_song', '伴奏', K.song) + lvl('k_vol', '人声', K.vol));
  put($('.foot', box), (S.music ? btn('sing', S.talk.on ? '关麦' : '开麦唱', S.talk.on ? 'go' : '', 'mic') : '') + btn('pickSheet', '点歌' + (M.wait.length ? '，已点 ' + M.wait.length : ''), 'hi', 'find'));
  bigWords();
}
/** 左边那一块。有画面时透明，歌词压在下面；开着车只留一句话 */
function bigWords() {
  var el = $('.film'), t = M.track, film = t && M.film && !ST.drive && !ST.note && (M.playing || M.loading), h = '', i;
  function say(a, b) { return '<div class="say1"><h1>' + a + '</h1><p>' + b + '</p></div>'; }
  if (ST.drive) h = say('开车时不显示画面和歌词', '声音照常播放。歌词可以在手机上看');
  else if (!t) h = say('选一首歌', '点右下角的「点歌」');
  else if (LY.lines.length && LY.timed) {
    i = lyricRow();
    h = '<div class="words' + (film ? ' low' : '') + '">' + (film ? [i, i + 1] : [i - 1, i, i + 1, i + 2]).map(function (n) { var x = LY.lines[n]; return '<p class="' + (n === i ? 'cur' : '') + '">' + (x ? esc(x[1]) || '♪' : '') + '</p>'; }).join('') + '</div>';
  } else if (!film) h = LY.lines.length ? '<div class="words all">' + LY.lines.map(function (x) { return '<p>' + esc(x[1]) + '</p>'; }).join('') + '</div>'
    : say(esc(t.title), ST.note ? esc(ST.note) : M.film ? '点播放开始' : '没有歌词。把同名的 .lrc 文件和歌放在一起，就会显示');
  if (el.className !== 'film' + (film ? ' see' : '')) el.className = 'film' + (film ? ' see' : '');
  put(el, h);
}

/* ---------- 场景 ---------- */

/* pick = 看着哪一个；空 = 最上面的「车辆信号」，auto = 「自动播放」 */
var C = null, chimes = [], pick = 'lock';
var GLYPH = {lock: svg('lock'), unlock: svg('unlock'), ajar: svg('ajar'), belt: svg('belt'), low: svg('low'), reverse: 'R', drive: 'D', park: 'P', charge: svg('charge'), door: svg('door'), left: svg('left'), right: svg('right'), hazard: svg('hazard'), start: svg('start'), off: svg('off'), neutral: 'N'};

function gotScene(d) {
  if (!d.scene) return;
  C = jigFresh(d.scene, 'deck');
  if (!C.debug && /^(learn|book)$/.test(sheetKind)) closeSheet();
  chimes = d.chimes;
  if (tab === 'scene') V.scene.paint();
  if (sheetPaint) sheetPaint();
}

V.scene = {
  open: function () {
    $('#view').innerHTML = '<div class="list"></div><section class="detail"><div class="top"></div><div class="scroll"></div><div class="foot"></div></section>';
    V.scene.shown = '';
    if (!SAY.list.length) pullSay();
    api('scene').then(gotScene);
    autoPull();
  },
  timer: function () { api('scene').then(gotScene); if (pick === 'auto') autoPull(); },
  paint: function () {
    if (!C || !$('.detail')) return;
    var auto = pick === 'auto', x = pick && !auto ? C.list.filter(function (s) { return s.key === pick; })[0] || C.list[0] : null, p = C.past[0];
    if (x) pick = x.key;
    put($('.list'), '<button class="item ' + (pick ? '' : 'cur') + '" data-do="scene:"><div class="ic">' + svg('pulse') + '</div><div><div class="t">车辆信号</div><div class="d cut">'
      + (C.trial.on ? '试车中，还有 ' + clock(C.trial.left) : p ? '最近：' + p.name + '，' + ago(p.at) : '查看车门锁、挡位等') + '</div></div></button><button class="item ' + (auto ? 'cur' : '') + '" data-do="scene:auto"><div class="ic">' + svg('radio') + '</div><div><div class="t">自动播放</div><div class="d cut">'
      + autoBrief() + '</div></div></button>' + C.list.map(function (s) {
      return '<div class="item ' + (s === x ? 'cur' : '') + '" data-do="scene:' + s.key + '"><div class="ic">' + GLYPH[s.key] + '</div><div style="flex:1"><div class="t">' + s.name
        + '</div><div class="d cut">' + (s.on ? esc(s.sound_name) : '已关闭') + '</div></div>' + sw('sceneOn.' + s.key, s.on) + '</div>';
    }).join(''));
    if (auto) return autoPage();
    if (!x) return carPage();
    var last = C.last_key === x.key && C.last_note ? '上次：' + C.last_note + '（' + ago(C.last_at) + '）' : '', here = x.out === false, topic = C.debug && x.learn;
    put($('.detail .top'), '<div><h1>' + x.name + '</h1><p>' + x.when + '。' + esc(x.sig_text) + (x.loop ? '。循环响，' + rounds(x) : '') + '</p><p>' + esc(last) + '</p></div>'
      + (x.sig === 'ask' ? btn('perm', '去允许', 'hi') : '') + (topic ? btn('learn:' + topic, (C.learned[topic] ? '重新识别' : '识别') + LEARN[topic].name + '信号', x.sig === 'learn' || x.sig === 'guess' ? 'hi' : '') : ''));
    function one(o) { return '<button class="cut ' + (o[0] === x.sound ? 'cur' : '') + '" data-do="sceneSound:' + esc(o[0]) + '">' + esc(o[1]) + '</button>'; }
    function grid(title, set) {
      return '<div class="sub' + (set === 'say' ? ' subgo' : '') + '">' + (set === 'say' ? '<span>' + title + '（内置音频音色：' + esc(voiceName() || '普通话 女声') + '）</span><button class="vlink" data-do="voices">' + svg('swap') + '换音色</button>' : title) + '</div><div class="pick" data-jig="scene" data-set="' + set + '">' + (set === 'chime' ? one(['default', '默认提示音']) : '') + deck[set].map(function (o) { return jigCell(o[0], one(o)); }).join('') + '</div>';
    }
    var says = SAY.list.filter(function (s) { return s.group; }).sort(function (a, b) { return (b.id === SUIT[x.key]) - (a.id === SUIT[x.key]); });
    var deck = jigDeck({chime: chimes.map(function (c) { return ['chime:' + c.file, c.name]; }), say: says.map(function (s) { return ['say:' + s.id, s.name]; }), own: S.sounds.map(function (s) { return ['lib:' + s.id, s.name]; })}, x.sound);
    put($('.detail .scroll'), (TIP[x.key] ? '<div class="tell">' + svg('info') + '<p>' + TIP[x.key] + '</p></div>' : '') + (x.parts ? '<div class="sub">现在' + (C.debug ? '（点一下识别信号）' : '') + '</div>' + placesView(x.parts, C.debug) : '') + (x.at === null ? '' : '<div class="sub">低于多少时提醒</div><div class="pick">' + [10, 15, 20, 30].map(function (n) {
      return '<button class="n ' + (n === x.at ? 'cur' : '') + '" data-do="sceneAt:' + n + '">' + n + '%</button>';
    }).join('') + '</div>') + grid('提示音（点一下试听并选用，长按可以排序、替换、删除）', 'chime') + (deck.say.length ? grid('行车语', 'say') : '') + (deck.own.length ? grid(here && x.loop === null ? '我的声音' : '我的声音（只播放前 20 秒）', 'own') : ''));
    if (JIG.on) put($('.detail > .foot'), '<p class="tip">拖动排序，左上角替换，右上角删除。所有场景共用这个顺序</p>' + (Object.keys(C.deck).length ? btn('jigBack', '全部还原') : '') + btn('jigEnd', '完成', 'hi'));
    else if (!drag) put($('.detail > .foot'), btn('sceneTest:' + x.key, here ? '车里试一下' : '车外试一下', here ? 'hi' : 'go', here ? 'play' : 'horn')
      + seg('sceneOut', here ? 0 : 1, [[0, '车里'], [1, '车外']])
      + (x.loop === null ? '' : btn('sceneLoop:' + (x.loop ? 0 : 1), x.loop ? '循环响' : '响一次')) + lvl('scene', '场景音量', C.level));
    if (V.scene.shown !== x.key) {   /* 换了场景：把正在用的那个声音滚到看得见的地方 */
      V.scene.shown = x.key;
      var cur = $('.pick .cur');
      if (cur && !x.parts) cur.scrollIntoView({block: 'center'}); else $('.detail .scroll').scrollTop = 0;
    }
  }
};
/* ---- 自动播放，车机这一头。共用的在 auto.js ---- */

var AUTO_HERE = true;
function autoApi(b) { return api('auto', b); }
function autoShow() { if (tab === 'scene') V.scene.paint(); }
function autoItem(id, t, d, on) { return line(t, d, btn('autoEdit:' + id, '修改') + sw('autoOn:' + id, on)); }
/** 左边那一行小字 */
function autoBrief() {
  var n = AU ? AU.list.filter(function (x) { return x.on; }).length : 0;
  return AU && AU.now ? '正在播放：' + esc(AU.now.title) : n ? n + ' 条已打开' : '上车听新闻，到地点提醒';
}
function autoPage() {
  put($('.detail .top'), '<div><h1>自动播放</h1><p>上车时或到达地点，自动播放电台、播客或自己的声音</p></div>' + (AU && AU.list.length < AU.most ? btn('autoNew', '添加', 'hi') : ''));
  put($('.detail .scroll'), autoView());
  put($('.detail > .foot'), '');
  if (V.scene.shown !== 'auto') { V.scene.shown = 'auto'; $('.detail .scroll').scrollTop = 0; }
}

/** 车辆信号：现在读到什么、试车、最近认出了哪些动作、信号记忆库 */
function carPage() {
  var t = C.trial, n = BK ? bookCount(BK) : 0;
  if (C.debug && !BK) pullBook();
  put($('.detail .top'), '<div><h1>车辆信号</h1><p>应用运行时自动读取，支持的信号取决于车型</p></div>'
    + (!C.debug ? '' : t.on ? btn('trial:0', '结束试车 ' + clock(t.left), 'hi', 'stop') : btn('trial:1', '开始试车', 'hi', 'play')));
  put($('.detail .scroll'), (!C.debug ? '' : t.on ? '<p class="para big">' + svg('horn') + '现在去锁车、解锁、挂倒挡。识别到就报一声，车里车外都能听到。</p>'
      + '<p class="para">没有报出来的，点一下做标记：</p><div class="pick three">' + MARKS.map(function (m) { return '<button data-do="mark:' + m + '">' + m + '</button>'; }).join('') + '</div>'
    : '<p class="para">持续 15 分钟，识别到动作就报一声，同时保存车外日志，方便排查。</p>')
    + '<div class="sub">现在</div><div class="now">' + C.now.map(function (x) { return '<div><div class="d">' + esc(x[0]) + '</div><div class="t cut">' + esc(x[1]) + '</div></div>'; }).join('') + '</div>'
    + '<div class="sub">最近识别到的</div>' + (C.past.length ? C.past.map(function (p) { return '<div class="did"><span class="n">' + when(p.at) + ':' + two(new Date(p.at).getSeconds()) + '</span><b>' + esc(p.name) + '</b><span class="cut">' + esc(p.did) + '</span></div>'; }).join('')
      + '<div class="foot">' + btn('pastClear', '清空记录') + '</div>' : '<p class="para">还没有记录。锁一次车再回来看。</p>')
    + (!C.debug ? '' : line('信号记忆库', n ? '已保存 ' + n + ' 条信号' : '识别成功的信号会保存在这里', btn('book', '查看')))
    + (S.ai ? line('不确定问题在哪', '让 AI 根据当前状态和记录分析', btn('mindHelp', '问 AI')) : ''));
  put($('.detail > .foot'), '');
  if (V.scene.shown !== '') { V.scene.shown = ''; $('.detail .scroll').scrollTop = 0; }
}
function ago(t) { var m = Math.round((Date.now() - t) / 60000); return m < 1 ? '刚刚' : m < 60 ? m + ' 分钟前' : m < 1440 ? Math.round(m / 60) + ' 小时前' : Math.round(m / 1440) + ' 天前'; }

/** 跟着声音做两遍动作，把真正的信号找出来。锁了车屏幕会黑，所以全程不用看屏幕。画什么、说什么在 learn.js 里 */
function learnSheet(topic) {
  if (!C || !C.debug) return toast('请先在车机「设置 → 通用」打开调试模式');
  learnSheet.topic = topic;
  learnSheet.fresh = false;
  sheet('识别' + LEARN[topic].name + '信号', function () {
    return learnView(C.learn, topic, {known: C.learned[topic], own: learnOwn(C, topic), item: line, ai: S.ai, fresh: learnSheet.fresh, file: '记录已保存。总是识别不对，可以在「设置 → 上报问题」发给作者。'});
  }, 500);
  sheetKind = 'learn';
  sheetTick = function () { api('scene').then(gotScene); };
}

/** 信号记忆库：认出来过的都在这里，哪些好使、哪些试过不对 */
var BK = null;
function pullBook(b) { return api('book', b).then(function (d) { if (d.ok) BK = d; if (tab === 'scene' && !pick) V.scene.paint(); if (sheetKind === 'book') sheetPaint(); return d; }); }
function bookSheet() {
  if (!C || !C.debug) return toast('请先打开调试模式');
  sheet('信号记忆库', function () {
    return '<p class="para">识别成功的信号都在这里，下次自动使用。手机上有备份，换车机后连上手机即可恢复。</p>'
      + (BK ? bookView(BK, line, '') : '<p class="para">正在读取</p>');
  }, 1500, 'wide');
  sheetKind = 'book';
  sheetTick = function () { pullBook(); };
  pullBook();
}

/* ---------- 设置 ---------- */

/* U 设置页的全部；UP 软件更新，弹窗也要用 */
var U = null, UP = null, page = 'about', NEW = '<em class="new">新</em>';
var PAGES = [['about', '致谢', 'heart'], ['ball', '悬浮球与按键', 'ball'], ['voice', '音量和音质', 'mic'], ['phone', '手机', 'phone'], ['horn', '车外喇叭', 'horn'], ['key', '方向盘按键', 'wheel'], ['cars', '车型配置', 'car'], ['deck', '仪表盘', 'rev'], ['perm', '权限', 'lock'], ['look', '外观和背景', 'pic'], ['mind', 'AI 助手', 'chat'], ['faq', '常见问题', 'help'], ['bug', '上报问题', 'info'], ['gen', '通用', 'sun']];

function pullSetup() {
  return api('setup').then(function (d) {
    U = d;
    UP = d.up;
    if (tab === 'setup') V.setup.paint();
    if (sheetPaint) sheetPaint();
    if (U.factory && U.factory.busy) setTimeout(pullSetup, 1500);
  });
}

/** 常见问题翻到一条：问题里有这几个字的第一条 */
function faqShow(word) {
  FAQ.some(function (q, i) { if (q[1] && q[0].indexOf(word) >= 0) { faqAt = i; return true; } });
  page = 'faq';
  V.setup.paint();
  var box = $('.detail .scroll');
  box.scrollTop += $('.qa.current').getBoundingClientRect().top - box.getBoundingClientRect().top;
}

V.setup = {
  open: function () {
    $('#view').innerHTML = '<div class="list tight"></div><section class="detail"><div class="top"></div><div class="scroll"></div><div class="foot"></div></section>';
    if (!SAY.list.length) pullSay();
    pullSetup();
  },
  timer: function () { pullSetup(); if (page === 'mind') mindPull(); },
  paint: function () {
    if (!U || !$('.detail')) return;
    /* 方向盘按键归入悬浮球与按键，权限归入通用 */
    var home = {key: 'ball', perm: 'gen'}[page] || page;
    var bug = PAGES.filter(function (p) { return p[0] === 'bug'; })[0];
    function item(p) { return '<button class="item ' + (p[0] === home ? 'cur' : '') + '" data-do="page:' + p[0] + '"><div class="ic">' + svg(p[2]) + '</div><div class="t">' + p[1] + '</div>' + (p[0] === 'gen' && S.news ? NEW : '') + '</button>'; }
    /* 一页一行的话每行就太矮，不好点：常见问题和上报问题并排 */
    put($('.list'), PAGES.filter(function (p) { return !/^(key|perm|bug)$/.test(p[0]); }).map(function (p) {
      return p[0] === 'faq' && U.tell ? '<div class="pair">' + item(p) + item(bug) + '</div>' : item(p);
    }).join(''));
    var mind = page === 'mind' && MD, on = mind && MD.on, run = on && MD.busy === 'ask';
    put($('.detail .top'), '<div><h1>' + PAGES.filter(function (p) { return p[0] === page; })[0][1] + '</h1>' + (on ? '<p class="cut">' + esc(mindName()) + '</p>' : '') + '</div>'
      + (home !== page ? btn('page:' + home, '返回') : '')
      + (on ? (MD.turns.length ? btn('mindClear', '清空') : '') + btn('mindSet', '设置') : ''));
    if (!drag) (page === 'mind' ? mindStick : put)($('.detail .scroll'), P[page]());
    put($('.detail > .foot'), page === 'bug' ? '<p class="para">' + (bugAt < 0 ? '还没选哪里不对' : '已选：' + bugName()) + '</p>' + btn('bugGo', '发给作者', bugAt < 0 ? 'big' : 'hi big') : on ? run ? btn('mindStop', '停止', 'hi', 'stop') : btn('mindType', '提问', 'hi', 'type') : mind ? btn('mindSet', '在车机上填写', 'hi', 'edit') : '');
  }
};

/** 悬浮球长什么样，按实际的六成大小画 */
function ballView(b) {
  var d = ({s: 1.6, m: 2, l: 2.5}[b.size] || 2) * 0.62, q = S.quick, pic = b.pic ? 'background:url(' + b.pic + ') center/cover' : '';
  function disc(k, inner, st) { return '<div class="orb" style="width:' + d * k + 'rem;height:' + d * k + 'rem;' + (st || '') + '">' + inner + '</div>'; }
  var mic = disc(1, (b.pic ? '' : svg('mic')) + '<i>' + svg('x') + '</i>', pic);
  function word(i, k) { return disc(k, '<span style="font-size:' + d * k * 0.23 + 'rem">' + esc(short(q[i] ? q[i].name : '空')) + '</span>'); }
  var h = b.form === 'duo' ? word(0, 0.72) + mic + word(1, 0.72)
    : b.form === 'card' ? mic + '<div class="four">' + [0, 1, 2, 3].map(function (i) { return '<span style="width:' + d * 0.92 + 'rem;height:' + d * 0.46 + 'rem;font-size:' + d * 0.17 + 'rem">' + esc(q[i] ? q[i].name : '空') + '</span>'; }).join('') + '</div>' : mic;
  return '<div class="orbs ' + b.form + '" style="opacity:' + b.op / 10 + '">' + h + '</div>';
}
/** 圆球里放不下太多字，四个字以上分两行 */
function short(n) { return n.length > 3 ? n.slice(0, Math.ceil(n.length / 2)) + '\n' + n.slice(Math.ceil(n.length / 2)) : n; }

var P = {
  ball: function () {
    var b = U.ball, deck = deckOn();
    return line('方向盘按键', U.model.wheel ? '长按语音键喊话' : '当前车型暂不支持', btn('page:key', '查看'))
      + line('显示悬浮球', '按住喊话，点右上角的小叉也能关掉。声浪响时球变红，点一下就停' + (deck ? '。在座舱里停在左下角，没有小叉' : ''), sw('set.ball', b.on))
      + (b.on && !b.allowed ? line('缺少悬浮窗权限', '', btn('overlay', '去允许', 'hi')) : '')
      + '<div class="tune"><div class="try">' + ballView(b) + '</div><div>' + seg('set.ball_form', b.form, [['one', '单个球'], ['duo', '带两句'], ['card', '卡片']])
      + seg('set.ball_sz', b.size, [['s', '小'], ['m', '中'], ['l', '大']]) + lvl('ball_op', '闲置时的深浅', b.op) + '</div></div>'
      + (b.form === 'one' ? '' : line('旁边的句子', '用首页的前' + (b.form === 'duo' ? '两' : '四') + '句', btn('goPick', '选择')))
      + line('球面图片', b.pic ? '自己的图片' : '默认话筒图标', btn('ballPic', b.pic ? '更换' : '选图片'))
      + line('点一下', '按住始终是喊话', seg('set.ball_tap', b.tap, [['open', '打开界面'], ['talk', '直接开麦']]))
      + line('双击', '直接播放一段声音', btn('dbl', b.dbl_name || '未设置'))
      + (deck ? '' : line('开机自动显示', '有的车机还要在「应用启动管理」里允许自启动', sw('set.autostart', U.autostart)));
  },
  voice: function () {
    return '<div class="vols">' + lvl('talk', '喊话、行车语', S.vol.talk) + lvl('sfx', '音效', S.vol.sfx) + lvl('scene', '场景音', S.vol.scene) + '</div>'
      + line('内置音频音色', '当前：' + esc(voiceName() || '普通话 女声') + '，支持热门拟人、趣味角色和各地口音', btn('voices', '换音色', 'hi', 'swap'))
      + morphLine()
      + line('高清音质', '录音、行车语和音效更清晰' + (U.hd.way ? '' : '，要先试听'), btn('hd', U.hd.way ? '已打开' : '试听', U.hd.way ? '' : 'hi'))
      + line('车内音效兼容', '声浪或演练无声时开启，可能短暂停下音乐', btn('listen:cabin-test', S.cabin === 'cabin-test' ? '停止' : '车内试听') + sw('set.cabin_fix', U.cabin_fix))
      + line('喊话降噪', '风噪、路噪大时打开', sw('set.nr', U.nr))
      + line('声音加厚', '只用于实时喊话', sw('set.vb', U.vb))
      + line('怎么喊最响', '「松手播出」最响。「实时喊话」开着车窗会自动调小，防止啸叫');
  },
  phone: function () {
    var p = U.phone;
    return line('允许手机连接', '手机和车机要在同一个热点或 Wi-Fi 下', sw('set.phone', p.on))
      + (p.on ? line('当前连接', p.peer ? esc(p.peer) + (p.open ? '，麦克风常开' : '') : '没有手机连接', p.peer ? btn('phoneOp:kick', '断开') : '') : '')
      + line('安装手机端', '扫码下载', btn('phone', '显示二维码', 'hi')) + line('网页传文件', '不装手机端也能传音效和歌', btn('phone:in', '显示二维码'))
      + p.list.map(function (x) { return line(esc(x.name), '已允许，自动连接', btn('phoneOp:forget:' + x.id, '移除')); }).join('');
  },
  horn: function () {
    var ok = S.link === 'ok', u = U.usb || {on: false, ready: false, count: 0, name: '', picked: '', list: []};
    var usbRow = line('输出通道', u.on ? (u.ready ? 'USB 声卡：' + esc(u.name) : '未检测到 USB 声卡，请插到车机 USB 数据口') : '走车内网连接原车车外喇叭',
      seg('usbMode', u.on ? 'usb' : 'qnx', [['qnx', '原车通道'], ['usb', 'USB 声卡']]))
      + (u.on ? line(u.ready ? 'USB 声卡已就绪' : '未检测到 USB 声卡', u.ready ? '尽量不打断车内音乐，支持喊话、音效、场景音与声浪' : '请确认插在可传数据的 USB 口（非纯充电口）并选用 UAC 免驱声卡',
          btn('usbScan', '刷新设备') + btn('usbTest', '测试出声', u.ready ? 'hi' : '', 'horn') + btn('usbGuide', '接线与购买'))
        + (u.list && u.list.length > 1 ? '<div class="pick" style="margin:.14rem 0">' + u.list.map(function (x) {
            return '<button class="' + (x.id === u.picked ? 'cur' : '') + '" data-do="usbPick:' + esc(x.id) + '">' + esc(x.name) + '</button>';
          }).join('') + '</div>' : '') : '');
    if (S.noext) return line(esc(S.linkReason || '车外喇叭还没接通'), esc(U.model.name) + ' · 声音暂时只在车内播放', btn('horn', '再试一次', 'hi', 'horn'))
      + usbRow
      + line('USB 外接喇叭方案', '原车连不上时，插免驱 USB 声卡接外置喇叭即可使用', btn('usbGuide', '查看接线与购买'))
      + (U.tell ? line('提交报告', '把这台车的信息发给作者，帮助适配', btn('page:bug', '上报', 'hi')) : '')
      + line('诊断', '只读取，不改动车辆', btn('diag', '开始检查'))
      + line('连接参数', '仅使用车主确认的配置', btn('link', '查看'));
    return line(ok ? (u.on ? 'USB 声卡已接通' : '已接通') : S.link ? '接不通' : '还没连接', ok ? (u.on ? esc(u.name) : '') : S.link ? esc(S.link) : '点右边测试', btn('horn', '车外响一声', 'hi', 'horn'))
      + usbRow
      + (u.on ? '' : line('喇叭预热', '防止车外听不到开头', btn('wake', U.wake.ms ? '提前 ' + sec(U.wake.ms) + ' 秒' : '未开启')))
      + (S.guard.usb ? '' : line('播放时长上限', guardNow(), btn('guard', '调整')))
      + line('演练模式', '声音只在车里响', sw('mode', S.sandbox))
      + line('车外放歌和唱歌', S.music ? '「唱歌」里的歌从车外喇叭播放，不要长时间大音量播放' : '「唱歌」里的歌从车内音响播放。车外喇叭长时间放歌可能损坏', sw('music', S.music))
      + line('原车锁车提示音', '由原车播放，这里关不掉。不想响两次，可以关掉「锁车」场景音')
      + line('诊断', '只读取，不改动车辆', btn('diag', '开始检查'))
      + line('连接参数', '来自车型配置，一般不用改', btn('link', '查看'))
      + (U.factory ? line('恢复原厂锁车音', U.factory.msg || '旧版本替换过，恢复后下次启动车辆生效', U.factory.busy ? '' : btn('restore', '恢复')) : '');
  },
  key: function () {
    var how = U.vrkey_link === 'direct' ? '已接通，松手结束' + (U.iccoa ? '，不会弹出 Carlink' : '') : U.vrkey_link === 'wait' ? '正在接通' : U.vrkey_link === 'online' ? '已接通（USB 调试），松手结束'
      : U.vrkey_link === 'auth' ? '请在车机屏幕上点「允许 USB 调试」' : '收不到松手信号，停止说话 1.6 秒后自动结束';
    if (!U.model.wheel) return '<p class="para">「' + esc(U.model.name) + '」没有方向盘按键的配置。</p>';
    return line('长按语音键喊话', '松手结束，短按仍是语音助手', sw('set.vrkey', U.vrkey))
      + (U.vrkey ? line('状态', how) : '')
      + (U.vrkey && U.iccoa && !/direct|wait/.test(U.vrkey_link) ? line('长按时 Carlink 也会弹出', '按键没有接通。关掉上面的开关再打开试试') : '')
      + line('播放方式', '和首页一致。首页选「录音试听」时，松手直接播出');
  },
  look: function () {
    var b = BG && BG.on ? BG : null, mine = b && !b.own;
    return line('深浅色', '自动：跟随车机', seg('set.theme', S.theme, [['auto', '自动'], ['dark', '深色'], ['light', '浅色']]))
      + '<div class="paper">' + (b ? '<div class="crop" style="' + backSize(b, 6.6, 3.4) + '">' + backHtml(b, S.dark, GHOST.car) + '</div>' : '<div class="crop none">' + svg('pic') + '</div>')
      + '<div><div class="t">背景</div><div class="d">' + (mine ? esc(b.name) + (b.kind === 'vid' ? '，静音循环' : '') : '可以换成自己的图片或短视频') + '</div>'
      + '<div class="acts">' + btn('bgPick', mine ? '更换' : '选图片或视频', 'hi', 'pic') + (mine ? btn('bgAgain', '调整') : '') + (b && b.own ? '' : btn('bgOff:own', '用自带的')) + (b ? btn('bgOff', '不用背景') : '') + '</div></div></div>'
      + line('用手机里的图片', '手机端「设置 → 背景」')
      + line('首页布局', '长按首页的卡片也能调整', btn('homeEdit', '调整'));
  },
  cars: function () {
    if (!CS) { pullCars(); return '<p class="para">正在读取</p>'; }
    var now = carNow(), rest = CS.list.filter(function (x) { return x !== now; });
    return line(esc(now.name), '正在使用。' + carKnows(now), btn('carOut', '导出'))
      + line('导入配置', '从 U 盘或车机的 Download 里选', btn('carPick', '选文件')) + line('在线配置', '其他车友分享的', btn('carShop', '查看'))
      + '<div class="sub">其他配置</div>' + rest.map(function (x) { return line(esc(x.name), carKnows(x), (x.built ? '' : btn('carDrop:' + x.id, '删除')) + btn('carSee:' + x.id, '使用')); }).join('');
  },
  mind: function () {
    if (!MD) { mindPull(); return '<p class="para">正在读取</p>'; }
    if (!MD.on) return mindIntro() + '<p class="para">建议在手机端「设置 → AI 助手」填写，再传到车机。</p>' + mindShare();
    return MD.turns.length || MD.busy === 'ask' ? mindTalk() : mindQuick() + mindShare() + mindNote();
  },
  deck: deckSet,
  perm: permPage,
  faq: function () { return faqView(U.tell ? 'page:bug' : ''); },
  /* 选一个，再点底下的「发给作者」，车机上不用打字。想多说几句，在手机端报 */
  bug: function () {
    return (bug && bug.no ? line('编号 ' + esc(bug.no), '刚才发给作者的，询问进展时请提供编号') : '')
      + '<p class="para">哪里不对？选一个最接近的，再点「发给作者」，日志会一起发。</p>'
      + (S.deck.on ? '<div class="sub">座舱</div><div class="pick">' + bugPick(WHAT_DECK, WHAT.length) + '</div><div class="sub">喊话</div>' : '')
      + '<div class="pick">' + bugPick(WHAT, 0) + '</div>'
      + line('实际车型', bugCarText() || '按实际年款选择，和已选模板分开记录', btn('bugCar', '选填'))
      + '<div class="qrbug"><img class="px" src="community.png"><div><h2>扫码进群与反馈</h2><p>手机扫码打开交流页，加入车友群反馈问题或提交新车型适配。</p></div></div>'
      + '<p class="para">需要补充说明，可用手机端「设置 → 上报问题」。</p><p class="para">' + LOGS + '</p>';
  },
  gen: function () {
    var u = UP;
    return line('版本 ' + esc(U.version), u.ver ? '有新版 ' + esc(u.ver) + (u.fell ? '，更新失败，已退回' : u.skip ? '，已忽略' : '') : u.at ? '已是最新，' + ago(u.at) + '检查' : '',
      btn('update', u.ver ? '更新' : '检查更新', S.news ? 'hi' : ''))
      + deckOften()
      + (u.cartalk ? line('请换用 Megaphone 安装包', 'CarTalk 将于 2027 年 1 月 12 日停止更新', btn('move', '查看', 'hi'))
        : u.old ? line('桌面名称更新为「鸣野」', '覆盖安装后，桌面名称和图标会一起更新', btn('autoAgain:icon', '重新安装')) : '')
      + line('调试模式', '仅供适配车型。允许手动识别信号和试车，应用重启后关闭', sw('set.debug', U.debug))
      + line('允许其他软件触发', '广播 com.car.talk.PLAY，参数 name 或 scene', sw('set.ext_play', U.ext_play))
      + line('恢复默认设置', '不删除录音、音效和已配对的手机', btn('reset', '恢复'))
      + line('使用引导', '', btn('guideOpen', '查看'))
      + line('系统权限', '开着的功能要用哪些', btn('page:perm', '查看'))
      + line('完全退出', '停止所有功能，不留后台', btn('quit', '退出'))
      + line('紧急恢复原厂', '乱响、卡住、停不下来时使用', btn('quit:factory', '恢复'));
  },
  about: function () {
    return '<div class="gifts"><div><img src="thanks.png"><div><h2>支持作者</h2><p>微信扫码，自愿打赏，不影响任何功能。</p></div></div>'
      + '<div><img class="px" src="community.png"><div><h2>交流群与提意见</h2><p>手机扫码进车友群、提意见或反馈问题。</p></div></div></div>'
      + line('鸣野 ' + esc(U.version), '免费、开源，严禁商业盈利', btn('notice', '使用声明'))
      + line('写给大家的话', '2.0 做了什么，为什么做在一个软件里', btn('letter', '查看'))
      + peopleRow(credit) + '<div class="sub" style="margin-top:.3rem">参考和用到的项目</div>' + worksRows(credit)
      + line('使用提醒', '居民区、学校、医院附近和夜间请少用，行驶中请由乘客操作');
  }
};

/* ---- 车型配置。文件是别人写的，名字、说明都当普通的字来放 ---- */

/* 手上有的几份，没读到是 null */
var CS = null;
function pullCars(b) { return api('cars', b).then(function (d) { if (d.cars) CS = d.cars; if (tab === 'setup' && page === 'cars') V.setup.paint(); return d; }); }
/** 在线列表里的一行说明 */
function carFrom(x) { return esc([x.fits ? '适合这台车' : '', x.author, x.note].filter(Boolean).join('，')); }
function carNow() { return CS.list.filter(function (x) { return x.id === CS.now; })[0] || CS.list[0]; }
function carKnows(x) { return (x.fits ? '车机型号相符，请核对年款。' : '') + (x.ready === false ? '车外喇叭连不上时，声音先在车里放。' : '') + (x.knows.length ? '自带信号：' + esc(x.knows.join('、')) : '暂无预设信号，可上报协助适配'); }
/** 现在这份适合这台车，要换的那份不适合：换之前说清楚 */
function carLose(x) { return CS && carNow().fits && carNow().ready !== false && !x.fits ? '<p class="para">这台车适合用「' + esc(carNow().name) + '」。换了以后，锁车、解锁、倒车可能不响。</p>' : ''; }
/** 换上之前先看一眼。text = 还没导入的那份文件的内容 */
function carSheet(x, text) {
  sheet(text ? '导入配置' : '使用这份配置？', function () {
    return '<h1 class="ver">' + esc(x.name) + '</h1>' + (x.author ? '<p class="para">作者：' + esc(x.author) + '</p>' : '') + (x.note ? '<p class="para">' + esc(x.note) + '</p>' : '')
      + '<p class="para">' + carKnows(x) + '<br>车外喇叭：' + (x.ready === false ? '还没适配，先试 ' : '') + esc(x.speaker) + (x.locked ? '，要另外填密码' : '') + '</p>' + carLose(x) + (x.have ? '<p class="para">会覆盖已有的同一份配置。</p>' : '')
      + '<p class="para">使用后软件会重启。识别过的信号按车型分开保存，换回来还在。</p>'
      + '<div class="foot">' + btn('close', '取消') + (text ? btn('carAdd', '只保存') + btn('carAdd:use', '保存并使用', 'hi') : btn('carUse:' + x.id, '使用', 'hi')) + '</div>';
  });
  carSheet.text = text;
}
/** 列一串来挑：online = 网上的，不然是 U 盘和 Download 里的文件 */
function carList(online) {
  var got = null, asked = false;
  sheet(online ? '在线配置' : '选配置文件', function () {
    if (!online && !S.store) return '<p class="para">没有存储权限，看不到文件。</p><div class="foot">' + btn('perm', '去允许', 'hi') + '</div>';
    if (!asked) { asked = true; api('cars', {op: online ? 'online' : 'files'}).then(function (d) { got = d.list || []; if (sheetPaint) sheetPaint(); }); }
    return !got ? '<p class="para">正在读取</p>' : !got.length ? '<p class="para">' + (online ? '没有读到。车机不能上网时，可以用手机端「设置 → 车型配置」。' : 'U 盘和车机的 Download 里没有 .json 文件。') + '</p>'
      : got.map(function (x) { return online ? line(esc(x.name), carFrom(x), btn('carGet:' + x.id, '查看')) : line(esc(x.name), esc(x.dir), btn('carOpen:' + x.path, '查看')); }).join('');
  });
}
function carDropSheet(id) {
  var x = CS.list.filter(function (o) { return o.id === id; })[0];
  sheet('删除配置', function () { return '<p class="para">确定删除「' + esc(x.name) + '」？</p><div class="foot">' + btn('close', '取消') + btn('carDropGo:' + id, '删除', 'hi') + '</div>'; });
}
/** 换好了，软件自己重启 */
function carWait() { sheet('车型配置', function () { return '<h1 class="ver">正在重启</h1>'; }); }
function carOutSheet() {
  sheet('导出配置', function () {
    return '<input class="field" id="carName" maxlength="40" placeholder="车型和年款" value="' + esc(U.model.name) + '"><p class="para" style="margin-top:.24rem">包含连接参数和识别过的信号，不含密码和录音。</p><div class="foot">' + btn('carSave', '存到 Download', 'hi') + '</div>';
  });
}

/* ---- 使用声明，内容在 credit.js ---- */

function credit(t, d, url) { return line(t, d + (url ? '<br>' + url : '')); }
function noticePage() {
  function small(t, d, url) { return '<div><div>' + t + '</div><p>' + d + (url ? '<br>' + url : '') + '</p></div>'; }
  return '<div class="nt"><div><p class="para told">' + NOTICE + '</p><p class="para told">' + DISCLAIM + '</p><p class="para told">' + ROAD + '</p><div class="who"><img src="community.png"><div><div class="b">' + AUTHOR.name + '</div><p>扫码进群与反馈<br>' + AUTHOR.web + '<br>' + AUTHOR.mail + '</p></div></div>'
    + '<div class="foot">' + btn('close', '知道了', 'hi') + '</div></div><div class="works"><p class="para told">' + invite('设置 → 上报问题') + '</p>' + peopleRow(small) + '<div class="sub">参考和用到的项目</div>' + worksRows(small) + '</div></div>';
}
function noticeSeen() { api('settings', {noticed: true}).then(refresh); }

/* ---- 作者写给大家的话，内容在 letter.js ---- */

function letterPage() {
  return '<div class="nt ltr"><div>' + LETTER.links.map(function (x) { return '<div class="who"><img src="' + x[3] + '"><div><div class="b">' + x[0] + '</div><p>' + x[1] + '<br>' + x[2].replace(/\/(?=[^/]*$)/, '/<wbr>') + '</p></div></div>'; }).join('')
    + (S.beta ? '<p class="para">有问题请在「设置 → 上报问题」告诉作者</p>' : '') + '<div class="foot">' + btn('close', '知道了', 'hi') + '</div></div><div class="ltw">' + letterText(S.beta) + '</div></div>';
}
function letterSeen() { api('settings', {lettered: LETTER.id}).then(refresh); }

/* ---- 第一次打开的引导，怎么翻在 guide.js ---- */

/* 在引导里挑的那一款，看完再换：换了要重启。guideAt 上次去问二维码的时候 */
var guideCar = '', guideAt = 0;
function guideSteps() {
  if (!CS) pullCars().then(guideDraw);
  if (!guideCar && CS) guideCar = CS.now;
  /* 翻到二维码那一页才打开传文件的网页，看完引导再关。热点可能这会儿才打开，隔几秒再问一次 */
  if (GD.at === 3 && Date.now() - guideAt > 3000) { guideAt = Date.now(); api('upload', {on: true}).then(function (d) { up = d; guideDraw(); }); }
  var web = up || {}, know = CS && carNow().fits, raw = know && carNow().ready === false;   /* 认得出是哪款车就不让选：选错了，车外没声音、场景不响。还没适配好的可以换，好几款车的车机型号是同一个 */
  function app(name, icon, file, here) { return '<div class="' + (here ? 'cur' : '') + '">' + svg(icon) + '<div class="b">' + name + '</div><p>' + file + '-版本号.apk</p>' + (here ? '<p class="b">' + (S.wrong ? '你装了这个' : '就是现在这个') + '</p>' : '') + '</div>'; }
  function row(icon, t, d) { return '<div class="gi">' + svg(icon) + '<div><div class="b">' + t + '</div>' + (d ? '<p>' + d + '</p>' : '') + '</div></div>'; }
  return [
    {t: S.wrong ? '装错了，这是车机端' : '车机和手机各装一个', p: S.wrong ? ['这台是手机，请换成手机端。', '车机端要装到车机上。'] : ['车机端必须装，能单独使用。', '手机端可选，用来当话筒和改设置。'],
      pic: '<div class="apps">' + app('车机端', 'car', 'car-megaphone-car', true) + app('手机端', 'phone', 'car-megaphone-phone') + '</div>' + (S.wrong ? '<div class="acts">' + btn('guideGet', '下载手机端', 'hi', 'down') + '</div>' : '')},
    know && !raw ? {t: '车型已识别', p: ['已经在用适合这台车的配置，不用改。', '以后要更换，在「设置 → 车型配置」。'],
      pic: '<div class="cars"><div class="cur"><div class="b">' + esc(carNow().name) + '</div><p>' + carKnows(carNow()) + '</p></div></div>'}
    : {t: '选择车型', p: raw ? ['按车机型号选了「' + esc(carNow().name) + '」，不对就换一个。', '这款车的声音先在车里放。欢迎测试，在「设置 → 上报问题」提交报告。']
      : ['车型配置决定怎么连接车外喇叭、怎么读取车门锁和挡位。', '坦克 400 选第一个，选错了锁车、解锁不会响。', '没有你的车，选「其他车型」，在「设置 → 上报问题」提交报告。'],
      pic: '<div class="cars">' + (CS ? CS.list.map(function (x) { return '<button class="' + (x.id === guideCar ? 'cur' : '') + '" data-do="guideCar:' + x.id + '"><div class="b">' + esc(x.name) + '</div><p>' + carKnows(x) + '</p></button>'; }).join('') : '') + '</div>'},
    {t: '按住说话，车外听到', p: ['点一下可以一直开着，再点一下结束。', '左下角变成橙色，就是车外正在响，点它停止。'],
      pic: row('horn', '松手播出', '说完再播，最响，没有回声') + row('mic', '实时喊话', '边说边播') + row('play', '录音试听', '先在车里听，再播到车外')},
    {t: '手机当话筒', p: ['手机连上车机热点，扫码安装手机端。', '打开后自动找到这台车，第一次要在车机上点「允许」。', '也能当 K 歌话筒，声音从车内音响播放，见「唱歌」。'],
      pic: '<div class="codes"><div>' + (web.get ? '<img src="' + web.get + '"><div class="b">已连车机热点</div>' : '<div class="hole"></div><div class="b">车机没有开热点</div>') + '</div><div>' + (web.web ? '<img src="' + web.web + '">' : '<div class="hole"></div>') + '<div class="b">从 GitHub 下载</div></div></div>'},
    {t: '场景音', p: ['锁车、解锁、倒车等动作会自动响，在「场景」里开关和更换。', ASLEEP], pic: row('lock', '锁车') + row('unlock', '解锁') + row('ajar', '没关好', '锁车时车门没关好，会说出是哪里') + row('radio', '自动播放', '上车听新闻，到达地点提醒，在「场景 → 自动播放」')},
    {t: '其他', p: ['以后可以在「设置 → 通用 → 使用引导」里再看。', '扫码可进车友交流群或提意见。'],
      pic: '<div class="gend"><div class="glist">' + row('move', '首页布局', '长按卡片，拖动位置和宽度') + row('ball', '悬浮球', '在桌面和其他软件上按住喊话') + row('info', '上报问题', '「设置 → 上报问题」，连同日志发给作者') + row('stop', '紧急恢复原厂', '「设置 → 通用」，停不下来时使用') + '</div><div class="gqr"><img class="px" src="community.png"><div class="b">进群与提意见</div><p>手机扫码打开</p></div></div>'}
  ];
}
function guideEnd() {
  var id = guideCar;
  guided = true;
  guideCar = '';
  guideAt = 0;
  if (up && !up.keep) api('upload', {on: false});
  up = null;
  api('settings', {guided: true}).then(function () { if (CS && id && id !== CS.now) Do.carUse(id); else refresh(); });
}

/** 选一段声音：行车语和自己的都能选 */
function dblSheet() {
  sheet('双击悬浮球播放', function () {
    function grid(title, list) {
      return '<div class="sub">' + title + '</div><div class="pick">' + list.map(function (o) {
        return '<button class="cut ' + (o[0] === U.ball.dbl ? 'cur' : '') + '" data-do="setDbl:' + o[0] + '">' + esc(o[1]) + '</button>';
      }).join('') + '</div>';
    }
    return '<div class="pick"><button class="' + (U.ball.dbl ? '' : 'cur') + '" data-do="setDbl:">不用</button></div>'
      + grid('行车语', SAY.list.filter(function (s) { return s.group; }).map(function (s) { return ['say:' + s.id, s.name]; }))
      + (S.sounds.length ? grid('我的声音', S.sounds.map(function (x) { return ['lib:' + x.id, x.name]; })) : '');
  });
  if (!SAY.list.length) pullSay().then(function () { if (sheetPaint) sheetPaint(); });
}

function sec(ms) { return String(Math.round(ms / 10) / 100); }
/** 车外喇叭闲置后要先通上电，之前放的听不见：提前多久放一段低音，可以自己选，也可以量 */
function wakeSheet() {
  sheet('喇叭预热', function () {
    var w = U.wake, a = [0, 600, 1000, 1500];
    if (w.step) return '<h1 class="ver">' + esc(w.step) + '</h1><p class="para">车外会响几声沙沙声，请保持安静，约半分钟。</p><div class="foot">' + btn('wakeOp:stop', '取消') + '</div>';
    if (a.indexOf(w.ms) < 0) a.push(w.ms);
    a.sort(function (x, y) { return x - y; });
    return '<p class="para">喇叭闲置后再播放，开头会丢失。先放一小段低音可以避免，但会晚这么久才响。</p>'
      + '<div class="pick" style="grid-template-columns:repeat(' + a.length + ',1fr)">' + a.map(function (n) { return '<button class="' + (n === w.ms ? 'cur' : '') + '" data-do="wakeMs:' + n + '">' + (n ? '提前 ' + sec(n) + ' 秒' : '不预热') + '</button>'; }).join('') + '</div>'
      + '<div class="foot" style="align-items:center"><p class="para" style="flex:2.4;margin:0">' + (w.said ? '测量结果：' + esc(w.said) : '不确定可以自动测量：找个安静的地方，车窗开一条缝。') + '</p>' + btn('wakeOp:start', w.said ? '重新测量' : '自动测量', 'hi', 'mic') + '</div>';
  }, 700);
  sheetTick = pullSetup;
}

/* ---- 背景 ---- */

/* 现在用着的背景，没读到是 null；ED 正在取景的 */
var BG = null, bgSeq = -1, ED = null;
function pullBack() { return api('bg').then(function (d) { BG = d.bg; if (tab === 'setup' && page === 'look') V.setup.paint(); }); }

/** 挑一个：U 盘和车机里的图片、短视频 */
function bgSheet() {
  var got = null, busy = '', asked = false;
  sheet('选图片或视频', function () {
    if (!S.store) return '<p class="para">没有存储权限，看不到图片和视频。</p><div class="foot">' + btn('perm', '去允许', 'hi') + '</div>';
    if (!asked) { asked = true; api('bg/list').then(function (d) { got = d.list || []; if (sheetKind === 'bg') sheetPaint(); }); }
    if (busy) return '<h1 class="ver">正在处理</h1><p class="para">' + esc(busy) + '</p>';
    return !got ? '<p class="para">正在找</p>' : !got.length ? '<p class="para">U 盘和车机的 Download、Pictures 里没有图片和视频。也可以用手机端「设置 → 背景」传过来。</p>'
      : '<div class="shots">' + got.map(function (f) { return '<button data-do="bgTake:' + esc(f.path) + '"><img src="' + f.thumb + '"><span class="cut">' + (f.vid ? '视频 ' : '') + esc(f.name) + '</span></button>'; }).join('') + '</div>';
  }, 0, 'wide');
  sheetKind = 'bg';
  bgSheet.take = function (path) {
    if (busy) return;
    busy = path.replace(/.*\//, '');
    sheetPaint();
    api('bg/pick', {path: path}).then(function (d) { busy = ''; if (sheetKind !== 'bg') return; if (d.ok) bgEdit(d.bg, true); else sheetPaint(); });
  };
}

/** 取景。fresh = 刚挑的，点「用这个」才换上；不然是调现在这个 */
function bgEdit(b, fresh) {
  var html = '<div class="edit"><div class="crop" style="' + backSize(b, 15.8, 7) + '">' + backHtml(b, S.dark, GHOST.car) + '</div><div class="ctl"><div class="how"></div>' + lvl('bg_z', '大小', 0) + '<div class="rest"></div>'
    + lvl('bg_show', '背景亮度', b.show) + '<div class="foot">' + (fresh ? btn('bgPick', '更换') : btn('close', '取消')) + btn('bgUse', fresh ? '用这个' : '保存', 'hi') + '</div></div></div>';
  sheet(fresh ? '取景' : '调整背景', function () { return html; }, 0, 'wide');
  sheetKind = 'bgedit';
  ED = backEdit($('#sheet .crop'), b, S.dark, function () {
    var el = $('[data-lvl=bg_z]'), gap = backGap(b);
    $('i', el).style.width = ED.at() * 100 + '%';
    $('b', el).textContent = Math.round(b.z * 100) + '%';
    put($('.how'), seg('bgFit', Math.abs(b.z - 1) < 0.004 ? '1' : Math.abs(b.z - ED.least) < 0.004 ? '0' : '', [['1', '铺满'], ['0', '完整显示']]));
    put($('.rest'), gap ? seg('bgFill', b.fill, [['soft', '模糊填边'], ['color', '纯色填边'], ['stretch', '拉伸']]) + (b.fill === 'color' ? '<div class="inks">' + [''].concat(INKS).map(function (c) {
      return '<button class="' + (c === b.color ? 'cur' : '') + '" data-do="bgInk:' + c + '" style="background:' + (c || b.auto) + '">' + (c ? '' : '自动') + '</button>'; }).join('') + '</div>' : '')
      : '<p class="para">拖动移动，双指缩放。</p>');
  });
  ED.fresh = fresh;
  ED.draw();
}

/** 高清音质：先放一句，听到了才打开 */
var hdStep = 0;
function hdSheet() {
  hdStep = 0;
  sheet('高清音质', function () {
    if (U.hd.way) return '<p class="para">录音、行车语和音效用高清播放，实时喊话仍是普通音质。</p><div class="foot">' + btn('hdOp:off', '换回普通音质') + btn('hdOp:again', '试听一句', 'hi', 'horn') + '</div>';
    if (!U.hd.can) return '<p class="para">' + (S.noext ? NOEXT + '。' : '车外喇叭未接通，或车外系统不支持高清。先在「车外喇叭」里点「车外响一声」，响了再试。') + '</p>';
    if (hdStep === 3) return '<p class="para">两种方式都没有声音，这台车不支持高清。</p><div class="foot">' + btn('close', '知道了', 'hi') + '</div>';
    if (hdStep) return '<p class="para">第 ' + hdStep + ' 种方式。车外有声音吗？请到车外或开窗听。</p>'
      + '<div class="foot">' + btn('hdOp:no', '没有声音') + btn('hdOp:play', '再放一次') + btn('hdOp:yes', '有声音，打开高清', 'hi') + '</div>';
    return '<p class="para">高清更清晰、更响，但不是每台车都支持。先放普通的，再放高清的，听到声音再打开。</p>'
      + '<div class="foot">' + btn('hdOp:plain', '放普通的', '', 'horn') + btn('hdOp:play', '放高清的', 'hi', 'horn') + '</div>';
  });
}

/**
 * 声浪、唱歌换到车外前说一句：太响、太久会伤喇叭。
 * key 是哪个功能，勾了「下次不再提示」就记下来（设置里的 said_…），以后直接换。more 是这个功能自己的话，go 是确认以后做什么
 */
var horn = null;
function hornSheet(key, more, go) {
  if (S.said[key]) return go();
  horn = {key: key, go: go, skip: false};
  sheet('换到车外播放？', function () {
    return '<p class="para big">' + svg('warn') + '音量不宜过高，时间不宜过长，否则会损伤喇叭。</p><p class="para">' + more + '</p>'
      + '<button class="tick' + (horn.skip ? ' on' : '') + '" data-do="hornSkip"><i>' + svg('tick') + '</i>下次不再提示</button>'
      + '<div class="foot">' + btn('close', '取消') + btn('hornGo', '换到车外', 'go', 'horn') + '</div>';
  });
}

function diagSheet() {
  var d = null;
  sheet('诊断', function () {
    var p = S.phone.peer;
    var tell = U && U.tell;
    return d ? '<div class="foot" style="margin:0 0 .3rem;align-items:center"><p class="para" style="flex:3">' + (tell ? '完整日志可以发给作者' + (p ? '，也可以发到「' + esc(p) + '」。' : '。') : p ? '可以把完整日志发到「' + esc(p) + '」。' : '连上手机端后，可以把完整日志发到手机。') + LOGS
      + (d.file ? '检查结果已存到 ' + esc(d.file) : '') + '</p>' + (tell ? btn('bugOpen', '发给作者', 'hi') : '') + (p ? btn('logs', '发到手机', tell ? '' : 'hi', 'phone') : '') + (S.ai ? btn('mindHelp', '问 AI', p || tell ? '' : 'hi') : '') + '</div><pre class="diag">' + esc(d.text) + '</pre>'
      : '<p class="para">正在检查，约 10 秒。只读取，不改动车辆。</p>';
  });
  api('diag').then(function (r) { d = r; if (sheetPaint) sheetPaint(); });
}

/** 上报的是哪种问题，和手机端一样。bugAt 选的哪种，没选是 -1；bug 是上一次发的：no 编号，bad 没发出去的原因 */
var WHAT = ['停不下来', '不该响的响了', '该响的没响', '车外没声音', '连不上', '装不上、更新不了', '卡住、闪退', '适配新车型', '车内没声音', '喊话断续', '双闪不循环', '别的'], bug = null, bugAt = -1;
/** 仪表盘功能开着时多出来的几类，接在上面那些后面数 */
var WHAT_DECK = ['座舱数据不对', '仪表、HUD 画面不对', '摄像头没画面', '车机变卡、黑屏', '投不上、自己收回', '导航、歌词不对'];
function bugName() { return WHAT.concat(WHAT_DECK)[bugAt]; }
function bugPick(list, from) { return list.map(function (t, i) { return '<button class="' + (from + i === bugAt ? 'cur' : '') + '" data-do="bugWhat:' + (from + i) + '">' + t + '</button>'; }).join(''); }
var BUG_CAR = [
  ['车型和年款', ['未选择', '25 款坦克 300', '23 款坦克 500', '24 款坦克 500', '其他车型']],
  ['动力类型', ['未选择', 'Hi4-T', 'Hi4-Z', '燃油', '其他']],
  ['原车行人警示音', ['不确定', '听到过', '未听到']]
], bugCar = [0, 0, 0];
function bugCarText() {
  return BUG_CAR.map(function (group, i) { return bugCar[i] ? group[0] + ' ' + group[1][bugCar[i]] : ''; }).filter(Boolean).join('，');
}
function bugCarSheet() {
  sheet('实际车型', function () {
    return BUG_CAR.map(function (group, i) {
      return '<div class="sub">' + group[0] + '</div><div class="pick' + (i === 2 ? ' three' : '') + '">'
        + group[1].map(function (v, n) { return '<button class="' + (bugCar[i] === n ? 'cur' : '') + '" data-do="bugChoose:' + i + ':' + n + '">' + v + '</button>'; }).join('') + '</div>';
    }).join('') + '<div class="foot">' + btn('close', '完成', 'hi') + '</div>';
  }, 0, 'wide');
  onClose = function () { if (tab === 'setup') V.setup.paint(); };
}
function bugSheet() {
  if (bugAt < 0) return toast('先选一个最接近的');
  var mine = bug = {};
  sheet('上报问题', function () {
    if (bug.no) return '<h1 class="ver">编号 ' + esc(bug.no) + '</h1><p class="para">已发给作者，询问进展时请提供编号。</p><div class="foot">' + btn('close', '知道了', 'hi') + '</div>';
    if (bug.bad) return '<p class="para">发送失败：' + esc(bug.bad) + '。</p><p class="para">车机不能上网时，可以用手机端「设置 → 上报问题」。</p><div class="foot">' + btn('close', '取消') + btn('bugGo', '重试', 'hi') + '</div>';
    return '<p class="para">正在收集日志并发送，约半分钟。只读取，不改动车辆。</p>';
  });
  api('report', {what: bugName() + (bugCarText() ? '\n车主选择的' + bugCarText() : '')}).then(function (d) {
    mine.no = d.no;
    mine.bad = d.ok ? '' : d.error || '车机没有回应';
    if (d.no) bugAt = -1;
    if (bug === mine && sheetPaint) sheetPaint();
    if (tab === 'setup') V.setup.paint();
  });
}

/**
 * 软件更新。ask = 打开软件时自己弹出来的：只占一边，另一边的喊话键照样能按。
 * 关掉就是「忽略」，下次打开再问。
 */
function updateSheet(ask) {
  function got(d) { UP = d.up; if (sheetPaint) sheetPaint(); if (tab === 'setup') V.setup.paint(); }
  sheet('软件更新', function () {
    var u = UP, st = u.state, name = '<h1 class="ver">', end = '</h1>', notes = u.notes ? '<div class="notes' + (u.full ? ' few' : u.notes.length > 300 ? ' long' : '') + '">' + notesText(u.notes) + '</div>' : '';
    function foot(h) { return '<div class="foot">' + h + '</div>'; }
    var test = u.beta ? '你装的是内测版，正式版发布后会自动换过去。' : '';
    if (st === 'check') return '<p class="para">正在检查</p>';
    var all = u.big ? u.full : u.size;
    if (st === 'get') return name + '正在下载 ' + esc(u.ver) + end + '<div class="prog"><i style="width:' + (u.done / all * 100).toFixed(1) + '%"></i></div><p class="para">' + mb(u.done) + ' / ' + mb(all) + '，关掉这一页也会继续</p>'
      + foot(btn('up:cancel', '取消下载'));
    if (st === 'swap') return name + esc(u.ver) + ' 已下载' + end + (S.talk.on || S.now || S.song || S.inside || S.mics || S.rec.state !== 'idle'
      ? '<p class="para">当前操作结束后自动重启更新。</p>' + foot(btn('up:now', '立即更新', 'hi')) : '<p class="para">' + (u.hold ? esc(u.hold) + '自动重启更新。' : '即将重启。') + '</p>');
    if (st === 'bad') return '<p class="para">' + esc(u.why) + '。</p><p class="para">车机连不上 GitHub 时，可以用手机端「设置 → 软件更新」下载后传过来。</p>' + foot(btn(u.ver ? 'up:go' : 'up:check', '重试', 'hi'));
    if (st === 'ready' && u.sys) return name + esc(u.ver) + ' 已下载' + end + notes + '<p class="para">这一版要手动安装，设置和声音会保留。车机禁止安装时，存到 Download 后用沙发管家安装。</p>'
      + foot(btn('up:install', '安装', 'hi') + btn('up:keep', '存到 Download'));
    if (u.fell) return name + esc(u.ver) + ' 更新失败' + end + '<p class="para">已退回 ' + esc(u.now) + '，声音和设置都在。</p>' + foot(btn('up:go', '重试'));
    if (u.ver) return name + '有新版 ' + esc(u.ver) + end + '<p class="para">当前 ' + esc(u.now) + '。更新后自动重启，设置和声音会保留。' + (u.skip ? '已忽略此版本，不再弹窗。' : '') + '</p>' + notes
      + (u.full ? '<p class="para">音色单独下载：' + voiceUrl() + '</p>' + foot(btn('up:small', '更新，' + mb(u.size), u.like ? '' : 'hi', 'down') + btn('up:big', '更新并带全部音色，' + mb(u.full), u.like ? 'hi' : '', 'down')) : '')
      + foot((u.full ? '' : btn('up:go', '更新', 'hi', 'down')) + (ask ? btn('close', '忽略') : '') + (u.skip ? '' : btn('up:skip', '忽略此版本')));
    return name + esc(u.now) + ' 已是最新' + end + '<p class="para">' + (u.at ? ago(u.at) + '检查。' : '') + '每次打开软件自动检查。' + test + '</p>' + foot(btn('up:check', '重新检查'));
  }, 600);
  sheetTick = function () { api('update').then(got); };
  sheetKind = 'update';
  if (ask) {
    beside();
    onClose = function () { api('update', {op: 'later'}); };
  } else if (!UP.ver && UP.state === '') Do.up('check');
}
/** 自己弹出来的只占一边，另一边的喊话键照样能按 */
function beside() {
  var m = homeBeside(13.8);
  if (m) { $('#mask').classList.add('half'); $('#mask').style.left = m.left + 'px'; $('#mask').style.right = m.right + 'px'; }
  sheetAt = Date.now();
}
/* 关掉后在「设置 → 通用」里仍可手动换包。 */
function moveSheet(ask) {
  sheet('请更新「鸣野」安装包', function () { return moveBody(UP, true); }, 600);
  sheetKind = 'move';
  if (ask) beside();
  sheetTick = function () {
    api('update').then(function (d) { if (sheetKind === 'move' && sheetPaint) { UP = d.up; sheetPaint(); } });
  };
  onClose = function () { api('update', {op: 'moved'}).then(refresh); };
}
/** 下好了、但要人点安装：手上没事就翻到那一页 */
window.showUpdate = function () { wantUp = true; popUp(); };

/** 开着车，或者正在看行车影像。自己弹出来的都先等着，停好了、换了页再弹：会盖住画面 */
function eyesBusy() { return S.moving || tab === 'deck' && DK.at === 'eyes'; }

/** 有新版要问、要请人换新安装包，等手上没事了再弹。先问新版 */
var wantUp = false, sheetAt = 0, touchAt = 0;
function popUp() {
  if (!S || GD.on || !wantUp && !S.ask && !S.move || sheetPaint || press || drag || S.talk.on || S.now || S.rec.state === 'rec' || eyesBusy() || Date.now() - touchAt < 1200) return;
  if (!wantUp && !S.ask) { if (!S.song && !S.inside && !(S.rev && S.rev.on)) moveSheet(true); return; }
  var ask = !wantUp;
  wantUp = false;
  api('update').then(function (d) { UP = d.up; if (!sheetPaint) updateSheet(ask); });
}

function resetSheet() {
  sheet('恢复默认设置', function () {
    return '<p class="para">音量、悬浮球、场景音、首页句子和布局恢复默认。录音、音效、歌曲、车型配置、信号记忆库、AI 设置和已配对的手机保留。</p>'
      + '<div class="foot">' + btn('close', '取消') + btn('resetGo', '恢复默认', 'hi') + '</div>';
  });
}

/** 完全退出；factory = 紧急恢复原厂。点了以后车机那边自己收拾，收拾完整个软件就没了，这一页也跟着关掉 */
var leaving = false;
function quitSheet(factory) {
  leaving = false;
  sheet(factory ? '紧急恢复原厂' : '完全退出', function () {
    if (leaving) return '<h1 class="ver">' + (factory ? '正在恢复' : '正在退出') + '</h1><p class="para">声音已停止，清理完车外系统里的文件后自动关闭，最多' + (factory ? '一分钟' : '十几秒') + '。</p>';
    return factory ? '<p class="para">停止所有声音和自动功能，清除放在车外系统里的文件，恢复旧版本替换过的原厂锁车音，然后退出，开机不再自动运行。</p>'
        + '<p class="para">录音、音效和已配对的手机保留，其他设置恢复默认。</p><div class="foot">' + btn('close', '取消') + btn('quitGo:factory', '紧急恢复', 'hi') + '</div>'
      : '<p class="para">停止声音、悬浮球、场景音、手机连接和方向盘按键，清除放在车外系统里的文件。录音和设置保留。</p><div class="foot">' + btn('close', '取消') + btn('quitGo:', '退出', 'hi') + btn('quitGo:never', '退出，开机也不运行') + '</div>';
  });
}

function picSheet() {
  var got = null;
  sheet('球面图片', function () {
    if (!S.store) return '<p class="para">没有存储权限，看不到图片。</p><div class="foot">' + btn('perm', '去允许', 'hi') + '</div>';
    return '<p class="para">会裁成圆形，也可以从手机端「文件」发送。</p>' + (U.ball.pic ? line('正在使用自己的图片', '', btn('usePic:', '恢复话筒图标')) : '')
      + (!got ? '<p class="para">正在找</p>' : got.length ? got.map(function (f) { return line(esc(f.name), esc(f.dir), btn('usePic:' + f.path, '用这张')); }).join('')
        : '<p class="para">U 盘和车机的 Download、Pictures 里没有图片。</p>');
  });
  api('files', {pic: true}).then(function (d) { got = d.pics || []; if (sheetPaint) sheetPaint(); });
}

/** 有手机第一次连进来：两边数字一样才允许 */
function askSheet() {
  sheet('手机请求连接', function () {
    var a = S.phone.ask;
    if (!a) return '';
    return '<div class="ask"><div class="n">' + esc(a.code) + '</div><div><p>「' + esc(a.name) + '」请求连接。</p><p class="sub">和手机上的数字一致再允许，之后自动连接。</p></div></div>'
      + '<div class="foot">' + btn('phoneOp:deny', '拒绝') + btn('phoneOp:allow', '数字一致，允许', 'hi') + '</div>';
  });
  sheetKind = 'ask';
}

var probe = null;
function linkSheet() {
  probe = null;
  sheet('连接参数', function () {
    var c = U.channel, STATE = {root: '可以用', need_password: '要密码', login_refused: '拒绝登录', tcp_only: '不是车外系统', error: '出错'};
    return '<p class="para">车外喇叭由仪表系统控制，通过车内网络连接。默认值来自当前的车型配置。</p><div class="form">'
      + [['host', '地址', c.host], ['port', '端口', c.port], ['user', '用户名', c.user], ['pass', '密码', '', c.has_pass ? '已保存，不改请留空' : '无'], ['device', '声卡', c.device], ['share_dir', '共享目录', c.share_dir]].map(function (f) {
        return '<label>' + f[1] + '<input class="field" id="f_' + f[0] + '" value="' + esc(f[2]) + '" placeholder="' + (f[3] || '') + '"></label>';
      }).join('') + '</div>'
      + (probe === 'run' ? '<p class="para" style="margin-top:.2rem">正在搜索，约半分钟</p>'
        : probe ? (probe.length ? probe.map(function (r) { return line(esc(r.host), STATE[r.state] || esc(r.state), r.state === 'root' ? btn('useHost:' + r.host, '使用', 'hi') : ''); }).join('') : '<p class="para" style="margin-top:.2rem">没有找到</p>') : '')
      + '<div class="foot">' + btn('linkReset', '恢复默认') + btn('linkProbe', '自动搜索') + btn('linkSave', '保存', 'hi') + '</div>';
  });
}

/* ---------- 添加音频的几个弹层 ---------- */

function ttsSheet() {
  sheet('打字转语音', function () {
    return '<input class="field" id="ttsText" maxlength="80" placeholder="输入文字，最多 80 字">'
      + '<div class="foot">' + btn('ttsGo:car', '车里听', '', 'play') + btn('ttsGo:save', '存到行车语', '', 'star') + btn('ttsGo:play', '播给车外', 'go', 'horn') + '</div>';
  });
  $('#ttsText').focus();
}

var up = null;
/** 扫码。how = in 是往车机传声音；不然是装手机端、拿手机当话筒 */
function phoneSheet(how) {
  up = null;
  how = how === 'in';
  function pull(b) { api('upload', b && b.next ? {on: true, next: true} : {on: true}).then(function (d) { if (up && d.got > up.got) refresh(); up = d; if (sheetPaint) sheetPaint(); }); }
  phoneSheet.next = function () { pull({next: true}); };
  var none = '<p>车机没有开热点，也没有连 Wi-Fi。请打开车机热点，再用手机连接。</p>';
  function code(img) { return img ? '<img src="' + img + '">' : '<div class="hole"></div>'; }
  function where() { return '<div class="n">' + esc(up.url.replace('http://', '')) + '</div>' + (up.ways > 1 ? btn('phoneNext', '打不开？换个地址') : ''); }
  sheet(how ? '手机传入' : '手机当话筒', function () {
    if (!up) return '<p class="para">正在打开</p>';
    var p = S.phone;
    return (how ? '<div class="qr">' + code(up.qr) + '<div>' + (up.url ? '<p>手机连上车机热点或同一个 Wi-Fi，扫码打开网页传文件。</p>' + where() : none) + '</div></div>'
      : '<p class="para">安卓手机扫码安装手机端 <b>' + esc(up.ver) + '</b>。微信里不能下载时，点右上角 ··· 选「在浏览器打开」。</p><div class="qrs"><div class="qr">' + code(up.get)
        + '<div><div class="t">已连车机热点</div>' + (up.url ? '<p>或同一个 Wi-Fi，不用流量</p>' + where() : none) + '</div></div><div class="qr">' + code(up.web)
        + '<div><div class="t">未连热点</div><p>从 GitHub 下载，较慢</p></div></div></div>')
      + (how ? line('保持网页开启', up.got ? '已收到 ' + up.got + ' 个，最近：' + esc(up.last) : '连着热点的人都能打开，用完请关闭', sw('keepUp', up.keep))
        : line(p.peer ? esc(p.peer) + ' 已连上' : p.on ? '安装后打开，会自动找到这台车' : '未允许手机连接',
          p.peer ? (p.open ? '麦克风常开' : '在手机上按住说话') : p.on ? '要在同一个热点或 Wi-Fi 下，首次连接要在车机上允许' : '', p.peer ? btn('phoneOp:kick', '断开') : p.on ? '' : btn('set.phone:1', '允许', 'hi')));
  }, 1500, how ? '' : 'big');
  sheetTick = pull;
  onClose = function () { if (up && !up.keep) api('upload', {on: false}); refresh(); if (tab === 'song') songPull(true); };
  pull();
}

/* 音色页要的几样，见 voice.js */
function voiceHas() { return SAY.voice; }
function voiceNet() { return SAY.voice ? SAY.voice.shop : {id: '', wait: [], why: '', bad: '', want: ''}; }
function voiceShow() { if (tab === 'sound') V.sound.paint(); if (tab === 'scene') V.scene.paint(); if (tab === 'setup' && page === 'voice') V.setup.paint(); if (/^(voice|packs|fx)$/.test(sheetKind)) sheetPaint(); }
function voicePull(b) { return api('voice', b).then(function (d) { if (d.voice) { SAY.voice = d.voice; voiceShow(); } return d; }); }
function voiceGo(b) { return voicePull(b); }
function voiceElse() { return voiceNet().why ? '<p class="para">车机下不了的，可以在手机端「声音」里下载，会自动传过来。</p>' : ''; }

/** 左边导入，右边导出。声音文件、音色包、声音包都在这里 */
function packSheet() {
  var got = null, asked = false;
  sheet('导入、导出', function () {
    if (!S.store) return '<p class="para">没有存储权限，看不到 U 盘和车机里的文件。</p><div class="foot">' + btn('perm', '去允许', 'hi') + '</div>';
    if (!asked) {
      asked = true;
      api('files').then(function (d) { got = {packs: d.packs || [], usb: d.usb || [], local: d.local || [], qr: d.qr || ''}; if (sheetPaint) sheetPaint(); });
      if (!SAY.voice) pullSay();
    }
    if (!got || !SAY.voice) return '<p class="para">正在找</p>';
    function size(f) { return f.size > 1048576 ? mb(f.size) : Math.ceil(f.size / 1024) + ' KB'; }
    function part(title, list) {
      return list.length ? '<div class="sub">' + title + '</div>' + list.map(function (f) { return line(esc(f.text || f.name), (f.text ? esc(f.name) + '，' : '') + esc(f.dir) + '，' + size(f), btn('import:' + f.path, '导入')); }).join('') : '';
    }
    function out(what, t, d, on) { return line(t, d, on ? btn('packOut:' + what, '导出') : ''); }
    var own = S.sounds.length, have = SAY.voice.list.filter(function (x) { return x.have; }), now = have.filter(function (x) { return x.id === SAY.voice.now; })[0];
    return '<div class="halves"><div>' + (part('音色包、声音包', got.packs) + part('U 盘里的声音', got.usb) + part('车机里的声音', got.local) || '<div class="sub">导入</div><p class="para">没有找到。把声音文件、音色包（zip）放进 U 盘，或车机的 Download。</p>')
      + '</div><div><div class="sub">导出到车机的 Download</div>' + out('mine', '我的声音', own ? own + ' 段行车语和音效' : '还没有自己的声音', own) + out('all', '全部音色', have.length ? '已有 ' + have.length + ' 个' : '还没有下载或导入', have.length)
      + (now ? line(esc(now.name), '正在用的音色', btn('voiceDrop:' + now.id, '删除') + btn('packOut:' + now.id, '导出')) : '')
      + '<div class="sub">音色包的下载地址</div><div class="qr"><img src="' + got.qr + '"><div><p>用手机扫，或在电脑上打开：</p><p class="web">' + voiceUrl() + '</p></div></div></div></div>';
  }, 0, 'wide');
  sheetKind = 'packs';
}

function itemSheet(id) {
  var x = S.sounds.filter(function (s) { return s.id === id; })[0], sure = false;
  if (!x) return;
  sheet('改名、删除', function () {
    return '<input class="field" id="newName" maxlength="30" value="' + esc(x.name) + '">'
      + '<div class="foot">' + (sure ? btn('keep', '取消') + btn('del:' + id, '确定删除', 'hi')
        : btn('listen:lib:' + id, '车里听', '', 'play') + btn('del:' + id, '删除') + btn('rename:' + id, '保存', 'hi')) + '</div>';
  });
  itemSheet.sure = function (v) { var was = sure, name = $('#newName').value; sure = v; sheetPaint(); $('#newName').value = name; return was; };
}

// ------------------------------------------------------------------ 点击

var Do = {
  close: closeSheet, toastOff: toastOff,
  stop: function () { api('stop').then(refresh); if (tab === 'song') songPull(false); },
  perm: function () { api('permission'); },
  mode: function (v) {
    if (v.length > 1) return api('shout_mode', {mode: v}).then(refresh);
    return api('settings', {mode: v === '1' ? 'sandbox' : 'qnx'}).then(refresh);
  },
  fx: function (v) { api('fx', {mode: +v}).then(refresh); },
  fxs: fxSheet,
  recListen: function () { api('rec/preview').then(refresh); },
  recSend: function () { api('rec/send').then(refresh); },
  recRedo: function () { api('rec/discard').then(refresh); },
  recSave: function () { api('rec/save').then(function (d) { if (d.ok) toast('已存到「声音 → 行车语 → 我的」：' + d.name); refresh(); }); },
  drop: function () { api('talk/stop', {drop: true}).then(refresh); },

  takes: takesSheet,
  take: function (id) { tk = id; sheetPaint(); },
  takeOut: function () { api('play', {ref: 'take:' + theTake().id}).then(refresh); },
  takeSave: function () { api('takes/save', {id: theTake().id}).then(function (d) { if (d.ok) toast('已存到「声音 → 行车语 → 我的」：' + d.name); refresh().then(pullTakes); }); },
  takeHome: function (ref) { if (quickRefs().indexOf(ref) >= 0) toast('已经在首页了'); else if (pickHome(ref) !== false) toast('已放到首页'); },
  takeDrop: function () { api('takes/drop', {id: theTake().id}).then(function () { tk = ''; pullTakes(); refresh(); }); },

  say: function (ref) {
    if (edit === 'home') return pickHome(ref);
    if (edit === 'manage') return itemSheet(ref.slice(4));
    if (S.now && S.now.id === ref) return Do.stopSound();
    api('play', {ref: ref, loop: tab === 'sound' && kind === 'sfx' && loop}).then(refresh);
  },
  stopSound: function () { api('stop', {sound: true}).then(refresh); },
  loop: function (v) { loop = v === '1'; V.sound.paint(); },
  kind: function (v) { kind = v; if (edit === 'manage') edit = ''; V.sound.paint(); $('.grid').scrollTop = 0; },
  edit: function (v) { edit = v; V.sound.paint(); },
  goPick: function () { if (JIG.on) return jigAdd(); go('sound'); kind = 'say'; edit = 'home'; V.sound.paint(); },
  goRec: function () { api('shout_mode', {mode: 'rec'}).then(function () { go('talk'); refresh(); toast('录完点「存起来」'); }); },
  builtins: function () { api('sound/builtins').then(refresh); },
  tts: ttsSheet, phone: phoneSheet, phoneNext: function () { phoneSheet.next(); }, packs: packSheet,
  packOut: function (what) { toast('正在导出'); api('voice', {op: 'export', what: what}).then(function (d) { if (d.ok) toast('已存到 ' + d.file); }); },
  voiceDrop: function (id) { voicePull({op: 'drop', id: id}).then(function (d) { if (d.ok) { toast('已删除，换回普通话'); pullSay(); refresh(); } }); },
  ttsGo: function (act) {
    var t = $('#ttsText').value.trim();
    if (!t) return toast('请输入文字');
    $('#ttsText').blur();
    api('tts', {text: t, act: act}).then(function (d) { if (d.ok && act === 'save') toast('已存到「行车语 → 我的」：' + d.name); refresh(); });
  },
  listen: function (ref) { api('listen', {ref: ref}); },
  keep: function () { itemSheet.sure(false); },
  del: function (id) { if (itemSheet.sure(true)) api('sound/delete', {id: id}).then(function () { closeSheet(); refresh(); }); },
  rename: function (id) { api('sound/rename', {id: id, name: $('#newName').value}).then(function () { closeSheet(); refresh(); }); },
  'import': function (path) { toast('正在导入'); api('import', {path: path}).then(function (d) { if (d.ok) toast(d.text || '已导入：' + d.name); refresh(); }); },
  keepUp: function (v) { api('upload', {on: true, keep: v === '1'}).then(function (d) { up = d; sheetPaint(); }); },
  phoneOp: function (v) {
    var i = v.indexOf(':'), op = i < 0 ? v : v.slice(0, i);
    api('phone', {op: op, id: i < 0 ? '' : v.slice(i + 1)}).then(function () { if (sheetKind === 'ask') closeSheet(); refresh(); if (tab === 'setup') pullSetup(); });
  },

  music: function (v) {
    if (v !== '1') return api('settings', {music_on: false}).then(refresh);
    hornSheet('song', '换到车外后，歌和人声只从车外喇叭出来。唱几首歇一会儿，音量不要超过 8。' + guardSong('「设置 → 车外喇叭」'), function () {
      api('settings', {music_on: true, sure: true}).then(function (d) { if (d.ok) toast('已换到车外播放'); refresh(); songPull(false); });
    });
  },
  hornSkip: function () { horn.skip = !horn.skip; sheetPaint(); },
  hornGo: function () {
    var h = horn, b = {};
    closeSheet();
    if (h.skip) { S.said[h.key] = b['said_' + h.key] = true; api('settings', b); }
    h.go();
  },
  micOff: function (id) { api('sing', {op: 'drop', id: id}).then(function () { setTimeout(function () { songPull(false); }, 200); }); },
  song: function (d) { songSet('step', {d: +d}); },
  songToggle: function () { songSet('toggle'); },
  scan: function () { songSet('scan'); },
  shelf: function (v) { shelf = v; rows = 120; $('.songs .scroll').scrollTop = 0; V.song.shelf(); },
  pickSheet: pickSheet,
  abc: function (c) { var q = $('#songQ'); q.value = c === '-' ? q.value.slice(0, -1) : c ? q.value + c : ''; $('.hits').scrollTop = 0; pickPaint(); },
  big: bigOpen, bigOff: bigClose,
  sing: function () { api(S.talk.on ? 'talk/stop' : 'talk/start', {sing: true}).then(refresh); },

  scene: function (k) { pick = k; if (!k || k === 'auto') jigEnd(); if (k === 'auto') autoPull(); V.scene.paint(); },
  carPick: function () { carList(false); }, carShop: function () { carList(true); }, carOut: carOutSheet,
  carGet: function (id) { api('cars', {op: 'fetch', id: id}).then(function (d) { if (d.ok) carSheet(d.car, d.text); }); },
  carOpen: function (path) { api('cars', {op: 'open', path: path}).then(function (d) { if (d.ok) carSheet(d.car, d.text); }); },
  carSee: function (id) { carSheet(CS.list.filter(function (x) { return x.id === id; })[0]); },
  carAdd: function (use) { pullCars({op: 'add', text: carSheet.text, use: use === 'use'}).then(function (d) { if (!d.ok) return; if (use) return carWait(); closeSheet(); toast('已保存'); pullCars(); }); },
  carUse: function (id) { pullCars({op: 'use', id: id}).then(function (d) { if (d.ok) carWait(); }); },
  carDrop: carDropSheet, carDropGo: function (id) { pullCars({op: 'drop', id: id}).then(function (d) { if (d.ok) { closeSheet(); toast('已删除'); } }); },
  carSave: function () { api('cars', {op: 'export', name: $('#carName').value, save: true}).then(function (d) { if (d.ok) { closeSheet(); toast('已存到 ' + d.file); } }); },
  move: function () { moveSheet(); }, notice: noticeSheet, letter: letterSheet, guide: guideGo, guideOpen: function () { closeSheet(); guideOpen(); }, guideCar: function (id) { guideCar = id; guideDraw(); }, guideGet: function () { api('guide'); },
  homeEdit: function () { go('talk'); jigBegin('home'); }, homeBack: function () { homeSave(homeRead('')); },
  jigSwap: jigSwap, jigDrop: jigDrop, jigTake: jigTake, jigBack: jigBack, jigEnd: jigEnd,
  trial: function (v) { api('scene/trial', {on: v === '1'}).then(gotScene); },
  mark: function (m) { api('scene/trial', {mark: m}).then(gotScene); toast('已标记：' + m); },
  pastClear: function () { api('scene/trial', {clear: true}).then(gotScene); },
  sceneSound: function (ref) {
    api('scene/set', {key: pick, sound: ref}).then(gotScene);
    api('listen', {ref: ref === 'default' ? 'default:' + pick : ref});
  },
  sceneTest: function (k) { api('scene/test', {key: k}); },
  sceneOut: function (v) { api('scene/set', {key: pick, out: v === '1'}).then(gotScene); },
  sceneAt: function (v) { api('scene/set', {key: 'low', at: +v}).then(gotScene); },
  sceneLoop: function (v) { api('scene/set', {key: pick, loop: v === '1'}).then(gotScene); },
  learn: learnSheet,
  learnOp: function (op) {
    var t = learnSheet.topic, b = {op: op, topic: t};
    if (op === 'again') { if (LEARN[t].number) { learnSheet.fresh = true; return sheetPaint(); } b.op = 'start'; }
    else if (op === 'start' && LEARN[t].number) { b.n = +$('#lowNow').value; if (!(b.n >= 1 && b.n <= 100)) return toast('请填写仪表上的电量，1 到 100'); $('#lowNow').blur(); }
    api('scene/learn', b).then(function (d) { learnSheet.fresh = false; gotScene(d); });
  },
  learnUse: function (i) { var again = LEARN[learnSheet.topic].again; api('scene/learn', {op: 'use', index: +i}).then(function (d) { if (!d.ok) return; closeSheet(); gotScene(d); toast('已保存，' + again); }); },
  book: bookSheet,
  bookOp: function (v) { pullBook(bookAsk(BK, v)).then(function () { api('scene').then(gotScene); }); },

  faqToggle: faqToggle,
  page: function (p) { page = p; V.setup.paint(); $('.detail .scroll').scrollTop = p === 'mind' && MD && MD.turns.length ? 1e6 : 0; },
  wake: wakeSheet,
  wakeMs: function (ms) { api('wake', {op: 'set', ms: +ms}).then(pullSetup); },
  wakeOp: function (op) { api('wake', {op: op}).then(pullSetup); },
  bgPick: bgSheet,
  bgTake: function (path) { bgSheet.take(path); },
  bgAgain: function () { api('bg').then(function (d) { if (d.bg.on) bgEdit(d.bg, false); }); },
  bgOff: function (own) { api('bg/clear', {own: own === 'own'}).then(refresh); },
  bgFit: function (v) { ED.zoom(v === '1' ? 1 : ED.least); },
  bgFill: function (v) { ED.b.fill = v; ED.draw(); },
  bgInk: function (c) { ED.b.color = c; ED.draw(); },
  bgUse: function () { api('bg/set', backGeo(ED.b, ED.fresh)).then(function (d) { if (!d.ok) return; closeSheet(); toast('背景已更换'); refresh(); }); },
  overlay: function () { api('overlay/grant'); },
  dbl: dblSheet,
  setDbl: function (id) { api('settings', {ball_dbl: id}).then(function () { closeSheet(); pullSetup(); }); },
  horn: function () { if (S.noext) toast('正在连接'); api('channel/test').then(refresh); },
  usbMode: function (v) { api('usb', {op: 'mode', on: v === 'usb'}).then(function (d) { if (d.usb && U) U.usb = d.usb; refresh(); pullSetup(); }); },
  usbPick: function (id) { api('usb', {op: 'pick', id: id}).then(function (d) { if (d.usb && U) U.usb = d.usb; pullSetup(); }); },
  usbScan: function () { api('usb', {op: 'refresh'}).then(function (d) { if (d.usb && U) U.usb = d.usb; pullSetup(); toast(d.usb && d.usb.count ? '找到 ' + d.usb.count + ' 个 USB 音频设备' : '未检测到 USB 声卡'); }); },
  usbTest: function () { api('usb', {op: 'test'}).then(function (d) { if (d.ok) toast('已向 USB 声卡播测试音'); }); },
  usbGuide: function () { faqShow('USB 外接喇叭'); },
  hd: hdSheet, diag: diagSheet, bugGo: bugSheet, bugCar: bugCarSheet,
  bugWhat: function (i) { bugAt = +i; V.setup.paint(); },
  bugOpen: function () { closeSheet(); Do.page('bug'); },
  bugChoose: function (arg) { var a = arg.split(':'); bugCar[+a[0]] = +a[1]; sheetPaint(); },
  reset: resetSheet, quit: function (how) { quitSheet(how === 'factory'); }, ballPic: picSheet, update: function () { updateSheet(); },
  up: function (op) {
    if (op === 'skip') { toast(UP.ver + ' 不再提醒，可在「设置 → 通用」更新'); closeSheet(); }
    api('update', /^(big|small)$/.test(op) ? {op: 'go', big: op === 'big'} : {op: op}).then(function (d) {
      if (op === 'keep' && d.ok) toast('已存到 ' + d.file);
      if (op === 'skip') refresh();
      if (d.up) UP = d.up;
      if (sheetPaint) sheetPaint();
    });
  },
  logs: function () { api('logs').then(function () { closeSheet(); toast('正在发到手机，约半分钟'); }); },
  hdOp: function (op) {
    if (op === 'plain') return api('hd', {way: 0});
    if (op === 'again') return api('hd', {way: U.hd.way});
    if (op === 'play') { hdStep = hdStep || 1; sheetPaint(); return api('hd', {way: hdStep}); }
    if (op === 'no') { hdStep++; sheetPaint(); if (hdStep < 3) api('hd', {way: hdStep}); return; }
    api('hd', {way: op === 'yes' ? hdStep : 0, set: true}).then(function () { closeSheet(); toast(op === 'yes' ? '高清音质已打开' : '已换回普通音质'); pullSetup(); });
  },
  resetGo: function () { api('reset').then(function () { closeSheet(); toast('已恢复默认设置'); refresh(); pullSetup(); pullSay(); }); },
  quitGo: function (how) { leaving = true; sheetPaint(); api('quit', {factory: how === 'factory', never: how === 'never'}); },
  usePic: function (path) { api('ball_pic', {path: path}).then(function (d) { if (d.ok) { closeSheet(); pullSetup(); } }); },
  link: linkSheet,
  linkSave: function () {
    var b = {};
    ['host', 'user', 'device', 'share_dir', 'pass'].forEach(function (k) { var v = $('#f_' + k).value.trim(); if (v || k !== 'pass') b[k] = v; });
    b.port = +$('#f_port').value || 23;
    api('channel/set', b).then(function (d) { if (d.ok) { closeSheet(); toast('已保存'); pullSetup(); } });
  },
  linkReset: function () { api('channel/reset').then(function () { closeSheet(); toast('已恢复默认'); pullSetup(); }); },
  linkProbe: function () { probe = 'run'; sheetPaint(); api('channel/probe').then(function (d) { probe = d.results || []; if (sheetPaint) sheetPaint(); }); },
  useHost: function (h) { $('#f_host').value = h; },
  restore: function () { api('factory/restore').then(pullSetup); },

  mindType: function () {
    sheet('问 AI', function () { return '<input class="field" id="askText" maxlength="300" enterkeyhint="send" placeholder="例如：锁车为什么不响"><div class="foot">' + btn('mindSend', '发送', 'hi') + '</div>'; });
    $('#askText').focus();
  },
  mindSend: function () { var t = $('#askText').value.trim(); if (!t) return toast('请输入文字'); closeSheet(); mindAsk(t); },
  mindHelp: function () { closeSheet(); mindAsk(QUICK[7][1]); }
};
function guardSave(b) { return api('settings', b).then(function (d) { return refresh().then(function () { return d; }); }); }
/* ---- 变声，车机这一头。共用的在 morph.js ---- */

function morphHas() { return S.morph; }
function morphApi(b) { return api('morph', b).then(function (d) { return b.op ? refresh().then(function () { return d; }) : d; }); }
function morphCar() { return true; }
function morphWay() { return S.shout_mode === 'send' ? null : [MODES.filter(function (x) { return x[0] === S.shout_mode; })[0][1], 'mode:send', '改为松手播出']; }
function morphNote() { return '账号较长，建议在手机端「设置 → 变声」里填，会自动发到车机。'; }
/* 车机上没有浏览器 */
function morphWeb() { return ''; }
function morphLine() { var n = morphName(); return line('变声', n ? '正在用：' + esc(n) : '松手播出时，换成另一种声音', btn('morph', n ? '更换' : '设置')); }
Object.assign(Do, MindDo, AutoDo, SongDo, RevDo, VoiceDo, GuardDo, MorphDo, PermDo, DeckDo);

/* ---- AI 助手，车机这一头。共用的在 mind.js ---- */

var MIND_THERE = ['phone', '手机'], MIND_SMALL = '', mindItem = line;
function mindApi(b) { return api('mind', b); }
function mindShow() { if (tab === 'setup' && page === 'mind') V.setup.paint(); }
function mindSee() { page = 'mind'; if (tab !== 'setup') go('setup'); else V.setup.paint(); }
function mindPages() { var o = {}; PAGES.forEach(function (p) { if (!/^(mind|bug)$/.test(p[0])) o[p[0]] = p[1]; }); return o; }          // 上报问题另有 report
/* 车机上没有浏览器，只能告诉他地址 */
function mindKey(s) { return '<p class="para">密钥在 ' + s.key.replace('https://', '') + ' 申请，建议在手机上填写后传过来。</p>'; }
/** AI 能建议的操作，点了才做。返回 true = 改了一项设置，要说一声 */
var HELP = {
  page: function (p) { go('setup'); Do.page(p); },
  scene: function (k) { pick = k; go('scene'); },
  on: function (k) { pick = k; api('scene/set', {key: k, on: true}).then(gotScene); return true; },
  learn: function (t) { api('scene').then(function (d) { gotScene(d); learnSheet(t); }); },
  sig: function () { pick = ''; go('scene'); },
  auto: function () { pick = 'auto'; go('scene'); },
  trial: function () { pick = ''; go('scene'); Do.trial('1'); },
  way: function (v) { Do.mode(v); return true; },
  talk: function (v) { api('volume', {talk: +v}).then(refresh); return true; },
  sfx: function (v) { api('volume', {sfx: +v}).then(refresh); return true; },
  sceneVol: function (v) { api('scene/set', {level: +v}).then(gotScene); return true; },
  sandbox: function (v) { Do.mode(v); return true; },
  nr: function (v) { act('set.nr', v); return true; },
  test: function () { Do.horn(); },
  wake: function () { page = 'horn'; go('setup'); pullSetup().then(wakeSheet); },
  logs: diagSheet,
  report: function () { HELP.page('bug'); },
  update: function () { updateSheet(); }
};

function act(name, arg) {
  var dot = name.indexOf('.');
  if (dot < 0) return Do[name](arg);
  var kind = name.slice(0, dot), key = name.slice(dot + 1), b = {};
  if (kind === 'sceneOn') { pick = key; return api('scene/set', {key: key, on: arg === '1'}).then(gotScene); }
  /* 设置项：开关传 0/1，分段传文字 */
  b[key] = arg === '0' ? false : arg === '1' ? true : arg;
  api('settings', b).then(function () { refresh(); if (tab === 'setup') pullSetup(); });
}

/** 首页放哪几句：点一下排到最后，再点一下拿掉 */
function pickHome(ref) {
  var a = quickRefs(), i = a.indexOf(ref);
  if (i >= 0) a.splice(i, 1);
  else if (a.length >= JIG_MOST) { toast('首页最多 ' + JIG_MOST + ' 个，请先删除一个'); return false; }
  else a.push(ref);
  api('settings', {quick: a.join(',')}).then(refresh);
}

document.addEventListener('click', function (e) {
  /* 刚弹出来的那一下，多半是本来要点别的 */
  if (Date.now() - sheetAt < 600 && e.target.closest('#mask')) return;
  if (e.target.id === 'mask') { closeSheet(); return; }
  var el = e.target.closest('[data-tab]');
  if (el) { go(el.dataset.tab); return; }
  if (e.target.closest('#stop.live')) { Do.stop(); return; }
  if (homeEats(e.target) || jigEats(e.target)) return;
  el = e.target.closest('[data-do]');
  if (!el) return;
  var s = el.dataset['do'], i = s.indexOf(':');
  at(s);
  if (i < 0) act(s); else act(s.slice(0, i), s.slice(i + 1));
});
/** 点了哪里，记进操作记录：哪一页、哪个按钮。带路径的参数不写 */
function at(s) { api('at', {at: (GD.on ? 'guide' + (GD.at + 1) : sheetPaint ? tab + ' ' + (sheetKind || 'sheet') : tab + (tab === 'setup' ? ' ' + page : '')) + ' ' + s.replace(/:.*\/.*/, ':') }); }

/* 键盘上的「完成」只收起键盘，要不要播、存哪里由按钮决定 */
document.addEventListener('keydown', function (e) { if (e.key === 'Enter' && e.target.tagName === 'INPUT') e.target.blur(); });
/* 打不开的图，只留一块底色，不露出浏览器的碎图标记 */
document.addEventListener('error', function (e) { if (e.target.tagName === 'IMG') e.target.style.visibility = 'hidden'; }, true);

// ------------------------------------------------------------------ 按住、拖动

var drag = null, press = 0, pressId = 0, latched = false, away = false;

function slide(e) {
  var r = drag.el.getBoundingClientRect(), v = Math.max(0, Math.min(1, (e.clientX - r.left) / r.width));
  if (drag.bar) { drag.v = v; return; }
  if (drag.key === 'bg_z') return ED.slide(v);
  v = Math.round(v * 10);
  if (v === drag.v) return;
  drag.v = v;
  $('i', drag.el).style.width = v * 10 + '%';
  $('b', drag.el).textContent = v;
  drag.el.classList.toggle('hot', hot(drag.key, v));
  var k = drag.key, b = {};
  if (k === 'level') { M.level = v; api('music/level', {v: v}); }
  else if (/^k_/.test(k)) { K[k.slice(2)] = v; api('sing', {op: k.slice(2), v: v}); }
  else if (/^rev_/.test(k)) { var out = k === 'rev_out'; R[out ? 'volOut' : 'vol'] = v; b = {op: 'set'}; b[out ? 'volOut' : 'vol'] = v; api('rev', b); }
  else if (k === 'scene') { S.vol.scene = v; if (C) C.level = v; api('scene/set', {level: v}); }
  else if (k === 'bg_show') { ED.b.show = Math.max(1, v); ED.draw(); }
  else if (k === 'ball_op') { U.ball.op = Math.max(3, v); api('settings', {ball_op: U.ball.op}); $('.orbs').style.opacity = U.ball.op / 10; }
  else { S.vol[k] = v; b[k] = v; api('volume', b); }
}

/** 什么时候碰的，按触摸自己记的时间算。页面一忙，轮到它处理时已经晚了，点一下会被当成按住 */
function stamp(e) { return e.timeStamp || performance.now(); }
document.addEventListener('pointerdown', function (e) {
  touchAt = Date.now();
  var el = e.target.closest('.lvl') || e.target.closest('.bar');
  if (el) {
    drag = {el: el, key: el.dataset.lvl, bar: !el.dataset.lvl, v: -1, id: e.pointerId};
    slide(e);
    return;
  }
  if (e.target.id !== 'stage' || press) return;
  var s = stageState(), rec = S.shout_mode === 'rec';
  if (s === 'ready' || (rec && s === 'take')) return;
  if (S.talk.on && S.talk.src !== 'phone') { api('talk/stop').then(refresh); return; }
  if (s === 'rec') { latched = false; api('rec/stop').then(refresh); return; }
  press = stamp(e);
  pressId = e.pointerId;
  latched = away = false;
  e.target.setPointerCapture(e.pointerId);
  wave.length = 0;
  api(rec ? 'rec/start' : 'talk/start').then(function (d) { if (!d.ok) press = 0; refresh(); });
});
/** 松手播出时，手指滑出这张卡再松手 = 不播了。卡片能搬家，往哪边滑都算 */
document.addEventListener('pointermove', function (e) {
  if (drag && drag.id === e.pointerId) { slide(e); return; }
  if (!press || pressId !== e.pointerId || !S.talk.deferred) return;
  var r = $('#stage').getBoundingClientRect(), far = 0.3 * unit(), out = e.clientX > r.right + far || e.clientX < r.left - far || e.clientY < r.top - far || e.clientY > r.bottom + far;
  if (out !== away) { away = out; paint(); }
});

function release(e) {
  if (drag && drag.id === e.pointerId) {
    var d = drag;
    drag = null;
    if (d.bar && M) { M.pos = d.v * M.dur; mAt = Date.now(); api('music/seek', {ms: Math.round(M.pos)}); }
    paint();
    return;
  }
  if (!press || pressId !== e.pointerId) return;          // 另一根手指在点别的
  /* 按得很短 = 点一下：麦克风留着，再点一下才关 */
  var quick = stamp(e) - press < 300 && e.type === 'pointerup', rec = S.shout_mode === 'rec';
  press = 0;
  if (away) { away = false; Do.drop(); return; }
  if (quick) { latched = true; if (!rec) api('talk/start', {latch: true}).then(refresh); else refresh(); }
  else api(rec ? 'rec/stop' : 'talk/stop').then(refresh);
}
document.addEventListener('pointerup', release);
document.addEventListener('pointercancel', release);

/* 长按排一排（jig.js）要用的 */
JIG.api = function (path, b) { return api(path, b).then(path === 'settings' ? refresh : gotScene); };
JIG.load = function () { return Promise.all([pullSay(), api('scene').then(gotScene)]); };
JIG.lay = function (box) { if (box.dataset.jig === 'home') homeTiles(); };
JIG.now = function () { return C.list.filter(function (s) { return s.key === pick; })[0]; };

// ------------------------------------------------------------------ 主循环

var noticeSeq = -1, recErr = '', asked = '', guided = false, saying = '';

function refresh() {
  return api('state').then(function (s) {
    s.at = Date.now();
    S = jigFresh(jigFresh(s, 'quick'), 'home');
    document.body.className = (s.dark ? 'dark' : 'light') + (s.bg.on ? ' pic' : '') + (big ? ' show' : '') + (RV.wide ? ' wide' : '');
    if (s.bg.seq !== bgSeq) { bgSeq = s.bg.seq; pullBack(); }
    if (s.say !== saying) { saying = s.say; if (SAY.list.length) pullSay(); }          // 手机上换了音色，或者刚下好
    if (noticeSeq >= 0 && s.notice.seq !== noticeSeq) toast(s.notice.text, s.notice.warn);
    noticeSeq = s.notice.seq;
    if (s.rec.error && s.rec.error !== recErr) toast(s.rec.error);
    recErr = s.rec.error;
    paint();
    if (sheetPaint) sheetPaint();
    var a = s.phone.ask;
    if (a && a.id !== asked) { asked = a.id; askSheet(); }
    if (!a && sheetKind === 'ask') closeSheet();
    /* 先看使用声明，再是作者的话，再是引导，最后才问更新。那段话长，开着车先不弹 */
    var busy = press || drag || s.talk.on || s.now || s.rec.state === 'rec';
    if (noticeFirst(s.noticed, busy) || !s.moving && letterFirst(s.lettered, busy)) return;
    if (!s.guided && !GD.on && !guided) guideOpen(); else guideDraw();
    if (deckFirst() || permFirst()) return;
    popUp();
  });
}
window.refresh = refresh;

function paint() {
  var names = {talk: ['喊话', 'mic'], sound: ['声音', 'sound'], song: ['唱歌', 'song'], rev: ['声浪', 'rev'], scene: ['场景', 'scene'], setup: ['设置', 'setup']};
  deckRail();
  Object.keys(names).forEach(function (k) {
    var b = $('[data-tab=' + k + ']');
    b.className = k === tab ? 'cur' : '';
    put(b, svg(names[k][1]) + names[k][0] + (k === 'setup' && S.news ? NEW : ''));
  });
  /* 只要车外有声音，左下角这一块就是橙色的「停止」，在哪一页都一样 */
  var t = S.talk, what = t.on ? t.deferred ? '正在录' : t.kind === 'sing' ? '正在唱歌' : t.src === 'phone' ? '手机在说话' : '正在喊话' : S.now ? S.now.label : S.morph.busy ? '正在变声' : S.song ? '正在放歌' : S.inside || (S.mics ? 'K 歌话筒开着' : S.rev.on ? S.rev.name : ''), st = $('#stop');
  st.className = !what ? '' : S.sandbox || t.deferred || !(t.on || S.now || S.song && S.music || S.rev.on && S.rev.out) ? 'live dry' : 'live';
  put(st, what ? svg('stop') + '<div class="b">' + (t.deferred ? '取消' : '停止') + '</div><div class="cut">' + esc(what) + '</div>'
    : S.noext ? '车外喇叭<br>还没适配' : S.sandbox ? '演练模式<br>车外不会响' : S.link === 'ok' ? '车外喇叭<br>已接通' : S.link ? '车外喇叭<br>接不通' : '');
  V[tab].paint();
}

function go(t) {
  if (t.slice(0, 5) === 'deck:') return deckGo(t.slice(5));
  if (tab !== t) at('tab:' + t);
  if (/^(update|move)$/.test(sheetKind)) closeSheet();
  jigEnd();
  bigClose();
  if (tab === 'rev' && t !== 'rev') revLeave();
  var was = tab;
  tab = t;
  edit = '';
  if (was === 'deck' && t !== 'deck') V.deck.leave();
  if (was !== 'deck' && t === 'deck') DK.talk = was;
  V[t].open();
  paint();
}

setInterval(function () { if (!document.hidden && V[tab].timer) V[tab].timer(); }, 1000);
setInterval(function () { if (!document.hidden) refresh(); }, 4000);

var sig = '', liveAt = 0;
function frame() {
  var moving = false, now = Date.now();
  try {
    /* 声浪页每帧已有 H.rev，把 H.live 降到约 7Hz，减少手机/车机 WebView 同步 JNI 争抢 */
    if (tab !== 'rev' && tab !== 'deck' || now - liveAt >= 150) {
      liveAt = now;
      var r = H.live(seq).split('|'), n = +r[0];
      if (r[1]) wave.push.apply(wave, r[1].split(',').map(Number));
      if (wave.length > 600) wave.splice(0, wave.length - 500);
      seq = n;
      if (r[2] !== sig) { sig = r[2]; refresh(); }
    }
    if (S && V[tab].draw) V[tab].draw();
    moving = drag || (parseInt(sig, 10) & (1 | 4 | 16 | 32 | 256)) || (tab === 'song' && S && S.song) || revBusy();
  } catch (e) { console.log('frame: ' + e.stack); }
  if (moving && !document.hidden) requestAnimationFrame(frame);
  else setTimeout(frame, document.hidden ? 1000 : 90);
}

addEventListener('resize', function () { fit(); if (S) paint(); bigFit(); revFit(); });
document.body.className = (/dark=0/.test(location.search) ? 'light' : 'dark') + (/bg=1/.test(location.search) ? ' pic' : '');
V.talk.open();
/* 画出来了就说一声：刚换上的新版要靠这一声知道自己没问题 */
refresh().then(function () { frame(); return api('update', {op: 'shown'}); }).then(refresh);
