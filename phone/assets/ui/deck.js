'use strict';
/*
 * 「座舱」：看摄像头、方向盘加热、投屏、换样子。车机上打开了仪表盘功能才有这个标签。
 * 能做哪几样由车机定（座舱核心的 PhoneSide），这里只是问它、让它做：api('car/deck', {act: …})。
 * 摄像头的画面不经过网页：原生画在网页下面（EyeView），这里只说哪一路画在哪（me/eye）；画面怎么样了，它用 __eye 说。
 */

/** s = 车机上次说的情况，bad = 没问到是为什么；looks = 有哪些主题和模板；have = 手机上已经有的小图；page = 正在给哪块屏换样子；busy = 点了还没回话的那一下 */
var DK = {s: null, bad: '', miss: 0, looks: null, have: {}, asked: '', page: '', busy: '', n: 0};

/** 车机打开了仪表盘功能，也会和手机说话。没连着时照上一次的算：一会儿有一会儿没有，别的标签会跟着挪地方 */
function deckHas() { return on() ? !!S.deck && !!S.deck.phone && S.deck.on : !!Q.deck; }
/** 换了一台车，或者断开过：都重新问 */
function deckFresh() { DK.s = DK.looks = null; DK.bad = DK.asked = DK.busy = ''; DK.miss = 0; DK.have = {}; }

function deckPull() {
  return api('car/deck', {act: 'state'}, true).then(function (d) {
    if (d.ok) { DK.s = d; DK.bad = ''; DK.miss = 0; }
    else if (!DK.s || ++DK.miss > 2) { DK.s = null; DK.bad = d.error || '没问到，再试一次'; }         // 偶尔一次没问到，先留着上次的
    if (d.ok && !DK.looks) api('car/deck', {act: 'looks'}, true).then(function (l) { if (l.ok) { DK.looks = l; deckShow(); } });
    deckShow();
  });
}
function deckShow() { if (tab === 'deck' && Q) V.deck.paint(); }
/** 让车机做一件事，做完再看一眼。上一件还没回话时不再发 */
function deckDo(b, what) {
  if (DK.busy) return Promise.resolve({});
  DK.busy = what;
  deckShow();
  return api('car/deck', b).then(function (d) {
    DK.busy = '';
    if (d.ok && d.set && DK.s) DK.s.set = d.set;
    deckShow();
    return deckPull().then(function () { return d; });
  });
}

/* ---------- 样子的名字和小图 ---------- */

function deckName(kind, id) { var x = (DK.looks ? DK.looks[kind] : []).filter(function (o) { return o.id === id; })[0]; return x ? x.name : ''; }
/** 小图叫什么。HUD 有两种排法，看原厂现在显示什么；自己拼的没有小图 */
function deckPic(kind, id) { return id === 'own' ? '' : kind === 'theme' ? id : kind === 'cluster' ? 'set-' + id : 'hud-' + id + (DK.s.set.mid ? '-mid' : ''); }
/** 这块屏现在是什么样子：[名字, 小图] */
function deckNow(out) {
  var s = DK.s.set, kind = out === 'hud' ? 'hud' : s.cluster ? 'cluster' : 'theme';
  return [deckName(kind, s[kind]), deckPic(kind, s[kind])];
}
/** 要用到这几张。手机上没有的原生去车机取，取到了 __thumb 会叫 */
function deckPics(names) {
  var k = names.join();
  if (DK.asked === k) return;
  DK.asked = k;
  api('me/thumb', {names: names}, true).then(function (d) {
    (d.have || []).forEach(function (n) { DK.have[n] = true; });
    deckShow();
  });
}
window.__thumb = function () { DK.asked = ''; deckShow(); };
function deckImg(pic, hud) { return '<div class="im' + (hud ? ' hud' : '') + '">' + (DK.have[pic] ? '<img src="../thumb/' + pic + '.webp" alt="">' : '') + '</div>'; }

/* ---------- 各块 ---------- */

