/* “设置”页：左边九项，右边是选中那一项。有的还能再进一层，标题旁边有“返回”。
   PAGES 里一项一个：[图标, 名字, 列表上的一句话, 标题下面的一句话, 内容, 底下的按钮]，都是函数，照 S 算出来。 */
'use strict';
const D = Live.D;
window.liveData = Live;
/* at 选中哪一项；deep 再进去的那一层：spec 车型配置，vals 车上读到的数据 */
let at = (/[?&]at=(\w+)/.exec(location.search) || [])[1] || 'data', deep = '';
$('#page').innerHTML = '<div class="list tight"></div><section class=detail><div class=top></div><div class=body><div class=turn></div><div class=scroll></div></div><div class=foot></div></section>';

/* 来源后面的按钮：“断开”是好好连着的，不算要处理 */
const broken = q => !!q.action && q.action !== '断开';
const srcRow = (n, title, note) => { const q = source(n); return q ? row(title || n, note || q.state, q.action ? btn(esc(q.action), 'mend', n, broken(q) ? 'hi' : '') : '') : ''; };
const heat = () => S.steerHeat || {};
const heatText = h => h.busy ? '正在切换' : h.on === true ? '开着' : h.on === false ? '关着' : '不知道开没开';
/* 手机连接归鸣野管，这里也放一份。不在鸣野里打开的没有这一项 */
const phone = v => Mega.phoneDo(v || '').then(draw);
const shownOn = () => S.outs.filter(o => o.state === 'on' || o.state === 'trial').map(o => o.id === 'hud' ? 'HUD' : '仪表');

// ------------------------------------------------------------------ 每一项

