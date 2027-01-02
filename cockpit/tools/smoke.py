#!/usr/bin/env python3
"""在车机模拟器里把座舱一样一样走一遍。空调、播放器、高德是 test/props 里的假应用，车上的日志、总线、摄像头从电脑上假的 QNX 来，和实车走同一条路。
开关仪表盘、进程坏了自己回来、换新版这些，tools/smoke-cockpit.js 已经看过，这里没有。

  python cockpit/tools/smoke.py 车机.apk              全部，除了 soak
  python cockpit/tools/smoke.py 车机.apk heat ring    只看这几样：heat media motion charge music navi can feeder why ring cams ball howl
                                                      capture gone crash pages phone boot
  python cockpit/tools/smoke.py 车机.apk soak         投着两块屏放 30 分钟，一分钟记一次内存、线程、打开的文件、处理器，看有没有漏
  python cockpit/tools/smoke.py - heat                不重装，用模拟器里已经有的，数据清空重来

先备好：
  python cockpit/tools/build.py sim
  python cockpit/tools/build.py prop hvac stage
  python cockpit/tools/emu.py start --mem 2048
  能调试的车机包：清单的 <application 后面加上 android:debuggable="true" 再打。不能调试的看不到仪表那一页，也读不到座舱的日志
模拟器里原来装着的鸣野会被卸掉。截图和日志在 cockpit/out/smoke/ 里，不进仓库。
"""
import base64
import html
import io
import json
import os
import re
import socket
import struct
import subprocess
import sys
import threading
import time
import traceback
import urllib.request
import zipfile
from pathlib import Path

import build
import emu

ROOT = build.ROOT
OUT = ROOT / 'out/smoke'
ADB, SERIAL, ENV = str(emu.ADB), emu.SERIAL, dict(emu.ENV, MSYS_NO_PATHCONV='1')
CAR, HVAC, PROPS = 'com.car.talk', 'com.gwm.app.hvac', 'com.cockpitlab.props'
# 打转向弹的小窗：仪表上的、中控上的（悬浮窗也是这一种）
DASH, SIDE = '鸣野 转向', '鸣野 小窗'
OPEN = urllib.request.build_opener(urllib.request.ProxyHandler({}))
began, bad, ME, FROM = time.time(), [], '10', 0


class Refused(Exception):
    """座舱说不行，话就是原因"""


class Lost(Exception):
    """那个进程不在，或者它的网页接不上"""


def say(ok, what, more=''):
    """记一项结果。more 是没过时要看的"""
    print(f'{time.time() - began:6.0f}  {"通过" if ok else "失败"}  {what}' + (f'　{str(more)[:1500]}' if more and not ok else ''), flush=True)
    if not ok:
        bad.append(what)
    return ok


def note(s):
    print(f'{time.time() - began:6.0f}        {s}', flush=True)


def wait(f, limit=12, gap=.4):
    """等到 f 有结果，返回最后一次的"""
    end = time.time() + limit
    while True:
        try:
            r = f()
        except Lost:
            r = None
        if r or time.time() > end:
            return r
        time.sleep(gap)


# ---------------------------------------------------------------- 模拟器


def adb(*a, raw=False, timeout=60):
    p = subprocess.run([ADB, '-s', SERIAL, *map(str, a)], capture_output=True, stdin=subprocess.DEVNULL, env=ENV, timeout=timeout)
    return p.stdout if raw else (p.stdout + p.stderr).decode('utf-8', 'replace').replace('\r\n', '\n').strip()


def sh(cmd, timeout=60):
    return adb('shell', cmd, timeout=timeout)


PORT = {}


def taken(p, kind=socket.SOCK_STREAM):
    with socket.socket(type=kind) as s:
        try:
            s.bind(('127.0.0.1', p))
        except OSError:
            return True
    return False


def ports():
    """挑五个端口：2300 到 2399 里用得了的。Windows 会自己占掉整段整段的，每次开机都不一样。上次留下的转发先收掉"""
    for p in re.findall(rf'{SERIAL} tcp:(23\d\d) ', adb('forward', '--list')):
        adb('forward', '--remove', f'tcp:{p}')
    free = [p for p in range(2300, 2400) if not taken(p)]
    if len(free) < 5:
        raise SystemExit('2300 到 2399 里没有五个能用的端口')
    PORT.update(zip(('', ':cluster', ':hud', 'phone'), free))
    emu.SCREENS = free[4]


def own(cmd, timeout=60):
    """用应用自己的身份，在它自己的文件夹里办"""
    return sh(f"run-as {CAR} --user {ME} sh -c '{cmd}'", timeout)


def alive():
    """在跑的几个进程：{'' 鸣野自己、':cockpit'、':cluster'、':hud': 进程号}"""
    return {n[len(CAR):]: p for p, n in re.findall(rf'(\d+) ({CAR}\S*)', sh('ps -A -o PID,NAME')) if re.match('$|:', n[len(CAR):])}


def front():
    return sh('dumpsys activity activities | grep mResumedActivity')


def leave():
    """换别的应用到前面。不按主页键：这个镜像的桌面第二次打开就崩，又退回我们这里"""
    sh('am start -a android.settings.SETTINGS')
    return wait(lambda: CAR not in front(), 8)


def windows(only='鸣野 (?:转向|小窗)', on=None):
    """屏上现在有本应用的哪些窗口：[(标题, 左, 上, 右, 下)]。on 是只看哪一块屏"""
    out = []
    for b in sh('dumpsys window windows').split('Window #')[1:]:
        t, f = re.match(rf'\d+ Window\{{\w+ u\d+ ({only})\}}', b), re.search(r'mFrame=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]', b)
        # 刚加上、还没摆好的，和藏起来的，都不算
        if t and f and f[3] != f[1] and 'mHasSurface=true' in b and 'isVisible=false' not in b and (on is None or f'mDisplayId={on} ' in b):
            out.append((t[1], *map(int, f.groups())))
    return out


def tap(x, y):
    sh(f'input tap {round(x)} {round(y)}')