/** 车机上正显示哪一边，这里也能换。以前的车机端还不会 */
function sideRow() {
  var d = S.deck;
  return d.front == null ? '' : row('车机上显示', d.front ? '' : '车机上没有开着鸣野，下次打开就是这一边', seg('carSide', d.side ? 1 : 0, [[0, '喊话'], [1, '座舱']]));
}
/** 现在看不了摄像头是为什么，能看是空的 */
function eyeWhy(c) {
  return !c.remote ? '车机上不让远程看。在车机「座舱 → 影像」里打开「手机远程看」'
    : !c.list.length && (!c.hold || /环视摄像头/.test(c.hold)) ? '在车机「座舱 → 影像」里打开「环视摄像头」才能看' : c.hold ? esc(c.hold) : '';
}
function eyeCard(c) {
  var why = eyeWhy(c), body = svg('eye') + '<div><div class="b">看摄像头</div><div class="d">' + (why || '前后左右一起看，点一路放大') + '</div></div>';
  return why ? '<div class="eyes no">' + body + '</div>' : '<button class="eyes" data-do="eyeOpen">' + body + svg('more') + '</button>';
}
function heatRow(h, parked) {
  if (!h.service) return row('方向盘加热', '先在车机上打开“无障碍”：座舱 → 设置 → 方向盘加热 → 去打开');
  var t = h.busy ? '正在切换' : h.on === true ? '开着' : h.on === false ? '关着' : '不知道开没开',
    d = h.msg ? esc(h.msg) : !h.linked ? '实车数据没连上，现在开不了' : parked === false ? '停稳、挂 P 挡时能用' : h.on == null ? '点一下就知道了' : '';
  return row('方向盘加热', t + (d ? '。' + d : ''), h.busy || !h.linked || parked === false ? '' : (h.on === false ? '' : btn('heat:0', '关掉', 'small')) + (h.on === true ? '' : btn('heat:1', '打开', 'small hi')))
    + (h.ok === false && h.linked && !h.busy ? row('按了没有用？', '在车机上打开空调画面，再点「记下来」，然后上报问题', btn('heatDump', '记下来', 'small')) : '');
}
/** 一块屏：投着没有、投上收回，下面是现在的样子 */
function castRows(o) {
  var hud = o.id === 'hud', live = o.state === 'on' || o.state === 'trial', now = deckNow(o.id), can = !live && o.state === 'off' && o.has && o.sure && !DK.s.safe,
    say = DK.busy === o.id ? '正在' + (live ? '收回' : '投上去') : DK.s.safe && !live ? '车机在安全模式，先不投屏。在车机的座舱里解除' : live && o.wait ? '画面正在出来' : o.state === 'trial' ? '车机上正在问画面正不正常，还有 ' + Math.max(0, o.left) + ' 秒' : o.state === 'on' ? '正在显示'
      : o.state === 'locked' ? '已经停用：' + esc(o.lock) + '。要在车机上重新启用' : !o.has ? '没有找到这块屏' : !o.sure ? '第一次要停好车、挂 P 挡，在车机「座舱 → ' + esc(o.name) + '」里投' : '没有投';
  return '<div class="cast">' + row(esc(o.name), say, live ? btn('castOff:' + o.id, '收回', 'small') : can ? btn('castOn:' + o.id, '投上', 'small hi') : '')
    + '<button class="row" data-do="deckPage:' + o.id + '">' + deckImg(now[1], hud) + '<div><div class="t cut">' + (esc(now[0]) || '现在的样子') + '</div><div class="d">' + (hud ? '换模板' : '换主题、模板') + '</div></div>' + svg('more') + '</button></div>';
}
/** 给一块屏换样子。没投着也能先换好 */
function deckLooks() {
  var s = DK.s.set, hud = DK.page === 'hud', o = DK.s.outs.filter(function (x) { return x.id === DK.page; })[0], L = DK.looks;
  function grid(kind, list, cur) {
    return '<div class="looks">' + list.map(function (x) {
      return '<button class="' + (x.id === cur ? 'cur' : '') + '" data-do="deckLook:' + kind + ':' + x.id + '">' + deckImg(deckPic(kind, x.id), hud) + '<div class="t cut">' + esc(x.name) + '</div></button>';
    }).join('') + '</div>';
  }
  function have(kind) { return L[kind].filter(function (x) { return x.id && (x.id !== 'own' || s.own[kind]); }); }
  return (o.state === 'on' || o.state === 'trial' ? '' : '<div class="note">' + esc(o.name) + (hud ? ' ' : '') + '还没有投，可以先换好。</div>')
    + (hud ? grid('hud', have('hud'), s.hud)
      : '<div class="sub"><span>整套主题</span></div>' + grid('theme', L.theme, s.cluster ? '' : s.theme) + '<div class="sub"><span>模板</span></div>' + grid('cluster', have('cluster'), s.cluster));
}
/** 这一页要用到哪些小图 */
function deckWants() {
  var l = [];
  function add(kind) { DK.looks[kind].forEach(function (x) { if (x.id && x.id !== 'own') l.push(deckPic(kind, x.id)); }); }
  if (!DK.page || !DK.looks) return ['cluster', 'hud'].map(function (o) { return deckNow(o)[1]; }).filter(Boolean);
  if (DK.page === 'hud') add('hud'); else { add('theme'); add('cluster'); }
  return l;
}

