/*
 * 拍说明里的截图，存到 docs/images/。界面改了就重跑一次：
 *   node --experimental-websocket tools/make-shots.js <Chromium 66 的 chrome.exe> [只拍某几张,逗号分隔]
 * 画面是真的界面配测试用的假数据（car/test/mock_host.js），不用车也不用手机。
 * 环境变量 FONT 指向思源黑体 Regular 时，字和安卓上看到的一样；要同时跑几份就给不同的 PORT。
 */
const {spawn} = require('child_process'), fs = require('fs'), os = require('os'), path = require('path');
const [chrome, only] = process.argv.slice(2), ROOT = path.join(__dirname, '..'), OUT = path.join(ROOT, 'docs/images');
const CAR = +process.env.PORT || 8310, PHONE = CAR + 1, CDP = CAR + 2;
const sleep = ms => new Promise(r => setTimeout(r, ms));
let ws, id = 0;
const wait = {};
const send = (method, params) => new Promise((ok, no) => { wait[++id] = [ok, no]; ws.send(JSON.stringify({id, method, params: params || {}})); });
async function js(code) {
  const r = await send('Runtime.evaluate', {expression: code, awaitPromise: true, returnByValue: true});
  if (r.exceptionDetails) throw new Error(code.slice(0, 80) + ' → ' + JSON.stringify(r.exceptionDetails.exception || r.exceptionDetails).slice(0, 300));
  return r.result.value;
}
const touch = (type, x, y) => send('Input.dispatchTouchEvent', {type, touchPoints: type === 'touchEnd' ? [] : [{x, y}]});
async function at(sel, n) {
  const p = await js(`(function(){var e=document.querySelectorAll(${JSON.stringify(sel)})[${n || 0}];if(!e)return null;e.scrollIntoView({block:'nearest'});var r=e.getBoundingClientRect();return [r.left+r.width/2,r.top+r.height/2]})()`);
  if (!p) throw new Error('页面上没有 ' + sel);
  return p;
}
async function tap(sel, n) { const [x, y] = await at(sel, n); await touch('touchStart', x, y); await sleep(40); await touch('touchEnd'); await sleep(200); }
const act = d => tap(`[data-do="${d}"]`), tab = t => tap(`[data-tab=${t}]`);
/** 等到页面上成了某个样子，最多 20 秒 */
async function till(code) { for (let i = 0; i < 100; i++) { if (await js('!!(' + code + ')')) return; await sleep(200); } throw new Error('等不到 ' + code); }
let view;
const grab = async clip => (await send('Page.captureScreenshot', {format: 'png', clip: clip || view})).data;

/** 打开一个界面。宽高是它自己的，scale 是拍出来缩到几倍 */
async function open(port, q, w, h, scale) {
  await send('Emulation.setDeviceMetricsOverride', {width: w, height: h, deviceScaleFactor: scale, mobile: port === PHONE});
  view = {x: 0, y: 0, width: w, height: h, scale: 1};
  await send('Page.navigate', {url: 'http://127.0.0.1:' + port + '/' + (q || '')});
  await sleep(1300);
  await js('document.fonts.ready.then(function(){return 1})');
}
/* 发布的版本能上报，设置里有「上报问题」；测试用的假数据默认没有 */
const car = async q => { await open(CAR, q, 2736, 980, 0.5); await js('__mock.d.tell=true'); }, phone = q => open(PHONE, q, 390, 780, 2);

/** 座舱的一页。set 是画面设置里要改的，live 是车上的数要改成多少 */
async function deck(page, set, live) {
  const fake = require('../car/test/deck.js'), s = JSON.parse(fake.SAMPLE);
  for (const k in live) s.live.v[k] = [live[k], 1];
  await car('?bg=0&deck=1');
  await js(`(${fake.car})(${JSON.stringify(s)});Object.assign(__mock.deck.S.set,${JSON.stringify(set || {})});deckGo('${page}');1`);
  await till(`DK.at==='${page}'&&DK.frame&&DK.frame.className==='on'`);
  /* 悬浮球是盖在页面上的另一个窗口，这里拍不到，照它的样子画一个 */
  await js(`document.querySelector('.bay').innerHTML='<style>.bay:after{display:none}#rail .bay svg{width:52%;height:52%;margin:0}</style><div class="orb" style="width:1.85rem;height:1.85rem">'+svg('mic')+'</div>';1`);
}

