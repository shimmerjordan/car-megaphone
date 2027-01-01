/* “影像”页：左边四路环视，点一块放大、改它；右边是打转向弹出、悬浮窗、手机远程看。
   画面不在网页里：那几格是透明的，网页告诉鸣野每一格在哪，鸣野把摄像头垫在底下（Bridge.eyes）。S.cams 是车机那边的状况。 */
'use strict';
const SEAT = [['front', '前'], ['rear', '后'], ['left', '左'], ['right', '右']], ORDER = {front: 0, rear: 1, left: 2, right: 3};
/* 环视的镜头很广，原样是弯的 */
const VIEW = [['back', '后视镜'], ['flat', '拉直'], ['raw', '原样']];
/* eye 正放大着哪一路，空的是四路都看；words 每一格没有画面时写什么 */
let eye = '', asked = '';
const words = {};
document.body.classList.add('clear');
$('#page').innerHTML = '<section class=cams></section><section class="detail side"><div class=top></div><div class=scroll></div></section>';

const ring = () => S.cams && S.cams.ring, seats = () => (S.cams.list || []).slice().sort((a, b) => (a.seat in ORDER ? ORDER[a.seat] : 9) - (b.seat in ORDER ? ORDER[b.seat] : 9));
const seatName = k => (SEAT.filter(q => q[0] === k)[0] || ['', '没有选位置'])[1];

function paint() {
  /* 锁住了（上次开着时车机重启过），开关还开着，也要有地方点“再试一次” */
  const C = S.cams, R = ring(), on = R && R.on, live = on && !C.locked, l = live ? seats() : [], me = l.filter(q => q.id === eye)[0];
  if (!me) eye = '';
  put($('.cams'), live ? (me ? [me] : l).map(q => '<button class=cam data-do=eye data-v="' + esc(q.id) + '"><span></span><b>' + seatName(q.seat) + '</b></button>').join('') : off(C, R));
  dress($('.cams'), 'cams' + (!live ? ' off' : me ? ' one' : ''));
  put($('.top'), '<div><h1>' + (me ? ({front: '前面', rear: '后面', left: '左边', right: '右边'}[me.seat] || '没选是哪边的') + (me.seat ? '这一路' : '一路') : '影像') + '</h1>' + (live ? '<p>' + esc(me ? fps(me) : R.sure ? '点一块画面，放大、调整' : '点一块画面，可以改它是哪边') + '</p>' : '') + '</div>' + (me ? btn('看四路', 'eye', me.id) : ''));
  if (!busy) put($('.scroll'), me ? one(me) : rest(C, R, on));
  place();
}
const fps = q => q.run && q.run.live ? '每秒 ' + Math.round(q.run.fps) + ' 张' : q.bad || '正在打开…';
/* 还没打开，或者这台车用不了 */
function off(C, R) {
  return !R ? empty('没有找到环视摄像头', '要先连上实车数据', btn('去看看', 'page', 'set'))
    : R.busy ? empty('正在查这台车能不能用…', '要几秒')
    : empty('看车四周的画面', R.why ? '没打开：' + esc(R.why) : C.trouble ? esc(C.trouble) : esc(R.about), C.locked ? btn('再试一次', 'camAgain', '', 'hi') : btn('打开环视摄像头', 'ring', '', 'hi'));
}

// ------------------------------------------------------------------ 把每一格的位置告诉鸣野

function place() {
  const l = [], C = S.cams, hide = held || document.hidden || C.trouble;
  document.querySelectorAll('.cam').forEach(e => {
    const q = C.list.filter(x => x.id === e.dataset.v)[0], r = e.getBoundingClientRect(), b = e.clientLeft; if (!q || !q.seat || hide || !r.width) return;
    l.push({slot: 'eye-' + q.seat, seat: q.seat, view: q.look.view, x: r.left + b, y: r.top + b, w: r.width - 2 * b, h: r.height - 2 * b});
  });
  const t = JSON.stringify(l); if (t !== asked) { asked = t; if (window.Bridge && Bridge.eyes) Bridge.eyes(t); }
  /* 收掉了的，下次再开从“正在打开…”写起 */
  for (const k in words) if (!l.some(q => q.slot === k)) delete words[k];
  tell();
}
/** 鸣野说 slot 那一格为什么没有画面，空的是有了 */
window.eyeSaid = (slot, text) => { words[slot] = text; if (S) tell(); };
function tell() {
  document.querySelectorAll('.cam').forEach(e => {
    const q = S.cams.list.filter(x => x.id === e.dataset.v)[0], w = q && words['eye-' + q.seat], t = !q ? '' : !q.seat ? '点一下，选它是哪边' : S.cams.trouble || (w == null ? '正在打开…' : w), s = e.firstChild;
    if (s.textContent !== t) s.textContent = t; e.classList.toggle('seen', !t);
  });
}
addEventListener('resize', () => { if (S) { place(); } });
document.addEventListener('visibilitychange', () => { if (S) place(); });

// ------------------------------------------------------------------ 右边