var DeckView = {
  open: function () { DK.page = ''; DK.n = 0; $('#view').innerHTML = '<div class="head"></div><div class="scroll"></div>'; if (on()) deckPull(); },
  /* 正在切换、等着画面出来时一秒问一次，平常三秒一次；看着摄像头时这一页挡住了，少问一点 */
  timer: function () {
    var s = DK.s, quick = s && !EY.on && (s.heat.busy || s.outs.some(function (o) { return o.state === 'trial' || o.wait; }));
    if (on() && !DK.busy && (quick || ++DK.n % (EY.on ? 10 : 3) === 0)) deckPull();
  },
  paint: function () {
    if (!$('.head')) return;
    var s = DK.s, sub = DK.page && s && DK.looks;
    skin(css('--bg'), Q.dark);
    put($('.head'), sub ? '<button class="back" data-do="deckPage:">' + svg('back') + '</button><h1 class="cut">' + (DK.page === 'hud' ? 'HUD 的样子' : '仪表的样子') + '</h1>' : '<h1>座舱</h1>');
    if (!on()) { put($('.scroll'), offline('连上车机才能用座舱')); return; }
    if (!s) { put($('.scroll'), sideRow() + (DK.bad ? '<div class="note">' + esc(DK.bad) + '</div>' + btn('deckAgain', '再试一次', 'hi big') : '<div class="note">正在读取</div>')); return; }
    put($('.scroll'), sub ? deckLooks() : sideRow() + eyeCard(s.cams) + heatRow(s.heat, s.parked) + '<div class="sub"><span>投屏</span></div>' + s.outs.map(castRows).join(''));
    deckPics(deckWants());
  }
};

/** 设置里的一行：车机上还没打开时，说清楚在哪里打开。开着就有标签了，不用再写 */
function deckLine() {
  var d = S.deck, why = !d || !d.phone ? '看摄像头、投屏、管理车机文件。车机端更新以后才有' : d.can === 'os' ? '这台车机用不了，要安卓 9 或更高的系统'
    : d.want && d.can ? '还差一步：在车机「设置 → 仪表盘」里点「重新安装」' : d.on ? '' : '看摄像头、投屏、方向盘加热、管理车机文件。在车机「设置 → 仪表盘」里打开「启用仪表盘功能」';
  return why && row('座舱', why, '<span class="v">' + (d && d.want ? '' : '没打开') + '</span>');
}

/* ---------- 看摄像头 ---------- */

