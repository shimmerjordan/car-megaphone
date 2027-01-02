/* 中控面板的排版算法：一页横 16 格、竖 8 格，一块占几格。只算数，不碰网页，node 里就能测（test/panel.test.js）。
   有哪些模块、自带的场景、什么时候自己换场景，也写在这里。 */
'use strict';
const Grid = (function () {
  const COLS = 16, ROWS = 8, me = {COLS, ROWS, MOST: 16, SCENES: 12};

  /* ---- 有哪些模块：[名字, 归在哪一类, 最小几格, 刚放上去几格] */
  const KINDS = me.KINDS = {
    nav: ['导航', '行车', [4, 2], [8, 4]], speed: ['车速', '行车', [2, 2], [4, 3]], power: ['动力', '行车', [3, 2], [5, 3]], energy: ['电量油量', '行车', [2, 2], [3, 4]],
    road: ['剩余里程', '行车', [3, 2], [5, 3]], trip: ['本次行程', '行车', [3, 2], [5, 3]], curve: ['行车曲线', '行车', [4, 3], [8, 4]],
    temp: ['水温油温', '车况', [2, 2], [4, 2]], tyre: ['胎压', '车况', [2, 2], [4, 4]], body: ['车门车窗', '车况', [3, 2], [5, 3]], tilt: ['车身姿态', '车况', [3, 2], [7, 4]], head: ['方向海拔', '车况', [2, 2], [5, 2]],
    mode: ['驾驶模式', '车况', [2, 1], [5, 2]], charge: ['充电', '车况', [3, 2], [7, 5]], fill: ['充电曲线', '车况', [4, 3], [6, 4]], used: ['停车用电', '车况', [3, 2], [4, 3]], cam: ['摄像头', '车况', [2, 2], [5, 4]],
    song: ['歌曲', '音乐和画面', [3, 2], [4, 4]], lyric: ['歌词', '音乐和画面', [4, 2], [6, 3]], clock: ['时钟', '音乐和画面', [2, 2], [3, 2]], photo: ['照片', '音乐和画面', [2, 2], [5, 4]],
    say: ['常用喊话', '喊话和开关', [2, 1], [6, 2]], talk: ['按住喊话', '喊话和开关', [2, 1], [3, 2]], rev: ['声浪', '喊话和开关', [2, 1], [3, 2]], apps: ['打开应用', '喊话和开关', [2, 1], [4, 2]], heat: ['方向盘加热', '喊话和开关', [2, 1], [3, 1]]
  };
  const min = k => KINDS[k][2], def = k => KINDS[k][3];

  /* ---- 自带的场景。art 是画面，when 是什么时候换过来，空的是平时 */
  const S = (id, name, art, when, l) => ({id, name, art, when, items: l.map(q => ({k: q[0], x: q[1], y: q[2], w: q[3], h: q[4], p: q[5] || {}}))});
  me.built = () => [
    S('city', '通勤', 'city', '', [['nav', 0, 0, 9, 5], ['say', 0, 5, 9, 3], ['clock', 9, 0, 3, 2], ['energy', 9, 2, 3, 6], ['song', 12, 0, 4, 8]]),
    S('far', '长途', 'far', '', [['curve', 0, 0, 10, 6], ['trip', 0, 6, 6, 2], ['temp', 6, 6, 4, 2], ['road', 10, 0, 6, 4], ['lyric', 10, 4, 6, 4]]),
    S('trail', '越野', 'trail', 'trail', [['tilt', 0, 0, 8, 6], ['mode', 0, 6, 8, 2], ['head', 8, 0, 8, 2], ['tyre', 8, 2, 4, 6], ['temp', 12, 2, 4, 2], ['cam', 12, 4, 4, 4, {see: 'four'}]]),
    S('charge', '充电', 'charge', 'charge', [['charge', 0, 0, 9, 8], ['fill', 9, 0, 7, 4], ['song', 9, 4, 4, 4], ['clock', 13, 4, 3, 4]]),
    S('park', '停车', 'park', 'park', [['clock', 0, 0, 9, 5], ['body', 0, 5, 5, 3], ['used', 5, 5, 4, 3], ['photo', 9, 0, 7, 5], ['cam', 9, 5, 7, 3, {see: 'four'}]])
  ];
  /* 新建的时候，空白的一页；按用处现成的几页 */
  me.blank = (id, name) => ({id, name, art: 'city', when: '', items: []});
  me.ready = () => [
    S('music', '音乐', 'far', '', [['song', 0, 0, 6, 8], ['lyric', 6, 0, 10, 5], ['clock', 6, 5, 4, 3], ['apps', 10, 5, 6, 3]]),
    S('route', '导航', 'city', '', [['nav', 0, 0, 10, 8], ['speed', 10, 0, 6, 3], ['road', 10, 3, 6, 3], ['song', 10, 6, 6, 2]]),
    S('voice', '喊话', 'park', '', [['say', 0, 0, 11, 8], ['talk', 11, 0, 5, 4], ['rev', 11, 4, 5, 2], ['clock', 11, 6, 5, 2]]),
    S('look', '看车', 'trail', '', [['cam', 0, 0, 9, 8, {see: 'four'}], ['body', 9, 0, 7, 3], ['tyre', 9, 3, 4, 5], ['temp', 13, 3, 3, 5]]),
    S('cost', '能耗', 'charge', '', [['curve', 0, 0, 10, 5], ['trip', 0, 5, 10, 3], ['energy', 10, 0, 6, 5], ['mode', 10, 5, 6, 3]])
  ];

  /* ---- 摆放 */
  const lim = (v, a, b) => Math.max(a, Math.min(b, v)), copy = l => l.map(q => Object.assign({}, q)), at = (q, x, y, w, h) => Object.assign({}, q, {x, y, w, h});
  const hit = me.hit = (a, b) => a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h;
  const clear = (q, l) => q.x >= 0 && q.y >= 0 && q.x + q.w <= COLS && q.y + q.h <= ROWS && !l.some(o => hit(q, o));
  /* 离原来最近、丢掉的格子最少的一个空位 */
  function near(q, busy) {
    const m = min(q.k); let best = null, score = 1e9;
    for (let h = q.h; h >= m[1]; h--) for (let w = q.w; w >= m[0]; w--) {
      const lost = (q.w * q.h - w * h) * 3; if (lost >= score) continue;
      for (let y = 0; y + h <= ROWS; y++) for (let x = 0; x + w <= COLS; x++) { const s = lost + Math.abs(x + w / 2 - q.x - q.w / 2) + Math.abs(y + h / 2 - q.y - q.h / 2); if (s < score) { const z = at(q, x, y, w, h); if (clear(z, busy)) { best = z; score = s; } } }
    }
    return best;
  }
  /* 第 i 块放到 x、y 上，被压着的对换或者让开；放不下返回 null */
  me.place = function (items, i, x, y) {
    const old = items[i], a = at(old, lim(x, 0, COLS - old.w), lim(y, 0, ROWS - old.h), old.w, old.h), out = copy(items), busy = [a], move = []; out[i] = a;
    items.forEach((q, n) => { if (n !== i) (hit(q, a) ? move : busy).push(hit(q, a) ? n : q); });
    move.sort((m, n) => items[n].w * items[n].h - items[m].w * items[m].h);
    for (const n of move) { const q = items[n], z = at(q, q.x + old.x - a.x, q.y + old.y - a.y, q.w, q.h), to = clear(z, busy) ? z : near(q, busy); if (!to) return null; out[n] = to; busy.push(to); }
    return out;
  };
  /* 拖第 i 块的一条边：side 是 l r t b，to 是边到了第几格。贴着这条边的都跟着变，中间不留空；那边空着就只有它自己变。
     到了谁的最小尺寸就停在那里 */
  me.pull = function (items, i, side, to) {
    const X = side === 'l' || side === 'r', p = X ? 'x' : 'y', s = X ? 'w' : 'h', o = X ? 'y' : 'x', t = X ? 'h' : 'w', m = X ? 0 : 1, q = items[i], end = side === 'r' || side === 'b', line = end ? q[p] + q[s] : q[p], touch = (a, b) => a[o] < b[o] + b[t] && b[o] < a[o] + a[t];
    const pre = end ? [i] : [], post = end ? [] : [i]; let more = true;
    while (more) { more = false; items.forEach((z, n) => { if (z[p] === line && post.indexOf(n) < 0 && pre.some(k => touch(items[k], z))) { post.push(n); more = true; } if (z[p] + z[s] === line && pre.indexOf(n) < 0 && post.some(k => touch(items[k], z))) { pre.push(n); more = true; } }); }
    let a = 0, b = X ? COLS : ROWS; pre.forEach(n => { a = Math.max(a, items[n][p] + min(items[n].k)[m]); }); post.forEach(n => { b = Math.min(b, items[n][p] + items[n][s] - min(items[n].k)[m]); });
    /* 中间隔着空地的，碰到就停，别压上去 */
    const mine = pre.concat(post), by = (l, n) => mine.indexOf(n) < 0 && l.some(k => touch(items[k], items[n])); items.forEach((z, n) => { if (z[p] >= line && by(pre, n)) b = Math.min(b, z[p]); if (z[p] + z[s] <= line && by(post, n)) a = Math.max(a, z[p] + z[s]); });
    const e = lim(to, a, b), out = copy(items); if (a > b || e === line) return out; pre.forEach(n => { out[n][s] = e - out[n][p]; }); post.forEach(n => { out[n][s] += out[n][p] - e; out[n][p] = e; }); return out;
  };
  /* 加一块：先找空地，没有就从最大的那块里分一半 */
  me.add = function (items, k, p) {
    if (items.length >= me.MOST) return null; const m = min(k), d = def(k), q = {k, x: 0, y: 0, w: d[0], h: d[1], p: p || {}}, z = near(q, items); if (z) return copy(items).concat(z);
    let best = null, score = -1;
    items.forEach((o, n) => { const n0 = min(o.k); for (const v of [0, 1]) { const s = v ? 'h' : 'w', all = o[s], cut = lim(Math.min(d[v], Math.round(all / 2)), m[v], all); if (all - cut < n0[v] || (v ? o.w : o.h) < m[1 - v]) continue; const a = Object.assign({}, o, {[s]: all - cut}), b = {k, x: v ? o.x : o.x + o.w - cut, y: v ? o.y + o.h - cut : o.y, w: v ? o.w : cut, h: v ? cut : o.h, p: p || {}}, area = o.w * o.h - Math.abs(b.w / b.h - d[0] / d[1]) * 2; if (area > score) { score = area; best = [n, a, b]; } } });
    if (!best) return null; const out = copy(items); out[best[0]] = best[1]; out.push(best[2]); return out;
  };
  /* 去掉一块，旁边正好齐边的伸过来补上 */
  me.drop = function (items, i) {
    const q = items[i], rest = copy(items); rest.splice(i, 1); let best = null;
    for (const d of ['l', 'r', 't', 'b']) { const X = d === 'l' || d === 'r', p = X ? 'x' : 'y', s = X ? 'w' : 'h', o = X ? 'y' : 'x', t = X ? 'h' : 'w', back = d === 'l' || d === 't', n = []; let sum = 0;
      rest.forEach((z, k) => { if ((back ? z[p] + z[s] === q[p] : z[p] === q[p] + q[s]) && z[o] >= q[o] && z[o] + z[t] <= q[o] + q[t]) { n.push(k); sum += z[t]; } }); if (sum === q[t] && (!best || n.length < best.n.length)) best = {n, p, s, back}; }
    if (best) for (const k of best.n) { if (!best.back) rest[k][best.p] = q[best.p]; rest[k][best.s] += q[best.s]; } return rest;
  };

  /* 第 i 块换成 k，位置大小不动。页上已经有 k 的，两块对调；摄像头、照片、应用可以放好几块。太小放不下返回 null */
  me.swap = function (items, i, k, p) {
    const fit = (q, k) => q.w >= min(k)[0] && q.h >= min(k)[1], q = items[i], j = me.MANY[k] ? -1 : items.findIndex((o, n) => n !== i && o.k === k), out = copy(items); if (!fit(q, k) || j >= 0 && !fit(items[j], q.k)) return null;
    out[i] = Object.assign({}, q, {k, p: j < 0 ? p || {} : items[j].p}); if (j >= 0) out[j] = Object.assign({}, items[j], {k: q.k, p: q.p}); return out;
  };
  me.MANY = {cam: 1, photo: 1, apps: 1};

  /* ---- 换个摆法：还是这几块，算出几种铺满一页、互相又不一样的，最多 most 种。
     一块地切一刀，分给两拨，两边再各自接着切；每一块的大小、长宽越像它刚放上去的样子越好，轮流让大的几块当主角。
     超过六块的，小的先两两并成一组，一组最多四块，不然算不过来。切开的两边谁在左、谁在上，照着现在的样子，要找的东西还在老地方 */
  me.ways = function (items, most) {
    const n = items.length, M = ROWS + 1, Z = (COLS + 1) * M, L = items.map(q => ({m: min(q.k), d: q.k === 'cam' && q.p && q.p.see === 'four' ? [7, 5] : def(q.k)})), area = i => L[i].d[0] * L[i].d[1], sum = g => g.reduce((s, i) => s + area(i), 0), bits = g => g.reduce((s, i) => s | 1 << i, 0);
    if (!n) return []; const G = items.map((q, i) => [i]); while (G.length > 6) { G.sort((a, b) => (a.length > 2) - (b.length > 2) || sum(a) - sum(b) || a[0] - b[0]); G.push(G.shift().concat(G.shift())); }
    /* sets 是可能分到一起的几块，小的排在前面；cuts 是它能怎么分成两拨；x[高]、y[宽] 是至少要多宽、多高，装不下的不用算 */
    const sets = [], id = {}, part = S => { const g = G.map(bits).filter(b => (b & S) === b); return g.length > 1 ? g : items.map((q, i) => 1 << i).filter(b => b & S); };
    const need = (S, j, k) => { const l = L.filter((q, i) => S >> i & 1), all = l.reduce((a, q) => a + q.m[0] * q.m[1], 0), big = j => Math.max(...l.map(q => q.m[j])), o = []; for (let v = 0; v <= k; v++) o.push(v < big(1 - j) ? 99 : Math.max(big(j), Math.ceil(all / v))); return o; };
    const set = S => { if (id[S] === undefined) { const u = part(S), cuts = []; for (let m = 1; m < (1 << u.length) - 1; m += 2) { let A = 0; u.forEach((b, i) => { if (m >> i & 1) A |= b; }); cuts.push(set(A), set(S ^ A)); } sets.push({S, cuts, i: u.length > 1 ? -1 : 31 - Math.clz32(S), x: need(S, 0, ROWS), y: need(S, 1, COLS)}); id[S] = sets.length - 1; } return id[S]; };
    const top = set((1 << n) - 1), C = new Float64Array(sets.length * Z), how = new Int32Array(sets.length * Z), got = [];
    /* 这一拨的每种大小（从 W 宽 H 高起）各找最好的一刀：竖着切在第几列，或者横着切在第几行（加 16） */
    const run = (a, b, d, m, k, c) => { let r = C[k], g = -1; for (let i = 0; i <= m; i++) { const z = C[a] + C[b]; if (z < r) { r = z; g = i; } a += d; b -= d; } if (g >= 0) { C[k] = r; how[k] = c + g; } };
    const cut = (t, W, H, X, Y) => { const s = sets[t].cuts, o = t * Z; C.fill(1e9, o, o + Z); for (let i = 0; i < s.length; i += 2) { const A = s[i] * Z, B = s[i + 1] * Z, a = sets[s[i]], b = sets[s[i + 1]];
      if (X) for (let h = H; h <= ROWS; h++) for (let p = a.x[h], q = b.x[h], w = Math.max(W, p + q); w <= COLS; w++) run(A + p * M + h, B + (w - p) * M + h, M, w - p - q, o + w * M + h, i * 32 + p);
      if (Y) for (let w = W; w <= COLS; w++) for (let p = a.y[w], q = b.y[w], h = Math.max(H, p + q); h <= ROWS; h++) run(A + w * M + p, B + w * M + h - p, 1, h - p - q, o + w * M + h, i * 32 + 16 + p); } };
    const mid = (S, p, s) => { let a = 0, b = 0; items.forEach((q, i) => { if (S >> i & 1) { a += q[p] * 2 + q[s]; b++; } }); return a / b; };
    const lay = (t, x, y, w, h, out) => { const s = sets[t]; if (s.i >= 0) { out[s.i] = at(items[s.i], x, y, w, h); return out; } const c = how[t * Z + w * M + h], Y = c & 16, k = Y ? ['y', 'h'] : ['x', 'w']; let A = s.cuts[c >> 5], B = s.cuts[(c >> 5) + 1], v = c & 15; if (mid(sets[A].S, k[0], k[1]) > mid(sets[B].S, k[0], k[1])) { [A, B] = [B, A]; v = (Y ? h : w) - v; } lay(A, x, y, Y ? w : v, Y ? v : h, out); return lay(B, Y ? x : x + v, Y ? y + v : y, Y ? w : w - v, Y ? h - v : h, out); };
    for (const hero of [-1].concat(items.map((q, i) => i).sort((a, b) => area(b) - area(a)).slice(0, 6))) {
      const want = L.map((q, i) => area(i) * (i === hero ? 2.2 : 1)), k = COLS * ROWS / want.reduce((a, b) => a + b);
      sets.forEach((s, t) => { if (s.i < 0) { if (t !== top) cut(t, 2, 1, 1, 1); return; } const q = L[s.i]; for (let w = 2; w <= COLS; w++) for (let h = 1; h <= ROWS; h++) { const a = Math.log(w * q.d[1] / h / q.d[0]), b = Math.log(w * h / want[s.i] / k); C[t * Z + w * M + h] = w < q.m[0] || h < q.m[1] ? 1e9 : a * a + .7 * b * b; } });
      for (const X of n > 1 ? [1, 0] : [1]) { if (n > 1) cut(top, COLS, ROWS, X, !X); const r = n > 1 ? C[top * Z + COLS * M + ROWS] : 0; if (r > 9) continue; const l = lay(top, 0, 0, COLS, ROWS, []); got.push([r + (hero < 0 ? 0 : .1), l], [r + .2, l.map(q => at(q, COLS - q.x - q.w, q.y, q.w, q.h))]); }
    }
    const out = [], far = (a, b) => a.reduce((s, q, i) => s + Math.abs(q.x - b[i].x) + Math.abs(q.y - b[i].y) + Math.abs(q.w - b[i].w) + Math.abs(q.h - b[i].h), 0) / n; got.sort((a, b) => a[0] - b[0]);
    for (const g of got) if (out.length < most && [items].concat(out).every(l => far(l, g[1]) >= 3)) out.push(g[1]); return out;
  };

  /* ---- 存下来的那一份。不认识的、坏的去掉，叠着的挪开 */
  const str = (v, n) => (typeof v === 'string' ? v : '').slice(0, n), one = (v, l, d) => l.indexOf(v) >= 0 ? v : d;
  /* 摄像头、照片、应用自己的选项，认不得的当没选 */
  const opt = (k, p) => { p = p && typeof p === 'object' ? p : {}; return k === 'cam' && one(p.see, ['front', 'rear', 'left', 'right', 'four'], '') ? {see: p.see} : k === 'photo' && p.every >= 5 && p.every <= 3600 ? {every: +p.every} : k === 'apps' && Array.isArray(p.ids) ? {ids: p.ids.filter(s => s && typeof s === 'string').slice(0, 24)} : {}; };
  me.ART = ['city', 'far', 'trail', 'charge', 'park']; me.STYLES = ['stone', 'draft', 'sand', 'paper'];
  me.clean = function (v) {
    const seen = {}, used = {}, scenes = [];
    for (const s of v && Array.isArray(v.scenes) ? v.scenes : []) {
      if (!s || typeof s !== 'object' || !/^[a-z0-9]{1,16}$/.test(s.id) || seen[s.id] || scenes.length >= me.SCENES) continue; seen[s.id] = 1; const l = [];
      for (const q of Array.isArray(s.items) ? s.items : []) {
        if (!q || !KINDS.hasOwnProperty(q.k) || l.length >= me.MOST) continue; const m = min(q.k), n = [q.x, q.y, q.w, q.h].map(z => Math.round(z)); if (n.some(z => !(z >= 0 && z <= COLS))) continue;
        const w = lim(n[2], m[0], COLS), h = lim(n[3], m[1], ROWS), a = {k: q.k, x: lim(n[0], 0, COLS - w), y: lim(n[1], 0, ROWS - h), w, h, p: opt(q.k, q.p)}, z = clear(a, l) ? a : near(a, l); if (z) l.push(z);
      }
      let when = one(s.when, ['charge', 'trail', 'park'], ''); if (used[when]) when = ''; if (when) used[when] = 1; scenes.push({id: s.id, name: str(s.name, 8).trim() || '场景', art: one(s.art, me.ART, 'city'), when, items: l});
    }
    const all = scenes.length ? scenes : me.built(), has = id => all.some(s => s.id === id), id = (x, d) => has(x) ? x : d; v = v && typeof v === 'object' ? v : {};
    return {v: 1, style: one(v.style, me.STYLES, 'stone'), tone: one(v.tone, ['dark', 'light'], 'auto'), auto: v.auto !== false, at: id(v.at, all[0].id), last: id(v.last, all[0].id), state: one(v.state, ['charge', 'trail', 'park', 'road'], ''), scenes: all};
  };
  return me;
})();