/* ---------- 套上外框 ---------- */

const CSS = `*{margin:0;box-sizing:border-box}html,body{background:transparent}body{display:inline-block;padding:14px 18px 26px}
.row{display:flex;align-items:flex-start}.row>*+*{margin-left:26px}
.car,.phone{background:#050607;display:inline-block;box-shadow:0 0 0 1px rgba(128,134,142,.55),0 8px 18px rgba(0,0,0,.28);font-size:0}
.car{border-radius:26px;padding:13px}.car img{border-radius:14px;width:1368px}.phone{border-radius:40px;padding:10px}.phone img{border-radius:31px;width:300px}`;
async function frame(name, html, css) {
  await send('Emulation.setDeviceMetricsOverride', {width: 1700, height: 1000, deviceScaleFactor: 1, mobile: false});
  await send('Page.navigate', {url: 'about:blank'});
  await sleep(150);
  await js(`document.documentElement.innerHTML=${JSON.stringify('<head><style>' + CSS + (css || '') + '</style></head><body>' + html + '</body>')};Promise.all([].map.call(document.images,function(i){return i.complete?1:new Promise(function(r){i.onload=r})})).then(function(){return 1})`);
  await send('Emulation.setDefaultBackgroundColorOverride', {color: {r: 0, g: 0, b: 0, a: 0}});
  const [w, h] = await js('[Math.ceil(document.body.getBoundingClientRect().width),Math.ceil(document.body.getBoundingClientRect().height)]');
  const png = await grab({x: 0, y: 0, width: w, height: h, scale: 1});
  await send('Emulation.setDefaultBackgroundColorOverride', {});
  save(name, webp([await cel(png)]), w + '×' + h);
}
function save(name, data, note) {
  fs.writeFileSync(path.join(OUT, name + '.webp'), data);
  console.log(name + '.webp  ' + note + '  ' + Math.round(data.length / 1024) + ' KB');
}
const img = (cls, b64) => `<div class="${cls}"><img src="data:image/png;base64,${b64}"></div>`;

/* ---------- WebP：带了背景的画面存成 PNG 要大十倍。一张的照存，一串的接成会动的 ---------- */

/** 拍到的一格交给页面压。给了 more，就只留和上一格不一样的点，别的地方透明，这样小得多；一点没变的给 null */
const cel = (png, more) => js(`new Promise(function(ok){var i=new Image;i.onload=function(){
  var w=i.width,h=i.height,c=document.createElement('canvas'),g=c.getContext('2d'),x0=0,y0=0,x1=w-1,y1=h-1;c.width=w;c.height=h;g.drawImage(i,0,0);
  var d=g.getImageData(0,0,w,h),a=new Uint32Array(d.data.buffer),all=a.slice(),last=window.last;window.last=all;
  if(${!!more}&&last){x0=w;y0=h;x1=y1=-1;for(var y=0,o=0;y<h;y++)for(var x=0;x<w;x++,o++){if(a[o]===last[o]){a[o]=0;continue}if(x<x0)x0=x;if(x>x1)x1=x;if(y<y0)y0=y;y1=y}
    if(x1<0)return ok(null);x0&=~1;y0&=~1}
  c.width=x1-x0+1;c.height=y1-y0+1;g.putImageData(d,-x0,-y0);
  ok({x:x0,y:y0,w:c.width,h:c.height,data:c.toDataURL('image/webp',.86).split(',')[1]})};i.src='data:image/png;base64,${png}'})`);
