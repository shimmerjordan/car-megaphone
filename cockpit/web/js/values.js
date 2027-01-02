/* 车上读到的数据，一项一行：名字、现在是多少、多久以前的。上车核对哪一项对、哪一项没有，看这一页。
   Values.html() 画出来，Values.tick() 只改数字，每秒几次。表里没写到的也列在最后。
   键写成 use.kw 的，是 use 那一组数里的 kw。名字会变的写成函数。
   Values.feed() 收车机说的每个数从哪几处来，写在时间前面：只有一处的写是哪，两处对不上的标出来。 */
'use strict';
const Values = (function () {
  const on = ['关', '开'], door = ['关着', '开着'], ok = ['没有', '有'], M = 1e3;
  /* 高德的转向编号 */
  const TURN = {1: '沿路行驶', 2: '左转', 3: '右转', 4: '左前方', 5: '右前方', 6: '左后方', 7: '右后方', 8: '左掉头', 9: '直行', 10: '途经点', 11: '进入环岛', 12: '驶出环岛', 13: '服务区', 14: '收费站', 15: '目的地', 16: '隧道', 17: '进入环岛', 18: '驶出环岛', 19: '右掉头', 20: '直行', 21: '环岛左转', 22: '环岛右转', 23: '环岛直行', 24: '环岛掉头', 25: '环岛左转', 26: '环岛右转', 27: '环岛直行', 28: '环岛掉头', 65: '靠左', 66: '靠右'};
  const time = v => v >= 3600 ? Math.floor(v / 3600) + ' 小时 ' + Math.round(v % 3600 / 60) + ' 分' : Math.floor(v / 60) + ' 分 ' + Math.round(v % 60) + ' 秒';
  const mode = v => ({std: '标准', '4h': '标准四驱', snow: '雪地', mud: '泥地', sand: '沙地', low: '4L 低速'}[v] || v);
  const FLOW = {none: '没有', ev: '电池在驱动', charge: '停着充电', idle: '发动机怠速', back: '回收', engine: '发动机在带车'};
  const SPENT = {drive: '这次行驶用了', charge: '这次充进'};
  /* [键, 名字, 单位 | 几个字 | 函数, 几位小数] */
  const SETS = [
    ['行驶', [['ignition', '电源', ['--', '锁车', '关', '附件', '通电', '启动']], ['speed', '实际车速', 'km/h', 1], ['shown', '仪表车速', 'km/h'], ['gear', '挡位'], ['mode', '驾驶模式', mode], ['modeAsk', '正要换成', mode], ['four', '四驱', v => ({2: '2H', 3: '4H', 4: '4L'}[v] || v)], ['fourLow', '低速四驱', on], ['lockR', '后桥锁', ['没锁', '锁着']], ['lockF', '前桥锁', ['没锁', '锁着']], ['crawl', '蠕行', on], ['tank', '坦克转弯', on], ['steer', '方向盘', v => Math.abs(v).toFixed(1) + '° ' + (v > 0 ? '往左' : v < 0 ? '往右' : '')], ['accel', '前后加速度', 'm/s²', 2], ['accelY', '左右加速度', 'm/s²', 2], ['brake', '刹车', ['松开', '踩着']], ['epb', '手刹', ['松开', '拉着']], ['espOff', '车身稳定', ['开', '关了']], ['acc', '自适应巡航', on], ['accSet', '巡航车速', 'km/h'], ['tja', '车道居中', on], ['sign', '限速牌', 'km/h']]],
    ['发动机和电', [['ready', '可以行驶', ['没有', '亮着']], ['rpm', '转速', 'rpm'], ['pedal', '油门踏板', '%', 1], ['throttle', '节气门', '%', 1], ['torque', '扭矩', 'N·m'], ['eng', '发动机', v => v > 0 && v < 8 ? '转着' : '停着'], ['hyb', '动力模式', ['混动', '纯电', '智能']], ['output', '能量输出', '%'], ['power', '电功率', 'kW', 1], ['volt', '电池电压', 'V', 1], ['amp', '电池电流', 'A', 1], ['flow', '能量流向', v => FLOW[v] || v], ['regen', '回收强弱', v => '原始数 ' + v], ['evLamp', 'EV 灯', ['灭', '亮']]]],
    ['油、电、里程', [['fuel', '油量', '%', 1], ['soc', '电量', '%', 1], ['range', '燃油续航', 'km'], ['ev', '纯电续航', 'km'], ['kwh', '电池里还有', 'kWh', 1], ['volt12', '小电瓶电压', 'V', 1], ['odo', '总里程', 'km'], ['tripKm', '本次里程', 'km', 1], ['tripMin', '本次用时', v => time(v * 60)], ['tripV', '本次均速', 'km/h'], ['tripFuel', '本次油耗', 'L/100 km', 1], ['fuelAvg', '长期油耗', 'L/100 km', 1], ['speedAvg', '长期均速', 'km/h'], ['fuelNow', '现在油耗', () => { const v = Live.get('fuelNow'); return v == null ? null : v.toFixed(1) + (Live.get('fuelIdle') > 0 ? ' L/h' : ' L/100 km'); }]]],
    ['用电', [['use.kw', '现在用电', 'kW', 2], ['use.ac', '空调功率', 'kW', 2], ['use.low', '低压电器功率', 'kW', 2], ['use.out', '对外放电功率', 'kW', 2], ['use.kwh', () => SPENT[(Live.get('use') || {}).k] || '这次停车用了', 'kWh', 2], ['use.back', '充回来', 'kWh', 2], ['use.min', '测了多久', v => v < 60 ? v + ' 分' : time(v * 60)], ['use.avg', '平均', 'kW', 2], ['use.left', '还能用多久', '小时', 1], ['use.per', '百公里电耗', 'kWh', 1]]],
    ['车自己记的用电（上电以来）', [['acKwh', '空调', 'kWh', 2], ['lowKwh', '低压电器', 'kWh', 2], ['outKwh', '对外放电', 'kWh', 2]]],
    ['充电', [['plug', '慢充枪', ['没插', '插着']], ['chgState', '充电状态', v => ({1: '正在充', 3: '充完或停了'}[v] || '编号 ' + v)], ['chgPower', '充电功率', 'kW', 1], ['chgAmp', '充电电流', 'A', 1], ['chgHour', '充满还要', '小时'], ['chgMin', '充满还要', '分']]],
    ['温度和气压', [['coolant', '水温', '°C'], ['gearOil', '变速箱油温', '°C'], ['outTemp', '车外温度', '°C', 1], ['cabin', '车内温度', '°C', 1], ['baro', '气压', 'kPa', 1]]],
    ['车轮', [['w', '轮速', 'km/h', 1], ['tp', '胎压', v => (v / 100).toFixed(2) + ' bar'], ['tt', '胎温', '°C']].reduce((l, q) => l.concat(['左前', '右前', '左后', '右后'].map((n, i) => [q[0] + i, n + q[1], q[2], q[3]])), [])],
    ['车门和灯', [['dFL', '左前门', door], ['dFR', '右前门', door], ['dRL', '左后门', door], ['dRR', '右后门', door], ['dT', '尾门', door], ['dH', '机盖', door], ['wFL', '左前窗', door], ['wFR', '右前窗', door], ['wRL', '左后窗', door], ['wRR', '右后窗', door], ['roof', '天窗', door], ['belt', '主驾安全带', ['系好', '没系']], ['lock', '车锁', ['开着', '锁着']], ['turn', '转向灯', ['关', '右', '左', '双闪']], ['pos', '示廓灯', on], ['low', '近光', on], ['high', '远光', on]]],
    ['空调和 HUD', [['acOn', '前排空调', on], ['acFan', '风量', '挡'], ['acAuto', '自动', on], ['acComp', '压缩机', on], ['acSync', '温度同步', on], ['acRearOn', '后排空调', on], ['acRearFan', '后排风量', '挡'], ['acRearAuto', '后排自动', on], ['steerHeat', '方向盘加热', on], ['hudSw', 'HUD', on], ['hudFw', '原厂 HUD', ['全部显示', '只有车速和限速']]]],
    ['周围和姿态', [['bsdL', '左盲区', ok], ['bsdR', '右盲区', ok], ['rear', '倒车时后方', 'cm'], ['avmOn', '360 影像', on], ['pitch', '坡度', '°', 1], ['roll', '侧倾', '°', 1], ['heading', '方向', '°'], ['altitude', '海拔', 'm'], ['sats', '卫星', '颗']]],
    ['导航和音乐', [['navIcon', '转向', v => TURN[v] || '编号 ' + v], ['navDist', '离转向', 'm'], ['navLeft', '剩余路程', v => (v / M).toFixed(1) + ' km'], ['navTime', '剩余时间', time], ['limit', '限速', 'km/h'], ['camDist', '离电子眼', 'm'], ['light', '红绿灯', v => (['', '红', '绿', '黄'][v.c] || '') + (v.s == null ? '' : ' ' + Math.round(v.s) + ' 秒')], ['lanes', '车道', v => v.length + ' 条'], ['mapOn', '自带的高德', ['没在导航', '在导航']], ['mapEta', '自带的几点到', v => { const on = Live.get('mapOn'); return on == null ? null : on > 0 ? [v / 60, v % 60].map(q => ('0' + Math.floor(q)).slice(-2)).join(':') : '没在导航'; }], ['title', '歌名'], ['mPos', '放到', v => time(v / M)], ['lyrics', '整首歌词', v => v.length + ' 句']]]
  ];
  /* 不用列的：路名是隐私，其余是别的项已经说过的 */
  const SKIP = {}, known = {}; 'use steps tgt lane navRoad navCur navNext navAll navEta navExit navRound navLamps cam sapa section artist mPic mDur mPlay lyric lights blink fuelIdle tmc demo avmView trip tripT hudDrv hudNavi lag why lever gearNo steerAbs steerSide lampL lampR steerHeatReq'.split(' ').forEach(k => { SKIP[k] = 1; }); for (const s of SETS) for (const q of s[1]) known[q[0]] = 1;
  const say = (q, v) => { if (v == null) return '--'; const f = q[2]; if (typeof f === 'function') { const t = f(v); return t == null ? '--' : '' + t; } if (Array.isArray(f)) return f[+v] == null ? '' + v : f[+v]; if (typeof v === 'number') return v.toFixed(q[3] || 0).replace(/^-(0(\.0+)?)$/, '$1') + (f ? (f === '°' ? '' : ' ') + f : ''); return typeof v === 'string' ? v : JSON.stringify(v).slice(0, 40); };
  const since = ms => { const s = Math.max(0, ms / 1000); return s < 2 ? '刚刚' : s < 90 ? Math.round(s) + ' 秒前' : s < 5400 ? Math.round(s / 60) + ' 分钟前' : Math.round(s / 3600) + ' 小时前'; }, ago = r => since(Live.now() - r[1]);
  /* 总线上的那几项没有数时，车机那边说得出原因 */
  const why = k => { const r = Live.raw.why; return r && r[0] && r[0][k]; };

  /* ---- 从哪几处来。src 是 {名字: {k, name, unit, from: [一条规则一个]}}，合起来算的看它用到的那几样 */
  let src = {}, srcNow = 0, srcAt = 0, mark = ''; const PARTS = {gear: ['lever', 'gearNo'], steer: ['steerAbs', 'steerSide'], power: ['volt', 'amp'], turn: ['lampL', 'lampR']};
  const SUB = {lever: [0, '换挡杆'], gearNo: [0, '第几挡'], steerAbs: [0, '转了多少', '°', 1], steerSide: [0, '往哪边', v => v > 0 ? '往左' : '往右'], lampL: [0, '左边灯泡', ['灭', '亮']], lampR: [0, '右边灯泡', ['灭', '亮']]};
  const from = k => (PARTS[k] || [k]).map(w => src[w]).filter(Boolean), heard = w => w.from.filter(q => q.n > 0), all = k => from(k).reduce((l, w) => l.concat(heard(w)), []);
  /* 二十次里有一次以上不一样，才算对不上：一边先变、一边后变也会差一两次 */
  const clash = q => q.off > 2 && q.off * 20 > q.same, sure = q => !q.try && !q.old;
  /* 没收到 none，只有没核对过的 try，对不上 off，没事是空的 */
  function state(k) { const l = from(k); if (!l.length) return Live.get(k.split('.')[0]) == null ? 'none' : ''; if (l.some(w => !heard(w).length)) return 'none'; if (l.some(w => heard(w).every(q => q.try))) return 'try'; return all(k).some(q => !q.try && clash(q)) ? 'off' : ''; }
  /* 正用着的是哪一处，和它对得上的又有哪几处 */
  const where = k => { const l = []; for (const q of all(k)) if (q.use || sure(q) && q.same > 2 && !clash(q)) { const t = q.at.split(' ')[0]; if (l.indexOf(t) < 0) l.push(t); } return l.join('+'); };
  const entry = k => find[k] || SUB[k] || (src[k] ? [k, src[k].name, src[k].yes ? ['否', '是'] : src[k].unit, src[k].unit === '%' || src[k].unit === 'kW' ? 1 : 0] : [k, k]);
  /* 不是车上直接读的，说明白是哪来的 */
  const HOW = [[/^use/, '用电池的电压、电流和车自己记的用电算出来的'], [/^(pitch|roll)$/, '车机自己的重力感应器量的'], [/^(heading|altitude|sats)$/, '车机的卫星定位'], [/^(nav|limit|cam|light|lanes)/, '高德地图发来的'], [/^(title|m[A-Z]|lyric)/, '播放器给的']];

  const rest = () => Object.keys(Live.raw).concat(Object.keys(src)).filter((k, i, l) => !known[k] && !SKIP[k] && l.indexOf(k) === i).sort(), name = q => typeof q[1] === 'function' ? q[1]() : q[1], one = q => '<button class=val data-do=val data-v="' + Sheet.esc(q[0]) + '"><div class="d cut">' + Sheet.esc(name(q)) + '</div><div class="t cut"></div><div class="d cut"></div></button>';
  const box = (t, l) => l.length ? '<div class=sub>' + t + '</div><div class=now>' + l.map(one).join('') + '</div>' : '', find = {}; for (const s of SETS) for (const q of s[1]) find[q[0]] = q;
  const keys = () => Object.keys(find).concat(rest()), has = () => Object.keys(src).length > 0;
  const me = {
    see: '', from, clash,
    /* 现在显示的和最后收到的不是一回事时说一句：发动机停着，转速照它说是 0，节气门没有 */
    now: k => { const t = why(k), v = Live.get(k); return !t ? '' : v == null ? '现在没有：' + t : '现在显示 ' + say(entry(k), v) + '：' + t; },
    feed(r) { src = {}; for (const w of r.list || []) src[w.k] = w; srcNow = r.now; srcAt = performance.now(); mark = keys().map(k => k + state(k)).join(); },
    /* 哪几样的状况变了，要重新画 */
    stamp: () => mark,
    title: k => name(entry(k)), how: k => { const h = HOW.filter(q => q[0].test(k))[0]; return h ? h[1] + '。' : '这份车型配置里没有写它从哪来。'; },
    tell: (w, q) => q.n ? q.v == null ? '说没有这个数' : say(entry(w.k), q.v) : '没有收到', when: q => !q.n ? '' : q.old ? '旧日志' : since(srcNow - q.t + performance.now() - srcAt),
    html() {
      const n = {try: 0, off: 0, none: 0}, see = has() ? me.see : ''; if (has()) for (const k of keys()) { const t = state(k); if (t) n[t]++; } const pick = q => !see || state(q[0]) === see, l = rest().map(entry).filter(pick);
      const h = SETS.map(s => box(s[0], s[1].filter(pick))).join('') + box('别的', l);
      return (has() ? '<div class=seg>' + [['', '全部'], ['try', '待核对 ' + n.try], ['off', '对不上 ' + n.off], ['none', '没收到 ' + n.none]].map(q => '<button data-do=valSee data-v="' + q[0] + '"' + (see === q[0] ? ' class=cur' : '') + '>' + q[1] + '</button>').join('') + '</div>' : '') + (h || '<p class=para>没有</p>');
    },
    tick(host) {
      for (const e of host.querySelectorAll('.val')) {
        const k = e.dataset.v, p = k.split('.'), q = entry(k), r = Live.raw[p[0]], got = Live.get(p[0]), v = p[1] && got ? got[p[1]] : got, s = has() ? state(k) : '', b = e.children; let t = say(q, v), a = '';
        if (v != null) { const w = s === 'off' ? '对不上' : why(k) ? '' : where(k), g = why(k) || ago(r); a = g === '刚刚' && w.indexOf('+') > 0 ? w : (w ? w + ' ' : '') + g; }
        else if (s === 'try') { const w = all(k)[0]; t = PARTS[k] ? '--' : me.tell(src[k], w); a = '待核对 ' + me.when(w); }
        else a = why(k) || (got != null ? '现在没有' : r && r[1] ? '断了，' + ago(r) : '没有收到');
        const n = name(q), c = 'val' + (v == null ? ' off' : '') + (s === 'try' || s === 'off' ? ' hot' : ''); if (b[0].textContent !== n) b[0].textContent = n; if (b[1].textContent !== t) b[1].textContent = t; if (b[2].textContent !== a) b[2].textContent = a; if (e.className !== c) e.className = c;
      }
    }
  };
  return me;
})();
