/* 在电脑浏览器里看手机端界面：node phone/test/preview_server.js [端口]，打开 http://127.0.0.1:8098/ */
const http = require('http'), fs = require('fs'), path = require('path');
const UI = path.join(__dirname, '../assets/ui'), CAR = path.join(__dirname, '../../car'), port = +process.argv[2] || 8098;
const MIME = {'.html': 'text/html; charset=utf-8', '.css': 'text/css', '.js': 'application/javascript', '.woff2': 'font/woff2', '.png': 'image/png', '.webp': 'image/webp'};
http.createServer((q, r) => {
  let f = decodeURIComponent(q.url.split('?')[0]);
  if (f === '/') f = '/index.html';
  const thumb = /^\/thumb\/([a-z0-9-]+\.webp)$/.exec(f), own = {'/car_host.js': path.join(CAR, 'test/mock_host.js'), '/mock_phone.js': path.join(__dirname, 'mock_phone.js'), '/sys.otf': process.env.FONT || ''}[f];
  const p = own || (thumb ? path.join(__dirname, '../../cockpit/web/art/thumb', thumb[1]) : f.startsWith('/fonts/') ? path.join(CAR, 'assets/ui', f) : path.join(UI, f));
  if (!fs.existsSync(p) || f.includes('..')) { r.writeHead(404); r.end(); return; }
  let b = fs.readFileSync(p);
  if (f === '/index.html') b = Buffer.from(String(b).replace('<script src="ui.js">', '<script>window.__SAY=' + fs.readFileSync(path.join(CAR, 'assets/say/index.json')) + ';window.__RADIO=' + fs.readFileSync(path.join(CAR, 'assets/radio.json')) + ';window.__VOICES=' + JSON.stringify(JSON.parse(fs.readFileSync(path.join(CAR, 'assets/voices.json'))).list) + '</script><script src="car_host.js"></script><script src="mock_phone.js"></script><script src="ui.js">'));
  if (f === '/ui.css' && process.env.FONT) b = Buffer.from('@font-face{font-family:SYS;src:url(/sys.otf)}' + String(b).replace(/"Noto Sans CJK SC"|sans-serif/g, 'SYS,$&'));
  r.writeHead(200, {'Content-Type': MIME[path.extname(p)] || 'application/octet-stream', 'Cache-Control': 'no-store'});
  r.end(b);
}).listen(port, '127.0.0.1', () => console.log('http://127.0.0.1:' + port + '/'));
