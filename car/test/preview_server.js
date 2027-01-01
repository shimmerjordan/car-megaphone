/*
 * 在电脑浏览器里看界面：node test/preview_server.js [端口]，打开 http://127.0.0.1:8099/
 * 座舱那几页从 cockpit/web 里拿。环境变量 SIM 指向开着的座舱仿真器（python cockpit/tools/build.py sim，http://127.0.0.1:端口）时，那几页里的数据和操作都是真的走一遍。
 * 环境变量 KEEP 不是空的时，网页能把文件留着不重读，和车机里一样；平常不留，改了文件刷新就看得到。
 * 环境变量 FONT 指向一个思源黑体 Regular 时，用它代替电脑自带的黑体，看到的字和安卓车机一样。
 */
const http = require('http'), fs = require('fs'), path = require('path');
const UI = path.join(__dirname, '..', 'assets', 'ui'), port = +process.argv[2] || 8099;
const KEEP = process.env.KEEP ? 'max-age=86400' : 'no-store', MIME = {'.html': 'text/html; charset=utf-8', '.css': 'text/css', '.js': 'application/javascript', '.woff2': 'font/woff2', '.png': 'image/png', '.webp': 'image/webp'};
/** 座舱的网页，和要转给仿真器的 */
const WEB = path.join(__dirname, '../../cockpit/web'), SIM = process.env.SIM || '';
function deck(f, q, r) {
  /* 座舱的页面里用鸣野的样式和字体，写的是安装包里的路径 */
  const at = f.startsWith('/web/') ? [WEB, f.slice(5)] : f.startsWith('/assets/ui/') ? [UI, f.slice(11)] : null;
  if (at) {
    const p = path.join(at[0], at[1]);
    if (!p.startsWith(at[0]) || !fs.existsSync(p) || !fs.statSync(p).isFile()) { r.writeHead(404); r.end(); return true; }
    r.writeHead(200, {'Content-Type': MIME[path.extname(p)] || 'application/octet-stream', 'Cache-Control': KEEP});
    fs.createReadStream(p).pipe(r);
    return true;
  }
  if (!/^\/(call|live|photo|wrap|cover|media\/.*|cars\/.*|cam\/.*)$/.test(f)) return false;
  /* 没有仿真器时，图片都拿一张现成的顶上 */
  const some = path.join(WEB, 'art/thumb/coast.webp');
  if (!SIM && /^\/(photo|wrap|cover|media\/.*)$/.test(f) && fs.existsSync(some)) { r.writeHead(200, {'Content-Type': 'image/webp'}); fs.createReadStream(some).pipe(r); return true; }
  if (!SIM) { r.writeHead(404); r.end(); return true; }
  const h = Object.assign({}, q.headers, {host: new URL(SIM).host});      // 仿真器只认从它自己那儿来的
  delete h.origin;
  delete h.referer;
  const to = http.request(SIM + q.url, {method: q.method, headers: h}, a => { r.writeHead(a.statusCode, a.headers); a.pipe(r); });
  to.on('error', () => { r.writeHead(502); r.end(); });
  r.on('close', () => to.destroy());
  q.pipe(to);
  return true;
}
/** 全部发动机，从 Engines.java 里读出来，和 Howl.java 给页面的一样 */
function cars() {
  const src = fs.readFileSync(path.join(UI, '../../src/com/car/talk/Engines.java'), 'utf8'), group = {}, out = [];
  for (const m of src.matchAll(/(\w+) = "([^"]+)"/g)) group[m[1]] = m[2];
  for (const p of src.split(/(?=add\([A-Z]+, ")/).slice(1)) {
    const a = /^add\((\w+), "(\w+)", "([^"]+)", "([^"]+)"\)/.exec(p), r = /\.revs\((\d+), (\d+), (\d+)\)/.exec(p), top = /\.box\(\d+, [\d.]+, ([^)]+)\)/.exec(p)[1].split(',').map(Number);
    out.push({id: a[2], name: a[3], group: group[a[1]], brief: a[4], idle: +r[1], red: +r[2], cut: +r[3], gears: top.length, fast: top[top.length - 1], turbo: /\.turbo\(/.test(p) ? 1 : 0, blower: /\.blower\(/.test(p) ? 1 : 0, hum: /\.hum = /.test(p) ? 1 : 0});
  }
  return JSON.stringify(out);
}
/* 手机传音频那一页（/phone）用的假车机，接口和 UploadServer.java 一致 */
const box = {sounds: [{id: 'a1', name: '叮咚礼貌提醒', sec: 1.4}, {id: 'a2', name: '谢谢礼让', sec: 2.1}], songs: [{name: '晴朗的一天.mp3', mb: 9.6, words: false}], app: 1700000, ver: '1.8.0'};
function phone(f, q, r) {
  const arg = new URL('http://x' + q.url).searchParams, name = arg.get('name'), say = d => { r.writeHead(200, {'Content-Type': 'application/json'}); r.end(JSON.stringify(d)); };
  let n = 0;
  q.on('data', b => { n += b.length; }).on('end', () => setTimeout(() => {
    if (f === '/api/list') return say(Object.assign({ok: true}, box));
    if (f === '/up') box.sounds.push({id: 'n' + box.sounds.length, name: name.replace(/\.\w+$/, ''), sec: 3});
    else if (f === '/up_song') { if (/\.ncm$/i.test(name)) return say({ok: false, error: '这是加密的歌曲，只能在原来的音乐软件里播放。请换成 MP3、M4A 等格式'}); if (/\.lrc$/i.test(name)) box.songs.forEach(x => { if (x.name.replace(/\.\w+$/, '') === name.slice(0, -4)) x.words = true; }); else box.songs.push({name, mb: Math.round(n / 104857.6) / 10, words: false}); }
    else if (f === '/del') box.sounds = box.sounds.filter(x => x.id !== arg.get('id'));
    else if (f === '/del_song') box.songs = box.songs.filter(x => x.name !== name);
    say({ok: true, name});
  }, f.startsWith('/up') ? 400 : 0));
}
http.createServer((q, r) => {
  let f = decodeURIComponent(q.url.split('?')[0]);
  if (deck(f, q, r)) return;
  if (['/api/list', '/up', '/up_song', '/del', '/del_song'].includes(f)) return phone(f, q, r);
  if (f === '/phone' || f === '/get') f = '/upload.html';
  if (f === '/app.apk') { r.writeHead(200, {'Content-Type': 'application/vnd.android.package-archive', 'Content-Disposition': 'attachment; filename=car-megaphone-phone-1.9.0.apk'}); r.end('apk'); return; }
  if (f === '/') f = '/index.html';
  const own = {'/mock_host.js': path.join(__dirname, 'mock_host.js'), '/dash.html': path.join(__dirname, 'dash.html'), '/sys.otf': process.env.FONT || ''}[f], p = own || path.join(UI, f);
  if (!own && !p.startsWith(UI) || !fs.existsSync(p)) { r.writeHead(404); r.end(); return; }
  let b = fs.readFileSync(p);
  if (f === '/dash.html') b = Buffer.from(String(b).replace('/*ENGINES*/', 'var CARS=' + cars()));
  if (f === '/index.html') b = Buffer.from(String(b).replace('<script src="ui.js">', '<script>window.__SIM=' + !!SIM + ';window.__SAY=' + fs.readFileSync(path.join(UI, '../say/index.json')) + ';window.__RADIO=' + fs.readFileSync(path.join(UI, '../radio.json')) + ';window.__VOICES=' + JSON.stringify(JSON.parse(fs.readFileSync(path.join(UI, '../voices.json'))).list) + ';window.__CARS=' + cars() + '</script><script src="mock_host.js"></script><script src="ui.js">'));
  if (f === '/ui.css' && process.env.FONT) b = Buffer.from('@font-face{font-family:SYS;src:url(/sys.otf)}' + String(b).replace(/"Noto Sans CJK SC"|sans-serif/g, 'SYS,$&'));
  r.writeHead(200, {'Content-Type': MIME[path.extname(p)] || 'application/octet-stream', 'Cache-Control': KEEP});
  r.end(b);
}).listen(port, '127.0.0.1', () => console.log('http://127.0.0.1:' + port + '/'));
