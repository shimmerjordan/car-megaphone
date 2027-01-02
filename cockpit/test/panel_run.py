#!/usr/bin/env python3
"""中控面板：在 Chromium 66（和车机一个内核）里打开，像手指一样去滑、去拼，再量它费不费。不用车机，不联网。

  CHROME=…/chrome.exe python cockpit/test/panel_run.py play           操作对不对，约一分钟
  CHROME=…/chrome.exe python cockpit/test/panel_run.py odd            不顺的时候对不对：手指丢了、车忽然动了、连点两下、座舱还没起来，约一分钟
  CHROME=…/chrome.exe python cockpit/test/panel_run.py fit            四种窗口大小、四套风格、每一页：字有没有切掉、压着、跑出框
  CHROME=…/chrome.exe python cockpit/test/panel_run.py perf [秒数]    放着演示数据量 60 秒：脚本耗时、重画几次、节点和内存涨没涨
  加 --shot 文件夹，play、odd 每走一步留一张图
  加 SLOW=3 把网页调慢三倍再跑，看有没有按时间猜的检查：流水线的机器慢，那种在那边才会不过

外面套一层假的鸣野（HOST），和车上一样：左边 2.3 rem 的侧栏，面板在 iframe 里。
"""
import base64, http.server, json, os, shutil, socket, struct, subprocess, sys, tempfile, threading, time, urllib.parse, urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / 'tools'))
from thumbs import Server, Tab  # noqa: E402

W, H, SIDE = 2736, 980, 230
SLOW = float(os.environ.get('SLOW') or 1)
NAMES = {'city': '通勤', 'far': '长途', 'trail': '越野', 'charge': '充电', 'park': '停车'}
HOST = '''<!doctype html><html style="font-size:100px"><meta charset=utf-8><body style="margin:0;background:#101214;overflow:hidden"><script>
const did = [], mark = (n, r) => (...a) => { did.push([n].concat(a)); return Promise.resolve(r); }, now = {busy: '', name: '', ref: '', outside: false}, rev = {on: false, name: '直列四缸', where: 'in'};
const change = f => (...a) => { f(...a); frames[0].megaChanged(); return Promise.resolve({}); };
const amap = {id: 'com.autonavi.amapauto', name: '高德地图'}, lots = ['音乐', '收音机', '设置', '相机', '日历'].map((n, i) => ({id: 'a.b' + i, name: n})).concat(/noamap/.test(location.search) ? [] : amap);
const words = ['谢谢礼让', '请先走', '借过一下', '倒车请注意', '远光灯请关一下', '车门要开了'];
window.Mega = {phrases: () => Promise.resolve(words.map((t, i) => ({ref: 'say:s' + i, name: t, text: t}))),
  say: change(r => { did.push(['say', r]); Object.assign(now, {busy: 'play', name: '', ref: r, outside: true}); }), stop: change(() => { did.push(['stop']); Object.assign(now, {busy: '', ref: '', outside: false}); }),
  hold: change(on => { did.push(['hold', on]); Object.assign(now, {busy: on ? 'talk' : '', outside: on}); }), now: () => now, rev: change(on => { did.push(['rev', on]); rev.on = on; }), revNow: () => rev,
  apps: () => Promise.resolve(lots.slice()), open: mark('open', {}), map: mark('map', {}), perm: mark('perm', {}), full: mark('full'), isFull: () => false, go: mark('go')};
/* 座舱那头：办事转给 /call，摄像头只记下要看哪几格。网址里写了 car 就当作连着车：数是 cars 里的，cut 以后再也没有新的 */
window.bridge = () => Object.assign({eyes: s => did.push(['eyes', JSON.parse(s)]), log: t => did.push(['log', t]), ask: (id, s) => fetch('/call', {method: 'POST', body: s}).then(r => r.json()).then(r => frames[0].got(id, r))}, /car=1/.test(location.search) && {pull: () => { const now = performance.now(), v = {}; if (!cut) { beat = now; for (const k in cars) v[k] = [cars[k], now]; } return JSON.stringify({run: 1, seq: 1, now, link: beat, beat, v}); }});
let cut = false, beat = 0; const cars = {speed: 62, shown: 65, gear: 'D4', power: 18, output: 21, rpm: 1800, eng: 2, hyb: 2, limit: 80, coolant: 88, gearOil: 74, outTemp: 4, navIcon: 3, navDist: 900, navRoad: '学院路', navLeft: 12400, navTime: 1260, soc: 71, fuel: 63, ev: 74, dte: 533};
</script><iframe src="/web/panel.html?in=1&QUERY" style="position:absolute;left:SIDEpx;top:0;border:0;width:WIDEpx;height:HIGHpx"></iframe></html>'''
# 页面里的帮手。面板的脚本都在 iframe 里，用 const 写的名字要在它自己那边取
HELP = '''window.T = (() => { const w = frames[0], d = w.document, x = w.eval('({Panel, Grid, Live, Edit, Auto, Mods})'); return Object.assign({w, d}, x, {
  at(sel, n, fx, fy) { const e = typeof sel === 'string' ? d.querySelectorAll(sel)[n || 0] : sel; if (!e) return null; const r = e.getBoundingClientRect(); return [r.left + r.width * (fx == null ? .5 : fx) + SIDE, r.top + r.height * (fy == null ? .5 : fy), r.width, r.height]; },
  one(k) { const m = x.Panel.page().l.filter(m => m.k === k)[0]; return m && m.e; }, item(k) { const q = x.Panel.page().s.items.filter(q => q.k === k)[0]; return q ? [q.x, q.y, q.w, q.h] : null; },
  /* 这一页的毛病：叠着的、出界的、画的地方和记的格子对不上的、模块数不对的 */
  bad() { const p = x.Panel.page(), l = p.s.items, out = []; l.forEach((a, i) => { l.forEach((b, j) => { if (j > i && x.Grid.hit(a, b)) out.push(a.k + ' 压着 ' + b.k); }); if (a.x < 0 || a.y < 0 || a.x + a.w > 16 || a.y + a.h > 8) out.push(a.k + ' 出界'); const r = x.Panel.rect(a), e = p.l[i] && p.l[i].e; if (!e || p.l[i].k !== a.k || Math.abs(parseFloat(e.style.left) - r.x) + Math.abs(parseFloat(e.style.top) - r.y) + Math.abs(parseFloat(e.style.width) - r.w) + Math.abs(parseFloat(e.style.height) - r.h) > .02) out.push(a.k + ' 画的和记的不一样'); });
    if (p.l.length !== l.length || p.up.querySelectorAll('.mod').length !== l.length) out.push('模块数不对 ' + [l.length, p.l.length, p.up.querySelectorAll('.mod').length]); return out.join('，'); },
  small: () => x.Panel.page().s.items.filter(q => q.w < x.Grid.KINDS[q.k][2][0] || q.h < x.Grid.KINDS[q.k][2][1]).map(q => q.k).join(),
  shown: s => { const e = d.querySelector(s); return !!e && e.offsetWidth > 0; }, on: () => (d.querySelector('#tabs .on') || {textContent: ''}).textContent, mid: () => { const r = d.querySelector('#tabs').getBoundingClientRect(); return [r.left, r.width].map(Math.round).join(); }, full: () => x.Panel.page().s.items.reduce((n, q) => n + q.w * q.h, 0),
  seen: () => [].filter.call(d.querySelectorAll('.page'), e => e.style.display !== 'none').length, all: () => d.querySelectorAll('.page').length, text: s => (d.querySelector(s) || {textContent: ''}).textContent, ed: () => d.body.classList.contains('ed'), sheet: () => d.querySelector('#mask').classList.contains('on'),
  /* 最后一次报给车机的有几路画面，没报过是 -1 */
  eyes: () => { const l = did.filter(q => q[0] === 'eyes'); return l.length ? l[l.length - 1][1].length : -1; },
  /* 等它出来、站稳了再说在哪儿：弹层刚开、刚进编辑的时候还在动 */
  async still(f) { for (let was = '', i = 0; i < 600; i++) { const r = f(), s = JSON.stringify(r); if (r && r[2] && s === was) return r; was = s; await new Promise(go => w.setTimeout(go, 50)); } return null; }
}); })(); 1'''


