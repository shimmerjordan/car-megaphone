'use strict';
/*
 * 唱歌：歌单、已点的歌、点歌、原唱和伴奏、升降调、歌词。
 * 车机和手机是同一份，两边要一模一样；各自的 ui.js 给：
 *   M        现在放的，mAt 是什么时候拉来的，songs 是歌单
 *   songApi(path, body)   发给车机
 *   songPull(list)        去车机上拉一次，list = 连歌单一起
 *   songShow()            重画
 */

/** 放到第几毫秒了 */
function songAt() { return Math.min(Math.max(1, M.dur), M.pos + (M.playing ? Date.now() - mAt : 0)); }
/*
 * 改过几次，改完也算一次。手机问车机要走网络，改之前问的可能改完才回来，写的还是老样子，拿来用就把刚改的盖掉了：
 * songPull 问之前记下这个数，回来时变了就不用，等下一次的。车机上当场就答，没有这回事
 */
var songNo = 0;
/** 改一样。sent = 发出去的那一句 */
function songDid(sent) { songNo++; return sent.then(function (d) { songNo++; return d; }); }
/** 改完了，马上按新的画出来，再去车机上拉一次 */
function songSet(path, body) { return songDid(songApi(path, body)).then(function (d) { setTimeout(function () { songPull(false); }, 150); return d; }); }

/** 放着的这首有什么要说的，没有就是空 */
function songHow() {
  return M.error ? esc(M.error) : M.out === 'error' ? esc(M.out_error) : M.testing ? '第一次要先试车外喇叭，约 10 秒' : M.out === 'opening' ? '正在接通车外'
    : M.out === 'on' ? '车外播放中' : M.out === 'sandbox' && M.playing ? (S.noext ? '车外喇叭还没适配' : '演练中') + '，在车里播放' : '';
}

/* ---- 歌单、已点 ---- */

/* 看着哪一个：all 全部的歌，wait 已点的。歌多的时候先画 rows 首，滑到底再接着画 */
var shelf = 'all', rows = 120;

/** 按歌名、歌手、拼音首字母找，开头就对得上的排前面 */
function songFind(q) {
  var a = [], b = [];
  q = q.trim().toLowerCase();
  if (!q) return songs || [];
  (songs || []).forEach(function (x) {
    var t = (x.title + ' ' + x.artist).toLowerCase(), p = (x.py || '').toLowerCase();
    if (!t.indexOf(q) || !p.indexOf(q)) a.push(x); else if (t.indexOf(q) > 0 || p.indexOf(q) > 0) b.push(x);
  });
  return a.concat(b);
}
/** 已点里排第几，0 = 没点 */
function songTurn(id) { return (M.wait || []).map(function (x) { return x.id; }).indexOf(id) + 1; }
function songBy(x) { return (x.film ? '<em class="mv">MV</em>' : '') + esc(x.artist || x.from || ''); }
function songName(x) { return '<div class="t cut">' + esc(x.title) + '</div><div class="d cut">' + songBy(x) + '</div>'; }
/** 加号点歌；点过的显示排第几 */
function songAddKey(x) { var n = songTurn(x.id); return '<button class="ad" data-do="songAdd:' + x.id + '">' + (n ? '<b class="n">' + n + '</b>' : svg('plus')) + '</button>'; }
function shelfKeys() { return seg('shelf', shelf, [['all', '歌曲'], ['wait', '已点' + (M.wait.length ? ' ' + M.wait.length : '')]]) + btn('pickSheet', '', 'ico', 'find'); }
/** 全部的歌：点名字马上放，点加号排队 */
function songRows() {
  var t = M.track;
  return (songs || []).slice(0, rows).map(function (x) {
    return '<div class="item' + (t && t.id === x.id ? ' cur' : '') + '"><button data-do="pickSong:' + x.id + '">' + songName(x) + '</button><div class="n">' + (x.dur ? clock(x.dur) : '') + '</div>' + songAddKey(x) + '</div>';
  }).join('');
}
function waitRows() {
  return M.wait.map(function (x, i) {
    return '<div class="item"><div class="no n">' + (i + 1) + '</div><div><div class="t cut">' + esc(x.title) + '</div><div class="d cut">' + esc(x.artist) + '</div></div>'
      + (i ? '<button class="ad" data-do="songTop:' + x.id + '">' + svg('top') + '</button>' : '') + '<button class="ad" data-do="songDrop:' + x.id + '">' + svg('x') + '</button></div>';
  }).join('') + (M.wait.length ? '<div class="note">唱完一首自动接下一首。</div><div class="perm">' + btn('songClear', '全部取消') + '</div>' : '<div class="note">还没有点歌。在「歌曲」里点加号，唱完一首自动接下一首。</div>');
}
/** 点歌那一页找到的。点名字是排队，三角是马上放 */
function pickPaint() {
  if (sheetKind !== 'pick' || !songs) return;
  var a = songFind($('#songQ').value);
  put($('.hits'), a.slice(0, 60).map(function (x) {
    return '<div class="item"><button data-do="songAdd:' + x.id + '">' + songName(x) + '</button>' + songAddKey(x) + '<button class="ad" data-do="pickNow:' + x.id + '">' + svg('play') + '</button></div>';
  }).join('') + '<div class="note">' + (!a.length ? '没有找到' : a.length > 60 ? '还有 ' + (a.length - 60) + ' 首，再输入几个字母' : '加号是点歌，三角是马上唱') + '</div>');
}