const le = (n, v) => { const b = Buffer.alloc(n); b.writeUIntLE(v, 0, n); return b; };
const box = (type, ...d) => { const b = Buffer.concat(d); return Buffer.concat([Buffer.from(type), le(4, b.length), b, Buffer.alloc(b.length & 1)]); };
/** 浏览器压好的一张里，真正是画面的那几块 */
function meat(b) {
  const out = [];
  for (let i = 12, n; i < b.length; i += n) { n = 8 + b.readUInt32LE(i + 4); n += n & 1; if (/ALPH|VP8[ L]/.test(b.toString('latin1', i, i + 4))) out.push(b.slice(i, i + n)); }
  return Buffer.concat(out);
}
/** 一格就是一张图；好几格的接起来，一直循环，每格停 ms 毫秒 */
function webp(cels) {
  const pic = c => Buffer.from(c.data, 'base64');
  if (cels.length === 1) return pic(cels[0]);
  const body = Buffer.concat([Buffer.from('WEBP'), box('VP8X', le(1, 0x12), le(3, 0), le(3, cels[0].w - 1), le(3, cels[0].h - 1)), box('ANIM', le(4, 0), le(2, 0)),
    ...cels.map(c => box('ANMF', le(3, c.x / 2), le(3, c.y / 2), le(3, c.w - 1), le(3, c.h - 1), le(3, Math.round(c.ms)), le(1, 0), meat(pic(c))))]);
  return Buffer.concat([Buffer.from('RIFF'), le(4, body.length), body]);
}
/** 让页面里的时间慢 k 倍。拍一张要四分之一秒，不放慢的话一秒只有三四格 */
const slow = k => `(function(k){var D=Date.now,P=performance.now.bind(performance),d=D(),p=P(),T=setTimeout,I=setInterval,R=requestAnimationFrame;
  Date.now=function(){return Math.round(d+(D()-d)/k)};performance.now=function(){return p+(P()-p)/k};
  setTimeout=function(f,n){return T(f,(n||0)*k)};setInterval=function(f,n){return I(f,(n||0)*k)};requestAnimationFrame=function(f){return R(function(t){f(p+(t-p)/k)})}})(${k})`;
/** 边演边拍。steps = [[第几毫秒, 做什么]]，都按放慢之前的时间算。拍和做要轮着来，中间还得歇一下，不然这版浏览器会卡住 */
async function film(k, steps, end) {
  const got = [], t0 = Date.now(), past = () => (Date.now() - t0) / k;
  while (past() < end) {
    while (steps.length && past() >= steps[0][0]) await steps.shift()[1]();
    got.push({t: past(), png: await grab()});
    await sleep(45);
  }
  return got.map((f, i) => ({png: f.png, ms: i < got.length - 1 ? got[i + 1].t - f.t : 1200}));
}

/* ---------- 摆样子 ---------- */

/** 车机：按着实时喊话 */
async function live(ms) {
  await act('mode:live');
  const [x, y] = await at('#stage');
  await touch('touchStart', x, y);
  await sleep(ms || 3400);
}
/** 车机前面叠一台手机，靠右；右边有要紧的字就放左边 */
const duo = (name, a, b, left) => frame(name, `<div class="duo">${img('car', a)}${img('phone', b)}</div>`,
  `.duo{position:relative;width:1560px;height:620px}.duo .car{position:absolute;${left ? 'right' : 'left'}:0;top:52px}.duo .phone{position:absolute;${left ? 'left' : 'right'}:0;top:0}`);
