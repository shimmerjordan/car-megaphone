'use strict';
/*
 * 座舱：中控面板、仪表盘、HUD、行车影像。在「设置 → 仪表盘」打开以后才有，没打开时界面和以前一样。
 *
 * 打开后左上角多出「喊话 | 座舱」两格。换到座舱，右边整块是座舱自己的网页（cockpit/web 里的），一页一个 iframe。
 * 换走的页先留着：不显示、不更新、不占摄像头，换回来马上就有；过一会儿没人回来看就整个拿掉，内存跟着还回去。
 * 那些网页和车机说话都经过这里：
 *   bridge(who, window)  取车上的数据、办事、要摄像头画面
 *   Mega                 面板上的喊话、声浪、打开别的软件，用的是鸣野自己的功能
 */

/** 各页：编号、名字、图标、网页 */
var DECK = [['panel', '面板', 'panel', 'panel.html?'], ['cluster', '仪表', 'rev', 'center.html?page=cluster&'], ['hud', 'HUD', 'hud', 'center.html?page=hud&'],
  ['eyes', '影像', 'eye', 'center.html?page=eyes&'], ['set', '设置', 'setup', 'center.html?page=set&']];
/* at 在看哪一页；talk 喊话那边上次在哪一页；frame 正看着的 iframe，kept 换走了先留着的那些；full 整屏；side 一打开要去哪一边；down 从什么时候起座舱没在运行。
   ball 上次说的时候悬浮球开着没有；item 要直接打开「设置」里的哪一项，home 是从喊话那边的设置来的，返回键回那里。
   iframe 上记着：page 是哪一页，ok 画出来了，bad 出过错，came 文件都读完了，dark、mark 它知道的深浅色和鸣野那边的样子，left 什么时候换走的 */
var DK = {at: 'panel', talk: 'talk', frame: null, kept: [], full: false, down: 0, side: (/[?&]side=(\w+)/.exec(location.search) || [])[1] || '', begun: false};

function deckOn() { return !!(S && S.deck && S.deck.on); }
function deckPage(id) { return DECK.filter(function (x) { return x[0] === id; })[0]; }

// ------------------------------------------------------------------ 换边

/** 左边那一列：最上面两格换边，下面是这一边的各页 */
function deckRail() {
  var on = deckOn(), deck = tab === 'deck';
  document.body.classList.toggle('duo', on);
  document.body.classList.toggle('deck', deck);
  document.body.classList.toggle('whole', deck && DK.full);
  document.body.classList.toggle('ball', deckBall());
  if (!on && DK.kept.length) deckAge(true);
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
  DK.home = false;
  DK.at = id;
  if (tab !== 'deck') return go('deck');
  at('deck:' + id);
  deckLoad();
  paint();
}

/** 座舱「设置」里常用的几项，喊话那边的「设置 → 通用」也放一份 */
function deckOften() {
  return deckOn() ? line('常用功能', '和「座舱 → 设置」里的一样', [['heat', '方向盘加热'], ['media', '图片和视频'], ['files', '文件']].map(function (x) { return btn('deckItem:' + x[0], x[1]); }).join('')) : '';
}

/** 悬浮球开着没有。关着就不给它留地方 */
function deckBall() { return deckOn() && S.deck.ball !== false; }

/** 悬浮球停在哪一块：左边那一列空着的地方；整屏时没有那一列，是那一页自己留的。[左, 上, 宽, 高]，按这个窗口的像素 */
function deckBay() {
  var w = DK.full && deckWin(), f = w ? DK.frame.getBoundingClientRect() : {left: 0, top: 0}, b = (w || window).document.querySelector('.bay'), r = b && b.getBoundingClientRect();
  return r && r.width ? [f.left + r.left, f.top + r.top, r.width, r.height].map(function (v) { return Math.round(v * devicePixelRatio); }) : null;
}
/** 正看着的那一页在不在整屏：整屏、球又开着，它就给球留一块地方 */
function deckWhole() { try { deckWin().document.documentElement.classList.toggle('whole', DK.full && deckBall()); } catch (e) { /* 没有页，或者那一页刚开始打开，里面还是空的 */ } }

