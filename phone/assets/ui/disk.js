'use strict';
/*
 * 「文件」页，座舱开着时的样子：整个车机存储和 U 盘都能看，能删、改名、复制、移动、新建文件夹，能传到正看着的文件夹，能取回手机。
 * 删、复制、移动都在车机那边做（座舱核心的 FileDesk），这里只说是哪几个；传内容还是「文件」原来那条路（me/send、me/get）。
 * 座舱没开、整个存储看不了时，用的是 ui.js 里原来那一页，只有 Download；每次进来都再问一次整个存储。
 */

/**
 * root、path = 正看着哪个文件夹；list = 里面有什么，还没读到是 null；bad = 读不了是为什么；pick = 选中的名字；one = 弹层里正在说的那一个；clip = 正要复制、移动的；
 * by = 怎么排；job = 车机正在做的事；told = 哪一件的结果已经说过了；off = 整个存储看不了是为什么，空的是能看；then = 弹层里点了确定以后做什么；tops = 各个文件夹滑到哪了
 */
var BX = {root: 'disk', path: 'Download', list: null, roots: [], bad: '', pick: {}, one: '', clip: null, by: 0, most: 200, job: null, told: 0, sent: 0, no: 0, busy: '', off: '', then: null, to: null, tops: {}, was: false};
var BOX_BY = [['按时间排', function (a, b) { return b.at - a.at; }], ['按名字排', function (a, b) { return a.name.localeCompare(b.name, 'zh'); }], ['按大小排', function (a, b) { return b.size - a.size; }]];

function boxHas() { return deckHas() && !BX.off; }
function boxFresh() { BX.list = BX.clip = BX.job = null; BX.pick = {}; BX.off = BX.bad = BX.busy = ''; BX.roots = []; BX.tops = {}; }
/** 刚往 Download 里传了东西，回到那里去看 */
function boxHome() { boxFresh(); BX.root = 'disk'; BX.path = 'Download'; }
function boxShow() { if (tab === 'file' && Q) V.file.paint(); }
function boxAsk(what, o, quiet) { return api('car/deck', Object.assign({act: 'files', 'do': what}, o), quiet); }

function boxRoot() { return BX.roots.filter(function (r) { return r.id === BX.root; })[0] || {name: '', write: false, free: 0, all: 0}; }
function boxIn(name) { return (BX.path ? BX.path + '/' : '') + name; }
function boxOut() { return BX.path.split('/').slice(0, -1).join('/'); }
/** 这里能不能改。Android 那个文件夹是系统和各个应用用的，只能看 */
function boxCan() { return boxRoot().write && !(BX.root === 'disk' && /^android(\/|$)/i.test(BX.path)); }
/** 要动的是哪几个：弹层里正在说的那个，或者选中的 */
function boxPicked() { return BX.one ? [BX.one] : Object.keys(BX.pick); }
function boxItem(n) { return (BX.list || []).filter(function (q) { return q.n === +n; })[0]; }
function boxWhen(t) { var d = new Date(t), y = d.getFullYear(); return (y === new Date().getFullYear() ? '' : y + ' 年 ') + when(t); }

/** 打开一个文件夹。还是这一个的话就是重新读一遍，原来的先留着 */
function boxGo(root, path) {
  var box = tab === 'file' && $('.scroll'), same = root === BX.root && path === BX.path;
  if (!same) {
    if (box) BX.tops[BX.root + '/' + BX.path] = box.scrollTop;
    BX.root = root; BX.path = path; BX.list = null; BX.most = 200; BX.pick = {};
  }
  BX.bad = '';
  boxShow();
  return boxAsk('list', {root: root, path: path}, true).then(function (d) {
    if (BX.root !== root || BX.path !== path || !on()) return null;
    var first = !BX.list;
    if (d.ok) {
      BX.roots = d.roots;
      BX.list = d.items.map(function (q) { q.n = ++BX.no; return q; });
      Object.keys(BX.pick).forEach(function (n) { if (!BX.list.some(function (q) { return q.name === n; })) delete BX.pick[n]; });
    } else { BX.list = []; BX.bad = d.error || '文件夹打不开'; }
    boxShow();
    if (first && box) box.scrollTop = BX.tops[root + '/' + path] || 0;
    return d;
  });
}
function boxAgain() { return boxGo(BX.root, BX.path); }
/** 进这一页：接着上次的文件夹，第一次是 Download，和以前一样。文件夹不在了、U 盘拔了就退到最外面；整个存储都看不了，就用原来那一页 */
function boxEnter() {
  var ways = [[BX.root, ''], ['disk', '']];
  BX.sent = boxUps();
  boxJob(true);
  boxAgain().then(function next(d) {
    if (!d || d.ok) return;
    if (ways.length && !d.down) { var w = ways.shift(); return boxGo(w[0], w[1]).then(next); }
    BX.off = d.error || '没问到，再试一次';
    if (tab === 'file') { V.file.open(true); paint(); }
  });
}
/** 传完的有几个 */
function boxUps() { return Q.jobs.filter(function (j) { return j.up && j.state === 'ok'; }).length; }

