'use strict';
/*
 * 自动播放：上车时、到达地点，自己放电台、播客或自己的声音。车机和手机各放一份，自检会比一个字都不差。
 * 什么时候放、放什么由车机端的 AutoPlay.java 管，这里只是看和改。不一样的由各自的 ui.js 给：
 *   autoApi(b)   发请求              autoShow()   有变化了，重画这一页
 *   autoItem(编号, 名字, 说明, 开着)   画一条           AUTO_HERE   这里是不是车机屏幕：给权限、重新安装只能在那里点
 * 画一行的 mindItem 和小按钮的样式 MIND_SMALL 借用 AI 助手那份的。
 */

/** AU 最近一次读到的，没读到是 null；AE 正在改的那一条；AK 正在挑的 {kind, list 没读到是 null, busy, q} */
var AU = null, AE = null, AK = null;
var KINDS = {radio: '电台', pod: '播客', sound: '声音'}, DAYS = {127: '每天', 31: '工作日', 96: '周末'};
/** 几点到几点，按半夜起的第几分钟 */
var HOURS = {all: [0, 0], am: [300, 600], pm: [960, 1260]};
/** 一条都没有时，点一下就填好的 */
var STARTS = [
  ['上车听新闻', {what: 'radio', src: 'id:zgzs', name: '中国之声'}],
  ['早上听早报', {what: 'pod', src: 'id:wstt', name: '网事头条', days: 31, from: 300, to: 600, min: -1}],
  ['上车听音乐', {what: 'radio', src: 'id:yyzs', name: '音乐之声', min: 0}],
  ['到家提醒拿手机', {when: 'place', place: '家', what: 'sound', src: 'say:off', name: '带好手机'}]
];

function autoPull(b) {
  return autoApi(b || {}).then(function (d) {
    if (d.ok && d.list && d.can) { AU = d; autoShow(); if (/^auto/.test(sheetKind)) sheetPaint(); }
    return d;
  });
}

// ------------------------------------------------------------------ 这一页

function autoHour(m) { return Math.floor(m / 60) + ':' + two(m % 60); }
function autoLong(x) { return x.min < 0 ? '放完一期' : !x.min ? '放到熄火' : x.min % 60 ? '放 ' + x.min + ' 分钟' : '放 ' + x.min / 60 + ' 小时'; }
/** 一条的说明：什么时候、放多久、在哪里 */
function autoSay(x) {
  var all = x.from === x.to;
  return [x.when === 'place' ? '到达' + (x.place ? '「' + x.place + '」' : '地点') : '上车时', x.days === 127 && all ? '' : (DAYS[x.days] || '自选的几天') + (all ? '' : ' ' + autoHour(x.from) + ' 到 ' + autoHour(x.to)),
    x.what === 'sound' ? (x.out ? '车外响' : '车里响') : autoLong(x)].filter(Boolean).join('，');
}
/** 定位用不了时要做什么 */
function autoCan() {
  if (AU.can === 'ok') return '';
  if (AU.can === 'off') return mindItem('车机的定位没有打开', '在车机的系统设置里打开', '');
  if (!AUTO_HERE) return mindItem('「到达地点」还不能用', '请在车机「场景 → 自动播放」里' + (AU.can === 'ask' ? '允许定位' : '重新安装一次'), '');
  return AU.can === 'ask' ? mindItem('「到达地点」需要定位权限', '位置只在车机里比对，不上传', btn('autoOp:grant', '去允许', 'hi'))
    : mindItem('「到达地点」需要重新安装一次', '自动更新加不上定位权限。重新安装后，声音和设置都在', btn('autoAgain', '重新安装', 'hi'));
}
var AUTO_IS = {load: '正在连接', on: '正在播放', hold: '暂停中'};
function autoView() {
  if (!AU) return '<p class="para">正在读取</p>';
  var n = AU.now;
  return (n ? mindItem(AUTO_IS[n.state] || '', esc(n.title), btn('autoOp:stop', '停止', MIND_SMALL + ' hi', 'stop')) : '')
    + (AU.list.some(function (x) { return x.on && x.when === 'place'; }) ? autoCan() : '')
    + (AU.list.length ? AU.list.map(function (x) { return autoItem(x.id, esc(x.name), esc(autoSay(x)) + (x.note ? '<br>上次：' + esc(x.note) : ''), x.on); }).join('')
      : '<p class="para">还没有添加，可以从这几个开始：</p><div class="pick asks">' + STARTS.map(function (s, i) { return '<button data-do="autoNew:' + i + '">' + s[0] + '</button>'; }).join('') + '</div>')
    + '<p class="para">原车的「时间胶囊」「空间胶囊」也会自动播放，建议只留一个。</p>';
}