/** 告诉车机在看哪一边：悬浮球停在哪里、背景的视频停不停、数据要不要 */
function deckSay() {
  DK.ball = deckBall();
  var deck = tab === 'deck', rail = $('#rail').getBoundingClientRect().width;
  api('deck', {op: 'side', on: deck, edge: deck && !DK.full ? Math.round(rail * devicePixelRatio) : 0, bay: deck ? deckBay() : null});
}
/* 系统的栏收起、出来以后窗口变了大小，球的位置要重新量。里面那一页可能慢一步才排好，过一会儿再量一次 */
var bayT = 0;
addEventListener('resize', function () { clearTimeout(bayT); if (tab === 'deck') bayT = setTimeout(function () { deckSay(); bayT = setTimeout(deckSay, 200); }, 30); });

function deckFull(yes) {
  yes = !!yes && tab === 'deck';
  if (DK.full === yes) return;
  DK.full = yes;
  api('deck', {op: 'full', on: yes});
  deckRail();
  deckWhole();
  clearTimeout(bayT);
  bayT = setTimeout(deckSay, 30);                                     // 编辑画面的那一层这时才放上去
}

/* 装进 ui.js 的 V 里 */
var DeckPage = {
  open: function () {
    $('#view').innerHTML = '';
    DK.down = 0;
    deckRail();                                                       // 先排好左边那一列，再量球停在哪里
    deckSay();
    deckLoad();
  },
  paint: function () {
    if (!deckOn()) return go(DK.talk);              // 在别处关掉了
    if (DK.ball !== deckBall()) { deckWhole(); deckSay(); }          // 在手机上开、关了悬浮球
    deckNews();
    deckDown();
  },
  timer: deckDown,
  leave: function () {
    DK.full = DK.home = false;
    deckWhole();
    deckRest();
    DK.kept.forEach(function (f) { f.left = Date.now(); });
    deckSay();
  }
};

/** 放那些页的一块，盖在右边。第一次去座舱才有。它不在 #view 里面：iframe 一挪地方就会从头打开 */
function deckBox() {
  var b = $('.dk');
  if (b) return b;
  b = document.createElement('div');
  b.className = 'dk';
  b.innerHTML = '<div class="wait"><i class="spin"></i></div><div class="down"></div>';
  return document.body.insertBefore(b, $('#show'));
}

/** 换一页。还留着的接着看，没有的才从头打开。正在打开的就等它：又点了一下也从头来的话，点得越急开得越慢 */
function deckLoad() {
  var f = DK.frame, item = DK.item, had;
  DK.item = '';
  if (f && f.page === DK.at && !f.bad && (f.ok || !f.came)) return;
  had = deckKept(DK.at);
  if (had) DK.kept.splice(DK.kept.indexOf(had), 1);
  if (had && item && !had.ok) { deckDrop(had); had = null; }          // 还没画出来的，不知道要去哪一项
  deckRest();
  f = DK.frame = had || deckMake(DK.at, item);
  deckBox().classList.toggle('seen', !!f.ok);
  if (!f.ok) return;                                                  // 画好了它会说
  f.className = 'on';
  f.contentWindow.panelHold(false);
  if (item) f.contentWindow.go(item);
  deckNews(true);
}
function deckKept(id) { return DK.kept.filter(function (f) { return f.page === id; })[0]; }
function deckMake(id, item) {
  var f = document.createElement('iframe');
  f.page = id;
  f.dark = S.dark;
  f.mark = deckMark();
  f.setAttribute('allowtransparency', 'true');
  f.src = '/web/' + deckPage(id)[3] + (item ? 'at=' + item + '&' : '') + 'in=1&dark=' + (S.dark ? 1 : 0) + '&v=' + encodeURIComponent(S.deck.ver || '');
  f.onload = function () { f.came = true; deckShow(f); };
  return deckBox().appendChild(f);
}
/* 手指一按到页签上就先备着，松手时已经好了一截：留着的那页先去要新数，没有的先打开。最后没点成也不要紧，过一分钟就拿掉 */
document.addEventListener('pointerdown', function (e) {
  var b = e.target.closest && e.target.closest('[data-tab^="deck:"],[data-do="deckSide:deck"]'), id, f;
  if (!b || !deckOn()) return;
  id = b.dataset.tab ? b.dataset.tab.slice(5) : DK.at;
  if (DK.frame && DK.frame.page === id) return;
  f = deckKept(id);
  if (f) { if (f.ok && f.contentWindow.warm) f.contentWindow.warm(); return; }
  f = deckMake(id);
  f.left = Date.now();
  DK.kept.push(f);
  deckAge();
});
/** 露出来。那一页说自己画好了就露，不等它里面的大图、小图都到齐；一直没说的，全部打开完了也露 */
function deckShow(f) {
  if (DK.frame !== f || f.className) return;
  f.className = 'on';
  deckBox().classList.add('seen');
  deckNews();
}
/** 正看着的收起来。还没画出来的、出过错的不留，下次从头打开 */
function deckRest() {
  var f = DK.frame, keep = false;
  if (!f) return;
  try { keep = f.contentWindow.panelHold(true) && f.ok && !f.bad && deckOn(); } catch (e) { /* 它的脚本还没到 */ }
  H.eyes('[]');
  DK.frame = null;
  f.className = '';
  f.left = Date.now();
  if (keep) DK.kept.push(f); else deckDrop(f);
  deckAge();
}
/** 整个拿掉，它的画布、定时器、图片跟着就没了 */
function deckDrop(f) { f.src = 'about:blank'; f.remove(); }

