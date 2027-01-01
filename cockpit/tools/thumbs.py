#!/usr/bin/env python3
"""重画选主题、选模板、选车衣时看的小图：web/art/thumb/*.webp。改了主题或模板的样子就跑一次。

  python tools/thumbs.py [chrome 的路径] [只画哪几张，逗号隔开]

用本机的 Chrome 打开 web/out.html 截图，再缩小。要装 Pillow。不联网。
"""
import base64, hashlib, http.server, io, json, os, re, socket, struct, subprocess, sys, tempfile, threading, time, urllib.parse, urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / 'web/art/thumb'
CHROME = 'C:/Program Files/Google/Chrome/Application/chrome.exe'
# 图片视频组件里放的样图、每个主题停在演示的第几秒（挑一个好看的时刻）。HUD 停在发动机在转的时候，三个数都有；“导航”停在有车道的时候
MEDIA, AT = 'web/art/photo/scene.webp', {'coast': 41, 'kart': 26, 'block': 26, 'suit': 44}
# 原厂画面垫在底下，地图和摄像头的位置画个样子：真的画面在车上是系统贴上去的，这里没有
UNDER = r'''(() => { const hud = /s=hud/.test(location.search), W = hud ? 480 : 1920, H = hud ? 240 : 720, st = window.stage, D = st.D || Live.D, put = z => { const c = document.createElement('canvas'); c.width = W; c.height = H; c.style.cssText = 'position:absolute;left:0;top:0;z-index:' + z; document.body.appendChild(c); return c.getContext('2d'); };
  Factory.use(st.set); const b = st.board, s = Factory.from(D), g = put(-1); if (hud) { Factory.road(g, W, H, null, 0); Factory.hudOver(put(50), s); } else if (b.items.length) Factory.clusterUnder(g, s);
  for (const {q} of b.items) if (q.k === 'map' || q.k === 'cam') { const g = put(q.k === 'cam' ? 49 : -1); g.save(); P2.rr(g, q.x, q.y, q.w, q.h, 6); g.clip(); g.translate(q.x, q.y); if (q.k === 'map') {
      const m = Math.max(q.w, q.h) / 100; g.fillStyle = '#e9edf0'; g.fillRect(0, 0, q.w, q.h); g.fillStyle = '#cfe6cf'; g.fillRect(q.w * .62, 0, q.w * .4, q.h * .34); g.fillStyle = '#bfdcf0'; g.fillRect(0, q.h * .72, q.w * .3, q.h * .3); g.lineCap = 'round';
      const l = (p, w, c) => { g.beginPath(); p.forEach((k, i) => g[i ? 'lineTo' : 'moveTo'](k[0] * q.w, k[1] * q.h)); g.strokeStyle = c; g.lineWidth = w * m; g.stroke(); }; for (const p of [[[-.1, .3], [1.1, .22]], [[.24, -.1], [.3, 1.1]], [[.8, -.1], [.74, 1.1]], [[-.1, .66], [1.1, .58]], [[-.1, .92], [1.1, .86]]]) { l(p, 5, '#c9d0d6'); l(p, 3.6, '#fff'); }
      const way = [[.52, 1.1], [.52, .62], [.77, .6], [.8, -.1]]; l(way, 5, '#1f7f45'); l(way, 3.4, '#34c46e'); g.translate(q.w * .52, q.h * .74); g.fillStyle = '#2b7bff'; g.strokeStyle = '#fff'; g.lineWidth = m; g.beginPath(); g.moveTo(0, -5 * m); g.lineTo(3.6 * m, 4 * m); g.lineTo(0, 2 * m); g.lineTo(-3.6 * m, 4 * m); g.closePath(); g.fill(); g.stroke();
    } else { Factory.road(g, q.w, q.h, null, 0); const r = (q.p || {}).seat === 'right'; g.fillStyle = '#d9dcde'; g.beginPath(); g.moveTo(r ? 0 : q.w, q.h * .3); g.quadraticCurveTo(r ? q.w * .15 : q.w * .85, q.h * .5, r ? q.w * .14 : q.w * .86, q.h); g.lineTo(r ? 0 : q.w, q.h); g.fill(); } g.restore(); } })()'''


class Files(http.server.SimpleHTTPRequestHandler):
    extensions_map = {**http.server.SimpleHTTPRequestHandler.extensions_map, '.js': 'text/javascript', '.webp': 'image/webp', '.woff2': 'font/woff2'}
    def translate_path(self, p):
        p = urllib.parse.unquote(p.split('?')[0]).lstrip('/')
        return str(ROOT / (MEDIA if p.startswith('media/') or p == 'photo' else p))
    def log_message(self, *a): pass


class Server(http.server.ThreadingHTTPServer):
    def handle_error(self, *a): pass  # 换页时浏览器会扔掉没下完的


class Tab:
    """Chrome 调试口的一个标签页"""
    def __init__(self, url):
        u = urllib.parse.urlparse(url); self.s = socket.create_connection((u.hostname, u.port), 30); self.n = 0
        self.s.sendall(f'GET {u.path} HTTP/1.1\r\nHost: {u.netloc}\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: {base64.b64encode(os.urandom(16)).decode()}\r\nSec-WebSocket-Version: 13\r\n\r\n'.encode())
        self.f = self.s.makefile('rb')
        while self.f.readline().strip(): pass

    def call(self, method, **params):
        self.n += 1; d = json.dumps({'id': self.n, 'method': method, 'params': params}).encode(); k = os.urandom(4)
        self.s.sendall(bytes([0x81, 254 if len(d) < 65536 else 255]) + (struct.pack('>H', len(d)) if len(d) < 65536 else struct.pack('>Q', len(d))) + k + bytes(b ^ k[i & 3] for i, b in enumerate(d)))
        while True:
            m = b''; end = False
            while not end:
                a, l = self.f.read(2); l &= 127
                if l > 125: l = int.from_bytes(self.f.read(2 if l == 126 else 8), 'big')
                part = self.f.read(l); end = bool(a & 128); m += part if a & 15 < 8 else b''
            r = json.loads(m) if m else {}
            if r.get('id') == self.n:
                if 'error' in r: raise RuntimeError(f"{method}: {r['error']}")
                return r['result']

    def js(self, code): return self.call('Runtime.evaluate', expression=code, returnByValue=True)['result'].get('value')