const PAGES = {
  data: ['pulse', '车辆数据', () => S.qnx ? '已连接' : '没有连接', () => '只读，不改车上的任何东西', () => {
    const q = source('实车数据'), bus = source('车内总线'), key = source('车机适配服务'), sp = S.spec, tilt = source('姿态');
    return (S.demo ? row('现在显示的是演示数据', '不是车上的', btn('关掉', 'demo', '', 'hi')) : '')
      + row('实车数据', S.qnx ? q ? q.state : '' : '没有连接，仪表上没有车速', S.qnx ? '' : btn('连接', 'qnx', '', 'hi'))
      + (sp ? row('车型配置', sp.name + (sp.fits ? sp.checked ? '' : '，这一版车机系统还没有人核对过' : '，不是给这种车机的'), '', 'spec') : '')
      + (S.bus == null ? '' : row('读转速、油门和水温', S.bus && bus ? bus.state : '车上有异常就关掉它', (S.bus && bus && bus.action ? btn(esc(bus.action), 'mend', '车内总线') : '') + sw('bus', S.bus, 'flip')))
      + (S.keys == null ? '' : row('读车窗、天窗和车外温度', S.keys && key ? key.state : '车上有异常就关掉它', (S.keys && key && key.action ? btn(esc(key.action), 'mend', '车机适配服务') : '') + sw('keys', S.keys, 'flip')))
      + srcRow('定位', '方向和海拔') + (tilt ? srcRow('姿态', '坡度和侧倾') : '')
      + row('车上读到的数据', '每一项现在是多少、从哪读的', '', 'vals');
  }],
  cast: ['cast', '投屏', () => shownOn().join('、') || '没有投', () => '画面投到仪表和 HUD', () => row('开机自动投屏', '自己收回过的不投', sw('auto', S.auto, 'flip'))
    + S.outs.map(o => { const q = S.screens.filter(x => x.id === o.pick)[0], n = o.id === 'hud' ? 'HUD ' : '仪表'; return row(n + '用哪块屏', q ? '屏 ' + q.id + '，' + q.w + '×' + q.h : '没有找到', S.screens.length ? btn('换一块', 'screen', o.id) : ''); }).join('')
    + (S.draw != null ? row('画法', '画面不正常才换，下次投屏生效', seg('draw', S.draw, [['', '自动'], ['soft', '兼容'], ['old', '旧版']], 'drawBy')) : '')
    + row('视频换一种放法', '视频在放，仪表上却看不到时再打开', sw('videoOld', S.set.videoOld))
    + row('恢复原厂画面', '收回仪表和 HUD，清掉残影', btn('恢复', 'restoreAll'))],
  nav: ['way', '导航和音乐', () => { const q = source('高德'); return q ? q.state : '没有在导航'; }, () => '路口、红绿灯、歌名和歌词', () => {
    const am = source('高德'), mu = source('音乐'), g = S.song || {};
    return row('高德地图', am ? am.state : '等高德地图车机版开始导航', btn('说明', 'navInfo')) + row('歌名和歌词', mu ? mu.state : '还没有播放', mu && mu.action ? btn(esc(mu.action), 'mend', '音乐', 'hi') : '')
      + row('联网找歌词', g.online && g.last || lyricNote(), sw('lrc', g.online, 'flip'));
  }],
  car: ['car', '我的车', () => carName(S.set.car), () => '仪表、HUD 和面板上的三维车', carPage],
  heat: ['wheel', '方向盘加热', () => heat().service ? heatText(heat()) : '要先打开', () => '替你点一下空调画面里的按钮', () => {
    const h = heat(), off = h.busy || !h.linked;
    return h.service ? row(heatText(h), h.msg || (!h.linked ? '实车数据没连上' : h.on == null ? '点一下就知道了' : '挂 P 挡停稳时能用'), (h.on === false ? '' : btn('关掉', 'heat', '', '', off)) + (h.on === true ? '' : btn('打开', 'heat', '1', 'hi', off)))
      + row('找不到按钮？', '打开空调画面再点它，然后上报问题', btn('记下来', 'heatDump'))
      : row('要先打开“无障碍”', '鸣野靠它找到空调画面里的加热按钮。在系统设置里把“鸣野”打开', btn('去打开', 'heatOpen', '', 'hi'));
  }],
  media: ['pic', '图片和视频', () => (S.media || []).length ? S.media.length + ' 个' : '还没有', () => '在仪表上轮着放', mediaList],
  files: ['file', '文件', () => { const r = Box.roots.filter(q => q.id === 'disk')[0]; return r && r.all > 0 ? '剩 ' + size(r.free) : '车机里的文件'; }, filesTitle, filesPage, filesBar],
  phone: ['phone', '手机', () => { const p = Mega.phone(); return p.peer || (p.on ? '没有手机连接' : '不允许'); }, () => '手机和车机要在同一个热点或 Wi-Fi 下', () => {
    const p = Mega.phone();
    return row('允许手机连接', '用手机喊话、传文件、看摄像头', sw(p.on ? 'off' : 'on', p.on, 'phone'))
      + (p.on ? row('当前连接', p.peer ? p.peer + (p.open ? '，麦克风常开' : '') : '没有手机连接', p.peer ? btn('断开', 'phone', 'kick') : '') : '')
      + row('安装手机端', '扫码下载', btn('显示二维码', 'phone', 'qr', 'hi')) + row('网页传文件', '不装手机端也能传音效和歌', btn('显示二维码', 'phone', 'in'))
      + p.list.map(q => row(q.name, '已允许，自动连接', btn('移除', 'phone', 'forget:' + q.id))).join('');
  }],
  check: ['find', '诊断', () => { const n = S.sources.filter(broken).length; return S.safe ? '安全模式' : S.demo ? '正在演示' : n ? n + ' 项要处理' : '数据来源、测快慢'; }, () => '哪里不对，先看这里', () => {
    const b = S.bench || {}, l = (b.rows || []).filter(q => q.fps != null), bad = l.filter(q => q.fps < 45).map(q => q.name);
    const note = b.on ? '正在测“' + b.name + '”，第 ' + (b.done + 1) + ' 个，一共 ' + b.of + ' 个' : l.length ? (bad.length ? '跟不上的：' + bad.join('、') : '都跟得上') + '。' + b.when.slice(0, 11) + ' 测的' : '停好车、投着仪表的时候测，一共两分钟左右';
    return (S.safe ? row('正在安全模式', SAFE, btn('解除', 'safeOff', '', 'hi')) : '')
      + (Mega && Mega.tell && Mega.tell() ? row('上报问题', '连同日志发给作者', '', 'page', 'bug') : '')
      + row('测画面快慢', note, btn(b.on ? '停下' : '开始', 'bench', b.on ? '' : '1'))
      + (l.length ? '<div class=now>' + l.map(q => '<div><div class=d>' + esc(q.name) + '</div><div class=t>' + Math.round(q.fps) + ' 帧' + (q.fps < 45 ? '，卡' : '') + '</div></div>').join('') + '</div>' : '')
      + row('演示数据', '没连上车也能看效果，开动以后自己关', seg('demo', S.set.demo || '', [['', '关'], ['drive', '行驶'], ['trail', '越野'], ['park', '停车']], 'demo'))
      + sub('数据来源') + S.sources.map(q => srcRow(q.name)).join('')
      + row('采集工具', '帮忙适配新车型时用', '', 'tools');
  }]
};
/* 再进去的一层：[标题, 一句话, 内容, 底下的按钮] */
const DEEP = {spec: ['车型配置', () => '写着车上哪个数是什么。每款车不一样，用错了数会不对', specPage], vals: ['车上读到的数据', () => S.demo ? '现在放的是演示数据，不是车上的' : '点一项，看它从哪读的', () => Values.html()]};

