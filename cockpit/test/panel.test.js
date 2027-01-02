/* node --test test/panel.test.js  中控面板：拖、改大小、加一块、去掉一块怎么算都不许叠、不许出界；存的那一份坏了也开得了；什么时候自己换场景。无需车机或网络。
   真的用手指去拖在 panel_run.py 里。 */
'use strict';
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const WEB = path.join(__dirname, '../web'), read = f => fs.readFileSync(path.join(WEB, f), 'utf8'), c = vm.createContext({setTimeout, clearTimeout}); c.window = c;
for (const f of ['grid', 'kit']) vm.runInContext(read('js/panel/' + f + '.js'), c, {filename: f + '.js'});
const {Grid, Auto, K} = vm.runInContext('({Grid, Auto, K})', c), plain = x => JSON.parse(JSON.stringify(x)), KINDS = Object.keys(Grid.KINDS), min = k => Grid.KINDS[k][2];
/* 每次都一样的随机数，出了错能再跑出来 */
const dice = seed => () => { seed = seed * 48271 % 2147483647; return seed / 2147483647; }, pick = (r, l) => l[Math.floor(r() * l.length)];

/* 一页排得对不对：格子都是整数、不出界、不小于最小的大小、两两不叠。返回占了几格 */
function sound(items, why) {
  let n = 0;
  items.forEach((a, i) => {
    const at = why + '：' + a.k + ' ' + [a.x, a.y, a.w, a.h];
    for (const v of [a.x, a.y, a.w, a.h]) assert.ok(Number.isInteger(v), '不是整格 ' + at);
    assert.ok(a.x >= 0 && a.y >= 0 && a.x + a.w <= Grid.COLS && a.y + a.h <= Grid.ROWS, '出界 ' + at); assert.ok(a.w >= min(a.k)[0] && a.h >= min(a.k)[1], '太小 ' + at);
    items.forEach((b, j) => { if (j > i) assert.ok(!Grid.hit(a, b), '叠着 ' + at + ' 和 ' + b.k + ' ' + [b.x, b.y, b.w, b.h]); }); n += a.w * a.h;
  });
  return n;
}

/* 随便拼的一页：n 块，一块都不少，摆得开 */
const mess = (r, n) => { let l = []; for (let i = 0; i < 40 && l.length < n; i++) l = plain(Grid.add(l, pick(r, KINDS)) || l); return l; }, kinds = l => plain(l.map(q => [q.k, q.p]));

test('换个摆法：铺满、不叠、不小于最小的大小，还是那几块，互相不一样', () => {
  const r = dice(11); for (const s of Grid.built().concat(Grid.ready())) { const l = Grid.ways(s.items, 11); assert.ok(l.length >= 7, s.name + ' 只有 ' + l.length + ' 种'); }
  for (let n = 1; n < 60; n++) {
    const items = mess(r, 1 + n % 16), was = plain(items), l = Grid.ways(items, 11), all = [was].concat(plain(l)); assert.deepEqual(plain(items), was, '改了原来的那一份'); assert.ok(l.length <= 11);
    l.forEach((w, i) => { assert.equal(sound(w, '第 ' + i + ' 种'), 128, '没铺满'); assert.deepEqual(kinds(w), kinds(items)); }); all.forEach((a, i) => all.forEach((b, j) => { if (j > i) assert.notDeepEqual(a.map(q => [q.x, q.y, q.w, q.h]), b.map(q => [q.x, q.y, q.w, q.h]), '两种一样'); })); if (items.length < 9) assert.ok(l.length, items.length + ' 块一种都没有');
  }
  assert.deepEqual(plain(Grid.ways([], 11)), []); const city = Grid.built()[0].items, nav = w => w.filter(q => q.k === 'nav')[0], [a] = Grid.ways(city, 11); assert.ok(nav(a).x + nav(a).w / 2 < 8, '第一种里，导航还在左边');
});

