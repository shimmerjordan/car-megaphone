'use strict';
/*
 * 声浪：一台假想的发动机。声音和转速在 Howl.java 里算，这里管油门、刹车、挑发动机、挑仪表，每一帧问一次转速拿去画。
 * 仪表怎么画在 dash.js。屏幕上的油门停着车才能踩，开着车只能「跟随行车」。
 */

/* R 设置和现状，RL 全部发动机，RV 这一页自己记的 */
var R = null, RL = null;
var RV = {gas: 0, brake: 0, hold: {}, wide: false, dash: null, key: '', busy: 0, v: null, state: 0, mute: 0, eng: -1, asked: 0, got: 0, bars: [], drawAt: 0, cost: 0};
var REV_MODE = [[1, '自动'], [2, '手动'], [0, '空挡']];
/* 跟随行车时，转速照谁的 */
var REV_COPY = [[0, '转速照车算'], [1, '照发动机的']];
var REV_SET = [['pipe', '排气', ['原厂', '运动', '直通']], ['pops', '回火', ['关', '少', '多']], ['turbo', '涡轮声', ['关', '泄气', '喘振']], ['echo', '回声', ['无', '车库', '隧道']], ['eager', '自动挡换挡', ['早', '中', '拉到红线']]];
/* 车内、车外一起放时才有：听着没对齐，车内的往前、往后挪 */
var REV_GAP = ['gap', '车内和车外没对齐', ['早很多', '早一点', '不动', '晚一点', '晚很多']];
/* 机械增压的车没有泄气声，同一项改成调啸叫 */
var REV_BLOW = ['turbo', '增压啸叫', ['关', '原厂', '加强']];

/** 回得晚的旧答复不要，不然刚换的仪表会跳回去再跳回来 */
function revApi(b) {
  var n = ++RV.asked;
  return api('rev', b).then(function (d) {
    if (d.cars) RL = d.cars;
    if (d.rev && n > RV.got) { RV.got = n; R = d.rev; }
    if (tab === 'rev') { V.rev.paint(); if (sheetPaint) sheetPaint(); }
    return d;
  });
}
function revSet(k, v) { var b = {op: 'set'}; b[k] = v; return revApi(b).then(function (d) { refresh(); return d; }); }
function revCar() { return RL.filter(function (x) { return x.id === R.car; })[0] || RL[0]; }
function revLook() { return LOOKS.filter(function (x) { return x[0] === R.look; })[0] || LOOKS[0]; }

