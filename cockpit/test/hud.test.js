/* node --test test/hud.test.js  HUD 的模板让不让得开原厂的字，平时和原厂只留车速限速时都查；再把每个模板画一遍，看写了什么、多大、挤不挤。无需车机或网络。 */
'use strict';
const {test} = require('node:test');
const assert = require('node:assert/strict');
const {readFileSync} = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

let clock = 60000;
const c = vm.createContext({performance: {now: () => clock}, document: {createElement: () => ({getContext: () => null}), fonts: {load() {}, check: () => true}}});
c.window = c;
for (const f of ['live', 'draw', 'skin', 'parts', 'hudparts', 'factory', 'templates']) vm.runInContext(readFileSync(path.join(__dirname, '../web/js', f + '.js'), 'utf8'), c, {filename: f + '.js'});
const {Templates, Factory, Parts, P2, Live} = vm.runInContext('({Templates, Factory, Parts, P2, Live})', c), BOX = Factory.BOX;

const ids = Templates.list('hud').map(t => t.id), plain = x => JSON.parse(JSON.stringify(x));
const set = (o = {}) => Object.assign({hud: 'clean', hudMid: true, hudX: 0, hudY: 0, hudZoom: 1}, ...Object.keys(BOX).map(k => ({[k]: BOX[k][0]})), o);
const hits = (q, r, d) => q.x < r[0] + r[2] - d && r[0] < q.x + q.w - d && q.y < r[1] + r[3] - d && r[1] < q.y + q.h - d;
/* 每个组件都在看得见的范围里，也不压原厂的字。平时那些字是照实拍量的，差一两个像素不算 */
function clear(l, s) {
  const zones = Factory.zones('hud', s);
  for (const q of l.items) {
    const who = l.id + ' 的 ' + q.k + ' ' + [q.x, q.y, q.w, q.h] + '，设置 ' + JSON.stringify(s);
    assert.ok(q.x >= 25 && q.x + q.w <= 442 && q.y >= 2 && q.y + q.h <= 228, '出了看得见的范围：' + who);
    assert.ok(q.w >= 16 && q.h >= 8, '太小：' + who);
    for (const r of zones) assert.ok(!hits(q, r, s.hudMid ? .6 : 2), '压到原厂的' + r[4] + '：' + who);
  }
}

test('两种排法都不压原厂的字', () => {
  assert.equal(ids.length, 9);
  for (const hudMid of [false, true]) for (const id of ids) clear(Templates.get('hud', id, set({hudMid})), set({hudMid}));
});

test('只留车速和限速时，还是那个模板，转向大得多', () => {
  const area = l => l.items.filter(q => q.k === 'nav').map(q => q.w * q.h)[0];
  for (const id of ids) {
    const a = Templates.get('hud', id), b = Templates.get('hud', id, set());
    for (const k of ['id', 'name', 'base', 'skin', 'c', 'bg']) assert.equal(a[k], b[k], id + ' 的 ' + k + ' 变了');
    assert.notDeepEqual(plain(a.items), plain(b.items), id + ' 没有大的排法');
    if (area(a)) assert.ok(area(b) > area(a) * 1.5, id + ' 的转向没有变大');
  }
});

test('框挪了、改了大小也让得开：挪 30 以内一样不少，挪到头转向还在', () => {
  const steps = (k, n) => Array.from({length: n}, (_, i) => Math.round(BOX[k][1] + (BOX[k][2] - BOX[k][1]) * i / (n - 1))), kinds = l => l.items.map(q => q.k).join();
  for (const id of ids) {
    const all = kinds(Templates.get('hud', id, set()));
    for (const hudBoxX of [210, 225, 240, 255, 270]) for (const hudBoxY of [110, 125, 140, 155, 170]) {
      const s = set({hudBoxX, hudBoxY}), l = Templates.get('hud', id, s);
      clear(l, s);
      assert.equal(kinds(l), all, id + ' 少了东西，框在 ' + hudBoxX + ',' + hudBoxY);
    }
    for (const hudBoxX of steps('hudBoxX', 5)) for (const hudBoxY of steps('hudBoxY', 6)) for (const hudBoxW of steps('hudBoxW', 4)) for (const hudBoxH of steps('hudBoxH', 4)) {
      const s = set({hudBoxX, hudBoxY, hudBoxW, hudBoxH}), l = Templates.get('hud', id, s), nav = l.items.filter(q => q.k === 'nav')[0];
      clear(l, s);
      if (id !== 'trail') assert.ok(nav && nav.w >= 56 && nav.h >= 60, id + ' 的转向没地方了：' + JSON.stringify(s));
    }
  }
});

