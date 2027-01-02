/*
 * 假的手机原生接口，让手机端界面能在电脑浏览器里跑。车机那头直接用 car/test/mock_host.js 的假接口。
 * 字段和 Host.java 一致，由 contract_test.js 核对。
 */
(function () {
  var car = window.__mock, now = Date.now, q = new URLSearchParams(location.search), t0 = 0;
  var d = {phase: q.get('phase') || 'on', why: q.get('why') || '', code: '4821', car: '坦克 400', host: '192.168.43.1', version: q.get('oldcar') || '1.8.0',
    found: [], cars: q.get('first') ? [] : [{id: 'c1', name: '坦克 400', host: '192.168.43.1'}], lan: q.get('lan') !== '0',
    busy: false, own: false, air: false, song: false, mode: 'hold', opened: false, always: false, defer: false, to: q.get('to') || 'out', sense: 1, nr: true, awake: true, mic: q.get('mic') !== '0', jobs: [], app: '1.8.0', tell: q.get('tell') === '1', noticed: !q.get('notice'), guided: !q.get('guide'), lettered: q.get('letter') ? '' : '2.0', deck: q.get('deck') === '1', said: {mic: false, song: false}, wrong: q.get('wrong') === '1', dark: q.get('theme') !== 'light'};
  /** 地址里写了 ?oldcar=，而且比 1.n 还早。没写的，不管版本号写着几，功能都是全的 */
  function old(n) { return !!q.get('oldcar') && +d.version.split('.')[1] < n; }
  /** 1.10.2 以前：车外放歌是车里车外一起响，不能点歌、去原唱 */
  function both() { return old(10) || !!q.get('oldcar') && /^1\.10\.[01]/.test(d.version); }
  /** 1.10.5 以前没有音色，行车语只有女声、男声 */
  function plain() { return old(10) || !!q.get('oldcar') && /^1\.10\.[0-4]/.test(d.version); }
  if (d.phase === 'pick') d.found = [{name: '坦克 400', host: '192.168.43.1', port: 18288, known: false}];
  /*
   * 软件更新，规矩和 Update.java 一样：查一次就发现新版，两秒下完，闲下来就换上。
   * 地址里 ?new=1 一打开就有新版要问，?new=car 只有车机旧，?next=1.8.0+pre1 新版是哪一版，?mail=1 更新内容很长；?new=fell 换过、没起来；?sys=1 得走系统安装器；?oldcar=1.4.0 车机是哪一版；?net=0 上不了网
   */
  var NEXT = q.get('next') || '1.9.0', ask = q.get('new');
  function app(now) { return {now: now, beta: q.get('beta') === '1', ver: '', notes: '', at: now ? Date.now() - 5 * 3600000 : 0, state: '', why: '', size: 0, done: 0, ask: false, skip: false, fell: false, sys: false, old: false, full: 0, big: false, like: false}; }
  d.up = {phone: app(ask === 'car' ? NEXT : '1.8.0'), car: app(q.get('first') ? '' : d.version)};
  d.app = d.up.phone.now;
  d.up.phone.old = q.get('icon') === 'old';
  d.up.phone.move = d.up.phone.cartalk = q.has('legacy');
  function found() {
    [['phone', 1187654], ['car', 7987654]].forEach(function (x) { var u = d.up[x[0]]; u.at = now(); if (!u.now || u.now === NEXT) return; u.ver = NEXT; u.notes = (q.get('beta') ? LETTER.beta + '\n' : '') + (q.get('mail') ? LETTER.text.join('\n') + '\n' : '') + '- 发现新版时提示，一键更新\n- 更新不用手动安装\n- 更新失败自动退回\n- 可以忽略某个版本'; u.size = x[1]; });
  }
  if (q.get('news')) found();
  if (ask) setTimeout(function () { found(); ['phone', 'car'].forEach(function (w) { var u = d.up[w]; if (u.ver) u[ask === 'fell' ? 'fell' : 'ask'] = true; }); me(); }, 400);
  /* 手上没事了就换：真的会重新打开，这里只是换个版本号 */
  function moving() { return d.up.car.state === 'get' || d.jobs.some(function (j) { return j.state === 'run'; }); }
  function swap(force) {
    if (d.up.phone.state !== 'swap') return;
    if (!force && (d.always || moving())) return setTimeout(swap, 300);
    window.__phone.swapped = true;
    d.app = NEXT;
    d.up.phone = Object.assign(app(NEXT), {at: now()});
    me();
  }
  var files = [{name: '露营清单.pdf', size: 482133, at: now() - 86400000}, {name: '鸣野诊断_1226_2115.txt', size: 8120, at: now() - 3600000}, {name: '公路向西.flac', size: 31457280, at: now() - 7200000}];
  /* 当 K 歌话筒：半秒接通。to = in 一直从车内出来，song 跟着歌走；far = 现在从车外出来。?guest=1 另一部手机占着车机 */
  d.sing = {on: false, ready: false, ms: 0, hot: false, vol: 7, to: 'song', far: false};
  function far() { return d.sing.ready && d.sing.to === 'song' && !both() && car.d.set.music_on && !car.d.sandbox && !car.d.noext; }
  if (q.get('guest')) { d.phase = 'guest'; d.why = '「小米 14」已连接，请先断开那台手机'; }
  var hold = false, gone = false, speaking = false, rec = false, wave = [], seq = 0, no = 0, sent = [];
  function me() { if (window.__me) window.__me(); }
  function talking() { return hold || rec || (d.always || d.sing.on) && Math.sin((now() - t0) / 900) > -0.2; }

  setInterval(function () {
    if (!(hold || rec || d.always || d.sing.on)) return;
    var t = seq / 50, on = talking() && !d.busy ? 1 : 0.05;
    wave.push(Math.round(Math.max(3, Math.min(100, on * (30 + 60 * Math.pow(Math.abs(Math.sin(t * 9.3 + Math.sin(t * 2.1))), 1.6) + Math.random() * 12)))));
    if (wave.length > 512) wave.shift();
    seq++;
    var s = !!on && on === 1;
    if (s !== speaking) { speaking = s; if (d.always && d.defer && !s) take(); me(); }
    var air = !d.defer && speaking && !rec && !d.sing.on && now() - t0 > 900;
    if (air !== d.air) { d.air = air; me(); }
  }, 20);

  /** 说完再播：交给车机放 */
  function take() {
    var ms = 2600;
    function out() {
      car.d.now = {kind: 'take', id: 'take', label: '你说的话', dur: ms, loop: false, at: now() + 200, round: 1};
      car.after(ms + 300, 'take', function () { d.busy = false; car.d.now = null; me(); });
      me();
    }
    d.busy = true;
    if (!car.morph.turn(out)) out();
  }
  /* 没连车机时填的变声账号，规矩和 Hub.java 一样：先存着，连上就送过去，送到了手机上不留。?mine=1 手机上存着一份 */
  var outbox = car.fakeMorph(false), outWhy = '';
  if (q.get('mine')) outbox.put({appid: '1234567890', token: 'demo-only-k7Qz'});
  function give() {
    if (d.phase !== 'on' || !outbox.m.has) return;
    if (q.get('oldcar')) { outWhy = '手机上不能用这个功能'; return; }
    var m = outbox.m, x = {op: 'save', appid: m.appid, token: (m.bad ? 'bad' : '') + 'demo-only-' + m.tail};
    if (m.voice) x.voice = m.voice;
    var r = car.api.morph(x);
    outbox.op({op: 'off'});
    if (window.toast) window.toast('变声账号已发到车机。' + (r.fine ? '' : r.say));
    me();
  }
  setInterval(give, 300);
  /* 背景：和车机的假接口用同一批画。?bg=0 不用背景，1..4 用户自己的，不写就是自带的那张；车机的是 carbg */
  var SCREEN = [1080, 2340], NOBACK = {on: false, stock: true, frame: SCREEN}, seqB = 0, fresh = {}, last = null;
  function own() { return Object.assign(car.ownBack(1080, 2400, d.dark), {frame: SCREEN}); }
  var back = !q.get('bg') ? own() : +q.get('bg') ? Object.assign(car.backOf(+q.get('bg') - 1), {frame: SCREEN}) : NOBACK;
  function under() {
    if (!window.document) return;
    var el = document.getElementById('under');
    if (!el) { el = document.createElement('div'); el.id = 'under'; el.style.cssText = 'position:fixed;left:0;top:0;width:100%;height:100%;border-radius:0;z-index:-1'; document.body.appendChild(el); }
    el.className = back.on ? 'crop' : '';
    el.innerHTML = back.on ? backHtml(Object.assign({}, back, {frame: [innerWidth, innerHeight]}), d.dark, '') : '';
  }
  if (window.document) setTimeout(under, 50);
  if (q.get('carbg') === '0') car.api['bg/clear']({});
  if (q.get('oldcar')) delete car.scene.deck;
  function brief() {
    if (back.own && back.still !== own().still) { back = own(); seqB++; under(); }          // 自带的跟着深浅色换
    return {on: back.on, seq: seqB, frame: SCREEN};
  }

  /*
   * 手机上的 AI，和车机的用同一个假的。?ai=1 手机上填好了，?carai=1 车机上填好了。
   * gave = 点过「传到车机」发过去的那一份
   */
  var gave = '', mind = car.fakeMind(function (m) {
    if (d.phase !== 'on') return {};
    if (old(8)) return {car: {old: true}};
    return {car: {has: car.mind.m.on, same: car.mind.m.on && gave === m.url + m.model + m.tail}};
  });
  if (q.get('ai')) mind.on();
  if (q.get('carai')) car.mind.on({model: 'Qwen/Qwen3-8B', tail: '9xK1'});

  /* 歌只在车里放时，喊话话筒的声音还是单独往车外送，不混在歌里 */
  function busyNow() { d.song = car.d.music.playing && car.d.set.music_on; d.sing.far = far(); }

  /* 手机替车机下音色，下好当成一个文件传过去；没连着就先存着，连上了再传 */
  var voiceWant = '', shop = car.fakeShop(function (id) { var use = voiceWant === id; if (use) voiceWant = ''; packed(id, use); }, function () { me(); });
  function packed(id, use) {
    var total = (window.__VOICES || []).length || 76;
    var x = (window.__VOICES || []).filter(function (v) { return v.id === id; })[0], j = {id: ++no, up: true, kind: 'pack', name: x ? x.name : total + ' 个音色', size: x ? x.size : 30457280, done: 0, state: 'hold', why: '', say: '', tap: true, open: false};
    j.then = function () { car.gotVoice(id); if (use) car.d.set.say_who = id; j.say = '已导入' + (x ? '音色：' + x.name : ' ' + total + ' 个音色'); };
    if (d.phase === 'on') { j.state = 'run'; run(j, j.then); } else { d.jobs.push(j); me(); }
  }
  setInterval(function () { if (d.phase === 'on') d.jobs.forEach(function (j) { if (j.state === 'hold') { d.jobs = d.jobs.filter(function (x) { return x !== j; }); j.state = 'run'; run(j, j.then); } }); }, 300);

  /*
   * 座舱：车机那头能给手机的，规矩和 PhoneSide.java 一样。?deck=1 车机上打开了；window.__phone.deck.s 是它现在的情况，检查时直接改。
   * down = 座舱没起来，怎么问都是这一句
   */
  var THEMES = ['titan', '出击', 'rouge', '红夜', 'rider', '夜骑', 'coast', '海岸', 'suit', '机甲舱', 'grim', '黑堂', 'kart', '卡丁', 'block', '方块', 'photo', '自选背景', 'offroad', '越野', 'race', '赛道', 'cat', '萌猫', 'jade', '国风'],
    BOARDS = ['', '只用主题', 'video', '中间放视频', 'navi', '导航', 'music', '音乐歌词', 'cams', '两侧影像', 'trail', '越野数据', 'scene', '大表盘', 'cinema', '全屏视频', 'bare', '只留车速', 'own', '自己拼的'],
    HUDS = ['clean', '清晰', 'mini', '极简', 'navi', '导航', 'lyric', '歌词', 'trail', '越野', 'race', '赛道', 'mecha', '机甲', 'cat', '萌猫', 'jade', '国风', 'own', '自己拼的'];
  function named(a) { var l = []; for (var i = 0; i < a.length; i += 2) l.push({id: a[i], name: a[i + 1]}); return l; }
  function screenOf(id, name) { return {id: id, name: name, state: 'off', left: -1, wait: false, lock: '', has: true, sure: true}; }
  var cabin = {
    down: '', asked: [],
    s: {outs: [screenOf('cluster', '仪表'), screenOf('hud', 'HUD')], set: {theme: 'titan', cluster: '', hud: 'clean', mid: false, own: {cluster: false, hud: false}}, parked: true, safe: false,
      heat: {on: false, linked: true, service: true, busy: false, ok: true, msg: ''}, job: null,
      cams: {list: [['q4', '前', 'front'], ['q5', '后', 'rear'], ['q6', '左', 'left'], ['q7', '右', 'right']].map(function (x) { return {id: x[0], name: '环视 ' + x[1], seat: x[2], bad: null}; }), hold: null, remote: true}}
  };
  function refuse(text, why) { return {ok: false, error: text, why: why}; }
  /*
   * 整个车机存储和 U 盘，规矩和 FileDesk、FileBox 一样。文件夹是 {名字: 里面的}，文件是 [大小, 几天前]。
   * usb = false 就是拔掉了，write = U 盘能不能写；slow = 删、复制、移动要做多久；many = 往 Download 里再塞几个
   */
  var DAY = 86400000, disk = {usb: true, write: false, slow: 0, stop: false, no: 0, over: 0, tree: {
    disk: {
      Android: {data: {}, obb: {}}, DCIM: {}, Music: {'公路向西.mp3': [8812000, 40], '山脊线.flac': [31457280, 41]}, Movies: {'沙漠日落.mp4': [214748364, 12]}, CarTalk: {sounds: {'鸭子叫.wav': [96044, 20]}},
      Download: {'公路向西.mp3': [8812000, 0.02], '露营清单.pdf': [482133, 1.2], '导航升级.apk': [96412000, 3.4], '行车记录 2026-12-28.mp4': [734003200, 5.1], '路书': {'第一天.gpx': [18432, 9], '第二天.gpx': [20480, 9], '照片': {'营地.jpg': [3145728, 9]}}}
    },
    'usb-1234-ABCD': {'歌': {'夜行.mp3': [7340032, 90]}, '保养手册.pdf': [5242880, 300]}
  }};
  function isDir(x) { return !!x && !(x instanceof Array); }
  function spot(root, path) { return (path || '').split('/').filter(Boolean).reduce(function (x, n) { return isDir(x) ? x[n] : null; }, root.indexOf('usb') || disk.usb ? disk.tree[root] : null); }
  function above(path) { return path.split('/').slice(0, -1).join('/'); }
  function last1(path) { return path.split('/').pop(); }
  function sumOf(x, s) { if (isDir(x)) { s.dirs++; Object.keys(x).forEach(function (k) { sumOf(x[k], s); }); } else { s.files++; s.bytes += x[0]; } return s; }
  function spare(dir, name) { var i = 2, dot = name.lastIndexOf('.'), a = dot > 0 ? name.slice(0, dot) : name, b = dot > 0 ? name.slice(dot) : '', n = name; while (dir[n]) n = a + ' (' + i++ + ')' + b; return n; }
  function work(what, l, each) {
    var j = cabin.s.job = {id: ++disk.no, what: what, name: last1(l[0]), done: 0, total: 100, over: false, bad: '', msg: ''}, n = 0, t0 = now();
    disk.stop = false;
    function end() { l.forEach(function (p) { n += each(p); }); fin(what + '了 ' + n + ' 个文件'); }
    function fin(say) { j.over = true; j.msg = say; disk.over = now(); }
    if (!disk.slow) end(); else var t = setInterval(function () {
      j.done = Math.min(100, Math.round((now() - t0) / disk.slow * 100));
      if (disk.stop) { j.bad = '已停下'; clearInterval(t); fin('已停下'); } else if (j.done >= 100) { clearInterval(t); end(); }
    }, 50);
    return {job: jobNow()};
  }
  function jobNow() { var j = cabin.s.job; if (j && j.over && now() - disk.over > 8000) cabin.s.job = null; return cabin.s.job && Object.assign({}, cabin.s.job); }
  function filesAsk(b) {
    var root = b.root || '', path = b.path || '', usb = !root.indexOf('usb'), dir, x, n, l = b.paths || [], can = !usb || disk.write, sys = /^(android|dcim|download|movies|music)$/i, j = cabin.s.job;
    if (b['do'] === 'stop') { disk.stop = true; return {}; }
    if (root !== 'disk' && !usb) return refuse('手机上不能动这里');
    if (!spot(root, '')) return refuse(usb ? 'U 盘已经拔掉了' : '车机端没有存储权限，请在车机上打开「鸣野」并允许');
    if (b['do'] === 'list') {
      if (!isDir(x = spot(root, path))) return refuse('文件夹打不开');
      return {roots: [{id: 'disk', name: '车机存储', write: true, free: 25125558681, all: 107374182400}].concat(disk.usb ? [{id: 'usb-1234-ABCD', name: 'U 盘 KINGSTON', write: disk.write, free: 12884901888, all: 31016853504}] : []),
        items: Object.keys(x).map(function (k) { return {name: k, dir: isDir(x[k]), size: isDir(x[k]) ? 0 : x[k][0], at: Math.round(now() - DAY * (isDir(x[k]) ? 15 : x[k][1]))}; })};
    }
    if (l.some(function (p) { return !spot(root, p); })) return refuse('没有“' + last1(l[0]) + '”了，刷新一下再选');
    if (b['do'] === 'count') return Object.assign({more: false}, l.reduce(function (s, p) { return sumOf(spot(root, p), s); }, {files: 0, dirs: 0, bytes: 0}));
    if (b['do'] !== 'copy' && !can) return refuse('U 盘 KINGSTON是只读的');
    if (b['do'] !== 'copy' && /^android(\/|$)/i.test(path || l[0])) return refuse('Android 文件夹是系统和各个应用用的，只能看');
    if (b['do'] === 'mkdir' || b['do'] === 'rename') {
      n = b.name || last1(path);
      dir = spot(root, above(path));
      if (dir[n]) return refuse('已经有“' + n + '”了');
      if (b['do'] === 'mkdir') { dir[n] = {}; return {}; }
      if (sys.test(path)) return refuse('“' + path + '”是系统的文件夹，不能动，里面的可以');
      dir[n] = dir[last1(path)]; delete dir[last1(path)];
      return {};
    }
    if (b['do'] !== 'copy' && l.some(function (p) { return sys.test(p); })) return refuse('“' + l[0] + '”是系统的文件夹，不能动，里面的可以');
    if (j && !j.over) return refuse('正在' + j.what + '，做完再来');
    if (b['do'] === 'delete') return work('删除', l, function (p) { var d = spot(root, above(p)), s = sumOf(d[last1(p)], {files: 0, dirs: 0, bytes: 0}); delete d[last1(p)]; return s.files; });
    dir = spot(b.toRoot, b.toPath);
    if (l.some(function (p) { return root === b.toRoot && (b.toPath + '/').indexOf(p + '/') === 0; })) return refuse('不能放进它自己里面');
    if (b['do'] === 'move' && root === b.toRoot && above(l[0]) === b.toPath) return refuse('本来就在这里');
    return work(b['do'] === 'move' ? '移动' : '复制', l, function (p) {
      var d = spot(root, above(p)), y = d[last1(p)];
      dir[spare(dir, last1(p))] = JSON.parse(JSON.stringify(y));
      if (b['do'] === 'move') delete d[last1(p)];
      return sumOf(y, {files: 0, dirs: 0, bytes: 0}).files;
    });
  }
  function deckAsk(b) {
    var s = cabin.s, o = s.outs.filter(function (x) { return x.id === b.out; })[0], h = s.heat, k;
    if (!/^(state|looks|job)$/.test(b.act)) cabin.asked.push(JSON.parse(JSON.stringify(b)));
    if (cabin.down) return refuse(cabin.down);
    if (b.act === 'state') return s;
    if (b.act === 'looks') return {theme: named(THEMES), cluster: named(BOARDS), hud: named(HUDS)};
    if (b.act === 'job') return {job: jobNow()};
    if (b.act === 'files') return filesAsk(b);
    if (b.act === 'project') { if (!o.sure) return refuse('第一次投要停好车，在车机上投，看清楚画面正常', 'first'); o.state = 'on'; o.wait = true; setTimeout(function () { o.wait = false; }, 900); return {}; }
    if (b.act === 'stop') { o.state = 'off'; o.wait = false; return {}; }
    if (b.act === 'web') { for (k in b.set) s.set[k] = b.set[k]; return {set: s.set}; }
    if (b.act === 'steerHeat') {
      if (!h.service) return refuse('要先在车机上打开“无障碍”', 'a11y');
      h.busy = true; h.msg = b.on ? '正在打开' : '正在关掉';
      setTimeout(function () { h.busy = false; h.ok = !cabin.stuck; if (h.ok) h.on = b.on; h.msg = h.ok ? b.on ? '已打开' : '已关掉' : '空调画面里没找到加热按钮'; }, 1200);
      return {msg: h.msg};
    }
    if (b.act === 'steerHeatDump') { h.msg = '记下来了'; h.ok = true; return {msg: h.msg}; }
    return refuse('手机上不能做这个');
  }
  /* 座舱样子的小图：第一次要时没有，过一会儿从车机取到了再说一声。?thumb=0 一直取不到 */
  var thumbs = {};
  /*
   * 看摄像头：原生在网页下面画。这里照着 me/eye 给的位置摆几块画，一路一路地出来，和车机一样。
   * eye.why[i] 写了字，那一路就没有画面；eye.end 写了字，就是车机不让看
   */
  var eye = {on: false, ids: [], at: [], live: [], why: ['', '', '', ''], end: '', ops: [], shots: []}, film = null;
  function eyeSay() {
    if (!eye.on || !window.__eye) return;
    window.__eye({say: eye.ids.map(function (id, i) { return !id ? '' : eye.end || (eye.why[i] || (eye.live[i] ? '' : '正在打开')); }), end: !!eye.end});
    eyeDraw();
  }
  function eyeRun() { eye.live = [false, false, false, false]; eyeSay(); [0, 1, 2, 3].forEach(function (i) { setTimeout(function () { eye.live[i] = true; eyeSay(); }, 150 + i * 150); }); }
  function eyeDraw() {
    if (!window.document || !document.body) return;
    if (!film) { film = document.createElement('div'); film.style.cssText = 'position:fixed;left:0;top:0;width:100%;height:100%;z-index:-1;background:#000'; document.body.appendChild(film); }
    film.style.display = eye.on ? '' : 'none';
    film.innerHTML = eye.at.map(function (r, i) {
      if (!r[2] || !eye.live[i] || eye.why[i] || eye.end) return '';
      var sky = ['#8fb3cf,#dfe9ee', '#6f8fa8,#c9d6dc', '#a9b7a0,#dfe3d6', '#b5a98f,#e6dfcf'][i];
      return '<div style="position:absolute;left:' + r[0] + 'px;top:' + r[1] + 'px;width:' + r[2] + 'px;height:' + r[3] + 'px;overflow:hidden;background:linear-gradient(' + sky + ' 46%,#6a6f70 46%,#3c4042)">'
        + '<i style="position:absolute;left:46%;top:46%;width:8%;height:60%;background:#d9dcd6;transform:perspective(60px) rotateX(38deg);transform-origin:50% 0"></i><i style="position:absolute;left:' + (12 + i * 17) + '%;top:34%;width:16%;height:18%;border-radius:12% 12% 0 0;background:#2e4a63"></i></div>';
    }).join('');
  }

  var api = {
    'me/thumb': function (b) {
      var had = b.names.filter(function (n) { return thumbs[n]; });
      if (had.length < b.names.length && q.get('thumb') !== '0') setTimeout(function () { b.names.forEach(function (n) { thumbs[n] = true; }); if (window.__thumb) window.__thumb(); }, 250);
      return {have: had};
    },
    'me/eye': function (b) {
      eye.ops.push(b.op);
      if (b.at) eye.at = b.at;
      if (b.list) eye.ids = b.list;
      if (b.op === 'open') { eye.on = true; eyeRun(); }
      if (b.op === 'tap') { eye.end = ''; eye.why = ['', '', '', '']; eyeRun(); }
      if (b.op === 'close') eye.on = false;
      if (b.op === 'shot') { if (!eye.live.some(function (x, i) { return x && !eye.why[i] && !eye.end && (b.only < 0 || b.only === i); })) return {ok: false, error: '现在没有画面，截不了'}; eye.shots.push(b.name); }
      eyeDraw();
    },
    'me/voice': function (b) { if (b.op === 'get') { if (b.use) voiceWant = b.id; shop.get(b.id); } if (b.op === 'cancel') { voiceWant = ''; shop.cancel(); } return {list: window.__VOICES || []}; },
    'me/state': function () { busyNow(); return Object.assign({shop: shop.json(voiceWant), ms: hold || rec || d.always || d.sing.on ? now() - t0 : 0, bg: brief(), ai: mind.m.on, morph: Object.assign(outbox.brief(), {why: outWhy})}, d); },
    'me/morph': function (b) { return Object.assign(outbox.op(b), {why: outWhy}); },
    'me/mind': function (b) { if (b.op === 'give') { car.mind.on({url: mind.m.url, model: mind.m.model, tail: mind.m.tail}); gave = mind.m.url + mind.m.model + mind.m.tail; b = {}; } return mind.op(b); },
    'me/at': function (b) { (window.__phone.did = window.__phone.did || []).push(b.at); },
    'me/cars': function (b) {
      window.__phone.cfg = b;
      if (b.op === 'online') return car.api.cars(b);
      if (b.op === 'fetch') return {text: car.api.cars(b).text};
      if (b.op === 'open') return {text: window.__phone.badFile ? 'bad' : car.api.cars({op: 'fetch'}).text};
    },
    'me/web': function (b) { window.__phone.web = b.url; },
    'me/find': function () { d.phase = 'find'; d.why = ''; setTimeout(function () { d.phase = 'pick'; d.found = [{name: '坦克 400', host: '192.168.43.1', port: 18288, known: false}]; me(); }, 700); },
    'me/join': function (b) { if (!/^\d+(\.\d+){3}/.test(b.host)) return {ok: false, error: '地址格式不对，例如 192.168.43.1'}; d.phase = 'pair'; setTimeout(function () { d.phase = 'on'; me(); }, 1500); },
    'me/cancel': function () { d.phase = 'none'; me(); }, 'me/leave': function () { d.phase = 'off'; d.always = false; }, 'me/forget': function (b) { d.cars = d.cars.filter(function (c) { return c.id !== b.id; }); },
    'me/hold': function (b) { if (b.on) { hold = true; gone = false; t0 = now(); } else { hold = false; if (d.defer && !b.drop) take(); d.air = false; } sent.push(b); setTimeout(me, 20); },
    'me/sing': function (b) {
      if ('vol' in b) { d.sing.vol = b.vol; return; }
      if (b.on === d.sing.on) return;
      d.sing.on = b.on; d.sing.ready = d.sing.hot = d.sing.far = false; d.sing.ms = 0; t0 = now();
      if (b.on) d.sing.to = b.to || 'song';
      if (!b.on) { car.d.sing.mics = car.d.sing.mics.filter(function (m) { return m.id !== 'm这部手机'; }); return; }
      d.always = false;
      setTimeout(function () { if (!d.sing.on) return; car.join('这部手机', 118); d.sing.ready = true; d.sing.ms = 118; me(); }, 500);
    },
    'me/always': function (b) { d.always = b.on; t0 = now(); if (!b.on) d.air = speaking = false; },
    'me/set': function (b) {
      ['mic', 'song'].forEach(function (k) { if ('said_' + k in b) d.said[k] = b['said_' + k]; });
      Object.assign(d, b);
      if (b.to === 'in') d.always = hold = d.air = false;
      if (b.to === 'out' && d.sing.on) api['me/sing']({on: false});
    },
    'me/mic': function () { d.mic = true; setTimeout(me, 50); }, 'me/wifi': function () { }, 'me/buzz': function () { window.__phone.buzzed = (window.__phone.buzzed || 0) + 1; }, 'me/bar': function (b) { d.bar = b; },
    'me/bg': function () { return {bg: back}; },
    'me/bg/take': function (b) { last = car.shelf.map(function (x) { return x[0]; }).indexOf((window.__pickNext || [{}])[0].name); if (last < 0) return {ok: false, error: '图片打不开，请换一张 JPG 或 PNG'}; fresh[b.to] = car.backOf(last); if (b.to !== 'car') fresh.me.frame = SCREEN; else fresh.car.frame = SCREEN; return {bg: fresh[b.to]}; },
    'me/bg/set': function (b) { back = Object.assign({}, b.fresh ? fresh.me : back, b); delete back.fresh; seqB++; under(); return {bg: back}; },
    'me/bg/clear': function (b) { back = b.own ? own() : NOBACK; seqB++; under(); return {bg: back}; },
    'me/bg/send': function (b) { window.__phone.gave = b; run({id: ++no, up: true, kind: 'bg', name: b.name, size: 2400000, done: 0, state: 'run', why: '', tap: true, open: false}, function () { car.api['bg/pick']({path: '/storage/U/' + last + '/' + b.name}); car.api['bg/set'](Object.assign({}, b)); }); },
    'me/thanks': function () { window.__phone.thanks = true; },
    'me/pick': function (b) { window.__phone.asked = b.type; setTimeout(function () { window.__picked(window.__pickNext || [{id: ++no, name: '公路向西.mp3', size: 8812000, type: 'audio/mpeg'}]); }, 100); },
    'me/send': function (b) {
      window.__phone.kind = b.kind;
      if (b.kind === 'pack') return packed('all');
      var f = (window.__pickNext || [{name: '公路向西.mp3', size: 8812000}])[0], j = {id: ++no, up: true, kind: b.kind, name: f.name, size: f.size, done: 0, state: 'run', why: '', tap: true, open: false};
      if (b.kind !== 'disk') { j.name = '公路向西.mp3'; j.size = 8812000; }
      run(j, b.kind !== 'disk' ? null : function () { var d = spot(b.root, b.path), n = d && spare(d, f.name); if (!d) { j.state = 'bad'; j.why = '这个文件夹不在了'; return; } d[n] = [f.size, 0]; j.say = '已放进车机的「' + (last1(b.path) || '车机存储') + '」'; });
    },
    'me/get': function (b) { window.__phone.want = b; run({id: ++no, up: false, kind: b.kind, name: b.kind === 'pack' ? '鸣野_' + (b.id === 'mine' ? '我的声音' : '音色') + '.zip' : b.name, size: 482133, done: 0, state: 'run', why: '', tap: true, open: true}); },
    'me/up': function (b) {
      var u = d.up[b.who];
      if (b.op === 'check') { u.state = 'check'; car.after(700, 'check', function () { u.state = q.get('net') === '0' ? 'bad' : ''; u.why = u.state ? '连不上 GitHub，请换个网络' : ''; if (!u.state) found(); me(); }); }
      if (b.op === 'go') {
        if ('big' in b && u.full) u.big = u.like = b.big;
        var all = u.big ? u.full : u.size;
        u.state = 'get'; u.ask = u.fell = false; u.done = 0;
        u.t = setInterval(function () {
          if (car.d.stay === 'get' && u.done >= all / 2) return;
          u.done = Math.min(all, u.done + all / 20);
          if (u.done < all) return;
          clearInterval(u.t);
          u.sys = b.who === 'car' || !!q.get('sys');
          u.state = u.sys ? 'ready' : 'swap';
          if (b.who === 'car') { if (d.phase === 'on') api['me/up']({op: 'push', who: 'car'}); } else setTimeout(swap, 900);
          me();
        }, 100);
      }
      if (b.op === 'cancel') { clearInterval(u.t); u.state = ''; }
      if (b.op === 'later') { u.ask = false; window.__phone.later = (window.__phone.later || 0) + 1; }
      if (b.op === 'skip') { u.ask = false; u.skip = true; }
      if (b.op === 'now') swap(true);
      if (b.op === 'shown') window.__phone.shown = true;
      if (b.op === 'install') window.__phone.installed = true;
      if (b.op === 'moved') { u.move = false; window.__phone.moved = true; }
      if (b.op === 'reload') { window.__phone.reload = true; u.state = 'reload'; }
      if (b.op === 'again') window.__phone.again = true;
      if (b.op === 'push') run({id: ++no, up: true, kind: d.version === '1.4.0' ? 'file' : 'update', name: 'car-megaphone-car-' + (d.up.car.big ? 'voices-' : '') + NEXT + '.apk', size: d.up.car.big ? d.up.car.full : d.up.car.size, done: 0, state: 'run', why: '', tap: old(6), open: false});
    },
    'me/logs': function (b) {
      function tell(j) { j.state = 'run'; j.fail = ''; me(); car.after(1500, 'tell', function () { j.state = 'ok'; if (q.get('net') === '0' && !b.again) j.fail = '连接失败，请检查日期时间或换个网络'; else j.no = 'R1228-7KQM'; me(); }); }
      if (b.again) { d.jobs.forEach(function (j) { if (j.fail) tell(j); }); return; }
      if (b.have && d.jobs.some(function (j) { return j.kind === 'log' && j.packed; })) { window.__phone.say = b.say; window.__phone.have = true; d.jobs.forEach(function (j) { if (j.kind === 'log') { j.told = true; tell(j); } }); return; }
      d.jobs = d.jobs.filter(function (j) { return j.kind !== 'log'; });
      window.__phone.say = b.say;
      var j = {id: ++no, up: false, kind: 'log', name: b.say ? '鸣野问题_1228_083000.zip' : '鸣野日志_1227_083000.zip', size: 88213, done: 0, state: 'run', why: d.phase === 'on' ? '' : '没连上车机', packed: false, told: !!b.say, no: '', fail: '', kept: !/nokeep/.test(location.search), tap: true, open: false};
      run(j, function () { j.packed = true; if (b.say && d.tell) tell(j); });
    },
    'me/share': function () { window.__phone.shared = true; }, 'me/quit': function () { window.__phone.quit = true; },
    'me/drop': function (b) { d.jobs = d.jobs.filter(function (j) { return j.id !== b.id; }); }, 'me/open': function () { },
    'me/rec': function (b) {
      if (b.op === 'start') { rec = true; t0 = now(); }
      if (b.op === 'stop') { rec = false; var a = []; for (var i = 0; i < 90; i++) a.push(Math.round(Math.abs(Math.sin(i * 0.21) * Math.sin(i * 0.053 + 1)) * 92 + 4)); return {ms: now() - t0, wave: a}; }
      if (b.op === 'save') car.api['rec/save']({});
    },
    'me/tts': function (b) { if (b.op === 'play') car.api.tts({act: 'play', text: b.text}); return {name: b.text}; },
    'me/ls': function () { return {list: files, free: 25125558681}; },
    'me/rm': function (b) { files = files.filter(function (f) { return f.name !== b.name; }); }
  };
  function run(j, then) {
    d.jobs.push(j);
    var t = setInterval(function () { if (car.d.stay === 'run' && j.done >= j.size / 2) return; j.done = Math.min(j.size, j.done + j.size / 12); if (j.done >= j.size) { j.state = 'ok'; clearInterval(t); if (then) then(); } me(); }, 120);
  }
  window.__phone = {d: d, api: api, sent: sent, mind: mind, deck: cabin, deckAsk: deckAsk, disk: disk, spot: spot, eye: eye, eyeSay: eyeSay, cut: function () { gone = true; }};
  window.PhoneHost = {
    call: function (s) {
      var r = JSON.parse(s), f = r.path === 'car/deck' ? deckAsk : r.path.indexOf('car/') ? api[r.path] : car.api[r.path.slice(4)];
      if (!f) throw new Error('没有这个接口 ' + r.path);
      var out = Object.assign({ok: true}, f(r.body) || {});
      /* 老的车机端：1.6 以前没有放歌的开关，歌一直能放；1.7 以前没有最近说过的、换背景、车辆信号；1.8 以前只能识别三种，没有 AI 和记忆库 */
      /* 1.10 以前歌只能车里车外一起放，没有 K 歌话筒 */
      if (r.path === 'car/state' && plain()) delete out.say;
      if (r.path === 'car/state' && q.get('oldcar')) delete out.morph;          // 1.10.10 以前没有变声
      if (r.path === 'car/state' && q.get('oldcar')) delete out.guard;          // 1.10.10 以前没有播放时长上限，停止键也停不了车里的
      if (r.path === 'car/state' && q.get('oldcar')) delete out.deck;          // 2.0.0 以前没有座舱
      if (r.path === 'car/say' && plain()) delete out.voice;
      if (r.path === 'car/voice' && plain()) out = {ok: false, error: '车机端版本太低，不支持'};
      if (r.path === 'car/state' && both()) delete out.ktv;
      if (r.path === 'car/state' && old(10)) { delete out.sing; delete out.mics; }
      if (r.path === 'car/music' && old(10)) { delete out.sing; if (out.play.out === 'in') out.play = Object.assign({}, out.play, {out: 'off'}); }
      if (r.path === 'car/state' && old(6)) delete out.music;
      if (r.path === 'car/state' && old(7)) { delete out.takes; delete out.bg; }
      if (/^car\/scene/.test(r.path) && old(7) && out.scene) {
        out.scene = JSON.parse(JSON.stringify(out.scene));
        ['now', 'past', 'trial', 'learn', 'learned'].forEach(function (k) { delete out.scene[k]; });
        out.scene.list.forEach(function (x) { delete x.teach; });
      }
      /* 1.10 以前没有「没关好」，在车里还是车外响也只有两个能选 */
      if (/^car\/scene/.test(r.path) && old(10) && out.scene) {
        out.scene = JSON.parse(JSON.stringify(out.scene));
        out.scene.list = out.scene.list.filter(function (x) { delete x.parts; if (!/^(belt|low)$/.test(x.key)) x.out = null; return x.key !== 'ajar'; });
      }
      if (q.get('oldcar') && r.path === 'car/setup') { delete out.model; delete out.vol_one; delete out.auto; out.loud = car.d.set.loud === undefined ? 2 : car.d.set.loud; }      // 1.9.1 以前没有车型配置，1.10.0 以前音量之外还有响度，没有自动播放
      if (q.get('oldcar') && r.path === 'car/state') out.vol = {talk: out.vol.talk, sfx: out.vol.sfx};
      if (r.path === 'car/state' && old(8)) delete out.ai;
      if (/^car\/scene/.test(r.path) && old(8) && out.scene) {
        out.scene = JSON.parse(JSON.stringify(out.scene));
        out.scene.list.forEach(function (x) { delete x.learn; if (/^(reverse|drive|park|neutral)$/.test(x.key)) x.teach = 'reverse'; });
        ['n', 'ai', 'say'].forEach(function (k) { if (out.scene.learn) delete out.scene.learn[k]; });
      }
      if (r.path.indexOf('car/') && !/me\/(ls|rm|tts|rec|cars|bg\/.*|thanks)$/.test(r.path) && !/^(look|give|shot)$/.test(/^me\/(mind|eye)$/.test(r.path) && r.body.op)) return JSON.stringify({sync: true, data: out});
      setTimeout(function () { window.__res(r.id, JSON.parse(JSON.stringify(out))); if (/play|stop|toggle/.test(r.path)) setTimeout(me, 60); }, 15);
      return JSON.stringify({sync: false});
    },
    live: function (from) {
      var a = Math.max(Math.max(0, seq - 200), Math.min(seq, from));
      return seq + '|' + wave.slice(wave.length - (seq - a)).join(',') + '|' + ((hold || d.always ? 1 : 0) | (speaking ? 2 : 0) | (hold && !gone ? 4 : 0) | (rec ? 16 : 0));
    }
  };
})();