/** 留着的页：在座舱里时面板一直留着，别的最多两页、一分钟。all 是一页都不留：界面不在前面了，内存紧张，或者座舱关掉了 */
var KEEP_MS = 60000, KEEP_MAX = 2;
function deckAge(all) {
  var now = Date.now(), n = 0;
  DK.kept = DK.kept.reverse().filter(function (f) {                  // 刚换走的在前
    var main = f.page === 'panel';
    if (!all && (main && tab === 'deck' || now - f.left < KEEP_MS && (main || ++n <= KEEP_MAX))) return true;
    deckDrop(f);
    return false;
  }).reverse();
}
setInterval(function () { if (DK.kept.length) deckAge(); }, 5000);
document.addEventListener('visibilitychange', function () { if (document.hidden) { deckAge(true); DK.down = 0; } });
/** 车机说内存不够了 */
window.deckTrim = function () { deckAge(true); };

function deckMark() { return JSON.stringify([Mega.now(), Mega.revNow(), S.quick, DK.full, S.deck.up, S.phone.on, S.phone.peer, S.phone.open]); }
function deckWin() { try { return DK.frame && DK.frame.contentWindow; } catch (e) { return null; } }

/** 鸣野这边变了（开始喊话、换了深浅色），正看着的那一页要是关心就告诉它 */
function deckNews(force) {
  var f = DK.frame, w = deckWin(), m = deckMark();
  if (!w || !f.ok) return;
  if (S.dark !== f.dark) { f.dark = S.dark; if (w.setDark) w.setDark(S.dark); }
  if (m === f.mark && !force) return;
  f.mark = m;
  if (w.megaChanged) w.megaChanged();
}

/** 座舱的进程没起来：说一声，别让人对着一屏空数字。平常启动要几秒，先等一等；去了别处它会歇着，回来从头等 */
var DOWN_MS = 8000;
function deckDown() {
  var el = $('.dk .down');
  if (!el) return;
  DK.down = S.deck.up || document.hidden ? 0 : DK.down || Date.now();
  put(el, !DK.down || !S.deck.worn && Date.now() - DK.down < DOWN_MS ? ''
    : '<div class="b">座舱没有启动，现在没有数据</div><div class="d">' + (S.deck.worn ? '连着几次没能启动。喊话不受影响' : '正在再试') + '</div>'
      + (S.deck.worn ? '<div class="row">' + btn('deckAgain', '再试一次', 'hi') + btn('page:bug', '上报问题') + '</div>' : ''));
}

