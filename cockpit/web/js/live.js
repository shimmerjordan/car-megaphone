/* 数据客户端：把车上来的原始数值变成每一帧要画的样子。
   车机里由 Bridge.pull 取，电脑仿真器里由 /live 推过来，没有连上时可以用内置的演示。 */
'use strict';
const Live = (function () {
  /* 实车的值和演示的值分开放，来回切换不会串 */
  const real = {}, fake = {}; let raw = real, linked = 0; const me = {seq: 0, get raw() { return raw; }, link: 0, beat: 0, mode: '', rate: 0};
  /* 隔多久问一次车机，毫秒：最快和最慢 */
  const SLOWEST = 250, FASTEST = 50;
  /* 这些值断流后多久作废（毫秒）。没列出来的，只要日志还在走就一直有效。第三格是 1 的由车机那边管，没有了它会说，这里不再算时间，日志、总线、适配服务有一处还在说话就行 */
  const AGE = {rpm: 2000, pedal: 2000, throttle: 2000, torque: 2000, speed: 2000, w0: 2000, w1: 2000, w2: 2000, w3: 2000, shown: 2000, power: 2500, output: 2500, use: 5000, accel: 1500, tgt: 700, lane: 700, turn: 2500, pitch: 1500, roll: 1500, heading: 8000, altitude: 15000, sats: 15000, navIcon: 150000, navDist: 150000, navRoad: 150000, navCur: 150000,
    navLeft: 150000, navTime: 150000, limit: 150000, camDist: 150000, navNext: 150000, navAll: 150000, navExit: 150000, navRound: 150000, navLamps: 150000, cam: 150000, sapa: 150000, lanes: 150000, tmc: 150000, section: 20000, light: 620000, lights: 620000, fuelNow: 8000, title: 1e9, artist: 1e9, mPlay: 1e9, mPos: 1e9, mDur: 1e9, mPic: 1e9, lyrics: 1e9, lyric: 1e9, gear: 4000};
  /* 停车断电后还能照着上次的数显示，整个画面暗一截（stage.js 的 label） */
  const KEEP = {fuel: 1, soc: 1, odo: 1, ev: 1, dte: 1, range: 1, kwh: 1, trip: 1, tripKm: 1, tripMin: 1, tripFuel: 1, tripV: 1, tp0: 1, tp1: 1, tp2: 1, tp3: 1, tt0: 1, tt1: 1, tt2: 1, tt3: 1};
  let off = 0, cnt = 0, cntAt = 0;
  const clock = () => performance.now() + off;
  me.now = clock;
  me.apply = function (m) {
    if (!m) return 0; let news = m.clear || m.set ? 1 : 0;
    if (m.run && m.run !== me.run) { for (const k in real) delete real[k]; me.run = m.run; off = 0; }
    /* 时钟差取最小的一次，避免偶尔的延迟把数据算旧 */
    const o = m.now - performance.now(); off = off && Math.abs(o - off) < 400 ? Math.max(off - .02, Math.min(o, off + 5)) : o;
    me.seq = m.seq; if (m.link != null) { linked = m.link; me.beat = m.beat || 0; if (!me.demoOn) me.link = linked; } if (m.clear) for (const k in real) delete real[k];
    for (const k in m.v) { const o = real[k], v = m.v[k]; if ((o && o[0]) !== (v && v[0])) news++; real[k] = v; cnt++; }
    if (m.set) { const b = me.set && me.set.bench; me.set = m.set; if (m.set.bench !== b) me.from = m.set.bench ? Date.now() / 1000 - 8 : null; /* 测画面快慢时，每个主题都从起步演起 */ const s = m.set.demo || ''; if (s ? !me.demoOn || s !== me.scene : me.demoOn) me.demo(!!s, s); }
    const t = performance.now(); if (t - cntAt > 1000) { me.rate = cnt * 1000 / (t - cntAt); cnt = 0; cntAt = t; }
    for (const f of fans.slice()) try { f(m); } catch (e) { fans.splice(fans.indexOf(f), 1); } return news;
  };
  /* 同一页里嵌着的预览跟着外面这份数据走，不另开一条连接 */
  const fans = [];
  me.join = f => { if (me.run) f(Object.assign({run: me.run, now: clock(), seq: me.seq, link: linked, beat: me.beat, clear: true, v: Object.assign({}, real)}, me.set ? {set: me.set} : null)); fans.push(f); };
  me.leave = f => { const i = fans.indexOf(f); if (i >= 0) fans.splice(i, 1); };
  /* 连接方式。least 是最快隔多久问一次，HUD 上只有字，可以慢些 */
  me.connect = function (url, least) {
    let own = null; try { own = parent !== window && parent.liveData; } catch (e) { own = null; } if (own) { me.mode = own.mode; me.pull = () => {}; own.join(me.apply); addEventListener('pagehide', () => own.leave(me.apply)); return; }
    /* 问一次要隔着进程跑一趟，两头都费。有数在变就问得勤，问来的都没变就一次比一次晚。外面也靠这个知道画面还活着，两秒没问会先把屏擦掉，所以再闲也不停 */
    if (window.Bridge && Bridge.pull) { me.mode = 'car'; let asked = 0, gap = least = Math.max(FASTEST, least || 0); me.pull = () => { const t = performance.now(); if (t - asked < gap) return; asked = t; const s = Bridge.pull(me.seq); gap = s && me.apply(JSON.parse(s)) ? Math.max(least, Math.min(gap, 110) * .9) : Math.min(SLOWEST, gap * 1.25); }; return; }
    me.mode = 'web'; me.pull = () => {};
    /* 仿真页面里几块屏共用一条连接：浏览器对同一个地址最多开六条 */
    let up = null; try { up = parent !== window && (parent.Feed || parent.parent.Feed); } catch (e) { up = null; } if (up) { up.join(me.apply, location.pathname + location.search); return; }
    const go = () => { const e = new EventSource((url || '/live') + '?after=' + me.seq); e.onmessage = x => me.apply(JSON.parse(x.data)); e.onerror = () => { e.close(); setTimeout(go, 800); }; }; go();
  };
  me.has = k => !!raw[k];
  me.get = function (k) { const v = raw[k]; if (!v || !v[1] || NAV.gone && GUIDE[k]) return null; const age = clock() - v[1], a = AGE[k]; if (v[2] === 1 ? clock() - Math.max(me.link, me.beat) > 6000 : a ? age > a : clock() - me.link > 6000) return null; return v[0]; };
  /* 地图应用没了不会说一声，导航的数会一直留着。离路口的米数是跟着车变的：车又走了两百米它还没变，就是那边停了，全不算，等它再发新的 */
  const GUIDE = {navIcon: 1, navDist: 1, navRoad: 1, navCur: 1, navLeft: 1, navTime: 1, navNext: 1, navAll: 1, navExit: 1, navRound: 1, navLamps: 1, limit: 1, camDist: 1, cam: 1, sapa: 1, lanes: 1, tmc: 1, section: 1, light: 1, lights: 1}, NAV = {v: null, run: 0, gone: false};
  function guide() { const r = raw.navDist, v = r ? r[0] : null; if (v !== NAV.v) { NAV.v = v; NAV.run = D.run; } NAV.gone = !me.demoOn && v != null && D.run - NAV.run > 200; }
  /* 只有是和不是的。车上没说过是 null，别当成“不是” */
  const yes = k => { const v = me.get(k); return v == null ? null : v > 0; };
  me.old = function (k) { const v = me.get(k); if (v != null) return v; const r = raw[k]; return KEEP[k] && r ? r[0] : null; };

  /* ---------------------------------------------------------------- 每一帧的状态 */
  const D = me.D = {t: 0, dt: 0, spd: null, spdF: 0, real: 0, pwr: null, pwrF: 0, pw: {on: false, v: 0, p: 0, k: 0}, rp: {on: false, name: '转速', text: '--', k: 0, marks: ['0', '1', '2', '3', '4', '5', '6']}, el: {on: false, text: '--', word: '', k: 0, z: 1 / 3, marks: ['60', '30', '0', '30', '60', '90', '120']}, ot: {on: false, text: '--', k: 0}, split: false, us: {on: false}, chg: {on: false, flow: false, say: '', kw: '--', power: 0, volt: '--', amp: '--', left: '', about: false, name: ''}, gear: null, gearN: 0, run: 0, bend: 0, steerF: 0, wheelDeg: 0, doors: {doorFL: 0, doorFR: 0, doorRL: 0, doorRR: 0, tail: 0, hood: 0}, open: {doorFL: 0, doorFR: 0, doorRL: 0, doorRR: 0, tail: 0, hood: 0},
    lamp: {drl: 0, low: 0, high: 0, turnL: 0, turnR: 0, tail: 0, brake: 0, back: 0}, tyre: [{}, {}, {}, {}], cars: [], nav: {}, acc: {}, pitchF: 0, rollF: 0, push: 0, locks: [], sway: {p: 0, r: 0}, hill: {p: 0, r: 0}, g: [0, 0], gs: null, blink: 0, warn: [],
    music: {play: false, pos: null, dur: null, pic: null}, lyric: null, light: null, lights: null, fuelAvg: null, fuelNow: null, fuelIdle: false, speedAvg: null, tripFuel: null, tripV: null, wheel: [null, null, null, null], rpm: null, pedal: null, pedalF: 0, throttle: null, torque: null, steerHeat: false, acOn: false, acFan: null, acAuto: false, acComp: false, acRearOn: false, acRearFan: null, avmOn: false, avmView: null, evLamp: null};
  const MODES = {std: '标准', '4h': '标准四驱', eco: '经济', sport: '运动', snow: '雪地', mud: '泥地', sand: '沙地', all: '全地形', low: '4L 低速', rock: '岩石', tow: '拖挂'}, HYB = ['混动', '纯电', '智能'], FOUR = {2: '2H', 3: '4H', 4: '4L'};
  let last = 0, est = 0, acc = 0, estAt = 0, seenAt = 0, seenV = 0, shownAt = 0, fit = 1, hd = null, rpmF = 0, rpmOn = false;
  /* 车速两次之间匀速走过去：晚一小会儿画，画的总是两个真值中间的一点。不往前猜，没有新值就停在最后那个真值上。late 是晚多少毫秒，看新值隔多久来一次；play 是画到哪一刻了，快慢差一点时慢慢追，不跳 */
  let road = [], late = 120, play = 0;
  function along(now, at, v, dt) {
    const z = road[road.length - 1]; if (!z || at - z[0] > 1000 || at < z[0]) { road = [[at, v]]; play = now - late; } else if (at > z[0]) { late = Math.max(40, Math.min(300, Math.max(now - z[0], late * .97))); road.push([at, v]); }
    const off = now - late - play - dt * 1000; play = Math.abs(off) > 600 ? now - late : play + dt * 1000 + Math.max(-.3, Math.min(.4, off / 500)) * dt * 1000; while (road.length > 1 && road[1][0] <= play) road.shift();
    const a = road[0], b = road[1]; return !b || play <= a[0] ? a[1] : a[1] + (b[1] - a[1]) * (play - a[0]) / (b[0] - a[0]);
  }
  const near = (a, b, t, dt) => b + (a - b) * Math.exp(-dt / t), lim = (v, a, b) => Math.max(a, Math.min(b, v));
  /* 这款车的几个数，从车型配置来：仪表车速 = 实际 × shown[0] + shown[1]；方向盘转 steer 度，前轮转 1 度；前后轮隔 base 米；胎压正常在 tyre 这两个数中间。没连车机时用坦克 400 的 */
  const TANK = {shown: [1.03, 1.25], steer: 17.3, base: 2.85, tyre: [1.9, 3.2]}, spec = () => me.set && me.set.spec || TANK, dash = v => v < .3 ? 0 : v * spec().shown[0] + spec().shown[1];
  /* 动力表。这里决定显示什么，主题、组件和 HUD 只管照着画。
     能量输出 output 是原厂动力表的指针，百分数，发动机和电机都算；电功率 power 是电池的千瓦，正的是往外给。发动机转着时两个数差得远，不能混着写。
     转速 rpm 只用车上来的，读不到就是 --，不拿车速和挡位去算。发动机停了以后车上不再发转速，所以停着就是 0。
     混动时 D.split 是真的：转速 D.rp 和电功率 D.el 一起画，各占各的位置，发动机停了也不换。别的时候只画 D.pw 一块表，停着时它是用电 use。
     D.pw 把四种数都换到一把尺上，刻度从 −60 到 150：v 是写出来的数，p 是指针位置，k 是满刻度的几成。
     D.rp、D.el、D.ot（能量输出）和电耗的字 D.us 一直有，没当上主表的写在旁边。
     D.el.word：往电池里充时，能量输出是负的叫回收，别的都叫充电；往外给时是空的。写了这个词，数就不带负号。 */
  const OUT = [-100, -30, 0, 10, 20, 40, 70, 100], USE = [-20, -10, 0, 1, 2, 4, 6, 10], RPM_STEP = [0, 1000, 2000, 3000, 4000, 6000];
  const marks = s => s.map(v => '' + Math.abs(v)), scale = s => v => { let i = 1; while (i < 7 && v > s[i]) i++; return 30 * (i - 3 + (v - s[i - 1]) / (s[i] - s[i - 1])); };
  const METER = {
    output: {u: '%', name: '能量输出', back: '回收', full: 150, marks: marks(OUT), pos: scale(OUT)},
    power: {u: 'kW', name: '电功率', back: '充电', full: 120, marks: ['60', '30', '0', '30', '60', '90', '120', '150'], pos: v => v},
    rpm: {u: 'rpm', name: '转速', back: '', full: 150, marks: ['', '', '0', '1k', '2k', '3k', '4k', '6k'], pos: v => { if (!(v > 0)) return 0; let i = 1; while (i < 5 && v > RPM_STEP[i]) i++; return 30 * (i - 1 + (v - RPM_STEP[i - 1]) / (RPM_STEP[i] - RPM_STEP[i - 1])); }},
    use: {u: 'kW', name: '用电', back: '充电', full: 150, marks: marks(USE), pos: scale(USE)}
  };
  /* miss 是各项断了几秒，转速从来没有过的不等；parkT 是挂进 P 几秒，还不知道挡位时不用等；held 是这样显示了几秒 */
  let outF = 0, useF = 0, tick = 0, parkT = 2, held = 2, mixed = false, miss = {rpm: 9, power: 0, output: 0}; Object.assign(D.pw, METER.output, {id: 'output', text: '--'});
  function spin(dt) {
    let v = me.get('rpm'); if (v == null && D.eng === 0 && me.has('rpm')) v = 0; D.rpm = v;
    rpmF = v == null ? near(rpmF, 0, .2, dt) : rpmOn ? near(rpmF, v, .12, dt) : v; rpmOn = v != null;
  }
  /* 停着看用电；混动看转速和电功率，没有实测转速就看能量输出；纯电看电功率。选了固定一种，开着时就一直是它 */
  function choose(dt, U) {
    const hyb = me.get('hyb'), want = me.meter || me.set && me.set.meter || 'auto', electric = hyb === 1 || hyb == null && D.evLamp === 1; held += dt; for (const k in miss) miss[k] = (k === 'rpm' ? D.rpm : me.get(k)) != null ? 0 : miss[k] + dt;
    parkT = D.park ? parkT + dt : D.gear ? 0 : 2; if (!D.live) return;
    /* 没报是混动还是纯电时，发动机转过就当混动 */
    mixed = !electric && (hyb != null || mixed || !!D.engOn); const still = D.park ? parkT > 1.5 : !D.gear && !!U && U.k !== 'drive', only = miss.output > 8 && D.pwr != null, split = !still && want === 'auto' && mixed && miss.rpm < 3;
    const id = still ? 'use' : want === 'rpm' || want === 'power' ? want : only || want === 'auto' && electric && miss.power < 3 ? 'power' : 'output', M = D.pw;
    if (held < 2 || id === M.id && split === D.split) return; held = 0; D.split = split; if (id !== M.id) Object.assign(M, METER[id], {id});
  }
  /* 写出来的数一秒最多换十次，只差半格的不换，不然看不清 */
  const shown = {};
  function num(id, v, step, n) {
    const o = shown[id] || (shown[id] = {}); if (v == null) { o.v = null; return '--'; }
    if (o.v == null || o.n !== n || Math.abs(v - o.v) > step * .6 && tick - o.at >= .1) { o.v = Math.round(v / step) * step || 0; o.n = n; o.at = tick; o.t = o.v.toFixed(n); } return o.t;
  }
  /* 换词等 0.6 秒，免得跳。已经往外给了就马上去掉，不然没了负号会看反 */
  let wordT = 0; function word(E, O, dt) {
    const w = !E.on || E.text[0] !== '-' ? '' : O.on && O.text[0] === '-' ? '回收' : '充电'; wordT = w === E.word ? 0 : wordT + dt; if (wordT > .6 || !w && E.text !== '0') { E.word = w; wordT = 0; }
  }
  /* 电耗的字，写上单位就能用。now 不带正负，in 是真的就是在往电池里充；now ac sum 不知道时是 --，别的没有就是空的 */
  const WHICH = {park: '这次停车', drive: '这次行驶', charge: '这次充进'}, kwh = v => v.toFixed(v < 9.995 ? 2 : 1), kw1 = v => v < .05 ? '0' : v.toFixed(1), or = (v, f, no) => v == null ? no || '' : f(v);
  const span = m => m < 1 ? '刚开始' : m < 60 ? m + ' 分钟' : Math.floor(m / 60) + ' 小时' + (m < 600 && m % 60 ? ' ' + m % 60 + ' 分' : ''), lasts = h => h < .96 ? Math.max(5, Math.round(h * 12) * 5) + ' 分钟' : h < 9.95 ? +h.toFixed(1) + ' 小时' : h < 99.5 ? Math.round(h) + ' 小时' : Math.round(h / 24) + ' 天';
  let rec; function spent(U, kw) {
    const S = D.us; S.in = kw == null ? S.kind === 'charge' : kw < (S.in ? -.02 : -.1); S.now = num('us', kw == null ? null : Math.abs(kw), .1, 1); if (U === rec) return; rec = U; const u = U || {};
    S.on = !!U; S.kind = u.k || ''; S.name = WHICH[u.k] || ''; S.ac = or(u.ac, kw1, '--'); S.low = or(u.low, kw1); S.out = or(u.out, kw1); S.sum = or(u.kwh, kwh, '--'); S.back = u.back >= .005 ? kwh(u.back) : ''; S.time = or(u.min, span); S.left = or(u.left, lasts); S.km = or(u.km, v => v.toFixed(1)); S.per = or(u.per, v => v.toFixed(1)); S.soc = or(u.soc, v => '' + Math.round(v));
  }
  /* 充电画面要的字。是不是在充电由车机那边认（Energy.java），这里再看一遍：挂着 P、没在走、发动机没转、数是新的，稳住一秒半才算；有一样不对，当场就不算。
     刚打开时不用等。flow 是电真的在往里走；left 是还要多久，about 是自己估的，name 是充到哪 */
  let chgT = 2;
  function charging(dt) {
    const C = D.chg, S = D.us, U = me.get('use'), ok = D.live && S.kind === 'charge' && !!U && D.park && !(D.spd > 0) && !D.engOn; chgT = ok ? chgT + dt : D.live && U ? 0 : chgT; C.on = ok && chgT > 1.5; if (!ok) { C.flow = false; return; }
    const kw = U.kw != null ? U.kw : D.pwr, full = D.soc != null && D.soc >= 99.5; C.flow = S.in && !full || S.in && kw < -.3; C.power = C.flow && kw != null ? -kw : 0; C.say = C.flow ? '正在充电' : full ? '充满了' : U.gun ? '插着枪，没在充电' : '没在充电';
    C.kw = S.now === '--' || C.flow ? S.now : '0'; C.volt = num('cv', D.volt, 1, 0); C.amp = D.amp == null || C.flow ? num('ca', D.amp == null ? null : Math.abs(D.amp), .1, 1) : '0'; C.left = C.flow && U.full > 0 ? span(U.full) : ''; C.about = !!U.about; C.name = U.to ? '到 ' + U.to + '%' : '还要';
  }
  function meter(dt) {
    const M = D.pw, R = D.rp, E = D.el, O = D.ot, out = me.get('output'), U = me.get('use'), kw = U && U.kw != null ? U.kw : D.pwr; tick += dt; choose(dt, U); const use = M.id === 'use';
    outF = near(outF, out == null ? 0 : out, .12, dt); useF = near(useF, kw == null ? 0 : kw, .3, dt); spent(U, kw);
    R.on = D.rpm != null; R.k = R.on ? lim(rpmF / 6000, 0, 1) : 0; R.text = num('rp', R.on ? rpmF : null, 50, 0);
    E.on = D.pwr != null; E.k = E.on ? lim(D.pwrF / (D.pwrF < 0 ? 60 : 120), -1, 1) : 0; E.text = num('el', E.on ? D.pwrF : null, use ? .1 : 1, use ? 1 : 0);
    const p = METER.output.pos(outF); O.on = out != null; O.k = O.on ? lim(p / (p < 0 ? 60 : 150), -1, 1) : 0; O.text = num('ot', O.on ? outF : null, 1, 0); word(E, O, dt);
    if (M.id === 'rpm') { M.on = R.on; M.v = rpmF; M.text = R.text; }
    else if (use) { M.name = D.us.in ? '充电' : '用电'; M.on = kw != null; M.v = useF; M.text = D.us.now; }
    else if (M.id === 'power') { M.on = E.on; M.v = D.pwrF; M.text = E.text; } else { M.on = O.on; M.v = outF; M.text = O.text; }
    if (!M.on) M.v = 0; M.p = lim(M.pos(M.v), -60, 150); M.k = lim(M.p / (M.p < 0 ? 60 : M.full), -1, 1);
  }
  /* 水温、变速箱油温，各处都照这里画。t 是写出来的字，没有数就是 --；lv 平常是空的，cold 还没热起来，warn 偏高，bad 过热；k 是画成条时到几成；s 是窄地方用的短名字；hot 是这一样怕热，条上要画出偏高的地方。
     退一档要多退两度，数在边上跳时颜色不来回变；变黄变红要稳住一秒半，坏数闪一下不算 */
  const HEAT = [[50, 105, 112], [40, 110, 125]]; D.temps = [['水温', '水温'], ['变速箱', '油温']].map(q => ({name: q[0], s: q[1], v: null, t: '--', lv: '', k: 0, hot: 1, to: '', at: 0}));
  function temps(t) {
    [D.water, D.gearOil].forEach((v, i) => {
      const q = D.temps[i], [c, h, x] = HEAT[i], n = v == null ? null : Math.round(v), up = q.lv === 'bad' ? 2 : q.lv === 'warn' ? 1 : 0, to = n == null ? '' : n >= x - (up > 1 ? 2 : 0) ? 'bad' : n >= h - (up ? 2 : 0) ? 'warn' : n < c + (q.lv === 'cold' ? 2 : 0) ? 'cold' : '';
      q.v = n; q.t = n == null ? '--' : n + '°'; if (to !== q.to) { q.to = to; q.at = t; } if (to === '' || to === 'cold' || t - q.at > 1.5) q.lv = to;
      q.k = n == null ? 0 : lim(n < c ? .25 * n / c : n < h ? .25 + .5 * (n - c) / (h - c) : n < x ? .75 + .13 * (n - h) / (x - h) : .88 + .12 * (n - x) / 13, 0, 1);
    });
    battery(t);
  }
  /* 小电瓶：车报了才有第三样，没报就整个没有，不写 --。开方向盘加热、打火时会掉一下，低了五秒才变颜色，回来要多涨半格 */
  const BAT = {name: '小电瓶', s: '电瓶', v: null, t: '', lv: '', k: 0, hot: 0, to: '', at: 0};
  function battery(t) {
    const q = BAT, v = D.volt12 = me.get('volt12'), n = v == null ? null : +num('v12', v, .1, 1), up = q.lv === 'bad' ? 2 : q.lv === 'warn' ? 1 : 0, to = v == null ? '' : n < 11.3 + (up > 1 ? .1 : 0) - .01 ? 'bad' : n < 11.8 + (up ? .1 : 0) - .01 ? 'warn' : '';
    D.temps.length = 2; if (to !== q.to) { q.to = to; q.at = t; } if (to === '' || t - q.at > 5) q.lv = to; if (v == null) { num('v12', null); return; } q.v = n; q.t = n.toFixed(1) + ' V'; q.k = lim((n - 10.5) / 4.5, 0, 1); D.temps.push(q);
  }
  /* 本次行程先用原厂行车电脑的，它还没报就用自己按总里程算的。用时只到分，秒从分钟跳的那一刻自己数 */
  const TM = {v: null, at: 0};
  function trip(o, now) {
    const km = o('tripKm'), m = o('tripMin'); D.trip = km == null ? o('trip') : km; D.tripFuel = o('tripFuel'); D.tripV = o('tripV');
    if (m !== TM.v) { TM.v = m; TM.at = now; } D.tripT = m == null ? o('tripT') : m * 60 + (D.live ? Math.min(59, Math.floor((now - TM.at) / 1000)) : 0);
    D.fuelAvg = o('fuelAvg'); D.fuelNow = me.get('fuelNow'); D.fuelIdle = me.get('fuelIdle') > 0; D.speedAvg = o('speedAvg');
  }
  /* 车身怎么歪，单位度，抬头和右侧低为正。sway：加速抬头、刹车点头、转弯往外倒，像弹簧那样晃半下才稳。hill：跑着时的上下坡和左右斜，滤掉颠簸再减半，坡度突然变也不晃眼 */
  const spring = {p: 0, r: 0};
  function sway(dt) {
    const g = me.fix && me.fix.g || [D.push, D.g[1]], to = {p: lim(g[0] * 10, -4, 3.2), r: lim(g[1] * 10, -4.5, 4.5)};
    for (let n = Math.ceil(dt / .02), h = dt / n; n > 0; n--) for (const k in to) { spring[k] += ((to[k] - D.sway[k]) * 70 - spring[k] * 9) * h; D.sway[k] += spring[k] * h; }
    D.hill.p = near(D.hill.p, lim(D.pitchF, -12, 12) * .5, .9, dt); D.hill.r = near(D.hill.r, lim(D.rollF, -12, 12) * .5, .9, dt);
  }
  /* 歌放到哪了、唱到哪一句。整首歌词带时间的一次给全，自己跟着进度走；只有当前一句的，就只显示那一句 */
  const LY = {i: -1, now: '', next: '', k: -1, all: null}; let cover = null;
  function song(g) {
    const M = D.music, r = raw.mPos; D.title = g('title'); D.artist = g('artist'); M.play = g('mPlay') > 0; M.dur = g('mDur') > 0 ? g('mDur') / 1000 : null; M.pos = r && r[1] && r[0] != null ? r[0] / 1000 + (M.play ? (clock() - r[1]) / 1000 : 0) : null; if (M.dur && M.pos > M.dur) M.pos = M.dur;
    const c = g('mPic'); if (!c) cover = null; else if (!cover || cover.id !== c) { const q = cover = {id: c, el: null}, i = typeof Image === 'undefined' ? {} : new Image(); i.onload = () => { q.el = i; }; i.src = '/cover?v=' + encodeURIComponent(c); } M.pic = cover;
    const l = g('lyrics'), one = g('lyric'); if (l && l.length && M.pos != null) { if (LY.src !== l) { LY.src = l; LY.all = l.map(q => q[1]); LY.i = -1; } const p = M.pos * 1000 + 150; let i = LY.i >= 0 && l[LY.i] && l[LY.i][0] <= p ? LY.i : -1; while (i + 1 < l.length && l[i + 1][0] <= p) i++; const a = l[i], b = l[i + 1]; LY.i = i; LY.now = a ? a[1] : ''; LY.next = b ? b[1] : ''; LY.k = a ? Math.max(0, Math.min(1, (p - a[0]) / Math.max(600, Math.min(9000, ((b ? b[0] : a[0] + 5000) - a[0]) * .92)))) : 0; D.lyric = LY; }
    else if (one) { LY.src = LY.all = null; LY.i = 0; LY.now = one; LY.next = ''; LY.k = -1; D.lyric = LY; } else { LY.src = null; D.lyric = null; }
  }
  /* 红绿灯：收到时还剩几秒，之后自己往下数 */
  const TL = {c: '', s: null, dir: null};
  const one = (v, r, o) => { if (!v || !v.c) return null; const s = v.s == null ? null : v.s - (clock() - r[1]) / 1000; if (s != null ? s < -3 : clock() - r[1] > 8000) return null; o.c = ['', 'red', 'green', 'yellow'][v.c] || 'red'; o.s = s == null ? null : Math.max(0, Math.ceil(s)); o.dir = v.d == null ? null : v.d; o.wait = v.w || 0; return o; };
  function lamp(g) { D.light = one(g('light'), raw.light, TL); const l = g('lights'); D.lights = l ? l.map(v => one(v, raw.lights, {})).filter(Boolean) : null; }
  /* ok 是假的：上一张没画成，这次不去要数。一直画不成，外面就等不到，会收掉重开 */
  me.frame = function (ok) {
    if (me.pull && ok !== false) me.pull(); if (me.demoOn) demo();
    const t = performance.now() / 1000, dt = me.step || Math.min(.3, last ? t - last : .016), g = me.get, o = me.old; last = t; D.t = t; D.dt = dt; const now = clock();
    /* 车速：最多断 2 秒，再久就是 -- */
    const s = raw.speed; D.live = now - Math.max(me.link, me.beat) < 6000 || me.demoOn;
    if (s && now - s[1] <= AGE.speed) {
      if (s[1] !== seenAt) { const h = (s[1] - seenAt) / 1000; if (h > 0 && h < .6) { acc = acc * .6 + (s[0] - seenV) / h * .4; acc = Math.max(-45, Math.min(30, acc)); } else acc = 0; seenAt = s[1]; seenV = s[0]; }
      const go = along(now, s[1], s[0], dt); est = estAt ? near(est, go, .04, dt) : go; if (seenV === 0 && (est < .4 || g('gear') === 'P')) est = 0; estAt = t; D.real = est;
      /* 仪表上的车速原厂一秒写四五次，带一位小数，它自己是四舍五入的：还新鲜就照它写。没有它时按公式算；公式在高速上没有验证过，差多少一路照原厂的改（fit） */
      const sh = g('shown'), at = sh == null ? 0 : raw.shown[1]; let f = dash(est) * fit;
      if (at !== shownAt) { shownAt = at; if (sh > 15 && f > 15 && Math.abs(acc) < 4 && now - at < 450) { fit = lim(fit * (1 + (sh / f - 1) * .25), .85, 1.2); f = dash(est) * fit; } }
      D.spdF = f; let n = Math.floor(f + .5);
      if (D.spd != null && Math.abs(f - D.spd) < .62) n = D.spd; if (f > 0 && sh != null && now - at < 450 && (Math.abs(sh - f) < 3 || Math.abs(sh - dash(seenV) * fit) < 3)) n = Math.floor(sh + .5); D.spd = n;
    } else { road = []; D.spd = null; D.real = 0; est = near(est, 0, .3, dt); D.spdF = dash(est); estAt = 0; acc = 0; }
    D.run += D.real / 3.6 * dt; guide(); const p = g('power'); D.pwr = p; D.pwrF = near(D.pwrF, p == null ? 0 : p, .12, dt);
    /* 前后的 g 用车上报的纵向加速度，它停了才由车速算。push 一直由车速算，给车身点头抬头用：车上报的那个带着坡度 */
    if (s && now - seenAt > 500) acc = 0; const gas = g('accel'); D.push = near(D.push, acc / 3.6 / 9.81, .18, dt); D.g[0] = near(D.g[0], gas != null ? gas / 9.81 : acc / 3.6 / 9.81, .18, dt); D.g[1] = near(D.g[1], D.real > 2 ? Math.max(-1, Math.min(1, D.real * D.real / 12.96 * Math.tan(D.wheelDeg * Math.PI / 180) / spec().base / 9.81)) : 0, .15, dt); D.kmh = D.spd == null ? '--' : '' + D.spd;
    /* 合起来多大。左右那一份是按车速和方向盘算的，缺一样就不写数 */
    D.gs = D.spd != null && (D.real <= 2 || g('steer') != null) ? Math.sqrt(D.g[0] * D.g[0] + D.g[1] * D.g[1]) : null;
    /* 挡位 */
    const q = g('gear'); D.gear = q ? q[0] : null; D.gearN = q && q.length > 1 ? +q.slice(1) : 0; D.park = D.gear === 'P'; D.revs = D.gear === 'R';
    D.soc = o('soc'); D.fuel = o('fuel'); D.ev = o('ev'); D.dte = o('dte'); if (D.dte == null) D.dte = o('range'); D.range = D.ev != null && D.dte != null ? D.ev + D.dte : D.dte != null ? D.dte : D.ev; D.odo = o('odo'); trip(o, now); D.faded = !D.live;
    /* 停着时原厂不再写轮速，车速是零就都是零 */
    for (let i = 0; i < 4; i++) { const w = g('w' + i); D.wheel[i] = w != null ? w : D.spd === 0 ? 0 : null; }
    D.volt = g('volt'); D.amp = g('amp'); D.kwh = g('kwh'); D.out = g('outTemp'); D.cabin = g('cabin'); D.water = g('coolant'); D.gearOil = g('gearOil'); temps(t); D.pedal = g('pedal'); D.pedalF = near(D.pedalF, D.pedal || 0, .06, dt); D.throttle = g('throttle'); D.torque = g('torque'); D.eng = g('eng'); spin(dt); D.engOn = D.eng != null ? D.eng > 0 && D.eng < 8 : D.rpm != null ? D.rpm > 300 : null;
    const hy = g('hyb'); D.hyb = hy == null ? null : HYB[hy] || null; const mo = g('mode'); D.modeId = mo; D.mode = mo == null ? null : MODES[mo] || null; D.four = FOUR[g('four')] || null; D.off = mo === 'mud' || mo === 'sand' || mo === 'all' || mo === 'low' || mo === 'rock';
    D.steerHeat = yes('steerHeat'); D.acOn = yes('acOn'); D.acFan = g('acFan'); D.acAuto = yes('acAuto'); D.acComp = yes('acComp'); D.acRearOn = yes('acRearOn'); D.acRearFan = g('acRearFan'); D.avmOn = yes('avmOn'); D.avmView = g('avmView'); D.evLamp = g('evLamp');
    meter(dt); charging(dt);
    /* 车上没报过的那把是 null，不画它。四驱接没接上是 all4，那不是锁 */
    D.lockR = yes('lockR'); D.lockF = yes('lockF'); D.all4 = D.four === '4L' || D.four === '4H'; D.locks = [['前桥锁', D.lockF], ['后桥锁', D.lockR]].filter(q => q[1] != null); D.espOff = yes('espOff'); D.epb = yes('epb');
    for (let i = 0; i < 4; i++) { const y = D.tyre[i], kp = o('tp' + i); y.p = kp == null || kp <= 0 ? null : kp / 100; y.t = o('tt' + i); y.bad = y.p != null && (y.p < spec().tyre[0] || y.p > spec().tyre[1]); y.hot = y.t != null && y.t > 75; }
    /* 门：实际状态和动画用的角度分开 */
    const dr = {doorFL: g('dFL'), doorFR: g('dFR'), doorRL: g('dRL'), doorRR: g('dRR'), tail: g('dT'), hood: g('dH')}; D.anyOpen = false; for (const k in dr) { D.doors[k] = dr[k] > 0; if (dr[k] > 0) D.anyOpen = true; D.open[k] = near(D.open[k], dr[k] > 0 ? 1 : 0, .28, dt); }
    /* 开着的是哪几扇窗，有一扇不知道就是 null；天窗同样 */
    const ws = ['wFL', 'wFR', 'wRL', 'wRR'].map(yes); D.wins = ws.some(v => v == null) ? null : ['左前', '右前', '左后', '右后'].filter((n, i) => ws[i]); D.roof = yes('roof');
    const hs = g('hudSw'), hd0 = g('hudDrv'), hn = g('hudNavi'); D.hudOn = hs == null ? null : hs > 0; D.hudDrv = hd0 == null ? null : hd0 > 0; D.hudNavi = hn == null ? null : hn > 0;
    D.unbelt = yes('belt'); D.lock = yes('lock'); D.ready = yes('ready');
    /* 灯。转向灯跟着日志里的亮灭闪，没有时自己按同样的节拍 */
    const tn = g('turn') || 0; D.turnL = (tn & 2) > 0; D.turnR = (tn & 1) > 0; if (D.turnL || D.turnR) { if (!D.blink0) D.blink0 = t; } else D.blink0 = 0; const bl = raw.blink; D.blink = !D.blink0 ? 0 : bl && now - bl[1] < 600 ? bl[0] : (t - D.blink0) % .71 < .355 ? 1 : 0;
    const L = D.lamp, pos = g('pos') > 0, on = D.live && g('ignition') !== 2, to = {drl: on ? 1 : 0, low: g('low') > 0 ? 1 : 0, high: g('high') > 0 ? 1 : 0, turnL: D.turnL ? D.blink : 0, turnR: D.turnR ? D.blink : 0, tail: pos || g('low') > 0 ? 1 : 0, brake: g('brake') > 0 ? 1 : 0, back: D.revs ? 1 : 0};
    for (const k in to) L[k] = near(L[k], to[k], k[0] === 't' && k[1] === 'u' ? .035 : .06, dt); D.pos = pos; D.braking = g('brake') > 0;
    D.steer = g('steer'); D.steerF = near(D.steerF, D.steer == null ? 0 : D.steer, .10, dt); D.wheelDeg = D.steerF / spec().steer; const pi = g('pitch'), ro = g('roll'); D.pitch = pi; D.roll = ro; D.pitchF = near(D.pitchF, pi || 0, .25, dt); D.rollF = near(D.rollF, ro || 0, .25, dt); D.tilt = pi != null; sway(dt);
    const h = g('heading'); if (h != null) { if (hd == null) hd = h; let e = ((h - hd + 540) % 360) - 180; hd = (hd + e * (1 - Math.exp(-dt / .3)) + 360) % 360; } D.heading = h == null ? null : hd; D.alt = g('altitude');
    const A = D.acc; A.on = yes('acc'); A.set = g('accSet'); A.tja = yes('tja'); D.bsdL = g('bsdL') > 0; D.bsdR = g('bsdR') > 0; D.rear = D.revs ? g('rear') : null;
    const N = D.nav; N.icon = g('navIcon'); N.dist = g('navDist'); N.road = g('navRoad'); N.cur = g('navCur'); N.left = g('navLeft'); N.time = g('navTime'); N.on = N.icon != null && N.dist != null; D.limit = g('limit'); if (!(D.limit > 0)) D.limit = null; N.cam = g('camDist'); D.over = D.limit && D.spd > D.limit;
    N.lanes = g('lanes'); N.then = N.on ? g('navNext') : null; N.exit = g('navExit'); N.round = g('navRound'); N.all = g('navAll'); N.lamps = g('navLamps'); N.eye = g('cam'); N.sapa = g('sapa'); N.tmc = g('tmc'); N.section = g('section'); lamp(g); song(g);
    const w = new Date(Date.now() + (me.skew || 0)); D.clock = ('0' + w.getHours()).slice(-2) + ':' + ('0' + w.getMinutes()).slice(-2); if (N.time != null) { const e = new Date(w.getTime() + N.time * 1000); N.eta = ('0' + e.getHours()).slice(-2) + ':' + ('0' + e.getMinutes()).slice(-2); } else N.eta = g('navEta') /* 车上自带的高德只给这一样 */; D.date = (w.getMonth() + 1) + '月' + w.getDate() + '日'; D.air = D.out != null ? Math.round(D.out) + ' °C' : D.cabin != null ? '车内 ' + Math.round(D.cabin) + '°' : D.date;
    const W = D.warn, stop = D.park ? '' : '，靠边停车'; W.length = 0; const hot = D.temps.filter(q => q.hot && q.lv === 'bad'); if (hot.length) W.push((hot.length > 1 ? '水温、变速箱都过热' : hot[0] === D.temps[0] ? '水温过高' : '变速箱过热') + stop); const nm = {doorFL: '左前门', doorFR: '右前门', doorRL: '左后门', doorRR: '右后门', tail: '尾门', hood: '机盖'}; for (const x in nm) if (D.doors[x]) W.push(nm[x] + '未关');
    ['左前', '右前', '左后', '右后'].forEach((x, i) => { if (D.tyre[i].bad && D.live) W.push(x + '胎压 ' + D.tyre[i].p.toFixed(1)); }); if (D.soc != null && D.soc <= 10 && D.live) W.push('电量低'); if (D.fuel != null && D.fuel <= 10 && D.live) W.push('油量低'); if (D.unbelt && D.real > 5) W.push('安全带未系');
    D.demo = !!me.demoOn || g('demo') > 0; return D;
  };
  /* ---------------------------------------------------------------- 演示：一段六十秒的行程，循环 */
  const put = (k, v) => { fake[k] = [v, clock()]; }, SONG = [[1000, '天刚亮 车窗外有雾'], [6500, '沿着河 一直往西开'], [12000, '城市的灯 留在后视镜'], [18000, '山路弯弯 慢一点也好'], [24500, '风从左边来 云往右边走'], [31000, '前面的路 还有很长'], [37500, '停下来 看一会儿日落'], [44000, '再出发 天边有星光'], [51000, '一路向西 不着急到']];
  me.demo = function (on, scene) { me.demoOn = on; me.scene = scene || ''; for (const k in fake) delete fake[k]; raw = on ? fake : real;
    fit = 1; road = []; shownAt = seenAt = estAt = seenV = est = acc = rpmF = outF = useF = D.pedalF = D.push = 0; rpmOn = mixed = false; parkT = held = chgT = 2; wordT = 0; D.el.word = ''; miss = {rpm: 9, power: 0, output: 0};
    D.spd = D.rpm = null; D.spdF = D.real = D.pwrF = D.blink0 = D.blink = D.lamp.turnL = D.lamp.turnR = 0;
    D.turnL = D.turnR = false;
    if (!on) me.link = linked; };
  function demo() {
    const t = me.at != null ? me.at : me.from ? Date.now() / 1000 - me.from : Date.now() / 1000 % 3600 /* 用钟点，几块屏演示的是同一刻 */, s = me.scene, c = t % 60; me.link = clock();
    /* 4 秒起步，先用电；6 秒发动机点着，巡航时停一阵，再转一阵顺便充电；44 秒松油门，54 秒停下挂 P。park 停着开空调，charge 插着充电，trail 越野 */
    const trail = s === 'trail', rest = s === 'park' || s === 'charge', road = !rest && !trail; let v = rest ? 0 : trail ? 11 + 6 * Math.sin(t / 3) : c < 4 ? 0 : c < 20 ? 86 * (1 - Math.pow(1 - (c - 4) / 16, 2)) : c < 44 ? 86 + 7 * Math.sin(c / 2.4) : 86 * Math.max(0, 1 - (c - 44) / 10); v = Math.max(0, v);
    const cut = road && c >= 44 && c < 54, up = road && c >= 4 && c < 20, stop = rest || road && (c >= 54 || c < 2), push = Math.sin((c - 4) / 16 * Math.PI), wave = Math.sin(t * 1.3); if (me.fix) v = me.fix.speed != null ? me.fix.speed : v;
    const gear = Math.max(1, Math.min(9, Math.ceil(v / 13))), on = (a, b) => lim(Math.min((c - a) / .7, (b - c) / .9), 0, 1), burn = rest || me.fix && me.fix.hyb === 1 ? 0 : trail ? 1 : Math.max(on(6, 23), on(33, 42)), ac = 2.1 + .2 * Math.sin(t / 7);
    const kw = s === 'charge' ? -6.6 : stop ? ac + .5 : up ? 30 + 60 * push : cut ? -42 * Math.min(1, v / 30) : (1 - burn) * (16 + 9 * wave) + burn * (trail ? 9 + 6 * wave : c < 30 ? 2 + 3 * wave : -7 + 2 * wave);
    put('speed', v); put('gear', stop ? 'P' : 'D' + gear); put('power', kw); put('output', stop ? 0 : up ? 12 + 46 * push : cut ? -44 * Math.min(1, v / 30) : 7 + 6 * burn + 5 * wave); put('brake', cut || v === 0 ? 1 : 0);
    put('use', s === 'charge' ? {k: 'charge', kw, ac: 0, low: .4, kwh: 3.21, min: 29, avg: 6.55, soc: 61, gun: 1, full: 98, about: 1} : stop ? {k: 'park', kw, ac, low: .4, kwh: .84, back: 0, min: 35, avg: 1.44, left: 16.5, soc: 74} : {k: 'drive', kw, ac: .8, low: .5, kwh: 9.6, back: 1.72, min: 47, avg: 10.1, soc: 95, km: 42.6, per: 18.5}); put('acOn', s === 'charge' ? 0 : 1); put('acFan', 3);
    put('soc', 71); put('fuel', 63.4); put('ev', 74); put('dte', 533); put('odo', 12681); put('tripKm', Math.floor(426 + (t % 3600) / 9) / 10); put('tripMin', 45 + Math.floor((t % 3600) / 60)); put('tripFuel', 6.8); put('tripV', 52); for (let i = 0; i < 4; i++) put('w' + i, v * (s === 'trail' ? 1 + .07 * Math.sin(t * 1.7 + i * 2) : 1 + (i % 2 ? .004 : -.004) * Math.sin(t / 4))); put('volt', 351); put('amp', s === 'charge' ? -18.8 : 24); put('kwh', 23.8); put('fuelAvg', 5.8); put('fuelNow', v < 1 ? .9 : up ? 14.2 : 6.1); put('fuelIdle', v < 1 ? 1 : 0); put('speedAvg', 44); put('outTemp', s === 'trail' ? -6 : 4); put('cabin', 23); put('coolant', 88); put('gearOil', 74); put('volt12', 13.9);
    put('hyb', 2); put('mode', s === 'trail' ? 'mud' : 'std'); put('four', s === 'trail' ? 3 : 2); put('lockR', s === 'trail' ? 1 : 0); [[238, 24], [236, 25], [241, 22], [240, 23]].forEach((x, i) => { put('tp' + i, x[0]); put('tt' + i, x[1]); });
    put('rpm', burn * Math.max(1150, v * [0, 143, 88, 61, 44, 33, 27, 24, 20, 16][gear])); put('pedal', rest || cut || v === 0 ? 0 : up ? 18 + 26 * push : 14 + 4 * wave); put('throttle', burn ? 22 + 6 * wave : 0); put('torque', burn ? 120 + 40 * Math.sin(t * 1.1) : 0);
    put('eng', burn ? 2 : 0); put('pos', 1); put('low', rest ? 0 : 1); put('high', 0); put('turn', !rest && c > 31 && c < 36 ? 1 : 0); put('steer', s === 'trail' ? 60 * Math.sin(t / 2) : 10 * Math.sin(t / 4)); put('ignition', 4); put('ready', 1); put('heading', (312 + 14 * Math.sin(t / 9) + 360) % 360); put('altitude', s === 'trail' ? 2846 : 46);
    put('pitch', s === 'trail' ? 11 * Math.sin(t / 2.6) + 3 : 1.2 * Math.sin(t / 5)); put('roll', s === 'trail' ? 8 * Math.sin(t / 2.1 + 1) : .8 * Math.sin(t / 4));
    if (road) { put('acc', c > 22 && c < 44 ? 1 : 0); put('accSet', 85);
      put('navIcon', c < 36 ? 3 : 2); put('navDist', Math.max(20, 900 - (c % 36) * 24)); put('navRoad', c < 36 ? '北四环西路' : '学院路'); put('navCur', '中关村大街'); put('navLeft', 12400 - c * 20); put('navTime', 1260 - c); put('limit', 80); put('navAll', 15600); put('navLamps', 7); put('navNext', c < 36 ? {i: 2, d: 620, r: '学院路'} : {i: 8, d: 1500, r: '成府路'}); if (c > 14 && c < 34) put('cam', {d: Math.max(0, (34 - c) * 45), k: 0, v: 80}); else delete fake.cam; put('sapa', {d: 5200 - c * 20, k: 0, n: '清河服务区'}); put('tmc', [[10, 3200 + c * 20], [1, 4200], [2, 900], [3, 700], [1, 5200 - c * 20], [2, 600], [1, 800]]); if (c > 20 && c < 40) put('section', {d: (40 - c) * 60, a: 78, v: 80}); else delete fake.section;
      const m = c % 36, far = 900 - m * 24; if (far < 420) put('lanes', [{d: 'l'}, {d: 's'}, {d: 'sr', ok: true, h: 'r'}, {d: 'r', ok: true}]); else delete fake.lanes; if (c > 38) { const s = 40 - (c - 38) * 1.4; put('light', {c: s > 18 ? 1 : 2, s: s > 18 ? s - 18 : s, d: 1}); } else delete fake.light; }
    if (!fake.lyrics) { fake.title = ['一路向西', clock()]; fake.artist = ['演示歌曲', clock()]; fake.mPlay = [1, clock()]; fake.mDur = [60000, clock()]; fake.lyrics = [SONG, clock()]; } fake.mPos = [c * 1000, clock()];
    if (s === 'park' && me.fix && me.fix.open) for (const k in me.fix.open) put(k, me.fix.open[k]); if (me.fix) for (const k in me.fix) if (k !== 'open' && k !== 'speed') put(k, me.fix[k]);
  }
  return me;
})();
