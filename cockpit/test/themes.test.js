/* node --test test/themes.test.js  仪表的每个主题都画一遍，看该有的数写没写、颜色对不对。用假的画布，无需车机或网络。 */
'use strict';
const {test} = require('node:test');
const assert = require('node:assert/strict');
const {readFileSync, readdirSync} = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const WEB = path.join(__dirname, '../web');
let clock = 60000, said = [];
/* 只记写了什么字、什么颜色的画笔。贴图里写的字也记在一起 */
function pen() {
  const keep = [], me = {font: '10px x', fillStyle: '', globalAlpha: 1, textAlign: 'left'}, grad = () => ({addColorStop() {}});
  Object.assign(me, {save() { keep.push([me.font, me.fillStyle]); }, restore() { if (keep.length) [me.font, me.fillStyle] = keep.pop(); }, measureText: t => ({width: ('' + t).length * +/([\d.]+)px/.exec(me.font)[1] * .6}), fillText(t) { said.push([t, me.fillStyle]); }, fillRect() { said.push(['', me.fillStyle]); }, createLinearGradient: grad, createRadialGradient: grad, createPattern: () => ({}), getImageData: (x, y, w, h) => ({data: new Uint8ClampedArray(w * h * 4)})});
  return new Proxy(me, {get: (o, k) => k in o ? o[k] : () => {}, set: (o, k, v) => { o[k] = v; return true; }});
}
function element() { const g = pen(), e = {style: {}, dataset: {}, width: 300, height: 150, appendChild() {}, removeChild() {}, addEventListener() {}, getContext: k => k === '2d' ? g : null}; return e; }
const c = vm.createContext({performance: {now: () => clock}, console, document: {createElement: element, addEventListener() {}, fonts: {load() {}, check: () => true, addEventListener() {}}}, Image: function () {}, setTimeout() {}, location: {search: ''}});
c.window = c;
for (const f of ['soft', 'live', 'draw', 'media', 'wall', 'skin', 'factory', 'parts', 'hudparts', 'templates', 'board', 'charge', 'stage'].map(f => 'js/' + f).concat(readdirSync(WEB + '/themes').map(f => 'themes/' + f.replace('.js', '')))) vm.runInContext(readFileSync(path.join(WEB, f + '.js'), 'utf8'), c, {filename: f + '.js'});
const {THEMES, Stage, Live, P2, K2, SKINS, Templates} = vm.runInContext('({THEMES, Stage, Live, P2, K2, SKINS: typeof SKINS === "undefined" ? {} : SKINS, Templates})', c);
/* 每个主题一份；照片那个主题有几种表，各算一份 */
const ALL = Object.keys(THEMES).filter(k => k !== 'photo').map(k => [k, {theme: k}]).concat(['dial', 'titan', 'rouge', 'rider'].map(s => ['photo ' + s, {theme: 'photo', photoSkin: s}]));
const setting = o => Object.assign({cluster: '', clusterNav: 'turn', car: 'none', wallDim: 0, mediaList: []}, o);

/* 演示的路上，再改掉几项，走 n 个十分之一秒 */
function run(fix, n = 30, scene = 'drive', at = 26) { Live.demo(true, scene); Live.at = at; Live.fix = fix; Live.step = .1; for (let i = 0; i < n; i++) { clock += 100; Live.frame(); } return Live.D; }
const view = o => { const s = Stage(element(), 'cluster', {base: ''}); s.config(setting(o)); return s; };
/* 这个主题现在写的慢变的字 */
function words(o) { const s = view(o), th = THEMES[o.theme]; said = []; for (const k in P2.box) if (/^gr/.test(k)) delete P2.box[k]; th.slow(pen(), Live.D, s); return said; }
/* 一段字用的颜色，可能是一个一个写的。像素字先写白的再整块上色，所以紧跟着的两块颜色也算 */
const text = l => l.map(q => q[0]).join(''), cols = (l, t) => { const a = []; for (let i = 0; i < l.length; i++) { let s = ''; for (let j = i; l[i][0] && j < l.length && t.startsWith(s + l[j][0]); j++) { s += l[j][0]; if (s === t) { a.push(l[i][1]); for (let k = j + 1; k < j + 3 && l[k] && !l[k][0]; k++) a.push(l[k][1]); break; } } } return a; };