/* 装进 ui.js 的 V 里 */
var RevPage = {
  open: function () {
    $('#view').innerHTML = '<section class="rv"><aside class="rl"><div class="key"></div><div class="paddle"></div><div class="road-sign"></div><div class="real"></div><div class="pads"><div class="pad brake" data-pad="brake"><em><i></i></em><b>刹车</b><s>0%</s></div><div class="pad gas" data-pad="gas"><em><i></i></em><b>油门</b><s>0%</s></div></div><div class="pace"></div></aside>'
      + '<div class="rm"><div class="tip"></div></div><aside class="rr"></aside></section>';
    RV.bars = ['gas', 'brake'].map(function (k) { var el = $('.pad.' + k); return {key: k, up: new Node1($('i', el)), num: new Node1($('s', el))}; });
    RV.key = '';
    RV.dash = RV.v = null;
    revApi({list: true});
  },
  timer: function () { revApi({}); },
  paint: function () {
    if (!R || !RL || !$('.rv')) return;
    var E = revCar(), on = RV.state > 0, follow = R.mode === 3, lock = R.locked && !follow, look = revLook(), bus = R.copy || R.reads.bus || R.reads.why;
    put($('.rl .key'), on ? btn('revStop', '熄火', R.out ? 'go' : '', 'off') : btn('revStart', '启动', 'hi', 'start'));
    put($('.paddle'), follow || lock ? '' : btn('revGear:-1', '降挡', '', 'dn') + btn('revGear:1', '升挡', '', 'up'));
    $('.pads').className = 'pads' + (follow ? ' see' + (R.reads.brake ? '' : ' one') : lock ? ' no' : '');
    $('.pad.gas b').textContent = follow ? R.reads.gas ? '油门' : '油门估算' : '油门';
    if (!follow) $('.road-sign').textContent = '';
    put($('.rl .real'), follow && RV.eng >= 0 ? '<div class="road-rpm" style="margin-top:.2rem">发动机' + (RV.eng ? '<span class="n"></span><small>r/min</small>' : '<span>停着</span>') + '</div>' : '');
    put($('.pace'), follow ? revReads()
      : lock ? '<div class="b">行驶中不能踩</div><p>停车后可以用屏幕上的油门。</p>' + (R.speed ? btn('revFollow:1', '跟随行车', 'hi') : '') : '');
    if (!drag) put($('.rr'), '<button class="big" data-do="revCars"><div><div class="b cut">' + esc(E.name) + '</div><div class="d cut">' + esc(E.brief) + '</div></div>' + svg('swap') + '</button>'
      + '<button class="big" data-do="revLooks"><div><div class="b cut">' + look[1] + '</div><div class="d cut">仪表</div></div>' + svg('pic') + '</button>'
      + (!follow ? seg('revMode', R.mode, REV_MODE) : bus ? seg('revCopy', R.copy ? 1 : 0, REV_COPY) : '<div class="road-rpm">模拟转速<span class="n">—</span><small>r/min</small></div>')
      + line('跟随行车', follow ? '离开此页继续播放' : R.speed ? R.both ? '停车时车外也响' : '开启后在车内播放' : '这款车读不到车速', R.speed || follow ? sw('revFollow', follow) : '')
      + seg('revOut', R.out ? R.both ? 2 : 1 : 0, [[0, '车内'], [1, '车外'], [2, '两边']].filter(function (x) { return !follow || x[0] !== 1; }))
      + (R.both ? '<div class="vols" style="margin:0">' + lvl('rev_in', '车内', R.vol) + lvl('rev_out', '车外', R.volOut) + '</div>' : R.out ? lvl('rev_out', '车外音量', R.volOut) : lvl('rev_in', '车内音量', R.vol))
      + '<div class="two">' + btn('revSound', '音效') + btn('revWide', '全屏', '', 'full') + '</div>');
    put($('.rm .tip'), (RV.wide ? '<button class="x" data-do="revWide">' + svg('x') + '</button>' : '') + revSay());
    if (RV.key !== R.look + R.car) {
      RV.key = R.look + R.car;
      var old = RV.dash;
      RV.dash = dashOpen($('.rm'), look[0], E, function () { if (old) old.drop(); RV.busy = Date.now(); });
    }
  },
  draw: function () { if (R && RL && RV.dash) revFrame(); }
};
/** 跟随行车时，哪几样是车上读的、从哪读的；总线没用上，说为什么 */
function revReads() {
  var r = R.reads, t = r.fresh === false ? '等待行车信号。' : ['车速', r.gear ? '挡位' : '', r.brake ? '刹车' : '', r.gas ? '油门' : ''].filter(Boolean).join('、') + (r.bus ? '来自车内总线' : '从车上读取') + (r.gas ? '。' : '，油门是估算的。');
  if (r.why) t += '<br>车内总线' + (/^没/.test(r.why) ? '' : '：') + esc(r.why);
  else if (r.sw === 1) t += '<br>车内总线没在读，在「音效」里打开。';
  else if (R.copy && RV.eng < 1) t += '<br>' + (RV.eng ? '读不到发动机转速' : '发动机停着') + '，先照车算。';
  return '<p>' + t + '</p>' + (r.again ? btn('revBus', '再试') : '<p>点悬浮球或通知可停。</p>')
    + (r.access === 'ask' ? btn('revPedals', '允许读取踏板') : r.access === 'old' ? btn('revPedals', '重装以读取踏板') : '');
}
/** 仪表下角的一句话：正在接通，为什么没声音 */
function revSay() {
  var t = RV.state > 0 && RV.mute ? '麦克风开着或在通话，先不出声' : R.out && RV.state > 0 && !R.ready ? R.testing ? '第一次要先试车外喇叭，约 10 秒' : '正在接通车外' : R.both && RV.state > 0 && R.lag > 1100 ? '车外要晚一秒左右，和车内对不齐' : '';
  return t ? '<p>' + t + '</p>' : '';
}

