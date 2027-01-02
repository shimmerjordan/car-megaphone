/*
 * 座舱的仪表、HUD、影像、设置四页，由 browser.js 带着跑。
 * 网页是真的，答话的是假车机：样本 cockpit/test/sample.json 是 PageTests 从真的核心里存下来的，car() 照着它答，点了什么就改什么。
 * 核心的答复变了样，PageTests 先报错，说明里写着怎么重存。
 */
const fs = require('fs'), path = require('path');
const SAMPLE = JSON.stringify(JSON.parse(fs.readFileSync(path.join(__dirname, '../../cockpit/test/sample.json'), 'utf8')));

/** 假车机，在页面里跑（Chromium 66）。状况在 __mock.deck.S，问过什么在 __mock.deck.calls，不认得的动作记在 odd */
function car(sample) {
  const deck = __mock.deck, S = deck.S = sample.state, copy = o => JSON.parse(JSON.stringify(o)), ok = o => Object.assign({ok: true}, o), no = (t, why) => ({error: t, why});
  const out = id => S.outs.filter(o => o.id === id)[0], cams = () => ok({cams: copy(S.cams)}), camOf = id => S.cams.list.filter(c => c.id === id)[0], mine = sample.cars.cars.slice(), specs = sample['spec-list'];
  const pic = (() => { const c = document.createElement('canvas'); c.width = 48; c.height = 27; const g = c.getContext('2d'); g.fillStyle = '#4b7a9a'; g.fillRect(0, 0, 48, 27); return c.toDataURL(); })();
  const T = 1798830296521, dir = name => ({name, dir: true, size: 0, at: T}), file = (name, size, ago) => ({name, dir: false, size, at: T - (ago || 0) * 6e4}), up = p => p.split('/').slice(0, -1).join('/'), end = p => p.split('/').pop(), at = (d, n) => (d ? d + '/' : '') + n;
  /* 存储里的东西：{哪一处: {文件夹: [一个个文件]}} */
  const disk = deck.disk = {};
  for (const r of sample.files.roots) disk[r.id] = {'': []};
  Object.assign(disk.disk, {'': [dir('Download'), dir('Music'), file('说明.txt', 900, 5), file('海边.jpg', 32743, 2)], Download: sample.files.items.map(copy), 'Download/音乐': [file('晴天.mp3', 8.1e6)], Music: []});
  const drop = (r, p) => { const d = disk[r], l = d[up(p)], i = l.findIndex(q => q.name === end(p)), q = l.splice(i, 1)[0]; for (const k in d) if (k === p || k.indexOf(p + '/') === 0) delete d[k]; return q; };
  let job = 1;
  const work = (what, l, go) => { S.job = {id: ++job, what, name: end(l[0]), done: 1, total: 4, over: false, bad: '', msg: ''}; const done = () => { if (S.job.over) return; go(); Object.assign(S.job, {done: 4, over: true, msg: what + '了 ' + l.length + ' 个文件'}); }; if (!deck.slow) setTimeout(done, 30); return ok(); };
  const FILES = {
    list: b => !disk[b.root][b.path] ? no('打不开这个文件夹') : {items: copy(disk[b.root][b.path]), roots: sample.files.roots},
    count: b => ({files: b.paths.length + 1, dirs: b.paths.some(p => disk[b.root][p]) ? 1 : 0, bytes: 40000, more: false}),
    mkdir: b => { if (disk[b.root][b.path]) return no('已经有同名的了'); disk[b.root][b.path] = []; disk[b.root][up(b.path)].unshift(dir(end(b.path))); return ok(); },
    rename: b => { disk[b.root][up(b.path)].filter(q => q.name === end(b.path))[0].name = b.name; return ok(); },
    delete: b => work('删除', b.paths, () => b.paths.forEach(p => drop(b.root, p))),
    copy: b => work('复制', b.paths, () => b.paths.forEach(p => disk[b.toRoot][b.toPath].push(copy(disk[b.root][up(p)].filter(q => q.name === end(p))[0])))),
    move: b => work('移动', b.paths, () => b.paths.forEach(p => disk[b.toRoot][b.toPath].push(drop(b.root, p)))),
    stop: () => { Object.assign(S.job, {over: true, msg: '停下了'}); return ok(); }
  };
  const SPEC = {
    list: () => copy(specs), values: () => copy(sample['spec-values']), find: () => copy(sample['spec-find']), online: () => ({list: []}), keep: () => { S.spec.picked = true; return ok(); }, later: () => { S.spec.asked = true; return ok(); }, say: () => ok(), share: () => ({file: '坦克 400.json'}),
    take: b => { const q = sample['spec-find'].list.filter(x => x.at === b.at)[0]; specs.list.push(Object.assign({}, q, {at: undefined})); return ok({id: q.id}); },
    use: b => { specs.now = b.id; const q = specs.list.filter(x => x.id === b.id)[0]; Object.assign(S.spec, {id: q.id, name: q.name, picked: true}); return copy(specs); },
    drop: b => { specs.list = specs.list.filter(x => x.id !== b.id); return copy(specs); }
  };
  const turnOn = (k, v) => { S[k] = v; return copy(S); };
  const DO = {
    state: () => { const o = S.outs.filter(x => x.state === 'trial')[0]; if (o && o.end && Date.now() > o.end) { o.state = 'off'; o.end = 0; } return copy(S); },
    looks: () => sample.looks, auto: b => turnOn('auto', b.on), bus: b => turnOn('bus', b.on), keys: b => turnOn('keys', b.on), safeOff: () => turnOn('safe', false), source: () => copy(S), qnxlink: b => { S.qnx = b.on; return ok(); },
    web: b => { Object.assign(S.set, b.set); if (b.set.hudOem) S.set.hudMid = b.set.hudOem === 'mid'; return copy(S.set); },
    project: b => { const o = out(b.out); if (S.safe) return no('正在安全模式'); if (!o.trusted && !b.parked) return no('要先停好车', 'ask'); Object.assign(o, {state: o.trusted ? 'on' : 'trial', left: 15, end: deck.soon ? Date.now() + deck.soon : 0}); return ok(); },
    stop: b => { Object.assign(out(b.out), {state: 'off', left: -1}); return ok(); }, confirm: b => { const o = out(b.out); if (o.state !== 'trial') return no('现在没有在试投', 'state'); Object.assign(o, {state: 'on', left: -1, trusted: true}); return ok(); },
    unlock: b => { Object.assign(out(b.out), {state: 'off', lock: ''}); return ok(); }, restoreAll: () => { S.outs.forEach(o => { o.state = 'off'; }); return copy(S); }, draw: b => { S.draw = b.v; return ok(); }, pick: b => { out(b.out).pick = b.display; return ok(); },
    layoutSave: b => { const l = S.layouts.filter(q => q.name !== b.name || q.screen !== b.screen); l.unshift({id: 'my.' + l.length, screen: b.screen, name: b.name, layout: Object.assign({}, b.layout, {name: b.name})}); S.layouts = l; return ok({layouts: copy(l)}); },
    layoutDrop: b => { S.layouts = S.layouts.filter(q => q.id !== b.id); return ok({layouts: copy(S.layouts)}); },
    takeMedia: b => { S.media.push({name: end(b.path), kind: /mp4$/.test(b.path) ? 'vid' : 'img', size: 9000, at: T}); return ok(); }, mediaDrop: b => { S.media = S.media.filter(q => q.name !== b.name); return ok({media: copy(S.media)}); },
    mediaMove: b => { const i = S.media.findIndex(q => q.name === b.name); S.media.splice(i + b.dir, 0, S.media.splice(i, 1)[0]); return ok({media: copy(S.media)}); },
    takePhoto: b => { S.set[b.wrap ? 'wrap' : 'photo'] = 'p1'; if (b.wrap) S.set.wrapSkin = ''; return ok(); }, pickable: b => ({files: copy(sample.pickable.files).filter(f => b.video || f.pic)}), peek: b => /txt$/.test(b.path) ? no('不是图片') : ({data: pic}),
    cars: () => ({cars: copy(mine)}), carFiles: () => copy(sample.carFiles), takeCar: () => { mine.push({id: 'new', size: 1, name: '新的车', credit: '', link: ''}); return ok(); }, dropCar: b => { mine.splice(mine.findIndex(c => c.id === b.id), 1); return ok(); },
    camSet: b => { if (b.set.ring != null) { S.cams.ring.busy = b.set.ring; S.cams.ring.on = false; if (b.set.ring) setTimeout(() => { S.cams.ring.busy = false; S.cams.ring.on = true; }, 300); } Object.assign(S.cams.set, b.set); return cams(); },
    camSure: () => { S.cams.ring.sure = true; return cams(); }, camAgain: () => { S.cams.trouble = null; S.cams.locked = false; return cams(); }, camTry: () => cams(), camWindow: () => cams(), camSeat: b => { camOf(b.id).seat = b.seat; return cams(); }, camLook: b => { Object.assign(camOf(b.id).look, b.look); return cams(); },
    lrc: b => { Object.assign(S.song, {online: b.on, asked: true, at: b.every === false ? 'lrclib.net' : 'QQ 音乐、lrclib.net、网易云音乐'}); return ok(); }, demo: b => { S.demo = b.on; S.set.demo = b.on ? b.scene : ''; return ok(); }, bench: b => { S.bench = b.on ? {on: true, name: '越野', done: 0, of: 12, rows: []} : {on: false, done: 2, of: 12, when: '2027-01-02 03:00', rows: [{name: '越野', fps: 54.6}, {name: '机甲舱', fps: 31.2}]}; return copy(S); },
    /* 面板那一页另有自己的自检 */
    panel: () => no('没有面板'), music: () => no('没有面板'), photos: () => no('没有面板'),
    steerHeat: b => { S.steerHeat.on = b.on; return ok(); }, steerHeatDump: () => ok({msg: '记下来了'}), steerHeatSettings: () => ok(), tools: () => ok(), files: b => FILES[b.do](b), spec: b => SPEC[b.do](b)
  };
  deck.odd = [];
  deck.answer = b => { try { return DO[b.act](b); } catch (e) { deck.odd.push(JSON.stringify(b) + ' ' + e.message); return no('假车机不会这个：' + b.act); } };
  /* 车上的数据：车速一直在变，别的不动 */
  let n = 0;
  deck.pull = () => { const l = copy(sample.live); l.now = performance.now(); for (const k in l.v) if (l.v[k][1]) l.v[k][1] = l.now; l.link = l.beat = l.now; l.seq += ++n; l.clear = n === 1; l.set = copy(S.set); return JSON.stringify(l); };
}