test('水温、变速箱油温：每个主题都直接写出来，没有数写 --', () => {
  assert.equal(ALL.length, 16);
  for (const [who, o] of ALL) {
    run({coolant: 88, gearOil: 74}); let l = words(o), t = text(l); assert.ok(t.includes('水温') && t.includes('变速箱'), who + ' 没写名字：' + t); assert.ok(cols(l, '88°').length, who + ' 没写水温：' + t); assert.ok(cols(l, '74°').length, who + ' 没写油温：' + t);
    run({coolant: null, gearOil: null}); t = text(words(o)); assert.ok(!/null|NaN|undefined/.test(t) && t.includes('水温') && t.includes('--'), who + ' 没有数时：' + t);
  }
});

test('偏高变黄，过热变红，没热起来发蓝；过热加一句话', () => {
  const on = k => P2.HEAT.map(q => q[k]);
  for (const [who, o] of ALL) for (const [w, g, k, say] of [[31, 24, 'cold', ''], [107, 113, 'warn', ''], [115, 127, 'bad', '水温、变速箱都过热，靠边停车']]) {
    const D = run({coolant: w, gearOil: g}), l = words(o); assert.equal(D.warn.filter(t => /水温|变速箱/.test(t)).join(), say);
    for (const [v, n] of [[w, '水温'], [g, '变速箱']]) { const c = cols(l, v + '°').concat(cols(l, n + v + '°C')); assert.ok(c.some(c => on(k).includes(c)), who + ' 的' + n + ' ' + v + '° 颜色不对：' + c); }
  }
});

test('分档有回差，坏数闪一下不算；停着时不叫人靠边停车', () => {
  const lv = () => Live.D.temps[0].lv; run({coolant: 95}); assert.equal(lv(), '');
  run({coolant: 130}, 8); assert.equal(lv(), '', '才半秒多就红了'); run({coolant: 95}, 3); run({coolant: 105}, 30); assert.equal(lv(), 'warn'); run({coolant: 104}, 30); assert.equal(lv(), 'warn'); run({coolant: 102}, 2); assert.equal(lv(), '');
  run({coolant: 112}, 30); assert.equal(lv(), 'bad'); run({coolant: 111}, 30); assert.equal(lv(), 'bad'); run({coolant: 109}, 30); assert.equal(lv(), 'warn');
  run({coolant: 113, gear: 'P', speed: 0}, 30, 'park', 10); assert.deepEqual(Array.from(Live.D.warn).filter(t => /水温/.test(t)), ['水温过高']);
});

test('不管投着什么，都要水温：过热了哪个画面都得提醒', () => {
  run({}); for (const o of [{theme: 'offroad'}, {theme: 'cat', cluster: 'cinema'}, {theme: 'photo'}, {theme: 'race', cluster: 'music'}]) assert.ok(view(o).need().includes('slow'), JSON.stringify(o));
  const h = Stage(element(), 'hud', {base: ''}); h.config({hud: 'mini'}); assert.ok(h.need().includes('slow'));
});

/* 充电：接着上一刻往下走 n 个十分之一秒，交回现在是不是充电画面 */
const PARK = {use: {k: 'park', kw: 2.4, ac: 2, kwh: .8, min: 20}, power: 2.4}, more = (s, fix, n = 1) => { Live.fix = fix; for (let i = 0; i < n; i++) { clock += 100; Live.frame(); s.frame(); } return s.charging; };
function charger(o, which = 'cluster', opt) { const s = Stage(element(), which, Object.assign({base: '', now: true}, opt)); s.config(setting(o)); Live.demo(true, 'charge'); Live.at = 10; Live.step = .1; return s; }