test('整个画面挪了、缩放了，原厂的字不跟着动，照样让得开', () => {
  for (const id of ids) for (const hudX of [-60, -20, 0, 20, 60]) for (const hudY of [-40, 0, 40]) for (const hudZoom of [.8, 1, 1.2]) {
    const s = set({hudX, hudY, hudZoom});
    clear(Templates.get('hud', id, s), s);
  }
  const r = Factory.zones('hud', set({hudX: 10, hudY: -6, hudZoom: 1.2}))[0];
  /* 反过来挪回去，要正好是屏上的框 */
  assert.deepEqual([(r[0] - 240) * 1.2 + 250, (r[1] - 120) * 1.2 + 114, r[2] * 1.2, r[3] * 1.2].map(Math.round), [170, 85, 140, 110]);
});

test('对准用的框正好围住，只在只留车速和限速时画，不写进模板', () => {
  const s = set({hudAim: true}), l = Templates.now('hud', s), n = Templates.get('hud', 'clean', s).items.length, f = plain(l.items.slice(n));
  assert.deepEqual(f.map(q => [q.k, q.x, q.y, q.w, q.h]), [['plate', 170, 85, 140, 2], ['plate', 170, 193, 140, 2], ['plate', 170, 85, 2, 110], ['plate', 308, 85, 2, 110]]);
  assert.equal(Templates.now('hud', set({hudAim: true, hudMid: false})).items.length, Templates.get('hud', 'clean').items.length);
  assert.equal(Templates.now('hud', s).items.length, n + 4);
  assert.equal(Templates.now('cluster', Object.assign({cluster: 'navi'}, s)).items.length, Templates.get('cluster', 'navi').items.length);
});

test('自己拼的排法不跟着换；网页不认识的组件丢掉', () => {
  const own = {name: '', base: 'clean', bg: 'none', skin: 'clean', c: '', items: [{k: 'nav', x: 30, y: 40, w: 80, h: 90}, {k: 'gone', x: 1, y: 1, w: 50, h: 50}]};
  for (const hudMid of [false, true]) assert.deepEqual(plain(Templates.now('hud', set({hud: 'own', hudLayout: own, hudMid})).items), [own.items[0]]);
  assert.equal(own.items.length, 2);
  const ok = Object.assign({}, own, {items: own.items.slice(0, 1)});
  assert.equal(Templates.known(ok), ok);
  for (const w of ['cluster', 'hud']) for (const t of Templates.list(w)) for (const mid of [false, true]) for (const q of Templates.get(w, t.id, set({hudMid: mid})).items) assert.ok(Parts.all[q.k], t.id + ' 用了没有的组件 ' + q.k);
});

test('自带的仪表模板都写着水温；以前选了“地图”的换成“清晰”，排法里地图那块丢掉', () => {
  const heat = q => q.k === 'temp' || q.k === 'status' && !(q.p && q.p.hush) || q.k === 'data' && q.p.d.includes('water');
  for (const t of Templates.list('cluster')) assert.ok(Templates.get('cluster', t.id).items.some(heat), t.name + ' 没写水温');
  for (const hudMid of [false, true]) assert.equal(Templates.now('hud', set({hud: 'map', hudMid})).id, 'clean');
  const l = {bg: 'none', skin: 'clean', c: '', items: [{k: 'map', x: 612, y: 128, w: 690, h: 452}, {k: 'nav', x: 630, y: 140, w: 300, h: 200}]};
  assert.deepEqual(plain(Templates.now('cluster', {cluster: 'own', clusterLayout: l}).items), [l.items[1]]);
});

