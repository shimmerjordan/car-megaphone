'use strict';
/*
 * 座舱：中控面板、仪表盘、HUD、行车影像。在「设置 → 仪表盘」打开以后才有，没打开时界面和以前一样。
 *
 * 打开后左上角多出「喊话 | 座舱」两格。换到座舱，右边整块是座舱自己的网页（cockpit/web 里的），装在一个 iframe 里，
 * 离开就拿掉，一点内存不占。那些网页和车机说话都经过这里：
 *   bridge(who)  取车上的数据、办事、要摄像头画面
 *   Mega         面板上的喊话、声浪、打开别的软件，用的是鸣野自己的功能
 */

/** 各页：编号、名字、图标、网页 */
var DECK = [['panel', '面板', 'panel', 'panel.html?'], ['cluster', '仪表', 'rev', 'center.html?page=cluster&'], ['hud', 'HUD', 'hud', 'center.html?page=hud&'],
  ['eyes', '影像', 'eye', 'center.html?page=eyes&'], ['set', '设置', 'setup', 'center.html?page=set&']];
/* at 在看哪一页；talk 喊话那边上次在哪一页；full 整屏；mark 那一页上次知道的样子；side 一打开要去哪一边；down 从什么时候起座舱没在运行 */
var DK = {at: 'panel', talk: 'talk', frame: null, full: false, mark: '', down: 0, side: (/[?&]side=(\w+)/.exec(location.search) || [])[1] || '', begun: false};

function deckOn() { return !!(S && S.deck && S.deck.on); }
function deckPage(id) { return DECK.filter(function (x) { return x[0] === id; })[0]; }

// ------------------------------------------------------------------ 换边

/** 左边那一列：最上面两格换边，下面是这一边的各页 */
function deckRail() {
  var on = deckOn(), deck = tab === 'deck';
  document.body.classList.toggle('duo', on);
  document.body.classList.toggle('deck', deck);
  document.body.classList.toggle('whole', deck && DK.full);
  put($('#side'), on ? '<button class="' + (deck ? '' : 'cur') + '" data-do="deckSide:talk">喊话</button><button class="' + (deck ? 'cur' : '') + '" data-do="deckSide:deck">座舱</button>' : '');
  put($('#decks'), deck ? DECK.map(function (x) { return '<button data-tab="deck:' + x[0] + '" class="' + (x[0] === DK.at ? 'cur' : '') + '">' + svg(x[2]) + x[1] + '</button>'; }).join('') : '');
}

function deckSide(v) {
  if (v === 'deck' ? tab === 'deck' : tab !== 'deck') return;
  if (v !== 'deck') return go(DK.talk);
  if (deckOn()) go('deck');
}
/** 从外面来的：悬浮球、副屏的通知、系统里的图标 */
window.goSide = function (v) { if (S) deckSide(v === 'cockpit' ? 'deck' : 'talk'); else DK.side = v; };

/** 每次刷新都叫。刚打开：回到上次的那一边。开着、但说明改过了没看的，先看。@return true = 正在看 */
function deckFirst() {
  if (sheetKind === 'deck') return true;
  if (S.deck.want && !S.deck.read && !sheetPaint && !GD.on && !press) { deckAskSheet(); return true; }
  if (!DK.begun) { DK.begun = true; if (deckOn() && (DK.side ? DK.side === 'cockpit' : S.deck.side)) deckSide('deck'); }
  return false;
}

function deckGo(id) {
  if (!deckOn() || !deckPage(id)) return;
  DK.at = id;
  if (tab !== 'deck') return go('deck');
  at('deck:' + id);
  deckLoad();
  paint();
}

/** 告诉车机在看哪一边：悬浮球放哪里、背景的视频停不停、摄像头和数据要不要 */
function deckSay() {
  var deck = tab === 'deck', rail = $('#rail').getBoundingClientRect().width;
  api('deck', {op: 'side', on: deck, cover: deck && DK.at !== 'eyes', edge: deck && !DK.full ? Math.round(rail * devicePixelRatio) : 0});
}

function deckFull(yes) {
  yes = !!yes && tab === 'deck';
  if (DK.full === yes) return;
  DK.full = yes;
  api('deck', {op: 'full', on: yes});
  deckRail();
  deckSay();
}

