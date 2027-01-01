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
function element() { const g = pen(), e = {style: {}, dataset: {}, width: 300, height: 150, appendChild() {}, addEventListener() {}, getContext: k => k === '2d' ? g : null}; return e; }
const c = vm.createContext({performance: {now: () => clock}, console, document: {createElement: element, addEventListener() {}, fonts: {load() {}, check: () => true, addEventListener() {}}}, Image: function () {}, setTimeout() {}, location: {search: ''}});
c.window = c;
for (const f of ['soft', 'live', 'draw', 'media', 'wall', 'skin', 'factory', 'parts', 'hudparts', 'templates', 'board', 'stage'].map(f => 'js/' + f).concat(readdirSync(WEB + '/themes').map(f => 'themes/' + f.replace('.js', '')))) vm.runInContext(readFileSync(path.join(WEB, f + '.js'), 'utf8'), c, {filename: f + '.js'});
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