/* ---------------------------------------------------------------- 画出来是什么样 */
/* 只记字的画笔：写了什么、在哪、多高、多宽、什么颜色。汉字一个字宽，别的按半个多一点算，1 窄一些，和真字体差不多。一位一位写的数连起来记成一段，head 是头一位的中间 */
function pen() {
  const said = [], keep = [], me = {said, marks: 0, font: '10px x', fillStyle: '', globalAlpha: 1, m: [1, 0, 1, 0], textAlign: 'left'}, size = () => +/([\d.]+)px/.exec(me.font)[1];
  const wide = t => [...t].reduce((a, q) => a + (/[\u2e80-\uffff]/.test(q) ? 1 : /[. ·:]/.test(q) ? .25 : q === '1' ? .34 : .52), 0) * size();
  Object.assign(me, {
    save() { keep.push([me.m.slice(), me.font, me.fillStyle, me.globalAlpha, me.textAlign]); }, restore() { [me.m, me.font, me.fillStyle, me.globalAlpha, me.textAlign] = keep.pop(); },
    translate(x, y) { me.m[1] += me.m[0] * x; me.m[3] += me.m[2] * y; }, scale(x, y) { me.m[0] *= x; me.m[2] *= y; }, measureText: t => ({width: wide(t)}),
    fillText(t, x, y) {
      me.marks++; const mid = me.textAlign === 'center', w = wide(t) * Math.abs(me.m[0]), q = {t, x: me.m[1] + me.m[0] * x - (mid ? w / 2 : 0), y: me.m[3] + me.m[2] * y, z: size() * Math.abs(me.m[2]), w, col: me.fillStyle, a: me.globalAlpha, mid}, p = said[said.length - 1]; q.head = q.x + w / 2;
      if (mid && p && p.mid && p.y === q.y && p.z === q.z && Math.abs(q.x - p.x - p.w) < q.z * .3) { p.t += t; p.w = q.x + w - p.x; } else said.push(q);
    }, fill() { me.marks++; }, stroke() { me.marks++; }, fillRect() { me.marks++; },
    createLinearGradient: () => ({addColorStop() {}}), createRadialGradient: () => ({addColorStop() {}})
  });
  return new Proxy(me, {get: (o, k) => k in o ? o[k] : () => {}, set: (o, k, v) => { o[k] = v; return true; }});
}
const S = {which: 'hud', sweep: 0, nav: () => Live.D.nav.on ? Live.D.nav : null};
/* 演示第 26 秒在路上、有导航，再改掉几项。走 2 秒，等数稳下来 */
const no = s => s.split(' ').reduce((o, k) => Object.assign(o, {[k]: null}), {}), noNav = no('navIcon navDist navRoad navCur navLeft navTime navNext navAll navExit navRound navLamps lanes tmc light lights cam section sapa');
function drive(fix, scene = '') {
  Live.demo(true, scene); Live.at = 26; Live.fix = Object.assign({speed: 80}, fix); Live.step = .1;
  for (let i = 0; i < 20; i++) { clock += 100; Live.frame(); }
  return Live.D;
}
/* 车上什么数都没来 */
function silent() {
  Live.demo(false); Live.fix = null; clock += 1e6; Live.apply({now: clock, link: 0, v: {}, clear: true, set: {}});
  for (let i = 0; i < 20; i++) { clock += 100; Live.frame(); }
}
test('读不到日志的车：总线和适配服务给的数照样显示，它们也断了就收掉', () => {
  Live.demo(false); Live.fix = null; clock += 1e6;
  Live.apply({now: clock, link: 0, beat: clock, clear: true, set: {}, v: {soc: [55, clock - 60000, 1], mode: ['标准', clock - 100], speed: [42, clock - 100, 1]}}); Live.frame();
  assert.equal(Live.get('soc'), 55); assert.equal(Live.get('speed'), 42); assert.equal(Live.get('mode'), null); assert.ok(Live.D.live);
  clock += 7000; Live.frame();
  assert.equal(Live.get('soc'), null); assert.equal(Live.get('speed'), null); assert.ok(!Live.D.live);
});
const park = (use, fix) => drive(Object.assign({}, noNav, {speed: 0, gear: 'P', rpm: 0, eng: 0, use}, fix));
const GO = {
  油电都在用: {rpm: 1850, eng: 2, output: 32, power: 18.4}, 发动机停着: {rpm: 0, eng: 0, output: 12, power: 26.3}, 转得慢: {rpm: 850, eng: 2, output: 5, power: 3}, 地板油: {rpm: 5200, eng: 2, output: 100, power: 118},
  回收: {rpm: 0, eng: 0, output: -18, power: -12.4}, 边开边充: {rpm: 1650, eng: 2, output: 18, power: -6.2}
}, STOP = {停着: {k: 'park', kw: 2.63, ac: 2.1, kwh: .84, min: 35, left: 16}, 停了很久: {k: 'park', kw: .4, ac: 0, kwh: 12.84, min: 900}, 发动机在充: {k: 'park', kw: -5.2, kwh: 1.1, min: 20}};
const draw = (it, L) => { const g = pen(); Parts.draw(g, it, Live.D, L.skin, L.c, S); return g; };
const power = (w, h, s, skin = 'clean') => draw({k: 'power', x: 0, y: 0, w, h, p: {s}}, {skin, c: ''}).said, all = l => l.map(q => q.t).join(' ');
/* 模板里放“动力”的每种大小 */
const sizes = () => { const o = {}; for (const id of ids) for (const hudMid of [false, true]) { const l = Templates.get('hud', id, set({hudMid})); for (const q of l.items) if (q.k === 'power') o[[q.w, q.h, q.p && q.p.s || 'bar', l.skin]] = 1; } return Object.keys(o).map(k => k.split(',')).map(k => [+k[0], +k[1], k[2], k[3]]); };