// ------------------------------------------------------------------ 画

function boxRow(q) {
  var yes = BX.pick[q.name], ext = (/\.([a-z0-9]{1,4})$/i.exec(q.name) || ['', ''])[1].toUpperCase();
  return '<div class="row' + (yes ? ' cur' : '') + '"><div class="ic">' + (q.dir ? svg('file') : '<b>' + ext + '</b>') + '</div><div data-do="boxOpen:' + q.n + '"' + (BX.clip ? '' : ' data-hold="boxPick:' + q.n + '"') + '><div class="t cut">' + esc(q.name) + '</div><div class="d">' + boxWhen(q.at) + (q.dir ? '' : '，' + mb(q.size)) + '</div></div>'
    + (BX.clip ? '' : '<button class="ck' + (yes ? ' on' : '') + '" data-do="boxPick:' + q.n + '"><i>' + svg('tick') + '</i></button>') + '</div>';
}
/** 底下那一条：车机正在做的事、要放到哪里、选中了几个 */
function boxBar() {
  var j = BX.job, n = Object.keys(BX.pick).length, can = boxCan(), part = j && j.total ? Math.min(100, Math.floor(j.done * 100 / j.total)) : 0;
  function line(t, d, ctl) { return '<div><div class="tx"><div class="t cut">' + t + '</div>' + (d ? '<div class="d cut">' + d + '</div>' : '') + '</div>' + ctl + '</div>'; }
  if (BX.busy) return line('<i class="spin"></i>' + BX.busy, '', '');
  if (j) return line('正在' + esc(j.what) + ' ' + part + '%', esc(j.name), btn('boxStop', '停下')) + '<div class="prog"><i style="width:' + part + '%"></i></div>';
  if (BX.clip) return line((BX.clip.move ? '移动 ' : '复制 ') + BX.clip.paths.length + ' 个到哪里？', can ? '先打开要放的文件夹' : '这里放不了，换个文件夹', btn('boxDrop', '取消') + (can ? btn('boxPut', '放这里', 'hi') : ''));
  if (!n) return '';
  var dirs = BX.list && BX.list.some(function (q) { return q.dir && BX.pick[q.name]; });
  return line('选了 ' + n + ' 个', '', (BX.list && n < BX.list.length ? btn('boxAll', '全选') : '') + btn('boxNone', '取消'))
    + '<div class="all">' + (dirs ? '' : btn('boxGet', '存到手机')) + btn('boxCopy', '复制') + (can ? btn('boxMove', '移动') + (n === 1 ? btn('boxName', '改名') : '') + btn('boxKill', '删除') : '') + '</div>';
}
function boxPaint() {
  var R = boxRoot(), way = BX.path ? BX.path.split('/') : [], can = boxCan(), l = BX.list, by = BOX_BY[BX.by], up = boxUps(), more = up > BX.sent;
  BX.sent = up;
  if (more) boxAgain();          // 又传完一个
  put($('.head'), (way.length ? '<button class="back" data-do="boxUp">' + svg('back') + '</button>' : '') + '<h1 class="cut">' + (way.length ? esc(way[way.length - 1]) : '文件') + '</h1>' + (can ? '<button class="tb" data-do="boxNew">新建文件夹</button>' : ''));
  put($('.scroll'), (BX.roots.length > 1 ? seg('boxRoot', BX.roots.indexOf(R), BX.roots.map(function (r, i) { return [i, esc(r.name)]; })) + '<div style="height:.1rem"></div>' : '')
    + (BX.clip || !l ? '' : can ? btn('boxSend', '传文件到这里', 'hi big', 'up') : BX.bad ? '' : '<div class="note">这里只能看，不能改。</div>') + jobs()
    + '<div class="sub"><span class="cut">' + esc(way.length ? [R.name].concat(way.slice(0, -1)).join(' › ') : '') + (R.all > 0 ? (way.length ? '，' : '') + '剩 ' + mb(R.free) + (way.length ? '' : '，共 ' + mb(R.all)) : '') + '</span>' + (l && l.length > 1 ? '<button data-do="boxBy">' + by[0] + '</button>' : '') + '</div>'
    + (BX.bad ? '<div class="note">' + esc(BX.bad) + '</div>' + btn('boxRe', '再试', 'big') : !l ? '<div class="note">正在读取</div>' : !l.length ? '<div class="note">这里是空的。</div>'
      : l.slice().sort(function (a, b) { return a.dir !== b.dir ? (a.dir ? -1 : 1) : by[1](a, b); }).slice(0, BX.most).map(boxRow).join('')
        + (l.length > BX.most ? btn('boxMore', '还有 ' + (l.length - BX.most) + ' 个，接着显示', 'big') : '') + (l.length >= 3000 ? '<div class="note">太多了，只列出 3000 个。</div>' : '')));
  put($('.boxbar'), boxBar());
}