# 一页里的毛病。字按真的笔画量，不按行高：切掉了的、跑出这一块的、压着别的字和图标的。只为省地方写省略号的（歌名、歌词）不算
FIT = r'''window.fit = (() => {
  const cv = document.createElement('canvas').getContext('2d'), box = e => e.getBoundingClientRect(), up = (e, top, f) => { for (; e && e !== top; e = e.parentElement) { const r = f(e, getComputedStyle(e)); if (r !== undefined) return r; } };
  const seen = e => !(getComputedStyle(e).visibility === 'hidden' || up(e, document.body, (x, c) => c.display === 'none' || +c.opacity === 0 || undefined)), hit = (a, b) => Math.min(a.r, b.r) - Math.max(a.l, b.l) > 1 && Math.min(a.b, b.b) - Math.max(a.t, b.t) > 1;
  const ink = n => { const s = n.nodeValue.replace(/\s+/g, ' ').trim(), p = n.parentElement, g = document.createRange(); if (!s || !seen(p) || p.classList.contains('off')) return null; g.selectNodeContents(n); const q = g.getClientRects(), all = g.getBoundingClientRect(), c = getComputedStyle(p); if (!q.length || !all.width) return null;
    cv.font = [c.fontStyle, c.fontWeight, c.fontSize, c.fontFamily].join(' '); const m = cv.measureText(s), h = parseFloat(c.fontSize); let k = q.length - 1; if (c.webkitLineClamp !== 'none') while (k && q[k].top + q[k].height / 2 > box(p).bottom) k--; return {s, p, l: all.left, r: all.right, t: q[0].top + q[0].height / 2 - h * .4, b: q[k].top + q[k].height / 2 + h * (/[gjpqy]/.test(s) ? .5 : .4)}; };
  return m => { const out = [], b = box(m.e), w = document.createTreeWalker(m.e, NodeFilter.SHOW_TEXT), l = []; let x; while (w.nextNode()) if (x = ink(w.currentNode)) l.push(x);
    const hard = [].filter.call(m.e.querySelectorAll('.limit,.ic,.bar,.kn,.keys button,.lvl,.disc,.tag'), seen).map(e => { const r = box(e); return {e, l: r.left, r: r.right, t: r.top, b: r.bottom}; });
    for (const a of l) { if (up(a.p, m.e, (e, c) => { const r = box(e); return c.overflowX !== 'visible' && (a.b < r.top + 2 || a.t > r.bottom - 2) || undefined; })) continue; if (a.l < b.left - 3 || a.r > b.right + 3 && !a.p.closest('.ti,.ar,.ly,.lys,.by') || a.t < b.top - 3 || a.b > b.bottom + 3) out.push('出框 ' + a.s);
      up(a.p, m.e, (e, c) => { if (c.overflowX === 'visible') return; const r = box(e); if (a.b > r.bottom + 3 || a.t < r.top - 3 || a.r > r.right + 2 && !a.p.closest('.ti,.ar,.ly,.lys,.by')) out.push('切掉 ' + a.s); a.r = Math.min(a.r, r.right); });
      for (const k of l) if (k !== a && l.indexOf(k) > l.indexOf(a) && hit(a, k)) out.push('压着 ' + a.s + ' ' + k.s); for (const h of hard) if (!(h.e.contains && h.e.contains(a.p)) && hit(a, h)) out.push('压着图标 ' + a.s); }
    return out; };
})(); 1'''


class Site(http.server.SimpleHTTPRequestHandler):
    """/web/ 是座舱的网页，/assets/ui/ 是鸣野的（要它的字体），/host 是假的鸣野，/call 是假的座舱"""
    kept, asked, deny = None, [], False  # deny：没给读取通知的权限
    pics, late, down = [{'name': '山路.webp', 'kind': 'img'}, {'name': '路口.webp', 'kind': 'img'}], 0, False  # late：读设置要等几秒才有回话；down：座舱还没起来，什么都办不成

    def translate_path(self, p):
        p = urllib.parse.unquote(p.split('?')[0]).lstrip('/')
        if p.startswith('media/'): return str(ROOT / 'web/art/photo/scene.webp')
        return str(ROOT.parent / 'car' / p if p.startswith('assets/ui/') else ROOT / p)

    def say(self, kind, data):
        self.send_response(200); self.send_header('Content-Type', kind); self.send_header('Content-Length', str(len(data))); self.end_headers(); self.wfile.write(data)

    def do_GET(self):
        if not self.path.startswith('/host'): return super().do_GET()
        self.say('text/html; charset=utf-8', HOST.replace('QUERY', self.path.partition('?')[2]).replace('SIDE', str(SIDE)).replace('WIDE', str(W - SIDE)).replace('HIGH', str(H)).encode())

    def do_POST(self):
        o = json.loads(self.rfile.read(int(self.headers['Content-Length']))); Site.asked.append(o); act, do = o.get('act'), o.get('do'); r = {}
        if Site.down and act in ('panel', 'photos'): r = {'error': '座舱没有在运行', 'down': True}
        elif act == 'panel' and do == 'get': r = {'v': Site.kept}; time.sleep(Site.late)
        elif act == 'panel': Site.kept = o['v']; r = {'ok': True}
        elif act == 'music': r = {'ok': True}
        elif act == 'state': r = {'sources': [{'name': '歌', 'state': '要允许“读取通知”' if Site.deny else '在读'}]}
        elif act == 'photos': r = {'list': Site.pics, 'ver': 1}
        self.say('application/json', json.dumps(r).encode())

    def end_headers(self): self.send_header('Cache-Control', 'no-store'); super().end_headers()
    def log_message(self, *a): pass


Site.extensions_map = {**http.server.SimpleHTTPRequestHandler.extensions_map, '.js': 'text/javascript', '.webp': 'image/webp', '.woff2': 'font/woff2'}


