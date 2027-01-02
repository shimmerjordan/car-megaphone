/* 自带的模板。仪表 1920×720：底下透明的只用中间那块（612–1302 × 128–580），两边留给原厂的表。
   HUD 480×240：原厂的车速、限速、车道和前车在中间，所以只用左边 28–118、右边 360–441、顶上 5–32、底下 188–226。
   原厂只留车速和限速时（设置里的 hudMid），同一个模板换成 MID 里的大排法。
   名字和 Looks.java 里的一样，测试会核对，也会核对 HUD 模板没有压到原厂的字。 */
'use strict';
const Templates = (function () {
  const it = (k, x, y, w, h, p, o) => Object.assign({k, x, y, w, h, a: 100, f: 0}, p ? {p} : null, o), L = {cluster: [], hud: []};
  const add = (which, id, name, tip, d, items) => L[which].push(Object.assign({id, name, tip, bg: 'none', skin: 'clean', c: ''}, d, {base: id, items}));

  /* ---- 仪表 */
  add('cluster', 'video', '中间放视频', '两边是原厂的表，中间放图片视频', {}, [it('media', 620, 136, 676, 344), it('plate', 620, 488, 676, 82), it('status', 632, 494, 652, 70)]);
  add('cluster', 'navi', '导航', '大箭头、红绿灯、电子眼、车道和路况；没导航时写时间和方向', {}, [it('plate', 612, 128, 690, 452), it('nav', 640, 142, 300, 266, {s: 'big', hush: true}), it('light', 964, 146, 314, 84, {hush: true}), it('eye', 964, 238, 314, 82, {hush: true}), it('sapa', 964, 330, 314, 74, {hush: true}), it('lane', 640, 412, 634, 68, {hush: true}), it('tmc', 640, 490, 634, 26, {hush: true, rest: 'warn'}), it('status', 640, 482, 634, 42, {hush: true}), it('clock', 740, 180, 434, 140, {rest: 'nav'}), it('compass', 700, 356, 514, 84, {rest: 'nav'}), it('eta', 640, 450, 634, 66, {hush: true, rest: 'nav warn'}), it('temp', 640, 526, 634, 42, {s: 'line'})]);
  add('cluster', 'music', '音乐歌词', '图片垫底，上面是歌名和歌词', {}, [it('media', 612, 128, 690, 452, null, {f: 9}), it('plate', 612, 128, 690, 452, null, {a: 50, f: 9}), it('music', 660, 160, 590, 150), it('plate', 700, 326, 516, 6, {s: 'line'}), it('lyric', 640, 340, 630, 186, {s: 'roll'}), it('temp', 640, 534, 634, 32, {s: 'line', rest: 'warn'}), it('status', 640, 530, 634, 40, {hush: true})]);
  add('cluster', 'cams', '两侧影像', '左右后视镜的画面，下面是转向、车速和挡位', {}, [it('cam', 612, 130, 340, 226, {seat: 'left', b: 'line'}), it('cam', 962, 130, 340, 226, {seat: 'right', b: 'line'}), it('plate', 612, 364, 690, 214), it('speed', 790, 374, 334, 160), it('nav', 622, 376, 156, 154, {s: 'big', hush: true}), it('gear', 1140, 380, 150, 146), it('temp', 640, 540, 634, 32, {s: 'line', rest: 'warn'}), it('status', 640, 536, 634, 40, {hush: true})]);
  add('cluster', 'trail', '越野数据', '坡度侧倾、桥锁、胎压、水温和方向', {skin: 'trail'}, [it('plate', 612, 128, 690, 452), it('compass', 700, 130, 514, 74), it('offroad', 620, 212, 676, 214, {locks: true}), it('tyre', 620, 436, 230, 140, {temp: true}), it('data', 862, 446, 240, 124, {d: ['water', 'goil', 'four', 'alt']}), it('gball', 1140, 436, 146, 140)]);
  add('cluster', 'scene', '大表盘', '主题的背景上放两块大表和 3D 车', {bg: 'scene', skin: 'tech'}, [it('plate', 0, 540, 1920, 180, {s: 'down'}), it('speed', 206, 146, 420, 400, {s: 'dial', b: ''}), it('power', 1294, 146, 420, 400, {s: 'dial'}), it('car3d', 660, 250, 600, 310), it('nav', 745, 140, 430, 108, {b: 'glass', hush: true}), it('energy', 300, 566, 340, 70, {s: 'num'}), it('temp', 660, 566, 200, 70, {s: 'num'}), it('lyric', 880, 574, 390, 58), it('gear', 1290, 562, 300, 76)]);
  add('cluster', 'cinema', '全屏视频', '图片视频铺满，角上留车速', {bg: 'black'}, [it('media', 0, 0, 1920, 720), it('plate', 0, 400, 1920, 320, {s: 'down'}), it('speed', 220, 500, 330, 130, {s: 'num'}), it('lyric', 620, 540, 680, 90), it('energy', 1380, 492, 300, 78, {s: 'num'}), it('temp', 1380, 574, 300, 62, {s: 'num'})]);
  add('cluster', 'bare', '只留车速', '黑底，一个大车速，别的都收起来', {bg: 'black', skin: 'mono'}, [it('speed', 610, 150, 700, 330, {s: 'num'}), it('power', 660, 500, 600, 60, {s: 'bar'}), it('nav', 230, 230, 330, 150, {hush: true}), it('gear', 1400, 230, 240, 170), it('status', 560, 580, 800, 54)]);

  /* ---- HUD。字都要大，所以每块只放一两样；没有数的自己空着，不写字。
     rest 是什么时候让位，only 是只在什么时候画：nav 有导航，dir 有方向数据，lane 有车道，alert 有提醒或者前面有电子眼，warn 有提醒，park 停在 P 挡。左边平时放时间或方向，开始导航就换成转向。
     原厂的车速到三位数时从 118 开始，左边这栏在它旁边的东西最多到 114 */
  const nav = (x, w, p) => it('nav', x, 38, w, 148, Object.assign({s: 'big', hush: true}, p)), foot = p => it('status', 36, 197, 400, 28, p), rest = p => Object.assign({rest: 'nav'}, p), top = p => it('power', 50, 2, 380, 29, p), time = it('clock', 26, 44, 86, 38, rest());
  /* 底下一行：有提醒先写提醒，平时写三个数 */
  const nums = p => it('power', 36, 197, 400, 28, Object.assign({s: 'num', rest: 'alert'}, p));
  add('hud', 'clean', '清晰', '导航、挡位、油电、转速和电功率都有', {}, [top(), nav(26, 88), time, it('gear', 362, 38, 78, 60), it('energy', 362, 102, 78, 86), foot()]);
  add('hud', 'mini', '极简', '只有转向和挡位，没事时更空', {skin: 'mono', c: '#ffd24a'}, [it('nav', 26, 44, 88, 132, {s: 'big', hush: true}), it('gear', 368, 58, 66, 52, {s: 'big'}), nums({only: 'park'}), foot({hush: true})]);
  add('hud', 'navi', '导航', '转向、红绿灯倒数、车道、剩余路程', {}, [it('lane', 134, 4, 212, 28, {hush: true}), top({rest: 'lane'}), nav(26, 88), it('compass', 26, 74, 86, 64, rest({s: 'text'})), it('clock', 26, 44, 86, 38, {rest: 'nav dir'}), it('light', 362, 38, 78, 40, {hush: true}), it('energy', 362, 86, 78, 100), it('tmc', 134, 188, 212, 8, {hush: true}), it('status', 50, 199, 380, 27)]);
  add('hud', 'lyric', '歌词', '底下两行歌词，左边还有转向', {c: '#ff9fb6'}, [it('music', 120, 3, 240, 27, {s: 'line', rest: 'park'}), it('power', 50, 3, 380, 27, {s: 'num', only: 'park'}), nav(26, 88), time, it('gear', 362, 36, 78, 62), it('energy', 362, 102, 78, 82), it('lyric', 40, 188, 400, 38)]);
  add('hud', 'trail', '越野', '坡度、侧倾、桥锁、胎压、水温', {skin: 'trail'}, [it('compass', 120, 3, 240, 28), it('tyre', 26, 38, 86, 96, {temp: true}), it('temp', 26, 138, 86, 48), it('gear', 362, 34, 78, 84), it('power', 361, 120, 80, 68, {s: 'num'}), it('offroad', 66, 192, 348, 34, {s: 'num'})]);
  add('hud', 'race', '赛道', '转速、功率、G 值', {skin: 'race'}, [top(), it('gball', 26, 38, 86, 82), it('nav', 26, 124, 90, 62, {hush: true}), it('gear', 362, 38, 78, 70, {s: 'big'}), it('tyre', 360, 114, 82, 72, {s: 'grid'}), foot()]);
  add('hud', 'mecha', '机甲', '切角框，青色线条', {skin: 'tech'}, [top(), it('nav', 26, 36, 86, 150, {s: 'big', hush: true, b: 'line'}), it('gball', 26, 58, 86, 106, rest({b: 'line'})), it('gear', 360, 36, 82, 66, {b: 'line'}), it('energy', 360, 106, 82, 82, {b: 'line'}), foot()]);
  add('hud', 'cat', '萌猫', '圆圆的字，粉色', {skin: 'cat'}, [top(), nav(26, 88), time, it('gear', 362, 38, 78, 60), it('energy', 362, 102, 78, 86), foot()]);
  add('hud', 'jade', '国风', '金字、宋体', {skin: 'jade'}, [it('compass', 134, 3, 212, 28), nav(26, 88), time, it('gear', 362, 36, 78, 66), it('energy', 362, 106, 78, 80), nums(), foot({hush: true})]);

  /* ---- HUD 的大排法：原厂只在中间留车速和限速时用。还是那个模板，字更大。
     free() 算出框外面能用的地方，左、中、右三栏，中间那栏被框分成上下两截。右栏离框远一点：车速到三位数时，挡位不能和它连着读。要一块拿走一块，所以框挪了、改了大小也排得下 */
  function free(set) {
    const r = Factory.zones('hud', set)[0], n = Math.round, R = n(r[0] + r[2]), X = [28, n(r[0]) - 4, Math.max(R + 4, Math.min(R + 12, 330)), 440], Y = [n(r[1]) - 4, n(r[1] + r[3]) + 4], t = [5, 5, 5], b = [226, 226, 226];
    return {
      /* 原厂车速那一行的高度 */
      y: n(r[1] + r[3] * .22),
      /* 从第 i 栏到第 j 栏横着一行，高 h。up 是先看上面，放不下就换一边；两边都没地方就不要了 */
      row(i, j, h, up) {
        let T = 0, B = 240; for (let k = i; k <= j; k++) { T = Math.max(T, t[k]); B = Math.min(B, b[k]); } const a = Y[0] - T, c = B - Y[1], top = up ? a >= h || a >= c : c < h && a > c, q = Math.min(h, top ? a : c), y = top ? T : B - q; if (q < 12) return null;
        for (let k = i; k <= j; k++) if (top) t[k] = y + q + 4; else b[k] = y - 4; const x = X[i] + (i ? 8 : 0); return [x, y, X[j + 1] - x, q];
      },
      /* 第 i 栏从上往下的一块，占剩下的几成，不写就全要。整个画面挪到一边又缩小时，那一栏窄得放不下东西，就不要了 */
      col(i, k) { const y = t[i], h = Math.round((b[i] - y) * (k || 1)), w = X[i + 1] - X[i]; t[i] = y + h + 4; return w < 40 ? null : [X[i], y, w, h]; }
    };
  }
  const put = (k, r, p) => r && it(k, r[0], r[1], r[2], r[3], p), big = {s: 'big', hush: true}, num = {s: 'num'}, hush = {hush: true};
  /* 一块里居中的一小块，最高 h */
  const inner = (r, h) => { if (!r) return null; const q = Math.min(h, r[3]); return [r[0] + 4, r[1] + Math.round((r[3] - q) / 2), r[2] - 8, q]; };
  /* 转向只有导航时才有，占的地方又大：没导航时那里放 k。c 是连方向数据也没有时写时间，多高 */
  const top1 = (r, h) => r && [r[0] + 4, r[1] + 8, r[2] - 8, h], turn = (r, k, p, h, c) => [put(k, k === 'clock' ? top1(r, h) : inner(r, h), rest(p)), c && put('clock', top1(r, c), {rest: 'nav dir'}), put('nav', r, big)];
  /* 一行里有提醒先写提醒，平时写三个数 */
  const line = (r, p) => [put('power', r, Object.assign({s: 'num', rest: 'alert'}, p)), put('status', r, hush)];
  const MID = {
    clean(z) { const f = z.row(0, 2, 27), w = z.row(1, 2, 66, 1); return [put('power', w)].concat(turn(z.col(0), 'clock', null, 52), put('gear', z.col(2, .48)), put('energy', z.col(2), num), put('status', f)); },
    mini(z) { const f = z.row(0, 2, 27), g = z.col(2); return [put('nav', z.col(0), big), put('gear', g && [g[0] + 20, Math.max(4, z.y - 30), g[2] - 20, 60], {s: 'big'})].concat(line(f, {only: 'park'})); },
    navi(z) { const f = z.row(1, 2, 27), l = z.row(1, 2, 66, 1); return [put('lane', l && [l[0], l[1], l[2], Math.min(60, l[3])], hush), put('power', l, {rest: 'lane'})].concat(turn(z.col(0), 'compass', {s: 'text'}, 90, 52), put('light', z.col(2, .42), hush), put('energy', z.col(2), num), put('status', f)); },
    lyric(z) { const l = z.row(0, 2, 66, 1), f = z.row(1, 2, 27); return [put('lyric', l)].concat(turn(z.col(0), 'music', null, 84), put('gear', z.col(2, .5)), put('energy', z.col(2), num), put('power', f, num)); },
    trail(z) { const c = z.row(1, 2, 44, 1); return [put('compass', c), put('offroad', z.col(0, .36), num), put('temp', z.col(0, .36)), put('tyre', z.col(0)), put('gear', z.col(2, .5)), put('power', z.col(2), num)]; },
    race(z) { const f = z.row(0, 2, 27), w = z.row(0, 2, 66, 1), l = z.col(0), g = z.col(2); return [put('power', w)].concat(turn(l, 'gball', null, l && l[2] - 16), put('gear', inner(g, 64), {s: 'big'}), put('status', f)); },
    mecha(z) { const f = z.row(0, 2, 27), w = z.row(1, 2, 66, 1), l = z.col(0); return [put('power', w), put('gball', l, rest({b: 'line'})), put('nav', l, {s: 'big', hush: true, b: 'line'}), put('gear', z.col(2, .48), {b: 'line'}), put('energy', z.col(2), {s: 'num', b: 'line'}), put('status', f)]; },
    cat(z) { const f = z.row(0, 2, 27), w = z.row(1, 2, 66, 1); return [put('power', w)].concat(turn(z.col(0), 'clock', null, 52), put('gear', z.col(2, .46)), put('energy', z.col(2), {s: 'rings'}), put('status', f)); },
    jade(z) { const f = z.row(0, 2, 27), w = z.row(1, 2, 46, 1); return [put('power', w, num)].concat(turn(z.col(0), 'compass', {s: 'rose'}, 130, 52), put('gear', z.col(2, .5)), put('energy', z.col(2), num), put('status', f)); }
  };

  /* 网页不认识的组件丢掉：自己存的排法里可能还有以前的 */
  const known = l => l.items.every(q => Parts.all[q.k]) ? l : Object.assign({}, l, {items: l.items.filter(q => Parts.all[q.k])});
  return {
    /* 有哪些 */
    list: which => L[which],
    /* 按编号找一份，给的是复制品，改了不影响原来的。HUD 照 set 里说的原厂显示什么，给平时的或者大的排法 */
    get(which, id, set) { const t = L[which].filter(q => q.id === id)[0]; return t ? JSON.parse(JSON.stringify(which === 'hud' && set && set.hudMid ? Object.assign({}, t, {items: MID[id](free(set)).filter(Boolean)}) : t)) : null; }, known,
    /* 现在用的是哪一份排法。仪表只用主题时是 null */
    now(which, set) {
      const id = set[which], own = set[which + 'Layout'], hud = which === 'hud'; if (!hud && !id) return null; const l = id === 'own' && own ? known(own) : this.get(which, id, set) || (hud ? this.get('hud', 'clean', set) : null);
      /* 对准原厂的字时，在 HUD 上把框画出来。用四条细线拼：整个的边框会跟着样式变斜、切角 */
      if (!hud || !set.hudMid || !set.hudAim) return l; const [x, y, w, h] = Factory.zones('hud', set)[0].slice(0, 4).map(Math.round);
      return Object.assign({}, l, {items: l.items.concat([[x, y, w, 2], [x, y + h - 2, w, 2], [x, y, 2, h], [x + w - 2, y, 2, h]].map(r => put('plate', r, {s: 'frame', c: '#ffffff'})))});
    }};
})();