/** 座舱里 slot 那一格摄像头为什么没有画面，空的是有了 */
window.deckEye = function (slot, text) { var w = deckWin(); if (w && w.eyeSaid) w.eyeSaid(slot, text); };

/** 返回键：先让座舱的页面关它自己的弹层，再退出整屏，再回来的地方，再回面板 */
function deckBack() {
  if (tab !== 'deck') return false;
  var w = deckWin();
  try { if (w && w.goBack && w.goBack()) return true; } catch (e) { }
  if (DK.full) { deckFull(false); return true; }
  if (DK.home) { deckSide('talk'); return true; }
  if (DK.at !== 'panel') { deckGo('panel'); return true; }
  return false;
}

// ------------------------------------------------------------------ 座舱的页面和车机说话

/** win 是来要的那一页自己的 window */
window.bridge = function (who, win) {
  function mine() { return DK.kept.concat(DK.frame || []).filter(function (f) { return f.contentWindow === win; })[0]; }
  return {
    pull: function (seq) { return H.pull(seq); },
    /** 答复由 window.got(n, 结果) 送回去；那一页已经拿掉了就算了 */
    ask: function (n, text) { deckAsk(JSON.parse(text)).then(function (d) { if (mine() && win.got) win.got(n, d); }); },
    /** 位置按那一页自己的坐标给，换成这个窗口里的像素。只听正看着的那一页的 */
    eyes: function (json) {
      var f = mine();
      if (!f || f !== DK.frame) return;
      var r = f.getBoundingClientRect(), k = devicePixelRatio;
      H.eyes(JSON.stringify(JSON.parse(json).map(function (q) {
        return {slot: q.slot, seat: q.seat || '', view: q.view || '', x: Math.round((r.left + q.x) * k), y: Math.round((r.top + q.y) * k), w: Math.round(q.w * k), h: Math.round(q.h * k)};
      })));
    },
    /** 这一页画出来了。先备着的那种，没人在看就停住 */
    ready: function () { var f = mine(); if (!f || f.ok) return; f.ok = true; if (f === DK.frame) deckShow(f); else win.panelHold(true); },
    log: function (t) { console.log('座舱 ' + who + '：' + t); },
    /** 这一页出了错：记下来，换走就不留了 */
    bad: function (t) { var f = mine(); if (f) f.bad = true; this.log(t); }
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
  /** 高德车机版：to 是 home 回家、work 去公司，空的只是打开。它收到了却没露面，就把它打开 */
  map: function (to) {
    return api('deck', {op: 'map', to: to}).then(function (d) { if (to && !d.error) setTimeout(function () { if (!document.hidden && tab === 'deck' && DK.at === 'panel') api('deck', {op: 'map', to: ''}); }, 2500); return d; });
  },
  /** 缺一项系统权限，去给：place 定位、song 读歌名、heat 方向盘加热、store 存储、overlay 悬浮窗 */
  perm: function (id) { return api('permission', {id: id}); },
  full: deckFull,
  isFull: function () { return DK.full; },
  /** 手机连接，和喊话那边的「设置 → 手机」是同一份。list 是允许过的手机，先 phoneDo('') 问一次才有 */
  phone: function () { var p = S.phone; return {on: p.on, peer: p.peer, open: p.open, list: U ? U.phone.list : []}; },
  /** on、off 允许不允许手机连接；qr、in 显示二维码，装手机端、网页传文件；别的见 Do.phoneOp */
  phoneDo: function (op) {
    var i = op.indexOf(':');
    if (op === 'qr' || op === 'in') return Promise.resolve(phoneSheet(op));
    return (!op ? Promise.resolve() : op === 'on' || op === 'off' ? api('settings', {phone: op === 'on'}) : api('phone', {op: i < 0 ? op : op.slice(0, i), id: i < 0 ? '' : op.slice(i + 1)})).then(refresh).then(pullSetup);
  },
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
  deckItem: function (id) { if (!deckOn()) return; DK.item = id; deckGo('set'); DK.home = true; },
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