/* ---- 每一帧 ---- */

function revFrame() {
  var now = Date.now(), a = H.rev(Math.round(RV.gas * 1000), Math.round(RV.brake * 1000)).split('|').map(Number), v = RV.v, dt, eng = R.mode === 3 && a[0] && a[11] >= 0 ? Math.min(1, a[11]) : -1;          // 真发动机：-1 不知道，0 停着，1 转着
  if (!v) v = RV.v = revNew(a, now);
  dt = Math.min(0.1, (now - v.at) / 1000);
  v.at = now;
  if (a[0] !== RV.state || (a[6] & 16) !== RV.mute || eng !== RV.eng) {
    if (a[0] > 0 && !RV.state) { v.sweep = 0; v.peak = v.top = v.run = v.dist = 0; }          // 点火：指针先走一个来回
    RV.state = a[0];
    RV.mute = a[6] & 16;
    RV.eng = eng;
    paint();
  }
  /* 停下来以后再画一会儿，等指针落到底 */
  if (a[0] || a[1] || RV.gas || RV.brake) RV.busy = now;
  if (now - RV.busy > 1500) return;
  revStep(v, a, dt);
  var follow = R.mode === 3, sign = '', real = !!(a[6] & 128), gas = !!(a[6] & 32);
  if (follow && a[0] === 2) {
    if (v.lever > 0 && v.lever < 4) sign = 'PRN'.charAt(v.lever - 1);
    else if (real) sign = (a[6] & 256 ? 'M' : 'D') + v.gear;
    else if (v.gear) sign = '估算 ' + v.gear + ' 挡';
    var label = gas ? '油门' : '油门估算';
    if ($('.pad.gas b').textContent !== label) $('.pad.gas b').textContent = label;
  }
  if ($('.road-sign').textContent !== sign) $('.road-sign').textContent = sign;
  [[follow && $('.rr .road-rpm .n'), v.num], [follow && $('.real .n'), v.eng]].forEach(function (x) { if (x[0] && x[0].textContent !== String(x[1])) x[0].textContent = x[1]; });
  RV.bars.forEach(function (b) {
    b.up.go(0, 0, 0, 1, Math.max(0.001, 1 - v[b.key]));
    b.num.say(follow && b.key === 'brake' && !(a[6] & 64) ? a[9] < 0 ? '—' : a[9] ? '踩下' : '松开' : Math.round(v[b.key] * 100) + '%');
  });
  /* 高分屏/手机单帧重绘偏慢时平滑锁在约 30 帧，避免忽快忽慢掉帧和闪烁 */
  var pace = RV.cost > 9 ? 32 : 0;
  if (!pace || now - RV.drawAt >= pace) {
    RV.drawAt = now;
    var t0 = performance.now();
    RV.dash.draw(v);
    RV.cost = RV.cost * 0.85 + (performance.now() - t0) * 0.15;
  }
}