test('三个数：数怎么变，单位都不挪；往回充不写负号，“回收”只写一次', () => {
  assert.ok(sizes().length >= 8);
  for (const [w, h, s, skin] of sizes()) {
    const who = JSON.stringify([w, h, s, skin]); let was = null;
    for (const k in GO) {
      drive(GO[k]); const l = power(w, h, s, skin), at = ['rpm', '%', 'kW'].map(u => l.filter(q => q.t === u).map(q => [Math.round(q.x), Math.round(q.y)]).join()), t = all(l);
      assert.ok(at.every(Boolean), k + ' 少了一个数：' + t + ' ' + who);
      if (was) assert.deepEqual(at, was, k + ' 的单位挪了 ' + who); was = at;
      assert.ok(!/-/.test(t), '写了负号：' + t);
      assert.equal(t.split('回收').length - 1, k === '回收' ? 1 : 0, k + '：' + t);
      assert.equal(/充/.test(t), k === '边开边充', k + '：' + t);
    }
  }
});

test('数在变时，每一位都在原地', () => {
  for (const [w, h, s, skin] of sizes()) {
    const at = [2000, 2100, 1100, 1750, 2450].map(rpm => { drive({rpm, eng: 2, output: 32, power: 18.4}); const q = power(w, h, s, skin).find(q => q.t === '' + rpm); assert.ok(q, rpm + ' 没写 ' + [w, h, s, skin]); return +q.head.toFixed(1); });
    assert.deepEqual(at, at.map(() => at[0]), '头一位挪了 ' + [w, h, s, skin]);
  }
});