const S = {
  /** 最上面那张：车机和手机一起 */
  async hero() {
    await car(); await live(); const a = await grab(); await touch('touchEnd');
    await phone();
    const [x, y] = await at('#stage .key');
    await touch('touchStart', x, y); await sleep(1700); const b = await grab(); await touch('touchEnd');
    await duo('hero', a, b);
  },
  async takes() { await car(); await js(`[['小米 14',2.6,5200],['',1.7,1900],['',.9,3700],['小米 14',.2,2900]].forEach(function(x){__mock.take(x[0],x[1],x[2])});refresh()`); await sleep(400); await act('takes'); await sleep(500); await frame('takes', img('car', await grab())); },
  /** 两边都换了背景 */
  async bg() {
    await car('?bg=1'); await sleep(400); const a = await grab();
    await phone('?bg=2'); await sleep(400);
    await duo('bg', a, await grab());
  },
  async say() { await car(); await tab('sound'); await sleep(200); await frame('say', img('car', await grab())); },
  /** 长按排一排：车机上正拖着一个，手机上刚晃起来 */
  async jig() {
    const hold = async () => { const p = await at('.quick .cell[data-ref="say:sorry"]'); await touch('touchStart', p[0], p[1]); await sleep(650); return p; };
    await car(); let [x, y] = await hold();
    for (let i = 1; i <= 12; i++) { await touch('touchMove', x + 26 * i, y + 13 * i); await sleep(25); }
    await sleep(400); const a = await grab(); await touch('touchEnd');
    await phone(); await hold(); await touch('touchEnd'); await sleep(500);
    await duo('jig', a, await grab(), true);
  },
  /** 首页的卡片：长按以后，正把喊话键往右拖 */
  async home() {
    await car(); await js('Do.homeEdit()'); await sleep(500);
    const [x, y] = await at('.card[data-card=stage] .grab'); await touch('touchStart', x, y); await sleep(60);
    for (let i = 1; i <= 16; i++) { await touch('touchMove', x + 94 * i, y); await sleep(25); }
    await sleep(500); const a = await grab(); await touch('touchEnd'); await frame('home', img('car', a));
  },
  /** 车型配置：车机上看着一份要导入的，手机上是列表 */
  async cars() {
    await car(); await tab('setup'); await act('page:cars'); await sleep(400); const a = await grab();
    await phone(); await tab('setup'); await act('page:cars'); await sleep(400); await duo('cars', a, await grab(), true);
  },
  /** 场景：开在「没关好」上，后备箱开着 */
  async scene() { await car(); await tab('scene'); await act('scene:ajar'); await sleep(300); await frame('scene', img('car', await grab())); },
  /** 自动播放：两边都是列表 */
  async auto() {
    await car('?auto=1'); await tab('scene'); await act('scene:auto'); await sleep(400); const a = await grab();
    await phone('?auto=1'); await tab('setup'); await act('page:scene'); await sleep(200); await act('page:auto'); await sleep(400); await duo('auto', a, await grab(), true);
  },
  /** 识别信号：车机上正要开始，手机上已经认出来了 */
  async learn() {
    await car(); await js('__mock.api.settings({debug:true})'); await tab('scene'); await act('scene:belt'); await act('learn:belt'); await sleep(300); const a = await grab();
    await phone(); await js('__mock.api.settings({debug:true})'); await tab('setup'); await act('page:scene'); await sleep(200); await act('scene:charge'); await sleep(200); await act('learn:charge'); await act('learnOp:start');
    await till(`/识别成功，已启用/.test(document.querySelector('#sheet').textContent)`); await sleep(400);
    await duo('learn', a, await grab());
  },
  /** AI：车机上问了一句，手机上刚填好 */
  async mind() {
    await car('?ai=1'); await tab('setup'); await act('page:mind'); await sleep(300); await act('mindQuick:0'); await till('MD.turns.length===2&&!MD.busy'); await sleep(400); const a = await grab();
    await phone(); await tab('setup'); await act('page:mind'); await sleep(200); await act('mindSet'); await js(`document.querySelector('#m_key').value='sk-demo-7Qm2'`); await act('mindLink');
    await till(`/已连接/.test(document.querySelector('#sheet').textContent)`); await sleep(400);
    await duo('mind', a, await grab(), true);
  },
  async ball() { await car(); await tab('setup'); await act('page:ball'); await act('set.ball_form:card'); await sleep(250); await frame('ball', img('car', await grab())); },
  async light() { await car('?theme=light'); await sleep(200); await frame('light', img('car', await grab())); },
  async update() { await car('?new=1'); await sleep(900); await frame('update', img('car', await grab())); },
  /** K 歌：车机上连着两支话筒，其中一部手机正在唱，看得到歌词 */
  async song() {
    const sing = `__mock.d.music.pos=9500;__mock.d.music.at=Date.now();songPull(false)`;
    await car(); await tab('song'); await sleep(300); await tap('.songs .item>button', 2); await sleep(400);
    await js(`__mock.join('小米 14',118);__mock.join('Mate 60',132);__mock.d.sing.mics[0].on=true;refresh();` + sing); await sleep(900); const a = await grab();
    await phone('?to=in'); await tap('#stage .key'); await till('Q.sing.ready');
    await js(`__mock.api['music/play']({id:__mock.api.music({list:true}).list[1].id});` + sing); await sleep(1600); await duo('song', a, await grab(), true);
  },
  /** 声浪：正踩着油门 */
  async rev() {
    await car('?eng=f458&look=yellow&rpm=7400&kmh=172&gear=4'); await tab('rev'); await till(`document.querySelector('.rm svg')`); await sleep(1200);
    const [x, y] = await at('[data-pad=gas]'); await touch('touchStart', x, y - 90); await sleep(500); const a = await grab(); await touch('touchEnd'); await frame('rev', img('car', a));
  },
  /** 座舱的面板。车是页面检查用的那辆假车（car/test/deck.js） */
  async deck() {
    await deck('panel', null, {gear: 'D', speed: 61.4, shown: 64, w0: 61.4, w1: 61.4, w2: 61.4, w3: 61.4, epb: 0, brake: 0, pedal: 18, output: 22, power: 31, amp: 85, flow: 'ev', title: '一路向西', artist: '演示歌曲', mPlay: 1, navDist: 420, navIcon: 3, navRoad: '知春路', limit: 60});
    await sleep(2500); await frame('deck', img('car', await grab()));
  },
  /** 座舱的仪表页：左边是大图，右边挑样子 */
  async gauge() { await deck('cluster', {theme: 'coast', cluster: ''}); await sleep(2500); await frame('gauge', img('car', await grab())); },
  /** 别的仪表拼成一张，用的是「选仪表」里的小样，先拍 see */
  async looks() {
    const ui = path.join(ROOT, 'car/assets/ui'), b64 = f => fs.readFileSync(path.join(ui, f)).toString('base64');
    await car(); const all = (await js('LOOKS')).slice(1);
    await frame('looks', '<div class="all">' + all.map(x => `<figure><img src="data:image/webp;base64,${b64('dash/see-' + x[0] + '.webp')}"><figcaption>${x[1]}</figcaption></figure>`).join('') + '</div>',
      `@font-face{font-family:H;src:url(data:font/woff2;base64,${b64('fonts/NotoSansSC-Bold.woff2')})}.all{display:grid;grid-template-columns:repeat(4,346px);grid-gap:14px}figure{background:#14171b;border-radius:14px;overflow:hidden;box-shadow:0 4px 12px rgba(0,0,0,.28)}
      figure img{display:block;width:346px;height:173px;object-fit:cover}figcaption{font:22px H;color:#fff;padding:7px 14px 10px}`);
  },
  async long() {
    await car(); await live(10300); await js(`__mock.say('已连续响 10 秒。最多连续响 30 秒，建议停一会儿',true);refresh()`); await sleep(400);
    const a = await grab(); await touch('touchEnd'); await frame('long', img('car', a));
  },
  /** 手机四连 */
  async phone() {
    const all = [];
    await phone(); await act('mode:open'); let [x, y] = await at('#stage .key');
    await touch('touchStart', x, y); await sleep(50); await touch('touchEnd'); await sleep(1700); all.push(await grab());
    await phone(); await tab('sound'); await sleep(300); all.push(await grab());
    await phone(); await tab('file'); await sleep(300); all.push(await grab());
    await phone(); await tab('setup'); await sleep(300); all.push(await grab());
    await frame('phone', '<div class="row">' + all.map(b => img('phone', b)).join('') + '</div>');
  },
  /** 手机第一次连车机，两边数字一样 */
  async pair() {
    await phone('?phase=pick&first=1'); await sleep(400); await tap('#stage .acts .btn'); await sleep(500);
    const code = await js(`document.querySelector('.code').textContent`), b = await grab();
    await car(); await js(`__mock.d.phone.ask={code:${JSON.stringify(code)},name:'小米 14'};refresh()`); await sleep(500);
    await duo('pair', await grab(), b, true);
  },
  /** 会动的：按住、录、松手、播到车外。白圈是手指 */
  async demo() {
    const k = 3, {identifier} = await send('Page.addScriptToEvaluateOnNewDocument', {source: slow(k)});
    await car(); await sleep(2000);
    const [x, y] = await at('#stage .key'), finger = on => js(`(function(){var f=document.getElementById('finger')||document.body.appendChild(document.createElement('i'));f.id='finger';
      f.style.cssText='position:fixed;z-index:99;pointer-events:none;left:${x + 10}px;top:${y + 30}px;width:140px;height:140px;border-radius:50%;border:8px solid #fff;background:rgba(110,116,124,.6);box-shadow:0 0 0 4px rgba(0,0,0,.4);transition:opacity .15s,transform .15s;opacity:${on ? 1 : 0};transform:scale(${on ? 1 : 1.5})'})()`);
    await finger(false);
    const shots = await film(k, [[800, () => finger(true)], [1000, () => touch('touchStart', x, y)], [4000, () => touch('touchEnd')], [4000, () => finger(false)]], 8000);
    await send('Page.removeScriptToEvaluateOnNewDocument', {identifier});
    const cels = [];
    for (const f of shots) { const c = await cel(f.png, cels.length); if (c) cels.push(Object.assign(c, {ms: f.ms})); else cels[cels.length - 1].ms += f.ms; }
    save('demo', webp(cels), cels.length + ' 格');
  },
  /** 仪表的小样，「选仪表」那张单子用的，存到 car/assets/ui/dash/。不是说明里的图，要点名才拍 */
  async see() {
    const with_ = {yellow: ['f458', .8], track: ['gt3', .9], retro: ['supra', .72], grid: ['m5', .7], pixel: ['evo', .8],
      unicorn: ['mecha', .82], visor: ['jet', .8], bull: ['v12bull', .82],
      tourbillon: ['zonda', .78], f1wheel: ['f1v12', .86], initial: ['ae86', .82],
      manga: ['s15', .84], warp: ['ship', .78]};
    await open(CAR, 'dash.html?id=yellow', 1960, 980, .27);
    for (const [id, name] of await js('LOOKS')) {
      const [eng, k] = with_[id];
      await open(CAR, 'dash.html?id=' + id + '&eng=' + eng + '&on=0', 1960, 980, .27);
      const red = await js(`CARS.filter(function(x){return x.id==='${eng}'})[0].red`);
      await open(CAR, 'dash.html?id=' + id + '&eng=' + eng + '&rpm=' + Math.round(red * k), 1960, 980, .27);
      await till('window.ready'); await sleep(200);
      const data = webp([await cel(await grab())]);
      fs.writeFileSync(path.join(ROOT, 'car/assets/ui/dash/see-' + id + '.webp'), data);
      console.log('see-' + id + '.webp  ' + name + '  ' + Math.round(data.length / 1024) + ' KB');
    }
  }
};