/* 四路都看的时候 */
function rest(C, R, on) {
  const q = C.set, B = C.bad || {}, has = k => C.list.some(x => x.seat === k), sides = on && R.sure && has('left') && has('right'), Z = [[0, '小'], [1, '中'], [2, '大']];
  const need = C.need ? row('还缺“悬浮窗”权限', '有了它，小窗才能显示在别的软件上面', btn('去允许', 'overlay', '', 'hi')) : '', bad = k => B[k] ? '<p class=no>' + esc(B[k]) + '</p>' : '';
  return (R ? row('环视摄像头', on ? '前后左右四路，没人看就停' : '用车自带的录像程序取画面', sw('ring', on || R.busy, 'ring')) : '')
    + (on && !R.sure ? row('四路都标对了吗？', '左上前、右上后、左下左、右下右。不对的点它，改成对的', btn('都对', 'camSure', '', 'hi')) : '')
    + row('打转向时弹出那一侧', sides ? '点一下小窗就收，双闪不弹' : on ? '先看四路标得对不对，再点“都对”' : '要先打开环视摄像头', sw('turn', q.turn, 'csw'))
    + (q.turn && sides ? '<div class="opt many">' + (q.turnAt !== 'cluster' ? need : '')
      + row('显示在', '', seg('turnAt', q.turnAt, [['center', '中控'], ['cluster', '仪表'], ['both', '两块都要']], 'cset'))
      + row('画面', '', seg('turnView', q.turnView, VIEW, 'cset'))
      + row('位置', '', seg('turnPos', q.turnPos, [['side', '靠那一侧'], ['mid', '中间']], 'cset'))
      + row('大小', '', seg('turnSize', q.turnSize, Z, 'cset'))
      + row('灭灯以后', '', seg('turnKeep', q.turnKeep, [[0, '马上收'], [2, '留 2 秒'], [5, '留 5 秒']], 'cset')) + bad('center') + bad('cluster')
      + row('试一下', '8 秒后自己收', btn('左', 'camTry', 'left') + btn('右', 'camTry', 'right')) + '</div>' : '')
    + row('悬浮窗', '浮在别的软件上面。按住能拖，点一下露出关闭', sw('float', q.float, 'csw'))
    + (q.float ? '<div class="opt many">' + need + row('放什么', '', seg('floatWhat', q.floatWhat, [['gauge', '小仪表']].concat(SEAT.map(k => [k[0], k[1], !on || !has(k[0])])), 'cset')) + row('大小', '', seg('floatSize', q.floatSize, Z, 'cset')) + bad('float') + '</div>' : '')
    + row('手机远程看', C.who && C.who.length ? '正在看：' + C.who.join('、') : '有人看时，中控上方有提示', sw('remote', q.remote, 'csw'));
}
/* 放大着一路的时候 */
LVL.zoom = {text: v => (+v).toFixed(1) + ' 倍', go: (v, done) => aim({zoom: v}, done)};
LVL.camX = {text: v => way('左', '右')(Math.round(v * 100)), go: (v, done) => aim({x: v}, done)};
LVL.camY = {text: v => way('上', '下')(Math.round(v * 100)), go: (v, done) => aim({y: v}, done)};
function one(q) {
  const k = q.look, side = q.seat === 'left' || q.seat === 'right';
  return opt('这一路是哪边', seg('', q.seat, SEAT, 'seat'))
    + opt('画面', seg('', k.view, VIEW.slice(side ? 0 : 1), 'camView'))
    + row('方向不对', [k.turn ? '已经转了 ' + k.turn + '°' : '', k.flip ? '左右翻过' : ''].filter(Boolean).join('，'), btn('转 90°', 'camTurn') + btn('左右翻', 'camFlip'))
    + '<div class="opt lvls">' + lvl('zoom', '放大', 1, 3, .1, k.zoom) + (k.zoom > 1 ? lvl('camX', '左右', -1, 1, .05, k.x) + lvl('camY', '上下', -1, 1, .05, k.y) : '') + '</div>';
}

// ------------------------------------------------------------------ 点了什么

/* 答复里就带着新的状况，不用再问一遍 */
const cam = o => call(o).then(r => { if (r.cams) { S.cams = r.cams; draw(); } if (r.msg) say(r.msg); return r; }, e => { say(e.error); return poll(); });
const change = (k, v) => { S.cams.set = Object.assign({}, S.cams.set, {[k]: v}); draw(); return cam({act: 'camSet', set: {[k]: v}}); };
const mine = () => S.cams.list.filter(q => q.id === eye)[0];
/* 摆法：拖滑条时先送过去看效果，松手才重画这一页 */
function aim(look, done) { const q = mine(); if (!q) return; if (done) return cam({act: 'camLook', id: eye, look}); Object.assign(q.look, look); call({act: 'camLook', id: eye, look}).catch(() => 0); }
Object.assign(DO, {
  eye: v => { eye = eye === v ? '' : v; $('.scroll').scrollTop = 0; draw(); },
  ring: () => change('ring', !(ring().on || ring().busy)).then(poll), csw: v => change(v, !S.cams.set[v]), cset: (v, el) => change(el.dataset.k, isNaN(v) ? v : +v),
  camSure: () => cam({act: 'camSure'}), camAgain: () => cam({act: 'camAgain'}), camTry: v => cam({act: 'camTry', side: v}),
  overlay: () => Mega ? Mega.perm('overlay') : cam({act: 'camWindow'}),
  /* 两路换位置：原来在那一边的，换到这一路原来的地方，四路一直都在 */
  seat(v) { const q = mine(), was = q.seat, other = S.cams.list.filter(x => x.seat === v && x !== q)[0]; if (v === was) return; cam({act: 'camSeat', id: q.id, seat: v}).then(() => { if (other && was) cam({act: 'camSeat', id: other.id, seat: was}); }); },
  camView: v => aim({view: v}, true), camTurn: () => aim({turn: (mine().look.turn + 90) % 360}, true), camFlip: () => aim({flip: !mine().look.flip}, true)
});
leaf = () => { if (!eye) return false; DO.eye(eye); return true; };
hold = on => { if (!on) asked = ''; if (S) place(); };
poll();