test('换个摆法：一页全是小的也不会算太久', () => {
  /* 一拨占 153 个数。六组每组最多四块，16 块最多分出 107 拨。一组并进去七八块的话，车机上要算半秒 */
  let most = 0; const F = vm.runInContext('Float64Array', c), r = dice(5), tiny = KINDS.filter(k => Grid.KINDS[k][3][0] * Grid.KINDS[k][3][1] <= 10); c.Float64Array = class extends F { constructor(n) { super(n); most = Math.max(most, n / 153); } };
  try { for (let n = 0; n < 20; n++) { let l = []; for (let i = 0; i < 60 && l.length < 16; i++) l = Grid.add(l, pick(r, i % 4 ? tiny : KINDS)) || l; assert.equal(l.length, 16); assert.ok(Grid.ways(l, 11).length); } } finally { delete c.Float64Array; }
  assert.ok(most > 60 && most <= 107, '分了 ' + most + ' 拨');
});

test('换成别的：地方不动；页上已经有的两块对调；太小放不下就说不行', () => {
  const city = plain(Grid.built()[0].items), at = (l, k) => plain(l.filter(q => q.k === k)[0]), box = q => [q.x, q.y, q.w, q.h]; let l = Grid.swap(city, 2, 'speed'); assert.deepEqual(box(at(l, 'speed')), box(city[2])); assert.equal(l.length, 5); assert.equal(sound(l, '换一块'), 128);
  assert.equal(Grid.swap(city, 2, 'nav'), null, '时钟那块太小，放不下导航'); l = Grid.swap(city, 0, 'song'); assert.deepEqual([box(at(l, 'song')), box(at(l, 'nav'))], [box(city[0]), box(city[4])], '页上有的两块对调'); assert.equal(sound(l, '对调'), 128);
  const two = [{k: 'cam', x: 0, y: 0, w: 8, h: 8, p: {see: 'left'}}, {k: 'photo', x: 8, y: 0, w: 8, h: 8, p: {}}]; l = plain(Grid.swap(two, 1, 'cam')); assert.deepEqual(l.map(q => q.k), ['cam', 'cam']); assert.deepEqual(l.map(q => q.p), [{see: 'left'}, {}]); assert.equal(two[1].k, 'photo');
  const r = dice(5); for (let n = 0; n < 2000; n++) { const items = n % 20 ? l : mess(r, 2 + n % 12), i = Math.floor(r() * items.length), k = pick(r, KINDS), o = Grid.swap(items, i, k); l = items; if (!o) { assert.ok(items[i].w < min(k)[0] || items[i].h < min(k)[1] || items.some(q => q.k === k)); continue; } sound(o, '换 ' + k); assert.equal(o[i].k, k); assert.deepEqual(plain(o.map(box)), plain(items.map(box))); l = o; }
});

test('按用处现成的几页：铺满，不叠，跟自带的不重名、不重编号', () => {
  const l = Grid.ready(), all = Grid.built().concat(l); for (const s of l) { assert.equal(sound(s.items, s.name), 128, s.name + ' 没铺满'); assert.equal(s.when, ''); } assert.equal(new Set(all.map(s => s.id)).size, 10); assert.equal(new Set(all.map(s => s.name)).size, 10); assert.deepEqual(plain(Grid.clean({scenes: all}).scenes), plain(all));
});

test('自带的五页：铺满，不叠，每种情形最多一页', () => {
  const l = Grid.built(); assert.deepEqual(plain(l.map(s => s.name)), ['通勤', '长途', '越野', '充电', '停车']);
  for (const s of l) assert.equal(sound(s.items, s.name), Grid.COLS * Grid.ROWS, s.name + ' 没铺满');
  assert.deepEqual(plain(l.map(s => s.when).filter(Boolean).sort()), ['charge', 'park', 'trail']); assert.deepEqual(plain(Grid.clean({scenes: l}).scenes), plain(l));
});