test('充电画面：停稳了、真在充才换过去；有一样不对，当场换回来', () => {
  const s = charger({theme: 'offroad'}), on = () => more(s, {}, 20);
  assert.equal(more(s, PARK, 30), false); assert.equal(more(s, {}, 12), false, '才一秒多就换了'); assert.equal(more(s, {}, 8), true); assert.notEqual(s.th, THEMES.offroad); assert.equal(s.id, 'offroad');
  assert.equal(more(s, PARK), false, '拔了枪还留着'); assert.equal(s.th, THEMES.offroad); assert.equal(on(), true);
  assert.equal(more(s, {eng: 1, rpm: 1100}), false, '发动机转着'); assert.equal(on(), true);
  assert.equal(more(s, {gear: 'D1'}), false, '挂了 D'); assert.equal(on(), true);
  assert.equal(more(s, {speed: 4}, 4), false, '车在走'); assert.equal(on(), true);
  assert.equal(more(s, {speed: 30, gear: 'D2'}, 60), false); assert.equal(on(), true);
  s.config(setting({theme: 'offroad', charge: false})); assert.equal(more(s, {}), false, '设置里关了'); assert.equal(on(), false); s.config(setting({theme: 'offroad', charge: true})); assert.equal(on(), true);
  Live.demo(false); assert.equal(more(s, {}), false, '数断了');
});

test('充电画面：刚打开就在充的，不用再等；HUD 和中控上的预览不换', () => {
  const s = charger({theme: 'cat', cluster: 'cinema'}); assert.equal(more(s, {}, 2), true); assert.equal(s.board.items.length, 0, '自绘的组件要收起来'); more(s, PARK); assert.ok(s.board.items.length > 0);
  assert.equal(more(charger({hud: 'clean'}, 'hud'), {}, 30), false); assert.equal(more(charger({theme: 'cat'}, 'cluster', {edit: true}), {}, 30), false);
});

test('充电画面：每个主题都有，该写的都写；不知道的写 -- 或者不写', () => {
  const all = s => { said = []; s.th.base(pen(), Live.D, s); s.th.slow(pen(), Live.D, s); for (const f of s.th.fast) { assert.ok(f.key(Live.D, s)); f.draw(pen(), Live.D, s); } return text(said).replace(/ /g, ''); };
  for (const [who, o] of ALL) {
    const s = charger(o), has = (t, l) => l.forEach(k => assert.ok(t.includes(k), who + ' 没写 ' + k + '：' + t)); assert.equal(more(s, {}, 3), true, who);
    has(all(s), ['71', '%', '正在充电', '6.6kW', '351V', '18.8A', '3.21kWh', '29分钟', '还要', '约1小时38分', '电续航', '74km', '车外', '4°C']);
    more(s, {soc: 30, power: -40, use: {k: 'charge', kw: -40, kwh: 2, min: 3, full: 21, to: 80}}, 5); has(all(s), ['30', '到80%', '21分钟']); assert.ok(!all(s).includes('约'), '车报的不写“约”');
    more(s, {soc: 64, amp: 1.2, power: .4, use: {k: 'charge', kw: .4, kwh: 0, min: 3, gun: 1}}, 5); has(all(s), ['插着枪，没在充电', '0kW']); assert.ok(!/还要|-0/.test(all(s)));
    more(s, {soc: 100, amp: 0, power: 0, use: {k: 'charge', kw: 0, kwh: 9, min: 300, gun: 1}}, 5); has(all(s), ['100', '充满了']);
    more(s, {soc: null, ev: null, dte: null, outTemp: null, volt: null, amp: null, power: null, use: {k: 'charge'}}, 5); const t = all(s); has(t, ['--']); assert.ok(!/null|NaN|undefined/.test(t), who + '：' + t);
  }
});

test('充电画面：电在走才动，不走就一笔都不画；画不出来就退回主题，不再换', () => {
  const s = charger({theme: 'suit'}), off = {soc: 64, power: .4, use: {k: 'charge', kw: .4, kwh: 0, min: 3, gun: 1}}; more(s, {}, 50); assert.equal(s.idle, false); more(s, off, 50); assert.equal(s.charging, true); assert.equal(s.idle, true); more(s, {}); assert.equal(s.idle, false);
  const icon = P2.icon, t = charger({theme: 'suit'}); P2.icon = () => { if (t.charging) throw new Error('坏了'); }; try { assert.equal(more(t, {}, 30), false); assert.equal(t.th, THEMES.suit); } finally { P2.icon = icon; } assert.equal(more(t, {}, 30), false);
});