/** x 往 to 靠过去，t 秒走完大半 */
function revTo(x, to, dt, t) { return x + (to - x) * Math.min(1, dt / t); }
function revNew(a, now) {
  return {at: now, t: 0, dist: 0, way: 0, g: 0, lat: 0, peak: 0, top: 0, best: 0, run: 0, from: 0, sweep: -1, gas: 0, brake: 0, kmh: a[2] / 10, turn: a[1], mean: a[1], num: 0, spd: 0, due: 0,
    load: 0, shots: a[7], flash: 0, pop: 0, puff: 0, lim: 0, cutTo: 0, shiftTo: 0, hot: 0};
}
/**
 * 车机给的数 a → 仪表要的 v。
 * 顶在限转上时一秒断油八次，收油放炮一秒能有十几下。照着画，灯和光就一直在闪，看着难受，所以：
 *   断油 cut、换挡 shift 亮起来多留一会儿；大片的红光用 lim，慢慢亮、慢慢暗。
 *   放炮的光 flash 亮得快、暗得慢，连着放就一直亮着；一圈圈散开的 puff（1→0）放完一次才来下一次；一下一下的 pop 只给很小的火苗用。
 *   会闪的小灯乘上 beat，慢慢明暗。数字用 num（转速）、spd（车速），一秒换五六次。
 */
function revStep(v, a, dt) {
  var follow = R.mode === 3, was = v.kmh, E = revCar(), m;
  v.name = E.name;
  v.dt = dt;
  v.t += dt;
  v.on = a[0];
  if (a[6] & 1) v.cutTo = v.t + 0.35;
  if (a[6] & 2) v.shiftTo = v.t + 0.2;
  v.cut = v.t < v.cutTo ? 1 : 0;
  v.shift = v.t < v.shiftTo ? 1 : 0;
  v.launch = a[6] & 4;
  v.mute = a[6] & 16;
  v.gear = a[3];
  v.lever = a[10] || 0;
  v.turn = revTo(v.turn, a[1], dt, v.cut ? 0.06 : 0.015);
  v.rpm = v.turn;
  v.load = revTo(v.load, a[4], dt, v.cut || v.shift ? 0.5 : a[4] > v.load ? 0.04 : 0.1);
  v.boost = a[5];
  v.lim = v.cut ? revTo(v.lim, 1, dt, 0.1) : v.lim < 0.01 ? 0 : revTo(v.lim, 0, dt, 0.25);
  v.puff = Math.max(0, v.puff - dt / 0.5);
  if (a[7] !== v.shots) { v.hot = v.t + 0.22; v.pop = 1; v.puff = v.puff || 1; } else v.pop *= Math.exp(-dt / 0.12);
  v.shots = a[7];
  v.flash = v.t < v.hot ? revTo(v.flash, 1, dt, 0.09) : v.flash < 0.004 ? 0 : revTo(v.flash, 0, dt, 0.45);
  v.beat = 0.88 + 0.12 * Math.sin(v.t * 4.5);
  v.gas = revTo(v.gas, follow ? a[8] / 100 : RV.gas, dt, 0.03);
  v.brake = revTo(v.brake, follow ? Math.max(0, a[9]) / 100 : RV.brake, dt, 0.03);
  if (v.gas < 0.002) v.gas = 0;
  if (v.brake < 0.002) v.brake = 0;
  v.kmh = a[2] / 10;
  m = v.kmh / 3.6;
  if (dt > 0) {
    v.g += (dLim((m - was / 3.6) / dt / 9.8, -1.6, 1.6) - v.g) * Math.min(1, dt / 0.12);
    v.lat += (dLim(dBend(v.way) * m * m / 9.8, -1.3, 1.3) - v.lat) * Math.min(1, dt / 0.2);
  }
  v.dist += m * dt;
  v.way += 26 * (1 - Math.exp(-m / 26)) * dt;          // 画面里的路：越快加得越少，不然地上的线一秒过去七八条，也是闪
  if (a[0] === 2) {
    v.run += dt;
    v.peak = Math.max(v.peak, a[1]);
    v.top = Math.max(v.top, v.kmh);
    /* 零百：从停住算起 */
    if (v.kmh < 1) v.from = v.run;
    else if (v.from >= 0 && v.kmh >= 100) { m = v.run - v.from; if (!v.best || m < v.best) v.best = m; v.from = -1; }
  }
  if (v.sweep >= 0) {
    v.sweep += dt;
    m = Math.sin(Math.min(1, v.sweep / 1.1) * Math.PI);
    v.rpm = Math.max(v.rpm, m * m * E.red);
    if (v.sweep > 1.1) v.sweep = -1;
  }
  v.mean = revTo(v.mean, v.rpm, dt, v.cut ? 0.25 : 0.03);
  if (v.t >= v.due) { v.due = v.t + 0.18; v.num = Math.round(v.mean / 10) * 10; v.spd = Math.round(v.kmh); v.eng = Math.round(a[11] / 10) * 10 || 0; }
}
function revBusy() { return tab === 'rev' && Date.now() - RV.busy < 1500; }