/** on = 正在看；list = 四个位置各是哪一路，没有的是 null；big = 放大第几个，-1 是一起看；say = 每个位置为什么没有画面，有画面的是空的；end = 车机不让看，点一下才再试；was = 上次告诉原生画在哪 */
var EY = {on: false, list: [], big: -1, say: [], end: false, was: ''};
var EYE_SEAT = [['front', '前'], ['rear', '后'], ['left', '左'], ['right', '右']];

function eyeOpen() {
  var four = [null, null, null, null], more = [];
  if (!DK.s || EY.on) return;
  DK.s.cams.list.forEach(function (c) {
    var i = EYE_SEAT.map(function (x) { return x[0]; }).indexOf(c.seat);
    if (i < 0 || four[i]) more.push({id: c.id, name: c.name}); else four[i] = {id: c.id, name: EYE_SEAT[i][1]};
  });
  more.forEach(function (c) { var i = four.indexOf(null); if (i >= 0) four[i] = c; });
  var have = four.filter(Boolean);
  if (!have.length) return;
  EY = {on: true, list: four, big: have.length > 1 ? -1 : four.indexOf(have[0]), only: have.length === 1, say: four.map(function () { return '正在连接'; }), end: false, was: ''};
  document.body.dataset.eye = 1;
  $('#eye').innerHTML = '<header><button class="back" data-do="eyeClose">' + svg('back') + '</button><h1>看摄像头</h1></header>'
    + four.map(function (c, i) { return '<button class="ey" data-do="eyeTap:' + i + '"><span></span><b>' + esc(c ? c.name : '') + '</b></button>'; }).join('')
    + '<footer><p>画面有延迟，不能当后视镜用</p><div></div></footer>';
  eyePlace('open');
  eyePaint();
  skin();
}
function eyeClose() {
  if (!EY.on) return false;
  EY.on = false;
  delete document.body.dataset.eye;
  $('#eye').innerHTML = '';
  api('me/eye', {op: 'close'}, true);
  skin();
  DK.n = 0;
  if (on()) deckPull();
  return true;
}
/** 返回键：先从放大回到一起看，再退出来 */
function eyeBack() {
  if (!EY.on) return false;
  if (EY.big < 0 || EY.only) return eyeClose();
  EY.big = -1;
  eyePlace();
  return true;
}
function eyeIds() { return EY.list.map(function (c) { return c ? c.id : ''; }); }