test('乱拖、乱改大小、乱加乱去三千次，怎么都不叠、不出界', () => {
  const r = dice(20270102); let items = Grid.built()[0].items, did = {place: 0, pull: 0, add: 0, drop: 0};
  for (let n = 0; n < 3000; n++) {
    if (n % 100 === 0) items = plain(pick(r, Grid.built()).items); const was = plain(items), i = Math.floor(r() * items.length), full = sound(items, '开头') === 128, what = items.length ? pick(r, ['place', 'pull', 'pull', 'add', 'drop']) : 'add', why = '第 ' + n + ' 次 ' + what + ' ' + JSON.stringify([i, was]);
    const x = Math.floor(r() * 18) - 1, y = Math.floor(r() * 10) - 1, k = pick(r, KINDS), q = items[i] || {}, side = pick(r, [q.x > 0 && 'l', q.x + q.w < 16 && 'r', q.y > 0 && 't', q.y + q.h < 8 && 'b'].filter(Boolean)); if (what === 'pull' && !side) continue; /* 贴着屏幕的边没有竖条可拖 */
    const out = {place: () => Grid.place(items, i, x, y), pull: () => Grid.pull(items, i, side, x), add: () => Grid.add(items, k), drop: () => Grid.drop(items, i)}[what]();
    assert.deepEqual(plain(items), was, '改了原来的那一份 ' + why); if (!out) continue; const size = sound(out, why); did[what]++;
    if (what === 'place') { assert.deepEqual(plain(out.map(q => q.k)), was.map(q => q.k), '少了模块 ' + why); const a = out[i]; assert.deepEqual([a.x, a.y, a.w, a.h], [Math.max(0, Math.min(16 - was[i].w, x)), Math.max(0, Math.min(8 - was[i].h, y)), was[i].w, was[i].h], '没放到手指那里 ' + why); }
    if (what === 'pull') { assert.equal(out.length, was.length); if (full) assert.equal(size, 128, '改大小留了空 ' + why); }
    if (what === 'add') { assert.equal(out.length, was.length + 1); assert.equal(out[out.length - 1].k, k); }
    if (what === 'drop') { assert.equal(out.length, was.length - 1); assert.deepEqual(plain(out.map(q => q.k)), was.filter((q, n) => n !== i).map(q => q.k)); }
    items = out;
  }
  for (const k in did) assert.ok(did[k] > 200, k + ' 只成了 ' + did[k] + ' 次');
});

test('加一块：有空地放空地，没有就从大的那块里分，都不行就说放不下', () => {
  for (const s of Grid.built()) for (const k of KINDS) { const l = Grid.add(s.items, k); if (l) { sound(l, s.name + ' 加 ' + k); assert.equal(l.length, s.items.length + 1); } else assert.ok(min(k)[0] * min(k)[1] > 4, s.name + ' 连 ' + k + ' 都放不下'); }
  let l = []; while (l.length < Grid.MOST) { l = Grid.add(l, 'clock'); assert.ok(l, '还没到上限就放不下了'); } assert.equal(Grid.add(l, 'clock'), null);
});