/* ---- 踏板：按在哪里就是踩多深，按住可以上下推。两只脚能一起踩 ---- */

function revPress(h, y) {
  var el = h.el, v = Math.max(0.1, Math.min(1, (h.bottom - y) / h.high / 0.88));
  RV[el.dataset.pad] = v;
  RV.busy = Date.now();
  el.classList.add('down');
}
function revLift(id) {
  var el = RV.hold[id] && RV.hold[id].el;
  if (!el) return;
  delete RV.hold[id];
  RV[el.dataset.pad] = 0;
  el.classList.remove('down');
}
document.addEventListener('pointerdown', function (e) {
  var el = e.target.closest('[data-pad]');
  if (!el || !R || R.mode === 3) return;          // 跟随行车时只给人看
  var r = el.getBoundingClientRect();          // 踩下去会歪一点，位置按没踩时的算
  RV.hold[e.pointerId] = {el: el, bottom: r.bottom, high: r.height};
  if (el.setPointerCapture) try { el.setPointerCapture(e.pointerId); } catch (x) { }
  revPress(RV.hold[e.pointerId], e.clientY);
  if (!RV.state && el.dataset.pad === 'gas') toast('先点「启动」');
});
document.addEventListener('pointermove', function (e) { if (RV.hold[e.pointerId]) revPress(RV.hold[e.pointerId], e.clientY); });
['pointerup', 'pointercancel', 'lostpointercapture'].forEach(function (n) { document.addEventListener(n, function (e) { revLift(e.pointerId); }); });

/* ---- 弹窗 ---- */