/* ---- 原唱、伴奏、升降调 ---- */

var WAYS = [['0', '消人声', '普通的歌用这个，只能减弱原唱'], ['1', '左声道', '一边是原唱、一边是伴奏的 MV'], ['2', '右声道', '和上面一样，左右反过来'], ['3', '第 2 条声音', '带两条声音的 MV'], ['4', '第 1 条声音', '和上面一样，次序反过来']];
function keyText(k) { return k ? (k > 0 ? '+' : '−') + Math.abs(k) : '原调'; }
function tones() {
  return '<div class="tones">' + seg('cut', M.cut ? '1' : '0', [['0', '原唱'], ['1', '伴奏' + (M.cut ? svg('drop') : '')]])
    + '<div class="pitch"><button data-do="keyBy:-1">' + svg('less') + '</button><button data-do="keyBy:0"><small>升降调</small><b>' + keyText(M.key) + '</b></button><button data-do="keyBy:1">' + svg('plus') + '</button></div></div>';
}
function waySheet() {
  sheet('原唱没去掉？', function () {
    return '<p class="para">换一种试试，这首歌会记住。</p><div class="ways">' + WAYS.filter(function (w) { return +w[0] < 3 || M.voices > 1; }).map(function (w) {
      return '<button class="' + (M.cut && String(M.way) === w[0] ? 'cur' : '') + '" data-do="songWay:' + w[0] + '"><div class="b">' + w[1] + '</div><div class="d">' + w[2] + '</div></button>';
    }).join('') + '</div>' + (M.mono ? '<p class="para">这首歌是单声道，「消人声」不起作用。</p>' : '');
  });
}

/* ---- 歌词 ---- */

/* id = 哪首歌的；lines 一行一个 [第几毫秒开始唱, 字]，不带时间的整篇给人看 */
var LY = {id: '', timed: false, lines: []}, lyAsk = '';
function lyricPull() {
  var id = M && M.track && M.lyric ? M.track.id : '';
  if (id === LY.id || lyAsk === id && id) return;
  lyAsk = id;
  if (!id) { LY = {id: '', timed: false, lines: []}; return; }
  songApi('lyrics').then(function (d) { lyAsk = ''; if (d.ok && d.id === id) { LY = d; songShow(); } });
}
/** 唱到第几行了，-1 = 还没开始。早一点点换行，看得清下一句 */
function lyricRow() {
  var at = songAt() + 250, i = LY.lines.length - 1;
  while (i >= 0 && LY.lines[i][0] > at) i--;
  return i;
}

var SongDo = {
  cut: function (v) {
    if (v === '1' && M.cut) return waySheet();
    M.cut = v === '1';
    songShow();
    songSet('cut', {on: M.cut});
    if (M.cut) toast(M.mono && !M.way ? '这首歌是单声道，去不掉原唱' : '原唱没去掉时，再点一下「伴奏」换一种');
  },
  songWay: function (v) { M.cut = true; M.way = +v; songSet('way', {v: +v}); songShow(); if (sheetPaint) sheetPaint(); },
  keyBy: function (d) { M.key = +d ? Math.max(-6, Math.min(6, M.key + +d)) : 0; songShow(); songSet('key', {v: M.key}); },
  songBack: function () { songSet('again'); },
  /* 车里响还是车外响。换到车外要先确认 */
  where: function (v) {
    if ((v === 'out') === S.music) return;
    if (v === 'out' && S.noext) return toast('车外喇叭还没适配，只能在车里播放');
    Do.music(v === 'out' ? '1' : '0');
  },
  pickSong: function (id) { songSet(M.track && M.track.id === id ? 'toggle' : 'play', {id: id}); },
  pickNow: function (id) { closeSheet(); songSet('play', {id: id}); },
  songAdd: function (id) {
    var n = songTurn(id);
    if (n) return toast('已经点过了，排在第 ' + n + ' 首');
    songSet('queue', {op: 'add', id: id}).then(function (d) { if (d.ok) toast(M.track && (M.playing || M.loading) ? '已点，前面还有 ' + (M.wait.length + 1) + ' 首' : '马上开始'); });
  },
  songTop: function (id) { songSet('queue', {op: 'top', id: id}); },
  songDrop: function (id) { songSet('queue', {op: 'drop', id: id}); },
  songClear: function () { songSet('queue', {op: 'clear'}); }
};
