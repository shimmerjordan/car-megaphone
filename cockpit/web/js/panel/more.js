/* 面板上的模块，另一半：导航、歌、时钟、照片、摄像头，和鸣野的喊话、声浪、打开应用。
   除了 f s off，还可以带：do 点了按钮做什么；hold(按下没有) 按住的；eyes 要哪几路摄像头，said 那一路怎么样了；mega 鸣野那边变了；back 离开过又回来了 */
'use strict';
(function () {
  const {min, floor} = Math, {n, vl, RE} = K, {size, cls, lim} = Mods, btn = (act, h, c) => `<button data-do="${K.esc(act)}"${c ? ` class="${c}"` : ''}>${h}</button>`;

  /* ---- 导航：下一个路口。没在导航时写车速和限速，给三个键去开始导航。要另外装高德车机版，车上自带的那个只读得到几点到 */
  const MAP = 'com.autonavi.amapauto';
  Mods.nav = m => {
    /* 矮的一排；宽的左图右字；窄的图和距离在上；竖长的从上往下 */
    const kind = m.h <= 3.9 ? 'small' : m.h - 3.9 >= m.w * .49 ? 'col' : m.w >= 11 ? 'big' : 'tall', big = kind !== 'small', side = kind === 'big' || !big, a = {small: min(m.h * .86, m.w * .32), col: min(m.w, m.h - 3.9), big: min(m.h, m.w * .4), tall: min(m.h - 2.85, m.w * .46)}[kind], tw = side ? m.w - a - .4 : m.w - .2;
    const f = {small: min(m.h * .36, tw * .27), col: min(1.5, tw * .25), big: min(m.h * .4, tw * .27), tall: min(a * .62, (m.w - a) * .28)}[kind], z = big ? lim(f / 2.15, .78, 1.5) : 1, room = side ? tw : m.w; cls(m, kind); size(m, f); m.q.css('--z', z.toFixed(2));
    const box = `<div class=tu data-r=tu style="width:${kind === 'col' ? '100%' : RE(a)};height:${a.toFixed(2)}rem;font-size:${min(1.1, a * .28).toFixed(2)}rem">`;
    const r = K.fill(m.e, `<div class="go no" data-r=go>${box}</div><div class=tx><div class=ds><b class=nu data-r=d>--</b><i class=un data-r=du></i><span class=wd data-r=wd></span></div><div class=rd data-r=rd></div>`
      + `${big ? '<div class=ex data-r=ex><div class="lns no" data-r=ln></div><div class="lt no" data-r=lt><i></i><b data-r=ls></b></div><div class="ey no" data-r=ey><span class=limit data-r=ev></span><span data-r=ed></span></div><div class="nx no" data-r=nx></div></div>' : ''}<div class=en><span>到达 <b data-r=eta>--</b></span><span>还要 <b data-r=ti>--</b></span><span>剩余 <b data-r=le>--</b></span></div></div></div>`
      + `<div class=idle data-r=idle>${box.replace(' data-r=tu', '')}${K.road()}</div><div class=tx><div class=ds><b class=nu data-r=v>--</b><i class=un>km/h</i><div class="limit no" data-r=il></div></div><div class=rd data-r=cu></div><div class="lb tip" data-r=tip>没有在导航</div>${big ? `<div class="maps no" data-r=maps>${btn('map:home', '回家')}${btn('map:work', '去公司')}${room > 5.9 ? btn('map:', '打开高德') : ''}</div>` : ''}</div></div>`);
    /* 最后一行。own 是自带的高德说的几点到，有它就收起那几个键 */
    const G = K.mega(), long = room > 8.8 || big && room > 4.6; let yes = null, icon = null, lanes = null;
    const foot = own => { if (r.maps) { r.maps.show(yes && !own); r.tip.show(!yes || own); } r.tip.set(own ? (room > 4.6 ? '自带的高德在导航，' : '') + own + ' 到' + (long ? '。转向要用高德地图车机版' : '') : yes !== false ? '没有在导航' : long ? '装上高德地图车机版才有路口，自带的高德读不到' : '要装高德地图车机版'); };
    const look = () => { Mods.apps.list().then(l => { yes = !G || l.some(a => a.id === MAP); }, () => {}); }; look();
    const R = (q, t) => q.fit(t, tw, big ? .84 * z : .5, big ? .46 : .34);
    return {f(D) {
      const N = D.nav, on = N.on; r.go.show(on); r.idle.show(!on); if (!on) { foot(N.time == null && N.eta); r.v.set(D.kmh).on('bad', D.over); r.il.show(D.limit).set(D.limit || ''); r.cu.show(N.cur); R(r.cu, N.cur || ''); return; }
      if (N.icon !== icon) { icon = N.icon; r.tu.html(K.SIGN[icon] ? `<div class=sgn>${K.SIGN[icon]}</div>` : K.turn(icon, big)); r.wd.set(K.TURN[icon] || '直行'); } const d = K.far(N.dist), word = r.wd.v || '', left = (kind === 'tall' ? m.w - a - .5 : tw - (K.em(d[0]) * 1.07 + K.em(d[1]) * .34) * f - .7) / (K.em(word) + .1); r.d.set(d[0]); r.du.set(d[1]); if (big) r.wd.css('font-size', RE(min(.6, left))).on('no', left < .34);
      const out = N.exit || N.round; R(r.rd, (N.road || '--') + (out && typeof out !== 'object' ? `  ${/\d$/.test(out) ? '出口 ' + out : out}` : '')); r.le.mix(K.far(N.left).join(' ')); r.ti.mix(K.span(N.time)); r.eta.set(N.eta || '--'); if (!big) return;
      if (N.lanes !== lanes) { lanes = N.lanes; r.ln.show(lanes && lanes.length).html(lanes ? lanes.map(K.lane).join('') : ''); } const q = D.light; r.lt.show(q); if (q) { r.lt.on('red', q.c === 'red').on('green', q.c === 'green').on('yellow', q.c === 'yellow'); r.ls.set(q.s == null ? '' : q.s); }
      /* 这一排：车道、灯、电子眼和限速，没有车道和灯时写再下一个路口。电子眼和限速总要看得到：写不下先省掉“电子眼”，再整排缩小。大小都按 em，老内核的 zoom 不管 rem */
      const c = N.eye && N.eye.d > 0 ? N.eye : null, v = c ? c.v : D.limit, L = lanes && lanes.length ? lanes.length * .92 + .5 : 0, n2 = q || L ? null : N.then, then = n2 ? K.far(n2.d).join(' ') : '', far = c ? K.far(c.d).join(' ') : '', w = s => L + (q ? 2.1 : 0) + (c || v ? 1.1 + K.em(s) * .46 : 0) + (n2 ? 2.5 + K.em(then) * .46 : 0), t = w('电子眼 ' + far) * z > room ? far : far && '电子眼 ' + far;
      r.ey.show(c || v); if (c || v) { r.ev.show(v > 0).set(v || ''); r.ed.set(t); } r.nx.show(n2); if (n2) r.nx.html(`<span class=lb>然后</span>${K.turn(n2.i)}<span>${then}</span>`); r.ex.css('font-size', RE(min(z, room / (w(t) + .1))));
    }, back: look, do: {map(to) { if (G) G.map(to || ''); else none(); }}, tap: 'map'};
  };

  /* ---- 剩余里程，照着高速路牌的样子。没在导航时写还能跑多远 */
  Mods.road = m => {
    const flat = m.h < 2.3, big = !flat && m.w > 6 && m.h > 3, f = big ? min(m.h * .34, m.w * .17) : flat ? min(m.h * .5, m.w * (m.w > 5.8 ? .13 : .2)) : min(m.h * .34, m.w * .2); cls(m, big ? 'big' : flat ? 'flat' : 'small', flat && m.w <= 5.8 ? 'bare' : ''); size(m, f); m.q.css('--li', RE(flat ? min(.66, m.h * .44) : min(big ? .86 : .6, (m.h - f - .5) / (big ? 3 : 2))));
    const r = K.fill(m.e, `<div class=sg><div class=a><div class=lb data-r=n1>剩余</div>${vl('v1', '公里', 'u1')}</div><div class=b>${[2, 3].map(i => `<div class=li><span class=lb data-r=n${i}></span><b data-r=v${i}>--</b></div>`).join('')}${big ? '<div class="li sa" data-r=sa><span class=lb data-r=n4></span><b data-r=v4></b></div>' : ''}</div></div>`);
    return {s(D) {
      const N = D.nav, on = N.left != null, p = on ? N.sapa : null, a = K.far(N.left); r.n1.set(on ? '离目的地' : '还能跑'); r.v1.set(on ? a[0] : D.ev == null || D.dte == null ? '--' : n(D.range)); r.u1.set(on ? a[1] : '公里'); r.n2.set(on ? '到达' : '用油'); r.v2.mix(on ? N.eta || '--' : n(D.dte) + ' 公里'); r.n3.set(on ? '还要' : '用电'); r.v3.mix(on ? K.span(N.time) : n(D.ev) + ' 公里');
      if (r.sa) { r.sa.show(p && p.d > 0); if (p && p.d > 0) { r.n4.set(p.n || '服务区'); r.v4.mix(K.far(p.d).join(' ')); } }
    }};
  };

  /* ---- 歌。封面 live.js 已经取好了 */
  const keys = () => `<div class=ct>${btn('music:prev', K.icon('prev'))}${btn('music:play', K.icon('play', 'i1') + K.icon('pause', 'i2'), 'pp')}${btn('music:next', K.icon('next'))}</div>`, music = {music: Mods.music = a => K.call({act: 'music', do: a}).then(r => { if (r.error) Panel.say(r.error); })};
  /* 去座舱的别的页：先退出整屏，那边要靠侧栏回来 */
  const leave = to => { const G = K.mega(); if (G && G.go) { G.full(false); G.go(to); } };
  /* 没给“读取通知”切不了歌，按键换成去给。这时也可能有歌名，是仪表日志里的。歌名来了、没了马上再问 */
  const hush = D => { const t = Date.now(), no = !D.title; if (D.live && (hush.no !== no || !(t - hush.at < (hush.ask ? 1e4 : 6e4)))) { hush.no = no; hush.at = t; K.call({act: 'state'}).then(s => { hush.ask = (s.sources || []).some(x => /读取通知/.test(x.state || '')); }); } return hush.ask ? '看不到歌名' : '没有在放歌'; };
  Mods.mute = D => !!hush(D) && !!hush.ask;
  Mods.song = m => {
    const tall = m.h > 4.4 && m.h > m.w * .85, sq = !tall && m.h > 3.72 && m.w < 8, wide = !tall && !sq && m.w > 5.4, low = m.h < 2.7, ly = tall ? m.h - 4.6 >= 2.2 : sq || wide && m.h > 4.2, cv = tall ? min(m.w, m.h * .49, m.h - (ly ? 4.6 : 3.3)) : sq ? min(1.9, m.h - 2.9) : min(m.h, m.w * .42); cls(m, tall ? 'tall' : sq ? 'sq' : wide ? 'wide' : 'small', low ? 'low' : ''); size(m, .5); m.q.css('--cv', RE(cv));
    /* 歌名多宽；太长时有没有地方写两行 */
    const tw = sq ? m.w - cv - 1 : tall ? m.w - .7 : m.w - cv - .7, room = tall || (sq ? cv > 1.6 : m.h > 3.4 + (ly ? .75 : 0)), lw = tall || sq ? m.w - .7 : tw, lf = lim(lw / 10.6, .34, .46), r = K.fill(m.e, `<div class=cv data-r=cv><div class=nocv data-r=nc></div></div><div class=tx><div class=ti data-r=ti>--</div><div class=ar data-r=ar></div>${ly ? `<div class=ly data-r=ly style="--lf:${lf.toFixed(2)}rem"><div class=l1 data-r=l1></div><div class=l2 data-r=l2></div></div>` : ''}${low ? '' : `<div class=pg>${K.bar('pg')}<span data-r=t0></span><span data-r=t1></span></div>`}${keys()}${btn('perm:song', '<span data-r=pm></span>', 'ask')}</div>`); let pic = null, img = null;
    return {do: Object.assign({perm: () => { const g = K.mega(); if (g) g.perm('song'); }}, music), f(D) { const M = D.music; if (r.pg) { r.pg.bar(M.dur ? M.pos / M.dur : 0); r.t0.set(M.pos == null ? '' : K.ms(M.pos)); r.t1.set(M.dur == null ? '' : K.ms(M.dur)); } if (ly) { const L = D.lyric, t = L ? L.now || '♪' : ''; if (t !== r.l1.v) r.ly.on('two', K.em(t) * lf > lw); r.l1.set(t); r.l2.set(L ? L.next : ''); } }, s(D) {
      const M = D.music, p = M.pic && M.pic.el ? M.pic : null; const t = D.title || hush(D), two = room && K.em(t) * .42 > tw; r.ti.fit(t, two ? 99 : tw, two ? .42 : low || !tall && !sq && !wide ? .46 : sq ? .52 : .6, .38); m.q.on('long', two); r.nc.html(p ? '' : Skins.cover(m.style, D.title || '')); r.ar.set(D.artist || ''); m.q.on('playing', M.play).on('none', !D.title).on('perm', Mods.mute(D)); r.pm.set(D.title ? '允许切歌' : '允许读歌名');
      if (p !== pic) { pic = p; if (img) img.remove(); img = null; if (p) { img = new Image(); img.src = p.el.src; r.cv.e.appendChild(img); } }
    }};
  };
  Mods.lyric = m => {
    const k = lim(floor((m.h - .5) / .95) | 1, 1, 5), mid = k >> 1, f = min(.78, (m.h - .4) / (k + .9), m.w * .09), by = m.h - f * (k * 1.05 + .4) > .84; size(m, f); const r = K.fill(m.e, `<div class="lys k${k}">${Array.from({length: k}, (_, i) => `<div class="l${i === mid ? ' me' : Math.abs(i - mid) > 1 ? ' far' : ''}" data-r=l${i}></div>`).join('')}</div>${by ? '<div class=by data-r=by></div>' : ''}`), box = new K.Ref(m.e.querySelector('.lys')), me = r['l' + mid];
    return {f(D) { const L = D.lyric, all = L && L.all, now = L ? L.now || '♪' : ''; if (now !== me.v) box.on('two', K.em(now) * f > m.w); for (let i = 0; i < k; i++) r['l' + i].set(!D.title ? i === mid ? hush(D) : '' : !L ? i === mid ? D.title : i === mid + 1 ? '这首没有歌词' : '' : i === mid ? now : all ? all[L.i + i - mid] || '' : ''); if (by) r.by.set(D.title && L ? D.title + (D.artist ? '  ' + D.artist : '') : ''); }};
  };

  Mods.clock = m => {
    const big = m.h > 3.4 && m.w > 7, tall = !big && m.h > 3.2; cls(m, big ? 'big' : tall ? 'tall' : 'small'); size(m, big ? m.style === 'sand' ? min((m.h - 1) * .98, m.w / 2.95) : min(m.h * .86, (m.w - 3.9) / {stone: 2.28, draft: 2.32, paper: 2.45}[m.style]) : min(m.h * (tall ? .42 : .6), m.w * .36)); const r = K.fill(m.e, `<div class=tm><b class=nu><span data-r=h>--</span><span class=co>:</span><span data-r=m>--</span></b></div><div class=dt data-r=dt><span data-r=d></span><span data-r=w></span><span data-r=o></span></div>${big ? '<div class=day><i data-r=day></i></div>' : ''}`);
    if (big && m.style === 'sand') r.dt.css('font-size', RE(min(.6, m.w / 13.5)));
    return {s(D) { if (!D.clock) return; const t = D.clock.split(':'); r.h.set(+t[0] < 10 && m.style === 'paper' ? +t[0] : t[0]); r.m.set(t[1]); const w = '日一二三四五六'[new Date(Date.now() + (Live.skew || 0)).getDay()], o = D.out == null ? '' : `车外 ${Math.round(D.out)}°`, line = !big && !tall, all = K.em(D.date + w + o) + 3.4; r.d.set(D.date); r.w.set((line && all * .38 > m.w ? '周' : '星期') + w); r.o.set(line && all * .3 > m.w ? '' : o); if (line) r.dt.css('font-size', RE(lim(m.w / (r.o.v ? all - 1 : K.em(D.date) + 2.6), .3, .38))); if (r.day) r.day.along((+t[0] * 60 + +t[1]) / 1440); }};
  };

  /* ---- 照片：下一张读好了才换，旧的马上放掉。快占满一屏时角上带时间 */
  let album = null, asked = null; const photos = () => album && Date.now() - album.at < 60000 ? Promise.resolve(album.l) : asked || (asked = K.call({act: 'photos'}).then(r => { asked = null; if (r.error) return null; const l = (r.list || []).filter(q => q.kind !== 'vid').map(q => q.url || `/media/${encodeURIComponent(q.name)}?v=${r.ver || 0}`); album = {at: Date.now(), l}; return l; }));
  Mods.photo = m => {
    const hw = Math.round(min(m.w * .84, (m.h - .96) * 2 / .93) * 100) / 100, r = K.fill(m.e, `<div class=ph data-r=ph></div>${m.w > 14 && m.h > 6 ? '<div class=corner><b class=nu data-r=t></b><span data-r=d></span></div>' : ''}<div class=nop data-r=no>${Skins.plinth(m.style, m.w / m.h)}<div class=car style="background-image:url(art/panel/${m.set}-hero.webp);width:${hw}rem;height:${hw / 2}rem"></div><span>${m.w > 8 ? '点一下去「设置」，在「图片和视频」里加照片' : m.w > 3.6 ? '去「设置」加照片' : ''}</span></div>`), gap = (m.p.every || 20) * 1000; let l = null, i = -1, at = 0, now = null, busy = false, dead = false, next = 0;
    /* 座舱还没起来时要不到，那不是没有照片，过几秒再要 */
    const ask = () => { next = performance.now() + 5000; photos().then(x => { if (!x || dead) return; l = x; r.no.show(!x.length); if (!x.length && now) { now.remove(); now = null; } }); }; ask();
    return {s(D) {
      if (r.t && now) { r.t.set(D.clock); r.d.set(D.date); }
      if (!l && performance.now() > next) ask(); if (!l || !l.length || busy || now && (l.length < 2 || performance.now() - at < gap)) return; busy = true; i = (i + 1) % l.length; const e = new Image();
      e.onload = () => { busy = false; if (dead) return; at = performance.now(); const old = now; now = e; r.ph.e.appendChild(e); e.offsetWidth; e.className = 'on'; if (old) setTimeout(() => old.remove(), 700); }; e.onerror = () => { busy = false; l.splice(i--, 1); r.no.show(!l.length); }; e.src = l[i];
    }, off() { dead = true; r.ph.e.textContent = ''; }, back() { album = null; ask(); }, do: {next: () => { if (l && !l.length) leave('set'); at = -1e9; }}, tap: 'next'};
  };

  /* ---- 摄像头。画面由车机垫在网页下面，有画面了那一格就挖空 */
  const SEAT = {front: '前', rear: '后', left: '左', right: '右'};
  Mods.cam = m => {
    const see = m.p.see || 'front', l = see === 'four' ? ['front', 'rear', 'left', 'right'] : [see], k = l.length, row = k > 1 && m.w > m.h * 2.2, can = !!(window.Bridge && Bridge.eyes), h = m.h / (k > 1 && !row ? 2 : 1), why = l.map(() => can ? '正在打开' : k > 1 ? '' : '在车机上才有画面'); cls(m, k > 1 ? row ? 'row' : 'quad' : 'solo');
    const r = K.fill(m.e, (k > 1 ? l.concat('') : l).map((s, i) => `<div class="eye wait${s ? '' : ' all'}" data-r=e${i}><div class=pl data-r=p${i}>${K.icon('eye')}<span data-r=t${i}></span></div>${s ? `<span class=tag>${SEAT[s]}</span>` : ''}</div>`).join(''));
    /* 没有画面的原因：写不下先去掉图标，再缩字，再不行只剩图标。几格一样就合成一句 */
    const up = .72, put = (i, t, h) => { const p = r['p' + i], s = r['t' + i], R = Panel.rem(), big = x => s.e.offsetHeight > x * R; let f = .36; s.set(t).css('font-size', f + 'rem'); if (h > 1.9 && (!t || !big(h - 2.05))) { p.on('bare'); return; } p.on('bare', 1); while (big(h - up) && f > .22) s.css('font-size', RE(f -= .02)); if (big(h - up)) { s.set(''); p.on('bare', h < 1.9); } };
    const draw = () => { const one = k > 1 && why[0] && why.every(t => t === why[0]); m.q.on('same', one); if (one) put(k, why[0], m.h); else why.forEach((t, i) => put(i, t, h)); }; draw();
    return {eyes: l.map((seat, i) => ({seat, e: r['e' + i].e})), said(i, t) { why[i] = t; r['e' + i].on('wait', t); draw(); }, do: {go: () => leave(/“设置”/.test(why) ? 'set' : 'eyes')}, tap: 'go'};
  };

  /* ---- 鸣野的功能。单独打开就摆几个样子 */
  const DEMO = ['谢谢', '您先过', '请让一下', '不好意思', '关远光灯', '车灯没开', '麻烦挪车', '倒车'].map((name, i) => ({ref: 'demo' + i, name, text: ''})), none = () => Panel.say('要在车机上用'); let words = null;
  const grid = (m, c, r, pad) => m.q.css('--n', c).css('--m', r).css('--w', RE(m.w / c - pad));
  /* 一句话断成两行：尽量断在标点后面，两行差不多长 */
  const two = s => { let o = {w: 99, c: 99}; for (let i = 1; i < s.length; i++) { const a = s.slice(0, i), b = s.slice(i), w = Math.max(K.em(a), K.em(b)), c = w + (/[，。！？、 ]$/.test(a) ? 0 : 1); if (c < o.c && !/^[，。！？、]/.test(b) && !(/\w$/.test(a) && /^\w/.test(b))) o = {a, b, w, c}; } return o; };
  Mods.say = m => {
    const col = lim(floor((m.w + .1) / 2.7), 1, 6), row = Math.max(1, floor((m.h + .1) / 1.45)), r = K.fill(m.e, '<div class=keys data-r=k></div>'), G = K.mega(); let l = [], e = [], was = '';
    const draw = x => { const j = JSON.stringify(x); if (j === was) return; was = j; l = x.slice(0, col * row); const c = min(col, Math.ceil(l.length / row) || 1), last = l.length % c; grid(m, c, Math.ceil(l.length / c), .5); const rh = m.h / Math.ceil(l.length / c); const f = min(.56, m.w / c * .17, rh * (rh < 1.2 ? .46 : .36)), W = m.w / c - .5; size(m, f); r.k.html(l.map(q => { const e = two(q.name), f1 = min(f, W / (K.em(q.name) + .1)), f2 = min(f, rh * .31, W / (e.w + .1)), x = f2 > f1 * 1.25; return btn('say:' + q.ref, `<span class=nm style="font-size:${(Math.max(.22, x ? f2 : f1) - .005).toFixed(2)}rem">${x ? K.esc(e.a) + '<br>' + K.esc(e.b) : K.esc(q.name)}</span>` + K.icon('stop')); }).join('') || '<div class=lb>还没有常用的话</div>'); e = [].map.call(r.k.e.querySelectorAll('button'), b => new K.Ref(b)); if (last && e.length) e[e.length - 1].e.style.gridColumn = `span ${c - last + 1}`; news(); }, news = () => { const t = G && G.now(); e.forEach((b, i) => { const me = t && t.busy === 'play' && (t.ref === l[i].ref || t.name === l[i].name); b.on('air', me && t.outside).on('on', me && !t.outside); }); };
    const pull = () => { news(); if (G) G.phrases().then(x => draw(words = x)).catch(() => {}); }; if (words) draw(words); if (!G) draw(DEMO); pull();
    return {mega: pull, do: {say(ref) { if (!G) return none(); const t = G.now(); if (t.busy === 'play' && e.some((b, i) => l[i].ref === ref && (b.c.air || b.c.on))) G.stop(); else G.say(ref); }}};
  };
  Mods.talk = m => {
    size(m, m.h < 1.5 ? min(.5, m.h * .5, (m.w - .5) / 5.9) : min(.62, m.h * .26, m.w * .14)); cls(m, m.h < 1.5 ? 'slim' : ''); const r = K.fill(m.e, `<button class=ptt data-hold data-r=b>${K.icon('mic')}<span data-r=t>按住喊话</span></button>`), G = K.mega(); const news = () => { const t = G && G.now(), on = t && t.busy === 'talk'; r.b.on('air', on && t.outside).on('on', on && !t.outside); r.t.set(on ? t.name || '正在喊话' : '按住喊话'); };
    news(); return {mega: news, hold(on) { if (!G) { if (on) none(); return; } G.hold(on); r.b.on('down', on); }};
  };
  /* 开关：宽的右边带拨钮，窄的图标在上字在下 */
  const flip = (m, act, ic, name) => { const slim = m.h < 1.5, kn = m.w > 4.7, n = K.em(name); cls(m, slim ? 'slim' : kn ? '' : 'v'); size(m, slim ? min(.5, m.h * .5, (m.w - (kn ? 2.3 : 1)) / (n + 1.3)) : kn ? min(.56, m.h * .26, (m.w - 2.3) / (n + 1.2)) : min(.56, m.h * .2, (m.w - .5) / n)); return K.fill(m.e, `<button class=sw data-do=${act} data-r=b>${K.icon(ic)}<span class=tx><span class=nm>${name}</span>${slim ? '' : '<span class=lb data-r=t></span>'}</span>${kn ? '<i class=kn></i>' : ''}</button>`); }, flipW = m => m.w - (m.w > 4.7 ? 2.7 : .5);
  Mods.rev = m => {
    const r = flip(m, 'rev', 'sound', '声浪'), G = K.mega(); const news = () => { const q = G && G.revNow(), on = q && q.on, air = on && q.where !== 'in'; r.b.on('air', air).on('on', on && !air); if (r.t) { const s = on ? (air ? '车外在响，' : '') + (q.name || '开着') : '关着'; r.t.fit(air && K.em(s) * .27 > flipW(m) ? '车外在响' : s, flipW(m), .34, .26); } };
    news(); return {mega: news, do: {rev() { if (!G) return none(); G.rev(!G.revNow().on); }}};
  };
  let icons = null, seen = 0, asking = null;
  Mods.apps = m => {
    const col = lim(floor((m.w + .06) / 1.5), 1, 8), row = Math.max(1, floor((m.h + .1) / 1.75)), name = m.h > 1.6, r = K.fill(m.e, '<div class=keys data-r=k></div>'), G = K.mega(); size(m, .34); cls(m, name ? '' : 'slim');
    const draw = l => { const want = m.p.ids, s = (want && want.length ? want.map(id => l.filter(a => a.id === id)[0]).filter(Boolean) : l).slice(0, col * row), k = s.length || 1; let c = 1, best = 1e9; for (let i = min(col, k); i > 0; i--) { const y = Math.ceil(k / i), q = Math.abs(Math.log(m.w * y / i / m.h)) + (i * y - k) * .15; if (y <= row && q < best) { best = q; c = i; } } const y = Math.ceil(k / c); grid(m, c, y, .18); m.q.on('low', m.h / y < 2.1).on('dbl', s.some(a => K.em(a.name) * .33 > m.w / c - .18)); r.k.html(s.length ? s.map(a => btn('open:' + a.id, a.icon ? `<img src="${K.esc(a.icon)}" alt="">` : K.icon(a.ic || 'apps'), '').replace('</button>', `${name ? `<span class=nm>${K.esc(a.name)}</span>` : ''}</button>`)).join('') : '<div class=lb>没有读到应用</div>'); };
    const get = () => { if (icons) draw(icons); if (G) Mods.apps.list().then(draw).catch(() => { if (!icons) draw([]); }); else draw([['地图', 'nav'], ['音乐', 'song'], ['收音机', 'rev'], ['视频', 'play'], ['相册', 'pic'], ['设置', 'mode']].map((q, i) => ({id: 'demo' + i, name: q[0], ic: q[1]}))); }; get();
    return {back: get, do: {open(id) { if (G) G.open(id); else none(); }}};
  };
  Mods.apps.list = () => { const G = K.mega(); return icons && Date.now() - seen < 60000 || !G ? Promise.resolve(icons || []) : asking || (asking = G.apps().then(l => { asking = null; seen = Date.now(); return icons = l; }, e => { asking = null; throw e; })); };
  /* 方向盘加热：车机替人按一下，按没按成看它回的话 */
  Mods.heat = m => {
    const r = flip(m, 'heat', 'wheel', '方向盘加热'), say = t => { if (r.t) r.t.fit(t, flipW(m), .34, .24); }; let on = null, wait = 0;
    return {s(D) { on = D.steerHeat; if (wait && performance.now() < wait) return; wait = 0; r.b.on('on', on); say(on == null ? '不知道开没开' : on ? '开着' : '关着'); }, do: {heat() { const want = !on; wait = performance.now() + 6000; say('正在按'); K.call({act: 'steerHeat', on: want}).then(a => { const bad = a.error || a.ok === false && a.msg; if (bad) { wait = 0; Panel.say(bad); const G = K.mega(); if (/无障碍/.test(bad) && G && G.perm) G.perm('heat'); } }); }}};
  };
})();