test('纯电只写两个数，没有空着的转速；车上没给转速的，不写', () => {
  for (const [w, h, s, skin] of sizes()) {
    drive({hyb: 1, rpm: 0, eng: 0, output: 9, power: 13});
    const t = all(power(w, h, s, skin)); assert.ok(/输出/.test(t) && /\b9\b/.test(t) && /13/.test(t) && !/rpm|转速/.test(t), t);
  }
  drive({rpm: null, eng: 2, output: 30, power: 5}); for (let i = 0; i < 40; i++) { clock += 100; Live.frame(); }
  assert.equal(Live.D.rpm, null); assert.ok(!/rpm|转速/.test(all(power(380, 29, 'bar'))));
});

test('停在 P 挡看用电，充电时看充了多少', () => {
  for (const [w, h, s, skin] of sizes()) {
    const say = use => { park(use); return all(power(w, h, s, skin)); };
    let t = say(STOP.停着); for (const q of ['2.6', '2.1', '0.84', 'kWh']) assert.ok(t.includes(q), q + ' 没写：' + t); if (w > 108) for (const q of ['空调', '用了'].concat(w > 300 || h >= 60 ? '现在' : [])) assert.ok(t.includes(q), q + ' 没写：' + t);
    t = say(STOP.发动机在充); assert.ok(/充/.test(t) && t.includes('5.2') && !/-|现在|空调/.test(t), t);
    t = say({k: 'charge', kw: -52.31, kwh: 18.42, min: 22}); for (const q of ['52.3', '18.4', '71', '%']) assert.ok(t.includes(q), q + ' 没写：' + t); assert.ok(!/-|空调/.test(t), t);
  }
});

test('以前放得小的“动力”也排得下，数不挤在一起', () => {
  for (const [w, h] of [[150, 28], [212, 24], [288, 28], [78, 78], [120, 90], [200, 66], [300, 66], [90, 40]]) for (const s of ['bar', 'num']) for (const fix of Object.keys(GO).map(k => GO[k]).concat(Object.keys(STOP).map(k => STOP[k]))) {
    if (fix.k) park(fix); else drive(fix);
    const l = power(w, h, s); assert.ok(l.length >= 2, '什么都没写 ' + [w, h]);
    for (const a of l) {
      assert.ok(a.x >= -1.5 && a.x + a.w <= w + 1.5, a.t + ' 出了框 ' + [w, h, s] + ' ' + all(l));
      for (const b of l) if (a !== b && Math.abs(a.y - b.y) < 6) assert.ok(a.x + a.w <= b.x + .5 || b.x + b.w <= a.x + .5, a.t + ' 压着 ' + b.t + ' ' + [w, h, s] + ' ' + all(l));
    }
    /* 太小的框里写不下“回收”，至少是绿的 */
    if (fix === GO.回收) assert.ok(w < 200 && l.some(q => q.t === 'kW' && q.col === '#4fe3a4') || /回收|充/.test(all(l)), '看不出是往回充 ' + [w, h, s] + ' ' + all(l));
  }
});

test('每个模板在每种情况下：字够大、够亮，没有数就空着，同一处不画两样', () => {
  const states = [];
  for (const nav of [0, 1]) for (const dir of [0, 1]) for (const lane of [0, 1]) for (const warn of [0, 1]) for (const still of [0, 1]) {
    if (lane && !nav) continue; const f = Object.assign({}, nav ? {} : noNav, lane ? {} : {lanes: null}, dir ? {} : {heading: null}, warn ? {dT: 1, tp0: 170} : {cam: null});
    states.push([JSON.stringify({nav, dir, lane, warn, still}), () => still ? drive(Object.assign(f, {speed: 0, gear: 'P', rpm: 0, eng: 0, use: STOP.停着})) : drive(Object.assign(f, GO.油电都在用))]);
  }
  states.push(['什么数都没有', silent]);
  for (const [what, go] of states) {
    go();
    for (const id of ids) for (const hudMid of [false, true]) {
      const l = Templates.get('hud', id, set({hudMid})), on = [];
      for (const it of l.items) {
        const g = draw(it, l), who = id + ' 的 ' + it.k + '，' + (hudMid ? '大' : '平时') + '，' + what;
        for (const q of g.said) {
          assert.ok(q.z >= (/\d/.test(q.t) ? 17.95 : 15.95), '字小了：' + q.t + ' ' + q.z.toFixed(1) + '，' + who);
          assert.ok(!/--|没有|undefined|NaN|null/.test(q.t), '没有数还写：' + q.t + '，' + who);
          const a = /rgba\(.*,([\d.]+)\)/.exec(q.col); assert.ok(!a || a[1] >= .85, '字暗了：' + q.t + ' ' + q.col + '，' + who);
        }
        if (g.marks) on.push(it);
      }
      for (const a of on) for (const b of on) if (a.i < b.i || on.indexOf(a) < on.indexOf(b)) assert.ok(!hits(a, [b.x, b.y, b.w, b.h], 3), id + '：' + a.k + ' 和 ' + b.k + ' 画在一处，' + (hudMid ? '大' : '平时') + '，' + what);
    }
  }
});