// ------------------------------------------------------------------ 改一条

function autoSheet() {
  sheet(AE.id ? '修改' : '添加', function () { setTimeout(autoFill, 0); return autoForm(); }, 0, 'wide');
  sheetKind = 'autoset';
  autoFill();
}
/** 地点的名字不写进来，由 autoFill 放：不然字一变就要重画，正在打的会丢 */
function autoForm() {
  var x = AE, long1 = x.what !== 'sound', hours = x.own ? 'own' : Object.keys(HOURS).filter(function (k) { return HOURS[k][0] === x.from && HOURS[k][1] === x.to; })[0] || 'own', n = AU.now;
  function step(k) { return '<div class="step"><button data-do="autoStep:' + k + ':-30">' + svg('less') + '</button><b class="n">' + autoHour(x[k]) + '</b><button data-do="autoStep:' + k + ':30">' + svg('plus') + '</button></div>'; }
  /* 车机上两格一行：左边什么时候，右边放什么；手机上排成一列，放什么在后面 */
  function cell(html, cls) { return '<div class="' + (cls || '') + '">' + html + '</div>'; }
  return '<div class="au">' + cell(seg('autoSet:when', x.when, [['start', '上车时'], ['place', '到达地点']]))
    + cell(mindItem(x.src ? esc(x.name) : '还没有选', KINDS[x.what], btn('autoPick', x.src ? '更换' : '选择', MIND_SMALL + (x.src ? '' : ' hi'))), 'what')
    + (x.when === 'start' ? '' : AU.can !== 'ok' ? cell(autoCan(), 'all') : cell('<div class="seek"><input class="field" id="a_place" maxlength="20" autocomplete="off" placeholder="地点名称，如 公司">' + btn('autoHere', x.wait ? '正在定位' : x.lat == null ? '用现在的位置' : '重新定位', x.wait || x.lat != null ? '' : 'hi') + '</div>')
      + cell(seg('autoSet:r', x.r, [[100, '100 米内'], [300, '300 米内'], [1000, '1 公里内']])) + cell('<p class="para">' + (x.wait ? '最多等 25 秒。' : x.lat == null ? '把车开到那里，再点「用现在的位置」。' : '位置已记下' + (x.acc ? '，误差约 ' + x.acc + ' 米' : '') + '。') + '</p>', 'all'))
    + cell(seg('autoSet:days', x.days, [[127, '每天'], [31, '工作日'], [96, '周末']]))
    + cell(long1 ? seg('autoSet:min', x.min, (x.what === 'pod' ? [[-1, '一期']] : [[15, '15 分钟']]).concat([[30, '30 分钟'], [60, '1 小时'], [0, '到熄火']])) : seg('autoSet:out', x.out ? 1 : 0, [[0, '车里'], [1, '车外']]), 'what')
    + cell(seg('autoSet:hours', hours, [['all', '全天'], ['am', '早上'], ['pm', '傍晚'], ['own', '自己定']]))
    + cell(long1 ? '<p class="para">只在车里播放，车外喇叭放久了会坏。' + (x.what === 'pod' ? '<br>每次放最新一期，没听完的下次接着放。' : '') + '</p>' : x.out ? '<p class="para">车外最多播放 20 秒。</p>' : '', 'what')
    + (hours === 'all' ? '' : cell('<div class="span">' + step('from') + '<span>到</span>' + step('to') + '</div>')) + '</div>'
    + '<div class="foot">' + (x.id ? btn('autoDrop', x.sure ? '确定删除' : '删除') : '') + (n && n.id === (x.id || 'test') ? btn('autoOp:stop', n.state === 'load' ? '正在连接' : '停止试听', '', 'stop') : btn('autoTry', '试听', '', 'play')) + btn('autoSave', '保存', 'hi') + '</div>';
}
function autoFill() {
  var a = $('#a_place'), q = $('#a_q');
  if (a && AE && !a._mine) { a._mine = true; a.value = AE.place; }
  if (q && AK && !q._mine) { q._mine = true; q.value = AK.q; }
}
document.addEventListener('input', function (e) { if (e.target.id === 'a_place') AE.place = e.target.value.trim(); else if (e.target.id === 'a_q') AK.q = e.target.value; });
document.addEventListener('keydown', function (e) { if (e.key === 'Enter' && e.target.id === 'a_q') { e.preventDefault(); AutoDo.autoSeek(); } });
/** 要存、要试的那一条，多出来的几样不发 */
function autoClean() { var o = Object.assign({}, AE); ['own', 'wait', 'acc', 'sure', 'note'].forEach(function (k) { delete o[k]; }); return o; }

