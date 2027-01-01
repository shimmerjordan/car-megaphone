/* node --test test/projection.test.js  无需车机或网络。 */
'use strict';
const {test} = require('node:test');
const assert = require('node:assert/strict');
const {readFileSync} = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

function load(c, file) {
  const src = readFileSync(path.join(__dirname, '../web', file), 'utf8');
  return vm.runInContext(src, c, {filename: file});
}

function signals() {
  let now = 60000;
  const c = vm.createContext({performance: {now: () => now}});
  load(c, 'js/live.js');
  const live = vm.runInContext('Live', c);
  live.at = 33;
  return (values, set = {}, ms = 20) => {
    now += ms;
    const v = {};
    for (const [k, val] of Object.entries(values)) v[k] = [val, now];
    live.apply({now, link: now, v, set});
    return live.frame();
  };
}

test('退出演示立即使用 P 挡零速，清除转向灯、插值和旧车速', () => {
  const feed = signals();
  const d = feed({}, {demo: 'drive'});
  assert.ok(d.demo && d.spd > 0 && d.turnR);
  feed({gear: 'P', speed: 0, turn: 0, shown: 2});
  assert.equal(d.demo, false);
  assert.equal(d.kmh, '0');
  assert.equal(d.turnR || d.turnL, false);
  assert.equal(d.lamp.turnR, 0);
  assert.equal(feed({}, {}, 2100).kmh, '--');
  feed({}, {demo: 'park'});
  assert.equal(d.blink, 0);
  assert.equal(feed({}).kmh, '--');
});

test('动力表自己选：混动看转速和电功率，纯电看电功率，没有实测转速看能量输出', () => {
  const feed = signals(), on = (v, sec, set) => { let d; for (let i = 0; i < sec * 20; i++) d = feed(v, set, 50); return d; };
  const run = {gear: 'D3', speed: 40, eng: 2, power: 22, output: 35}, both = d => (d.split ? 'rpm+power' : d.pw.id);
  let d = on(Object.assign({}, run, {hyb: 1, rpm: 0}), 1);
  assert.equal(both(d), 'power');
  assert.equal(d.pw.text + d.pw.u, '22kW');
  assert.equal(d.ot.text, '35');
  // 混动：发动机停了又转，两样的位置都不换。转速五十一格
  d = on(Object.assign({}, run, {hyb: 2, rpm: 1310}), 3);
  assert.equal(both(d), 'rpm+power');
  assert.deepEqual([d.rp.text, d.el.text, d.ot.text], ['1300', '22', '35']);
  d = on(Object.assign({}, run, {hyb: 2, rpm: 0, eng: 0, power: -12, output: -18}), 8);
  assert.equal(both(d), 'rpm+power');
  assert.deepEqual([d.rp.text, d.el.text, d.ot.text], ['0', '-12', '-18']);
  assert.ok(d.el.k < 0 && d.ot.k < 0 && d.rp.k < .001);
  // 转速断一下不换，断久了才换
  assert.equal(both(on(Object.assign({}, run, {hyb: 2}), 2)), 'rpm+power');
  assert.equal(both(on(Object.assign({}, run, {hyb: 2}), 5)), 'output');
  // 不知道是混动还是纯电：发动机转过就当混动
  const other = signals(), blind = (v, n) => { let q; for (let i = 0; i < n; i++) q = other(v, {}, 50); return both(q); };
  assert.equal(blind(Object.assign({}, run, {rpm: 0, eng: 0}), 60), 'output');
  assert.equal(blind(Object.assign({}, run, {rpm: 1400}), 60), 'rpm+power');
  // 固定看转速：车上没给就是 --，不拿车速和挡位去算
  const none = on(Object.assign({}, run, {hyb: 2}), 3, {meter: 'rpm'});
  assert.deepEqual([none.rpm, none.pw.name, none.pw.text, none.pw.on], [null, '转速', '--', false]);
  // 发动机停了，车上就不再发转速：给过转速的当成 0，从来没给过的还是 --
  assert.equal(on(Object.assign({}, run, {hyb: 2, eng: 0}), 3, {meter: 'rpm'}).pw.text, '0');
  const mute = signals(); let q; for (let i = 0; i < 60; i++) q = mute(Object.assign({}, run, {hyb: 2, eng: 0}), {}, 50);
  assert.deepEqual([both(q), q.rp.text], ['output', '--']);
});