class Page(Tab):
    """Tab 只等回话；这里把中间来的通知也留着，量重画要用"""
    def __init__(self, url): super().__init__(url); self.s.settimeout(300); self.heard = []

    def read(self):
        m = b''; end = False
        while not end:
            a, n = self.f.read(2); n &= 127
            if n > 125: n = int.from_bytes(self.f.read(2 if n == 126 else 8), 'big')
            part = self.f.read(n); end = bool(a & 128); m += part if a & 15 < 8 else b''
        return json.loads(m) if m else {}

    def call(self, method, **params):
        self.n += 1; d = json.dumps({'id': self.n, 'method': method, 'params': params}).encode(); k = os.urandom(4)
        self.s.sendall(bytes([0x81, 254 if len(d) < 65536 else 255]) + (struct.pack('>H', len(d)) if len(d) < 65536 else struct.pack('>Q', len(d))) + k + bytes(b ^ k[i & 3] for i, b in enumerate(d)))
        while True:
            r = self.read()
            if r.get('id') != self.n: self.heard.append(r); continue
            if 'error' in r: raise RuntimeError(f"{method}: {r['error']}")
            return r['result']

    def wait(self, event):
        while True:
            for r in self.heard:
                if r.get('method') == event: self.heard.remove(r); return r['params']
            self.heard.append(self.read())

    def js(self, code):
        r = self.call('Runtime.evaluate', expression=code, returnByValue=True, awaitPromise=True)
        if 'exceptionDetails' in r: raise RuntimeError(code[:120] + ' → ' + json.dumps(r['exceptionDetails'], ensure_ascii=False)[:500])
        return r['result'].get('value')

    def till(self, code, s=30):
        """等它成立。按状态等，不按时间猜：电脑忙的时候会慢"""
        t = time.time()
        while time.time() - t < s:
            if self.js(code): return True
            time.sleep(.05)
        return False

    def open(self, url, query):
        """打开一页，等图和字体都到了"""
        self.js('window.old = 1'); self.call('Page.navigate', url=url + '/host?' + query)
        if not self.till("!window.old && document.readyState === 'complete' && !!frames[0].document.querySelector('.page .mod') && frames[0].document.fonts.status === 'loaded' && [].every.call(frames[0].document.images, i => i.complete)", 90): raise RuntimeError('页面打不开 ' + query)
        self.js(HELP.replace('SIDE', str(SIDE)))

    # ---- 手指
    def touch(self, kind, *l, at=None):
        """l 是每根手指在哪儿，at 是什么时候按的，不写就是现在"""
        self.call('Input.dispatchTouchEvent', type=kind, touchPoints=[{'x': round(p[0]), 'y': round(p[1]), 'id': i} for i, p in enumerate(l)], **({'timestamp': at} if at else {}))

    def ahead(self, p):
        """照这边的钟写的时刻，到了网页那里快多少秒。快上几毫秒，“很快连点两下”就会判错；电脑的钟会慢慢走偏，所以每次现量。p 是随便碰一下也没事的地方"""
        self.js("frames[0].addEventListener('touchstart', e => { felt = e.timeStamp; }, {capture: true, once: true, passive: true}); 1")
        a = time.time(); self.touch('touchStart', p, at=a); self.touch('touchCancel'); l = []
        for _ in range(5): b = time.time(); n = self.js('frames[0].performance.now()'); c = time.time(); l.append((c - b, n / 1000 - (b + c) / 2))
        return self.js('felt') / 1000 - a - min(l)[1]

    def rest(self, ms):
        """按网页自己的钟等：比它早到点的事，这时都已经办了，电脑再慢也一样"""
        self.js(f'new Promise(r => frames[0].setTimeout(r, {ms}))')

    def slide(self, a, b, ms=160, rest=0, hold=0):
        """从 a 划到 b。hold 是先按住多久再动，rest 是到了以后停多久再松手"""
        self.touch('touchStart', a); n = max(4, ms // 16)
        if hold: self.rest(hold)
        for i in range(1, n + 1): self.touch('touchMove', (a[0] + (b[0] - a[0]) * i / n, a[1] + (b[1] - a[1]) * i / n)); time.sleep(ms / n / 1000)
        if rest: self.rest(rest)
        self.touch('touchEnd'); self.rest(30)

    def press(self, p, ms=50):
        """按一下。点一下的手指不等网页，到时候就抬；长按要等网页也觉得够久了"""
        self.touch('touchStart', p); self.rest(ms) if ms > 300 else time.sleep(ms / 1000); self.touch('touchEnd'); self.rest(30)

    def where(self, code, name):
        p = self.js(f'T.still(() => {code})')
        if not p: raise RuntimeError('页面上没有 ' + name)
        return p

    def at(self, sel, n=0, fx=.5, fy=.5): return self.where(f'T.at({json.dumps(sel)}, {n}, {fx}, {fy})', sel)
    def part(self, kind, fx=.5, fy=.5): return self.where(f"T.at(T.one('{kind}'), 0, {fx}, {fy})", kind)
    def tap(self, sel, n=0): self.press(self.at(sel, n))


# ================================================================ 操作
def desk(t, shots):
    """记下哪一条不对。返回 bad check sure did"""
    bad = []

    def check(ok, what, more=''):
        print(('  通过  ' if ok else '  失败  ') + what + ('' if ok or more == '' else f'：{more}'), flush=True)
        if not ok: bad.append(what)
        if shots: (shots / f'{len(list(shots.iterdir())):02}-{"好" if ok else "坏"}.png').write_bytes(base64.b64decode(t.call('Page.captureScreenshot', format='png')['data'])); time.sleep(.15)

    def sure(code, what, more=None): check(t.till(code), what, t.js(more or code))

    def did(k, n=0):
        """网页要外面办的事，k 是哪一种。n：等到至少有几次"""
        if n: t.till(f"did.filter(x => x[0] === '{k}').length >= {n}")
        return t.js(f"did.filter(x => x[0] === '{k}').map(x => x.slice(1))")
    return bad, check, sure, did


def play(t, url, shots):
    bad, check, sure, did = desk(t, shots)

    # 该成立的都等到成立为止；只有“过一会儿也不该变”的才睡固定的时间
    page, clear, quiet = 'T.Panel.page().id', lambda: t.js('did.length = 0; 1'), lambda: t.till("T.seen() === 1 && !T.Panel.page().e.style.transform")
    L, R = (SIDE + 500, 560), (SIDE + 1900, 560); parked = lambda: t.till("T.Auto.read(T.Live.D) === 'park'")

    # 演示数据跟着钟点走，有几秒车是停着的：一直停在第 26 秒，车速、挡位就不看运气
    print('翻页和自己换场景')
    k = t.call('Page.addScriptToEvaluateOnNewDocument', source="if (self !== top) { self.went = []; setInterval(() => { try { const id = Panel.page().id; if (id !== went[went.length - 1]) went.push(id); } catch (e) { /* 还没画出来 */ } }, 20); }")['identifier']
    t.open(url, 'dark=1&demo=park&at=26'); t.call('Page.removeScriptToEvaluateOnNewDocument', identifier=k)
    sure(page + " === 'park'", '停着，自己换到“停车”', page); quiet(); check(t.js('T.w.went.join()') == 'city,park', '先开在第一页，只换了这一次', t.js('T.w.went.join()'))
    t.slide(L, R); sure(page + " === 'charge'", '往右一划，到前一页', page); quiet()
    t.slide(R, (R[0] - 300, 560), 900); quiet(); check(t.js(page) == 'charge', '只划一点又松手，弹回来', t.js(page))
    t.slide(R, L, 500); sure(page + " === 'park'", '慢慢划过去也行', page); quiet()
    t.slide(R, L); quiet(); check(t.js(page) == 'park' and t.js('T.seen()') == 1, '最后一页再往后划，还在这一页', t.js(page))
    for _ in range(4): t.slide(L, R, 110); quiet()
    sure(page + " === 'city' && T.all() === 5", '一路划到头；手上没事的时候，五页都先画好了', '[T.Panel.page().id, T.all()]')
    time.sleep(1.6); check(t.js(page) == 'city', '自己划走以后，它不再换回去', t.js(page))
    t.js("T.Live.demo(true, 'charge')"); sure(page + " === 'charge'", '插上枪，自己换到“充电”', page); quiet()
    t.js("T.Live.demo(true, 'drive')"); sure(page + " === 'city'", '开走，回到上次开着时看的那一页', page); quiet()
    t.js("T.Live.demo(true, 'park')"); parked(); t.rest(1400); t.slide(R, L); quiet(); time.sleep(8.4); check(t.js(page) == 'far', '刚停好车就自己翻页，过后也不把人带走', t.js(page))
    t.js("T.Live.demo(true, 'drive')"); sure(page + " === 'city'", '再开走，还是回到上次开着时看的那一页', page); quiet()

    # “停稳 0.2 秒才开摄像头”拉长到 8 秒：电脑再慢，手指也赶得上在这之前再划
    t.js("T.late = 0; T.timer = T.w.setTimeout; T.w.setTimeout = (f, ms, ...a) => T.timer.call(T.w, f, f.name === 'open' ? (T.late++, 8000) : ms, ...a); did.length = 0; 1")
    for _ in range(3): t.slide(R, L, 110)
    check(t.till(page + " === 'charge'") and quiet() and t.js('T.late') > 0 and not [x for x in did('eyes') if x[0]], '还没停稳就接着划，也翻；一路划过去的不开摄像头', [t.js(page), t.js('T.late'), did('eyes')])
    t.js("T.w.setTimeout = T.timer; T.Panel.show('city', 0, true)"); quiet()

    print('最下面一条')
    sure("T.text('#coolv') === T.Live.D.temps[0].t && T.shown('#cool') && T.on() === '通勤'", '这一页没放水温，最下面看得到', "T.text('#foot .l')"); check(not t.js("T.shown('#mini')") and not t.js("T.shown('#soc')"), '这一页有歌曲、有电量，不再写一遍'); mid = t.js('T.mid()')
    t.tap('#tabs [data-do="to:trail"]'); sure(page + " === 'trail' && T.on() === '越野'", '点页名换页', '[T.Panel.page().id, T.on()]'); quiet(); check(t.js('T.mid()') == mid and t.js("T.shown('#mini') && T.shown('#socv') && !T.shown('#cool')"), '页名还在原来的地方；这一页没有歌曲和电量，有水温', [mid, t.js('T.mid()')])
    t.tap('#mini [data-do="music:next"]'); t.rest(100); a = [x for x in Site.asked if x['act'] == 'music'][-1:]; check(a == [{'act': 'music', 'do': 'next'}], '点下一首', a)
    p = t.at('#tabs [data-do="to:city"]'); t.slide(p, (p[0], p[1] - 300), 90); t.rest(200); check(t.js(page) == 'trail', '滑出这个键再松手，不算', t.js(page))
    t.slide(p, (p[0] + 14, p[1] - 12), 60); sure(page + " === 'city'", '按的时候手指挪开一点，照样换', page); quiet()
    clear(); t.tap('#full'); check(did('full', 1) == [[True]] and t.js("T.at('#full')[1] > T.at('#stage')[3] - 100"), '最右边那个键铺满整个屏，不占卡片的地方', did('full'))

    print('按模块上的东西')
    key = '.m-say [data-do]'; hush = lambda n: (t.tap(key, n), did('stop', 1))  # 再点一下，停了才往下走
    clear(); sure(f"!!T.d.querySelector('{key}')", '喊话键出来了')
    t.tap(key); check(did('say', 1) == [['say:s0']], '点一句，播到车外', did('say'))
    sure("!!T.d.querySelector('.m-say .air')", '正在响的那一句是橙色')
    hush(0); check(len(did('stop')) == 1 and len(did('say')) == 1, '再点一下停', [did('stop'), did('say')])
    clear(); t.press(t.at(key, 1), 750); check(did('say', 1) == [['say:s1']] and not t.js("T.d.querySelector('#toast').className"), '开着车按久了一点，照样播', [did('say'), t.js("T.text('#toast')")]); hush(1)
    p = t.at(key, 1); clear(); t.slide(p, (p[0] + 9, p[1] + 34), 90); check(did('say', 1) == [['say:s1']], '按的时候手指滑开一点，还在这个键上，照样算', did('say')); hush(1)
    clear(); t.slide(p, (p[0], p[1] - 260), 90); t.rest(300); check(not did('say') and not did('open') and t.js(page) == 'city', '滑出这个键再松手，不算', [did('say'), t.js(page)])
    clear(); t.js(f"T.d.querySelectorAll('{key}')[2].click(); 1"); check(did('say', 1) == [['say:s2']], '语音助手、辅助功能点的也算，只算一次', did('say'))
    hush(2); t.rest(300); check(len(did('say')) == 1 and len(did('stop')) == 1, '手指点一下只算一次', [did('say'), did('stop')])
    t.js("words[1] = '您先请'; frames[0].megaChanged(); 1"); sure("T.text('.m-say').includes('您先请')", '常用的几句改了，键跟着变', "T.text('.m-say')")
    p = t.at(key, 1); clear(); t.slide((p[0] + 300, p[1]), (p[0] - 800, p[1])); check(t.till(page + " === 'far'") and quiet() and not did('say'), '手指落在喊话键上划走，只翻页，不喊', [t.js(page), did('say')])
    t.press((SIDE + 1100, 500), 700); check(not t.js('T.ed()') and '停好车' in t.js("T.text('#toast')"), '开着车，长按进不了编辑', t.js("T.text('#toast')"))
    home = lambda: (t.tap('#foot [data-do=home]'), t.till('T.sheet()')); new = lambda: (home(), t.tap('#sheet [data-do=new]'), t.till("T.text('#sheet h2') === '新建'"))
    home(); check( t.js("T.d.querySelector('[data-do=edit]').disabled"), '点“调整”出来“面板”，开着车“编辑”是灰的')
    t.tap('#sheet [data-do="to:city"]'); sure(page + " === 'city' && !T.sheet()", '点小图换页', page); quiet()
    home(); t.js("T.Live.demo(true, 'park')"); parked(); t.tap('#sheet [data-do="to:far"]'); sure(page + " === 'far' && T.Panel.get().state === 'park'", '“面板”开着时挂了 P 再挑一页，过后也不换走', '[T.Panel.page().id, T.Panel.get().state]'); quiet()

    print('长按，拼')
    t.js("T.Live.demo(true, 'park'); T.Live.fix = {gear: 'P', speed: 0}; 1"); t.till('!T.Panel.moving()'); t.js("T.Panel.show('city', 0, true)"); quiet()
    tip = "T.text('.m-nav [data-r=tip]')"; t.js("T.Live.fix = {gear: 'P', speed: 0, navEta: '23:58'}; 1"); sure("!T.shown('.m-nav .maps') && " + tip + ".includes('23:58 到')", '车上自带的高德在导航：写几点到，收起“回家”“去公司”', tip); t.js("T.Live.fix = {gear: 'P', speed: 0, navEta: null}; 1"); sure("T.shown('.m-nav .maps')", '它不导航了，那几个键又出来')
    clear(); t.tap('.m-nav [data-do="map:home"]'); check(did('map', 1) == [['home']] and t.js("!T.shown('.m-nav [data-r=tip]')"), '没在导航，点“回家”', did('map')); t.press(t.part('nav', .15, .5)); check(did('map', 2) == [['home'], ['']], '点导航的别处，打开地图', did('map'))
    t.press(t.part('nav'), 620); sure('T.ed() && !T.Panel.G.mode', '停着长按，进了编辑，松手还在', '[T.ed(), T.Panel.G.mode]')
    sure("T.bad() === ''", '刚进来，位置都对', 'T.bad()'); a = t.part('clock')  # 缩小完、站稳了，再量一格多大
    k = t.js('T.Panel.page().e.getBoundingClientRect().width / T.Panel.page().e.offsetWidth'); cell = t.js('(T.Panel.cell().U + T.Panel.cell().GAP) * T.Panel.rem()') * k; high = t.js('(T.Panel.cell().V + T.Panel.cell().GAP) * T.Panel.rem()') * k
    was = t.js("T.item('clock')"); t.slide(a, (a[0] - 9 * cell, a[1] + 5 * high), 300, 260, 200); t.rest(500)
    check(t.js("T.item('clock')") != was and t.js('T.bad()') == '', '按住时钟拖走，别的让开', t.js("[T.item('clock'), T.bad()]"))
    was = t.js("T.item('nav')"); i = t.js("T.Panel.page().l.findIndex(m => m.k === 'nav')"); knob = lambda: t.where(f"T.at(T.Panel.page().l[{i}].v.querySelector('.knob.r'))", '导航右边的竖条')
    a = knob(); t.slide(a, (a[0] - 2 * cell, a[1]), 260, 120); t.rest(500); now = t.js("T.item('nav')"); check(now[2] == was[2] - 2 and t.js('T.bad()') == '', '拖导航右边的竖条，窄了两格', [was, now, t.js('T.bad()')])
    a = knob(); t.slide(a, (a[0] - 12 * cell, a[1]), 260, 120); t.rest(500); check(t.js('T.small()') == '' and t.js("T.item('nav')")[2] < now[2] and t.js('T.bad()') == '', '再怎么拖，有一块到最小就停', t.js("[T.item('nav'), T.small(), T.bad()]"))
    n = t.js('T.Panel.page().l.length'); t.press(t.where("T.at(T.one('song').querySelector('.del'))", '歌曲上的叉')); t.rest(500); check(t.js('T.Panel.page().l.length') == n - 1 and not t.js("T.one('song')") and t.js('T.bad()') == '', '点叉，歌曲没了，旁边的补上', t.js('T.bad()'))
    t.tap('#edbar [data-do=add]'); sure("T.sheet() && T.d.querySelectorAll('.tray button').length === 26", '“加一块”里有 26 种', "T.d.querySelectorAll('.tray button').length")
    t.tap('[data-do="pick:tyre"]'); sure("!!T.one('tyre') && T.ed() && T.bad() === ''", '加上胎压', "[!!T.one('tyre'), T.ed(), T.bad()]")
    was = t.js("T.item('tyre')"); t.press(t.part('tyre')); check(t.till("T.sheet() && T.text('#sheet h2') === '胎压'"), '点一下这一块，出来它的单子', t.js("T.text('#sheet h2')")); t.tap('#sheet [data-do="pick:speed"]'); sure("!T.one('tyre') && T.bad() === '' && !T.sheet() && T.ed()", '换成车速', '[T.bad(), T.sheet(), T.ed()]'); check(t.js("T.item('speed')") == was, '地方没动', [was, t.js("T.item('speed')")])
    a, b = t.js("T.item('speed')"), t.js("T.item('clock')"); t.press(t.part('speed'), 300); t.till('T.sheet()'); t.tap('#sheet [data-do="pick:clock"]'); sure("T.bad() === '' && !T.sheet()", '页上有的，两块对调', 'T.bad()'); check([t.js("T.item('clock')"), t.js("T.item('speed')")] == [a, b], '真的对调了', [a, b, t.js("T.item('clock')"), t.js("T.item('speed')")])
    was = t.js('JSON.stringify(T.Panel.page().s.items)'); t.tap('#edbar [data-do=way]'); check(t.till('T.sheet()') and t.js("T.d.querySelectorAll('.ways button').length") > 6, '“换个摆法”给出好几种', t.js("T.d.querySelectorAll('.ways button').length")); t.tap('#sheet [data-do="way:2"]')
    sure(f"T.bad() === '' && T.full() === 128 && T.small() === '' && JSON.stringify(T.Panel.page().s.items) !== {json.dumps(was)}", '点一种，整页换过去，铺满', '[T.bad(), T.full(), T.small()]'); t.rest(300)
    t.tap('#edbar [data-do=scene]'); t.tap('[data-do="art:trail"]'); t.till("T.Panel.page().s.art === 'trail' && !!T.d.querySelector('#sheet input')"); t.js("T.d.querySelector('#sheet input').value = '上班'; 1"); t.tap('#sheet [data-do=ok]')
    sure("[T.Panel.page().s.name, T.Panel.page().s.art].join() === '上班,trail' && T.ed() && !T.sheet()", '改名字、换背景', '[T.Panel.page().s.name, T.Panel.page().s.art, T.ed(), T.sheet()]')
    t.tap('#edbar [data-do=done]'); sure("!T.ed() && T.bad() === ''", '点“完成”', '[T.ed(), T.bad()]'); end = time.time() + 30
    while time.time() < end and Site.kept != t.js('T.Panel.get()'): time.sleep(.1)  # 停手以后过一会儿才存
    check(Site.kept == t.js('T.Panel.get()') and Site.kept == t.js(f'T.Grid.clean({json.dumps(Site.kept)})'), '存到了座舱那头，格式过得了检查')
    was = Site.kept; t.js('T.w.localStorage.clear(); 1'); t.open(url, 'dark=0&demo=park&at=26&fix=' + urllib.parse.quote('{"gear":"P","speed":0}')); check(t.till("T.Panel.get().scenes[0].name === '上班'") and t.js('T.Panel.get().scenes[0]') == was['scenes'][0], '重开一次，还是刚才拼的'); quiet()

    print('新建、复制、删除、恢复')
    new(); t.tap('#sheet [data-do=new]'); sure('T.Panel.page().s.items.length === 0 && T.ed() && T.sheet()', '新建一页，直接让挑放什么', '[T.Panel.page().s.items.length, T.ed(), T.sheet()]')
    t.tap('[data-do="pick:cam"]'); t.till("!!T.one('cam') && !T.sheet()"); t.press(t.part('cam')); t.tap('#sheet [data-do="see:rear"]'); sure("T.Panel.page().s.items[0].p.see === 'rear'", '摄像头换成看后面')
    t.tap('#edbar [data-do=scene]'); t.tap('#sheet [data-do=copy]'); sure('T.Panel.get().scenes.length === 7 && T.Panel.page().s.items.length === 1 && T.ed() && !T.sheet()', '复制一页', '[T.Panel.get().scenes.length, T.Panel.page().s.items.length, T.ed(), T.sheet()]')
    t.tap('#edbar [data-do=scene]'); t.tap('#sheet [data-do=del]'); check(t.till("T.d.querySelector('#sheet [data-do=del]').classList.contains('bad')") and t.js('T.Panel.get().scenes.length') == 7, '删除要点两次'); t.rest(400); t.tap('#sheet [data-do=del]'); sure('T.Panel.get().scenes.length === 6 && !T.ed()', '删掉了')
    t.js("T.Panel.show('city', 0, true)"); quiet(); t.js('T.Edit.begin()'); t.tap('#edbar [data-do=scene]'); t.tap('#sheet [data-do=back]'); sure("JSON.stringify(T.Panel.page().s.items) === JSON.stringify(T.Grid.built()[0].items) && T.Panel.page().s.name === '通勤'", '恢复原样')
    gone = "!T.Panel.get().scenes.some(s => s.id === 'far')"; t.js("T.Edit.end(); T.Panel.show('far', 0, true)"); quiet(); t.js('T.Edit.begin()'); t.tap('#edbar [data-do=scene]'); t.tap('#sheet [data-do=del]'); t.rest(400); t.tap('#sheet [data-do=del]'); t.till(gone + ' && !T.ed()'); new()
    sure(gone + " && T.d.querySelectorAll('#sheet .scs button').length === 7", '删掉自带的“长途”，“新建”里找得回来'); t.tap('#sheet [data-do="to:far"]'); sure(page + " === 'far' && T.Panel.page().s.items.length === 5 && !T.ed()", '加回来就是原来那样', '[T.Panel.page().id, T.Panel.page().s.items.length, T.ed(), T.sheet(), T.Panel.get().scenes.map(s => s.id).join()]')
    new(); t.tap('#sheet [data-do="to:music"]'); sure(page + " === 'music' && T.Panel.page().s.items.length === 4 && !T.ed() && T.Panel.get().scenes.length === 7", '按用处现成的一页，挑了就能用', '[T.Panel.page().id, T.ed(), T.Panel.get().scenes.length]'); sure('T.all() === 2', '超过六页，离得远的不备着', 'T.all()')
    t.js("T.Panel.show('city', 0, true)"); quiet(); home(); t.tap('[data-do="style:sand"]'); sure("T.d.body.classList.contains('st-sand') && T.sheet()", '换风格，弹层留着接着挑'); t.js('T.w.goBack()'); check(not t.js('T.sheet()'), '返回键关弹层')

    print('摄像头、按住喊话、停下来')
    t.js("did.length = 0; T.Panel.show('trail', 0, true)"); quiet(); t.till('T.eyes() === 4'); e = did('eyes')
    hole = t.js("(() => { const r = T.one('cam').querySelector('.eye').getBoundingClientRect(); return [r.left, r.top, r.width, r.height].map(Math.round); })()"); first = e[-1][0][0] if e and e[-1][0] else {}
    check([first.get(k) for k in ('slot', 'x', 'y', 'w', 'h')] == ['a'] + hole and len(e[-1][0]) == 4, '停稳了才要画面，四路，位置对得上', [e, hole])
    t.js("T.w.eyeSaid('a', ''); 1"); check('polygon' in t.js("getComputedStyle(T.Panel.page().e.querySelector('.hole')).clipPath"), '有画面的那一格，背景挖空了')
    t.js("'abcd'.split('').forEach(s => T.w.eyeSaid(s, '先在“影像”里打开“环视摄像头”')); did.length = 0; 1"); a = t.js("[].filter.call(T.one('cam').querySelectorAll('.pl span'), e => T.w.getComputedStyle(e).visibility === 'visible' && e.offsetWidth).map(e => e.textContent)"); t.press(t.part('cam'))
    check(a == ['先在“影像”里打开“环视摄像头”'] and did('go', 1) == [['eyes']] and did('full') == [[False]], '四格打不开的原因一样，只说一遍；点一下退出整屏，去“影像”', [a, did('go'), did('full')])
    t.touch('touchStart', R); t.touch('touchMove', (R[0] - 120, 560)); sure('T.eyes() === 0', '一划就先不要画面', 'T.eyes()'); t.touch('touchEnd'); quiet(); sure('T.eyes() === 4', '弹回来再要', 'T.eyes()')
    t.js("T.Panel.page().s.items[1] = {k: 'talk', x: 0, y: 6, w: 8, h: 2, p: {}}; T.Panel.again()"); quiet(); p = t.part('talk'); clear(); t.touch('touchStart', p); check(did('hold', 1) == [[True]], '按下就喊', did('hold'))
    t.touch('touchMove', (p[0] + 500, p[1])); time.sleep(.6); check(t.js(page) == 'trail' and not t.js('T.ed()') and did('hold') == [[True]], '按着挪开一点，还在喊，不翻页', did('hold')); t.touch('touchEnd'); check(did('hold', 2) == [[True], [False]], '松手就停', did('hold'))
    clear(); t.touch('touchStart', p); did('hold', 1); t.js('T.w.panelHold(true); 1'); check(did('hold', 2) == [[True], [False]], '按着的时候这一页被收走，当作松手', did('hold')); t.touch('touchEnd'); t.js('T.w.panelHold(false); 1'); t.rest(200)
    Site.deny = True; t.js("T.Live.fix = {title: '', artist: ''}; T.Panel.show('city', 0, true); did.length = 0; 1"); quiet(); check(t.till("T.text('.m-song .ti') === '看不到歌名'") and not t.js("T.d.querySelector('.m-song .ct').offsetHeight"), '没给读通知的权限：说看不到歌名，切歌的键换成“允许读歌名”', t.js("T.text('.m-song .ti')"))
    t.tap('.m-song .ask'); check(did('perm', 1) == [['song']], '点它去给权限', did('perm'))
    t.js("T.Live.fix = {title: '小城灯火', artist: '陈小雨'}; 1"); check(t.till("T.text('.m-song .ti') === '小城灯火' && T.text('.m-song .ask') === '允许切歌'", 6) and not t.js("T.d.querySelector('.m-song .ct').offsetHeight"), '没给权限，仪表日志里有歌名：照写，切歌的键换成“允许切歌”', t.js("[T.text('.m-song .ti'), T.text('.m-song .ask'), T.d.querySelector('.m-song .ct').offsetHeight]"))
    t.js("T.Panel.show('trail', 0, true); 1"); quiet(); check(t.till("!T.shown('#mini')", 6), '最下面也不放按了没用的键'); Site.deny = False; t.js("T.Live.fix = {gear: 'P', speed: 0}; T.Panel.show('trail', 0, true); 1"); quiet(); t.till('T.eyes() === 4')
    t.js('T.frames = 0; T.was = T.Live.frame; T.Live.frame = function () { T.frames++; return T.was.apply(this, arguments); }; T.w.panelHold(true); 1'); time.sleep(.7); check(t.js('[T.frames, T.eyes()]') == [0, 0], '不看它的时候，一次都不取数，也不占摄像头', t.js('[T.frames, T.eyes()]'))
    t.js('T.w.panelHold(false); 1'); sure('T.frames > 1 && T.eyes() === 4', '回来接着动', '[T.frames, T.eyes()]')
    t.js("T.Live.fix = {gear: 'P', speed: 0, coolant: 118}; 1"); a = t.js('''(async () => { const e = T.one('temp'), out = []; for (let i = 0; i < 900 && out[out.length - 1] !== '过热 118°'; i++) { const s = ['s0', 't0'].map(k => e.querySelector('[data-r=' + k + ']').textContent).join(' '); if (out[out.length - 1] !== s) out.push(s); await new Promise(r => setTimeout(r, 30)); } return out; })()''')
    check(a[-1] == '过热 118°' and '正常 118°' not in a and t.till("T.text('#warn').includes('水温过高') && T.d.querySelector('#warn').classList.contains('bad')"), '水温 118°：写“过热”、变红，最下面也说；稳住之前不写“正常”', [a, t.js("T.text('#warn')")])
    check(t.js("T.text('#e')") == '' and not did('log'), '从头到尾没有脚本出错', [t.js("T.text('#e')"), did('log')])
    print('全部通过' if not bad else f'{len(bad)} 处不对：' + '；'.join(bad)); return not bad


# ================================================================ 不顺的时候
def odd(t, url, shots):
    """每一段都从头打开一次，互不相干。这里的每一条都真的出过错。ONLY=车动,拼 只跑这几段"""
    bad, check, sure, did = desk(t, shots); page, items, sizes = 'T.Panel.page().id', 'JSON.stringify(T.Panel.page().s.items)', "T.Panel.page().l.filter((m, i) => m.c !== T.Panel.page().s.items[i].w || m.r !== T.Panel.page().s.items[i].h).map(m => m.k).join()"
    L, R, pics, P = (SIDE + 500, 560), (SIDE + 1900, 560), Site.pics, '{"gear":"P","speed":0}'; quiet = lambda: t.till("T.seen() === 1 && !T.Panel.page().e.style.transform")
    where = lambda at, demo='park', fix=P: f'dark=1&demo={demo}&at=26&fix={urllib.parse.quote(fix)}' + (f'&scene={at}' if at else '')

    def ready(*a, more=''):
        """打开一页：哪一页、演示什么、哪些数定住，平常是停着的。网址里写了 scene，不存也不读"""
        Site.pics, Site.late, Site.down = pics, 0, False; t.open(url, where(*a or ('city',)) + more); quiet(); t.js('did.length = 0; 1')

    def alive(what):
        """抬手以后，面板还听不听手指的：再划一下，看翻不翻"""
        was = t.js(page); t.slide(R, L); check(t.till(f"{page} !== '{was}'", 6) and quiet(), what, t.js('[T.Panel.G.id, T.Panel.G.mode]'))

    def twice(p):
        """很快连点两下，隔 0.09 秒。页面忙着换画面时第二下轮到得晚，手指还是那时候按的"""
        late = t.ahead((SIDE + 6, 6)) + .003; at = time.time()
        for s, k in ((0, 'touchStart'), (.03, 'touchEnd'), (.12, 'touchStart'), (.15, 'touchEnd')): time.sleep(max(0, at + s - time.time())); t.touch(k, *([p] if k == 'touchStart' else []), at=at + s - late)
        t.rest(400)
    edit = lambda: (t.js('T.Edit.begin(); 1'), t.rest(250)); go = lambda: t.js("T.Live.fix = {gear: 'D10', speed: 30}; 1"); home = lambda: (t.tap('#foot [data-do=home]'), t.till('T.sheet()')); scene = lambda: (t.tap('#edbar [data-do=scene]'), t.till('T.sheet()'))
    knob = lambda k: t.where(f"T.at(T.one('{k}').querySelector('.knob.r'))", '右边的竖条'); high = lambda h: (t.js(f"document.querySelector('iframe').style.height = '{h}px'; 1"), t.rest(200))

    def lost():
        print('按着的东西中途换掉了：在 iframe 里，老内核从此不说手指抬没抬')
        ready('city', 'drive', '{}'); t.js("T.hit = T.d.querySelector('.m-nav .tu .r0'); 1"); t.touch('touchStart', t.at('.m-nav .tu', 0, .5, .75)); t.js('T.Live.fix = {navIcon: 8}; 1'); ok = t.till('!T.hit.isConnected', 5); t.touch('touchEnd'); check(ok, '按着路口的图，图换了一张'); alive('抬手以后还能翻页')
        ready(); t.touch('touchStart', R); t.touch('touchMove', (R[0] - 500, 560)); t.js('T.w.setDark(false); 1'); t.rest(50); t.touch('touchEnd'); t.rest(300); alive('滑到一半换了深浅色，抬手以后还能翻页')
        ready('trail'); t.js("T.Panel.page().s.items[1] = {k: 'talk', x: 0, y: 6, w: 8, h: 2, p: {}}; T.Panel.again(); 1"); quiet(); t.touch('touchStart', t.part('talk')); did('hold', 1); t.js('T.w.setDark(false); 1'); t.rest(100); t.touch('touchEnd'); t.till("did.filter(x => x[0] === 'hold').length > 1", 4); check(did('hold') == [[True], [False]], '按着喊话时换了深浅色，松手照样停', did('hold'))

    def drives():
        print('车忽然动了')
        ready(); edit(); t.tap('#edbar [data-do=add]'); t.till('T.sheet()'); go(); check(t.till("!T.ed() && !T.sheet() && !T.d.querySelector('.veil')", 4), '正在挑加什么：编辑和弹层都收起来', t.js("[T.ed(), T.sheet(), T.d.querySelectorAll('.veil').length]"))
        for k, what in (('edit', '“面板”开着时车动了，点“编辑这一页”进不去'), ('new', '新建也不行')):
            ready(); home(); n = t.js('T.Panel.get().scenes.length'); go(); t.till('T.Panel.moving()'); t.tap(f'#sheet [data-do={k}]'); t.rest(200)
            if t.js("T.text('#sheet h2')") == '新建': t.tap('#sheet [data-do=new]'); t.rest(200)
            check(not t.js('T.ed()') and t.js('T.Panel.get().scenes.length') == n and '停好车' in t.js("T.text('#toast')"), what, t.js("[T.ed(), T.Panel.get().scenes.length, T.text('#toast')]"))
        ready(); edit(); p = knob('nav'); t.touch('touchStart', p); t.touch('touchMove', (p[0] - 200, p[1])); t.touch('touchMove', (p[0] - 400, p[1])); t.rest(100); go(); t.till('!T.ed()'); t.touch('touchEnd'); t.rest(400)
        check(t.js(sizes) == '' and t.js('T.bad()') == '', '正拖着边：停在那里，里面照新的大小画', t.js(sizes)); alive('抬手以后还能翻页')
        t.open(url, 'dark=1&scene=far&car=1'); t.till("T.text('.m-curve [data-r=v]') === '65'", 8); t.js('T.cut = T.w.performance.now(); cut = true; 1'); ok = t.till("T.text('.m-curve [data-r=v]') === '--'", 6); late = t.js('Math.round(T.w.performance.now() - T.cut)'); check(ok and late < 2500 * SLOW, '开着车时数断了：两秒以后车速写 --', late)
        sure("!T.Live.D.live && ['.m-curve [data-r=v]', '.m-temp [data-r=t0]', '.m-temp [data-r=t1]'].every(s => T.text(s) === '--') && T.text('#demo') === '没有收到车上的数据'", '别的也不留着，最下面说没有收到数据', "[T.text('.m-temp'), T.text('#demo')]"); t.press((SIDE + 1100, 300), 700); check(not t.js('T.ed()'), '不当作停好了：长按进不了编辑')
        t.open(url, 'dark=1&scene=far&car=1'); t.till('T.Panel.moving()', 8); t.js('cars.speed = cars.shown = 0; delete cars.gear; 1'); ok = t.till('T.Live.D.gear === null && T.Live.D.spd === 0', 9); t.press((SIDE + 1100, 300), 700); check(ok and not t.js('T.ed()'), '挂着 D 停下来，只有挡位断了：也不当作停好了', t.js('[T.Live.D.gear, T.Live.D.spd]'))
        t.js("cars.gear = 'P'; 1"); t.till('!T.Panel.moving()', 5); t.press((SIDE + 1100, 300), 700); check(t.js('T.ed()'), '看到挂了 P，就能编辑')

    def quick():
        print('很快连点两下：第二下不能点到刚换上来的东西')
        ready(); edit(); was = t.js(items); twice(t.part('nav')); check(t.js(items) == was and t.js('T.sheet()'), '编辑时点一块：单子开着，没有顺手换掉', t.js('[T.sheet(), T.text("#sheet h2")]'))
        ready(); twice(t.at('#foot [data-do=home]')); check(t.js('T.sheet()'), '“调整”：弹层开着，没有马上又关掉')
        ready('far'); home(); twice(t.at('#sheet [data-do="to:city"]')); check(t.js(page) == 'city' and not t.js("did.filter(x => x[0] !== 'eyes').length"), '“面板”里点小图：换过去，没有点到那一页上的东西', t.js("did.filter(x => x[0] !== 'eyes')"))
        ready('far'); edit(); scene(); n = t.js('T.Panel.get().scenes.length'); twice(t.at('#sheet [data-do=del]')); check(t.js('T.Panel.get().scenes.length') == n, '“删除这一页”：只算第一下，还要再点一次')
        ready('far'); edit(); n = t.js('T.Panel.page().l.length'); twice(t.where("T.at(T.one('lyric').querySelector('.del'))", '叉')); check(t.js('T.Panel.page().l.length') == n - 1 and not t.js('T.sheet()'), '叉：只去掉一块', t.js("[T.Panel.page().l.length, T.text('#sheet h2')]"))
        ready('trail'); n = len(Site.asked); twice(t.at('#mini [data-do="music:next"]')); check([x['do'] for x in Site.asked[n:] if x['act'] == 'music'] == ['next', 'next'], '画面没换的照样算两下：连着跳两首', Site.asked[n:])

    def build():
        print('拼的时候')
        ready(); edit(); p, q = knob('nav'), t.part('nav', .3, .5); t.touch('touchStart', p); t.touch('touchMove', (p[0] - 200, p[1])); t.touch('touchMove', (p[0] - 400, p[1])); t.touch('touchEnd'); time.sleep(.05); t.touch('touchStart', q); t.rest(420); t.touch('touchMove', (q[0] + 200, q[1] + 60)); t.rest(150); t.touch('touchEnd'); t.rest(500)
        check(t.js('T.bad()') == '' and t.js(sizes) == '' and t.js("T.text('#e')") == '' and not t.js('T.Panel.G.mode'), '刚改完大小马上又拖它，不出错', t.js("[T.bad(), T.text('#e').slice(0, 90)]"))
        ready('far'); edit(); p = t.part('road'); t.touch('touchStart', p); t.rest(200); t.touch('touchMove', (p[0], p[1] + 380)); t.rest(260); t.touch('touchEnd'); t.rest(500); k = t.js("(T.Panel.page().l.filter(m => m.e.classList.contains('glide'))[0] || T.Panel.page().l[0]).k"); t.touch('touchStart', t.part(k)); t.rest(260); check(t.js(f"T.Panel.G.mode === 'lift' && !T.one('{k}').classList.contains('glide')"), '让开过的那一块再拖它，紧跟着手指', k); t.touch('touchEnd')
        ready(); edit(); t.js("T.w.setTimeout = (f => (g, ms, ...a) => f(g, ms || 400, ...a))(T.w.setTimeout.bind(T.w)); 1"); p, q = t.where("T.at(T.one('clock').querySelector('.del'))", '叉'), knob('nav'); t.touch('touchStart', p); t.touch('touchEnd'); t.touch('touchStart', q); t.till("!T.one('clock')", 5); t.touch('touchMove', (q[0] - 200, q[1])); t.touch('touchMove', (q[0] - 400, q[1])); t.touch('touchEnd'); t.rest(700)
        check(t.js('T.bad()') == '' and t.js('T.Panel.page().s.items.length') == 4, '点了叉，页面正忙、还没去掉，又按住别的边来拖：去掉的那块不会又回来', t.js('[T.bad(), T.Panel.page().s.items.length]'))
        ready(); edit(); scene(); t.tap('#sheet input'); high(520); check(t.js('T.ed()'), '打字时键盘出来，窗口变矮：还在编辑'); t.js("T.d.querySelector('#sheet input').value = '上班'; T.d.querySelector('#sheet [data-do=ok]').click(); 1"); t.rest(100); high(H); t.rest(900)
        now = t.js('[T.ed(), T.bad(), T.Panel.page().s.name, T.sheet()]'); check(now == [True, '', '上班', False], '点好了、键盘收走：名字改了，接着编辑', now); ready(); high(900); sure('Math.abs(T.Panel.cell().V - (9 - .3 - .94 - 7 * .2) / 8) < .01', '不打字时窗口变矮，照新的大小排', 'T.Panel.cell().V'); high(H)

    def back():
        print('换走再回来')
        ready(); t.touch('touchStart', t.part('clock')); t.rest(150); t.js('T.w.panelHold(true); 1'); t.rest(600); check(not t.js('T.ed()'), '手指按着时换走了：藏起来以后不会自己进编辑'); t.touch('touchEnd'); t.js('T.w.panelHold(false); 1'); alive('回来照样能翻页')
        ready(); t.js('T.was = T.Panel.page().e; T.w.panelHold(true); 1'); high(900); high(H); t.js('T.w.panelHold(false); 1'); t.rest(200); check(t.js('T.was === T.Panel.page().e'), '没人看时窗口变小又变回来：不用重画')
        ready(more='&noamap'); gone = t.till("!T.shown('.m-nav .maps') && /装.*高德地图车机版/.test(T.text('.m-nav [data-r=tip]'))", 5); t.js('lots.push(amap); T.w.panelHold(true); (d => { T.w.Date.now = () => d() + 61000; })(T.w.Date.now.bind(T.w.Date)); T.w.panelHold(false); 1'); check(gone and t.till("T.shown('.m-nav .maps')", 5), '没装高德就写要装哪个；装了再回来，“回家”“去公司”出来了')
        ready(); Site.pics = []; t.open(url, where('park')); t.till("T.shown('.m-photo .nop')"); t.js('T.w.panelHold(true); 1'); Site.pics = pics; t.js('T.w.panelHold(false); 1'); check(t.till("!T.shown('.m-photo .nop') && !!T.d.querySelector('.m-photo .ph img')", 5), '去“设置”加了照片再回来：看得到')

    def early():
        print('座舱还没起来')
        ready(); Site.down = True; t.open(url, where('park')); t.rest(600); Site.down = False; check(t.till("!T.shown('.m-photo .nop') && !!T.d.querySelector('.m-photo .ph img')", 9 * SLOW), '照片的清单一开始要不到，起来以后再要')
        Site.kept = None; ready(''); t.js("T.Panel.get().auto = false; T.Panel.show('far', 0, true); 1"); t.till("!!T.w.localStorage.getItem('panel.set')"); t.rest(200); Site.late = 2.5; t.open(url, where('')); t.js("T.Panel.to('trail'); T.Panel.get().style = 'sand'; T.Panel.again(); T.Panel.save(); 1"); t.rest(3200); now = t.js(f'[{page}, T.Panel.get().style]'); check(now == ['trail', 'sand'], '读设置的回话来得晚：不把人拽回去，刚挑的风格也在', now)
        Site.late, Site.down = 0, True; n = len(Site.asked); t.js("T.Panel.get().scenes[0].name = '上班'; T.Panel.save(); 1"); end = time.time() + 20
        while time.time() < end and not [x for x in Site.asked[n:] if x['act'] == 'panel']: time.sleep(.05)
        t.rest(200); Site.down = False; t.open(url, where('')); t.rest(1500); now = [t.js('T.Panel.get().scenes[0].name'), Site.kept['scenes'][0]['name']]; check(now == ['上班'] * 2, '座舱没在时改的：下次打开还在，补存过去', now)

    def rest():
        print('别的')
        ready(); t.js("T.was = T.Live.frame; T.n = 0; T.Live.frame = () => { T.Live.frame = function () { T.n++; return T.was.apply(this, arguments); }; throw new Error('试一试'); }; 1"); check(t.till('T.n > 3', 5), '取数时出了一次错，后面接着走')
        ready(); a, b = t.at('#tabs [data-do="to:trail"]'), t.at('#foot', 0, .75, .5); t.touch('touchStart', a); t.touch('touchMove', a, b); time.sleep(.05); t.touch('touchMove', a); time.sleep(.05); t.touch('touchEnd'); check(t.till(page + " === 'trail'", 5), '按着页名时，另一根手指也碰了一下：照样换')
    only = os.environ.get('ONLY')
    for name, f in (('手指', lost), ('车动', drives), ('连点', quick), ('拼', build), ('回来', back), ('没起来', early), ('别的', rest)):
        if only and name not in only.split(','): continue
        at = time.time()
        try: f(); e = t.js("T.text('#e')"); check(not e, f'没有脚本出错（{time.time() - at:.0f} 秒）', e)
        except RuntimeError as e: check(False, name + '：做到一半做不下去了', str(e)[:200])
    print('全部通过' if not bad else f'{len(bad)} 处不对：' + '；'.join(bad)); return not bad


# ================================================================ 字放不放得下
SIZES = ((2880, 948, 0, '整屏，留着状态栏'), (2736, 980, 0, '整屏'), (2496, 980, 100, '左边有鸣野的侧栏'), (2880, 1080, 0, '无边整屏'))
LONG = {'soc': 100, 'fuel': 100, 'ev': 105, 'dte': 912, 'odo': 123456, 'tripKm': 1234.5, 'tripMin': 754, 'tripFuel': 12.5, 'fuelAvg': 11.8, 'speedAvg': 103, 'coolant': 118, 'gearOil': 127, 'navDist': 12800, 'navRoad': '某某高速公路辅路', 'navLeft': 1234000, 'navTime': 45000,
        'outTemp': -14, 'gear': 'D10', 'altitude': 4846, 'limit': 120, 'wFL': 1, 'wFR': 1, 'dFL': 1, 'dRR': 1, 'lock': 0, 'tt0': 118, 'tt1': 118, 'title': 'Yesterday Once More (Symphony Version)', 'artist': 'Young guys playing together'}
WHY = ['第一次打开环视，要先知道车停着。到“设置”页连上实车数据，挂 P 挡再打开', '先在打开的页面里允许“显示在其他应用上层”，再回来打开', '解码器卡住了，等它缓过来', '画面停了']
LOOK = '''(async () => { const c = Panel.get(), out = [], why = WHY, wait = ms => new Promise(r => setTimeout(r, ms)), D = Live.D, base = Live.fix; c.auto = false; let n = 0, last;
  /* 自带的五页以外，再拼三页：窄的充电、宽的充电曲线、一整屏照片 */
  for (const [id, l] of [['窄充电', ['charge 0 0 7 8', 'charge 7 0 5 8', 'charge 12 0 4 4', 'fill 12 4 4 4']], ['宽曲线', ['fill 0 0 16 4', 'fill 0 4 9 4', 'used 9 4 7 4']], ['照片', ['photo 0 0 16 8']]]) c.scenes.push({id, name: id, art: 'city', when: '', items: l.map(q => q.split(' ')).map(q => ({k: q[0], x: +q[1], y: +q[2], w: +q[3], h: +q[4], p: {}}))});
  /* 随车充：功率小，一充十几个小时 */
  if (HOURS) for (const [o, k, v] of [[D.us, 'sum', '18.64'], [D.us, 'time', '10小时34分'], [D.chg, 'left', '12小时34分'], [D.chg, 'kw', '1.6']]) Object.defineProperty(o, k, {get: () => v, set() {}});
  for (const s of Grid.STYLES) { c.style = s; Panel.again(); await wait(60); } await document.fonts.ready;
  for (const [id, demo] of [['city', 'drive'], ['far', 'drive'], ['trail', 'trail'], ['charge', 'charge'], ['窄充电', 'charge'], ['宽曲线', 'charge'], ['park', 'park'], ['照片', 'park']]) {
    if (demo !== last) { Live.fix = HOURS && demo === 'charge' ? Object.assign({}, base, {gear: 'P', soc: 88}) : base; Live.demo(true, demo); }
    Panel.show(id, 0, true); await wait(demo === last ? 60 : 450); last = demo; for (let i = 0; i < 600 && demo === 'charge' && !D.chg.on; i++) await wait(50); if (demo === 'charge' && !D.chg.on) out.push(id + ' 没在充电，等于没查');
    for (const s of Grid.STYLES) { c.style = s; Panel.again(); Panel.draw(); await wait(30); n++;
      if (id === '照片') { const e = document.querySelector('.corner b'); for (let i = 0; i < 600 && !e.textContent; i++) { await wait(50); Panel.draw(); } if (!e.textContent) out.push(s + ' 整屏照片上没有时间'); }
      for (const m of Panel.page().l) { if (m.i.said) m.i.eyes.forEach((e, i) => m.i.said(i, why[i % why.length])); for (const x of fit(m)) out.push([s, id, m.k, x].join(' ')); } } }
  return [n, out, document.getElementById('e').textContent]; })()'''


# 每一种模块，能拉成的每一种大小，都要放得下。平时抽着看：三份数据、四套风格轮着来，一份看八分之一；FULL=1 时全看，要半小时。ONLY=nav,song 只看这几种
EACH = '''(async () => { const c = Panel.get(), out = {}, why = WHY, only = ONLY, wait = ms => new Promise(r => setTimeout(r, ms)), D = Live.D, all = Object.keys(Grid.KINDS); c.auto = false; let n = 0, turn = 0;
  const when = {drive: all, park: ['nav', 'road', 'energy', 'trip', 'charge', 'fill', 'used', 'curve', 'mode', 'clock'], charge: ['charge', 'fill', 'used', 'energy', 'trip'], trail: ['cam', 'tilt', 'head', 'mode', 'body', 'tyre']};
  for (const s of Grid.STYLES) { c.style = s; Panel.again(); await wait(60); } await document.fonts.ready;
  const base = Live.fix; for (const demo in when) { Live.fix = HOURS && demo === 'charge' ? Object.assign({}, base, {gear: 'P', soc: 88}) : base; Live.demo(true, demo); await wait(450); for (let i = 0; i < 600 && demo === 'charge' && !D.chg.on; i++) await wait(50);
    Grid.STYLES.forEach((st, si) => { c.style = st; Panel.again(); const up = Panel.page().up; up.innerHTML = ''; turn = si * 2 + TURN;
      for (const k of when[demo]) if (!only || only.indexOf(k) >= 0) for (let w = Grid.KINDS[k][2][0]; w <= 16; w++) for (let h = Grid.KINDS[k][2][1]; h <= 8; h++) { if (!FULL && turn++ % 8) continue;
        const m = Panel.make({k, x: 0, y: 0, w, h, p: {}}, up); n++; if (m.i.f) m.i.f(D); if (m.i.s) m.i.s(D); if (m.i.said) m.i.eyes.forEach((e, i) => m.i.said(i, why[i % why.length]));
        for (const x of fit(m)) { const q = [k, w + '×' + h, x, demo].join(' '); (out[q] = out[q] || {})[st] = 1; } if (m.i.off) m.i.off(); m.e.remove(); } }); }
  Panel.again(); return [n, Object.keys(out).map(q => q + ' ' + Object.keys(out[q]).join()), document.getElementById('e').textContent]; })()'''


def fit(t, url):
    bad, full, only = 0, bool(os.environ.get('FULL')), os.environ.get('ONLY')
    for w, h, rem, where in SIZES:
        t.call('Emulation.setDeviceMetricsOverride', width=w, height=h, deviceScaleFactor=1, mobile=False)
        for what, fix, why in (('平常，停着时车上自带的高德在导航', {'navEta': '23:58'}, ['']), ('数很大、名字和说明很长', LONG, WHY), ('没给权限、没在放歌', {'title': '', 'artist': ''}, ['先在“影像”里打开“环视摄像头”'])):
            Site.deny = not fix.get('title', 1); t.js('window.old = 1'); t.call('Page.navigate', url=f'{url}/web/panel.html?demo=drive&at=26&dark=1&style=paper&fix={urllib.parse.quote(json.dumps(fix))}' + (f'&rem={rem}' if rem else ''))
            if not t.till("!window.old && document.readyState === 'complete' && typeof Panel === 'object' && !!Panel.page()", 90): raise RuntimeError('页面打不开')
            for look, name in [x for x in ((LOOK, ''), (EACH, '，每种模块的每种大小')) if x[0] is LOOK and not only or x[0] is EACH and (full or rem)]:
                at = time.time(); t.js(FIT); n, l, e = t.js(look.replace('WHY', json.dumps(why)).replace('HOURS', 'true' if 'soc' in fix else 'false').replace('TURN', str(len(fix) % 4)).replace('FULL', 'true' if full else 'false').replace('ONLY', json.dumps(only.split(',') if only else None))); bad += len(l) + bool(e)
                print(('  通过  ' if not l and not e else '  失败  ') + f'{w}×{h}（{where}），{what}{name}：{n} 个，{time.time() - at:.0f} 秒' + ''.join('\n          ' + x for x in l[:int(os.environ.get("SHOW") or 20)]) + e, flush=True)
    print('字都放得下' if not bad else f'{bad} 处放不下'); return not bad


# ================================================================ 费不费
def traced(t, s):
    """看 s 秒：画了几帧，重新上色了几块（一块 256×256）"""
    t.call('Tracing.start', categories='-*,disabled-by-default-devtools.timeline,disabled-by-default-devtools.timeline.frame,devtools.timeline', transferMode='ReturnAsStream'); time.sleep(s); t.call('Tracing.end'); h, raw = t.wait('Tracing.tracingComplete')['stream'], ''
    while True:
        r = t.call('IO.read', handle=h); raw += base64.b64decode(r['data']).decode() if r.get('base64Encoded') else r['data']
        if r.get('eof'): break
    t.call('IO.close', handle=h); l = json.loads(raw)['traceEvents']; return sum(e['name'] == 'DrawFrame' for e in l) / s, sum(e['name'] == 'RasterTask' and 'tileData' in e.get('args', {}) for e in l) / s


def layers(t):
    """合成出来的图层，按面积算一共多少 MB，最多就占这么多：纯色的其实不占"""
    t.call('LayerTree.enable'); l = t.wait('LayerTree.layerTreeDidChange').get('layers', []); t.call('LayerTree.disable'); t.heard = []; return sum(x['width'] * x['height'] for x in l if x.get('drawsContent')) * 4 / 1048576, len(l)


def perf(t, url, seconds):
    def now(): return {x['name']: x['value'] for x in t.call('Performance.getMetrics')['metrics']}

    def settle():
        for _ in range(2): t.call('HeapProfiler.collectGarbage'); time.sleep(.15)
        return now()
    t.call('Performance.enable'); t.call('HeapProfiler.enable'); ids = list(NAMES); each = seconds / len(ids); kind = {'trail': 'trail', 'charge': 'charge', 'park': 'park'}
    # 每一页放它自己那种演示数据，都从第 10 秒开始：正在加速，变得最快
    show = lambda i: (t.js(f"T.Live.demo(true, '{kind.get(i, 'drive')}'); T.Live.from = Date.now() / 1000 - 8.2; T.Panel.show('{i}', 0, true)"), time.sleep(1.8))
    t.open(url, 'dark=1&demo=drive'); t.js("T.Panel.get().auto = false; 1")
    for i in ids: show(i)  # 每页先看一遍，图和字都进来了再开始记
    show('city'); a = settle(); rows = []; t0 = time.time()
    for i in ids:
        show(i); m = now(); time.sleep(each - 1.8); n = now(); s = n['Timestamp'] - m['Timestamp']
        rows.append([i, *((n[k] - m[k]) * 1000 / s for k in ('ScriptDuration', 'LayoutDuration', 'RecalcStyleDuration')), (n['LayoutCount'] - m['LayoutCount']) / s])
    show('city'); took = time.time() - t0; b = settle()
    print(f'放演示数据 {took:.0f} 秒，每页 {each:.0f} 秒。毫秒都是每秒里用掉的\n场景    脚本  排版  算样式  排版几次  画几帧  上色几块  图层')
    for r in rows:
        show(r[0]); f, k = traced(t, 3); mb, n = layers(t); print(f'{NAMES[r[0]]}  {r[1]:5.1f} {r[2]:5.1f} {r[3]:6.1f} {r[4]:8.1f} {f:8.1f} {k:8.1f}   {n} 层 {mb:.0f} MB')
    show('city'); t.js('T.Live.at = 26; 1'); time.sleep(3); m = now(); f, k = traced(t, 5); n = now(); s = n['Timestamp'] - m['Timestamp']
    print(f"数都不变时：每秒画 {f:.1f} 帧、上色 {k:.1f} 块，脚本每秒 {(n['ScriptDuration'] - m['ScriptDuration']) * 1000 / s:.1f} 毫秒")
    t.js('T.w.panelHold(true); 1'); time.sleep(.5); m = now(); f, k = traced(t, 3); n = now(); print(f"不看它时：每秒画 {f:.1f} 帧，脚本一共 {(n['ScriptDuration'] - m['ScriptDuration']) * 1000:.1f} 毫秒"); t.js('T.w.panelHold(false); T.Live.at = null; 1')
    # 来回翻、来回换风格，东西不许越来越多
    for _ in range(3):
        for i in ids: t.js(f"T.Panel.show('{i}', 1, true)"); time.sleep(.45)
    for s in ('draft', 'sand', 'paper', 'stone') * 2: t.js(f"T.Panel.get().style = '{s}'; T.Panel.again()"); time.sleep(.3)
    t.js("T.Live.fix = {gear: 'P', speed: 0}; 1"); t.till('!T.Panel.moving()')  # 开着车进不了编辑
    for _ in range(6): t.js('T.Edit.begin(); T.Edit.end()')
    t.js('T.Live.fix = null; 1')
    show('city'); c = settle()
    for what, x in (('开头', a), (f'{took:.0f} 秒后', b), ('再翻 15 次页、换 8 次风格、进出编辑 6 次', c)): print(f"{what}：节点 {x['Nodes']:.0f}，监听 {x['JSEventListeners']:.0f}，脚本内存 {x['JSHeapUsedSize'] / 1048576:.1f} MB")
    e = t.js("T.text('#e')"); ok = not e and b['Nodes'] - a['Nodes'] < 200 and c['Nodes'] - a['Nodes'] < 200 and c['JSEventListeners'] - a['JSEventListeners'] < 20 and c['JSHeapUsedSize'] - a['JSHeapUsedSize'] < 3 * 1048576
    print('没有越开越多' if ok else '有东西越开越多，或者脚本出错：' + e); return ok


def main():
    a = sys.argv[1:]; shots = None
    if '--shot' in a: i = a.index('--shot'); shots = Path(a[i + 1]); del a[i:i + 2]; shots.mkdir(parents=True, exist_ok=True)
    chrome = os.environ.get('CHROME')
    if not a or a[0] not in ('play', 'odd', 'fit', 'perf') or not chrome: sys.exit(__doc__)

    def free():
        for p in range(2820, 2890):
            with socket.socket() as s:
                try: s.bind(('127.0.0.1', p)); return p
                except OSError: pass
        sys.exit('2820～2889 的端口都占着')
    def launch():
        """开浏览器，连上它的页。机器忙的时候可能起不来：等一分钟，不行就关了重开"""
        for n in range(3):
            port, home = free(), tempfile.mkdtemp(prefix='panel'); end = time.time() + 60
            pr = subprocess.Popen([chrome, '--headless', f'--remote-debugging-port={port}', f'--user-data-dir={home}', '--no-first-run', '--mute-audio', '--disable-gpu', f'--window-size={W},{H}', '--hide-scrollbars', 'about:blank'], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            while time.time() < end and pr.poll() is None:
                try:
                    t = Page([x for x in json.load(urllib.request.urlopen(f'http://127.0.0.1:{port}/json', timeout=5)) if x['type'] == 'page'][0]['webSocketDebuggerUrl']); t.call('Page.enable'); return pr, home, t
                except (OSError, IndexError, ValueError, RuntimeError): time.sleep(.2)
            shut(pr, home); print(f'浏览器没起来（第 {n + 1} 次）', flush=True)
        sys.exit('浏览器开了三次都没起来')

    def shut(pr, home): pr.kill(); pr.wait(); time.sleep(.3); shutil.rmtree(home, ignore_errors=True)
    srv = Server(('127.0.0.1', free()), Site); threading.Thread(target=srv.serve_forever, daemon=True).start(); pr, home, t = launch()
    try:
        t.call('Emulation.setDeviceMetricsOverride', width=W, height=H, deviceScaleFactor=1, mobile=False); t.call('Emulation.setTouchEmulationEnabled', enabled=True, maxTouchPoints=5)
        if SLOW > 1: t.call('Emulation.setCPUThrottlingRate', rate=SLOW)
        url = f'http://127.0.0.1:{srv.server_address[1]}'; ok = play(t, url, shots) if a[0] == 'play' else odd(t, url, shots) if a[0] == 'odd' else fit(t, url) if a[0] == 'fit' else perf(t, url, float(a[1]) if len(a) > 1 else 60)
    finally:
        shut(pr, home); srv.shutdown()
    sys.exit(0 if ok else 1)


if __name__ == '__main__':
    if hasattr(sys.stdout, 'reconfigure'): sys.stdout.reconfigure(encoding='utf-8')
    main()