// ------------------------------------------------------------------ 挑放什么

function autoPicker(k) {
  AK = {kind: k, list: null, busy: false, q: ''};
  sheet('放什么', function () { setTimeout(autoFill, 0); return autoShelf(); }, 0, 'wide');
  sheetKind = 'autopick';
  if (!SAY.list.length) pullSay().then(function () { if (sheetKind === 'autopick') sheetPaint(); });
  if (k !== 'sound') autoFind('');
}
/** @param q 空的 = 自带的那些 */
function autoFind(q) {
  var mine = AK, kind = AK.kind;
  mine.busy = q !== '';
  if (sheetKind === 'autopick') sheetPaint();
  autoApi({op: 'find', kind: kind, q: q}).then(function (d) {
    if (AK !== mine || mine.kind !== kind) return;
    mine.busy = false;
    if (d.ok) mine.list = d.list; else if (!mine.list) mine.list = [];
    if (sheetKind === 'autopick') sheetPaint();
  });
}
function autoShelf() {
  var k = AK.kind, l = AK.list, n = AU.now;
  function sounds(title, a) { return a.length ? '<div class="sub"><span>' + title + '</span></div><div class="pick">' + a.map(function (o) { return '<button class="cut ' + (o[0] === AE.src ? 'cur' : '') + '" data-do="autoSnd:' + esc(o[0]) + '">' + esc(o[1]) + '</button>'; }).join('') + '</div>' : ''; }
  return seg('autoKind', k, [['radio', '电台'], ['pod', '播客'], ['sound', '我的声音']])
    + (k === 'sound' ? sounds('我的', S.sounds.map(function (x) { return ['lib:' + x.id, x.name]; })) + sounds('行车语', SAY.list.filter(function (x) { return x.group; }).map(function (x) { return ['say:' + x.id, x.name]; })) + '<p class="para">在「声音」里添加的也会出现在这里。</p>'
      : '<div class="seek"><input class="field" id="a_q" maxlength="300" enterkeyhint="search" autocomplete="off" autocapitalize="off" spellcheck="false" placeholder="' + KINDS[k] + '名称，或 https:// 开头的地址">' + btn('autoSeek', AK.busy ? '正在搜索' : '搜索', 'hi') + '</div>'
        + (!l ? '<p class="para">正在读取</p>' : !l.length ? '<p class="para">没有找到，换个名称试试。</p>' : l.map(function (o, i) {
          var on = n && n.id === 'try' && AK.at === o.src;
          return mindItem(esc(o.name), esc(o.note), btn(on ? 'autoOp:stop' : 'autoHear:' + i, on ? n.state === 'load' ? '连接中' : '停止' : '试听', MIND_SMALL) + btn('autoTake:' + i, '选择', MIND_SMALL + ' hi'));
        }).join('')) + '<p class="para">' + (k === 'pod' ? '搜索使用苹果播客的公开目录。' : '搜索使用公开目录 Radio Browser，搜到的电台不一定都能放，先试听。') + '</p>');
}

// ------------------------------------------------------------------ 按钮