function paint() {
  put($('.list'), Object.keys(PAGES).filter(k => k !== 'phone' || Mega).map(k => { const q = PAGES[k]; return '<button class="item' + (k === at ? ' cur' : '') + '" data-do=at data-v=' + k + '><span class=ic>' + svg(q[0]) + '</span><div><div class=t>' + q[1] + '</div><div class="d cut">' + esc(q[2]()) + '</div></div></button>'; }).join(''));
  const q = deep ? DEEP[deep] : PAGES[at].slice(1, 2).concat(PAGES[at].slice(3)), car = at === 'car' && !deep;
  put($('.top'), '<div><h1>' + esc(q[0]) + '</h1><p>' + esc(q[1]()) + '</p></div>' + (deep ? btn('返回', 'up') : ''));
  dress($('.detail'), 'detail' + (car ? ' split' : ''));
  if (!busy) put($('.scroll'), q[2]());
  put($('.detail>.foot'), q[3] ? q[3]() : '');
  if (deep === 'vals') Values.tick($('.scroll'));
  spin(car); filesTick(); specHint();
}
function go(k, d) { at = k; deep = d || ''; $('.scroll').scrollTop = 0; $('.scroll').h = ''; if (k === 'car') carList(); if (k === 'phone') phone(); if (k === 'files' && !d) filesIn(); if (d === 'spec') specIn(); if (d === 'vals') wake(); draw(); $('.scroll').scrollTop = 0; }

// ------------------------------------------------------------------ 我的车

const CARS = ['tank400', 'suv'], tplOf = {};
let MINE = [], rig = null;
for (const id of CARS) fetch('/web/models/' + id + '/template.json').then(r => r.json()).then(t => { tplOf[id] = t; draw(); }).catch(() => 0);
const carName = id => tplOf[id] && tplOf[id].name || (id && id.slice(0, 3) === 'my.' ? id.slice(3) : id || '');
const carList = () => call({act: 'cars'}).then(r => { MINE = r.cars || []; for (const c of MINE) tplOf['my.' + c.id] = c; draw(); }, () => 0);
/* 改装件：车型自己写着有哪些，[[字母, 名字], …]。装了哪些是一串字母 */
const mods = s => (tplOf[s.car] || {}).mods || [], has = (s, k) => (s.mods || '').indexOf(k) >= 0;

/* 三维车要用的几个脚本大，第一次打开“我的车”才去拿 */
const script = l => l.reduce((p, n) => p.then(() => new Promise((ok, no) => { const e = document.createElement('script'); e.src = 'js/' + n + '.js'; e.onload = ok; e.onerror = no; document.body.appendChild(e); })), Promise.resolve());
function spin(on) {
  if (on && !spin.load) { spin.load = true; script(['gl', 'car3d', 'wrap', 'rig']).then(() => { rig = Rig($('.turn')); draw(); }, () => say('三维车没有打开')); }
  if (rig) { rig.set(S.set); rig.show(on && !document.hidden); if (on) wake(); }
}