(async () => {
  fs.mkdirSync(OUT, {recursive: true});
  const run = (f, port) => spawn(process.execPath, [path.join(ROOT, f), port], {stdio: 'ignore'});
  const kids = [run('car/test/preview_server.js', CAR), run('phone/test/preview_server.js', PHONE)], prof = fs.mkdtempSync(path.join(os.tmpdir(), 'ct-shots-'));
  kids.push(spawn(chrome, ['--headless', '--disable-gpu', '--hide-scrollbars', '--no-first-run', '--remote-debugging-port=' + CDP, '--user-data-dir=' + prof, 'about:blank'], {stdio: 'ignore'}));
  try {
    let page;
    for (let i = 0; i < 80 && !page; i++) { await sleep(150); try { page = (await (await fetch('http://127.0.0.1:' + CDP + '/json')).json()).find(x => x.type === 'page'); } catch (e) { } }
    ws = new WebSocket(page.webSocketDebuggerUrl);
    await new Promise(r => { ws.onopen = r; });
    ws.onmessage = m => { const d = JSON.parse(m.data); if (!d.id) return; const [ok, no] = wait[d.id]; delete wait[d.id]; d.error ? no(new Error(JSON.stringify(d.error))) : ok(d.result); };
    await send('Runtime.enable'); await send('Page.enable'); await send('Emulation.setTouchEmulationEnabled', {enabled: true});
    for (const k of only ? only.split(',') : Object.keys(S).filter(k => k !== 'see')) await S[k]();
  } finally {
    kids.forEach(p => p.kill());
    try { fs.rmSync(prof, {recursive: true, force: true, maxRetries: 10, retryDelay: 100}); } catch (e) { }
  }
  process.exit(0);
})().catch(e => { console.error(e); process.exit(1); });