/** 这几页的按钮，各自并进 ui.js 的 Do 里 */
var AutoDo = {
  autoNew: function (i) {
    AE = Object.assign({id: '', on: true, when: 'start', days: 127, from: 0, to: 0, r: 300, place: '', what: 'radio', src: '', name: '', min: 30, out: false}, i ? STARTS[+i][1] : {});
    autoSheet();
  },
  autoEdit: function (id) { AE = Object.assign({}, AU.list.filter(function (x) { return x.id === id; })[0]); autoSheet(); },
  autoOn: function (v) { var i = v.lastIndexOf(':'); autoPull({op: 'on', id: v.slice(0, i), on: v.slice(i + 1) === '1'}); },
  autoOp: function (op) { autoPull({op: op}).then(function (d) { if (op === 'keep' && d.ok) toast('已存到 ' + d.file); }); },
  /* 坦克 400 关掉了「未知来源」，系统安装器可能不让装 */
  autoAgain: function (why) {
    sheet('重新安装', function () { return '<p class="para">安装的是现在这一版，声音和设置都会保留。装好后' + (why === 'icon' ? '桌面会显示新名称和图标' : why === 'pedals' ? '回到声浪页，允许读取踏板' : why === 'deck' ? '再打开，左上角就能换到「座舱」' : '再打开，允许定位') + '。</p><p class="para">车机禁止安装时，存到 Download 后用沙发管家安装。</p><div class="foot">' + btn('autoOp:again', '安装', 'hi') + btn('autoOp:keep', '存到 Download') + '</div>'; });
  },
  autoSet: function (v) {
    var i = v.indexOf(':'), k = v.slice(0, i), x = v.slice(i + 1);
    if (k === 'hours') {
      AE.own = x === 'own';
      if (x !== 'own') { AE.from = HOURS[x][0]; AE.to = HOURS[x][1]; } else if (AE.from === AE.to) { AE.from = 420; AE.to = 600; }
    } else AE[k] = k === 'when' ? x : k === 'out' ? x === '1' : +x;
    sheetPaint();
  },
  /* 半小时一格，转一圈回来；两头不会一样，一样就成了全天 */
  autoStep: function (v) {
    var a = v.split(':'), other = a[0] === 'from' ? 'to' : 'from';
    do AE[a[0]] = (AE[a[0]] + +a[1] + 1440) % 1440; while (AE[a[0]] === AE[other]);
    AE.own = true;
    sheetPaint();
  },
  autoHere: function () {
    var mine = AE;
    if (mine.wait) return;
    mine.wait = true;
    sheetPaint();
    autoApi({op: 'here'}).then(function (d) {
      mine.wait = false;
      if (d.ok) { mine.lat = d.lat; mine.lng = d.lng; mine.acc = d.acc; }
      if (AE === mine && sheetKind === 'autoset') sheetPaint();
    });
  },
  autoTry: function () { if (!AE.src) return toast('还没有选放什么'); autoPull({op: 'test', item: autoClean()}); },
  autoSave: function () { autoPull({op: 'save', item: autoClean()}).then(function (d) { if (d.ok) { closeSheet(); toast('已保存'); } }); },
  autoDrop: function () { if (!AE.sure) { AE.sure = true; return sheetPaint(); } autoPull({op: 'drop', id: AE.id}).then(function (d) { if (d.ok) { closeSheet(); toast('已删除'); } }); },

  autoPick: function () { autoPicker(AE.what); },
  autoKind: autoPicker,
  autoSeek: function () { if (AK.busy) return; if (document.activeElement) document.activeElement.blur(); autoFind(AK.q.trim()); },
  autoHear: function (i) { var o = AK.list[+i]; AK.at = o.src; autoPull({op: 'test', item: {id: 'try', what: AK.kind, src: o.src, name: o.name}}); },
  autoTake: function (i) {
    var o = AK.list[+i];
    if (AU.now && AU.now.id === 'try') autoPull({op: 'stop'});
    if (AE.what !== AK.kind) AE.min = AK.kind === 'pod' ? -1 : 30;
    AE.what = AK.kind; AE.src = o.src; AE.name = o.name; AE.out = false;
    autoSheet();
  },
  autoSnd: function (ref) {
    var a = S.sounds.map(function (x) { return ['lib:' + x.id, x.name]; }).concat(SAY.list.map(function (x) { return ['say:' + x.id, x.name]; })).filter(function (x) { return x[0] === ref; })[0];
    AE.what = 'sound'; AE.src = ref; AE.name = a[1]; AE.min = 0;
    autoSheet();
  }
};