test('存的那一份坏了也开得了', () => {
  const built = plain(Grid.built());
  for (const v of [null, undefined, 1, 'x', [], {}, {scenes: null}, {scenes: {}}, {scenes: [null, 3, 'a', {id: 'A'}, {id: '__proto__'}]}]) { const q = Grid.clean(v); assert.deepEqual(plain(q.scenes), built); assert.equal(q.at, 'city'); assert.equal(q.auto, true); assert.equal(q.style, 'stone'); }
  const q = Grid.clean({style: 'nope', tone: 'x', auto: false, at: 'gone', last: 'b', state: 'fly', scenes: [
    {id: 'a', name: '   ', art: 'moon', when: 'park', items: [{k: 'nav', x: 0, y: 0, w: 1, h: 1}, {k: 'nav', x: 0, y: 0, w: 4, h: 2}, {k: 'constructor', x: 8, y: 0, w: 2, h: 2}, {k: 'song', x: NaN, y: 0, w: 3, h: 2}, {k: 'song', x: 15, y: 7, w: 3, h: 2, p: [1]}, null]},
    {id: 'a', name: '重名的编号', items: []}, {id: 'b', name: '一二三四五六七八九', when: 'park'}]});
  assert.deepEqual(plain(q), {v: 1, style: 'stone', tone: 'auto', auto: false, at: 'a', last: 'b', state: '', scenes: [
    {id: 'a', name: '场景', art: 'city', when: 'park', items: [{k: 'nav', x: 0, y: 0, w: 4, h: 2, p: {}}, {k: 'nav', x: 0, y: 2, w: 4, h: 2, p: {}}, {k: 'song', x: 13, y: 6, w: 3, h: 2, p: {}}]}, {id: 'b', name: '一二三四五六七八', art: 'city', when: '', items: []}]});
  /* 每种模块自己的选项，认不得的当没选，不能写出 undefined */
  const opts = (...l) => plain(Grid.clean({scenes: [{id: 'a', name: '一', items: l.map(([k, p], i) => ({k, x: i % 2 * 8, y: i > 1 ? 4 : 0, w: 4, h: 3, p}))}]}).scenes[0].items.map(q => q.p));
  assert.deepEqual(opts(['cam', {see: 'up'}], ['photo', {every: -5}], ['apps', {ids: 'abc'}], ['apps', {ids: ['a', 3, null, '']}]), [{}, {}, {}, {ids: ['a']}]); assert.deepEqual(opts(['cam', {see: 'four'}], ['photo', {every: 60}], ['apps', {ids: ['a', 'b']}], ['nav', {see: 'rear'}]), [{see: 'four'}, {every: 60}, {ids: ['a', 'b']}, {}]);
  const r = dice(7), junk = () => pick(r, [null, -1, 3, 99, 2.5, 'x', NaN, {}, []]);
  for (let n = 0; n < 40; n++) { const v = {at: junk(), scenes: Array.from({length: 14}, (z, i) => ({id: pick(r, ['s' + i, junk()]), name: junk(), when: pick(r, ['park', junk()]), items: Array.from({length: 20}, () => ({k: pick(r, KINDS.concat('zz')), x: pick(r, [0, 5, junk()]), y: pick(r, [0, 3, junk()]), w: pick(r, [4, 9, junk()]), h: pick(r, [2, 5, junk()]), p: junk()}))}))}, a = Grid.clean(v); assert.ok(a.scenes.length <= Grid.SCENES); for (const s of a.scenes) { assert.ok(s.items.length <= Grid.MOST); sound(s.items, '乱写的第 ' + n + ' 份'); } assert.deepEqual(plain(Grid.clean(plain(a))), plain(a), '整理两遍不一样'); }
});

test('自己换场景：稳住几秒才换，不来回跳，不知道就不动', () => {
  const D = (o = {}) => Object.assign({live: true, chg: null, park: false, gear: 'D', real: 40, four: '', off: false}, o), run = l => { const st = {now: '', want: '', at: 0}, out = []; let t = 0; for (const [sec, d] of l) for (const end = t + sec; t < end - 1e-9; t += .5) { const k = Auto.step(st, Auto.read(d), t); if (k) out.push(k + '@' + t); } return out; };
  const park = D({park: true, gear: 'P', real: 0}), plug = D({park: true, gear: 'P', real: 0, chg: {on: true}}), low = D({four: '4L', real: 8}), road = D(), none = D({live: false}), blank = D({gear: null, real: null});
  assert.deepEqual(run([[5, road]]), ['road@1.5']); assert.deepEqual(run([[3, road], [20, park]]), ['road@1.5', 'park@11']);
  assert.deepEqual(run([[3, park], [10, plug], [20, park]]), ['park@1.5', 'charge@6', 'park@21'], '拔了枪回到停车');
  assert.deepEqual(run([[3, road], [6, park], [30, road]]), ['road@1.5'], '路边停几秒不换'); assert.deepEqual(run([[3, road], [5, low], [8, road], [5, low], [20, road]]), ['road@1.5', 'trail@5', 'road@33'], '越野里临时换一下四驱，不跳');
  assert.deepEqual(run([[3, park], [60, none], [5, blank], [3, park]]), ['park@1.5'], '断了数不动');
  const st = {now: 'road', want: '', at: 0}; for (let t = 0; t < 3; t++) assert.equal(Auto.step(st, 'park', t), ''); assert.equal(Auto.hand(st, 'park'), 'park'); for (let t = 3; t < 40; t++) assert.equal(Auto.step(st, 'park', t), '', '刚停好就自己翻了页，不再带走'); assert.equal(Auto.step(st, 'charge', 40), ''); assert.equal(Auto.step(st, 'charge', 44), 'charge', '情形再变就照常换');
  const late = {now: 'road', want: 'road', at: 0}; assert.equal(Auto.hand(late, 'park'), 'park'); for (let t = 0; t < 40; t++) assert.equal(Auto.step(late, 'park', t), '', '弹层开着时挂的 P，再挑页也算看过'); assert.equal(Auto.hand(late, ''), 'park', '没有数时不忘');
  const cfg = Grid.clean({last: 'far'}), to = k => Auto.pick(cfg, k); assert.deepEqual([to('road'), to('trail'), to('charge'), to('park')], ['far', 'trail', 'charge', 'park']); cfg.scenes = cfg.scenes.filter(s => s.id !== 'park' && s.id !== 'far'); assert.deepEqual([to('road'), to('park')], ['city', '']);
});