/* 装进 ui.js 的 V 里 */
var DeckPage = {
  open: function () {
    $('#view').innerHTML = '<div class="dk"><div class="wait"></div><div class="down"></div></div>';
    DK.down = 0;
    deckSay();
    deckLoad();
  },
  paint: function () {
    if (!deckOn()) return go(DK.talk);              // 在别处关掉了
    deckNews();
    deckDown();
  },
  timer: deckDown,
  leave: function () {
    DK.full = false;
    deckDrop();
    deckSay();
  }
};

/** 换一页：旧的整个拿掉，它的画布、定时器、图片跟着就没了 */
function deckLoad() {
  deckDrop();
  var p = deckPage(DK.at), f = document.createElement('iframe'), at = DK.at;
  f.setAttribute('allowtransparency', 'true');
  f.src = '/web/' + p[3] + 'in=1&dark=' + (S.dark ? 1 : 0) + '&v=' + encodeURIComponent(S.deck.ver || '');
  f.onload = function () { if (DK.frame === f) { f.className = 'on'; $('.dk').classList.add('seen'); deckNews(true); } };
  DK.frame = f;
  DK.dark = S.dark;
  put($('.dk .wait'), '<i class="spin"></i>');
  $('.dk').appendChild(f);
  if (at !== 'eyes') H.eyes('[]');
}
function deckDrop() {
  var f = DK.frame;
  if (!f) return;
  DK.frame = null;
  DK.mark = '';
  H.eyes('[]');
  try { if (f.contentWindow.panelHold) f.contentWindow.panelHold(true); } catch (e) { }
  f.src = 'about:blank';
  f.remove();
}
function deckWin() { try { return DK.frame && DK.frame.contentWindow; } catch (e) { return null; } }

/** 鸣野这边变了（开始喊话、换了深浅色），页面要是关心就告诉它 */
function deckNews(force) {
  var w = deckWin(), m;
  if (!w) return;
  if (S.dark !== DK.dark) { DK.dark = S.dark; if (w.setDark) w.setDark(S.dark); }
  m = JSON.stringify([Mega.now(), Mega.revNow(), S.quick, DK.full, S.deck.up]);
  if (m === DK.mark && !force) return;
  DK.mark = m;
  if (w.megaChanged) w.megaChanged();
}

/** 座舱的进程没起来：说一声，别让人对着一屏空数字。平常启动要几秒，先等一等 */
var DOWN_MS = 8000;
function deckDown() {
  var el = $('.dk .down');
  if (!el) return;
  DK.down = S.deck.up ? 0 : DK.down || Date.now();
  put(el, !DK.down || !S.deck.worn && Date.now() - DK.down < DOWN_MS ? ''
    : '<div class="b">座舱没有启动，现在没有数据</div><div class="d">' + (S.deck.worn ? '连着几次没能启动。喊话不受影响' : '正在再试') + '</div>'
      + (S.deck.worn ? '<div class="row">' + btn('deckAgain', '再试一次', 'hi') + btn('page:bug', '上报问题') + '</div>' : ''));
}

/** 座舱里 slot 那一格摄像头为什么没有画面，空的是有了 */
window.deckEye = function (slot, text) { var w = deckWin(); if (w && w.eyeSaid) w.eyeSaid(slot, text); };

/** 返回键：先让座舱的页面关它自己的弹层，再退出整屏，再回面板 */
function deckBack() {
  if (tab !== 'deck') return false;
  var w = deckWin();
  try { if (w && w.goBack && w.goBack()) return true; } catch (e) { }
  if (DK.full) { deckFull(false); return true; }
  if (DK.at !== 'panel') { deckGo('panel'); return true; }
  return false;
}

// ------------------------------------------------------------------ 座舱的页面和车机说话

