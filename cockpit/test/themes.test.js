/* node --test test/themes.test.js  仪表的每个主题都画一遍，看该有的数写没写、颜色对不对。用假的画布，无需车机或网络。 */
'use strict';
const {test} = require('node:test');
const assert = require('node:assert/strict');
const {readFileSync, readdirSync, statSync} = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const WEB = path.join(__dirname, '../web');
let clock = 60000, said = [], drew = [];
/* 只记写了什么字、什么颜色的画笔。贴图里写的字也记在一起 */
function pen() {
  const keep = [], me = {font: '10px x', fillStyle: '', globalAlpha: 1, textAlign: 'left'}, grad = () => ({addColorStop() {}});
  Object.assign(me, {save() { keep.push([me.font, me.fillStyle]); }, restore() { if (keep.length) [me.font, me.fillStyle] = keep.pop(); }, measureText: t => ({width: ('' + t).length * +/([\d.]+)px/.exec(me.font)[1] * .6}), fillText(t) { said.push([t, me.fillStyle]); }, drawImage(i) { if (i && i.src) drew.push(i.src); }, fillRect() { said.push(['', me.fillStyle]); }, createLinearGradient: grad, createRadialGradient: grad, createPattern: () => ({}), getImageData: (x, y, w, h) => ({data: new Uint8ClampedArray(w * h * 4)})});
  return new Proxy(me, {get: (o, k) => k in o ? o[k] : () => {}, set: (o, k, v) => { o[k] = v; return true; }});
}
function element() { const g = pen(), e = {style: {}, dataset: {}, width: 300, height: 150, appendChild() {}, removeChild() {}, addEventListener() {}, getContext: k => k === '2d' ? g : null}; return e; }
function fresh() {
  const c = vm.createContext({performance: {now: () => clock}, console, document: {createElement: element, addEventListener() {}, fonts: {load() {}, check: () => true, addEventListener() {}}}, Image: function () {}, ImageData: function (d, w, h) { Object.assign(this, {data: d, width: w, height: h}); }, Path2D: function () { return new Proxy({}, {get: () => () => {}}); }, setTimeout() {}, location: {search: ''}}); c.window = c;
  for (const f of ['soft', 'live', 'draw', 'media', 'skin', 'factory', 'parts', 'hudparts', 'templates', 'board', 'charge', 'stage'].map(f => 'js/' + f).concat(readdirSync(WEB + '/themes').map(f => 'themes/' + f.replace('.js', '')))) vm.runInContext(readFileSync(path.join(WEB, f + '.js'), 'utf8'), c, {filename: f + '.js'});
  return c;
}
const c = fresh();
const {THEMES, Stage, Live, P2, K2, SKINS, Templates, Fade} = vm.runInContext('({THEMES, Stage, Live, P2, K2, SKINS: typeof SKINS === "undefined" ? {} : SKINS, Templates, Fade})', c);
/* 每个主题一份；照片那个主题有几种表，各算一份 */
const ALL = Object.keys(THEMES).filter(k => k !== 'photo').map(k => [k, {theme: k}]).concat(Object.keys(SKINS).map(s => ['photo ' + s, {theme: 'photo', photoSkin: s}]));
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

