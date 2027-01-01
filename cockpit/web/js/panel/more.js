/* 面板上的模块，另一半：导航、歌、时钟、照片、摄像头，和鸣野的喊话、声浪、打开应用。
   除了 f s off，还可以带：do 里是点了按钮做什么；hold(按下没有) 是按住的；eyes 是要哪几路摄像头，said 是那一路怎么样了；mega 是鸣野那边变了。 */
'use strict';
(function () {
  const n = K.n, size = Mods.size, cls = Mods.cls, lim = Mods.lim, btn = (act, h, c) => '<button data-do="' + K.esc(act) + '"' + (c ? ' class="' + c + '"' : '') + '>' + h + '</button>';

  /* ---- 导航：下一个路口。没在导航时写车速和限速 */
  Mods.nav = m => {
    /* 矮的一排；宽的左边图右边字；窄一点的图和距离在上、别的在下；竖长的从上往下排 */
    const kind = m.h <= 3.9 ? 'small' : m.h - 3.9 >= m.w * .49 ? 'col' : m.w >= 11 ? 'big' : 'tall', big = kind !== 'small', side = kind === 'big' || !big, a = {small: Math.min(m.h * .86, m.w * .32), col: Math.min(m.w, m.h - 3.9), big: Math.min(m.h, m.w * .4), tall: Math.min(m.h - 2.6, m.w * .46)}[kind], tw = side ? m.w - a - .4 : m.w - .2;
    const f = {small: Math.min(m.h * .36, tw * .27), col: Math.min(1.5, tw * .25), big: Math.min(m.h * .4, tw * .27), tall: Math.min(a * .62, (m.w - a) * .28)}[kind], z = big ? lim(f / 2.15, .78, 1.5) : 1; cls(m, kind); size(m, f); m.e.style.setProperty('--z', z.toFixed(2));
    const box = '<div class=tu data-r=tu style="width:' + (kind === 'col' ? '100%' : a.toFixed(2) + 'rem') + ';height:' + a.toFixed(2) + 'rem;font-size:' + Math.min(1.1, a * .28).toFixed(2) + 'rem">';
    const r = K.fill(m.e, '<div class="go no" data-r=go>' + box + '</div><div class=tx><div class=ds><b class=nu data-r=d>--</b><i class=un data-r=du></i><span class=wd data-r=wd></span></div><div class=rd data-r=rd></div>'
      + (big ? '<div class=ex data-r=ex><div class="lns no" data-r=ln></div><div class="lt no" data-r=lt><i></i><b data-r=ls></b></div><div class="ey no" data-r=ey><span class=limit data-r=ev></span><span data-r=ed></span></div><div class="th no" data-r=th></div></div>' : '') + '<div class=en><span>到达 <b data-r=eta>--</b></span><span>还要 <b data-r=ti>--</b></span><span>剩余 <b data-r=le>--</b></span></div></div></div>'
      + '<div class=idle data-r=idle>' + box.replace(' data-r=tu', '') + K.road() + '</div><div class=tx><div class=ds><b class=nu data-r=v>--</b><i class=un>km/h</i><div class="limit no" data-r=il></div></div><div class=rd data-r=cu></div><div class="lb tip">' + '没有在导航' + ((side ? tw : m.w) > 7.8 ? '。高德开始导航后，这里显示下一个路口' : '') + '</div></div></div>');
    let icon = null, lanes = null; const R = (q, t) => q.fit(t, tw, big ? .84 * z : .5, big ? .46 : .34);
    return {f(D) {
      const N = D.nav, on = N.on; r.go.show(on); r.idle.show(!on); if (!on) { r.v.set(D.kmh).on('bad', D.over); r.il.show(D.limit).set(D.limit || ''); R(r.cu, N.cur || ''); return; }
      if (N.icon !== icon) { icon = N.icon; r.tu.html(K.SIGN[icon] ? '<div class=sgn>' + K.SIGN[icon] + '</div>' : K.turn(icon, big)); r.wd.set(K.TURN[icon] || '直行'); } const d = K.far(N.dist), word = r.wd.v || '', left = (kind === 'tall' ? m.w - a - .5 : tw - (K.em(d[0]) * 1.07 + K.em(d[1]) * .34) * f - .7) / (K.em(word) + .1); r.d.set(d[0]); r.du.set(d[1]); if (big) r.wd.css('font-size', Math.min(.6, left).toFixed(2) + 'rem').on('no', left < .34);
      const out = N.exit || N.round; R(r.rd, (N.road || '--') + (out && typeof out !== 'object' ? '  ' + (/\d$/.test(out) ? '出口 ' + out : out) : '')); r.le.mix(K.far(N.left).join(' ')); r.ti.mix(K.span(N.time)); r.eta.set(N.eta || '--'); if (!big) return;
      if (N.lanes !== lanes) { lanes = N.lanes; r.ln.show(lanes && lanes.length).html(lanes ? lanes.map(K.lane).join('') : ''); } const q = D.light; r.lt.show(q); if (q) { r.lt.on('red', q.c === 'red').on('green', q.c === 'green').on('yellow', q.c === 'yellow'); r.ls.set(q.s == null ? '' : q.s); }
      /* 电子眼和限速总要看得到：写不下先省掉“电子眼”三个字，再不行整行缩小 */
      const c = N.eye && N.eye.d > 0 ? N.eye : null, v = c ? c.v : D.limit, L = (lanes ? lanes.length * .92 + .5 : 0) + (q ? 2.1 : 0), far = c ? K.far(c.d).join(' ') : '', w = s => L + (c || v ? 1.1 + K.em(s) * .46 : 0), t = w('电子眼 ' + far) * z > tw ? far : far && '电子眼 ' + far; r.ey.show(c || v); if (c || v) { r.ev.show(v > 0).set(v || ''); r.ed.set(t); } r.ex.css('zoom', Math.min(z, tw / (w(t) + .1)).toFixed(2));
      const n2 = !q && !(lanes && lanes.length) ? N.then : null; r.th.show(n2); if (n2) r.th.html('<span class=lb>然后</span>' + K.turn(n2.i) + '<span>' + K.far(n2.d).join(' ') + '</span>');
    }};
  };

  /* ---- 剩余里程，照着高速路牌的样子。没在导航时写还能跑多远 */
  Mods.road = m => {
    const flat = m.h < 2.3, big = !flat && m.w > 6 && m.h > 3, f = big ? Math.min(m.h * .34, m.w * .17) : flat ? Math.min(m.h * .5, m.w * (m.w > 5.8 ? .13 : .2)) : Math.min(m.h * .34, m.w * .2); cls(m, big ? 'big' : flat ? 'flat' : 'small', flat && m.w <= 5.8 ? 'bare' : ''); size(m, f); m.e.style.setProperty('--li', (flat ? Math.min(.66, m.h * .44) : Math.min(big ? .86 : .6, (m.h - f - .5) / (big ? 3 : 2))).toFixed(3) + 'rem');
    const r = K.fill(m.e, '<div class=sg><div class=a><div class=lb data-r=n1>剩余</div><div class=vl><b class=nu data-r=v1>--</b><i class=un data-r=u1>公里</i></div></div><div class=b>' + [2, 3].map(i => '<div class=li><span class=lb data-r=n' + i + '></span><b data-r=v' + i + '>--</b></div>').join('') + (big ? '<div class="li sa" data-r=sa><span class=lb data-r=n4></span><b data-r=v4></b></div>' : '') + '</div></div>');
    return {s(D) {
      const N = D.nav, on = N.left != null, p = on ? N.sapa : null, a = K.far(N.left); r.n1.set(on ? '离目的地' : '还能跑'); r.v1.set(on ? a[0] : D.ev == null || D.dte == null ? '--' : n(D.range)); r.u1.set(on ? a[1] : '公里'); r.n2.set(on ? '到达' : '用油'); r.v2.mix(on ? N.eta || '--' : n(D.dte) + ' 公里'); r.n3.set(on ? '还要' : '用电'); r.v3.mix(on ? K.span(N.time) : n(D.ev) + ' 公里');
      if (r.sa) { r.sa.show(p && p.d > 0); if (p && p.d > 0) { r.n4.set(p.n || '服务区'); r.v4.mix(K.far(p.d).join(' ')); } }
    }};
  };

  /* ---- 歌。封面 live.js 已经取好了；歌词跟着进度走 */
  const keys = () => '<div class=ct>' + btn('music:prev', K.icon('prev')) + btn('music:play', K.icon('play', 'i1') + K.icon('pause', 'i2'), 'pp') + btn('music:next', K.icon('next')) + '</div>', music = {music: a => K.call({act: 'music', do: a}).then(r => { if (r.error) Panel.say(r.error); })};
  /* 没给读通知的权限，就不知道在放什么 */
  const asks = (r, D) => { if (asks.at && Date.now() - asks.at < 60000) return; asks.at = Date.now(); K.call({act: 'state'}).then(s => { const q = (s.sources || []).filter(x => /读取通知/.test(x.state || ''))[0]; asks.no = !!q; }); };
  Mods.song = m => {
    const tall = m.h > 4.4 && m.h > m.w * .85, sq = !tall && m.h > 3.7 && m.w < 8, wide = !tall && !sq && m.w > 5.4, low = m.h < 2.7, ly = tall ? m.h - 4.6 >= 2.2 : sq || wide && m.h > 4.2, cv = tall ? Math.min(m.w, m.h * .49, m.h - (ly ? 4.6 : 3.3)) : sq ? Math.min(1.9, m.h - 2.9) : Math.min(m.h, m.w * .42); cls(m, tall ? 'tall' : sq ? 'sq' : wide ? 'wide' : 'small', low ? 'low' : ''); size(m, .5); m.e.style.setProperty('--cv', cv.toFixed(2) + 'rem');
    const lw = tall || sq ? m.w - .7 : m.w - cv - .7, lf = lim(lw / 10.6, .34, .46), r = K.fill(m.e, '<div class=cv data-r=cv><div class=nocv data-r=nc></div></div><div class=tx><div class=ti data-r=ti>--</div><div class=ar data-r=ar></div>' + (ly ? '<div class=ly data-r=ly style="--lf:' + lf.toFixed(2) + 'rem"><div class=l1 data-r=l1></div><div class=l2 data-r=l2></div></div>' : '') + (low ? '' : '<div class=pg>' + K.bar('pg') + '<span data-r=t0></span><span data-r=t1></span></div>') + keys() + btn('perm:song', '允许读歌名', 'ask no') + '</div>'), ask = new K.Ref(m.e.querySelector('.ask')); let pic = null, img = null;
    return {do: Object.assign({perm: () => { const g = K.mega(); if (g) g.perm('song'); }}, music), f(D) { const M = D.music; if (r.pg) { r.pg.bar(M.dur ? M.pos / M.dur : 0); r.t0.set(M.pos == null ? '' : K.ms(M.pos)); r.t1.set(M.dur == null ? '' : K.ms(M.dur)); } if (ly) { const L = D.lyric, t = L ? L.now || '♪' : ''; if (t !== r.l1.v) r.ly.on('two', K.em(t) * lf > lw); r.l1.set(t); r.l2.set(L ? L.next : ''); } }, s(D) {
      const M = D.music, p = M.pic && M.pic.el ? M.pic : null; r.ti.fit(D.title || '没有在放歌', sq ? m.w - cv - 1 : tall ? m.w - .7 : m.w - cv - .7, low || !tall && !sq && !wide ? .46 : sq ? .52 : .6, .38); r.nc.html(p ? '' : Skins.cover(m.style, D.title || '')); r.ar.set(D.artist || ''); m.q.on('playing', M.play).on('none', !D.title); if (!D.title && D.live) asks(r, D); ask.show(!D.title && asks.no);
      if (p !== pic) { pic = p; if (img) img.remove(); img = null; if (p) { img = new Image(); img.src = p.el.src; r.cv.e.appendChild(img); } }
    }};
  };
  Mods.lyric = m => {
    const k = lim(Math.floor((m.h - .5) / .95) | 1, 1, 5), mid = k >> 1, f = Math.min(.78, (m.h - .4) / (k + .9), m.w * .09), by = m.h - f * (k * 1.05 + .4) > .84; size(m, f); const r = K.fill(m.e, '<div class="lys k' + k + '">' + Array.from({length: k}, (_, i) => '<div class="l' + (i === mid ? ' me' : Math.abs(i - mid) > 1 ? ' far' : '') + '" data-r=l' + i + '></div>').join('') + '</div>' + (by ? '<div class=by data-r=by></div>' : '')), box = new K.Ref(m.e.querySelector('.lys')), me = r['l' + mid];
    return {f(D) { const L = D.lyric, all = L && L.all, now = L ? L.now || '♪' : ''; if (now !== me.v) box.on('two', K.em(now) * f > m.w); for (let i = 0; i < k; i++) r['l' + i].set(!D.title ? i === mid ? '没有在放歌' : '' : !L ? i === mid ? D.title : i === mid + 1 ? '这首没有歌词' : '' : i === mid ? now : all ? all[L.i + i - mid] || '' : ''); if (by) r.by.set(D.title && L ? D.title + (D.artist ? '  ' + D.artist : '') : ''); }};
  };

  /* ---- 时钟 */
  Mods.clock = m => {
    const big = m.h > 3.4 && m.w > 7, tall = !big && m.h > 3.2; cls(m, big ? 'big' : tall ? 'tall' : 'small'); size(m, big ? m.style === 'sand' ? Math.min((m.h - 1) * .98, m.w / 2.95) : Math.min(m.h * .86, (m.w - 3.9) / {stone: 2.28, draft: 2.32, paper: 2.45}[m.style]) : Math.min(m.h * (tall ? .42 : .6), m.w * .36)); const r = K.fill(m.e, '<div class=tm><b class=nu><span data-r=h>--</span><span class=co>:</span><span data-r=m>--</span></b></div><div class=dt data-r=dt><span data-r=d></span><span data-r=w></span><span data-r=o></span></div>' + (big ? '<div class=day><i data-r=day></i></div>' : ''));
    if (big && m.style === 'sand') r.dt.css('font-size', Math.min(.6, m.w / 13.5).toFixed(2) + 'rem');
    return {s(D) { if (!D.clock) return; const t = D.clock.split(':'); r.h.set(+t[0] < 10 && m.style === 'paper' ? +t[0] : t[0]); r.m.set(t[1]); const w = '日一二三四五六'[new Date(Date.now() + (Live.skew || 0)).getDay()], o = D.out == null ? '' : '车外 ' + Math.round(D.out) + '°', line = !big && !tall, all = K.em(D.date + w + o) + 3.4; r.d.set(D.date); r.w.set((line && all * .38 > m.w ? '周' : '星期') + w); r.o.set(line && all * .3 > m.w ? '' : o); if (line) r.dt.css('font-size', lim(m.w / (r.o.v ? all - 1 : K.em(D.date) + 2.6), .3, .38).toFixed(2) + 'rem'); if (r.day) r.day.along((+t[0] * 60 + +t[1]) / 1440); }};
  };

  /* ---- 照片：只放图片，不放视频。下一张读好了才换，旧的马上放掉 */
  let album = null; const photos = () => album && Date.now() - album.at < 60000 ? Promise.resolve(album.l) : K.call({act: 'photos'}).then(r => { const l = (r.list || []).filter(q => q.kind !== 'vid').map(q => q.url || '/media/' + encodeURIComponent(q.name) + '?v=' + (r.ver || 0)); album = {at: Date.now(), l}; return l; });
  Mods.photo = m => {
    const hw = Math.round(Math.min(m.w * .84, (m.h - .9) * 2 / .88) * 100) / 100, r = K.fill(m.e, '<div class=ph data-r=ph></div><div class=nop data-r=no>' + Skins.plinth(m.style, m.w / m.h) + '<div class=car style="background-image:url(art/panel/' + m.set + '-hero.webp);width:' + hw + 'rem;height:' + hw / 2 + 'rem"></div><span>' + (m.w > 7.3 ? '在「设置」的轮播里加照片，这里就换着放' : m.w > 3.6 ? '在「设置」里加照片' : '') + '</span></div>'), gap = (m.p.every || 20) * 1000; let l = null, i = -1, at = 0, now = null, busy = false, dead = false;
    photos().then(x => { l = x; r.no.show(!x.length); });
    return {s() {
      if (!l || !l.length || busy || now && (l.length < 2 || performance.now() - at < gap)) return; busy = true; i = (i + 1) % l.length; const e = new Image();
      e.onload = () => { busy = false; if (dead) return; at = performance.now(); const old = now; now = e; r.ph.e.appendChild(e); e.offsetWidth; e.className = 'on'; if (old) setTimeout(() => old.remove(), 700); }; e.onerror = () => { busy = false; l.splice(i--, 1); r.no.show(!l.length); }; e.src = l[i];
    }, off() { dead = true; r.ph.e.textContent = ''; }, do: {next: () => { at = -1e9; }}, tap: 'next'};
  };

  /* ---- 摄像头。画面由车机垫在网页下面，有画面了那一格就挖空 */
  const SEAT = {front: '前', rear: '后', left: '左', right: '右'};
  Mods.cam = m => {
    const see = m.p.see || 'front', l = see === 'four' ? ['front', 'rear', 'left', 'right'] : [see], row = l.length > 1 && m.w > m.h * 2.2, can = !!(window.Bridge && Bridge.eyes); cls(m, l.length > 1 ? row ? 'row' : 'quad' : 'solo', Math.min(m.h / (l.length > 1 && !row ? 2 : 1), m.w / (row ? 4 : l.length > 1 ? 2 : 1)) < 1.9 ? 'tiny' : '');
    const r = K.fill(m.e, l.map((s, i) => '<div class="eye wait" data-r=e' + i + ' data-i=' + i + '><div class=pl>' + K.icon('eye') + '<span data-r=t' + i + '>' + (can ? '正在打开' : l.length > 1 ? '' : '在车机上才有画面') + '</span></div><span class=tag>' + SEAT[s] + '</span></div>').join(''));
    return {eyes: l.map((seat, i) => ({seat, e: r['e' + i].e})), said(i, t) { r['e' + i].on('wait', t); r['t' + i].set(t); }, live: i => !r['e' + i].c.wait && r['e' + i].c.wait != null};
  };

  /* ---- 鸣野的功能。没有鸣野（在电脑上单独打开）就摆几个样子 */
  const DEMO = ['谢谢', '您先过', '请让一下', '不好意思', '关远光灯', '车灯没开', '麻烦挪车', '倒车'].map((name, i) => ({ref: 'demo' + i, name, text: ''})), none = () => Panel.say('要在车机上用'); let words = null;
  const grid = (m, c, r, pad) => { const s = m.e.style; s.setProperty('--n', c); s.setProperty('--m', r); s.setProperty('--w', (m.w / c - pad).toFixed(2) + 'rem'); };
  Mods.say = m => {
    const col = lim(Math.floor((m.w + .1) / 2.7), 1, 6), row = Math.max(1, Math.floor((m.h + .1) / 1.45)), r = K.fill(m.e, '<div class=keys data-r=k></div>'), G = K.mega(); let l = [], e = [];
    const draw = x => { l = x.slice(0, col * row); const c = Math.min(col, Math.ceil(l.length / row) || 1), last = l.length % c; grid(m, c, Math.ceil(l.length / c), .5); const rh = m.h / Math.ceil(l.length / c); size(m, Math.min(.56, m.w / c * .17, rh * (rh < 1.2 ? .46 : .36))); r.k.html(l.map(q => btn('say:' + q.ref, '<span class=nm>' + K.esc(q.name) + '</span>' + K.icon('stop'))).join('') || '<div class=lb>还没有常用的话</div>'); e = [].map.call(r.k.e.querySelectorAll('button'), b => new K.Ref(b)); if (last && e.length) e[e.length - 1].e.style.gridColumn = 'span ' + (c - last + 1); news(); }, news = () => { const t = G && G.now(); e.forEach((b, i) => { const me = t && t.busy === 'play' && (t.ref === l[i].ref || t.name === l[i].name); b.on('air', me && t.outside).on('on', me && !t.outside); }); };
    if (words) draw(words); if (G) G.phrases().then(x => { words = x; draw(x); }).catch(() => {}); else draw(DEMO);
    return {mega: news, do: {say(ref) { if (!G) return none(); const t = G.now(); if (t.busy === 'play' && e.some((b, i) => l[i].ref === ref && (b.c.air || b.c.on))) G.stop(); else G.say(ref); }}};
  };
  Mods.talk = m => {
    size(m, m.h < 1.5 ? Math.min(.5, m.h * .5, (m.w - .5) / 5.9) : Math.min(.62, m.h * .26, m.w * .14)); cls(m, m.h < 1.5 ? 'slim' : ''); const r = K.fill(m.e, '<button class=ptt data-hold data-r=b>' + K.icon('mic') + '<span data-r=t>按住喊话</span></button>'), G = K.mega(); const news = () => { const t = G && G.now(), on = t && t.busy === 'talk'; r.b.on('air', on && t.outside).on('on', on && !t.outside); r.t.set(on ? t.name || '正在喊话' : '按住喊话'); };
    news(); return {mega: news, hold(on) { if (!G) { if (on) none(); return; } G.hold(on); r.b.on('down', on); }};
  };
  /* 开关：宽的右边带拨钮，窄的图标在上字在下 */
  const flip = (m, act, ic, name) => { const slim = m.h < 1.5, kn = m.w > 4.7, n = K.em(name); cls(m, slim ? 'slim' : kn ? '' : 'v'); size(m, slim ? Math.min(.5, m.h * .5, (m.w - (kn ? 2.3 : 1)) / (n + 1.3)) : kn ? Math.min(.56, m.h * .26, (m.w - 2.3) / (n + 1.2)) : Math.min(.56, m.h * .2, (m.w - .5) / n)); return K.fill(m.e, '<button class=sw data-do=' + act + ' data-r=b>' + K.icon(ic) + '<span class=tx><span class=nm>' + name + '</span>' + (slim ? '' : '<span class=lb data-r=t></span>') + '</span>' + (kn ? '<i class=kn></i>' : '') + '</button>'); };
  Mods.rev = m => {
    const r = flip(m, 'rev', 'sound', '声浪'), G = K.mega(); const news = () => { const q = G && G.revNow(), on = q && q.on, air = on && q.where !== 'in'; r.b.on('air', air).on('on', on && !air); if (r.t) r.t.set(on ? (q.name || '开着') + (air && m.w > 6 ? '，车外在响' : '') : '关着'); };
    news(); return {mega: news, do: {rev() { if (!G) return none(); G.rev(!G.revNow().on); }}};
  };
  let icons = null;
  Mods.apps = m => {
    const col = lim(Math.floor((m.w + .1) / 1.5), 1, 8), row = Math.max(1, Math.floor((m.h + .1) / 1.75)), name = m.h > 1.6, r = K.fill(m.e, '<div class=keys data-r=k></div>'), G = K.mega(); grid(m, col, row, .22); size(m, .34); cls(m, name ? '' : 'slim');
    const draw = l => { const want = m.p.ids, s = (want && want.length ? want.map(id => l.filter(a => a.id === id)[0]).filter(Boolean) : l).slice(0, col * row); r.k.html(s.length ? s.map(a => btn('open:' + a.id, a.icon ? '<img src="' + K.esc(a.icon) + '" alt="">' : K.icon('apps'), '').replace('</button>', (name ? '<span class=nm>' + K.esc(a.name) + '</span>' : '') + '</button>')).join('') : '<div class=lb>没有读到应用</div>'); };
    const get = () => { if (icons) draw(icons); else if (G) G.apps().then(l => { icons = l; draw(l); }).catch(() => draw([])); else draw(['地图', '音乐', '收音机', '电话', '视频', '设置'].map((t, i) => ({id: 'demo' + i, name: t}))); }; get();
    return {do: {open(id) { if (G) G.open(id); else none(); }}};
  };
  Mods.apps.list = () => { const G = K.mega(); return icons ? Promise.resolve(icons) : G ? G.apps().then(l => icons = l) : Promise.resolve([]); };
  /* 方向盘加热：车机替人按一下，按没按成看它回的话 */
  Mods.heat = m => {
    const r = flip(m, 'heat', 'wheel', '方向盘加热'), say = t => { if (r.t) r.t.set(t); }; let on = null, wait = 0;
    return {s(D) { on = D.steerHeat; if (wait && performance.now() < wait) return; wait = 0; r.b.on('on', on); say(on == null ? '不知道开没开' : on ? '开着' : '关着'); }, do: {heat() { const want = !on; wait = performance.now() + 6000; say('正在按'); K.call({act: 'steerHeat', on: want}).then(a => { const bad = a.error || a.ok === false && a.msg; if (bad) { wait = 0; Panel.say(bad); const G = K.mega(); if (/无障碍/.test(bad) && G && G.perm) G.perm('heat'); } }); }}};
  };
})();