function revCarSheet() {
  sheet('选发动机', function () {
    var groups = [];
    RL.forEach(function (x) { if (groups.indexOf(x.group) < 0) groups.push(x.group); });
    return groups.map(function (g) {
      return '<div class="sub">' + g + '</div><div class="says">' + RL.filter(function (x) { return x.group === g; }).map(function (x) {
        return '<button class="say' + (x.id === R.car ? ' cur' : '') + '" data-do="revCar:' + x.id + '"><div class="b">' + esc(x.name) + '</div><div class="d">' + esc(x.brief) + '</div></button>';
      }).join('') + '</div>';
    }).join('') + '<p class="para">声音由程序合成，不是实车录音。车名只说明是哪一类发动机。</p>';
  }, 0, 'wide');
  var cur = $('#sheet .cur');
  if (cur) cur.scrollIntoView({block: 'center'});
}
function revLookSheet() {
  sheet('选仪表', function () {
    return '<div class="looks">' + LOOKS.map(function (x) { return '<button class="' + (x[0] === revLook()[0] ? 'cur' : '') + '" data-do="revLook:' + x[0] + '"><img src="dash/see-' + x[0] + '.webp"><div class="b">' + x[1] + '</div></button>'; }).join('') + '</div>';
  }, 0, 'wide');
}
function revSoundSheet() {
  sheet('音效', function () {
    var E = revCar(), bus = R.mode === 3 && R.reads.sw, more = (R.both ? 1 : 0) + (bus ? 1 : 0) === 1;
    /* 两边都响、跟随行车时各多一行：多一行就每行挤一点，一屏放得下；多两行就往下滑，不挤，最下面那行露一半，看得出还有 */
    return '<div class="fit"' + (more ? ' style="margin-bottom:-.45rem"' : '') + '>' + REV_SET.concat(R.both ? [REV_GAP] : []).map(function (x) {
      var none = x[0] === 'turbo' && !E.turbo && !E.blower;
      if (x[0] === 'turbo' && E.blower) x = REV_BLOW;
      return line(x[1], none ? '这台没有涡轮' : '', none ? '' : seg('revTune:' + x[0], R[x[0]], x[2].map(function (n, i) { return [i, n]; })));
    }).concat(bus ? [line('读车内总线', '真实的转速和油门从这里来，只读', sw('revBusOn', bus === 2))] : []).map(function (x) { return more ? '<div style="margin-bottom:-.14rem">' + x + '</div>' : x; }).join('') + '</div>';
  });
}
var RevDo = {
  revStart: function () { toastOff(); RV.busy = Date.now(); revApi({op: 'start'}).then(refresh); },
  revStop: function () { revApi({op: 'stop'}).then(refresh); },
  /* 自动挡、空挡时按了，就是要自己换挡，改成手动 */
  revGear: function (d) {
    if (!RV.state) return toast('先点「启动」');
    var was = R.mode;
    revApi({op: 'gear', d: +d}).then(function (r) { if (r.ok && was !== 2) toast('已换成手动挡'); });
  },
  revMode: function (m) { revSet('mode', +m); },
  revCopy: function (v) { revSet('copy', v === '1'); },
  revBus: function () { revApi({op: 'bus'}); },
  revBusOn: function (v) { revApi({op: 'bus', on: v === '1'}); },
  revFollow: function (on) { RV.busy = Date.now(); revApi({op: 'follow', on: on === '1'}).then(refresh); },
  revPedals: function () {
    if (R.locked) return toast('请停车后设置踏板权限');
    if (R.reads.access === 'old') return Do.autoAgain('pedals');
    api('permission', {pedals: true});
  },
  revOut: function (v) {
    var both = v === '2', go = function () { revApi({op: 'set', out: true, both: both, sure: true}).then(refresh); };
    if (v === '0') return revSet('out', false);
    if (R.out) return go();
    hornSheet('rev', '最多连续响 ' + lasts(S.guard.loop) + '，停车时才能用' + (both ? '，开车后只在车内响' : '') + '。车外的声音晚半秒左右' + (both ? '，车内的跟着晚，两边才对得齐' : '') + '。居民区、学校、医院附近和夜间请不要用。', go);
  },
  revCars: revCarSheet, revLooks: revLookSheet, revSound: revSoundSheet,
  revCar: function (id) { closeSheet(); revSet('car', id); },
  revLook: function (id) { closeSheet(); revSet('look', id); },
  revTune: function (v) { var i = v.indexOf(':'); revSet(v.slice(0, i), +v.slice(i + 1)); },
  revWide: function () { revWide(!RV.wide); }
};
function revWide(on) {
  if (on === RV.wide) return false;
  RV.wide = on;
  document.body.classList.toggle('wide', on);
  RV.key = '';          // 宽窄不一样，两头摆的东西也不一样，重摆一遍
  if (tab === 'rev') V.rev.paint();
  return true;
}
function revFit() { if (tab === 'rev' && RV.dash) { RV.dash.fit(); RV.busy = Date.now(); } }
/** 离开这一页：没有人踩油门了，关掉。跟着车速的接着响 */
function revLeave() {
  Object.keys(RV.hold).forEach(revLift);
  revWide(false);
  if (RV.dash) RV.dash.drop();
  RV.dash = null;
  if (RV.state && R.mode !== 3) api('rev', {op: 'stop'});
  RV.state = RV.mute = 0;
}