// ------------------------------------------------------------------ 做

/** 车机正在做的事。quiet = 刚进来，以前就做完的不再说 */
function boxJob(quiet) { return api('car/deck', {act: 'job'}, true).then(function (d) { if (d.ok) boxTold(d.job, quiet); }); }
function boxTold(j, quiet) {
  var was = BX.job;
  BX.job = j && !j.over ? j : null;
  if (j && j.over && j.id !== BX.told) { BX.told = j.id; if (!quiet) { toast(j.msg); boxAgain(); } }
  else if (was && !j) boxAgain();          // 做完好一会儿了，没赶上听结果
  boxShow();
}
/** 删、复制、移动，要做一会儿：先回话，做到哪了一秒问一次。座舱重起过的话，几号从头数，以前说过的不算 */
function boxWork(what, b) {
  BX.pick = {};
  BX.told = 0;
  BX.busy = '正在' + {'delete': '删除', copy: '复制', move: '移动'}[what];
  boxShow();
  return boxAsk(what, b).then(function (d) { BX.busy = ''; if (d.ok) boxTold(d.job); else boxAgain(); return d; });
}
/** 马上就好的：改名、新建。没成的话弹层留着，改了再点 */
function boxQuick(what, b) { return boxAsk(what, b).then(function (d) { if (d.ok) { closeSheet(); BX.pick = {}; boxAgain(); } return d; }); }

/** 一个文件：存到手机、复制、移动、改名、删 */
function boxSheet(q) {
  sheet(q.name, function () {
    return '<p class="para">' + mb(q.size) + '，' + boxWhen(q.at) + (/\.apk$/i.test(q.name) ? '。安装包要在车机的文件管理里打开安装。' : '') + '</p><div class="foot">' + btn('boxGet', '存到手机', 'hi', 'down') + '</div><div class="foot">'
      + btn('boxCopy', '复制') + (boxCan() ? btn('boxMove', '移动') + btn('boxName', '改名') + btn('boxKill', '删除') : '') + '</div>';
  });
  sheetKind = 'disk';
  BX.one = q.name;
  onClose = function () { BX.one = ''; };
}
/** 打几个字 */
function boxType(title, text, then) {
  sheet(title, function () { return '<input class="field" id="boxText" maxlength="120" autocomplete="off" value="' + esc(text) + '"><div class="foot">' + btn('close', '取消') + btn('boxOk', '好', 'hi') + '</div>'; });
  sheetKind = 'disk';
  BX.then = function () { var v = $('#boxText').value.trim(); if (v && v !== text) then(v); else closeSheet(); };
  var e = $('#boxText'), dot = text.lastIndexOf('.');
  e.focus();
  e.setSelectionRange(0, dot > 0 ? dot : text.length);
}
/** 挑好了要传的，放进挑之前看着的那个文件夹 */
function boxSent() { if (!on()) return toast('请先连接车机'); api('me/send', {kind: 'disk', root: BX.to.root, path: BX.to.path}).then(pull); }
/** 返回键：先放下选中的，再一层一层往外走。要放东西时，走到最外面再退就是不放了 */
function boxBack() {
  if (!on() || !boxHas()) return false;
  if (!BX.clip && Object.keys(BX.pick).length) BX.pick = {};
  else if (BX.path) { boxGo(BX.root, boxOut()); return true; }
  else if (BX.clip) BX.clip = null;
  else return false;
  boxShow();
  return true;
}

