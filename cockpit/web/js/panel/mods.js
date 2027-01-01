/* 面板上的模块，和车有关的这一半；歌、导航、摄像头、喊话那些在 more.js。
   Mods[种类](m) 把自己画进 m.e，返回 {f, s, off}：f 每次来数都叫，s 半秒一次，off 收摊。m 里有 w h（rem）、c r（几格）、p（用户改过的选项）、set（车图用哪一套）。
   一种模块有大小几种画法，看地方多大自己挑；四套风格的差别写在 panel.css，这里只在画法真的不同时才分。 */
'use strict';
const Mods = (function () {
  const me = {}, n = K.n, one = K.one, size = me.size = (m, v) => { m.e.style.fontSize = Math.round(v * 100) / 100 + 'rem'; }, cls = me.cls = (m, ...l) => l.forEach(c => c && m.e.classList.add(c)), lim = me.lim = (v, a, b) => Math.max(a, Math.min(b, v));
  const level = (r, lv) => r.on('bad', lv === 'bad').on('warn', lv === 'warn').on('cold', lv === 'cold');
  const pic = (m, v, c) => '<div class="car ' + (c || '') + '" style="background-image:url(art/panel/' + m.set + '-' + v + '.webp)"';

  /* ---- 车速 */
  me.speed = m => {
    const big = m.w > 4.6 && m.h > 2.5; const slim = !big && m.w < 3.6; size(m, big ? Math.min(m.h < 3 ? m.h - 1.2 : m.h * .56, m.w * .36) : slim ? Math.min((m.h - .5) * .9, m.w * .46) : Math.min(m.h * .7, m.w * .4)); cls(m, big ? 'big' : 'small', slim ? 'slim' : '');
    const r = K.fill(m.e, '<div class=sp><b class=nu data-r=v>--</b><i class=un>km/h</i></div>' + (big ? '<div class=gears>' + 'PRND'.split('').map(g => '<b data-r=' + g + '>' + g + '</b>').join('') + '</div><div class="ruler s160"><i data-r=at></i><u data-r=lm class=no></u></div>' : '<b class=gear data-r=g>--</b>') + '<div class="limit no" data-r=lim></div>');
    return {f(D) {
      r.v.set(D.kmh).on('bad', D.over); r.lim.show(D.limit).set(D.limit || ''); if (!big) { r.g.set(D.gear ? D.gear + (D.gearN || '') : '--'); return; }
      for (const g of 'PRND') r[g].on('on', D.gear === g); r.D.set('D' + (D.gear === 'D' && D.gearN || '')); r.at.along((D.spdF || 0) / 160).show(D.spd != null); r.lm.show(D.limit).along((D.limit || 0) / 160);
    }};
  };

  /* ---- 动力：小的只有一个数一根条，大的画出电往哪走 */
  me.power = m => {
    const big = m.w > 6 && m.h > 2.5; cls(m, big ? 'big' : 'small'); size(m, big ? Math.min(1.25, m.h * .3, m.w * .13) : Math.min(m.h * .42, m.w * .3));
    const bip = '<div class=bip><u><i data-r=ne></i></u><u><i data-r=po></i></u></div>';
    const r = K.fill(m.e, big ? '<div class=flow><div class=nd data-r=nb>' + K.icon('bolt') + one('电池', 'kw', 'kW') + '</div><div class=wire data-r=wb><i></i></div><div class="nd hub">' + K.icon('wheel') + one('能量输出', 'ot', '%') + '</div><div class="wire back" data-r=we><i></i></div><div class=nd data-r=ne2>' + K.icon('rev') + one('发动机', 'rp', 'rpm') + '</div></div>' + bip : '<div class=lb data-r=name>动力</div><div class=vl><b class=nu data-r=v>--</b><i class=un data-r=u>kW</i></div>' + bip);
    return {f(D) {
      const M = big ? D.el : D.pw, k = big ? (D.el.on ? D.el.k : 0) : M.on ? M.k : 0; r.po.bar(k > 0 ? k : 0); r.ne.mv('translateX(' + Math.round(100 - Math.max(0, -k) * 100) + '%)');
      if (!big) { r.name.set(M.name || '动力'); r.v.set(M.text); r.u.set(M.u); return; }
      r.kw.set(D.el.text); r.ot.set(D.ot.text); r.rp.set(D.rp.text); const w = D.live ? Live.get('flow') : null; r.wb.on('on', w === 'ev').on('rev', w === 'back'); r.we.on('on', w === 'engine'); r.nb.on('act', w === 'ev').on('good', w === 'back' || w === 'charge'); r.ne2.on('act', w === 'engine' || w === 'idle');
    }};
  };

  /* ---- 电量油量：高的画成两桶，整桶就是刻度 */
  me.energy = m => {
    const tall = m.h > 3.6 && m.h > m.w * .8, mini = !tall && m.w < 4.6; cls(m, tall ? 'tall' : mini ? 'mini' : 'flat', tall && m.w < 3.6 ? 'slim' : ''); size(m, tall ? Math.min(m.w * .27, m.h * .2, 1.6) : Math.min(m.h * .3, m.w * .22, 1.3));
    const t = (c, a, b, ic, name) => '<div class="tank ' + c + '" data-r=' + c + '><div class=lv><i data-r=' + a + 'L></i></div><div class=tx>' + K.icon(ic) + '<div class=vl><b class=nu data-r=' + a + '>--</b><i class=un>%</i></div><div class=sub><span class=lb>' + name + '</span><span><b data-r=' + b + '>--</b> 公里</span></div></div></div>';
    const q = (c, a, b, ic, name) => '<div class="rw ' + c + '" data-r=' + c + '>' + K.icon(ic) + '<span class=lb>' + name + '</span><div class=vl><b class=nu data-r=' + a + '>--</b><i class=un>%</i></div>' + (mini ? '' : K.bar(a + 'B')) + (m.w > 3.4 ? '<span class=far><b data-r=' + b + '>--</b> 公里</span>' : '') + '</div>';
    const r = K.fill(m.e, tall ? (m.h > 4.6 ? '<div class=sum><span class=lb>一共能跑</span><div class=vl><b class=nu data-r=all>--</b><i class=un>公里</i></div></div>' : '') + '<div class=tanks>' + t('el', 'soc', 'ev', 'bolt', '电') + t('fu', 'fuel', 'dte', 'fuel', '油') + '</div>' : q('el', 'soc', 'ev', 'bolt', '电量') + q('fu', 'fuel', 'dte', 'fuel', '油量'));
    return {s(D) {
      for (const k of ['soc', 'fuel']) { const v = D[k]; r[k].set(n(v)).on('full', v > 99.4); if (r[k + 'L']) r[k + 'L'].up((v || 0) / 100); if (r[k + 'B']) r[k + 'B'].bar((v || 0) / 100); r[k === 'soc' ? 'el' : 'fu'].on('warn', v != null && v <= 15); } if (r.ev) { r.ev.set(n(D.ev)); r.dte.set(n(D.dte)); } if (r.all) r.all.set(D.ev == null || D.dte == null ? '--' : n(D.range));
    }};
  };

  /* ---- 本次行程：地方有多大就写几项，排在前面的先写 */
  me.trip = m => {
    const col = lim(Math.floor((m.w - .3) / 2.7), 1, 4), row = lim(Math.floor((m.h - .2) / 1.4), 1, 4), l = [['本次', 'km', '公里'], ['用时', 't', ''], ['平均', 'v', 'km/h'], ['百公里油耗', 'f', 'L'], ['百公里电耗', 'e', 'kWh'], ['长期油耗', 'fa', 'L'], ['总里程', 'odo', ''], ['长期平均', 'va', 'km/h']].slice(0, col * row), r = K.fill(m.e, '<div class=cells>' + l.map(q => one(q[0], q[1], q[2])).join('') + '</div>');
    m.e.style.setProperty('--n', Math.ceil(l.length / Math.min(row, Math.ceil(l.length / col)))); size(m, Math.min(1.15, (m.h - .3) / row * .46, (m.w - .3) / col * .27));
    const put = (k, v) => { if (r[k]) r[k].set(v); }; return {s(D) { put('km', n(D.trip, D.trip < 1000 ? 1 : 0)); put('t', D.tripT == null ? '--' : K.ms(Math.floor(D.tripT / 60))); put('v', n(D.tripV)); put('f', n(D.tripFuel, 1)); put('e', D.us.kind === 'drive' && D.us.per || '--'); put('fa', n(D.fuelAvg, 1)); put('odo', n(D.odo)); put('va', n(D.speedAvg)); }};
  };

  /* ---- 这一路的曲线：远处是海拔，中间是车速，近处是能耗，像一片山 */
  me.curve = m => {
    const big = m.h > 4 && m.w > 8, f = big ? Math.min(m.h * .3, m.w * .15, 2) : Math.min(m.h * .3, m.w * .16, 1.2); cls(m, big ? 'big' : 'small'); size(m, f); const W = Math.round(m.w * 100), H = Math.round(m.h * 100), bars = m.style === 'stone', num = m.style === 'sand' ? 46 : bars ? 60 : 90, sink = m.style === 'sand' ? .55 : 1.1, room = H - f * 100 - (big ? 50 : 30), h2 = Math.round(room * .3), y1 = Math.round(H - h2 * sink), h1 = Math.round(room - h2 * sink); let seq = -1, at = -1e9, kind = '';
    const r = K.fill(m.e, '<svg class=ch viewBox="0 0 ' + W + ' ' + H + '" preserveAspectRatio="none"><path class=c-alt data-r=alt d=""/><g transform="translate(0,' + Math.round(y1 - h1) + ')"><path class=c-spd data-r=spd d=""/><path class=c-top data-r=top d=""/></g><path class=c-base d="M0,' + y1 + 'H' + W + (m.style === 'sand' ? 'V' + H + 'H0z' : '') + '"/><g transform="translate(0,' + Math.round(H - h2) + ')"><path class=c-use data-r=use d=""/><path class=c-utop data-r=utop d=""/></g></svg>'
      + '<div class=over><div class=vl><b class=nu data-r=v>--</b><i class=un>km/h</i></div><div class=key><span class=k-spd data-r=ms>车速</span><span class=k-use data-r=ku>油耗</span><span class=k-alt data-r=ka>海拔</span><span class=k-t data-r=t></span></div></div>');
    /* 两秒最多画一次，没有新的一格就不画 */
    function draw(D) {
      const L = Hist.way, s = L.take('spd', num, 24), a = L.take('alt', num, 24), oil = L.a.use.some(v => v > 0), e = L.take(oil ? 'use' : 'kw', num, 24), top = Math.max(60, ...s), lo = Math.min(...a.filter(v => v != null)), hi = Math.max(...a.filter(v => v != null)), et = Math.max(oil ? 8 : 20, ...e), ks = s.map(v => v == null ? null : v / top), ke = e.map(v => v == null ? null : Math.max(0, v) / et), ka = a.map(v => v == null ? null : hi - lo < 15 ? .3 : .15 + (v - lo) / (hi - lo) * .85); let now = s.length; while (now >= 0 && s[now] == null) now--;
      r.spd.attr('d', bars ? Hist.bars(ks, W, h1, .22) : Hist.wave(ks, W, h1, true)); r.top.attr('d', bars ? Hist.bars(ks.map((v, i) => i === now ? v : null), W, h1, .22) : Hist.wave(ks, W, h1)); r.use.attr('d', bars ? Hist.bars(ke, W, h2, .22) : Hist.wave(ke, W, h2, true)); r.utop.attr('d', bars ? '' : Hist.wave(ke, W, h2)); r.alt.attr('d', Hist.wave(ka, W, y1, true));
      kind = oil ? '油耗' : '电功率'; const m2 = s.filter(v => v != null), last = a.filter(v => v != null).pop(); r.ms.set(m2.length ? '车速，最高 ' + Math.round(Math.max(...m2)) : '车速'); r.ku.set(kind + ' ' + (oil ? n(D.fuelIdle ? null : D.fuelNow, 1) + ' L/100km' : D.el.text + ' kW')); r.ka.set(last == null ? '海拔 --' : '海拔 ' + Math.round(last) + ' 米'); r.t.set(L.n ? '最近 ' + K.span(L.secs) : '开起来就有曲线'); m.q.on('none', !L.n);
    }
    return {f(D) { r.v.set(D.kmh); }, s(D) { const t = performance.now(); if (Hist.way.seq !== seq && t - at > 2000) { seq = Hist.way.seq; at = t; draw(D); } }};
  };

  /* ---- 水温、变速箱油温。高低怎么算在 live.js，这里照着变色 */
  me.temp = m => {
    const tall = m.h > 3.5 && m.h > m.w * .75, thin = !tall && m.w < 3.6; cls(m, tall ? 'tall' : thin ? 'thin' : 'flat', tall && m.w < 4.2 ? 'slim' : ''); size(m, tall ? Math.min(m.w * .24, 1.3) : thin ? m.h * .3 : Math.min(m.h * .44, m.w * .2, 1.5));
    const q = i => '<div class=tp data-r=q' + i + '><div class=hd><span class=lb>' + (i ? '变速箱' : '水温') + '</span><span class=say data-r=s' + i + '></span></div><div class=vl><b class=nu data-r=t' + i + '>--</b></div>' + (tall ? '<div class=lv><i data-r=k' + i + '></i></div>' : thin ? '' : '<div class="bar th"><i data-r=k' + i + '></i></div>') + '</div>', r = K.fill(m.e, q(0) + q(1)), WORD = {bad: '过热', warn: '偏高', cold: '还没热', '': ''};
    return {s(D) { D.temps.forEach((v, i) => { r['t' + i].set(v.t); level(r['q' + i], v.lv); r['s' + i].set(v.v == null ? '' : WORD[v.lv] || '正常'); const k = r['k' + i]; if (k) tall ? k.up(v.k) : k.bar(v.k); }); m.q.on('bad', D.temps.some(v => v.lv === 'bad')); }};
  };

  /* ---- 从上面看的车。开着的门换上另一张图，原来那一块挖掉 */
  const PART = {doorFL: [-78, 203, 142, 142], doorFR: [236, 203, 142, 142], doorRL: [-74, 338, 139, 130], doorRR: [235, 338, 139, 130], hood: [52, 42, 196, 156], tail: [70, 568, 207, 177]};
  const top = (m, h, side) => '<div class="top' + (side ? ' side' : '') + '" style="width:' + (h * 300 / 640).toFixed(3) + 'rem;height:' + h.toFixed(3) + 'rem">' + pic(m, 'top', 'base') + ' data-r=base></div>' + Object.keys(PART).map(k => { const q = PART[k]; return pic(m, k, 'pt no') + ' data-r=' + k + ' data-at="' + k + '"></div>'; }).join('') + '<i class="bm no" data-r=beam></i><i class="bl l f no" data-r=b0></i><i class="bl r f no" data-r=b1></i><i class="bl l k no" data-r=b2></i><i class="bl r k no" data-r=b3></i></div>';
  function topInit(m) { for (const e of m.e.querySelectorAll('.pt')) { const q = PART[e.dataset.at]; e.style.cssText += ';left:' + q[0] / 3 + '%;top:' + q[1] / 6.4 + '%;width:' + q[2] / 3 + '%;height:' + q[3] / 6.4 + '%'; } }
  function topSet(r, D, lamps) {
    let hole = '', any = false; for (const k in PART) { const yes = !!D.doors[k]; r[k].show(yes); if (yes) { const q = PART[k], a = (q[0] / 3).toFixed(1) + '%', b = (q[1] / 6.4).toFixed(1) + '%', c = ((q[0] + q[2]) / 3).toFixed(1) + '%', d = ((q[1] + q[3]) / 6.4).toFixed(1) + '%'; any = true; hole += ',0 0,' + [a + ' ' + b, c + ' ' + b, c + ' ' + d, a + ' ' + d, a + ' ' + b].join() + ',0 0'; } }
    r.base.css('clip-path', any ? 'polygon(evenodd,0 0,100% 0,100% 100%,0 100%' + hole + ')' : 'none'); if (!lamps) return;
    r.beam.show(D.live && (D.lamp.low > .5 || D.lamp.high > .5)).on('hi', D.lamp.high > .5); const a = D.turnL && D.blink > 0, b = D.turnR && D.blink > 0; r.b0.show(a); r.b2.show(a); r.b1.show(b); r.b3.show(b);
  }

  /* ---- 胎压 */
  me.tyre = m => {
    const car = m.h > 3.4 && m.w > 3.8, W = ['左前', '右前', '左后', '右后']; const slim = !car && m.w < 3.4; cls(m, car ? 'big' : 'small', car && m.h < 4.5 ? 'low' : '', slim ? 'slim' : '', slim && m.h < 2.2 ? 'few' : ''); size(m, car ? Math.min(m.h * (m.h < 4.5 ? .17 : .2), (m.w - Math.min((m.h - .5) * .47, m.w * .46)) * .3, 1.2) : Math.min(m.h * (slim ? .24 : .32), m.w * (slim ? .24 : .19)));
    const h = Math.min(m.h - .5, m.w * .46 / .47), r = K.fill(m.e, (car ? top(m, h) : '') + W.map((w, i) => '<div class="ty t' + i + '" data-r=q' + i + '>' + (car ? '<div class=lb>' + w + '</div>' : '') + '<b class=nu data-r=p' + i + '>--</b><span class=tt data-r=t' + i + '>--</span></div>').join('') + (car && m.h > 5.8 ? '<div class="lb unit">bar</div>' : '')); if (car) topInit(m);
    return {s(D) { D.tyre.forEach((y, i) => { r['p' + i].set(y.p == null ? '--' : y.p.toFixed(1)); r['t' + i].set(y.t == null ? '--' : Math.round(y.t) + '°'); r['q' + i].on('bad', y.bad).on('warn', !y.bad && y.hot); }); if (car) topSet(r, D); }};
  };

  /* ---- 车门车窗车灯 */
  me.body = m => {
    /* 没地方画车就只写字；竖长的里面，车横着大就横着放 */
    const bare = m.w < 5 && m.h < 3.1, wide = !bare && m.w > m.h * 1.25, n = bare ? Math.max(2, Math.min(4, Math.floor(m.h / .66))) : wide ? m.h < 2.6 ? 2 : m.h > 2.9 ? 4 : 3 : m.h > 5 ? 4 : 3, rest = m.h - n * .66 - .5, side = wide || !bare && Math.min(rest / .56, m.w * .94) > Math.min(rest, m.w * 1.5), h = wide ? Math.min(m.w * .52, (m.h - .3) / .62) : side ? Math.min(m.w * .94, rest / .56) : Math.min(m.w * 1.5, rest); cls(m, bare ? 'bare' : wide ? 'wide' : 'tall', wide && n < 3 ? 'few' : '', side ? 'sd' : ''); size(m, .5); m.e.style.setProperty('--pl', rest.toFixed(2) + 'rem');
    const tw = (wide ? m.w * .45 : m.w) - .96, row = (ic, k) => '<div class=ro data-r=' + k + 'R>' + K.icon(ic) + '<span class=tx data-r=' + k + '>--</span></div>', r = K.fill(m.e, (bare ? '' : '<div class=pl>' + top(m, h, side) + '</div>') + '<div class=rows>' + [['lock', 'lock'], ['car', 'door'], ['swap', 'win'], ['lamp', 'lamp']].slice(0, n).map(q => row(q[0], q[1])).join('') + '</div>'); if (!bare) topInit(m);
    const NM = {doorFL: '左前门', doorFR: '右前门', doorRL: '左后门', doorRR: '右后门', tail: '尾门', hood: '机盖'}, few = (l, u) => (l.length > 2 || l.length > 1 && K.em(l.join()) + 2 > tw / .36 ? l.length + u : l.join('、')) + '开着', say = (q, t) => q.fit(t, tw, Math.min(.4, tw / 5.1), .26); let know = 0; const key = new K.Ref(r.lockR.e.querySelector('use'));
    return {f(D) { if (!bare && (D.turnL || D.turnR || know)) { know = D.turnL || D.turnR; topSet(r, D, true); } }, s(D) {
      if (!bare) { topSet(r, D, true); m.q.on('tl', D.doors.tail); } const has = ['dFL', 'dFR', 'dRL', 'dRR'].some(k => Live.get(k) != null), l = Object.keys(NM).filter(k => D.doors[k]), w = (D.wins || []).map(x => x + '窗').concat(D.roof ? ['天窗'] : []);
      key.attr('href', D.lock === false || D.lock === 0 ? '#i-unlock' : '#i-lock'); say(r.lock, D.lock == null ? '--' : D.lock ? '车锁着' : '车没锁'); say(r.door, !has && !l.length ? '--' : l.length ? few(l.map(k => NM[k]), ' 个门') : '门都关好了'); r.doorR.on('warn', l.length); if (r.win) { say(r.win, D.wins == null ? '--' : w.length ? few(w, ' 扇窗') : '窗都关好了'); r.winR.on('warn', w.length); }
      if (r.lamp) say(r.lamp, !D.live ? '--' : D.turnL && D.turnR ? '双闪开着' : D.lamp.high > .5 ? '远光灯开着' : D.lamp.low > .5 ? '近光灯开着' : D.pos ? '示廓灯开着' : '车灯都关着');
    }};
  };

  /* ---- 车身姿态 */
  me.tilt = m => {
    const big = m.w > 6 && m.h > 3, f = big ? Math.min(m.h * .2, m.w * .09, 1.5) : Math.min(m.h * .32, m.w * .2); cls(m, big ? 'big' : 'small'); size(m, f);
    /* a 是刻度圈的直径；车画成它的八成多长 */
    const row = m.w > m.h * 1.5; cls(m, row ? '' : 'col'); const a = big ? Math.min(m.w / (row ? 1.68 : .9), (row ? m.h - f * 1.3 - .1 : (m.h - .3) / 2 - f * 1.3) / .54) : 0;
    const arc = () => { let s = '', l = ''; for (let i = -45; i <= 45; i += 5) { const t = i * Math.PI / 180, x = Math.sin(t), y = Math.cos(t), k = i % 15 ? 484 : 468; const d = 'M' + [x * 498, -y * 498].map(Math.round) + 'L' + [x * k, -y * k].map(Math.round); if (i % 15) s += d; else l += d; } return '<svg class=arc viewBox="-500 -520 1000 540"><path d="' + s + '"/><path class=l d="' + l + '"/></svg>'; };
    const view = (k, v, w, name) => '<div class="vw ' + k + '"><div class=disc style="width:' + (a * w).toFixed(2) + 'rem;height:' + (a * .54).toFixed(2) + 'rem"><div class=dl style="width:' + a.toFixed(2) + 'rem;margin-left:' + (-a / 2).toFixed(2) + 'rem">' + arc() + '<i class=hz></i><div class=sl data-r=' + k + 'C><i class=mk></i><i class=gd></i>' + pic(m, v) + '></div></div></div></div><div class=cap><b class=nu data-r=' + k + '>--</b><span class=lb data-r=' + k + 'W>' + name + '</span></div></div>';
    const html = big ? view('pi', 'side', .86, '前后') + view('rl', 'rear', .8, '左右') : '<div class=lvl><i data-r=ln></i></div>' + one('前后', 'pi', '') + one('左右', 'rl', ''), r = K.fill(m.e, html);
    const deg = v => v == null ? '--' : Math.abs(v).toFixed(0) + '°', turn = (q, v) => q.mv('rotate(' + Math.round(lim(v, -45, 45) * 5) / 5 + 'deg)');
    return {f(D) {
      const p = D.pitch == null ? null : D.pitchF, o = D.roll == null ? null : D.rollF; r.pi.set(deg(p)).on('warn', Math.abs(p) >= 25).on('bad', Math.abs(p) >= 35); r.rl.set(deg(o)).on('warn', Math.abs(o) >= 20).on('bad', Math.abs(o) >= 30);
      if (!big) { turn(r.ln, o || 0); return; } turn(r.piC, -(p || 0)); turn(r.rlC, o || 0); r.piW.set(p == null || Math.abs(p) < 1 ? '前后' : p > 0 ? '抬头' : '低头'); r.rlW.set(o == null || Math.abs(o) < 1 ? '左右' : o > 0 ? '右低' : '左低');
    }};
  };

  /* ---- 方向、海拔 */
  me.head = m => {
    const big = m.w > 5.6; cls(m, big ? 'big' : 'small'); size(m, big ? Math.min(m.h * .42, m.w * .13, 1.3) : Math.min(m.h * .34, m.w * .26)); const U = .05, tape = () => { let s = ''; for (let d = -180; d <= 540; d += 15) { const h = (d + 360) % 360, w = h % 45 === 0; s += '<i class="' + (w ? 'w' : '') + '" style="left:' + ((d + 180) * U).toFixed(2) + 'rem">' + (w ? K.WIND(h) : '') + '</i>'; } return '<div class=tape><div class=mv data-r=tp style="width:' + 720 * U + 'rem">' + s + '</div><u></u></div>'; };
    const r = K.fill(m.e, big ? '<div class=hd><div class=vl><b class=nu data-r=h>--</b></div><div class=lb data-r=w>方向</div></div>' + tape() + '<div class=al><div class=vl><b class=nu data-r=a>--</b><i class=un>米</i></div><div class=lb>海拔</div></div>' : one('方向', 'w', '') + one('海拔', 'a', '米'));
    return {f(D) { const h = D.heading; r.w.set(K.WIND(h)); r.a.set(n(D.alt)); if (!big) return; r.h.set(h == null ? '--' : Math.round(h) % 360 + '°'); r.tp.mv('translateX(' + (-(180 + (h || 0)) * U).toFixed(2) + 'rem)').on('no', h == null); }};
  };

  /* ---- 驾驶模式、四驱、差速锁 */
  me.mode = m => {
    const slim = m.h < 1.3, k = lim(Math.floor(m.w / (slim ? 3.3 : 2.1)), 1, 4); cls(m, slim ? 'slim' : ''); size(m, slim ? .46 : Math.min(.72, m.h * .36, m.w / k * .22)); const r = K.fill(m.e, '<div class=cells>' + [['模式', 'mo'], ['四驱', 'fo'], ['差速锁', 'lk'], ['车身稳定', 'es']].slice(0, k).map(q => one(q[0], q[1], '')).join('') + '</div>'); m.e.style.setProperty('--n', k);
    return {s(D) { r.mo.set(D.mode || '--'); if (r.fo) r.fo.set(D.four || '--'); if (r.lk) { const l = D.locks.filter(q => q[1]).map(q => q[0][0]); r.lk.set(!D.locks.length ? '--' : l.length > 1 ? '都锁着' : l.length ? l[0] + '桥锁着' : '没锁').on('act', l.length); } if (r.es) r.es.set(D.espOff == null ? '--' : D.espOff ? '关了' : '开着').on('warn', D.espOff); }};
  };

  /* ---- 充电 */
  me.charge = m => {
    const big = m.w > 7 && m.h > 4.4; cls(m, big ? 'big' : 'small'); size(m, big ? Math.min(m.h * .29, m.w * .19) : Math.min(m.h * .44, m.w * .27)); const cw = Math.min(m.w * .9, (m.h - m.h * .2 - 1.8) * 2);
    const r = K.fill(m.e, big ? '<div class=cell><i data-r=lv></i></div><div class=soc><b class=nu data-r=soc>--</b><div class=su><span class=st data-r=st></span><i class=un>%</i></div></div>' + pic(m, 'hero', 'hero') + '></div><div class=facts>' + one('充电功率', 'kw', 'kW') + '<div class=one><div class=lb data-r=to>充满还要</div><div class=vl><b class=nu data-r=left>--</b></div></div>' + (m.w > 8.4 ? one('充进', 'sum', 'kWh') : '') + (m.w > 11 ? one('充了', 'time', '') : '') + '</div>' : '<div class=lb data-r=st>充电</div><div class=vl><b class=nu data-r=soc>--</b><i class=un>%</i></div>' + K.bar('lb') + '<div class=two><span><b data-r=kw>--</b> kW</span><span data-r=left></span></div>');
    const h = m.e.querySelector('.hero'); if (h) { h.style.width = cw.toFixed(2) + 'rem'; h.style.height = (cw / 2).toFixed(2) + 'rem'; }
    return {s(D) {
      const C = D.chg, on = C.on, t = on && C.left ? (C.about ? '约 ' : '') + C.left : ''; r.soc.set(n(D.soc)); m.q.on('full', D.soc > 99.4); r.kw.set(on ? C.kw : '--'); r.left.mix(t || (big ? '--' : '')); r.st.set(on ? C.say : D.live ? '没在充电' : '--').on('good', on && C.flow); m.q.on('chg', on && C.flow);
      if (big) { r.lv.bar((D.soc || 0) / 100); r.to.set(on && /^到/.test(C.name) ? C.name + ' 还要' : '充满还要'); if (r.sum) r.sum.set(on ? D.us.sum : '--'); if (r.time) r.time.mix(on ? D.us.time || '--' : '--'); } else r.lb.bar((D.soc || 0) / 100);
    }};
  };
  me.fill = m => {
    const W = Math.round(m.w * 100), H = Math.round((m.h - 1.5) * 100), bars = m.style === 'stone'; size(m, Math.min(1, m.w * .15)); let seq = -1, at = -1e9;
    const r = K.fill(m.e, '<div class=hdr>' + one('充电功率', 'kw', 'kW') + one('电量', 'soc', '%') + '</div><svg class=ch viewBox="0 0 ' + W + ' ' + H + '" preserveAspectRatio="none"><path class=c-spd data-r=a d=""/><path class=c-top data-r=b d=""/><path class=c-soc data-r=c d=""/></svg><div class=key><span data-r=t></span></div>');
    return {s(D) {
      r.kw.set(D.chg.on ? D.chg.kw : '--'); r.soc.set(n(D.soc)); const t = performance.now(), L = Hist.fill; if (L.seq === seq || t - at < 2000) return; seq = L.seq; at = t; const k = L.take('kw', bars ? 48 : 90, 30), s = L.take('soc', bars ? 48 : 90, 30), top = Math.max(3, ...k) * 1.15, kk = k.map(v => v == null ? null : Math.max(0, v) / top);
      r.a.attr('d', bars ? Hist.bars(kk, W, H, .22) : Hist.wave(kk, W, H, true)); r.b.attr('d', bars ? '' : Hist.wave(kk, W, H)); r.c.attr('d', Hist.wave(s.map(v => v == null ? null : v / 100), W, H)); r.t.set(L.n ? '最近 ' + K.span(L.secs) + '，上面那条线是电量' : '插上枪就有曲线');
    }};
  };
  /* 停着的时候用掉的电 */
  me.used = m => {
    const big = m.h > 2.4 && m.w > 3.6; cls(m, big ? 'big' : 'small'); size(m, Math.min(1.3, m.h * (big ? .34 : .4), m.w * .22)); const r = K.fill(m.e, '<div class=main><div class=lb data-r=name>这次停车用了</div><div class=vl><b class=nu data-r=sum>--</b><i class=un>kWh</i></div></div>' + (big ? '<div class=cells>' + one('现在', 'now', 'kW') + (m.w > 5 ? one('空调', 'ac', 'kW') : '') + one('还能用', 'left', '') + '</div>' : '')); m.e.style.setProperty('--n', m.w > 5 ? 3 : 2);
    return {s(D) { const u = D.us; r.name.set(u.kind === 'charge' ? (u.time ? u.time : '这次') + '充进' : (u.name || '这次停车') + (u.time ? ' ' + u.time + '，' : '') + '用了'); r.sum.set(u.sum || '--'); if (big) { r.now.set(u.now || '--'); if (r.ac) r.ac.set(u.ac || '--'); r.left.mix(u.left || '--'); } }};
  };
  return me;
})();