test('这款车的几个数从车型配置来：仪表车速、前轮角度、胎压上下限', () => {
  const at = spec => { const feed = signals(); let d; for (let i = 0; i < 60; i++) d = feed({gear: 'D1', speed: 50, steer: 173, tp0: 180}, spec ? {spec} : {}, 50); return d; };
  const a = at(null), b = at({shown: [1, 0], steer: 10, base: 3, tyre: [1.5, 3]});
  assert.deepEqual([a.kmh, Math.round(a.wheelDeg), a.tyre[0].bad], ['53', 10, true]);
  assert.deepEqual([b.kmh, Math.round(b.wheelDeg), b.tyre[0].bad], ['50', 17, false]);
});

test('前后的 g 用车上报的，车身点头抬头只看车速变没变；前桥锁没报过就不画', () => {
  const feed = signals(), on = (v, sec) => { let d; for (let i = 0; i < sec * 20; i++) d = feed(v, {}, 50); return d; };
  // 停在坡上：车上报的带着坡度，车身不该抬头
  let d = on({gear: 'P', speed: 0, accel: 1.96, four: 3}, 3);
  assert.ok(Math.abs(d.g[0] - .2) < .01 && Math.abs(d.push) < .001 && Math.abs(d.sway.p) < .01, [d.g[0], d.push, d.sway.p].join());
  assert.deepEqual([d.locks.length, d.lockF, d.lockR, d.all4], [0, null, null, true]);
  d = on({gear: 'P', speed: 0, four: 2, lockF: 0, lockR: 1}, 1);
  assert.equal(JSON.stringify(d.locks), JSON.stringify([['前桥锁', false], ['后桥锁', true]]));
});

test('第三格是 1 的由车机那边管：不动也一直算数，撤了才没有', () => {
  let now = 1e6; const c = vm.createContext({performance: {now: () => now}}); load(c, 'js/live.js'); const live = vm.runInContext('Live', c);
  const tell = v => { now += 1000; live.apply({now, link: now, v}); return live.frame(); };
  tell({pedal: [20, now, 1], throttle: [9, now]});
  for (let i = 0; i < 5; i++) tell({});
  assert.deepEqual([live.get('pedal'), live.get('throttle')], [20, null]);
  tell({pedal: null});
  assert.equal(live.get('pedal'), null);
  // 车机那边整个没了声音，它管着的也不算
  tell({pedal: [20, now, 1]}); now += 7000; live.frame();
  assert.equal(live.get('pedal'), null);
});

test('地图应用没了：车又走出两百米，离路口的米数还不变，导航的数全收掉；再来新的就回来', () => {
  const feed = signals(), nav = d => ({gear: 'D5', speed: 72, navIcon: 3, navDist: d, limit: 80, navRoad: '学院路'}), on = (v, sec) => { let d; for (let i = 0; i < sec * 20; i++) d = feed(v, {}, 50); return d; };
  let d; for (let i = 0; i < 300; i++) d = feed(nav(900 - i), {}, 50);
  assert.deepEqual([d.nav.on, d.nav.dist, d.limit], [true, 601, 80]);
  d = on(nav(601), 8);
  assert.deepEqual([d.nav.on, d.limit], [true, 80]);
  d = on(nav(601), 4);
  assert.deepEqual([d.nav.on, d.limit, d.nav.road], [false, null, null]);
  d = feed(nav(350));
  assert.deepEqual([d.nav.on, d.nav.dist, d.limit], [true, 350, 80]);
  // 停着等灯，多久都不收
  d = on(Object.assign(nav(350), {speed: 0}), 60);
  assert.ok(d.nav.on);
});

test('合起来的 G 值：左右那一份是算的，不知道方向盘就不写', () => {
  const feed = signals(), on = (v, sec) => { let d; for (let i = 0; i < sec * 20; i++) d = feed(v, {}, 50); return d; };
  assert.equal(feed({}).gs, null);
  assert.equal(on({gear: 'D3', speed: 40, accel: 1}, 2).gs, null);
  const d = on({gear: 'D3', speed: 40, accel: 1, steer: 173}, 3);
  assert.ok(Math.abs(d.gs - Math.hypot(1 / 9.81, d.g[1])) < .01 && d.g[1] > .5, [d.gs, d.g].join());
  // 停着不用看方向盘
  assert.ok(Math.abs(on({gear: 'P', speed: 0, accel: 0}, 3).gs) < .01);
});