window.bridge = function (who) {
  return {
    pull: function (seq) { return H.pull(seq); },
    /** 答复由 window.got(n, 结果) 送回去；那一页已经走了就算了 */
    ask: function (n, text) {
      var f = DK.frame;
      deckAsk(JSON.parse(text)).then(function (d) { var w = f === DK.frame && deckWin(); if (w && w.got) w.got(n, d); });
    },
    /** 位置按那一页自己的坐标给，换成这个窗口里的像素 */
    eyes: function (json) {
      if (!DK.frame) return;
      var r = DK.frame.getBoundingClientRect(), k = devicePixelRatio;
      H.eyes(JSON.stringify(JSON.parse(json).map(function (q) {
        return {slot: q.slot, seat: q.seat || '', view: q.view || '', x: Math.round((r.left + q.x) * k), y: Math.round((r.top + q.y) * k), w: Math.round(q.w * k), h: Math.round(q.h * k)};
      })));
    },
    log: function (t) { console.log('座舱 ' + who + '：' + t); }
  };
};
/** 出错不用鸣野的提示条，交给那一页自己说 */
function deckAsk(o) {
  return new Promise(function (done) {
    var id = ++callId, r = JSON.parse(H.call(JSON.stringify({id: id, path: '/api/cockpit', body: o})));
    if (r.sync) done(r.data); else waiting[id] = done;
  });
}

/** 面板上用的鸣野功能 */
var Mega = window.Mega = {
  /** 常用的几句在前面 */
  phrases: function () {
    return (SAY.list.length ? Promise.resolve() : pullSay()).then(function () {
      var have = quickRefs();
      return S.quick.concat(SAY.list.filter(function (x) { return x.group && have.indexOf('say:' + x.id) < 0; }).map(function (x) { return {ref: 'say:' + x.id, name: x.name, text: x.text || ''}; }));
    });
  },
  say: function (ref) { return api('play', {ref: ref}).then(refresh); },
  stop: function () { return api('stop', {sound: true}).then(refresh); },
  /** 按住喊话，松手结束。录音试听要在喊话那一边挑 */
  hold: function (on) {
    if (S.shout_mode === 'rec') { if (on) go('talk'); return Promise.resolve(); }
    return api(on ? 'talk/start' : 'talk/stop').then(refresh);
  },
  now: function () {
    var t = S.talk, j = S.now;
    return {busy: t.on ? 'talk' : j ? 'play' : '', name: t.on ? t.deferred ? '正在录' : '正在喊话' : j ? j.label : '', ref: j ? j.id : '', outside: !S.sandbox && !S.noext && (!!j || t.on && !t.deferred)};
  },
  rev: function (on) { return api('rev', {op: on ? 'start' : 'stop'}).then(refresh); },
  revNow: function () { var r = S.rev; return {on: r.on, name: r.name, where: r.where || (r.out ? 'out' : 'in')}; },
  apps: function () { return api('deck', {op: 'apps'}).then(function (d) { return d.apps || []; }); },
  open: function (id) { return api('deck', {op: 'open', id: id}); },
  /** 缺一项系统权限，去给：place 定位、song 读歌名、heat 方向盘加热、store 存储、overlay 悬浮窗 */
  perm: function (id) { return api('permission', {id: id}); },
  full: deckFull,
  isFull: function () { return DK.full; },
  /** 能不能直接把日志发给作者，自己编译的不能 */
  tell: function () { return !!(U && U.tell); },
  /** 换页。bug 是喊话那边「设置」里的上报问题 */
  go: function (v) { if (v === 'bug') { go('setup'); Do.page('bug'); } else if (v === 'talk') deckSide('talk'); else deckGo(v); }
};

// ------------------------------------------------------------------ 设置里的「仪表盘」

/** 说清楚三件事：它不是仪表、可能会卡、看后果由谁担。改了意思要把 TalkHost.COCKPIT_TERMS 加一，用过的人会再看一遍 */
var DECK_TERMS = [
  ['它不是原车仪表', '车速、转速、水温、胎压这些是从车机里读来的，可能晚、可能错、也可能停住不动。开车时一律以原车仪表、原车报警和实际路况为准。'],
  ['它可能会卡住、黑屏、闪退', '画面和数据随时可能停住。发现不对，马上收回画面，不要再看它。'],
  ['摄像头画面不能代替后视镜', '画面有延迟，也可能突然没有。变道、倒车要看后视镜，并转头确认。'],
  ['停好车再设置', '行驶中不要操作，也不要让屏幕分散注意力。'],
  ['车机可能变慢', '它要用车机的处理器、显卡和内存。觉得变卡了，就回到这里关掉。']
];
var DECK_DUTY = '本功能仅供学习和试用，自愿打开。因使用它造成的事故、违章、车辆损坏和其他损失，都由使用者自己承担，作者和贡献者不承担责任。';