test('每种模块都有画法、名字、图标；页面里用到的图标都画了', () => {
  const html = read('panel.html'), js = ['mods', 'more', 'main', 'edit', 'kit'].map(f => read('js/panel/' + f + '.js')).join('\n'), have = new Set([...html.matchAll(/<symbol id=i-(\w+)/g)].map(m => m[1]));
  for (const k of KINDS) { assert.match(js, new RegExp('\\b(Mods|me)\\.' + k + ' = m =>'), k + ' 没有画法'); assert.ok(have.has(K.OF[k]), k + ' 没有图标'); assert.ok(Grid.KINDS[k][0].length <= 5, k + ' 的名字太长，托盘里放不下'); }
  for (const m of js.matchAll(/(?:K\.)?icon\('(\w+)'/g)) assert.ok(have.has(m[1]), '没有图标 ' + m[1]); for (const l of Object.values(Grid.KINDS)) assert.ok(l[3][0] >= l[2][0] && l[3][1] >= l[2][1], l[0]);
});

test('数怎么写：不知道写 --，不写负零，远近换单位', () => {
  assert.deepEqual([K.n(null), K.n(NaN, 1), K.n(-.2), K.n(-.04, 1), K.n(12.34, 1)], ['--', '--', '0', '0.0', '12.3']); assert.deepEqual([null, 0, 96, 996, 1000, 99960].map(m => K.far(m).join('')), ['--公里', '0米', '96米', '1000米', '1.0公里', '100公里']);
  assert.deepEqual([null, 20, 3540, 3600, 8100].map(K.span), ['--', '0 分', '59 分', '1 小时', '2 小时 15 分']); assert.deepEqual([null, 0, 65.9, 600].map(K.ms), ['--', '0:00', '1:05', '10:00']);
});

test('省着来：面板自己的脚本不超过 128 KB，图全解开不超过 30 MB', () => {
  const dir = path.join(WEB, 'js/panel'), all = fs.readdirSync(dir).reduce((n, f) => n + fs.statSync(path.join(dir, f)).size, 0); assert.ok(all <= 128 * 1024, '脚本 ' + all); let px = 0;
  for (const f of fs.readdirSync(path.join(WEB, 'art/panel')).filter(f => f.endsWith('.webp'))) { const b = fs.readFileSync(path.join(WEB, 'art/panel', f)), k = b.toString('latin1', 12, 16), u = b.readUInt32LE(21), s = k === 'VP8X' ? [b.readUIntLE(24, 3) + 1, b.readUIntLE(27, 3) + 1] : k === 'VP8L' ? [(u & 16383) + 1, (u >> 14 & 16383) + 1] : [b.readUInt16LE(26) & 16383, b.readUInt16LE(28) & 16383]; px += s[0] * s[1]; } assert.ok(px > 1e6 && px * 4 <= 30 * 1048576, '图 ' + (px * 4 / 1048576).toFixed(1) + ' MB');
});