def wanted():
    """每张小图：文件名、宽高、out.html 的参数"""
    themes = [p.stem for p in sorted((ROOT / 'web/themes').glob('*.js'))]
    for t in themes: yield t, 1920, 720, f's=cluster&theme={t}'
    for which, i in re.findall(r"add\('(cluster|hud)', '(\w+)'", (ROOT / 'web/js/templates.js').read_text(encoding='utf-8')):
        for name in ('hud-' + i, f'hud-{i}-mid') if which == 'hud' else ('set-' + i,):
            yield (name, *((480, 240) if which == 'hud' else (1920, 720)), f's={which}&{which}={i}&theme=offroad&map=1&media=a.webp')


def skins():
    """自带的车衣：编号都写在 Looks.java 里，第一个是不贴"""
    return re.search(r'SKINS = \{([^}]*)\}', (ROOT / 'core/src/com/cockpitlab/core/theme/Looks.java').read_text(encoding='utf-8')).group(1).replace('"', '').split(', ')[2::2]


def main():
    from PIL import Image
    a = [x for x in sys.argv[1:] if x.endswith('.exe') or '/' in x]; only = [y for x in sys.argv[1:] if x not in a for y in x.split(',')]; OUT.mkdir(parents=True, exist_ok=True)
    srv = Server(('127.0.0.1', 0), Files); threading.Thread(target=srv.serve_forever, daemon=True).start(); port = 2400 + os.getpid() % 480
    pr = subprocess.Popen([a[0] if a else CHROME, f'--remote-debugging-port={port}', '--remote-allow-origins=*', f'--user-data-dir={tempfile.mkdtemp(prefix="thumbs")}', '--no-first-run', '--headless=new', '--mute-audio', '--ignore-gpu-blocklist', '--enable-gpu', 'about:blank'], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    api = lambda p, m='GET': urllib.request.urlopen(urllib.request.Request(f'http://127.0.0.1:{port}/json/{p}', method=m), timeout=10).read()
    try:
        for _ in range(100):
            try: api('version'); break
            except OSError: time.sleep(.1)
        t = Tab(json.loads(api('new?about:blank', 'PUT'))['webSocketDebuggerUrl']); t.call('Page.enable'); t.call('Emulation.setDefaultBackgroundColorOverride', color={'r': 0, 'g': 0, 'b': 0, 'a': 255})
        for name, w, h, q in wanted():
            if only and name not in only: continue
            at = AT.get(name, 12 if re.match('hud-(?!navi)', name) else 26)
            t.call('Emulation.setDeviceMetricsOverride', width=w, height=h, deviceScaleFactor=1, mobile=False); t.call('Page.navigate', url=f'http://127.0.0.1:{srv.server_address[1]}/web/out.html?{q}&demo=drive&at={at}&shot=1'); t0 = time.time()
            while time.time() - t0 < 20 and not t.js('!!(window.stage&&stage.boot>=1&&document.fonts.status!=="loading")'): time.sleep(.1)
            t.js('document.fonts.load("700 50px " + F.orb) && 0')  # 原厂的字只画一次，字体要先到
            # 原厂 HUD 只留车速和限速时的大排法
            if name.endswith('-mid'): t.js('stage.config(Object.assign({}, stage.set, {hudMid: true}))')
            time.sleep(2.2 if w > 480 else .6); t.js(UNDER); time.sleep(.2)
            im = Image.open(io.BytesIO(base64.b64decode(t.call('Page.captureScreenshot', format='png')['data']))).convert('RGB').resize((480, 180) if w > 480 else (384, 192), Image.LANCZOS); f = OUT / f'{name}.webp'; im.save(f, quality=84, method=6)
            print(f'{name} {f.stat().st_size // 1024} KB', t.js("(window.stage&&(stage.glError||stage.wallError))||document.getElementById('e').textContent") or '', flush=True)
        # 车衣的小图只要图案，不用开画面
        l = [i for i in skins() if not only or 'skin-' + i in only]
        if l: t.call('Page.navigate', url='about:blank'); time.sleep(.3); t.js((ROOT / 'web/js/wrap.js').read_text(encoding='utf-8'))
        for i in l:
            u = t.js("(()=>{const c=document.createElement('canvas');c.width=320;c.height=120;c.getContext('2d').drawImage(wrapPattern('" + i + "'),100,100,640,240,0,0,320,120);return c.toDataURL('image/png')})()")
            f = OUT / f'skin-{i}.webp'; Image.open(io.BytesIO(base64.b64decode(u.split(',')[1]))).convert('RGB').save(f, quality=84, method=6); print(f'skin-{i} {f.stat().st_size // 1024} KB', flush=True)
        if not only: Image.new('RGB', (480, 180), '#12181e').save(OUT / 'blank.webp', quality=80)
    finally:
        pr.kill(); srv.shutdown()


if __name__ == '__main__':
    if hasattr(sys.stdout, 'reconfigure'): sys.stdout.reconfigure(encoding='utf-8')
    main()