test('小电瓶：车报了每个主题都写，没报就整个没有；低了五秒才变颜色，不写提醒', () => {
  const on = k => P2.HEAT.map(q => q[k]), bare = l => text(l).replace(/ /g, '');
  for (const [who, o] of ALL) {
    run({volt12: 12.34}); let l = words(o), t = bare(l); assert.ok(t.includes('小电瓶') && t.includes('12.3V'), who + ' 没写：' + t);
    run({volt12: null}); assert.ok(!bare(words(o)).includes('电瓶'), who + ' 没报也占着位置'); assert.equal(Live.D.temps.length, 2);
    for (const [v, k] of [[11.7, 'warn'], [11.2, 'bad']]) { run({volt12: v}, 70); l = words(o); const c = cols(l, v + ' V').concat(cols(l, '' + v), cols(l, '小电瓶' + v + 'V')); assert.ok(c.some(c => on(k).includes(c)), who + ' 的 ' + v + ' V 颜色不对：' + c); assert.equal(Live.D.warn.join(), ''); }
  }
  const lv = () => Live.D.temps[2].lv; run({volt12: 12.4}, 10); assert.equal(lv(), ''); run({volt12: 11}, 40); assert.equal(lv(), '', '打火掉一下就红了'); run({volt12: 12.4}, 10); run({volt12: 11.8}, 90); assert.equal(lv(), ''); run({volt12: 11.7}, 90); assert.equal(lv(), 'warn'); run({volt12: 11.8}, 90); assert.equal(lv(), 'warn'); run({volt12: 11.9}, 3); assert.equal(lv(), '');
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

/* ---- 会动的背景。假的车机播放器：记下叫它放什么；图片一要就有 */
function player(f) {
  const asked = [], pics = [], was = c.Image; c.Bridge = {video(t) { asked.push(t ? JSON.parse(t) : null); }, log() {}}; c.Image = class { set src(v) { pics.push(v); this.url = v; this.width = 1920; this.height = 720; if (this.onload) this.onload(); } get src() { return this.url; } };
  try { f({asked, pics, now: () => asked[asked.length - 1] || null, on() { c.mediaOn(asked[asked.length - 1].seq); }}); } finally { delete c.Bridge; c.Image = was; }
}
/* 一秒 55 帧地走 ms 毫秒 */
const go = (s, ms) => { Live.step = .02; for (const end = clock + ms; clock < end;) { clock += 1000 / 55; Live.frame(); s.frame(); } }, pic = s => { drew = []; s.config(setting(Object.assign({}, s.set, {wallDim: s.set.wallDim ? 0 : .01}))); go(s, 300); return drew.some(u => /wall\.webp|scene\.webp/.test(u)); };

test('背景动起来：默认不动；打开了放循环片，画面出来以前、带不动的时候是那张不动的画', () => player(v => {
  run({}); const s = view({theme: 'rouge'}); go(s, 1000); assert.equal(v.now(), null, '默认就动了'); assert.equal(pic(s), true);
  s.config(setting({theme: 'rouge', motion: true})); go(s, 500); const q = v.now(); assert.deepEqual([q.name, q.loop, q.flat, q.x, q.y, q.w, q.h, q.z], ['@rouge', true, true, 0, 0, 1920, 720, -1]); assert.equal(pic(s), true, '片子还没出来就把画收了');
  v.on(); go(s, 300); assert.equal(pic(s), false, '片子出来了画还盖着'); assert.equal(v.now().seq, q.seq, '改别的设置不该从头放');
  // 慢一两次不算，一直慢才停
  const slow = () => s.film({fps: 14, want: 30, late: 9}), fine = () => s.film({fps: 30, want: 30, late: 0}); for (let i = 0; i < 4; i++) slow(); fine(); for (let i = 0; i < 4; i++) slow(); assert.equal(s.wallError, ''); assert.ok(v.now());
  slow(); assert.ok(s.wallError); assert.equal(v.now(), null); go(s, 300); assert.equal(pic(s), true);
  // 过五分钟再试，三次都不行就不试了；关掉再打开可以重来
  for (let n = 2; n <= 3; n++) { clock += 300000; go(s, 7000); assert.equal(v.now().name, '@rouge'); v.on(); go(s, 300); for (let i = 0; i < 5; i++) slow(); assert.equal(v.now(), null); }
  clock += 900000; go(s, 7000); assert.equal(v.now(), null); assert.ok(s.wallError);
  s.config(setting({theme: 'rouge'})); assert.equal(s.wallError, ''); s.config(setting({theme: 'rouge', motion: true})); go(s, 300); assert.equal(v.now().name, '@rouge');
}));

test('背景动起来：画面整个慢下来也停；放不出来就一直是那张画，不写字', () => player(v => {
  run({}); const s = view({theme: 'grim', motion: true}); go(s, 7000); v.on(); go(s, 300); Live.step = .1; for (let i = 0; i < 150 && !s.wallError; i++) { clock += 100; Live.frame(); s.frame(); } assert.ok(s.wallError, '一秒只有 10 帧还在放'); assert.equal(v.now(), null);
  const t = view({theme: 'grim', motion: true}); go(t, 500); said = []; c.mediaEnded(v.now().seq, '解码器不收'); go(t, 500); assert.equal(pic(t), true); assert.equal(t.wallError, '');
}));

test('背景动起来：一块屏只放一个视频，组件要放视频就让给它；编辑、截图时不动；换主题跟着换', () => player(v => {
  run({}); const own = l => ({theme: 'suit', motion: true, cluster: 'own', clusterLayout: {bg: 'scene', skin: 'clean', items: l}}), list = [{n: 'a.mp4', k: 'v'}, {n: 'b.jpg', k: 'i'}], box = {k: 'media', x: 100, y: 200, w: 400, h: 300};
  const s = view(own([])); go(s, 300); assert.equal(v.now().name, '@suit');
  s.config(setting(Object.assign(own([Object.assign({p: {file: 'a.mp4'}}, box)]), {mediaList: list}))); go(s, 300); assert.equal(v.now().name, 'a.mp4');
  s.config(setting(Object.assign(own([Object.assign({p: {file: 'b.jpg'}}, box)]), {mediaList: list}))); go(s, 300); assert.equal(v.now().name, '@suit');
  s.config(setting({theme: 'kart', motion: true})); go(s, 300); assert.equal(v.now().name, '@kart');
  s.config(setting({theme: 'cat', motion: true})); go(s, 300); { const q = v.now(), r = THEMES.cat.scene; assert.deepEqual([q.name, q.x, q.y, q.w, q.h, q.flat], ['@cat', r.x, r.y, r.w, r.h, true]); }
  s.config(setting({theme: 'cat', motion: true, cluster: 'own', clusterLayout: {bg: 'black', skin: 'clean', items: []}})); go(s, 300); assert.equal(v.now(), null, '黑底上没有背景可动');
  for (const opt of [{edit: true}, {now: true}]) { v.asked.length = 0; const t = Stage(element(), 'cluster', Object.assign({base: ''}, opt)); t.config(setting({theme: 'rouge', motion: true})); go(t, 300); assert.equal(v.now(), null, JSON.stringify(opt)); }
}));

test('背景动起来：自己的照片没有片子，只挪位置；关着就一笔都不多画', () => player(v => {
  run({}); const s = view({theme: 'photo', motion: true}); go(s, 300); assert.equal(v.now().name, '@photo'); assert.equal(s.moving(), 2);
  v.asked.length = 0; s.config(setting({theme: 'photo', photo: '7', photoFx: 'snow', motion: true})); go(s, 300); assert.equal(v.now(), null); more(s, {gear: 'P', speed: 0, pedal: 0}, 60); assert.equal(s.idle, false, '照片在挪，不能当没事');
  s.config(setting({theme: 'photo', photo: '7', photoFx: 'snow'})); more(s, {gear: 'P', speed: 0, pedal: 0}, 60); assert.equal(s.idle, true);
}));

test('背景动起来：说能动的主题都有片子，头尾齐全、能边下边放，加起来不超过 8 MB', () => {
  let all = 0; for (const id in THEMES) { const th = THEMES[id], s = view({theme: id}), f = path.join(WEB, 'loop', id + '.mp4'); assert.equal(s.moving(), 2, id + ' 不会动'); const b = readFileSync(f); all += statSync(f).size; assert.equal(b.toString('latin1', 4, 8), 'ftyp', id); assert.ok(b.indexOf('moov') < b.indexOf('mdat'), id + ' 的目录不在前头'); assert.ok(b.includes('avc1'), id + ' 不是 H.264'); assert.ok(th.loop); }
  assert.ok(all <= 8 << 20, (all / 1048576).toFixed(2) + ' MB'); assert.equal(readdirSync(path.join(WEB, 'loop')).length, Object.keys(THEMES).length, '有没人用的片子');
});

/* ---- 刚投上时的那行小字 */
test('刚投上的头八秒写一行“仅供参考”，过了就拿掉；换主题不再写，HUD、编辑、截图里没有', () => player(() => {
  const T = '仅供参考，请以原车仪表为准', put = (o, which, opt) => { const l = [], h = element(); h.appendChild = v => { l.push(v); }; h.removeChild = v => { l.splice(l.indexOf(v), 1); }; const s = Stage(h, which || 'cluster', Object.assign({base: ''}, opt)); s.config(setting(o)); said = []; return [s, () => l.find(v => v.className === 'note'), () => said.filter(q => q[0] === T).length]; };
  for (const [who, o] of ALL) {
    run({}); const [s, note, n] = put(o); go(s, 1000); assert.ok(note(), who + ' 没写'); const y = parseInt(note().style.top); assert.ok(y > 500 && y < 620, who + ' 放在 ' + y); go(s, 6500); assert.ok(note() && note().style.opacity !== '0', who + ' 没写够八秒'); go(s, 2500); assert.equal(note(), undefined, who + ' 还留着'); assert.equal(n(), 1, who + ' 画了不止一次');
  }
  const [s, note] = put({theme: 'rouge'}); go(s, 10000); s.config(setting({theme: 'titan'})); go(s, 2000); assert.equal(note(), undefined, '换个主题又写了');
  for (const q of [put({hud: 'clean'}, 'hud'), put({theme: 'rouge'}, 'cluster', {edit: true}), put({theme: 'rouge'}, 'cluster', {now: true}), put({theme: 'rouge'}, 'cluster', {quiet: true})]) { go(q[0], 3000); assert.equal(q[1](), undefined); assert.equal(q[2](), 0); }
  const q = put({cluster: 'cinema'}); go(q[0], 1000); assert.equal(q[1]().style.top, '575px');
}));

/* ---- 仪表上的转向小窗是原生的，盖在网页上面 */
test('转向小窗压住车速时，在它上沿补一条；没压住、收起来以后、HUD 和编辑里没有，没有车速写 --', () => player(() => {
  const win = {left: '150,218,450,338', right: '1306,218,450,338'}, at = {left: 'grim rider rouge suit titan', right: 'cat coast jade kart offroad', none: 'block race'};
  const put = (o, which, opt) => { const l = [], h = element(); h.appendChild = v => { l.push(v); }; const s = Stage(h, which || 'cluster', Object.assign({base: ''}, opt)); s.config(setting(o)); const e = l.find(v => v.className === 'kmh'); return (fix, none) => { run(fix, 12); said = []; go(s, 300); if (none) { Live.D.kmh = '--'; clock += 100; s.frame(); } return e.style.display === 'none' ? '' : [parseInt(e.style.left), parseInt(e.style.top), e.width].join(); }; };
  for (const [who, o] of ALL) {
    const show = put(o), side = Object.keys(at).find(k => at[k].split(' ').includes(o.theme)) || (o.photoSkin === 'dial' ? 'right' : 'left'); assert.equal(show({}), '', who);
    for (const k in win) { const t = show({turnWin: win[k]}); assert.equal(!!t, side === k, who + ' 打' + k + '：' + t); if (t) assert.equal(t, k === 'left' ? '150,164,450' : '1306,164,450', who); assert.equal(show({turnWin: ''}), '', who + ' 收不掉'); }
  }
  const show = put({theme: 'titan'}), now = () => said.filter(q => /^(--|\d+)$/.test(q[0])); show({turnWin: win.left}); show({turnWin: win.left, speed: 66, limit: 40}); assert.ok(now().some(q => q[1] === '#ff5a46'), '超速没变红');
  show({turnWin: win.left}, true); assert.ok(now().some(q => q[0] === '--'), '没有车速时写的是 ' + now());
  for (const [k, a, b] of [['bare', '', ''], ['cams', '', ''], ['cinema', 1, ''], ['scene', 1, ''], ['music', '', 1], ['navi', '', 1], ['trail', '', 1], ['video', '', 1]]) { const f = put({cluster: k}); assert.equal(!!f({turnWin: win.left}), !!a, k + ' 左'); assert.equal(!!f({turnWin: win.right}), !!b, k + ' 右'); }
  assert.equal(put({hud: 'clean'}, 'hud')({turnWin: win.left}), ''); assert.equal(put({theme: 'titan'}, 'cluster', {edit: true})({turnWin: win.left}), '');
}));

/* ---- 没人看的、用不着的，都要让出来 */
test('淡边的图片和三维车：两张遮罩取都有的地方，最底下那张写 source-over，不然车机的 Chrome 66 一点都不显示', () => {
  const how = z => { const e = {style: {}}; Fade.css(e, z); return [e.style.webkitMaskImage.split('linear-gradient').length - 1, e.style.webkitMaskComposite, e.style.opacity]; }, z = {w: 400, h: 200, a: 80, f: 10};
  assert.deepEqual(how(z), [2, 'source-in, source-over', '0.8']);
  assert.deepEqual(how(Object.assign({fs: 'lr'}, z)), [1, '', '0.8']);
  assert.deepEqual(how(Object.assign({}, z, {f: 0})), [0, '', '0.8']);
});

test('屏灭了什么都不做：不取数、不画，视频和摄像头收掉；亮了接着来', () => {
  const p = fresh(), asked = [], cams = [], layout = {bg: 'scene', skin: 'clean', items: [{k: 'cam', x: 200, y: 200, w: 400, h: 300, p: {seat: 'left'}}, {k: 'speed', x: 900, y: 200, w: 300, h: 200}]}; let todo = [], no = 0, pulls = 0;
  const later = (f, ms) => { todo.push([clock + ms, f, ++no]); return no; }, drop = n => { todo = todo.filter(q => q[2] !== n); }, live = ms => { for (const end = clock + ms; clock < end;) { clock++; const l = todo.filter(q => q[0] <= clock); todo = todo.filter(q => q[0] > clock); l.forEach(q => q[1]()); } }, last = l => l[l.length - 1];
  Object.assign(p, {URLSearchParams, setTimeout: later, clearTimeout: drop, setInterval() {}, requestAnimationFrame: f => later(f, 18), cancelAnimationFrame: drop, location: {search: '?s=cluster'}}); const box = element(); p.document.getElementById = () => box;
  let seen = '', drawn = 0, fast = 0; Object.defineProperty(box.style, 'visibility', {get: () => seen, set(v) { seen = v; if (!v) drawn = said.length; }});        // 显出来的那一刻，画过几笔字了
  p.Bridge = {pull() { pulls++; return JSON.stringify({run: 'a', now: clock, seq: pulls, link: clock, set: setting({theme: 'suit', motion: true, cluster: 'own', clusterLayout: layout}), v: {speed: [fast + 40 + pulls % 9, clock], gear: ['D3', clock]}}); }, video(t) { asked.push(t ? JSON.parse(t) : null); }, cam(t) { cams.push(t ? JSON.parse(t) : null); }, log() {}};
  vm.runInContext(readFileSync(path.join(WEB, 'js/out.js'), 'utf8'), p); live(3000); assert.ok(pulls > 20, '一共才取 ' + pulls); assert.equal(last(asked).name, '@suit'); assert.equal(last(cams).length, 1);
  p.rest(true); const n = pulls; said = []; assert.equal(last(asked), null); assert.equal(last(cams), null); live(5000); assert.equal(pulls, n, '灭着还在取数'); assert.equal(said.length, 0, '灭着还在画'); assert.equal(last(cams), null); assert.equal(box.style.visibility, 'hidden', '旧车速还留在屏上');
  p.rest(true); fast = 50; p.rest(false); assert.equal(pulls, n + 1, '一亮就要取新的数'); assert.ok(said.slice(0, drawn).some(q => +q[0] > 85), '还没画新车速就显出来了'); live(1000); assert.equal(box.style.visibility, ''); assert.ok(pulls > n + 8); assert.ok(said.length > 0); assert.equal(last(asked).name, '@suit'); assert.equal(last(cams).length, 1);
});

test('换了主题，上一个的图不留；充电画面只是临时的，换回来不用重读', () => player(v => {
  run({}); const s = view({theme: 'rouge'}), n = k => v.pics.filter(u => u.includes('/' + k + '/')).length; go(s, 200); const a = n('rouge'); assert.ok(a > 0);
  s.config(setting({theme: 'rouge', wallDim: .2})); go(s, 200); assert.equal(n('rouge'), a, '改个深浅就重读了'); s.config(setting({theme: 'titan'})); go(s, 200); s.config(setting({theme: 'rouge'})); go(s, 200); assert.equal(n('rouge'), a * 2, '上一个主题的图还留着');
  const t = charger({theme: 'rouge'}), b = n('rouge'); assert.equal(more(t, {}, 20), true); assert.equal(more(t, PARK), false); assert.equal(n('rouge'), b, '充完电又重读了');
}));

test('三维车半分钟没露面就还给显卡，再用到重新读；充电画面不算', () => {
  const asked = [], car = {ready: false, freed: 0, drawn: 0, open: {}, lamp: {}, lock: {}, drive: {}, look: {}, cam: {}, tpl: {}, wheelTint: {}, holes: [], free() { car.freed++; car.ready = false; }, draw: () => false, pose() {}, dirty() {}, project: () => null}, none = 'rouge', one = 'offroad'; assert.ok(!THEMES[none].car && THEMES[one].car);
  Object.assign(c, {Car3D: () => car, Wrap: () => () => {}, CarFile: () => id => { if (id === asked[asked.length - 1]) return; asked.push(id); if (id) car.ready = true; }});
  try {
    run({}); const s = view({theme: one, car: 'tank400'}); go(s, 300); assert.deepEqual(asked, ['tank400']); s.config(setting({theme: none, car: 'tank400'})); go(s, 20000); assert.equal(car.freed, 0);
    s.config(setting({theme: one, car: 'tank400'})); go(s, 300); s.config(setting({theme: none, car: 'tank400'})); go(s, 20000); assert.equal(car.freed, 0, '中间露过面，要重新数'); go(s, 12000); assert.equal(car.freed, 1); go(s, 40000); assert.equal(car.freed, 1);
    s.config(setting({theme: one, car: 'tank400'})); go(s, 300); assert.deepEqual(asked, ['tank400', '', 'tank400']);
    const t = charger({theme: one, car: 'tank400'}); assert.equal(more(t, {}, 400), true); assert.equal(car.freed, 1, '充着电就把车扔了');
  } finally { delete c.Car3D; delete c.Wrap; delete c.CarFile; }
});