def nodes():
    """前面那个窗口里有字的地方：[(字, 中心 x, 中心 y)]"""
    x = sh('rm -f /data/local/tmp/ui.xml; uiautomator dump /data/local/tmp/ui.xml >/dev/null 2>&1; cat /data/local/tmp/ui.xml 2>/dev/null')
    out = []
    for n in re.findall(r'<node [^>]*>', x):
        a = {k: html.unescape(v).strip() for k, v in re.findall(r'(\S+?)="([^"]*)"', n)}
        b = list(map(int, re.findall(r'-?\d+', a.get('bounds', ''))))
        if len(b) == 4 and a.get('text'):
            out.append((a['text'], (b[0] + b[2]) // 2, (b[1] + b[3]) // 2))
    return out


def ask(line):
    """问模拟器里造副屏的那个小程序"""
    return emu.ask(line, 20)


def look(name, screen='cluster'):
    (OUT / f'{name}.png').write_bytes(adb('exec-out', 'screencap', '-p', raw=True) if screen == 'center' else ask('shot ' + screen))


def pixels(screen, box=None):
    """一块屏上取一格一格的点：[(r, g, b, a)]。box 是左上右下"""
    if screen == 'center':
        d = adb('exec-out', 'screencap', raw=True)
        w, h = struct.unpack('<II', d[:8])
        d = d[len(d) - w * h * 4:]
    else:
        w, h, d = 1920, 720, ask('raw ' + screen)
    l, t, r, b = map(round, box or (0, 0, w, h))
    return [tuple(d[(y * w + x) * 4:(y * w + x) * 4 + 4]) for y in range(t + 6, b - 6, max(1, (b - t) // 24)) for x in range(l + 6, r - 6, max(1, (r - l) // 40))]


def rich(p):
    """有画面：颜色够杂。纯黑、纯色的一块不算"""
    return len({(r >> 3, g >> 3, b >> 3) for r, g, b, a in p}) > 12


def apart(a, b, much=6):
    """两次取的点里，有几成不一样"""
    return sum(any(abs(x - y) > much for x, y in zip(p[:3], r[:3])) for p, r in zip(a, b)) / len(a)


def moves(box=(640, 160, 1280, 520)):
    """仪表的这一块，半秒里有几成的点变了。画面不杂的算没有"""
    a = pixels('cluster', box)
    time.sleep(.5)
    return apart(a, pixels('cluster', box)) if rich(a) else 0


# ---------------------------------------------------------------- 应用里的网页


class Page:
    """应用里开着的一个网页，在里面跑一句脚本，走网页自带的调试口。who 是哪个进程的。它换了进程，下一句自己接上新的"""
    def __init__(self, who):
        self.who, self.s, self.n = who, None, 0

    def link(self):
        pid, port = alive().get(self.who), PORT[self.who]
        if not pid:
            raise OSError('进程不在')
        adb('forward', f'tcp:{port}', f'localabstract:webview_devtools_remote_{pid}')
        l = [p for p in json.loads(OPEN.open(f'http://127.0.0.1:{port}/json', timeout=10).read()) if p['type'] == 'page' and ('/out.html' if self.who else 'appassets') in p['url']]
        if not l:
            raise OSError('网页还没有开')
        self.s = socket.create_connection(('127.0.0.1', port), 60)
        self.s.sendall((f'GET /{l[0]["webSocketDebuggerUrl"].split("/", 3)[3]} HTTP/1.1\r\nHost: 127.0.0.1:{port}\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n'
                        f'Sec-WebSocket-Key: {base64.b64encode(os.urandom(16)).decode()}\r\nSec-WebSocket-Version: 13\r\n\r\n').encode())
        self.f = self.s.makefile('rb')
        while self.f.readline().strip():
            pass

    def run(self, js):
        """返回它的值，是个 Promise 就等它"""
        for i in range(2):
            try:
                if not self.s:
                    self.link()
                return self.eval(js)
            except (OSError, ValueError, IndexError, struct.error) as e:
                self.s, why = None, e
                time.sleep(.5)
        raise Lost(f'{self.who or "鸣野"}的网页接不上：{why}')

    def call(self, method, **params):
        self.n += 1
        b = json.dumps({'id': self.n, 'method': method, 'params': params}).encode()
        m, n = os.urandom(4), len(b)
        mask = (m * (n // 4 + 1))[:n]
        self.s.sendall(bytes([0x81]) + (bytes([128 | n]) if n < 126 else bytes([254]) + struct.pack('>H', n) if n < 65536 else bytes([255]) + struct.pack('>Q', n)) + m
                       + (int.from_bytes(b, 'big') ^ int.from_bytes(mask, 'big')).to_bytes(n, 'big'))
        while True:
            n = self.f.read(2)[1]
            n = struct.unpack('>H', self.f.read(2))[0] if n == 126 else struct.unpack('>Q', self.f.read(8))[0] if n == 127 else n
            r = json.loads(self.f.read(n))
            if r.get('id') == self.n:
                return r['result']
            if r.get('method') == 'Inspector.detached':
                raise OSError('画它的进程没了')

    def eval(self, js):
        r = self.call('Runtime.evaluate', expression=js, returnByValue=True, awaitPromise=True)
        if 'exceptionDetails' in r:
            raise RuntimeError(js[:200] + ' → ' + json.dumps(r['exceptionDetails'], ensure_ascii=False)[:600])
        return r['result'].get('value')

    def crash(self):
        """把画它的那个进程弄没"""
        self.run('window.old = 1')
        try:
            self.call('Page.crash')
        except OSError:
            self.s = None


APP, DIAL, HUD = Page(''), Page(':cluster'), Page(':hud')


def done(js):
    """等这个 Promise，返回它给的东西。说不行就抛 Refused"""
    r = json.loads(APP.run(f'({js}).then(r => JSON.stringify(r || {{}}), e => JSON.stringify({{error: String(e && e.message || e)}}))'))
    if r.get('error'):
        raise Refused(r['error'])
    return r


def do(act, **kw):
    """让座舱办一件事"""
    return done(f'deckAsk({json.dumps(dict(kw, act=act), ensure_ascii=False)})')


def api(path, **kw):
    """让鸣野办一件事"""
    return done(f'api({json.dumps(path)}, {json.dumps(kw, ensure_ascii=False)})')


def refused(f):
    """不行的话，它说的原因"""
    try:
        f()
        return ''
    except Refused as e:
        return str(e)


def state():
    return do('state')


def out(name):
    return next(o for o in state()['outs'] if o['id'] == name)


def source(name):
    return next((str(x['state']) for x in state()['sources'] if x['name'] == name), '')


def open_app(at='cluster'):
    """打开鸣野，停在座舱的一页上：不在看它、也没在投的时候，座舱自己会退"""
    # 不带 -W：它已经在最前面时，这个版本的系统有时候永远等不到“画好了”
    sh(f'am start -n {CAR}/.BoardActivity')
    return wait(lambda: APP.run('!!(window.S && window.api && window.deckAsk)'), 60, 1) and (not at or not APP.run('deckOn()') or page(at))


def page(name):
    """打开座舱的一页：panel cluster hud eyes set"""
    APP.run(f"deckSide('deck'); deckGo('{name}'); 1")
    return wait(lambda: APP.run(f"!!(DK.at === '{name}' && DK.frame && DK.frame.className === 'on' && DK.frame.contentDocument.body.innerText.trim())"), 60)


def turn(on):
    """开关仪表盘"""
    APP.run(f"api('deck', {{op: 'turn', on: {json.dumps(on)}, sure: true}}).then(refresh).then(() => 1)")
    return wait(lambda: APP.run('!!(S.deck.on && S.deck.up)') if on else list(alive()) == [''], 60)


def cast(name='cluster'):
    """投上一块屏，点过“画面正常”，等它的网页有了数据。返回那个网页"""
    o = out(name)
    if o['state'] != 'on':
        do('project', out=name, display=o['pick'], parked=True)
        wait(lambda: (lambda x: x['state'] != 'off' and not x['wait'])(out(name)), 60)
        if out(name)['state'] == 'trial':
            do('confirm', out=name)
    p = DIAL if name == 'cluster' else HUD
    if not wait(lambda: p.run("typeof Live !== 'undefined' && Live.seq > 0"), 60):
        say(False, f'投上了 {name}', out(name))
    return p


def logs(tag='', t=''):
    """座舱自己记的话，从这一样开始算。只要这个标签的、带这几个字的"""
    got = []
    for l in own('cat files/cockpit/logs/*').split('\n'):
        try:
            x = json.loads(l)
        except ValueError:
            continue
        if x.get('t', 0) >= FROM and tag in ('', x.get('tag')) and t in x.get('msg', ''):
            got.append(x['msg'])
    return got


def lay(*items, bg='none', name='cluster'):
    """自己排的画面"""
    do('web', set={name: 'own', name + 'Layout': {'name': '自检', 'bg': bg, 'items': list(items)}})


def plain():
    do('web', set={'cluster': '', 'hud': 'clean', 'theme': 'titan', 'motion': False, 'charge': False})


def item(k, x, y, w, h, **kw):
    return dict({'k': k, 'x': x, 'y': y, 'w': w, 'h': h, 'a': 100, 'f': 0, 'p': {}}, **kw)


# ---------------------------------------------------------------- 电脑上的假东西


class Qnx:
    """假的 QNX。转向灯和真车一样，0.36 秒亮、0.36 秒灭"""

    def __init__(self):
        self.log, self.side, self.road = OUT / 'qnx.txt', '', False
        # 四路画面从这四个端口送。电脑上的环视测试也用它们，等它用完
        if not wait(lambda: not [p for p in range(46001, 46005) if taken(p, socket.SOCK_DGRAM)], 120, 2):
            raise SystemExit('UDP 端口 46001 到 46004 有人占着')
        f = open(self.log, 'wb')
        self.p = subprocess.Popen([build.java('java'), '-Xmx200m', '-Dfile.encoding=UTF-8', '-Dstdout.encoding=UTF-8', '-Djava.awt.headless=true', '-cp', str(ROOT / 'dist/cockpit-sim.jar'),
                                   'com.cockpitlab.sim.FakeQnx'], stdin=subprocess.PIPE, stdout=f, stderr=f)
        time.sleep(2)
        if self.p.poll() is not None:
            raise SystemExit('假的 QNX 没起来：' + self.log.read_text(encoding='utf-8', errors='replace')[-600:])
        threading.Thread(target=self.blink, daemon=True).start()

    def say(self, k, v):
        self.p.stdin.write(f'{k} {v}\n'.encode())
        self.p.stdin.flush()

    def blink(self):
        on = n = 0
        while self.p.poll() is None:
            time.sleep(.36)
            on, n = 1 - on, n + 1
            for k in ('turnL', 'turnR'):
                self.say(k, on if k == self.side else 0)
            if self.road:
                v = 50 + 40 * abs(n % 200 / 100 - 1)
                self.say('speed', round(v, 1))
                self.say('rpm', round(900 + v * 22))

    def gear(self, g):
        self.say('lever', {'P': 0, 'D': 5, 'N': 6, 'R': 7}[g])

    def turn(self, side):
        self.side = {'左': 'turnL', '右': 'turnR', '': ''}[side]

    def filming(self):
        """仪表系统里正开着几路录像"""
        l = re.findall('正在录：(.*)', self.log.read_text(encoding='utf-8', errors='replace'))
        return l[-1].strip() if l and '没有' not in l[-1] else ''


def tell(cls, args=''):
    """叫假应用里的一个服务做事"""
    return sh(f'am start-foreground-service --user {ME} -n {HVAC if cls == "HvacService" else PROPS}/.{cls} {args}')


class Relay:
    """假空调按了什么。加热变了就替车往 QNX 日志里报，和实车一样 0.2 秒内到"""

    def __init__(self, q):
        self.got, self.q = [], q
        self.p = subprocess.Popen([ADB, '-s', SERIAL, 'logcat', '-T', '1', '-v', 'raw', '-s', 'FakeHvac'], stdout=subprocess.PIPE, stdin=subprocess.DEVNULL, env=ENV)
        threading.Thread(target=self.read, daemon=True).start()

    def read(self):
        for l in self.p.stdout:
            l = l.decode('utf-8', 'replace').strip()
            if re.match(r'\w+=\w+$', l):
                self.got.append(l)
                if l.startswith('heat='):
                    self.q.say('heat', l[5:])

    def take(self):
        g, self.got = self.got, []
        return g


# ---------------------------------------------------------------- 方向盘加热


def heat(q):
    r = Relay(q)
    try:
        warm(q, r)
    finally:
        r.p.kill()
        sh(f'am force-stop {HVAC}; settings --user {ME} delete secure enabled_accessibility_services')


def warm(q, r):
    st = lambda: state()['steerHeat']

    def go(on, how=None, was=None):
        """点一下，等它做完，返回 (它说的话, 空调那边发生了什么)"""
        if how is not None:
            tell('HvacService', f'--es how "{how}"' + ('' if was is None else f' --ez on {str(was).lower()}'))
            time.sleep(.5)
        r.take()
        do('steerHeat', on=on)
        wait(lambda: not st()['busy'], 25, .2)
        time.sleep(.4)
        return st()['msg'], r.take()

    say(not st()['service'], '没打开无障碍时知道没打开', st())
    api('permission', id='heat')
    sh(f'settings --user {ME} put secure enabled_accessibility_services {CAR}/com.cockpitlab.car.SteerHeatService; settings --user {ME} put secure accessibility_enabled 1')
    open_app()
    t = time.time()
    say(wait(lambda: st()['service'], 30), '允许了无障碍，不用重启就接上', st())
    note(f'允许以后 {time.time() - t:.0f} 秒接上')
    tell('DockService')
    q.gear('P')
    say(wait(lambda: st()['linked'] and state()['parked'], 20), '实车数据连着，停好了', st())

    m, g = go(True, '', True)
    say(m == '已打开' and g == ['shown=1', 'press=click', 'heat=0', 'press=click', 'heat=1', 'shown=0'], '刚上车不知道开没开：第一下按反了，再按一下，开了，空调画面也收了', f'{m} {g}')
    m, g = go(True)
    say(m == '本来就开着' and not g, '已经开着就不按', f'{m} {g}')
    m, g = go(False)
    say(m == '已关掉' and g == ['shown=1', 'press=click', 'heat=0', 'shown=0'], '关掉只按一下', f'{m} {g}')
    m, g = go(True, 'rear', False)
    say(m == '已打开' and 'press=click' in g and g[-1] == 'shown=0', '停在后排空调那一页，自己切回前排', f'{m} {g}')
    m, g = go(False, 'finger', True)
    say(m == '已关掉' and 'press=touch' in g, '按钮只认手指时，像手指那样点', f'{m} {g}')
    m, g = go(True, 'stay', False)
    say(m == '已打开' and g[-1:] == ['shown=0'], '返回键关不掉，就按左侧栏的空调收起来', f'{m} {g}')
    m, g = go(False, 'mute', True)
    say('没有反应' in m and st()['on'] is True, '按了没反应，不说成了', f'{m} {g}')
    m, g = go(False, 'name', True)
    say('没找到' in m and not any(x.startswith(('press', 'wrong')) for x in g), '按钮换了名字就不按，也不按错别的', f'{m} {g}')
    say('steel_heatView' not in m and logs('空调画面'), '找不到时把空调画面记进日志', m)
    sh('input keyevent 223')
    time.sleep(1)
    m, g = go(False, '', True)
    say(m == '已关掉', '屏幕黑着，先点亮再按', f'{m} {g}')
    sh('input keyevent 224')
    q.gear('D')
    say(wait(lambda: not state()['parked'], 8), '挂了 D 挡')
    no = refused(lambda: do('steerHeat', on=True))
    say('P 挡' in no and not r.take(), '不在 P 挡就不按', no)
    q.gear('P')
    turn(False)
    say(turn(True) and page('cluster') and wait(lambda: st()['service'], 40), '关掉仪表盘再打开，允许过的无障碍自己接上', st())
    was, t = alive().get(':cockpit'), time.time()
    APP.run("api('deck', {op: 'turn', on: false}).then(() => api('deck', {op: 'turn', on: true, sure: true})).then(refresh).then(() => 1)")
    say(wait(lambda: alive().get(':cockpit') not in (None, was), 8, .2), '刚关掉又马上打开，座舱自己起来', alive())
    note(f'{time.time() - t:.1f} 秒起来的')
    time.sleep(12)
    say(page('cluster') and wait(lambda: st()['service'], 40), '方向盘加热也还接着', st())


# ---------------------------------------------------------------- 仪表上的画面


def media(q):
    """图片视频：H.265 和 H.264 都放得动，透明度、边缘、层次对"""
    for n in ('h265.mp4', 'h264.mp4'):
        b = (ROOT / 'test/props/video' / n).read_bytes()
        do('save', kind='media', name=n, data=base64.b64encode(b).decode(), at=0, total=len(b), last=True)
    p = cast()
    for n in ('h265.mp4', 'h264.mp4'):
        lay(item('media', 640, 160, 640, 360, p={'file': n}))
        say(wait(lambda: moves() > .05, 20), f'{n[:4].upper()} 的视频在仪表上放着', p.run('document.body.innerText'))
        look('视频-' + n[:4])
    a = lambda x, y: pixels('cluster', (x - 8, y - 8, x + 8, y + 8))[0][3]
    lay(item('media', 640, 160, 640, 360, p={'file': 'h265.mp4'}, a=50, f=40, fs='lr'), item('speed', 860, 260, 200, 160))
    say(wait(lambda: 110 < a(900, 180) < 145 and a(650, 340) < 45 and a(620, 340) == 0, 10), '视频能调透明度，只淡左右两边，外面没有黑块', [a(900, 180), a(650, 340), a(620, 340)])
    look('视频-淡开')
    lay(item('media', 640, 160, 640, 360, p={'file': 'h265.mp4'}), bg='theme')
    say(wait(lambda: moves() > .05, 15), '有主题打底，视频也露得出来')
    look('视频-主题里')
    # 铺满、不透明的单独一层；这台机器上单独一层不出画面，几秒里会自己换回来
    lay(item('media', 0, 0, 1920, 720, p={'file': 'h264.mp4'}), item('speed', 860, 560, 200, 120), bg='black')
    say(wait(lambda: moves() > .05, 20), '铺满整屏的视频放着', logs(t='视频')[-4:])
    note('怎么放的：' + '；'.join(logs(t='视频出来了')[-1:] + logs(t='换一种放法')[-1:]))
    look('视频-铺满')
    plain()
    for n in ('h265.mp4', 'h264.mp4'):
        do('mediaDrop', name=n)


def motion(q):
    """会动的背景：放得出来；关掉就停在一张画上"""
    p = cast()
    q.gear('P')
    do('web', set={'cluster': '', 'theme': 'titan', 'motion': True})
    say(wait(lambda: moves() > .1, 30), '背景动起来了', f"{p.run('window.stage && stage.wallError')} {logs(t='视频')[-3:]}")
    look('背景-动')
    do('web', set={'motion': False})
    say(wait(lambda: moves() < .03 and rich(pixels('cluster')), 15), '关掉就停在一张画上')


def charge(q):
    """充电画面：停着、发动机没转，车报了插着枪，或者电一直往电池里进，就换上；拔了枪、挂了 D 挡马上换回来"""
    p = cast()
    do('web', set={'cluster': '', 'theme': 'titan', 'charge': True})
    q.gear('P')
    for k, v in (('speed', 0), ('rpm', 0), ('soc', 64), ('volt', 380)):
        q.say(k, v)
    on = lambda: p.run('!!(window.stage && stage.charging)')
    now = lambda: p.run("JSON.stringify([Live.D.chg, Live.get('use'), Live.get('gear'), Live.get('rpm')])")
    flow = [0, 0]

    def pour():
        """电流和实车一样，半秒跳一下"""
        while flow:
            flow[1] ^= 1
            q.say('amp', flow[0] - flow[1] / 5 if flow[0] else 0)
            time.sleep(.5)
    threading.Thread(target=pour, daemon=True).start()
    try:
        time.sleep(3)
        say(not on(), '停着、没在充电，不换', now())
        was = pixels('cluster')
        t, flow[0] = time.time(), -18
        q.say('plug', 1)
        say(wait(on, 20, .2), '插上枪，换成充电画面', now())
        note(f'插上 {time.time() - t:.0f} 秒后换的')
        say(wait(lambda: p.run('Live.D.chg.say') == '正在充电' and abs(float(p.run('Live.D.chg.kw')) - 6.9) < .3, 8), '功率对：380 伏 18 安是 6.9 千瓦', now())
        say(wait(lambda: apart(was, pixels('cluster'), 24) > .4, 8), '屏上真的换了画面', apart(was, pixels('cluster'), 24))
        time.sleep(1)
        look('充电')
        t, flow[0] = time.time(), 0
        q.say('plug', 0)
        say(wait(lambda: not on(), 5, .2), '拔了枪，马上换回来', now())
        note(f'{time.time() - t:.1f} 秒换回来的')
        time.sleep(4)
        t, flow[0] = time.time(), -18
        say(wait(on, 40), '车没报插枪，光看电往里进，也换成充电画面', now())
        note(f'开始进电 {time.time() - t:.0f} 秒后换的')
        t = time.time()
        q.gear('D')
        say(wait(lambda: not on(), 5, .2), '挂了 D 挡，马上换回来', now())
        note(f'{time.time() - t:.1f} 秒换回来的')
    finally:
        flow.clear()
        q.say('amp', 0)
        plain()
        q.gear('P')


def music(q):
    """假播放器在放歌：歌名、歌手、歌词跟着走，封面拿得到，暂停和退出都知道"""
    say(wait(lambda: '读取通知' in source('音乐'), 10), '没允许“读取通知”时说清楚', source('音乐'))
    api('permission', id='song')
    sh(f'cmd notification allow_listener {CAR}/com.cockpitlab.car.MediaListener {ME}')
    open_app()
    p = cast()
    lay(item('music', 640, 160, 560, 120), item('lyric', 640, 320, 560, 200))
    words = '|'.join(f'[00:{t:02d}.00]第{n}句歌词' for n, t in enumerate(range(0, 60, 4), 1))
    play = lambda pos, on=True: tell('PlayerService', f"--es title 自检之歌 --es artist 小明 --ei dur 60 --ei pos {pos} --ez play {str(on).lower()} --es words '{words}'")
    play(9)
    d = lambda: json.loads(p.run("JSON.stringify((D => ({t: Live.get('title'), a: Live.get('artist'), p: D.music.play, l: D.lyric, pic: !!D.music.pic, at: D.music.pos}))(Live.D))") or '{}')
    say(wait(lambda: d().get('t') == '自检之歌' and d().get('a') == '小明' and d().get('p'), 15), '歌名和歌手到了仪表', f'{d()} {source("音乐")}')
    say(wait(lambda: '第' in json.dumps(d().get('l'), ensure_ascii=False), 8), '播放器自己带的歌词用上了', d())
    say(wait(lambda: d().get('pic'), 8), '封面拿到了', d())
    time.sleep(1)
    look('歌词')
    play(20, False)
    say(wait(lambda: d().get('p') is False, 8), '暂停了知道', d())
    sh(f'am force-stop {PROPS}')
    say(wait(lambda: '没有在放歌' in source('音乐'), 10), '播放器退出了知道', source('音乐'))
    plain()


def navi(q):
    """假的高德走一段：转向、红绿灯、车道、限速、路况到仪表，坏数据不出错，结束了就收"""
    adb('push', ROOT / 'test/props/drive.sh', '/data/local/tmp/drive.sh')
    p = cast()
    lay(item('nav', 620, 140, 320, 150), item('light', 960, 140, 150, 150), item('lane', 620, 310, 420, 90), item('tmc', 620, 420, 560, 60))
    d = lambda: json.loads(p.run('JSON.stringify((D => ({icon: D.nav.icon, dist: D.nav.dist, road: D.nav.road, light: D.light, lanes: D.nav.lanes, on: D.nav.on}))(Live.D))') or '{}')
    b = subprocess.Popen([ADB, '-s', SERIAL, 'shell', 'for x in left odd end; do sh /data/local/tmp/drive.sh $x; done'], env=ENV, stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL)
    say(wait(lambda: d().get('road') and d().get('light'), 20), '转向、路名和红绿灯到了仪表', f'{d()} {source("导航")}')
    time.sleep(1)
    look('导航')
    b.wait(120)
    no = [x for x in logs() if '.js' in x or '出错' in x]
    say(not no, '坏数据不出错', no[:3])
    say(wait(lambda: not d().get('icon'), 15), '导航结束，仪表上收了', d())
    plain()


def can(q):
    """车内总线：停好车才头一次去读，读到转速和油门；关了开关就断开"""
    p = cast()
    # 屏上有人要的才去拿：这个主题不显示油门，另外放一个
    lay(item('pedal', 640, 160, 360, 110), bg='theme')
    q.gear('P')
    q.say('rpm', 1500)
    q.say('pedal', 20)
    d = lambda: json.loads(p.run('JSON.stringify((D => ({rpm: D.rpm, pedal: D.pedal, real: D.rpmReal}))(Live.D))') or '{}')
    near = lambda rpm: abs((d().get('rpm') or 0) - rpm) < 5
    say(wait(lambda: near(1500) and abs((d().get('pedal') or 0) - 20) < 1, 60), '读到了转速和油门', f'{source("车内总线")} {d()}')
    note(source('车内总线'))
    t = time.time()
    q.say('rpm', 2600)
    say(wait(lambda: near(2600), 5, .05), '转速跟着变', d())
    note(f'变了以后 {time.time() - t:.2f} 秒到仪表，连着 {links()} 条')
    do('bus', on=False)
    say(wait(lambda: d().get('rpm') is None and not links(), 10), '关了开关，数就没了，连接也断了', f'{d()} {links()}')
    do('bus', on=True)
    say(wait(lambda: near(2600), 40), '再打开又有了', f'{source("车内总线")} {d()}')
    q.say('rpm', 0)
    plain()


def links():
    """车机上连着车内总线的有几条：10.0.2.2 的 18401、18406、18412"""
    return len(re.findall(r'0202000A:47(?:E1|E6|EC) 01 ', sh('cat /proc/net/tcp /proc/net/tcp6')))


def feeder(q):
    """往副屏送图的那个线程：副屏不取画面时，界面不能被拖住。单独的小程序，不用开着鸣野"""
    jar = build.dexjar('feeder', build.sources('core/src', 'droid/src', 'car/src', 'car/test'))
    adb('push', jar, '/data/local/tmp/feeder.jar')
    x = sh('CLASSPATH=/data/local/tmp/feeder.jar app_process / com.cockpitlab.car.FeederCheck 2>&1')
    for l in x.split('\n'):
        if l[:2] in ('通过', '失败'):
            say(l[:2] == '通过', l[3:])
    say('全部通过' in x, '送图线程都对', x[-800:])


# ---------------------------------------------------------------- 环视

# 假画面里四边的天空各是一种颜色，看颜色就知道是哪一路
SKY = {'front': lambda r, g, b: b > r + 40 and g > r, 'rear': lambda r, g, b: r > b + 60, 'left': lambda r, g, b: g > r + 25 and g > b, 'right': lambda r, g, b: b > g + 25 and r > g}
SEATS = {'front': 'q6', 'rear': 'q4', 'left': 'q7', 'right': 'q5'}


def sky(screen, box, at=.3):
    """这一块上边的颜色。at 是从左往右几成的地方：正中间有假画面自己的字牌，两个角是黑的"""
    l, t, r, b = box
    x = l + (r - l) * at
    p = pixels(screen, (x - 20, t + 2, x + 20, t + 30))
    return tuple(sum(x[i] for x in p) // len(p) for i in range(3))


def runs():
    """四路各是什么情况：{哪边: {on, live, users, fps, lost…}}"""
    return {x['seat']: x['run'] for x in state()['cams']['list']}


def around(q):
    """停着车，在车机上打开环视"""
    q.gear('P')
    wait(lambda: state()['parked'], 20)
    if state()['cams']['ring']['on']:
        return
    t = time.time()
    do('camSet', set={'ring': True})
    say(wait(lambda: state()['cams']['ring']['on'], 20, .2), '打开了环视', state()['cams']['ring'])
    note(f'查这台车能不能用，花了 {time.time() - t:.1f} 秒')
    l = {x['seat']: x['id'] for x in state()['cams']['list']}
    say(l == SEATS, '前后左右四路的位置对', l)
    say(wait(lambda: state()['cams']['hold'] is None, 12), '停着车，可以打开', state()['cams']['hold'])


def tiles():
    """影像页上的几格：{哪一路: (写着什么, 左, 上, 右, 下)}，屏上的像素"""
    at = inner('BoardActivity')
    l = json.loads(APP.run("""JSON.stringify((() => { const o = DK.frame.getBoundingClientRect(), k = devicePixelRatio;
        return [].map.call(DK.frame.contentDocument.querySelectorAll('.cam'), e => { const b = e.getBoundingClientRect();
            return [e.dataset.v, e.firstChild.textContent, (o.left + b.left) * k, (o.top + b.top) * k, (o.left + b.right) * k, (o.top + b.bottom) * k]; }); })())"""))
    return {x[0]: (x[1], at[0] + x[2], at[1] + x[3], at[0] + x[4], at[1] + x[5]) for x in l}


def inner(name):
    """一个页面除去系统栏，自己能画的那一块：左上右下"""
    b = next((b for b in sh('dumpsys window windows').split('Window #') if f'.{name}}}' in b.split('\n')[0]), '')
    m = re.search(r' content=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]', b)
    return tuple(map(int, m.groups())) if m else (0, 0, 0, 0)


def ring(q):
    """影像页、打转向时中控和仪表上的小窗、挂 R 挡、原厂占用以后自己回来、悬浮窗"""
    around(q)
    page('eyes')
    t, seen = time.time(), {}

    def shown():
        for k, x in tiles().items():
            if not x[0] and k not in seen:
                seen[k] = time.time() - t
        return len(seen) == 4
    say(wait(shown, 60, .3), '影像页上四路都有画面', tiles())
    note('影像页，打开以后：' + '，'.join(f'{k} {v:.1f} 秒' for k, v in seen.items()))
    time.sleep(1)
    look('影像页', 'center')
    for seat, k in SEATS.items():
        b = tiles()[k][1:]
        say(rich(pixels('center', b)) and SKY[seat](*sky('center', b)), f'影像页上{dict(front="前", rear="后", left="左", right="右")[seat]}面那一格是它自己的画面', sky('center', b))

    # ---------------------------------------------------------------- 转向小窗
    no = refused(lambda: do('camSet', set={'turn': True}))
    say('标对了位置' in no, '没看过位置，不能打开转向小窗', no)
    do('camSure')
    no = refused(lambda: do('camSet', set={'turn': True, 'turnAt': 'both'}))
    say('投一次' in no or out('cluster')['trusted'], '仪表没投过，不能弹到仪表上', no)
    cast()
    do('camSet', set={'turn': True, 'turnAt': 'both', 'turnKeep': 0})
    leave()
    q.gear('D')
    q.say('speed', 30)
    say(wait(lambda: all(runs()[k]['live'] for k in ('left', 'right')), 40), '开着车，左右两路先热着', runs())
    say(not windows(), '没打转向时没有小窗', windows())
    for i in range(4):
        for name, seat in (('左', 'left'), ('右', 'right')):
            q.turn(name)
            w = wait(lambda: len(windows()) == 2 and windows(), 6, .1)
            say(w, f'打{name}转，中控和仪表都弹出小窗', windows())
            # 截图很费模拟器，前三轮只量时间
            if w and i == 3:
                for title, *box in w:
                    s = 'center' if title == SIDE else 'cluster'
                    say(wait(lambda: SKY[seat](*sky(s, box)) and rich(pixels(s, box)), 6, .1), f'{"中控" if s == "center" else "仪表"}的小窗里是{name}边', sky(s, box))
                look(f'仪表-{name}转')
                look(f'中控-{name}转', 'center')
            n = i * 2 + (name == '右') + 1
            say(wait(lambda: all(len(logs('小窗', x)) >= n for x in ('中控的转向小窗', '仪表的转向小窗')), 6, .3), '两块都有画面了', logs('小窗')[-3:])
            q.turn('')
            say(wait(lambda: not windows(), 6, .1), '回正就收', windows())
    for what in ('中控的转向小窗', '仪表的转向小窗'):
        l = [int(m[1]) for x in logs('小窗', what) for m in [re.search(r'等了 (\d+) 毫秒有画面', x)] if m]
        note(f'{what}，从灯亮到有画面：{l} 毫秒')
        say(len(l) >= 8, f'{what}每次都有画面', l)

    q.turn('左')
    if w := wait(lambda: [x for x in windows() if x[0] == SIDE]):
        tap((w[0][1] + w[0][3]) / 2, (w[0][2] + w[0][4]) / 2)
    say(wait(lambda: not windows(), 5), '点一下小窗就收', windows())
    time.sleep(2)
    say(not windows(), '这一次转向不再弹', windows())
    q.turn('')
    time.sleep(3)

    # ---------------------------------------------------------------- 原厂在用
    q.say('speed', 5)
    q.turn('左')
    say(wait(lambda: len(windows()) == 2), '下一次打转向又会弹', windows())
    q.gear('R')
    say(wait(lambda: not [x for x in windows() if x[0] == SIDE], 8), '挂 R 挡，中控让给原厂的倒车影像', windows())
    q.turn('')
    q.say('camTaken', 2)
    say(wait(lambda: logs('环视', '原厂在用摄像头'), 15), '知道原厂在用摄像头')
    wait(lambda: not any(runs()[k]['live'] for k in ('left', 'right')), 20)
    note(f'原厂占着的时候：{ {k: (v["on"], v["live"]) for k, v in runs().items()} }')
    time.sleep(8)
    q.say('camTaken', 0)
    q.gear('D')
    t = time.time()
    say(wait(lambda: all(runs()[k]['live'] for k in ('left', 'right')), 90), '原厂用完，两路自己回来', f'{runs()} {logs("环视")[-6:]}')
    note(f'原厂用完 {time.time() - t:.0f} 秒后都回来了')
    q.say('speed', 30)
    q.turn('右')
    w = wait(lambda: [x for x in windows() if x[0] == SIDE])
    say(w and wait(lambda: SKY['right'](*sky('center', w[0][1:])), 8), '回来以后打转向，小窗里有画面', windows())
    q.turn('')
    wait(lambda: not windows())

    # ---------------------------------------------------------------- 悬浮窗
    do('camSet', set={'turn': False, 'float': True, 'floatWhat': 'gauge'})
    w = wait(lambda: [x for x in windows() if x[0] == SIDE])
    say(w and wait(lambda: rich(pixels('center', w[0][1:])), 20), '悬浮窗里是小仪表', w)
    look('悬浮窗-小仪表', 'center')
    do('camSet', set={'floatWhat': 'left'})
    w = wait(lambda: [x for x in windows() if x[0] == SIDE])
    say(w and wait(lambda: SKY['left'](*sky('center', w[0][1:])), 20), '换成左边的摄像头，也有画面', w)
    look('悬浮窗-左边', 'center')
    _, l, t, r, b = wait(lambda: [x for x in windows() if x[0] == SIDE])[0]
    sh(f'input swipe {(l + r) // 2} {(t + b) // 2} {(l + r) // 2 - 900} {(t + b) // 2 + 300} 500')
    n = wait(lambda: [x for x in windows() if x[1] < l - 500])
    say(n, '能拖到别处', windows())
    do('camSet', set={'float': False})
    say(wait(lambda: not windows()), '关掉悬浮窗')
    do('camSet', set={'float': True})
    w = wait(lambda: [x for x in windows() if x[0] == SIDE])
    say(w and n and abs(w[0][1] - n[0][1]) < 60, '再打开还在拖过去的地方', f'{n} {w}')
    sh('input keyevent 223; sleep 2; input keyevent 224')
    say(wait(lambda: windows()), '熄屏再亮，悬浮窗还在')

    # ---------------------------------------------------------------- 收掉
    do('camSet', set={'float': False})
    do('camSet', set={'ring': False})
    say(wait(lambda: not q.filming(), 40, .5), '关掉环视，仪表系统里的录像程序都停了', f'{q.filming()} {logs("环视")[-6:]}')
    note('；'.join(x for x in logs('环视') if '已停掉' in x)[-300:])
    do('stop', out='cluster')
    q.gear('P')
    q.say('speed', 0)
    open_app()


def why(q):
    """没有画面时说清卡在哪；要先敲门的防火墙；应用突然没了，下次启动收拾干净。以前来过画面的就不敲门了，所以排在别的环视前面"""
    words = lambda: [x[0] for x in tiles().values()]
    fine = lambda: len(words()) == 4 and not any(words())
    told = lambda: any(x and '正在' not in x for x in words())

    def again(k, v):
        """关掉环视，换一种毛病，再打开来看"""
        do('camSet', set={'ring': False})
        wait(lambda: not q.filming(), 40, .5)
        q.say(k, v)
        around(q)
        page('eyes')
    again('camWall', 2)
    say(wait(told, 60), '防火墙一直挡着：写了原因', words())
    note('格子里写的：' + '；'.join(sorted(set(words()))))
    again('camWall', 1)
    t = time.time()
    say(wait(fine, 120, 1), '防火墙要先敲门：敲过就有画面', words())
    note(f'{time.time() - t:.0f} 秒后四路都有了。' + '；'.join(logs('环视', '敲过门以后画面才来')[-1:]))
    q.say('camWall', 0)
    again('camQuit', 1)
    say(wait(told, 60), '录像程序自己退出：写了原因', words())
    note('格子里写的：' + '；'.join(sorted(set(words()))))
    say(logs('环视', 'input is busy'), '它说的那句话记进了日志', logs('环视')[-6:])
    q.say('camQuit', 0)
    say(wait(fine, 120, 1), '好了自己回来', words())

    # 登录一断，录像程序有的跟着没，有的留着。这里看留着的
    q.say('camHardy', 1)
    was = q.filming()
    sh(f'am force-stop {CAR}')
    time.sleep(3)
    say(len(was.split()) == 4 and q.filming() == was, '应用突然没了，四路录像程序还在跑', f'{was} → {q.filming()}')
    global FROM
    FROM = int(sh('date +%s')) * 1000
    open_app()
    say(wait(lambda: len([x for x in logs('环视') if '已停掉' in x]) >= len(was.split()), 60, 1), '下次启动，把上次留下的录像程序停掉', f'{was}：{logs("环视")[-8:]}')
    q.say('camHardy', 0)
    do('camSet', set={'ring': False})
    wait(lambda: not q.filming(), 40, .5)


def cams(q):
    """仪表和 HUD 的画面里自己放的摄像头：只换布局，看它怎么要、要到了没有、不要了收不收"""
    cam = lambda seat, x, y, w, h, **k: item('cam', x, y, w, h, **dict({'p': {'seat': seat}}, **k))
    around(q)
    dial, hud = cast(), cast('hud')
    # 页上的每一块：[哪边, 有没有画面, 写着什么]
    items = lambda p: json.loads(p.run("JSON.stringify((window.stage && stage.board ? stage.board.all('cam') : []).map(o => [o.q.p.seat, !!o.on, o.say || '']))"))
    lit = lambda p, n: (lambda l: len(l) == n and all(x[1] for x in l))(items(p))
    t = time.time()
    do('web', set={'cluster': 'cams'})
    say(wait(lambda: lit(dial, 2), 30, .1), '模板“两侧影像”：网页知道两块都有画面', items(dial))
    note(f'换上模板 {time.time() - t:.1f} 秒后有画面')
    say(wait(lambda: SKY['left'](*sky('cluster', (612, 130, 952, 356))) and SKY['right'](*sky('cluster', (1200, 130, 1302, 356))), 6), '左边是左，右边是右')
    look('两侧影像')
    both = [cam('left', 612, 130, 340, 226), cam('right', 780, 130, 340, 226)]
    for name, l in (('right', both), ('left', both[::-1])):
        lay(*l)
        say(wait(lambda: SKY[name](*sky('cluster', (800, 130, 940, 356), .5)) and lit(dial, 2), 8), '叠在一起，后面的在上面', f'该是 {name}：{sky("cluster", (800, 130, 940, 356), .5)}，{items(dial)}')
    lay(cam('left', 700, 200, 400, 300, a=70, f=30, fs='lr'))
    solid = lambda x, y: pixels('cluster', (x - 8, y - 8, x + 8, y + 8))[0][3]
    say(wait(lambda: solid(900, 350) in range(170, 188) and solid(900, 212) in range(170, 188) and solid(712, 350) < 60 and lit(dial, 1), 8), '七成的透明度，只淡左右两边', [solid(900, 350), solid(900, 212), solid(712, 350)])
    lay(cam('left', 700, 200, 400, 300, f=20), bg='theme')
    say(wait(lambda: SKY['left'](*sky('cluster', (700, 260, 1100, 500))) and lit(dial, 1), 10), '有主题打底也露得出来', sky('cluster', (700, 260, 1100, 500)))
    look('主题里的摄像头')
    lay(cam('right', 300, 20, 150, 94), item('speed', 100, 80, 120, 80), name='hud')
    say(wait(lambda: lit(hud, 1), 15, .1), 'HUD 上的一小块有画面', items(hud))
    look('HUD上的摄像头', 'hud')

    q.say('camMute', 1 << int(SEATS['left'][1]))
    seen = []

    def cut():
        for x in items(dial):
            if x[2] not in seen:
                seen.append(x[2])
        return any(x and '正在' not in x for x in seen)
    say(wait(cut, 20, .1), '画面停了，网页写上原因', seen)
    note('写的是：' + '，'.join(x for x in seen if x))
    say(wait(lambda: not SKY['left'](*sky('cluster', (700, 260, 1100, 500))), 5), '那一块不留停住的画面')
    q.say('camMute', 0)
    say(wait(lambda: lit(dial, 1), 60, .2), '好了自己回来', items(dial))

    q.say('camLoss', 1.5)
    q.say('camSwap', 40)
    time.sleep(6)
    say(runs()['left']['live'] and lit(dial, 1), '丢包、乱序时画面还在', runs()['left'])
    note(f'丢 1.5%、四成乱序：{runs()["left"]}')
    q.say('camLoss', 0)
    q.say('camSwap', 0)
    plain()
    say(wait(lambda: not any(x['users'] for x in runs().values()), 10), '两块屏都换成没有摄像头的，就没人在看了', runs())
    do('camSet', set={'ring': False})
    wait(lambda: not q.filming(), 40, .5)
    do('stop', out='hud')


# ---------------------------------------------------------------- 鸣野那边


def ball(q):
    """仪表盘开着，离开应用就有悬浮球，不管它自己的开关；关掉仪表盘，按原来的开关"""
    # 投在仪表、HUD 上的画面，窗口也叫这个名字。球是中控上的
    there = lambda: windows(CAR, 0)

    def away(want, what):
        leave()
        ok = wait(there, 6) if want else not wait(there, 3)
        say(ok, what, there())
        return there()
    api('settings', ball=True)
    away(True, '仪表盘开着、悬浮球开着：离开应用，球在')
    open_app()
    APP.run("deckSide('talk'); 1")
    say(wait(lambda: not there(), 6), '回到喊话这边，球就藏起来', there())
    api('settings', ball=False)
    w = away(True, '仪表盘开着、悬浮球关着：离开应用，球也在')
    look('悬浮球', 'center')
    if w:
        tap((w[0][1] + w[0][3]) / 2, (w[0][2] + w[0][4]) / 2)
        say(wait(lambda: 'BoardActivity' in front(), 8), '点一下就回来了', front())
    open_app()
    turn(False)
    away(False, '仪表盘关了、悬浮球关着：没有球')
    open_app()
    api('settings', ball=True)
    away(True, '仪表盘关了、悬浮球开着：球在')
    open_app()
    say(turn(True), '仪表盘又打开了')


def howl(q):
    """声浪跟随行车：仪表盘开着，数从座舱拿，自己不另连；关着，自己连总线，停了就断干净"""
    now = lambda: APP.run('H.rev(0, 0)').split('|')

    def near(rpm, kmh, gas):
        """转速、车速、油门都跟上了"""
        x = now()
        return abs(int(x[11]) - rpm) < 30 and abs(int(x[2]) / 10 - kmh) < 3 and abs(int(x[8]) - gas) <= 2

    def drive(rpm, kmh, gas):
        for k, v in (('lever', 5), ('speed', kmh), ('rpm', rpm), ('pedal', gas)):
            q.say(k, v)
    api('channel/set', host='10.0.2.2', port=18323)   # 鸣野自己听车速的那条日志，也接到假的 QNX
    page('cluster')
    # 模拟器的型号对不上坦克 400，仪表盘关了以后它不敢自己连，选过这一份就行，要停着车选
    drive(0, 0, 0)
    q.gear('P')
    wait(lambda: state()['parked'], 20)
    do('spec', do='use', id='tank400-hi4t-2024')
    # 头一次读总线也要停着，平安读满 20 秒，开起来才接着读
    say(wait(lambda: links() and 'busGoodAsk' in own('cat files/cockpit/bus.json'), 60, 1), '停着车，头一次读总线没事', source('车内总线'))
    base = links()
    drive(1800, 42, 30)
    say(wait(lambda: api('rev')['rev']['speed'], 40, 1), '鸣野读得到车速', api('rev')['rev'])
    no = refused(lambda: api('rev', op='follow', on=True))
    say(not no and api('rev')['rev']['on'], '仪表盘开着，声浪跟上了', no)
    say(wait(lambda: near(1800, 42, 30), 15), '车速、转速、油门是座舱读到的', now())
    say(links() == base > 0, '没有另连总线', f'{base} → {links()}')
    t = time.time()
    drive(2600, 42, 55)
    say(wait(lambda: near(2600, 42, 55), 8, .1), '踩油门，跟着变', now())
    note(f'变了以后 {time.time() - t:.1f} 秒跟上')
    turn(False)
    say(wait(lambda: links() and near(2600, 42, 55), 40, 1), '关掉仪表盘，自己连总线，接着跟', f'{now()} {links()} 条 {api("rev")["rev"]["reads"]}')
    t = time.time()
    drive(1500, 36, 12)
    say(wait(lambda: near(1500, 36, 12), 8, .1), '自己连的也跟着变', now())
    note(f'变了以后 {time.time() - t:.1f} 秒跟上，连着 {links()} 条')
    api('rev', op='bus', on=False)
    say(wait(lambda: not links() and api('rev')['rev']['on'], 15), '不让读总线就断开，声浪还响着', links())
    # 读不读，座舱和声浪是同一个开关：在哪边关的，另一边也不许连
    turn(True)
    page('cluster')
    bus = lambda: f'{links()} 条，{state()["bus"]}，{source("车内总线")}'
    time.sleep(6)
    say(not links() and state()['bus'] is False, '声浪那边关的，打开仪表盘，座舱也不读', bus())
    do('bus', on=True)
    say(wait(lambda: links() == base, 40), '在座舱里打开，连上了', bus())
    do('bus', on=False)
    say(wait(lambda: not links(), 15), '在座舱里关掉，断开了', bus())
    time.sleep(2)
    say('关' in source('车内总线'), '关掉以后，没有又说“正在连接”', bus())
    turn(False)
    time.sleep(8)
    say(not links() and api('rev')['rev']['on'], '座舱里关的，声浪自己也不去连', links())
    api('rev', op='bus', on=True)
    say(wait(lambda: links() and near(1500, 36, 12), 40, 1), '又让读，自己连上', f'{now()} {links()} 条')
    api('rev', op='follow', on=False)
    say(wait(lambda: not links(), 15), '停了就断干净', links())
    say(turn(True) and page('cluster'), '仪表盘又打开了')
    say(wait(lambda: links() == base, 60), '座舱自己又连上了', links())
    drive(0, 0, 0)
    q.gear('P')


# ---------------------------------------------------------------- 采集工具


def capture(q):
    """从“设置 → 诊断 → 采集工具”进去，录一份停车采集，看包里有没有该有的，再存到下载目录"""
    q.gear('P')
    for o in ('cluster', 'hud'):
        do('stop', out=o)
    page('set')
    press = lambda what: wait(lambda: APP.run(f"(e => {{ if (e) e.click(); return !!e; }})(DK.frame.contentDocument.querySelector('{what}'))"), 8)
    press('[data-do=at][data-v=check]')
    press('[data-do=tools]')
    say(wait(lambda: 'ToolsActivity' in front(), 10), '“设置 → 诊断”里的“采集工具”打开了', front())

    def hit(x, y):
        """这几页是画出来的，没有按钮可找，照 CenterUi 里的位置点。负数是从右边、下边量"""
        l, t, r, b = inner('ToolsActivity')
        k = min((r - l) / 2736, (b - t) / 980)
        tap((l if x > 0 else r) + x * k, (t if y > 0 else b) + y * k)
    ph = lambda: state()['capture']
    time.sleep(1.5)
    look('采集工具', 'center')
    hit(-1036, 528)
    say(wait(lambda: ph() == 'steps', 15), '停车采集开始了', f'{ph()} {state()["say"]}')
    look('采集-第一步', 'center')
    # 头一步是八秒别动，到点自己往下走。刚换步骤的 0.3 秒里按了不算
    time.sleep(9)
    for i in range(6):
        hit(600, -115)
        time.sleep(1.2)
    bright = 78 if sh('settings --user current get system screen_brightness') == '77' else 77
    sh(f'settings --user current put system screen_brightness {bright}')
    time.sleep(2)
    hit(-420, -188)
    t = time.time()
    say(wait(lambda: ph() != 'steps', 15), '动作不做了，去读参数', ph())
    say(wait(lambda: ph() == 'idle', 420, 2), '采完了', f'{ph()} {state()["say"]}')
    note(f'读参数花了 {time.time() - t:.0f} 秒')
    l = logs('采集', '已存好')
    say(l, '包存好了', logs('采集')[-6:])
    name = re.search(r'采集_\w+\.zip', l[-1])[0]
    b = adb('exec-out', 'run-as', CAR, '--user', ME, 'cat', f'files/cockpit/captures/{name}', raw=True)
    z = zipfile.ZipFile(io.BytesIO(b))
    text = lambda n: z.read(n).decode('utf-8', 'replace') if n in z.namelist() else ''
    info, line = json.loads(text('info.json') or '{}'), text('timeline.txt')
    did = [x['did'] for x in info.get('steps', [])]
    say(did.count('next') >= 5, '做过的动作记下来了', did)
    say(line.count('\nQ ') > 100, 'QNX 日志录进来了', f'{line.count(chr(10) + "Q ")} 行')
    say(re.search(rf'\nS \d+ system/screen_brightness \S+ -> {bright}\n', line), '系统设置一变就记下来', re.findall(r'\nS .*', line)[:5])
    for n, want, what in (('android/displays.txt', r'(?s)1920x720.*480x240|480x240.*1920x720', '仪表和 HUD 两块副屏'), ('android/build.txt', r'SDK_INT = 28', '系统版本'),
                          ('android/getprop.txt', r'\[ro\.build\.version\.sdk\]: \[28\]', '系统属性'), ('qnx/pidin-ar.txt', 'screen', 'QNX 进程表')):
        say(re.search(want, text(n)), f'{what}（{n}）', text(n)[:200] or '没有这个文件')
    miss = [f'{x["name"]}：{x["note"]}' for x in info.get('items', []) if not x['ok']]
    note(f'一共读 {len(info.get("items", []))} 项，没读到 {len(miss)} 项。包 {len(b) // 1024} KB')
    no = sh('getprop ro.serialno')
    say(not no or no not in line + text('android/getprop.txt'), '序列号没有进包')
    time.sleep(1)
    look('采集-包', 'center')
    hit(-416 if state().get('tell', {}).get('on') else -664, 394)
    there = lambda: [x for x in do('files', do='list', root='shared', path='')['items'] if x['name'] == name]
    say(wait(there, 10), '点“存到下载目录”，包就到了车机的下载目录', f'{there()} {state()["say"]}')
    say([x['size'] for x in there()] == [len(b)], '一个字节不差', there())
    sh('input keyevent BACK')
    say(wait(lambda: 'BoardActivity' in front(), 8), '返回键回到鸣野', front())


# ---------------------------------------------------------------- 收得干净、坏了能回来


def gone(q):
    """收得干净：刚投上就收回、正复制着文件就关掉、座舱卡死了再关掉或者完全退出，进程、画面、半截文件都不留"""
    q.gear('P')
    cast()
    for s in (0, .5, 1.5):
        do('stop', out='cluster')
        wait(lambda: ':cluster' not in alive(), 10)
        do('project', out='cluster', display=out('cluster')['pick'], parked=True)
        time.sleep(s)
        do('stop', out='cluster')
        time.sleep(5)
        say(':cluster' not in alive(), f'投上 {s} 秒就收回，画面的进程也走了', alive())

    own('dd if=/dev/zero of=files/cockpit/captures/smoke.bin bs=1048576 count=300')
    APP.run("deckAsk({act: 'files', do: 'copy', root: 'captures', paths: ['smoke.bin'], toRoot: 'shared', toPath: ''}).catch(() => 0); 1")
    job = wait(lambda: (lambda j: j and j['done'] and not j['over'] and j)(state()['job']), 5, .05)
    why = do('hold')['why']
    say('文件' in why, '正复制着文件，新版要等它做完再换', why)
    turn(False)
    turn(True)
    page('cluster')
    left = [(x['name'], x['size']) for x in do('files', do='list', root='shared', path='')['items'] if 'smoke' in x['name']]
    say(job and not left, '正复制着文件就关掉仪表盘，不留半截', f'{job} {left}')
    say(logs('文件', '已停下'), '是自己停下来的', logs('文件')[-3:])
    own('rm files/cockpit/captures/smoke.bin')

    # 允许了读歌名和方向盘加热，系统就总想把座舱的进程拉起来，这时最难收
    sh(f'cmd notification allow_listener {CAR}/com.cockpitlab.car.MediaListener {ME}; settings --user {ME} put secure enabled_accessibility_services {CAR}/com.cockpitlab.car.SteerHeatService; '
       f'settings --user {ME} put secure accessibility_enabled 1')
    hot = lambda: wait(lambda: state()['steerHeat']['service'], 15, .3)
    # 刚投上就被结束了的，座舱把这块屏锁着，要人点“重新启用”
    free = lambda: out('cluster')['state'] == 'locked' and do('unlock', out='cluster')
    say(hot(), '方向盘加热接上了', state()['steerHeat'])
    for what, rest, js in (('关掉仪表盘', [''], "api('deck', {op: 'turn', on: false, sure: true})"), ('完全退出', [], "api('quit', {})")):
        free()
        cast()
        own(f'kill -STOP {alive()[":cockpit"]}')
        t = time.time()
        APP.run(js + '; 1')
        say(wait(lambda: list(alive()) == rest, 30, .3), f'座舱卡死了，{what}：30 秒里进程全没了', alive())
        note(f'{time.time() - t:.0f} 秒没的')
        say(not rich(pixels('cluster')), '仪表上的画面也没了')
        # 系统还会为方向盘加热把进程拉起来，隔得一次比一次久，来了要自己走
        seen, t = {}, time.time()
        while time.time() < t + 30:
            for n, p in alive().items():
                if n not in rest:
                    seen.setdefault(f'{n} {p}', []).append(time.time() - t)
            time.sleep(.1)
        say(list(alive()) == rest and not rich(pixels('cluster')) and all(l[-1] - l[0] < 2 for l in seen.values()), '过 30 秒，没有留下进程，画面也没回来', f'{alive()} {seen}')
        for k, l in seen.items():
            note(f'第 {l[0]:.0f} 秒来过一下 {k}，待了 {l[-1] - l[0]:.1f} 秒')
        open_app()
        say(turn(True) and page('cluster'), '再打开，又能用')
        say(hot(), '方向盘加热也接着', state()['steerHeat'])
    say(state()['safe'], '连着两次没撑过一分钟，进了安全模式')
    do('safeOff')
    free()
    sh(f'settings --user {ME} delete secure enabled_accessibility_services')


def crash(q):
    """画网页的进程没了：只换一个新页面，鸣野自己不跟着没。没人看着时先不换。三分钟里第三次就先回到喊话那边"""
    me, fresh, deck = alive()[''], lambda: APP.run("typeof old === 'undefined' && !!(window.S && window.deckAsk && DK.begun)"), lambda: APP.run("tab === 'deck'")
    APP.crash()
    t = time.time()
    say(wait(fresh, 20, .2) and alive()[''] == me, '正看着时网页没了：换上新的，鸣野没跟着没', alive())
    note(f'{time.time() - t:.1f} 秒换好')
    say(wait(deck, 10), '还在座舱这一边')
    leave()
    time.sleep(3)       # 界面真的收起来，比别的应用到前面晚一点
    APP.crash()
    time.sleep(4)
    say(alive()[''] == me and not wait(fresh, 1), '在后台时网页没了：鸣野还在，先不换', alive())
    open_app('')
    say(fresh() and alive()[''] == me, '再打开就是新的', alive())
    page('cluster')
    APP.crash()
    say(wait(fresh, 20, .2) and alive()[''] == me and not wait(deck, 3), '三分钟里第三次：先回到喊话那一边', alive())


def pages(q):
    """座舱几页来回换 50 次，内存不往上涨。换走的页先留着，换去喊话那边一分钟、或者界面收起来，就都拿掉"""
    for o in ('cluster', 'hud'):
        do('stop', out=o)
    q.gear('P')
    there, kept = lambda: APP.run("document.querySelectorAll('.dk iframe').length"), lambda: APP.run('DK.kept.length')
    names, slow = ('panel', 'cluster', 'hud', 'eyes', 'set'), []

    def go(name):
        """像手指那样：按下，再松开"""
        t = time.time()
        APP.run(f"(b => {{ b.dispatchEvent(new PointerEvent('pointerdown', {{bubbles: true}})); b.click(); return 1; }})(document.querySelector('[data-tab=\"deck:{name}\"]'))")
        if not wait(lambda: APP.run(f"DK.frame && DK.frame.page === '{name}' && DK.frame.className === 'on'"), 20, .05):
            say(False, f'换到 {name}', APP.run("DK.at + ' ' + (DK.frame && DK.frame.page)"))
        slow.append(time.time() - t)
        time.sleep(.5)

    def heavy():
        """收过垃圾以后，鸣野和画它网页的进程各占多少，再加上图片缓存"""
        own(f'kill -10 {alive()[""]}')
        for i in range(2):
            APP.call('HeapProfiler.collectGarbage')
            time.sleep(1)
        w = weigh()
        return w[''][0], w['/网页'][0], w['/网页'][4]
    page('panel')
    for i in range(10):
        go(names[(i + 1) % 5])
    rows, most = [heavy()], 0
    for i in range(50):
        go(names[(i + 1) % 5])
        most = max(most, there())
        if i % 10 == 9:
            rows.append(heavy())
    slow.sort()
    note(f'换一页 {slow[len(slow) // 2]:.1f} 秒，最慢 {slow[-1]:.1f} 秒')
    for k, who, much in ((0, '鸣野', 12), (1, '画网页的进程', 25)):
        l = [r[k] for r in rows]
        say(min(l[-2:]) - min(l[:2]) < much, f'换了 50 次，{who}的内存没有往上涨', l)
        note(f'{who}，每换 10 次量一回：' + '、'.join(f'{x:.0f}' for x in l) + ' MB')
    note(f'内核另外留着的图片缓存：{rows[0][2]:.0f} → {rows[-1][2]:.0f} MB')
    say(most <= 4, '最多留着三页，加上正看着的', most)
    APP.run("deckSide('talk'); 1")
    n = kept()
    time.sleep(66)
    say(n and not there(), '换去喊话那边，先留着，过一分钟都拿掉了', f'{n} → {there()}')
    note('拿掉以后：鸣野 %.0f MB，画网页的进程 %.0f MB，图片缓存 %.0f MB' % heavy())
    for x in ('panel', 'cluster', 'set'):
        page(x)
    n = kept()
    leave()
    say(n and wait(lambda: not kept() and there() <= 1, 10), '界面收起来，留着的马上拿掉，只剩正看着的那一页', f'{n} → {kept()}，{there()}')


def phone(q):
    """手机存取整个车机存储：只给正连着的那台。在车机上断开，正传着的也一起断，不留半截"""
    link = ROOT.parent / 'shared/src/com/car/talk/link'
    w = build.javac(build.fresh(build.OUT / 'phone'), [str(ROOT / 'tools/phone/Phone.java'), *(str(link / f'{n}.java') for n in ('Wire', 'Pair', 'Guard'))], ['--release', '17'])
    adb('forward', f'tcp:{PORT["phone"]}', 'tcp:18288')
    p = subprocess.Popen([build.java('java'), '-Dstdout.encoding=UTF-8', '-cp', w, 'Phone', str(PORT['phone'])], stdin=subprocess.PIPE, stdout=subprocess.PIPE, encoding='utf-8')

    def ask(*a):
        p.stdin.write(' '.join(map(str, a)) + '\n')
        p.stdin.flush()
    hear = lambda *a: (a and ask(*a), p.stdout.readline().strip())[1]
    mine = lambda: [(x['name'], x['size']) for x in do('files', do='list', root='disk', path='Download')['items'] if 'smoke' in x['name']]
    peer = lambda: api('state')['phone']['peer']
    try:
        for who in ('乙', '甲'):
            ask(who, 'main')
            say(wait(lambda: api('state')['phone']['ask'], 15), f'手机{who}来配对，车机上问了')
            api('phone', op='allow')
            say('"t":"hi"' in hear() and peer() == who, f'允许了，手机{who}连上了', peer())
            if who == '乙':
                api('phone', op='kick')
                wait(lambda: not peer(), 5)
        r = hear('甲', 'put', 'Download/smoke-phone.bin', 2, 0)
        say('"ok":true' in r and mine() == [('smoke-phone.bin', 2 << 20)], '正连着的手机，能往车机里存', f'{r} {mine()}')
        r = hear('甲', 'get', 'Download/smoke-phone.bin')
        say(r == f'收到 {2 << 20}', '也能取', r)
        r = hear('乙', 'get', 'Download/smoke-phone.bin')
        say('没有连着' in r, '配对过、但没连着的那台，取不到', r)
        r = hear('乙', 'put', 'Download/smoke-other.bin', 1, 0)
        say('没有连着' in r, '也存不进去', r)
        ask('甲', 'put', 'Download/smoke-half.bin', 20, 20)
        say(wait(lambda: any('half' in n for n, _ in mine()), 8, .2), '大文件正在传')
        t = time.time()
        api('phone', op='kick')
        r = hear()
        say(r.startswith('断了') and time.time() - t < 5, '在车机上点断开，正传着的马上断', f'{r} {time.time() - t:.1f} 秒')
        say(wait(lambda: mine() == [('smoke-phone.bin', 2 << 20)], 5), '传到一半的没有留下', mine())
        r = hear('甲', 'get', 'Download/smoke-phone.bin')
        say('没有连着' in r, '断开以后，它也取不到了', r)
    finally:
        p.kill()
        do('files', do='delete', root='disk', paths=['Download/' + n for n, _ in mine()])


# ---------------------------------------------------------------- 重启


def boot(q):
    """车机重启：没人碰应用，仪表自己亮起来，数据也接上"""
    q.gear('P')
    do('auto', on=True)     # 前面锁过屏的话，它跟着关了
    cast()
    plain()
    turn(False)
    # 稳定用过两次的屏，两分钟内断电才不上锁。这里把账补上，不用真等
    f = 'files/cockpit/settings.json'
    s = json.loads(own(f'cat {f}'))
    s['good.cluster'] = 3
    own(f'echo {base64.b64encode(json.dumps(s).encode()).decode()} | base64 -d > {f}')
    turn(True)
    page('cluster')
    say(wait(lambda: out('cluster')['state'] == 'on', 40, .5), '关掉仪表盘再打开，仪表自己投回去', out('cluster'))
    sh('sync')
    adb('reboot')
    time.sleep(10)
    print(subprocess.run([sys.executable, ROOT / 'tools/emu.py', 'start', '--wait', '240'], capture_output=True, encoding='utf-8', errors='replace', env=dict(ENV, PYTHONUTF8='1')).stdout.strip())
    t = time.time()
    # 用着用着重启的，应用会多等一会儿：启动一分钟后才投
    say(wait(lambda: ':cluster' in alive() and rich(pixels('cluster')), 150, 2), '重启后没人碰，仪表自己投上', alive())
    note(f'屏接上后 {time.time() - t:.0f} 秒投上，开机 {float(sh("cat /proc/uptime").split()[0]):.0f} 秒')
    say('BoardActivity' not in front(), '没有自己打开界面', front())
    say(wait(lambda: DIAL.run("Live.get('gear')") == 'P', 40), '实车数据也接上了', DIAL.run("JSON.stringify([Live.get('gear'), Live.get('speed')])"))
    time.sleep(2)
    look('开机自动投')
    open_app()
    do('stop', out='cluster')


# ---------------------------------------------------------------- 放着跑


def drawers():
    """画网页的那几个进程，系统另外起的：{哪个进程的网页: 进程号}"""
    r = {}
    for b in sh(f'dumpsys activity services {CAR}').split('* ServiceRecord{')[1:]:
        pid, host = re.search(r'app=ProcessRecord\{\w+ (\d+):', b), re.search(rf'AppBindRecord\{{\w+ ProcessRecord\{{\w+ \d+:{CAR}([:\w]*)/', b)
        if 'SandboxedProcessService' in b.split('\n')[0] and pid and host:
            r[host[1] + '/网页'] = pid[1]
    return r


def weigh():
    """各进程现在占的：{进程: (内存 MB, 线程, 打开的文件, 处理器用过几秒, 图片缓存 MB)}。
    画网页的进程里，内核自己留着的图片缓存单算：能到一百多兆，系统内存一紧就全还，不是漏。它打开了几个文件不让看，记成 0"""
    r = {}
    for who, pid in {**alive(), **drawers()}.items():
        x = sh(f'dumpsys meminfo {pid} | grep -E "^ *(TOTAL|Ashmem) "; grep Threads /proc/{pid}/status; cut -d" " -f14,15 /proc/{pid}/stat; run-as {CAR} --user {ME} ls /proc/{pid}/fd 2>/dev/null | wc -l')
        l, g = x.split('\n'), lambda k: int((re.search(rf'\b{k}:?\s+(\d+)', x) or [0, 0])[1])
        if g('TOTAL') and g('Threads'):
            held = g('Ashmem') if '网页' in who else 0
            r[who] = ((g('TOTAL') - held) / 1024, g('Threads'), int(l[-1]), sum(map(int, l[-2].split())) / 100, held / 1024)
    return r


def called(who):
    return who if who[:1] == ':' else '鸣野' + who


def soak(q, minutes=30):
    """投着两块屏、数据在走，座舱的页面开着一半时间，再退到后台一半时间。涨个不停的就是漏"""
    cast()
    cast('hud')
    plain()
    do('demo', on=True)
    page('panel')
    time.sleep(20)
    rows, t0 = [], time.time()
    with open(OUT / 'soak.csv', 'w', encoding='utf-8', newline='\n') as f:
        f.write('分钟,在哪,进程,内存MB,线程,打开的文件,处理器秒,图片缓存MB\n')
        for i in range(minutes + 1):
            time.sleep(max(0, t0 + i * 60 - time.time()))
            where = '前台' if i <= minutes // 2 else '后台'
            w = weigh()
            rows.append((i, where, w))
            for k, v in w.items():
                f.write(f'{i},{where},{called(k)},{v[0]:.1f},{v[1]},{v[2]},{v[3]:.1f},{v[4]:.1f}\n')
            f.flush()
            note(f'{i} 分钟 {where}　' + '　'.join(f'{called(k)} {v[0]:.0f}{f"+{v[4]:.0f}" if v[4] else ""}MB {v[1]}线程 {v[2]}文件' for k, v in w.items()))
            if i == minutes // 2:
                # 退到后台时演示数据会自己停，换成假的 QNX 一直报着车速
                leave()
                q.gear('D')
                q.road = True
    q.road = False
    q.gear('P')
    q.say('speed', 0)
    for where in ('前台', '后台'):
        # 头几分钟还在装东西，不算
        part = [(i, w) for i, h, w in rows if h == where][4:]
        for who in ('', ':cockpit', ':cluster', ':hud', '/网页', ':cluster/网页', ':hud/网页'):
            l = [(i, w[who]) for i, w in part if who in w]
            if len(l) < 5:
                say(False, f'{where}：{called(who)} 一直在', len(l))
                continue
            name, n = called(who), len(l)
            mx = sum(i for i, _ in l) / n
            up = [sum((i - mx) * (v[k] - sum(x[k] for _, x in l) / n) for i, v in l) / sum((i - mx) ** 2 for i, _ in l) for k in range(3)]
            cpu = (l[-1][1][3] - l[0][1][3]) / (l[-1][0] - l[0][0]) / 60 * 100
            say(up[0] < 1 and up[1] < .3 and up[2] < .5, f'{where}：{name} 没有一直涨', f'每分钟 内存 {up[0]:+.2f} MB，线程 {up[1]:+.2f}，文件 {up[2]:+.2f}')
            note(f'{where} {name}：内存 {l[0][1][0]:.0f} → {l[-1][1][0]:.0f} MB（每分钟 {up[0]:+.2f}），线程 {l[0][1][1]} → {l[-1][1][1]}，文件 {l[0][1][2]} → {l[-1][1][2]}，处理器 {cpu:.0f}%' + (f'，图片缓存 {l[0][1][4]:.0f} → {l[-1][1][4]:.0f} MB' if '网页' in who else ''))
    open_app()


# ---------------------------------------------------------------- 开头和结尾

PARTS = {f.__name__: f for f in (heat, media, motion, charge, music, navi, can, feeder, why, ring, cams, ball, howl, capture, gone, crash, pages, phone, boot)}


def ready(apk):
    """装好，给好权限，走完第一次打开，打开仪表盘"""
    global ME
    ME = sh('am get-current-user') or '0'
    note(f'安卓 {sh("getprop ro.build.version.release")}，当前用户 {ME}，副屏 {ask("list").decode().split(chr(10))[:-1]}')
    sh(f'settings put global verifier_verify_adb_installs 0; settings put global package_verifier_enable 0; am force-stop {CAR}')
    for f, pkg in ((ROOT / 'dist/prop-hvac.apk', HVAC), (ROOT / 'dist/prop-stage.apk', PROPS), *([(apk, CAR)] if apk != '-' else [])):
        adb('uninstall', pkg)
        r = adb('install', '-g', f, timeout=180)
        if 'Success' not in r:
            raise SystemExit(f'装不上 {f}：{r[-600:]}')
    if apk == '-':
        sh(f'pm clear --user {ME} {CAR}')
    # 数据清空以后权限也没了，要的都再给一遍
    risky = set(re.findall(r'permission:(\S+)', sh('pm list permissions -g -d')))
    for pkg in (HVAC, PROPS, CAR):
        sh(f'appops set --user {ME} {pkg} SYSTEM_ALERT_WINDOW allow; ' + '; '.join(f'pm grant --user {ME} {pkg} {p}' for p in risky & set(re.findall(r'[\w.]+\.[A-Z_]+', sh(f'dumpsys package {pkg}')))))
    if 'DEBUGGABLE' not in sh(f'dumpsys package {CAR} | grep flags='):
        raise SystemExit('要一个能调试的车机包')
    sh('svc wifi enable; logcat -G 8M; logcat -c; input keyevent 224')
    if not open_app(''):
        raise SystemExit('鸣野打不开：' + sh('logcat -d -b crash -t 60'))
    key = lambda t: APP.run(f"(l => {{ if (l[0]) l[0].click(); return !!l[0]; }})([].filter.call(document.querySelectorAll('button,.btn'), e => e.textContent.trim() === '{t}' && e.offsetParent))")
    for i in range(8):
        if not key('知道了') and not key('跳过') and i > 3:
            break
        time.sleep(.9)
    say(turn(True) and page('cluster'), '仪表盘打开了', APP.run('JSON.stringify(S.deck)'))
    if not state()['qnx']:
        do('qnxlink', on=True)
    plain()


def clean():
    """没有闪退、没有卡死"""
    l, a = sh('logcat -d -b crash'), sh(f'logcat -d | grep "ANR in {CAR}"', 90)
    (OUT / 'crash.txt').write_text(l, encoding='utf-8')
    (OUT / 'logcat.txt').write_text(sh('logcat -d', 90), encoding='utf-8')
    (OUT / 'box.jsonl').write_text(own('cat files/cockpit/logs/*'), encoding='utf-8')
    k = l.find(CAR)
    say(k < 0, '没有闪退', l[max(0, k - 300):k + 1500])
    say(not a, '没有卡死', a[:600])


def main():
    global FROM
    if len(sys.argv) < 2 or sys.argv[1] in ('-h', '--help'):
        sys.exit(__doc__)
    apk, want = sys.argv[1], sys.argv[2:] or list(PARTS)
    OUT.mkdir(parents=True, exist_ok=True)
    ports()
    q, took = Qnx(), []
    try:
        ready(apk)
        for k in want:
            note(f'—— {k}')
            FROM, t, n = int(sh('date +%s')) * 1000, time.time(), len(bad)
            try:
                # 上一样可能停在别处：没人看、也没投屏的时候，座舱自己会退
                open_app()
                (soak if k == 'soak' else PARTS[k])(q)
            except Exception:
                say(False, f'{k}：没做完', traceback.format_exc()[-1500:])
                look(f'没做完-{k}', 'center')
                open_app()
            took.append(f'{k} {time.time() - t:.0f} 秒' + ('' if len(bad) == n else f'，{len(bad) - n} 项没过'))
        clean()
    finally:
        q.p.kill()
    print('；'.join(took))
    print('全部通过' if not bad else f'{len(bad)} 项没过：' + '；'.join(bad))
    return 1 if bad else 0


if __name__ == '__main__':
    if hasattr(sys.stdout, 'reconfigure'):
        sys.stdout.reconfigure(encoding='utf-8', errors='replace')
    sys.exit(main())