test('自己往 HUD 上加哪个组件、哪种样式，没有数都是空着', () => {
  silent(); const wrong = [];
  for (const k of Parts.ids) for (const [s] of Parts.all[k].styles) { const [w, h] = Parts.all[k].size.h, t = draw({k, x: 0, y: 0, w, h, p: {s}}, {skin: 'clean', c: ''}).said.map(q => q.t); if (t.some(q => /--|没有|undefined|NaN|null/.test(q))) wrong.push(k + ' ' + s + '：' + t.join(' ')); }
  assert.deepEqual(wrong, []);
});

test('水温、油温：一行一个，窄了换短名字，变色和提醒跟着数走，没报的那样不写', () => {
  const t = (fix, k = 'temp', w = 86, h = 48, skin = 'trail') => { drive(Object.assign({}, noNav, fix)); return draw({k, x: 0, y: 0, w, h}, {skin, c: ''}).said.sort((a, b) => Math.abs(a.y - b.y) > 9 ? a.y - b.y : a.x - b.x); }, col = (l, s) => l.filter(q => q.t.includes(s)).map(q => q.col)[0];
  let l = t({coolant: 88, gearOil: 74}); assert.match(all(l), /水温.*88.*变速箱.*74/); for (const q of l) assert.ok(q.x >= -.5 && q.x + q.w <= 86.5, '出框了：' + q.t);
  l = t({coolant: 108, gearOil: 127}); assert.match(all(l), /水温.*108.*油温.*127/); assert.equal(col(l, '108'), P2.HEAT[0].warn); assert.equal(col(l, '127'), P2.HEAT[0].bad);
  assert.doesNotMatch(all(t({coolant: 88, gearOil: null})), /变速箱|油温|--/);
  assert.match(all(t({coolant: 88}, 'status', 400, 28)), /续航.*水温 88°/); assert.match(all(t({coolant: 108}, 'status', 400, 28)), /^水温偏高 108°$/); assert.match(all(t({coolant: 115}, 'status', 400, 28)), /水温过高，靠边停车/);
});

test('车上自带的高德只给几点到：写几点到，不写没有的转向、路程和时间', () => {
  const own = eta => drive(Object.assign({}, noNav, {navEta: eta, coolant: 88})), t = (which, k, w, h, p = {}) => { const g = pen(); own('16:35'); Parts.draw(g, {k, x: 0, y: 0, w, h, p}, Live.D, 'clean', '', Object.assign({}, S, {which})); return all(g.said); };
  assert.match(t('hud', 'status', 400, 28), /^16:35 到.*水温 88°$/); assert.equal(t('hud', 'eta', 110, 60), '16:35 到'); assert.equal(t('hud', 'nav', 86, 128), '');
  assert.match(t('cluster', 'status', 676, 70), /^16:35 到.*水温 88°$/); assert.equal(t('cluster', 'eta', 300, 110), '16:35 到'); assert.equal(t('cluster', 'nav', 430, 130), '16:35 到');
  /* 仪表的“导航”那一份：有提醒时让开 */
  const l = Templates.get('cluster', 'navi'), shown = fix => { drive(Object.assign({}, noNav, {navEta: '16:35'}, fix)); return l.items.map(it => { const g = pen(); Parts.draw(g, it, Live.D, l.skin, l.c, Object.assign({}, S, {which: 'cluster'})); return all(g.said); }).join('|'); };
  assert.match(shown(), /16:35 到/); assert.doesNotMatch(shown({dT: 1}), /16:35/); assert.match(shown({dT: 1}), /尾门未关/);
  for (const k of ['nav', 'eta', 'status']) { const key = eta => { own(eta); return Parts.all[k].key(Live.D, {}, S); }; assert.notEqual(key('16:35'), key('16:36'), k + ' 换了时间没有重画'); }
});