var DiskDo = {
  boxRoot: function (i) { var r = BX.roots[+i]; if (r) boxGo(r.id, ''); },
  boxUp: function () { boxGo(BX.root, boxOut()); },
  boxBy: function () { BX.by = (BX.by + 1) % BOX_BY.length; boxShow(); },
  boxMore: function () { BX.most += 400; boxShow(); },
  boxOpen: function (n) {
    var q = boxItem(n);
    if (!q) return;
    if (!BX.clip && Object.keys(BX.pick).length) { DiskDo.boxPick(n); return; }
    if (q.dir) { delete BX.tops[BX.root + '/' + boxIn(q.name)]; boxGo(BX.root, boxIn(q.name)); } else if (!BX.clip) boxSheet(q);
  },
  boxPick: function (n) { var q = boxItem(n); if (!q || BX.clip) return; if (BX.pick[q.name]) delete BX.pick[q.name]; else BX.pick[q.name] = true; boxShow(); },
  boxAll: function () { BX.list.forEach(function (q) { BX.pick[q.name] = true; }); boxShow(); },
  boxNone: function () { BX.pick = {}; boxShow(); },
  boxNew: function () { var root = BX.root, path = BX.path; boxType('新建文件夹', '', function (v) { boxQuick('mkdir', {root: root, path: (path ? path + '/' : '') + v}); }); },
  boxName: function () { var n = boxPicked()[0], root = BX.root, path = boxIn(n); boxType('改名', n, function (v) { boxQuick('rename', {root: root, path: path, name: v}); }); },
  boxOk: function () { if (BX.then) BX.then(); },
  boxSend: function () { BX.to = {root: BX.root, path: BX.path}; pickFor('disk', '*/*'); },
  boxGet: function () {
    var names = boxPicked(), l = BX.list.filter(function (q) { return !q.dir && names.indexOf(q.name) >= 0; }), root = BX.root, path = BX.path ? BX.path + '/' : '';
    closeSheet();
    (function next(i) {
      if (i < l.length) return api('me/get', {kind: 'disk', name: l[i].name, size: l[i].size, root: root, path: path + l[i].name}).then(function (d) { if (d.ok) next(i + 1); });
      BX.pick = {};
      toast('正在存到手机的「下载」');
      pull();
    })(0);
  },
  boxCopy: function () { var l = boxPicked().map(boxIn); closeSheet(); BX.clip = {root: BX.root, paths: l, move: false}; BX.pick = {}; boxShow(); },
  boxMove: function () { DiskDo.boxCopy(); BX.clip.move = true; boxShow(); },
  boxDrop: function () { BX.clip = null; boxShow(); },
  boxPut: function () {
    var k = BX.clip;
    BX.clip = null;
    boxWork(k.move ? 'move' : 'copy', {root: k.root, paths: k.paths, toRoot: BX.root, toPath: BX.path}).then(function (d) { if (!d.ok && !BX.clip) { BX.clip = k; boxShow(); } });
  },
  /** 先数一数里面有多少，说清楚再删 */
  boxKill: function () {
    var l = boxPicked(), b = {root: BX.root, paths: l.map(boxIn)};
    closeSheet();
    BX.busy = '正在数里面有多少';
    boxShow();
    boxAsk('count', b).then(function (d) {
      BX.busy = '';
      boxShow();
      if (!d.ok || tab !== 'file') return;
      sheet('删除「' + l[0] + '」' + (l.length > 1 ? '等 ' + l.length + ' 个' : '') + '？', function () {
        return '<p class="para">' + (d.dirs ? '里面一共 ' : '') + (d.more ? '超过 ' : '') + d.files + ' 个文件' + (d.bytes ? '，' + mb(d.bytes) : '') + '。删掉就没了，车机没有回收站。</p><div class="foot">' + btn('close', '不删') + btn('boxOk', '删除', 'hi') + '</div>';
      });
      sheetKind = 'disk';
      BX.then = function () { closeSheet(); boxWork('delete', b); };
    });
  },
  boxStop: function () { boxAsk('stop').then(function () { boxJob(); }); },
  boxRe: boxAgain,
  boxTry: function () { V.file.open(); paint(); }
};