test('挂进 P 看用电，充电看充了多少，一离开 P 就换回来', () => {
  const feed = signals(), on = (v, sec, set) => { let d; for (let i = 0; i < sec * 20; i++) d = feed(v, set, 50); return d; };
  const park = {gear: 'P', speed: 0, eng: 0, hyb: 2, rpm: 0, power: 2.5, output: 0, use: {k: 'park', kw: 2.63, ac: 2.1, low: .38, kwh: .84, back: 0, min: 35, avg: 1.44, left: 20.1, soc: 92}};
  let d = on(Object.assign({}, park, {gear: 'D1', speed: 20}), 3);
  assert.ok(d.split);
  // 倒车、挂 D 时路过一下 P 不算
  assert.ok(on(park, 1).split);
  d = on(park, 3);
  assert.equal(d.split, false);
  assert.deepEqual([d.pw.id, d.pw.name, d.pw.text, d.pw.u], ['use', '用电', '2.6', 'kW']);
  assert.ok(Math.abs(d.pw.p - 69.45) < .5, '刻度：2 是 60，4 是 90');
  assert.deepEqual([d.us.now, d.us.ac, d.us.sum, d.us.time, d.us.left, d.us.back, d.us.name], ['2.6', '2.1', '0.84', '35 分钟', '20 小时', '', '这次停车']);
  d = on(Object.assign({}, park, {power: -6.6, use: {k: 'charge', kw: -6.6, kwh: 3.21, min: 95, soc: 61}}), 3);
  assert.deepEqual([d.pw.id, d.pw.name, d.pw.text, d.us.sum, d.us.time, d.us.ac], ['use', '充电', '6.6', '3.21', '1 小时 35 分', '--']);
  assert.ok(d.pw.p < 0);
  assert.ok(on(Object.assign({}, park, {gear: 'R'}), .1).split);
  // 选了固定一种，停着照样看用电
  assert.equal(on(park, 3, {meter: 'output'}).pw.id, 'use');
  assert.equal(on(Object.assign({}, park, {gear: 'D1'}), 1, {meter: 'output'}).pw.id, 'output');
  // 断了写 --，不写 0
  d = feed({}, {}, 7000);
  assert.deepEqual([d.pw.text, d.el.text, d.ot.text, d.us.now, d.us.ac, d.us.on], ['--', '--', '--', '--', '--', false]);
});

test('往电池里充时写明是回收还是充电，稳住半秒多才换，往外给电就马上不写', () => {
  const feed = signals(), on = (v, sec) => { let d; for (let i = 0; i < sec * 20; i++) d = feed(v, {}, 50); return d; };
  const run = {gear: 'D3', speed: 40, eng: 2, hyb: 2, rpm: 1500}, go = (power, output, sec) => on(Object.assign({}, run, {power, output}), sec).el;
  assert.equal(go(22, 35, 3).word, '');
  assert.equal(go(-12, -18, 3).word, '回收');
  // 发动机边带车边充。晃一下不换
  assert.equal(go(-12, 30, .5).word, '回收');
  assert.equal(go(-12, 30, 2).word, '充电');
  const e = go(22, 35, 1);
  assert.equal(e.word, '');
  assert.ok(e.text[0] !== '-');
  // 没有能量输出时分不清，只说在充电；没有电功率就什么都不写
  assert.equal(go(-12, undefined, 9).word, '充电');
  assert.equal(go(undefined, 30, 9).word, '');
});

function element(tag) {
  const e = {tag, style: {}, dataset: {}, children: [], parentNode: null,
    appendChild(x) { e.children.push(x); x.parentNode = e; }, removeChild(x) { e.children.splice(e.children.indexOf(x), 1); x.parentNode = null; }};
  Object.defineProperty(e, 'innerHTML', {get: () => '', set() { e.children.forEach(x => { x.parentNode = null; }); e.children = []; }});
  return e;
}