const hood = () => S.set.wrapHow === 'hood', far = (a, b) => v => way(a, b)(Math.round(v * 100));
Object.assign(LVL, {wrapSize: {text: pct}, wrapX: {text: v => far(hood() ? '左' : '前', hood() ? '右' : '后')(v)}, wrapY: {text: v => far(hood() ? '后' : '上', hood() ? '前' : '下')(v)}});
window.sliding = k => { if (rig) { rig.set(S.set); if (k.slice(0, 4) === 'wrap') rig.wrapSee(S.set.wrapHow); } };
function carPage() {
  const s = S.set, skin = s.wrapSkin || '', on = !!(s.wrap || skin), h = s.wrapHow || 'full', l = mods(s);
  const tile = (v, name, src, cur) => '<button data-do=skin data-v="' + v + '"' + (cur ? ' class=cur' : '') + '>' + (src ? '<img src="' + src + '" alt="">' : '<i></i>') + '<div class="t cut">' + name + '</div></button>';
  return sub('车身颜色') + '<div class=dots>' + names('paint').map(q => '<button data-do=paint data-v="' + q[0] + '"' + ((s.paint || '') === q[0] ? ' class=cur' : '') + '><i style="background:' + (q[0] || 'linear-gradient(135deg,#f1f2f3 50%,#33383d 50%)') + '"></i>' + (q[0] ? q[1] : '原色') + '</button>').join('') + '</div>'
    + sub('车衣') + '<div class="looks skins">' + tile('', '不贴', '', !on) + names('wrapSkin').filter(q => q[0]).map(q => tile(q[0], q[1], '/web/art/thumb/skin-' + q[0] + '.webp', skin === q[0])).join('') + tile('my', '自己的图片', s.wrap ? '/wrap?v=' + s.wrap : '', !skin && !!s.wrap) + '</div>'
    + (on ? opt('贴在哪', seg('wrapHow', h, names('wrapHow'), 'wrapHow')) + '<div class="opt lvls">' + lvl('wrapSize', '大小', .3, 3, .05, s.wrapSize || 1) + (h === 'tile' ? '' : lvl('wrapX', h === 'hood' ? '左右' : '前后', -1, 1, .02, s.wrapX || 0) + lvl('wrapY', h === 'hood' ? '前后' : '上下', -1, 1, .02, s.wrapY || 0)) + '</div>'
      + (h === 'full' || h === 'door' ? row('两边对称', '图里有字就别开，右边的字会反', sw('wrapFlip', !!s.wrapFlip)) : '') + (!skin && s.wrap ? row('换一张图片', '', '', 'pickWrap') : '') : '')
    + (l.length ? sub('改装件') + '<div class="pick c3">' + l.map(q => '<button data-do=mod data-v=' + q[0] + (has(s, q[0]) ? ' class=cur' : '') + '>' + q[1] + '</button>').join('') + '</div><div class=two>' + btn('全装上', 'mod', 'all', '', l.every(q => has(s, q[0]))) + btn('全拆掉', 'mod', 'none', '', !s.mods) + '</div>' : '')
    + sub('车模') + CARS.concat(MINE.map(c => 'my.' + c.id)).map(id => row(carName(id), (tplOf[id] || {}).credit || (id.slice(0, 3) === 'my.' ? '自己导入的' : ''), (id.slice(0, 3) === 'my.' ? btn('删除', 'carDrop', id.slice(3)) : '') + (s.car === id ? '<span class=use>正在用</span>' : btn('使用', 'carUse', id)))).join('')
    + row('导入车模', '电脑上做好的 .car 文件，放进车机的 Download', btn('查找', 'carFiles'));
}
function carFiles() {
  call({act: 'carFiles'}).then(r => {
    const l = r.files || []; if (!l.length) return ask('没有找到', '把 .car 文件放进车机的 Download 文件夹再来。', [['知道了', null, 'hi']], null);
    Sheet.open({id: 'carFiles', title: '导入哪一个？', html: () => l.slice(0, 40).map((f, i) => row(f.name, '', '', 'one', '' + i)).join(''), on: {one: v => { Sheet.close('carFiles'); run({act: 'takeCar', path: l[+v].path}, '已导入').then(carList); }}});
  }, e => say(e.error));
}

// ------------------------------------------------------------------ 点了什么