module.exports = ({js, go, tap, at, touch, till, sleep, shot, check, drawn, text, base}) => {
  /* 在座舱那一页里跑一段、等一个条件、点一个东西 */
  const IN = 'DK.frame.contentWindow.eval', inn = code => js(IN + '(' + JSON.stringify(code) + ')'), wait = code => till('!!' + IN + '(' + JSON.stringify(code) + ')'), press = (sel, n) => tap(sel, n, true);
  const on = (d, v) => '[data-do="' + d + '"]' + (v == null ? '' : '[data-v="' + v + '"]'), word = sel => inn('($(' + JSON.stringify(sel) + ')||{textContent:""}).textContent'), has = sel => inn('!!$(' + JSON.stringify(sel) + ')');
  /* 车机收到的：最后一次 act 是什么；set 是改画面设置时带的那几项 */
  const last = act => js('__mock.deck.calls.filter(function(c){return c.act===' + JSON.stringify(act) + '}).pop()||{}'), count = act => js('__mock.deck.calls.filter(function(c){return c.act===' + JSON.stringify(act) + '}).length'), change = code => js('(function(S,deck){' + code + '})(__mock.deck.S,__mock.deck);1');
  const webbed = async (want, what) => { const s = (await last('web')).set || {}, bad = Object.keys(want).filter(k => JSON.stringify(s[k]) !== JSON.stringify(want[k])); check(!bad.length, what, JSON.stringify(s)); };
  const sheet = () => inn(`Sheet.is()?$('#sheet h2').textContent+'：'+$('#sheet .body').textContent:''`), toast = t => wait(`$('#toast')&&$('#toast').className==='show'&&$('#toast').textContent.indexOf(${JSON.stringify(t)})>=0`);
  /* 弹层底下的按钮：按写的字找。弹层刚开、刚关时都在动，等它停 */
  const key = async t => { const n = await inn(`Array.from(document.querySelectorAll('#sheet .foot .btn')).findIndex(function(b){return b.textContent===${JSON.stringify(t)}})`); if (n < 0) throw new Error('弹层上没有“' + t + '”：' + await sheet()); await press('#sheet .foot .btn', n); };
  /* 哪一行：按标题找，点它右边的第几个按钮 */
  const line = async (t, n) => { const i = await inn(`(function(l){var i=l.findIndex(function(e){return e.querySelector('.t').textContent.trim()===${JSON.stringify(t)}});if(i>=0)l[i].setAttribute('data-here',1);l.forEach(function(e,j){if(j!==i)e.removeAttribute('data-here')});return i})(Array.from((Sheet.is()?$('#sheet'):document).querySelectorAll('.line')))`); if (i < 0) throw new Error('没有这一行：' + t); await press('[data-here] .btn,[data-here] .sw,[data-here] .seg button,[data-here].tap', n || 0); };
  const note = t => inn(`(function(l){var e=l.filter(function(e){return e.querySelector('.t').textContent.trim()===${JSON.stringify(t)}})[0];return e?(e.querySelector('.d')||{textContent:''}).textContent:null})(Array.from(document.querySelectorAll('#page .line')))`);
  /** 打开一页。before 是打开以前车机是什么样 */
  async function open(page, before, query) {
    await go(base() + '&deck=1' + (query || ''), '#stage');
    await js('(' + car + ')(' + SAMPLE + ');1');
    if (before) await change(before);
    await js(`deckGo('${page}');1`);
    if (!await till(`DK.at==='${page}'&&DK.frame&&DK.frame.className==='on'`) || !await wait(`typeof S!=='undefined'&&S&&PICKS&&$('#page').children.length>1`)) throw new Error('座舱的“' + page + '”没有打开');
    await drawn();
  }
  /** 从 (x,y) 拖到 (x+dx,y+dy)，坐标按整个窗口 */
  async function pull(x, y, dx, dy) { await touch('touchStart', x, y); await sleep(30); for (let i = 1; i <= 8; i++) { await touch('touchMove', x + dx * i / 8, y + dy * i / 8); await sleep(20); } await sleep(60); await touch('touchEnd'); await sleep(200); }
  /** 滑条拖到几成的地方 */
  async function slide(k, part) { const [x, y] = await at(`[data-lvl="${k}"]`, 0, true), w = await inn(`$('[data-lvl="${k}"]').getBoundingClientRect().width`); await pull(x, y, (part - .5) * w, 0); }
  /** 这一页有没有写坏的字，车机有没有收到不认得的动作 */
  const clean = async what => { const bad = await inn(`(document.body.innerText.match(/.{0,12}(undefined|NaN|\\[object|null).{0,12}/)||[''])[0]`), odd = await js(`__mock.deck.odd.join('；')`); check(!bad && !odd, what + '：没有写坏的字，没有车机不认得的动作', bad + ' ' + odd); };
  /** 设置页点开左边的一项 */
  const item = async k => { await press('.item' + on('at', k)); await wait(`at==='${k}'&&!deep`); await sleep(120); };
  /** 放着不动，页面上就不该有东西在重画 */
  const calm = async what => { await sleep(600); await inn(`window.__n=[];window.__o=new MutationObserver(function(l){l.forEach(function(m){__n.push(m.type+' '+(m.target.className||m.target.nodeName))})});__o.observe(document.body,{childList:true,subtree:true,attributes:true,characterData:true});1`); await sleep(2300); const l = await inn('__o.disconnect();Array.from(new Set(__n)).join("；")'); check(!l, what + '：没有变化就不重画', l); };

  return {
    /* 仪表：挑样子、选项、投上去、收回来、编辑 */
    async dcluster() {
      const h = () => word('.big h1'), p = () => word('.big p'), keys = () => inn(`Array.from(document.querySelectorAll('.big .foot .btn')).map(function(b){return b.textContent+(b.disabled?'×':'')}).join(' ')`);
      await open('cluster');
      check(await h() === '越野' && /演示/.test(await p()) && await keys() === '编辑 投到仪表', '没投上去：左边写着用哪套、数字是演示的，两个按钮', await h() + await p() + await keys());
      check(await wait(`(function(){var v=V&&V.win(),c=v&&v.document.querySelector('canvas');return c&&c.width>100})()`), '大图里真的在画');
      check(await inn(`(function(){var c=$('.looks .cur'),s=$('.side .scroll').getBoundingClientRect(),r=c.getBoundingClientRect();return c.textContent==='越野'&&r.top>=s.top&&r.bottom<=s.bottom+1})()`), '右边亮着正在用的那一张，一打开就看得到');
      await sleep(500); await shot('deck-cluster');
      await calm('仪表');
      await press(on('theme', 'race'));
      await webbed({theme: 'race', cluster: ''}, '点一张主题就换');
      check(await h() === '赛道' && await word('.looks .cur') === '赛道', '名字和亮着的跟着换');
      await press(on('tpl', 'navi')); await webbed({cluster: 'navi'}, '点“导航”这一份'); check(await wait(`/转向、车道、红绿灯要用高德地图车机版导航/.test($('.side .scroll').textContent)`), '写明转向从哪个地图来'); await sleep(300); await shot('deck-navi');
      await press(on('tpl', 'scene'));
      await webbed({cluster: 'scene'}, '点一份自由排版也换');
      check(/^大表盘/.test(await h()) && /赛道/.test(await h()), '写着背景用的哪套主题', await h());
      check(/要联网找歌词吗/.test(await sheet()) && /歌名、歌手、时长会发给 QQ 音乐、lrclib\.net、网易云音乐/.test(await sheet()), '里面有歌词：问要不要联网找，写明发给哪几处', await sheet()); await shot('deck-lyric-ask');
      await key('不用'); check((await last('lrc')).on === false && await wait('S.song.asked'), '说了不用，记下来，不再问');
      await press(on('mine'));
      check((await last('web')).set.clusterLayout.items.length === 1 && /^周末用的/.test(await h()), '“我的”里自己存的也能换');
      await press(on('mineDrop'));
      check(/删除“周末用的”/.test(await sheet()), '删自己存的，先问一声');
      await key('删除');
      check(await wait(`!S.layouts.length`) && !!(await last('layoutDrop')).id, '确定才删');
      await press(on('theme', 'offroad'));
      /* 选项 */
      await press(on('part', 'more'));
      await press('[data-k=meter][data-v=rpm]');
      await webbed({meter: 'rpm'}, '动力表能选转速');
      check(await wait(`/不估算/.test($('.side .scroll').textContent)`), '底下说明跟着变');
      await press('[data-k=carView][data-v=back]'); await webbed({carView: 'back'}, '三维车选看哪边');
      await line('下一个路口'); await webbed({clusterNav: 'off'}, '路口提示能关');
      await line('充电画面'); await webbed({charge: false}, '充电画面能关');
      await line('充电画面'); await webbed({charge: true}, '再点又打开');
      await shot('deck-cluster-more');
      await line('图片和视频');
      check(/海边\.jpg/.test(await sheet()), '从这里能管图片和视频');
      await js('goBack();1'); check(!await sheet(), '返回键关掉弹层');
      await press(on('part', 'look')); await press(on('theme', 'photo'));
      check(await wait(`Sheet.is('photo')`), '自选背景还没有图片：点它就来挑');
      await shot('deck-photo');
      await press('#sheet [data-k=photoFx][data-v=snow]'); await webbed({photoFx: 'snow'}, '图上能加雪');
      await press('#sheet ' + on('pickPhoto'));
      check(await wait(`Sheet.is('choose')&&document.querySelectorAll('.shots img[src]').length===2`), '只列图片，小图一张张出来');
      await press('.shots button');
      check(await wait(`S.set.photo==='p1'&&!Sheet.is('choose')&&Sheet.is('photo')`) && /海边/.test((await last('takePhoto')).path), '挑一张就换上，回到刚才那一层');
      await js('goBack();1'); await press(on('theme', 'offroad'));
      /* 投上去：第一次先问车停好没有，再倒数着看画面 */
      await press(on('project'));
      check(/车停好了吗/.test(await sheet()) && !(await last('project')).parked, '第一次投，先问车停好了没有');
      await key('停好了');
      check(await wait(`Sheet.is('trial')`) && (await last('project')).parked && /15 秒/.test(await sheet()), '说停好了才投，十五秒里要确认');
      await change('S.outs[0].wait=true'); check(await wait(`/正在出来/.test($('#sheet').textContent)&&!$('#sheet [data-do=confirm]')`), '画面还没出来：写着要等几秒，不能先点“正常”'); await change('S.outs[0].wait=false'); await wait(`$('#sheet [data-do=confirm]')`);
      await shot('deck-trial');
      check(!await has('#sheet .x'), '这一层没有叉');
      await touch('touchStart', 1300, 60); await sleep(40); await touch('touchEnd'); await js('goBack();1'); await sleep(200);
      check(await inn(`Sheet.is('trial')`) && await js(`DK.at`) === 'cluster', '点外面、按返回都不会误关');
      await key('正常，保留');
      check(await wait(`out().state==='on'&&!Sheet.is()`) && await keys() === '编辑 收回' && /正在仪表上显示/.test(await p()), '点了正常就留着，按钮变成收回', await keys());
      check(await wait(`V&&!V.demo`), '投上去以后，大图用车上的数');
      await press(on('stop')); check(await wait(`out().state==='off'`), '收回');
      await press(on('project')); check(await wait(`out().state==='on'`) && !await sheet(), '以后再投，不用再问');
      await change(`S.outs[0].trusted=false;S.outs[0].state='off';S.draw='';deck.soon=900`); await wait(`out().state==='off'`);
      await press(on('project')); await key('停好了'); await wait(`Sheet.is('trial')`);
      check(await wait(`!Sheet.is('trial')&&Sheet.is('ask')&&out().state==='off'`) && /有画面吗.*没有，换一种画法.*有，再投一次/.test(await sheet()), '一直没点：到时间自己收回，问有没有画面', await sheet());
      await change('deck.soon=0'); await key('不用'); await wait('!Sheet.is()');
      await press(on('project')); await key('停好了'); await wait(`Sheet.is('trial')`); await key('不正常，收回');
      check(await wait(`/换一种画法/.test($('#sheet').textContent)&&Sheet.is('ask')`) && (await last('stop')).out === 'cluster', '不正常：收回，问要不要换一种画法');
      await key('换一种'); check((await last('draw')).v === 'soft', '换成兼容的画法');
      /* 各种投不了的样子 */
      await change(`S.outs[0].state='locked';S.outs[0].lock='画面一直没动'`); check(await wait(`/已经停用：画面一直没动/.test($('.big p').textContent)`) && /重新启用/.test(await keys()), '停用了：写着原因，能重新启用');
      await press(on('unlock')); check(await wait(`out().state==='off'`), '重新启用');
      await change(`S.outs[0].pick=-1`); check(await wait(`/没有找到仪表这块屏/.test($('.big p').textContent)`) && /投到仪表×/.test(await keys()), '找不到屏：按钮点不了');
      await change(`S.outs[0].pick=2;S.safe=true`); check(await wait(`/连着几次没开起来/.test($('.big p').textContent)`), '安全模式：说清楚为什么');
      await press(on('safeOff')); check(await wait(`!S.safe`) && /投到仪表/.test(await keys()), '自己能解除安全模式');
      await change(`S.parked=false`); await wait('S.parked===false'); await press(on('edit'));
      check(await toast('停好车再编辑') && !await has('#ed'), '开着车不给编辑');
      /* 座舱断开又回来 */
      const gone = `!$('#gone').hidden`;
      await js(`__mock.deck.dead='rest';1`); await sleep(1300); await inn('if(lost)lost=1'); await sleep(1100);
      check(!await inn(gone) && await inn('!!S'), '界面不在前面、座舱自己歇着：画面不动');
      await js(`__mock.deck.dead=true;1`); await wait('lost>0'); await inn('lost=1');
      check(await wait(gone + `&&!S&&!!$('#gone .spin')`), '座舱没了：盖一层等着');
      await js(`__mock.deck.dead=false;1`);
      check(await wait(`$('#gone').hidden&&S&&$('.see').firstChild&&V`) && await keys() === '编辑 投到仪表', '回来了：揭开，接着用', await keys());
      await press(on('theme', 'race')); await webbed({theme: 'race'}, '回来以后照样能换');
      await clean('仪表');
      /* 歌词：没允许“读取通知”的先问权限，再问要不要联网找；从前只答应过 lrclib.net 的再问一次 */
      const lrc = () => last('lrc').then(b => JSON.stringify([b.on, b.every])), was = `Object.assign(S.song,{online:true,asked:false,at:'lrclib.net'})`, more = () => wait(`Sheet.is('ask')&&/找歌词多问两处/.test($('#sheet').textContent)`);
      await open('cluster', `S.sources.push({name:'音乐',state:'正在播放。封面和切歌要允许“读取通知”',action:'去允许'})`); await press(on('tpl', 'music'));
      check(/要允许“读取通知”/.test(await sheet()) && /只有自带的播放器/.test(await sheet()), '没给权限：先问权限，写明不给会怎样', await sheet()); await sleep(300); await shot('deck-note-ask');
      await key('先不用'); check(/要联网找歌词吗/.test(await sheet()), '不给权限，也能联网找歌词', await sheet()); await key('打开'); check(await lrc() === '[true,null]', '打开就是几处都问', await lrc());
      await press(on('edit')); await wait(`$('.tl')`); await press('.tl' + on('add', 'lyric'));
      check(await wait(`/还没有允许“读取通知”/.test($('#ed').textContent)&&/联网找歌词/.test($('#ed').textContent)`), '编辑里选中歌词：缺权限、联网找歌词都写着'); await sleep(300); await shot('deck-edit-lyric');
      await open('cluster', was); check(await more() && /QQ 音乐和网易云音乐/.test(await sheet()), '从前只答应过 lrclib.net 的：问要不要多问两处'); await sleep(300); await shot('deck-lyric-more');
      await js('goBack();1'); check(await till(`__mock.deck.S.song.asked===true`) && await lrc() === '[true,false]', '没答就关掉：算不用，还是只问那一处', await lrc());
      await open('cluster', was); await more(); await sleep(300); await key('好'); check(await till(`__mock.deck.S.song.asked===true`) && await lrc() === '[true,true]', '说好：几处都问', await lrc());
      await clean('仪表上的歌词');
    },

    /* 编辑器：加、拖、改大小、撤销、先后、存成模板、放弃 */
    async dedit() {
      const L = () => inn('JSON.stringify(Editor.state().L)').then(JSON.parse), one = () => inn('JSON.stringify(Editor.state().L.items[Editor.state().sel]||null)').then(JSON.parse);
      /* 画面上的一点在窗口里的哪儿 */
      const spot = (x, y) => js(`(function(){var f=DK.frame.getBoundingClientRect(),h=DK.frame.contentDocument.querySelector('.hit').getBoundingClientRect();return [f.left+h.left+${x}*h.width/1920,f.top+h.top+${y}*h.height/720]})()`), dot = async (x, y) => { const [a, b] = await spot(x, y); await touch('touchStart', a, b); await sleep(40); await touch('touchEnd'); await sleep(200); };
      const drag = async (x, y, dx, dy) => { const [a, b] = await spot(x, y), [c, d] = await spot(x + dx, y + dy); await pull(a, b, c - a, d - b); };
      await open('cluster', `S.parked=true;S.set.cluster='bare'`);
      await press(on('edit'));
      check(await wait(`$('#ed')&&$('.tl')`) && await js('DK.full'), '点“编辑”，铺满整个屏');
      const n0 = (await L()).items.length, web0 = await count('web');
      await sleep(900); await shot('deck-edit');
      await press('.tl' + on('add', 'coolant')).catch(() => press('.tl' + on('add', 'temp')));
      let q = await one(), l = await L();
      check(l.items.length === n0 + 1 && q.x >= 0 && q.y >= 112 && q.x + q.w <= 1920 && q.y + q.h <= 720, '点底下的小图，加一个进来，不会放到看不见的地方', JSON.stringify(q));
      check(await till(`__mock.deck.calls.filter(function(c){return c.act==='web'}).length>${web0}`) && (await last('web')).set.cluster === 'own' && (await last('web')).set.clusterLayout.items.length === n0 + 1, '一改就存，车上马上跟着变');
      const was = q;
      await drag(q.x + q.w / 2, q.y + q.h / 2, -260, 40);
      q = await one();
      check(Math.abs(q.x - was.x + 260) < 24 && Math.abs(q.y - was.y - 40) < 24 && q.w === was.w, '按住能拖走', JSON.stringify([was, q]));
      await drag(q.x + q.w, q.y + q.h, 80, 40);
      const big = await one();
      check(Math.abs(big.w - q.w - 80) < 24 && Math.abs(big.h - q.h - 40) < 24 && big.x === q.x, '拉右下角能改大小', JSON.stringify([q, big]));
      await press('#ed ' + on('undo')); check((await one()).w === q.w, '撤销，回到改大小以前');
      await press('#ed ' + on('redo')); check((await one()).w === big.w, '重做，又回来');
      await press('[data-step=x][data-n="1"]'); check((await one()).x === big.x + 2, '点加号，一次挪一点');
      await slide('edA', .25); check((await one()).a < 50, '不透明能调', (await one()).a);
      await press('#ed ' + on('pick', '#ff4a36')); check((await one()).p.c === '#ff4a36', '能单独换颜色');
      await press('#ed ' + on('copy')); check((await L()).items.length === n0 + 2, '复制一个');
      await press('#ed ' + on('del')); check((await L()).items.length === n0 + 1 && await has('#ed .lay'), '删掉，右边回到组件的单子');
      await shot('deck-edit-list');
      const top = (await L()).items[n0].k; await press('#ed ' + on('ldown', n0)); check((await L()).items[n0 - 1].k === top, '能往下挪一层');
      await press('#ed ' + on('lhide', 0)); check((await L()).items[0].hide, '能先藏起来'); await press('#ed ' + on('lhide', 0));
      await press('#ed ' + on('llock', 0)); check((await L()).items[0].lock, '能锁住');
      q = (await L()).items[0]; await drag(q.x + q.w / 2, q.y + q.h / 2, 90, 0); check((await L()).items[0].x === q.x, '锁住的拖不动'); await press('#ed ' + on('llock', 0));
      await press('#ed [data-k=bg][data-v=scene]'); check((await L()).bg === 'scene', '底下能换成主题的背景');
      await press('#ed ' + on('tog', 'marks')); check(!await has('.oem'), '原厂的字可以不标');
      await press('#ed ' + on('keep')); await inn(`$('#sheet .field').value='回家路上';1`); await key('好');
      check(await wait(`S.layouts.some(function(q){return q.name==='回家路上'})`) && (await last('layoutSave')).screen === 'cluster', '存成模板');
      await sleep(300); await press('#ed ' + on('swap')); check(/回家路上/.test(await sheet()), '换模板：自己存的也在里面');
      await sleep(300); await shot('deck-swap'); await press('#sheet ' + on('one', 'cinema')); check((await L()).items.some(x => x.k === 'media') && !await sheet(), '换成另一份接着改');
      await press('#ed ' + on('drop')); await key('放弃');
      check(await wait(`!$('#ed')`) && await till('!DK.full') && (await last('web')).set.cluster === 'bare', '放弃：回到打开编辑时的样子，退出整屏');
      await press(on('edit')); await wait(`$('.tl')`); await press('.tl' + on('add', 'clock')); await change('S.parked=false');
      check(await wait(`!$('#ed')`) && await toast('车动了') && (await last('web')).set.cluster === 'own', '车一动，编辑自己收起，改动存好了');
      /* 正拖着的时候车动了：编辑收起来以后，手指抬没抬它就不知道了 */
      const reopen = async () => { await change('S.parked=true'); await wait('S.parked'); await press(on('edit')); await wait(`$('.tl')`); await sleep(300); return (await L()).items[0]; };
      q = await reopen(); const [ga, gb] = await spot(q.x + q.w / 2, q.y + q.h / 2); await touch('touchStart', ga, gb); await touch('touchMove', ga + 30, gb + 10); await change('S.parked=false'); await wait(`!$('#ed')`); await touch('touchEnd');
      q = await reopen(); await drag(q.x + q.w / 2, q.y + q.h / 2, q.x > 900 ? -200 : 200, 0); check(Math.abs((await L()).items[0].x - q.x) > 150, '正拖着时车动了，下次打开照样拖得动', JSON.stringify([q, (await L()).items[0]]));
      await clean('编辑');
    },

    /* HUD：挑样子、对准原厂的字、画框、位置和亮度 */
    async dhud() {
      await open('hud');
      check(await word('.big h1') === '清晰' && /投到 HUD/.test(await word('.big .foot')), 'HUD：左边写着用哪一份');
      await sleep(600); await shot('deck-hud');
      await press(on('tpl', 'race')); await webbed({hud: 'race'}, '点一份就换');
      await press(on('part', 'more'));
      check(/认出来是“全部显示”/.test(await word('.side .scroll')), '自动认出来原厂显示什么');
      const more = [await has('[data-lvl=hudBoxX]')];
      await press('[data-k=hudOem][data-v=mid]'); await webbed({hudOem: 'mid'}, '自己选“只有车速和限速”');
      check(!more[0] && await wait(`$('[data-lvl=hudBoxX]')&&$('[data-v=hudAim]')`), '选了才有对准的那几条');
      await shot('deck-hud-more');
      await slide('hudBoxW', .8); const w = (await last('web')).set.hudBoxW; check(w > 140 && await inn(`S.set.hudBoxW`) === w, '拖滑条改框的宽', w);
      await press(on('boxReset')); await webbed({hudBoxX: 240, hudBoxY: 140, hudBoxW: 140, hudBoxH: 110}, '恢复成默认');
      await press(on('sw', 'hudAim')); await webbed({hudAim: true}, '在 HUD 上画出框');
      await press(on('part', 'look')); await webbed({hudAim: false}, '换到别处，框就收掉');
      await press(on('part', 'more')); await press(on('sw', 'hudAim')); await js(`deckGo('panel');1`); await sleep(200);
      await webbed({hudAim: false}, '离开这一页，框也收掉');
      await js(`deckGo('hud');1`); await wait(`typeof S!=='undefined'&&S&&$('.tabs .seg')`); await press(on('part', 'more'));
      const n = await count('web');
      await slide('hudX', .9); const x = (await last('web')).set.hudX; check(x > 30 && /右/.test(await word('[data-lvl=hudX] b')) && await count('web') > n + 1, '拖的时候一路送过去，松手停在那里', x);
      /* 在滑条上竖着划，是滚页面，不改数 */
      const y0 = await inn(`$('[data-lvl=hudY]').scrollIntoView({block:'center'});S.set.hudY`), [a, b] = await at('[data-lvl="hudY"]', 0, true), m = await count('web');
      await pull(a, b, 0, -160); check(await inn('S.set.hudY') === y0 && await count('web') === m, '在滑条上竖着划，数不变');
      /* 按着滑条没动，这时页面正好重画，按着的那一条被换掉：浏览器不再告诉页面手指抬起来了 */
      const [hx, hy] = await at('[data-lvl="hudX"]', 0, true); await touch('touchStart', hx, hy); await change('S.set.hudZoom=1.1'); await wait(`/110/.test($('[data-lvl=hudZoom] b').textContent)`); await touch('touchEnd'); await sleep(100);
      await slide('hudX', .2); check((await last('web')).set.hudX < -20, '按着滑条时页面重画过，滑条以后照样能拖', JSON.stringify((await last('web')).set));
      await press(on('hudReset')); await webbed({hudX: 0, hudY: 0, hudZoom: 1, hudDim: 1}, '位置和亮度恢复成默认');
      await press('[data-k=hudOem][data-v=all]'); await press(on('hudRoom')); check(/辅助驾驶显示/.test(await sheet()), '告诉怎么把原厂 HUD 调小'); await key('知道了');
      /* 投上去以后看的是真的数，没有数的那几块空着：写明缺什么 */
      await js(`(function(d){var p=d.pull;d.none=[];d.pull=function(){var l=JSON.parse(p());d.none.forEach(function(k){l.v[k]=[null,l.now]});if(d.eta)l.v.navEta=[d.eta,l.now];return JSON.stringify(l)}})(__mock.deck);1`);
      const line = (t, name) => wait(`$('.big p').textContent===${JSON.stringify(t)}`).then(async ok => check(ok, name, await word('.big p')));
      await change(`S.outs.filter(function(o){return o.id==='hud'})[0].state='on';S.set.hud='lyric'`); await line('正在 HUD 上显示', '投上去了，什么都有数');
      await js(`__mock.deck.none=['title','navIcon','navDist','navLeft','navTime','fuel'];1`); await line('正在 HUD 上显示。没在导航，没在放歌，没读到油量，那几块先空着', '投上去了，没有数的写明缺什么'); await shot('deck-hud-blank');
      await change(`S.set.hud='mini'`); await js(`__mock.deck.eta='16:35';1`); await line('正在 HUD 上显示。自带的高德读不到转向，那一块先空着', '只说这一份里有的');
      await js(`__mock.deck.none=['title'];__mock.deck.eta='';1`); await change(`S.set.hud='lyric';S.sources=S.sources.filter(function(q){return q.name!=='音乐'}).concat({name:'音乐',state:'没有“读取通知”的权限',action:'去允许'})`); await line('正在 HUD 上显示。还没允许读歌名，那一块先空着', '没给权限的，不说成没在放歌');
      await js(`__mock.deck.none=[];1`); await line('正在 HUD 上显示', '有数了就不说');
      await change(`S.outs.filter(function(o){return o.id==='hud'})[0].state='off'`);
      await clean('HUD');
    },

    /* 换来换去：换走的停住先留着，换回来接着用；没人回来看就拿掉 */
    async dkeep() {
      const PANEL = `typeof Panel!=='undefined'&&Panel.page()`, to = async p => { await tap(`[data-tab="deck:${p}"]`); if (!await till(`DK.at==='${p}'&&DK.frame&&DK.frame.className==='on'`) || !await wait(p === 'panel' ? PANEL : `typeof S!=='undefined'&&S&&PICKS&&$('#page').children.length>1`)) throw new Error('没换到' + p); await drawn(); };
      const mark = () => inn('window.__me=1;1'), same = () => inn('window.__me===1'), kept = () => js('DK.kept.map(function(f){return f.page}).join()'), eyes = () => js('__mock.deck.eyes.length'), hid = (p, code) => js(`DK.kept.filter(function(f){return f.page==='${p}'})[0].contentWindow.eval(${JSON.stringify(code)})`), age = () => js('DK.kept.forEach(function(f){f.left-=61000});deckAge();1');
      await open('set'); await item('car'); await mark();
      await to('cluster'); await mark();
      check(await kept() === 'set', '换走的页先留着', await kept());
      /* 电脑上没有显卡，第一次画车要好几秒，这几秒里什么都轮不到：画出来了再数 */
      await wait(`(function(w){return w&&w.stage&&w.stage.car&&w.stage.car.drawn})(V&&V.win())`);
      const tally = `window.__asks=[];(function(a){Bridge.ask=function(n,t){if(/"state"/.test(t))__asks.push(Math.round(performance.now()));return a.call(this,n,t)}})(Bridge.ask);1`; await hid('set', tally); await inn(tally);
      const busy = await wait('__asks.length>2'), asks = await inn('__asks'); check(busy && asks[2] - asks[0] > 1900 && !await hid('set', '__asks.length'), '留着的不再问车机，只有正看着的在问，一秒一次', asks.join());
      await hid('set', `call({act:'state'}).then(function(r){window.__got=r.say[0]});1`); check(await till(`DK.kept[0].contentWindow.eval('window.__got')!=null`), '它以前问的，答复还是回到它自己那里');
      check(await wait(`(function(){var v=V&&V.win(),c=v&&v.document.querySelector('canvas');return c&&c.width>100})()`), '仪表的大图在画');
      await inn(`window.__r=0;(function(o){window.requestAnimationFrame=function(f){__r++;return o(f)}})(requestAnimationFrame);1`); await sleep(1000); const r = await inn('__r'); check(r < 3, '放着不动，不让浏览器每一帧都醒', '一秒 ' + r + ' 次');
      await js(`deckGo('set');1`); check(await same() && await inn(`at==='car'`) && await js(`DK.frame.className==='on'`), '换回来马上就有，还停在刚才那一项');
      check(await hid('cluster', `V.win().held===true&&V.win().document.querySelector('#s').style.visibility==='hidden'`), '留着的仪表：大图停住、先藏起来');
      await js(`deckGo('cluster');1`); check(await same() && await wait(`V.win().held===false&&!V.win().document.querySelector('#s').style.visibility`), '再看时，画好新的才露出来');
      /* 摄像头只给正看着的那一页 */
      await to('eyes'); await mark(); check(await till('__mock.deck.eyes.length===4'), '影像：四路都要'); await to('set'); check(await eyes() === 0, '换走了，摄像头马上放开');
      await js(`DK.kept.forEach(function(f){if(f.page==='eyes')f.contentWindow.eval("asked='';held=false;place();held=true")});1`); check(await eyes() === 0, '留着的那一页再来要，也不给');
      await js(`deckGo('eyes');1`); check(await same() && await eyes() === 4, '换回来接着看'); await js(`deckEye('eye-front','');1`); check(await inn(`$('.cam[data-v=q6]').classList.contains('seen')`), '画面来了照样认得');
      /* 留几页、留多久 */
      await to('panel'); await mark(); await to('cluster'); await to('hud'); await to('set'); check(/panel/.test(await kept()) && (await kept()).split(',').length === 3, '面板一直留着，别的最多两页', await kept());
      await age(); check(await kept() === 'panel', '一分钟没回来看的拿掉，面板还在', await kept()); await js(`deckGo('panel');1`); check(await same(), '回到面板，还是原来那一页');
      await tap('[data-do="deckSide:talk"]'); check(await till(`tab!=='deck'`) && /panel/.test(await kept()), '去喊话那边，也先留一分钟'); await js(`goSide('cockpit');1`); check(await same(), '马上回来，接着看');
      await js(`goSide('talk');1`); await age(); check(!await kept(), '一分钟没回座舱，一页不留'); await js(`goSide('cockpit');1`); check(await wait(PANEL) && !await same(), '再来就从头打开');
      /* 点了“回家”，高德收到了却没露面，过两秒半替人打开。这时人已经去了喊话那边，就别打开 */
      await js(`window.__maps=[];(function(a,t){window.api=function(p,b){if(b&&b.op==='map')__maps.push(b.to||'打开');return a.apply(this,arguments)};window.setTimeout=function(f,n){return t(f,n===2500?60:n)}})(api,setTimeout);1`);
      await js(`Mega.map('home');1`); check(await till(`__maps.join()==='home,打开'`), '点“回家”，高德没露面就打开它'); await js(`__maps=[];Mega.map('work');goSide('talk');1`); await sleep(400); check(await js('__maps.join()') === 'work', '这时去了喊话那边，就不打开', await js('__maps.join()')); await js(`goSide('cockpit');1`); await wait(PANEL);
      /* 不该留的 */
      await to('set'); check(await inn(`(function(w){var b=w.Bridge,g='';w.Bridge={bad:function(t){g=t}};w.onerror('错了','a/b.js',1,2);w.Bridge=b;return g})(window)`) === '错了 b.js:1:2', '页面出错会说一声'); await js('DK.frame.bad=true;1'); await to('hud'); check(!/set/.test(await kept()), '出过错的不留，下次从头打开', await kept()); await js('deckTrim();1'); check(!await kept() && await inn('!!S'), '内存紧张：留着的马上全拿掉，正看着的不动');
      await js(`window.__made=0;(function(m){window.deckMake=function(id){__made++;return m(id)}})(deckMake);deckGo('cluster');deckGo('cluster');deckGo('cluster');1`); check(await till('DK.frame.ok') && await js('__made') === 1, '正在打开时又点了两下：等它，不从头再来', await js('__made'));
      await js(`deckGo('set');deckGo('eyes');1`); check(await wait(`typeof S!=='undefined'&&S&&$('.cam')`) && !/set/.test(await kept()) && await till('__mock.deck.eyes.length===4'), '还没打开好就换走：不留，也不乱');
      /* 网页刚开始打开的那一下，里面是空的，连 <html> 都没有。这时去喊话那边，也要整个换过去 */
      await js(`deckGo('set');deckTrim();deckGo('eyes');Object.defineProperty(DK.frame.contentWindow.document,'documentElement',{get:function(){return null}});goSide('talk');1`).catch(() => 0);
      check(await js(`tab!=='deck'&&!DK.frame&&!document.querySelector('.dk iframe.on')&&$('#view').children.length>0`) && await eyes() === 0, '刚点开就去喊话那边：整个换过去，摄像头也放开'); await js(`goSide('cockpit');1`); await wait(`typeof S!=='undefined'&&S&&$('.cam')`);
      await press('.cam[data-v=q7]'); await to('cluster'); await press(on('edit')); check(await wait(`$('#ed')`) && await till('DK.full'), '打开编辑'); await js(`deckGo('hud');1`); check(!await js('DK.full') && await till(`DK.at==='hud'&&DK.frame.className==='on'`), '编辑到一半换走：存好、收起来，退出整屏'); await js(`deckGo('cluster');1`); check(await wait(`typeof S!=='undefined'&&S&&$('.big .foot .btn')&&!$('#ed')&&!Editor.on`), '回来是平常的样子');
      await clean('换页');
    },

    /* 影像：四格的位置、一路放大、换边、转向弹出、悬浮窗 */
    async deyes() {
      const eyes = () => js('JSON.stringify(__mock.deck.eyes)').then(JSON.parse), cell = id => js(`(function(){var f=DK.frame.getBoundingClientRect(),r=DK.frame.contentDocument.querySelector('.cam[data-v=${id}]').getBoundingClientRect();return [f.left+r.left,f.top+r.top,r.width,r.height]})()`);
      await open('eyes', 'S.cams.ring.on=false;S.cams.set.ring=false');
      check(/看车四周的画面/.test(await word('.cams')) && !(await eyes()).length, '没打开：说清楚怎么取画面，不占摄像头');
      await shot('deck-eyes-off');
      await press('.cams ' + on('ring'));
      check((await last('camSet')).set.ring === true && await wait(`document.querySelectorAll('.cam').length===4`), '打开以后是四格');
      let l = await eyes(), c = await cell('q7'), s = l.filter(x => x.seat === 'left')[0];
      check(l.length === 4 && ['front', 'rear', 'left', 'right'].every(k => l.some(x => x.seat === k && x.slot === 'eye-' + k)), '前后左右都报给了车机', JSON.stringify(l));
      check(s && Math.abs(s.x - c[0]) < 12 && Math.abs(s.y - c[1]) < 12 && Math.abs(s.w - c[2]) < 24 && Math.abs(s.h - c[3]) < 24, '画面垫的位置和格子对得上', JSON.stringify([s, c]));
      check(await inn(`getComputedStyle(document.body).backgroundColor`) === 'rgba(0, 0, 0, 0)' && await js(`/rgba\\(0, 0, 0, 0\\)|transparent/.test(getComputedStyle(document.querySelector('.dk')).backgroundColor)`), '格子底下是透的，看得到画面');
      check(/正在打开/.test(await word('.cam[data-v=q6]')), '画面没来以前写着正在打开');
      await js(`__mock.up.ver='2.1';__mock.up.ask=true;refresh()`); await sleep(1500); await js('refresh()'); check(await js('S.ask&&!sheetPaint'), '正看着影像，有新版也不弹');
      await js(`deckEye('eye-front','');deckEye('eye-left','原车正在用，用完会自己接上');1`);
      check(await inn(`$('.cam[data-v=q6]').classList.contains('seen')&&!$('.cam[data-v=q6] span').textContent`) && /原车正在用/.test(await word('.cam[data-v=q7]')), '来了就不写字；没有的写为什么');
      await shot('deck-eyes');
      await calm('影像');
      /* 放大一路 */
      await press('.cam[data-v=q7]');
      l = await eyes(); check(l.length === 1 && l[0].seat === 'left' && l[0].w > 1200 && /左/.test(await word('.top h1')), '点一格就放大，只留这一路', JSON.stringify(l));
      await shot('deck-eyes-one');
      await press(on('camTurn')); check((await last('camLook')).look.turn === 90 && await wait(`/已经转了 90°/.test($('.scroll').textContent)`), '能转 90 度');
      await press(on('camFlip')); check((await last('camLook')).look.flip === true, '能左右翻');
      await press(on('camView', 'flat')); check((await last('camLook')).look.view === 'flat' && (await eyes())[0].view === 'flat', '能拉直');
      check(!await has('[data-lvl=camX]'), '没放大，就没有左右上下'); await slide('zoom', .5); check((await last('camLook')).look.zoom > 1.5 && await wait(`$('[data-lvl=camX]')`), '放大以后能挪着看');
      await press(on('seat', 'right')); await sleep(200);
      check(await js(`__mock.deck.S.cams.list.map(function(q){return q.id+q.seat}).join()`) === 'q4rear,q5left,q6front,q7right', '标错了边：两路换过来，四路都在');
      await press(on('seat', 'left')); await sleep(200);
      await js('goBack();1'); check(await wait(`document.querySelectorAll('.cam').length===4`) && (await eyes()).length === 4, '返回键回到四路');
      /* 打转向 */
      check(await inn(`/再点“都对”/.test($('.scroll').textContent)`), '没核对过，先不给转向弹出那几项'); await line('四路都标对了吗？'); check(await count('camSure') === 1, '都对');
      await line('打转向时弹出那一侧'); check((await last('camSet')).set.turn === true && await wait(`$('[data-k=turnAt]')`), '打开转向弹出，下面多出几项');
      await press('[data-k=turnAt][data-v=both]'); await press('[data-k=turnSize][data-v="2"]'); check((await last('camSet')).set.turnSize === 2, '大小送过去的是数字'); await press(on('camTry', 'right')); check((await last('camTry')).side === 'right', '能试一下右边');
      await change(`S.cams.need='overlay';S.cams.set.float=true`); check(await wait(`/还缺“悬浮窗”权限/.test($('.scroll').textContent)`), '缺悬浮窗权限：说一声'); await shot('deck-eyes-set');
      await press(on('overlay')); check(await js(`__mock.d.perm||__mock.deck.perm||1`), '去给权限');
      await press('[data-k=floatWhat][data-v=left]'); check((await last('camSet')).set.floatWhat === 'left', '悬浮窗能放左边那一路');
      await change(`S.cams.trouble='上次打开摄像头后，车机重启了'`); check(await wait(`/车机重启了/.test($('.cam span').textContent)`) && !(await eyes()).length, '出了毛病：写在格子里，不再要画面');
      await change(`S.cams.locked=true`); check(await wait(`!$('.cam')&&/车机重启了/.test($('.cams').textContent)`), '锁住了：说清楚为什么'); await shot('deck-eyes-locked');
      await press('.cams ' + on('camAgain')); check(await wait(`document.querySelectorAll('.cam').length===4`) && (await eyes()).length === 4, '点“再试一次”，接着要画面');
      check(/正在打开/.test(await word('.cam[data-v=q6]')), '以前有过画面的，重新从“正在打开”写起');
      await js(`__mock.d.moving=true;deckGo('set');1`); check(await till(`__mock.deck.eyes.length===0`), '离开这一页，摄像头马上放开');
      await sleep(1400); await js('refresh()'); check(await js('S.ask&&S.moving&&!sheetPaint'), '开着车，换了页也不弹');
      await js(`__mock.d.moving=false;refresh()`); check(await till(`sheetKind==='update'&&/有新版 2.1/.test($('#sheet').textContent)`), '停下来再弹'); await js('goBack();1'); check(await till(`!sheetPaint&&!S.ask`), '忽略了就不再弹');
      await open('eyes', 'S.cams.ring=null;S.cams.list=[]'); check(/没有找到环视摄像头/.test(await word('.cams')), '没有这几路的车：说没有找到'); await press('.cams ' + on('page')); check(await till(`DK.at==='set'`), '带去看数据连没连上');
      await clean('影像');
    },

    /* 设置，前三项：车辆数据、投屏、导航和音乐 */
    async dset() {
      await open('set');
      check(await inn(`document.querySelectorAll('.item').length`) === 9 && await word('.top h1') === '车辆数据' && /只读/.test(await word('.top p')), '九项，先看车辆数据，写着只读');
      await shot('deck-set');
      await calm('设置');
      await line('读转速、油门和水温'); check((await last('bus')).on === false && await wait(`S.bus===false`) && /车上有异常就关掉它/.test(await note('读转速、油门和水温')), '能关掉读总线');
      await line('读车窗、天窗和车外温度'); check((await last('keys')).on === false, '能关掉读车窗');
      await change('S.qnx=false'); check(await wait(`/没有连接，仪表上没有车速/.test($('.scroll').textContent)`), '没连上：说仪表上会没有车速'); await line('实车数据'); check((await last('qnxlink')).on === true && await wait('S.qnx'), '点一下就连');
      /* 车型配置 */
      await line('车型配置'); check(await wait(`deep==='spec'&&/坦克 400/.test($('.scroll').textContent)`) && await has('.top ' + on('up')), '车型配置是下一层，有返回');
      await sleep(200); await shot('deck-spec');
      await press(on('specFind')); check(await wait(`/别的车（2025 款）/.test($('#sheet').textContent)`), '从文件找到一份'); await sleep(300); await press('#sheet ' + on('take'));
      check(await wait(`/收下了，现在用它吗/.test($('#sheet').textContent)`), '收下以后问用不用'); await key('使用'); check((await last('spec')).do === 'list' || await count('spec') > 2, '换成它'); check(await wait(`S.spec.id==='other-car-2025'`), '换好了');
      await press(on('specUse', 'tank400-hi4t-2024')); check(/读到的数会先清掉/.test(await sheet()), '换回来，先说会清掉读到的数'); await key('换'); await wait(`S.spec.id==='tank400-hi4t-2024'`);
      await press(on('specDrop', 'other-car-2025')); await key('删除'); check(await wait(`Spec.got.list.length<3&&!Spec.got.list.some(function(q){return q.id==='other-car-2025'})`), '别人的能删');
      await press(on('specShare')); await key('好'); check(await toast('坦克 400.json'), '导出，说存在哪'); await press(on('specNet')); check(await wait(`/还没有别的车型/.test($('#sheet').textContent)`), '网上没有，说没有'); await js('goBack();1');
      await js('goBack();1'); check(await wait(`!deep&&at==='data'`), '返回键退回上一层');
      /* 车上读到的数据 */
      await line('车上读到的数据'); check(await wait(`document.querySelectorAll('.val').length>60`) && await wait(`/^\\d/.test(($('.val[data-v=coolant] .t')||{}).textContent)`), '一项一项列着，水温有数', await word('.val[data-v=coolant]'));
      await sleep(300); await shot('deck-vals');
      check(await wait(`$('${on('valSee', 'none')}')`), '能只看没收到的'); await press(on('valSee', 'try')); const few = await inn(`document.querySelectorAll('.val').length`); check(few > 0 && few < 60, '只看待核对的', few); await press(on('valSee', ''));
      await press('.val[data-v=speed]'); check(await wait(`Sheet.is('val')&&/日志 PRO 65537/.test($('#sheet').textContent)`), '点车速：从哪几处来、各说多少'); await sleep(300); await shot('deck-val'); await press('#sheet ' + on('say')); check((await last('spec')).do !== 'say' ? await js(`__mock.deck.calls.some(function(c){return c.act==='spec'&&c.do==='say'})`) : true, '说它不对，记给车机'); await js('goBack();goBack();1');
      /* 投屏 */
      await item('cast'); await shot('deck-cast'); await line('开机自动投屏'); check((await last('auto')).on === false, '开机自动投屏能关');
      await line('仪表用哪块屏'); check(/屏 2/.test(await sheet()) && /屏 3/.test(await sheet()), '能换一块屏'); await press('#sheet ' + on('one', 3)); check((await last('pick')).display === 3 && (await last('pick')).out === 'cluster', '换的是仪表那块'); await change('S.outs[0].pick=2');
      await change(`S.draw=''`); await wait('S.draw===""'); await press(on('drawBy', 'old')); check((await last('draw')).v === 'old', '能换旧版的画法'); await line('视频换一种放法'); await webbed({videoOld: true}, '视频能换一种放法'); await line('恢复原厂画面'); check(await count('restoreAll') === 1, '恢复原厂画面');
      /* 导航和音乐 */
      await item('nav'); await change(`S.sources.push({name:'高德',state:'自带的高德在导航，只有几点到；转向要用高德地图车机版'})`); check(await wait(`/只有几点到；转向要用高德地图车机版/.test($('.scroll').textContent)`), '写着高德给了什么、还差什么'); await shot('deck-nav'); await line('联网找歌词'); check((await last('lrc')).on === true, '联网找歌词要自己开'); await change(`S.song.last='没找到：小城灯火 / 陈小雨（3:43）'`); check(await wait(`/没找到：小城灯火 \\/ 陈小雨（3:43）/.test($('.scroll').textContent)`), '写着找的是哪一首、找到没有'); await line('高德地图'); check(/9\.5/.test(await sheet()) && /自带的高德/.test(await sheet()), '说明要哪一版高德，自带的为什么不行'); await key('知道了');
      await clean('设置');
      /* 没有现成配置的车机：问一次是不是这款车。关掉就是先不选，不能当成选了 */
      const did = d => js(`__mock.deck.calls.filter(function(c){return c.act==='spec'&&c.do==='${d}'}).length`), odd = more => open('set', 'Object.assign(S.spec,{fits:false' + (more || '') + '})'), asks = () => wait(`Sheet.is('ask')&&/这台车是/.test($('#sheet').textContent)`);
      await odd(); check(await asks(), '认不出的车机：问是不是这款车'); await sleep(300); await shot('deck-ask'); await js('goBack();1'); check(!await sheet() && await till(`__mock.deck.S.spec.asked===true`) && await did('keep') === 0, '返回键关掉：记下问过了，不算选了');
      await odd(); await asks(); await sleep(300); await press('#sheet .x'); check(await till(`__mock.deck.S.spec.asked===true`) && await did('keep') === 0, '点叉关掉也一样');
      await odd(); await asks(); await sleep(300); await key('先用着'); check(await till(`__mock.deck.S.spec.picked===true`) && await did('later') === 0, '说先用着，才是选了它');
      await odd(); await asks(); await sleep(300); await key('看看别的配置'); check(await wait(`deep==='spec'`) && await did('later') === 1 && await did('keep') === 0, '去看别的配置，还不算选了');
      await odd(); await asks(); await js(`deckGo('cluster');1`); await till(`DK.at==='cluster'`); await sleep(300); check(await did('later') === 0, '没答就换到别的页，不算');
      await odd(',asked:true'); await sleep(1500); check(!await sheet(), '问过了，再打开不问');
    },

    /* 设置，后几项：我的车、方向盘加热、图片和视频、手机连接、诊断 */
    async dcar() {
      await open('set');
      await item('car'); check(await wait(`rig||$('.rig')`), '三维车那一块在'); await sleep(900); await shot('deck-car');
      await press(on('paint', '#9b1f1f')).catch(() => press('.dots button', 1)); check(!!(await last('web')).set.paint, '换颜色'); await press(on('skin') + '[data-v]:not([data-v=""]):not([data-v=my])'); check(!!(await last('web')).set.wrapSkin && await wait(`$('[data-k=wrapHow]')`), '换车衣，底下多出贴在哪');
      await press('[data-k=wrapHow][data-v=hood]'); await webbed({wrapHow: 'hood', wrapSize: 1}, '只贴机盖'); await slide('wrapSize', .8); check((await last('web')).set.wrapSize > 1.5, '大小能拖');
      await press(on('skin', 'my')); check(await wait(`Sheet.is('choose')`), '自己的图片：先挑一张'); await sleep(300); await press('.shots button'); check(await wait(`S.set.wrap==='p1'&&!S.set.wrapSkin`) && (await last('takePhoto')).wrap === true, '挑好就贴上'); await press(on('skin', '')); await webbed({wrap: '', wrapSkin: ''}, '不贴');
      await press(on('carUse', 'suv')); await webbed({car: 'suv'}, '换车模'); await press(on('carFiles')); await wait(`Sheet.is('carFiles')`); await sleep(300); await press('#sheet .line'); check(await wait(`MINE.length===2`) && /Download/.test((await last('takeCar')).path), '导入一辆'); await press(on('carDrop', 'new')); await key('删除'); check(await wait(`MINE.length===1`), '也能删');
      /* 方向盘加热 */
      await item('heat'); await line('不知道开没开', 1); check((await last('steerHeat')).on === true && await wait(`S.steerHeat.on===true&&$('.scroll .t').textContent==='开着'`), '打开加热，写着开着'); await line('开着'); check((await last('steerHeat')).on === false, '关掉'); await line('找不到按钮？'); check(await toast('记下来了'), '能记下来上报');
      await change('S.steerHeat.service=false'); check(await wait(`/要先打开“无障碍”/.test($('.scroll').textContent)`), '没开无障碍：告诉去哪开');
      /* 图片和视频 */
      await item('media'); await press(on('pickMedia')); check(await wait(`Sheet.is('choose')&&$('#sheet .shots svg')`), '图片和视频都列'); await sleep(300); await shot('deck-choose'); await press('.shots button'); check(await wait(`S.media.length===2`) && /山路\.mp4/.test((await last('takeMedia')).path), '加一段视频');
      await change(`S.slim={name:'山路.mp4',at:35}`); check(await wait(`/正在压小 35%/.test($('.scroll').textContent)`), '太大的在后台压小，写着压到哪了'); await change('S.slim=null');
      await press(on('mediaUp')); check((await last('mediaMove')).dir === -1 && await wait(`S.media[0].name==='山路.mp4'`), '能往前挪'); await press(on('mediaDrop', '山路.mp4')); await key('删除'); check(await wait(`S.media.length===1`), '能删'); await press('[data-k=mediaFit][data-v=contain]'); await webbed({mediaFit: 'contain'}, '整张都看到');
      /* 手机连接：和喊话那边的是同一份 */
      await item('phone'); check(await wait(`/小米 14已允许，自动连接/.test($('.scroll').textContent)`) && /没有手机连接/.test(await note('当前连接')), '手机连接：允许过的手机列着'); await shot('deck-phone');
      await js(`__mock.d.phone.peer='小米 14';refresh();1`); check(await wait(`$('.item.cur .d').textContent==='小米 14'`) && /小米 14/.test(await note('当前连接')), '手机连上了，这里跟着变'); await line('当前连接'); check(await js(`__mock.d.phone.peer===''`) && await wait(`$('.item.cur .d').textContent==='没有手机连接'`), '能断开');
      await line('允许手机连接'); check(await js('__mock.d.set.phone===false||__mock.d.phone.on===false') && await wait(`$('.item.cur .d').textContent==='不允许'`), '能不让手机连'); await line('允许手机连接'); check(await wait(`$('.item.cur .d').textContent==='没有手机连接'`), '再打开');
      for (const [t, q] of [['安装手机端', '手机当话筒'], ['网页传文件', '手机传入']]) { await line(t); check(await till(`document.querySelector('#mask')&&/${q}/.test(document.querySelector('#sheet').textContent)&&document.querySelector('#sheet .qr')`), t + '：二维码盖在上面'); await sleep(250); await shot('deck-phone-' + (q === '手机传入' ? 'in' : 'qr')); await js('closeSheet();1'); await sleep(250); }
      await line('小米 14'); check(await js('__mock.d.phone.list.length') === 0 && await wait(`!/小米 14/.test($('.scroll').textContent)`), '能移除允许过的手机');
      /* 诊断 */
      await item('check'); await press('[data-do=demo][data-v=trail]'); check((await last('demo')).scene === 'trail' && await wait(`$('[data-do=demo].cur').dataset.v==='trail'`), '演示越野，按钮亮的是它'); await press('[data-do=demo][data-v=""]'); check((await last('demo')).on === false, '关掉演示');
      await line('测画面快慢'); check(await wait(`/正在测“越野”，第 1 个，一共 12 个/.test($('.scroll').textContent)`), '测画面快慢，写着测到哪了'); await line('测画面快慢'); check(await wait(`/跟不上的：机甲舱/.test($('.scroll').textContent)&&/31 帧，卡/.test($('.scroll').textContent)`), '测完写着哪几套跟不上'); await shot('deck-check');
      await change('S.safe=true'); check(await wait(`/正在安全模式/.test($('.scroll').textContent)`), '安全模式在这里也能解除'); await press('.scroll ' + on('safeOff')); check(await wait('!S.safe'), '解除了');
      await clean('设置');
      check(!/上报问题/.test(await word('.scroll')), '不能直接发给作者的安装包：不放上报'); await js(`__mock.d.tell=true;pullSetup();1`); await item('media'); await item('check'); await line('上报问题');
      check(await till(`tab==='setup'&&page==='bug'&&/座舱数据不对/.test(document.querySelector('.detail .scroll').textContent)`), '诊断里点上报，直接到喊话那边的上报页');
      /* 喊话那边的「设置 → 通用」也有常用的几项：直接打开，按返回键回来 */
      await tap('[data-do="page:gen"]'); await till(`!!document.querySelector('[data-do="deckItem:heat"]')`); await sleep(150); await shot('deck-often');
      for (const k of ['heat', 'files', 'media']) {
        await tap('[data-do="deckItem:' + k + '"]'); check(await till(`tab==='deck'&&DK.at==='set'&&DK.frame&&DK.frame.className==='on'`) && await wait(`at==='${k}'&&!deep&&$('.item.cur').dataset.v==='${k}'`), '从通用直接打开：' + k); await sleep(150);
        await js('deckBack();1'); check(await till(`tab==='setup'&&page==='gen'`), '返回键回到通用'); await js('deckAge(' + (k === 'files') + ');1');
      }
      await js(`Do.deckItem('heat');deckSide('talk');deckSide('deck');deckBack();1`); check(await till(`tab==='deck'&&DK.at==='panel'`), '自己换过边以后，返回键还是回面板');
    },

    /* 文件：进出文件夹、选、复制、移动、改名、删 */
    async dfiles() {
      const names = () => inn(`Array.from(document.querySelectorAll('.scroll .file .t')).map(function(e){return e.textContent}).join()`), pickOne = n => press(on('fpick', n)), list = code => wait(`(function(l){return ${code}})(Box.items||[])`);
      await open('set'); await press('.item' + on('at', 'files'));
      check(await wait(`Box.root==='disk'&&Box.items&&Box.items.length===4`) && /剩 .*共/.test(await word('.top p')), '先看整个车机存储，写着还剩多少', await word('.top p'));
      check(/^Download,Music,/.test(await names()) || /^Music,Download,/.test(await names()), '文件夹排在前面', await names()); await sleep(200); await shot('deck-files');
      await press(on('fsort', 'size')); check(/海边\.jpg,说明\.txt$/.test(await names()), '能按大小排', await names());
      await press(on('fopen', 'Download')); check(await wait(`Box.path==='Download'&&Box.items`) && /车机存储 › Download/.test(await word('.top p')), '点文件夹进去，上面写着在哪');
      await press(on('fopen', '海边.jpg')); check(await wait(`$('#sheet img.whole')`), '点图片就看'); await sleep(300); await js('goBack();1');
      await press(on('fopen', '说明.txt')); check(await wait(`Box.pick['说明.txt']`) && /选了 1 个/.test(await word('.detail>.foot')), '看不了的，点一下就是选中');
      await pickOne('海边.jpg'); check(/选了 2 个/.test(await word('.detail>.foot')) && !await has(on('fname')), '选两个，就没有改名了'); await shot('deck-files-pick');
      await press(on('fcopy')); check(/复制 2 个到哪里/.test(await word('.detail>.foot')), '复制：再去要放的文件夹');
      await js('goBack();1'); await wait(`Box.path===''&&Box.items`); await press(on('fopen', 'Music')); await wait(`Box.path==='Music'&&Box.items`); await press(on('fpaste'));
      check(await wait(`Box.path==='Music'&&(Box.items||[]).length===2`) && await toast('复制了 2 个文件') && (await js(`JSON.stringify(__mock.deck.calls.filter(function(c){return c.do==='copy'})[0])`)).includes('"toPath":"Music"'), '放进去，做完说一声，单子自己更新');
      await pickOne('说明.txt'); await press(on('fname')); await inn(`$('#sheet .field').value='看我.txt';1`); await key('好'); check(await list(`l.some(function(q){return q.name==='看我.txt'})`), '改名');
      await press(on('fmkdir')); await inn(`$('#sheet .field').value='新的';1`); await key('好'); check(await list(`l.some(function(q){return q.name==='新的'&&q.dir})`), '新建文件夹');
      await pickOne('看我.txt'); await press(on('fmove')); await press(on('fopen', '新的')); await wait(`Box.path==='Music/新的'&&Box.items`); await press(on('fpaste')); check(await list(`l.length===1&&l[0].name==='看我.txt'`), '移动过去'); await js('goBack();1');
      check(await wait(`Box.path==='Music'`) && await list(`l.length===2&&!l.some(function(q){return q.name==='看我.txt'})`), '原来那里没有了');
      await pickOne('新的'); await press(on('fkill')); check(await wait(`/删除“新的”/.test($('#sheet').textContent)`) && /删掉就没了/.test(await sheet()), '删以前说有多少、删了找不回来'); await shot('deck-files-kill'); await key('取消'); check(!await js(`__mock.deck.calls.some(function(c){return c.do==='delete'})`), '取消就不删');
      await press(on('fkill')); await wait(`Sheet.is('ask')`); await key('删除'); check(await list('l.length===1'), '确定才删');
      await change('deck.slow=true'); await pickOne('海边.jpg'); await press(on('fcopy')); await press(on('fpaste')); check(await wait(`/正在复制/.test($('.detail>.foot').textContent)&&/25%/.test($('.detail>.foot').textContent)`), '大文件要一会儿：底下写着做到几成'); await press(on('fstop')); check(await wait(`S.job.over`) && await toast('停下了'), '能停');
      await press(on('root', 'inbox')); check(await wait(`Box.root==='inbox'`), '能换到别的地方');
      await change(`S.sources.push({name:'存储',state:'没有权限',action:'去允许'})`); check(await wait(`/还看不到整个车机存储/.test($('.scroll').textContent)`), '没给存储权限：说少了什么'); await line('还看不到整个车机存储');
      await clean('文件');
    },

    /* 每一页、每个弹层：按钮够大、字够大、没有切掉的字。深色一遍，浅色一遍 */
    /* 悬浮球停在哪里：平常是左边那一列最下面，整屏时是那一页自己留的一块。它是盖在上面的另一个窗口，底下不能有能点的、能看的 */
    async dball() {
      const look = () => js(`(function(){var r=__mock.deck.bay,k=devicePixelRatio,u=parseFloat(document.documentElement.style.fontSize)/100,o=[],i,x,y,e,f;
        if(!r)return '没有给它留地方';
        if(r[2]/k/u<120||r[3]/k/u<88)o.push('太小 '+Math.round(r[2]/k/u)+'×'+Math.round(r[3]/k/u));
        for(i=0;i<49;i++){x=(r[0]+r[2]*(i%7+.5)/7)/k;y=(r[1]+r[3]*(Math.floor(i/7)+.5)/7)/k;
          e=document.elementFromPoint(x,y);
          if(e&&e.tagName==='IFRAME'){f=e.getBoundingClientRect();e=e.contentDocument.elementFromPoint(x-f.left,y-f.top)}
          if(!e)o.push('出了屏 '+Math.round(x)+','+Math.round(y));else if(e.closest('button,a,input,canvas,svg,b,p,span,h1,h2,img,.mod,.view'))o.push('挡住 '+(e.id||e.className||e.nodeName)+' '+(e.textContent||'').trim().slice(0,12))}
        return Array.from(new Set(o)).join('；')})()`);
      const fine = async what => { await sleep(350); const bad = await look(); check(!bad, '悬浮球停的地方什么也不挡：' + what, bad + ' ' + JSON.stringify(await js('__mock.deck.bay'))); };
      for (const [p, t] of [['cluster', '仪表'], ['hud', 'HUD'], ['eyes', '影像'], ['set', '设置']]) { await open(p); await fine(t); }
      const home = await js(`JSON.stringify([__mock.deck.bay[0]+__mock.deck.bay[2]<=__mock.deck.edge+1,document.querySelector('#stop').getBoundingClientRect().height/parseFloat(document.documentElement.style.fontSize)])`).then(JSON.parse);
      check(home[0] && home[1] > .87, '它在左边那一列里，底下的「停止」还够大', JSON.stringify(home));
      /* 整屏：编辑画面、面板 */
      await open('hud', 'S.parked=true'); await press(on('edit')); await wait(`$('.tl')`); await fine('编辑画面');
      check(await js('__mock.deck.edge') === 0, '整屏时左边没有那一列'); await shot('deck-ball-edit');
      await inn('Editor.close();1'); await fine('退出编辑'); check(!await inn(`document.documentElement.classList.contains('whole')`), '退出来，留的地方收回去');
      await js(`deckGo('panel');1`);
      if (!await till(`DK.at==='panel'&&DK.frame&&DK.frame.className==='on'`)) throw new Error('面板没有打开');
      await sleep(600); await fine('面板'); await shot('deck-ball-panel');
      await js('Mega.full(true);1'); await fine('面板铺满整屏'); await shot('deck-ball-full');
      /* 不想要就关掉：不留空位，「停止」还在最下面。在手机上关，正开着的这一页也跟着变 */
      await js('__mock.d.set.ball=false;1');
      check(await till(`__mock.deck.bay===null`) && !await inn(`(document.querySelector('.bay')||{offsetWidth:0}).offsetWidth`), '面板铺满时关掉悬浮球：底栏不给它留地方'); await shot('deck-ball-off-full');
      await js('goBack();1'); await sleep(350);
      const low = await js(`(function(){var a=document.querySelector('#stop').getBoundingClientRect(),r=document.querySelector('#rail').getBoundingClientRect(),b=document.querySelector('.bay').getBoundingClientRect();return [b.width,Math.round(r.bottom-a.bottom)]})()`);
      check(low[0] === 0 && low[1] >= 0 && low[1] < 40 && await js('__mock.deck.bay===null&&__mock.deck.edge>0'), '关掉以后：左边不留空位，「停止」还在最下面', JSON.stringify(low)); await shot('deck-ball-off');
      await js('__mock.d.set.ball=true;1'); check(await till(`__mock.deck.bay`), '又打开：位置回来'); await fine('面板退出整屏');
      await js('Mega.full(true);1'); await sleep(100); await js(`go('talk');1`); await sleep(100);
      check(await js('__mock.deck.bay===null&&__mock.deck.edge===0&&!DK.full'), '到了喊话那一边，没有它的地方'); await js(`go('deck');1`); await fine('从喊话回来');
      /* 响着的时候，左下角照样能停 */
      await js(`Mega.say(S.quick[0].ref);1`); check(await till(`document.querySelector('#stop.live')`), '车外响着，左下角是「停止」'); await shot('deck-ball-live');
      await tap('#stop.live'); check(await till(`!document.querySelector('#stop.live')`), '点一下就停');
      /* 仪表盘开着时，也在老地方关它 */
      await js(`go('talk');go('setup');1`); await till(`U&&document.querySelector('.list .item')`); await tap('[data-do="page:ball"]');
      check(await till(`document.querySelector('[data-do="set.ball:0"]')`) && await js(`!document.querySelector('[data-do^="set.autostart"]')`), '仪表盘开着：悬浮球照样能关'); await shot('deck-ball-set');
      await tap('[data-do="set.ball:0"]'); check(await till(`__mock.d.set.ball===false&&document.querySelector('[data-do="set.ball:1"]')`), '关掉了');
      await js(`go('deck');1`); check(await till(`S.deck.ball===false&&tab==='deck'`) && await till(`!document.querySelector('.bay').offsetWidth`) && await js('__mock.deck.bay===null'), '回座舱：没有给它留的空位');
    },
    async dfit() { await fits(''); },
    async dlight() { await fits('&theme=light'); }
  };

  async function fits(theme) {
    const look = () => inn(`(function(){var u=unit()/100,o=[],all=function(s,f){document.querySelectorAll(s).forEach(f)},name=function(e){return (e.textContent||e.className).trim().slice(0,14)},over=function(e){var s=getComputedStyle(e).overflowX;return s!=='visible'};
      all('button,.lvl,.sw',function(e){var b=e.getBoundingClientRect();if(!b.width||e.closest('.tl,.inks,.stp,.lay,.looks em'))return;if(e.classList.contains('sw')){if(Math.abs(b.width/u-124)>1||Math.abs(b.height/u-70)>1)o.push('开关变形 '+e.dataset.v);return}if(Math.min(b.width,b.height)/u<87.5)o.push('小 '+name(e)+' '+Math.round(b.width/u)+'×'+Math.round(b.height/u))});
      all('body *',function(e){if(e.closest('.view,.eds,svg,script,style')||!e.getBoundingClientRect().width||![].some.call(e.childNodes,function(n){return n.nodeType===3&&n.data.trim()}))return;var f=parseFloat(getComputedStyle(e).fontSize)/u;if(f<24.9)o.push('字小 '+name(e)+' '+f.toFixed(1))});
      all('.btn,.seg button,.pick button,h1,h2,.lvl span,.dots button,.line .t:not(.cut),.item .t,.keys4 .btn',function(e){if(e.clientWidth&&e.scrollWidth>e.clientWidth+1)o.push('挤出去 '+name(e)+' '+e.scrollWidth+'>'+e.clientWidth)});
      all('.btn,.seg button,.pick button,.lvl span',function(e){var h=parseFloat(getComputedStyle(e).lineHeight)||1.3*parseFloat(getComputedStyle(e).fontSize),r=document.createRange(),t=[].filter.call(e.childNodes,function(n){return n.nodeType===3})[0];if(!t||!e.clientWidth)return;r.selectNodeContents(t);if(r.getBoundingClientRect().height>h*1.6)o.push('折行 '+name(e))});
      all('button,.lvl,h1,h2',function(e){var b=e.getBoundingClientRect(),p=e.parentElement;if(!b.width||e.closest('.view'))return;while(p&&!/auto|scroll/.test(getComputedStyle(p).overflowY+getComputedStyle(p).overflowX))p=p.parentElement;if(!p&&(b.bottom>innerHeight+1||b.right>innerWidth+1||b.top<-1||b.left<-1))o.push('出屏 '+name(e))});
      if(document.documentElement.scrollWidth>innerWidth)o.push('整页能横着滚');return Array.from(new Set(o)).join('；')})()`);
    const seen = [], see = async what => { await sleep(350); const t = await look(); if (t) seen.push(what + ' ' + t); };
    const say = theme ? '浅色 ' : '';
    await open('cluster', `S.parked=true;S.draw=''`, theme); await see(say + '仪表'); await press(on('part', 'more')); await see(say + '仪表选项');
    for (const [n, c] of [['自选背景', 'DO.photoSet()'], ['图片视频', `Sheet.close();DO.media()`], ['挑图片', `Sheet.close();pickMedia()`], ['问停车', `Sheet.close();DO.project()`]]) { await inn(c + ';1'); await see(say + n); }
    await inn('while(Sheet.close());Editor.open(PAGE);1'); await wait(`$('.tl')`); await see(say + '编辑'); await inn(`$('.tl[data-v=cam]').click();1`); await see(say + '编辑一个'); await inn(`$('.tl[data-v=table]')&&$('.tl[data-v=table]').click();1`); await see(say + '编辑另一个'); if (theme) await shot('deck-light-edit');
    await open('hud', `S.set.hudOem='mid';S.set.hudMid=true`, theme); await see(say + 'HUD'); await press(on('part', 'more')); await see(say + 'HUD 选项');
    await open('eyes', `S.cams.ring.sure=true;S.cams.set.turn=true;S.cams.set.float=true;S.cams.need='overlay'`, theme); await see(say + '影像'); if (theme) await shot('deck-light-eyes'); await inn(`DO.eye('q7');1`); await see(say + '一路'); await open('eyes', 'S.cams.ring.on=false', theme); await see(say + '影像没开');
    await open('set', `S.draw='';S.safe=true`, theme);
    for (const k of ['data', 'cast', 'nav', 'car', 'heat', 'media', 'files', 'phone', 'check']) { await inn(`DO.at('${k}');1`); await see(say + '设置 ' + k); if (theme && k === 'car') await shot('deck-light-car'); }
    await inn(`DO.at('files');Box.pick={a:true};draw();1`); await see(say + '选中文件'); await inn(`DO.spec();1`); await see(say + '车型配置'); await inn(`DO.vals();1`); await sleep(500); await see(say + '读到的数据'); await inn(`DO.val('speed');1`); await see(say + '一个数');
    check(!seen.length, say + '按钮够大、字够大、没有切掉的', '\n          ' + seen.join('\n          '));
  }
};
/* 拍说明里的截图也用这辆假车（tools/make-shots.js） */
Object.assign(module.exports, {car, SAMPLE});