/* 车机上的播放器：calls 是叫它放的，空的是叫它停；late 是定好时间要做的 */
function player(which) {
  const calls = [], late = [], c = vm.createContext({
    Bridge: {video: json => calls.push(json ? JSON.parse(json) : null)}, document: {createElement: element, fonts: {load() {}}},
    setTimeout: f => late.push(f), clearTimeout: n => { if (n) late[n - 1] = null; }
  });
  c.window = c;
  load(c, 'js/draw.js');
  load(c, 'js/media.js');
  const slot = (o = {}) => Object.assign({host: element(), x: 50, y: 40, w: 120, h: 75, p: {}}, o);
  return {c, calls, late, slot, deck: c.MediaDeck(which, '/', {})};
}
const CLIP = {n: 'x.mp4', k: 'v'}, PIC = {n: 'y.jpg', k: 'i'};

test('视频交给车机的播放器，位置、层次、透明度和边缘跟着组件', () => {
  const {deck, calls, slot, c} = player('cluster');
  const s = [slot({a: 35, f: 25, fs: 'lr', z: 3}), slot({x: 4, y: 6})];
  deck.sync(s, [CLIP, PIC], {});
  const {seq, ...first} = calls[0];
  assert.deepEqual(first, {name: 'x.mp4', loop: false, contain: false, x: 50, y: 40, w: 120, h: 75, opacity: 35, feather: 25, sides: 'lr', z: 3});
  assert.equal(calls.length, 1);
  assert.equal(s[1].host.children[0].src, '/media/y.jpg');
  // 底下是不透明的网页时，整块不透明，由网页自己淡出
  s[0] = Object.assign({}, s[0], {solid: true});
  deck.sync(s, [CLIP, PIC], {});
  assert.equal(calls[calls.length - 1].opacity, 100);
  assert.equal(calls[calls.length - 1].feather, 0);
  // 放完换下一个
  c.mediaEnded(calls[calls.length - 1].seq, '');
  assert.equal(s[0].host.children[0].src, '/media/y.jpg');
});

for (const which of ['hud', 'cluster']) test(which + '：挪位置不从头放，停下要收回，旧的回话不算', () => {
  const {deck, calls, slot, c, late} = player(which), s = slot({a: 80}), sync = (o = {}) => deck.sync([s], [CLIP], Object.assign({dim: which === 'hud' ? .5 : 1}, o));
  sync(); sync();
  assert.equal(calls.length, 1);
  assert.equal(calls[0].loop, true);
  assert.equal(calls[0].opacity, which === 'hud' ? 40 : 80);
  s.x = 60; sync();
  assert.equal(calls[1].x, 60);
  assert.equal(calls[1].seq, calls[0].seq);
  sync({paused: true});
  assert.equal(calls[2], null);
  sync({paused: false});
  assert.ok(calls[3].seq > calls[0].seq);
  c.mediaEnded(calls[0].seq, 'stale');
  assert.equal(s.host.children.length, 0);
  c.mediaEnded(calls[3].seq, 'error');
  assert.match(s.host.children[0].textContent, /放不了/);
  deck.stop();
  assert.equal(s.host.children.length, 0);
  assert.equal(late.filter(Boolean).length, 0);
});

test('一块屏同时只放一个视频：第二块改放图片，没有图片就写一句', () => {
  const {deck, calls, slot} = player('cluster'), s = [slot(), slot()];
  deck.sync(s, [CLIP, {n: 'z.mp4', k: 'v'}, PIC], {});
  assert.equal(calls.length, 1);
  assert.equal(s[1].host.children[0].src, '/media/y.jpg');
  const two = [slot(), slot()];
  deck.sync(two, [CLIP], {});
  assert.match(two[1].host.children[0].textContent, /一个视频/);
});

test('放指定的那个文件；文件没了就轮着放', () => {
  const {deck, calls, slot} = player('cluster');
  deck.sync([slot({p: {file: 'x.mp4', fit: 'contain'}})], [PIC, CLIP], {});
  assert.equal(calls[0].name, 'x.mp4');
  assert.equal(calls[0].loop, true);
  assert.equal(calls[0].contain, true);
  const s = slot({p: {file: '没有了.mp4'}});
  deck.sync([s], [PIC, CLIP], {});
  assert.equal(s.host.children[0].src, '/media/y.jpg');
});