/** 四个位置各画在哪：[x, y, 宽, 高]，网页里的像素。画面都是 4 比 3。竖着时放在中间，下面是按钮；横着时尽量占满高，按钮在两边 */
function eyeRects(w, h, u, have, big) {
  var g = 4, flat = w > h, side = flat ? 0.86 * u : 0, top = flat ? 0 : 0.66 * u, W1 = w - side * 2, H1 = h - top - (flat ? 0 : 1.24 * u), at = [], k, x, y, s, i, n = 0;
  if (big < 0) {
    k = Math.min((W1 - g) / 2, (H1 - g) / 1.5);
    x = side + (W1 - k * 2 - g) / 2;
    y = top + (H1 - k * 1.5 - g) / 2;
    for (i = 0; i < 4; i++) at.push([x + i % 2 * (k + g), y + (i >> 1) * (k * 0.75 + g), k, k * 0.75]);
  } else if (flat) {        // 大的靠左，别的在它右边竖着排，一样高
    k = Math.min(H1, (W1 - g / 9) * 9 / 16);
    s = (k - g * 2) / 3;
    x = side + (W1 - k * 16 / 9 - g / 9) / 2;
    y = top + (H1 - k) / 2;
    for (i = 0; i < 4; i++) at.push(i === big ? [x, y, k * 4 / 3, k] : have[i] ? [x + k * 4 / 3 + g, y + n++ * (s + g), s * 4 / 3, s] : null);
  } else {                  // 大的在上面，别的在它下面排一行，一样宽
    k = Math.min(W1, H1 - g / 2);
    s = (k - g * 2) / 3;
    x = (W1 - k) / 2;
    y = top + (H1 - k - g / 2) / 2;
    for (i = 0; i < 4; i++) at.push(i === big ? [x, y, k, k * 0.75] : have[i] ? [x + n++ * (s + g), y + k * 0.75 + g, s, s * 0.75] : null);
  }
  return at.map(function (r, i) { return have[i] && r ? r.map(function (v) { return Math.round(v * 10) / 10; }) : [0, 0, 0, 0]; });
}
/** 摆好四格，变了就告诉原生。op 空的是只挪地方 */
function eyePlace(op) {
  if (!EY.on) return;
  var w = innerWidth, flat = w > innerHeight, at = eyeRects(w, innerHeight, unit(), EY.list, EY.big), k = w + JSON.stringify(at), e = $('#eye');
  e.className = flat ? 'flat' : '';
  at.forEach(function (r, i) {
    var b = e.querySelectorAll('.ey')[i];
    b.style.cssText = r[2] ? 'left:' + r[0] + 'px;top:' + r[1] + 'px;width:' + r[2] + 'px;height:' + r[3] + 'px' : 'display:none';
    b.classList.toggle('big', i === EY.big);
  });
  put($('footer div', e), btn('eyeShot', '截图', '', 'shot') + btn('eyeTurn', flat ? '竖回来' : '横过来', '', 'turn'));
  if (op || k !== EY.was) api('me/eye', {op: op || 'place', list: eyeIds(), at: at, w: w}, true);
  EY.was = k;
}
function eyePaint() {
  $('#eye').querySelectorAll('.ey').forEach(function (e, i) {
    var t = EY.say[i];
    put($('span', e), t ? esc(t) + (EY.end ? '<br>点一下再试' : '') : '');
    e.classList.toggle('seen', !t);
  });
}
/** 原生说的：每个位置为什么没有画面，空的是有画面 */
window.__eye = function (o) { if (EY.on) { EY.say = o.say; EY.end = o.end; eyePaint(); } };
addEventListener('resize', function () { eyePlace(); });

var DeckDo = {
  deckAgain: function () { DK.bad = ''; deckShow(); deckPull(); },
  carSide: function (v) { S.deck.side = v === '1'; deckShow(); api('car/settings', {deck_side: S.deck.side}).then(refresh); },
  deckPage: function (v) { if (v && !DK.looks) return; DK.page = v; $('.scroll').scrollTop = 0; deckShow(); },
  deckLook: function (v) {
    var i = v.indexOf(':'), kind = v.slice(0, i), id = v.slice(i + 1), set = {};
    set[kind] = id;
    if (kind === 'theme') set.cluster = '';         // 选了整套主题，就不再用模板
    deckDo({act: 'web', set: set}, 'look');
  },
  castOn: function (id) { deckDo({act: 'project', out: id}, id); },
  castOff: function (id) { deckDo({act: 'stop', out: id}, id); },
  heat: function (v) { deckDo({act: 'steerHeat', on: v === '1'}, 'heat'); },
  heatDump: function () { deckDo({act: 'steerHeatDump'}, 'heat').then(function (d) { if (d.ok) toast('记下来了，再到「设置 → 上报问题」里发给作者'); }); },
  eyeOpen: eyeOpen, eyeClose: eyeClose,
  /** 没有画面的点一下马上再试，有画面的放大、缩回去 */
  eyeTap: function (i) {
    i = +i;
    if (EY.say[i]) { api('me/eye', {op: 'tap', list: eyeIds()}, true); return; }
    if (EY.only) return;
    EY.big = EY.big === i ? -1 : i;
    eyePlace();
  },
  eyeTurn: function () { api('me/eye', {op: 'turn'}); },
  eyeShot: function () { api('me/eye', {op: 'shot', only: EY.big, name: EY.big < 0 ? '一起看' : EY.list[EY.big].name}).then(function (d) { if (d.ok) toast('已存到手机相册'); }); }
};