test('让位、出来、换词的那一刻都会重画', () => {
  const key = p => Parts.all.power.key(Live.D, p, S), num = {s: 'num', rest: 'alert'};
  drive({cam: null}); const a = key(num), b = key({only: 'park'}); drive({cam: null, dT: 1}); assert.notEqual(key(num), a); assert.equal(key({only: 'park'}), b);
  park(STOP.停着); assert.notEqual(key({only: 'park'}), b);
  drive(Object.assign({cam: null}, GO.边开边充)); const c = key(num); assert.equal(Live.D.el.word, '充电'); Live.D.el.word = ''; assert.notEqual(key(num), c);
});

test('示意的原厂 HUD：照实拍的位置画；两个显示都关掉，车速和限速挪到框的中间', () => {
  /* 记下每段字写在屏上哪里 */
  const said = []; let at = [0, 0]; const g = new Proxy({}, {get: (_, k) => (x, y) => { if (k === 'save' || k === 'restore') at = [0, 0]; if (k === 'translate') at = [x, y]; }, set: () => true});
  P2.t = (_, t, x, y) => said.push([t, at[0] + x, at[1] + y]); P2.rr = () => 0;
  const draw = (drv, navi, shown) => { said.length = 0; at = [0, 0]; Factory.hudOver(g, {on: true, shown, limit: 60, in: {hudSw: 1, hudDrv: drv, hudNavi: navi}}); return plain(said); };
  const near = (a, b) => { assert.equal(a.length, b.length); a.forEach((q, i) => { assert.equal(q[0], b[i][0]); assert.ok(Math.abs(q[1] - b[i][1]) < 1.5 && Math.abs(q[2] - b[i][2]) < 1.5, q + ' 该在 ' + b[i]); }); };
  /* 平时：2026-12-29 的实拍。居中：2027-01-01 的实拍。都是停着，车速 0；数字和 km/h 量的是底边，限速量的是圆心 */
  for (const [d, n] of [[1, 1], [1, 0], [0, 1]]) { at = [0, 0]; near(draw(d, n, 0), [['O', 170, 121], ['km/h', 170.5, 137], [60, 171.5, 164.5]]); }
  near(draw(0, 0, 0), [['O', 240, 127.5], ['km/h', 240, 145.5], [60, 242, 173]]);
  /* 三位数是推算的：每个数字占一样宽，也在框里 */
  const x = draw(0, 0, 188).slice(0, 3).map(q => q[1]), half = 21.5, b = Factory.zones('hud', set())[0];
  assert.ok(Math.abs(x[0] + x[2] - 480) < .1 && x[0] - half >= b[0] && x[2] + half <= b[0] + b[2], '三位数的车速出了框：' + x);
  /* 预览照设置里的框画 */
  Factory.use(set({hudBoxX: 210, hudBoxY: 150}));
  const s = Factory.from({spd: 88, limit: 60}), box = [140, 95, 140, 110];
  assert.equal(s.in.hudDrv + s.in.hudNavi, 0);
  said.length = 0; at = [0, 0];
  Factory.hudOver(g, s);
  for (const q of said) assert.ok(q[1] > box[0] && q[1] < box[0] + box[2] && q[2] > box[1] && q[2] < box[1] + box[3], '不在框里：' + q);
  Factory.use(set({hudMid: false}));
  assert.equal(Factory.from({spd: 1}).in.hudDrv, 1);
});
