/* 面板自己记的几条线：这一路的车速、能耗、海拔，这次充电的功率和电量。只记在这台车机上。
   一条线最多 240 格，满了就两格并一格，跑多远都放得下。没有数的那段空着，不连过去。 */
'use strict';
const Hist = (function () {
  const N = 240, KEY = 'panel.hist', me = {};
  /* step 是一格几秒。put 每秒来一次，一格里取平均 */
  class Line {
    constructor(keys, step) { this.keys = keys; this.step0 = step; this.seq = 0; this.reset(); }
    reset() { this.step = this.step0; this.at = 0; this.a = {}; this.acc = {}; for (const k of this.keys) { this.a[k] = []; this.acc[k] = [0, 0]; } this.seq++; }
    get n() { return this.a[this.keys[0]].length; }
    put(now, v) {
      if (!this.at || now < this.at) this.at = now; for (const k of this.keys) if (v[k] != null) { this.acc[k][0] += v[k]; this.acc[k][1]++; }
      if (now - this.at < this.step) return; const gap = Math.min(N, Math.floor((now - this.at) / this.step) - 1);
      for (const k of this.keys) { const s = this.acc[k], l = this.a[k]; l.push(s[1] ? Math.round(s[0] / s[1] * 10) / 10 : null); for (let i = 0; i < gap; i++) l.push(null); s[0] = s[1] = 0; }
      while (this.n > N) this.half(); this.at = now; this.seq++;
    }
    half() { for (const k of this.keys) { const l = this.a[k], o = []; for (let i = 0; i < l.length; i += 2) { const q = [l[i], l[i + 1]].filter(v => v != null); o.push(q.length ? Math.round((q[0] + q[q.length - 1]) * 5) / 10 : null); } this.a[k] = o; } this.step *= 2; }
    /* 并成最多 n 格来画，至少按 least 格摆，刚开始时不会一下拉满 */
    take(k, n, least) { const l = this.a[k], g = Math.max(1, Math.ceil(l.length / n)), o = []; for (let i = 0; i < l.length; i += g) { let s = 0, c = 0; for (let j = i; j < i + g && j < l.length; j++) if (l[j] != null) { s += l[j]; c++; } o.push(c ? s / c : null); } const want = Math.max(o.length, Math.min(n, least || 40)); while (o.length < want) o.push(null); return o; }
    get secs() { return this.n * this.step; }
    save() { return {step: this.step, at: this.at, a: this.a}; }
    load(o) { if (!o || !(o.step > 0) || !o.a || this.keys.some(k => !Array.isArray(o.a[k]) || o.a[k].length > N || o.a[k].length !== o.a[this.keys[0]].length || o.a[k].some(v => v !== null && typeof v !== 'number'))) return false; this.step = o.step; this.at = o.at; this.a = {}; for (const k of this.keys) this.a[k] = o.a[k]; this.seq++; return true; }
  }
  const way = me.way = new Line(['spd', 'use', 'alt', 'kw'], 5), fill = me.fill = new Line(['kw', 'soc'], 20); let trip = null, plug = 0, saved = 0, last = 0, demo = '';
  const secs = () => Math.floor(Date.now() / 1000);
  function load() {
    try {
      const o = JSON.parse(localStorage.getItem(KEY) || 'null'); if (!o) return; const now = secs(), ago = now - o.at;
      /* 停了三个小时以上，当作另一趟 */
      if (ago >= 0 && ago < 10800 && way.load(o.way)) { trip = o.trip; way.at = now; } if (ago >= 0 && ago < 1800 && fill.load(o.fill)) plug = o.plug || 0;
    } catch (e) { /* 存坏了就从头记 */ }
  }
  me.save = () => { if (demo) return; try { localStorage.setItem(KEY, JSON.stringify({at: secs(), trip, plug, way: way.save(), fill: fill.save()})); } catch (e) { /* 存不下就只记在内存里 */ } };
  /* 每秒来一次 */
  me.tick = D => {
    if (D.demo !== !!demo) { if (D.demo) return pretend(D); demo = ''; way.reset(); fill.reset(); load(); } if (demo || !D.live) return; const now = secs(); if (now === last) return; last = now;
    /* 本次里程变小了，就是新的一趟 */
    if (D.trip != null) { if (trip != null && D.trip < trip - .3) way.reset(); trip = D.trip; }
    if (D.gear && !D.park) way.put(now, {spd: D.spd, use: D.fuelIdle ? null : D.fuelNow, alt: D.alt, kw: D.pwr}); else way.at = now;
    /* 断了五分钟以上再插上，是另一次充电 */
    if (D.chg.on) { if (now - plug > 300) fill.reset(); plug = now; fill.put(now, {kw: D.chg.power, soc: D.soc}); }
    if (now - saved > 60) { saved = now; me.save(); }
  };
  /* 演示用的线，全是编的 */
  function pretend() {
    demo = 'on'; way.reset(); fill.reset(); way.step = 30; fill.step = 60; const f = (i, a, b, c) => Math.sin(i / a) * .5 + Math.sin(i / b + 1.3) * .3 + Math.sin(i / c + 4) * .2;
    for (let i = 0; i < 160; i++) { const town = i < 26 || i > 92 && i < 108, s = town ? Math.max(0, 34 + 34 * f(i, 2.1, 1.3, .8)) : 88 + 22 * f(i, 9, 4, 1.7); way.a.spd.push(Math.round(s * 10) / 10); way.a.alt.push(Math.round(320 + 260 * f(i, 34, 15, 7) + i)); way.a.use.push(Math.round((6 + (town ? 2.5 : 0) + 3.2 * f(i, 6, 2.7, 1.1)) * 10) / 10); way.a.kw.push(Math.round(14 + 16 * f(i, 3, 1.7, .9))); }
    for (let i = 0; i < 29; i++) { fill.a.kw.push(Math.round((6.6 - (i < 2 ? 4 - i * 2 : 0) + .12 * f(i, 2, 1, .5)) * 10) / 10); fill.a.soc.push(61 + i * .35); } way.seq++; fill.seq++;
  }
  load();

  /* ---- 画成路径。k 0～1 是高低，null 那里断开 */
  const r1 = v => Math.round(v * 10) / 10;
  /* 圆滑的一条 */
  me.wave = (v, w, h, close) => {
    let d = '', run = []; const n = Math.max(1, v.length - 1), cut = () => { if (run.length > 1) { let s = 'M' + run[0][0] + ',' + run[0][1]; for (let i = 0; i < run.length - 1; i++) { const a = run[i - 1] || run[i], b = run[i], c = run[i + 1], e = run[i + 2] || c; s += 'C' + r1(b[0] + (c[0] - a[0]) / 6) + ',' + r1(b[1] + (c[1] - a[1]) / 6) + ' ' + r1(c[0] - (e[0] - b[0]) / 6) + ',' + r1(c[1] - (e[1] - b[1]) / 6) + ' ' + c[0] + ',' + c[1]; } d += close ? s + 'L' + run[run.length - 1][0] + ',' + h + 'L' + run[0][0] + ',' + h + 'z' : s; } run = []; };
    v.forEach((k, i) => { if (k == null) cut(); else run.push([r1(i / n * w), r1(h - k * h)]); }); cut(); return d;
  };
  /* 一根一根的柱子 */
  me.bars = (v, w, h, gap) => { const b = w / v.length; let d = ''; v.forEach((k, i) => { if (k != null) d += 'M' + r1(i * b) + ',' + h + 'V' + r1(h - Math.max(.012, k) * h) + 'h' + r1(b * (1 - gap)) + 'V' + h + 'z'; }); return d; };
  return me;
})();