function deckTerms() {
  return '<div class="terms">' + DECK_TERMS.concat([['后果由使用者承担', DECK_DUTY]]).map(function (x, i) { return '<div class="term"><div class="t">' + (i + 1) + '. ' + x[0] + '</div><div class="d">' + x[1] + '</div></div>'; }).join('') + '</div>';
}

/** 打开前要看完。先等几秒，按钮才能点 */
var deckLeft = 0;
function deckAskSheet() {
  deckLeft = 8;
  sheet('打开仪表盘前，请看完', function () {
    return deckTerms() + '<div class="foot">' + btn('deckNo', '不打开') + '<button class="btn hi" data-do="deckYes"' + (deckLeft ? ' disabled' : '') + '>' + (deckLeft ? '请看完，' + deckLeft + ' 秒' : '看完了，风险我自己承担') + '</button></div>';
  }, 1000, 'wide');
  sheetKind = 'deck';
  sheetTick = function () { if (deckLeft) { deckLeft--; sheetPaint(); } };
}

function deckSet() {
  var d = S.deck, on = d.want;
  return (d.can === 'os' ? line('这台车机用不了', '需要安卓 9 或更高的系统')
    : line('启用仪表盘功能', on ? d.can ? '还差一步：重新安装一次' : '左上角可以在「喊话」和「座舱」之间切换' : '中控面板、仪表盘、HUD、行车影像', sw('deckTurn', on)))
    + (d.old && d.can !== 'os' ? line('请卸载旧的「座舱工坊」', '它的功能已经合并到鸣野。两个一起开会抢仪表屏，也更卡', btn('deckOld', '去卸载', 'hi')) : '')
    + (on && d.can === 'again' ? line('重新安装', '现在装着的安装包还没有这项功能，覆盖安装一次就好，设置都保留', btn('autoAgain:deck', '重新安装', 'hi')) : '')
    + (on && !d.can ? line('座舱', d.up ? '正在运行' : '没有运行，打开座舱或投屏时自动启动', btn('deckSide:deck', '打开', 'hi')) + line('系统权限', '用到哪项才要哪项', btn('page:perm', '查看')) : '')
    + line('怎么用', '投屏、HUD、摄像头、歌词、方向盘加热', btn('deckHelp', '查看'))
    + '<div class="sub">使用前请知道</div>' + deckTerms();
}

var DeckDo = {
  deckSide: deckSide,
  deckHelp: function () { faqShow('仪表盘功能'); },
  deckTurn: function (v) {
    if (v === '1' && S.deck.old) return sheet('先卸载「座舱工坊」', function () {
      return '<p class="para">车机里还装着旧的「座舱工坊」，它的功能已经合并到鸣野。两个一起开会抢仪表屏，也更卡。</p><div class="foot">' + btn('deckOld', '去卸载', 'hi') + btn('deckAnyway', '已经卸载，继续') + '</div>';
    });
    if (v === '1') return deckAskSheet();
    api('deck', {op: 'turn', on: false}).then(function () { toast('仪表盘已关闭，画面已收回'); refresh(); });
  },
  deckOld: function () { api('deck', {op: 'old'}); },
  deckAgain: function () { DK.down = Date.now(); S.deck.worn = false; deckDown(); api('deck', {op: 'again'}).then(refresh); },
  /** 刚在系统里卸掉的，软件过几秒才知道 */
  deckAnyway: function () { refresh().then(function () { if (S.deck.old) toast('还装着，请先卸载'); else deckAskSheet(); }); },
  deckNo: function () { closeSheet(); if (S.deck.want) api('deck', {op: 'turn', on: false}).then(refresh); },
  deckYes: function () {
    if (deckLeft) return;
    api('deck', {op: 'turn', on: true, sure: true}).then(function (d) {
      closeSheet();
      PM = null;                                  // 多了几项要用的权限
      PMS.asked = false;
      refresh().then(function () { if (d.ok && !d.deck.can) toast('左上角可以换到「座舱」'); });
    });
  }
};