/* 跟着车换场景。read 认出情形，step 等它稳住才换；人换过的，情形再变以前都不动 */
const Auto = (function () {
  /* 稳住几秒才算。越野里临时换一下四驱，别马上跳走 */
  const WAIT = {charge: 3, park: 8, trail: 2, road: 3}, BACK = 12;
  return {
    /* 在充电 > 挂着 P > 低速四驱或者越野模式 > 在开。不知道就是空的 */
    read: D => !D.live ? '' : D.chg && D.chg.on ? 'charge' : D.park ? 'park' : D.gear == null && !(D.real > 3) ? '' : D.four === '4L' || D.off ? 'trail' : 'road',
    /* st：{now 认定的, want 刚看到的, at 从什么时候起}。没变返回空的 */
    step(st, kind, t) {
      if (kind !== st.want) { st.want = kind; st.at = t; } if (!kind || kind === st.now) return '';
      const wait = !st.now ? 1.2 : st.now === 'trail' && kind === 'road' ? BACK : WAIT[kind]; if (t - st.at < wait) return ''; st.now = kind; return kind;
    },
    /* 人动过手：眼下的情形算看过了 */
    hand(st, kind) { if (kind) st.now = st.want = kind; return st.now; },
    /* 这个情形该看哪一页。平时是上次开着时看的那一页 */
    pick(cfg, kind) { const s = kind === 'road' ? cfg.scenes.filter(q => q.id === cfg.last)[0] || cfg.scenes.filter(q => !q.when)[0] : cfg.scenes.filter(q => q.when === kind)[0]; return s ? s.id : ''; }
  };
})();