Object.assign(DO, {
  at: v => go(v), spec: () => go('data', 'spec'), vals: () => go('data', 'vals'), up: () => go(at),
  /* 这几样不是画面设置，是核心自己的开关 */
  flip: v => v === 'lrc' ? run({act: 'lrc', on: !(S.song || {}).online}) : run({act: v, on: !S[v]}),
  qnx: () => run({act: 'qnxlink', on: true}), demo: v => run({act: 'demo', on: !!v, scene: v || 'drive'}), drawBy: v => run({act: 'draw', v}),
  screen: o => Sheet.open({id: 'screen', title: (o === 'hud' ? 'HUD ' : '仪表') + '用哪块屏', on: {one: v => { Sheet.close('screen'); run({act: 'pick', out: o, display: +v}); }},
    html: () => '<p class=para>自动认出来的一般是对的。投上去看不到画面时，再换一块。</p>' + S.screens.map(q => row('屏 ' + q.id, q.w + '×' + q.h, '', 'one', '' + q.id)).join('')}),
  restoreAll: () => run({act: 'restoreAll'}, '已经恢复原厂画面'), bench: v => run({act: 'bench', on: !!v}), tools: () => run({act: 'tools'}),
  navInfo: () => ask('转向、红绿灯、车道', '要用高德地图车机版 9.5（公版）导航。装上它，开始导航就有，不用另外设置。\n车上自带的高德不把这些给别的应用，只读得到几点到。', [['知道了', null, 'hi']], null),
  heat: v => run({act: 'steerHeat', on: !!v}), heatOpen: () => Mega ? Mega.perm('heat').then(poll) : run({act: 'steerHeatSettings'}), heatDump: () => heat().service ? run({act: 'steerHeatDump'}) : say('先打开“无障碍”'),
  phone,
  paint: v => web({paint: v}),
  skin(v) { if (v === 'my') { if (!S.set.wrap) return pickPic(true); web({wrapSkin: ''}); } else web(v ? {wrapSkin: v} : {wrap: '', wrapSkin: ''}); if (v && rig) rig.wrapSee(S.set.wrapHow); },
  wrapHow(v) { web({wrapHow: v, wrapX: 0, wrapY: 0, wrapSize: 1}); if (rig) rig.wrapSee(v); },
  mod(v) { const l = mods(S.set), m = l.filter(q => v === 'all' || v !== 'none' && (q[0] === v) !== has(S.set, q[0])).map(q => q[0]).join(''); web({mods: m}); if (!rig) return; if (v === 'all') rig.modSee('b'); else if (m.indexOf(v) >= 0) rig.modSee(v); },
  carUse: v => web({car: v}), carFiles, carDrop: v => ask('删除这个车模？', carName('my.' + v), [['删除', () => call({act: 'dropCar', id: v}).then(() => { carList(); poll(); }, e => say(e.error)), 'hi']])
}, FILE_DO, SPEC_DO);

// ------------------------------------------------------------------ 一直在动的：三维车和一行行的数

/* 只有这两处要用实车数据，没打开就不连 */
let linked = false, tickAt = 0, lively = 0, late = 0, soon = 0;
const mine = () => at === 'car' && !deep, listed = () => deep === 'vals';
/** 手在动、车在转的时候跟着屏幕走，别的时候一秒八次；都没打开就停着 */
function wake() {
  if (!linked) { linked = true; Live.connect('', 120); }
  clearTimeout(late); cancelAnimationFrame(soon); if (held || document.hidden || !mine() && !listed()) return;
  if (performance.now() < lively) soon = requestAnimationFrame(loop); else late = setTimeout(loop, 120);
}
addEventListener('pointerdown', () => { lively = performance.now() + 600; if (linked) wake(); }, true);
function loop() {
  const now = performance.now(); Live.frame();
  if (mine() && rig && rig.frame(now, D)) lively = now + 600;
  if (listed() && now - tickAt > 400) { tickAt = now; valsTick(now); Values.tick($('.scroll')); }
  wake();
}
document.addEventListener('visibilitychange', () => { if (S) draw(); if (linked) wake(); });
hold = () => { if (linked) wake(); };

leaf = () => { if (deep) { go(at); return true; } return at === 'files' && filesUp(); };
Soft.probe(() => poll().then(() => go(at)));
