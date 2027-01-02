#!/usr/bin/env python3
"""在车机模拟器里把座舱一样一样走一遍。空调、播放器、高德是 test/props 里的假应用，车上的日志、总线、摄像头从电脑上假的 QNX 来，和实车走同一条路。
开关仪表盘、进程坏了自己回来、换新版这些，tools/smoke-cockpit.js 已经看过，这里没有。

  python cockpit/tools/smoke.py 车机.apk              全部，除了 soak
  python cockpit/tools/smoke.py 车机.apk heat ring    只看这几样：heat media motion charge music navi can feeder why ring lamp lull strip cams jam
                                                      ball howl capture gone crash freeze rough long pages setup phone phoneeye boot
  python cockpit/tools/smoke.py 车机.apk soak         投着两块屏放 33 分钟，一分钟记一次内存、线程、打开的文件、处理器，看有没有漏
  python cockpit/tools/smoke.py - heat                不重装，用模拟器里已经有的，数据清空重来

先备好：
  python cockpit/tools/build.py sim        要用别处打好的，设 SIM=那个 jar
  python cockpit/tools/build.py prop hvac stage
  python cockpit/tools/emu.py start --mem 2048
  能调试的车机包：清单的 <application 后面加上 android:debuggable="true" 再打。不能调试的看不到仪表那一页，也读不到座舱的日志
  phoneeye 还要手机端：清单也加上那一句，先打手机端再打车机端，它就在车机包里
  jam 要能 root 的安卓 9 模拟器（普通的手机镜像，屏设成 2880×1080、密度 160；加上 -feature GLESDynamicVersion 才问得了显卡画完没有），别的跳过它：
  自己开好，adb root，设 EMU=emulator-端口，再 python cockpit/tools/emu.py screens tank400
模拟器里原来装着的鸣野会被卸掉。截图和日志在 cockpit/out/smoke/ 里，不进仓库。
"""
import base64
import contextlib
import html
import io
import json
import math
import os
import re
import socket
import struct
import subprocess
import sys
import tempfile
import threading
import time
import traceback
import urllib.request
import wave
import zipfile

import build
import emu

ROOT = build.ROOT
OUT = ROOT / 'out/smoke'
ADB, SERIAL, ENV = str(emu.ADB), emu.SERIAL, dict(emu.ENV, MSYS_NO_PATHCONV='1')
CAR, TEL, HVAC, PROPS = 'com.car.talk', 'com.car.talk.phone', 'com.gwm.app.hvac', 'com.cockpitlab.props'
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
    """挑六个端口：2300 到 2399 里用得了的。Windows 会自己占掉整段整段的，每次开机都不一样。上次留下的转发先收掉"""
    for p in re.findall(rf'{SERIAL} tcp:(23\d\d) ', adb('forward', '--list')):
        adb('forward', '--remove', f'tcp:{p}')
    free = [p for p in range(2300, 2400) if not taken(p)]
    if len(free) < 6:
        raise SystemExit('2300 到 2399 里没有六个能用的端口')
    PORT.update(zip(('', ':cluster', ':hud', 'phone', TEL), free))
    emu.SCREENS = free[5]


def own(cmd, timeout=60):
    """用应用自己的身份，在它自己的文件夹里办"""
    return sh(f"run-as {CAR} --user {ME} sh -c '{cmd}'", timeout)


def alive(app=CAR):
    """在跑的几个进程：{'' 鸣野自己、':cockpit'、':cluster'、':hud': 进程号}"""
    return {n[len(app):]: p for p, n in re.findall(rf'(\d+) ({app}\S*)', sh('ps -A -o PID,NAME')) if re.match('$|:', n[len(app):])}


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
        (w, h), d = (480, 240) if screen == 'hud' else (1920, 720), ask('raw ' + screen)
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
    def __init__(self, who, app=CAR):
        self.who, self.app, self.s, self.n = who, app, None, 0

    def link(self):
        pid, port = alive(self.app).get(self.who), PORT[self.who if self.app == CAR else self.app]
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
        raise Lost(f'{self.who or ("鸣野" if self.app == CAR else "手机 App ")}的网页接不上：{why}')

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

    def part(self):
        """断开调试口。接着的时候，浏览器自己也不让屏幕熄"""
        if self.s:
            self.f.close()
            self.s.close()
            self.s = None

    def crash(self):
        """把画它的那个进程弄没"""
        self.run('window.old = 1')
        try:
            self.call('Page.crash')
        except OSError:
            self.s = None


APP, DIAL, HUD, PHONE = Page(''), Page(':cluster'), Page(':hud'), Page('', TEL)


def done(js):
    """等这个 Promise，返回它给的东西。说不行就抛 Refused"""
    r = json.loads(APP.run(f'({js}).then(r => JSON.stringify(r || {{}}), e => JSON.stringify({{error: String(e && e.message || e)}}))'))
    if r.get('error'):
        raise Refused(r['error'])
    return r


def do(act, **kw):
    """让座舱办一件事"""
    return done(f'deckAsk({json.dumps(dict(kw, act=act), ensure_ascii=False)})')


def api(path, /, **kw):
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


def past(p):
    """第一次打开的声明、引导，都点过去"""
    key = lambda t: p.run(f"(l => {{ if (l[0]) l[0].click(); return !!l[0]; }})([].filter.call(document.querySelectorAll('button,.btn'), e => e.textContent.trim() === '{t}' && e.offsetParent))")
    for i in range(8):
        if not key('知道了') and not key('跳过') and i > 3:
            break
        time.sleep(.9)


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


def logs(tag='', t='', at=False):
    """座舱自己记的话，从这一样开始算。只要这个标签的、带这几个字的。at 是连同什么时候：[(毫秒, 话)]"""
    got = []
    for l in own('cat files/cockpit/logs/*').split('\n'):
        try:
            x = json.loads(l)
        except ValueError:
            continue
        if x.get('t', 0) >= FROM and tag in ('', x.get('tag')) and t in x.get('msg', ''):
            got.append((x['t'], x['msg']) if at else x['msg'])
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
        self.log, self.side, self.road, self.lag = OUT / 'qnx.txt', '', False, 0
        self.start()
        threading.Thread(target=self.blink, daemon=True).start()

    def start(self):
        # 四路画面从这四个端口送。电脑上的环视测试也用它们，等它用完
        if not wait(lambda: not [p for p in range(46001, 46005) if taken(p, socket.SOCK_DGRAM)], 120, 2):
            raise SystemExit('UDP 端口 46001 到 46004 有人占着')
        f = open(self.log, 'wb')
        self.p = subprocess.Popen([build.java('java'), '-Xmx200m', '-Dfile.encoding=UTF-8', '-Dstdout.encoding=UTF-8', '-Djava.awt.headless=true', '-cp', os.environ.get('SIM') or str(ROOT / 'dist/cockpit-sim.jar'),
                                   'com.cockpitlab.sim.FakeQnx'], stdin=subprocess.PIPE, stdout=f, stderr=f)
        time.sleep(2)
        if self.p.poll() is not None:
            raise SystemExit('假的 QNX 没起来：' + self.log.read_text(encoding='utf-8', errors='replace')[-600:])

    def stop(self):
        self.p.kill()
        self.p.wait()

    def say(self, k, v):
        try:
            self.p.stdin.write(f'{k} {v}\n'.encode())
            self.p.stdin.flush()
        except OSError:
            pass        # 正停着

    def blink(self):
        on = n = 0
        while True:
            time.sleep(.36)
            on, n = 1 - on, n + 1
            for k in ('turnL', 'turnR'):
                self.say(k, on if self.side in (k, 'both') else 0)
                # 双闪时两边的灯是一前一后报上来的，实车录像里差 4 到 23 毫秒
                time.sleep(self.lag)
            if self.road:
                v = 50 + 40 * abs(n % 200 / 100 - 1)
                self.say('speed', round(v, 1))
                self.say('rpm', round(900 + v * 22))

    def gear(self, g):
        self.say('lever', {'P': 0, 'D': 5, 'N': 6, 'R': 7}[g])

    def turn(self, side):
        self.side = {'左': 'turnL', '右': 'turnR', '双闪': 'both', '': ''}[side]

    def filming(self):
        """仪表系统里正开着几路录像"""
        l = re.findall('正在录：(.*)', self.log.read_text(encoding='utf-8', errors='replace'))
        return l[-1].strip() if l and '没有' not in l[-1] else ''

    def sins(self):
        """它数着的、应用不该做的事：{哪一样: 几次}"""
        l = re.findall('记数：(.*)', self.log.read_text(encoding='utf-8', errors='replace'))
        return {k: int(n) for k, n in re.findall(r'([^，]+) (\d+)', l[-1])} if l else {}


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
# 录像程序没了，崩的、停掉的都一样，这么多秒以后位子才空出来
EMPTY = 18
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


def crew(q):
    """这一样里，四路录像程序开和停的先后。它们有脾气：最早开的那一路一停，别的全停住，所以它要最后停；一起开容易崩，所以上一路来了画面才开下一路；
    有停住的还在那边，这时候开新的，以后哪一路都开不成"""
    run, sick, last, risk, bad, n = [], [], 0, [], [], 0
    for t, m in logs('环视', at=True):
        # 应用突然没了以后，头一件事是看清楚谁还在跑、谁先开的
        if l := re.match('还在跑的：第 (.*?) 路', m):
            run, sick = l[1].split('、'), []
        elif m == '我们开的都不在跑了':
            run, sick = [], []
        if not (x := re.match(r'第 (\d) 路：(已请它录|已停掉|本来就没在跑|程序已经没了|画面断了)', m)):
            continue
        i, what = x.groups()
        if what == '画面断了':
            sick += [i] if i in run and i not in sick else []
            continue
        if what == '已请它录':
            # 假的那一头，开了 0.7 秒才有第一个包
            if run and t - last < 700:
                bad.append(f'第 {run[-1]} 路开了 {t - last} 毫秒，就开第 {i} 路')
            # 停住的可能自己又好了，日志里不写。没好的话，新开的这一路一声不响就退
            last, n, risk, sick = t, n + 1, [i, t, sick], []
        elif what == '已停掉' and run[:1] == [i] and len(run) > 1:
            bad.append(f'第 {i} 路最早开，却先停了，那时还有 {run[1:]}')
        elif what == '程序已经没了' and risk and risk[0] == i and risk[2] and t - risk[1] < 15000:
            bad.append(f'第 {risk[2]} 路停住了还没停掉，就开第 {i} 路，没开成')
        run, sick = [k for k in run if k != i] + ([i] if what == '已请它录' else []), [k for k in sick if k != i]
    if n:
        say(not bad, f'四路录像程序开了 {n} 次：上一路有了画面才开下一路，最早开的最后停，停住的还在时不开新的', bad)
        sin = q.sins()
        if sin:
            say(not any(sin.values()), '假的仪表系统那边数着的，都是 0：' + '，'.join(sin), sin)


def tiles():
    """影像页上的几格：{哪一路: (写着什么, 左, 上, 右, 下)}，屏上的像素"""
    at = inner('BoardActivity')
    l = json.loads(APP.run("""JSON.stringify((() => { const o = DK.frame.getBoundingClientRect(), k = devicePixelRatio;
        return [].map.call(DK.frame.contentDocument.querySelectorAll('.cam'), e => { const b = e.getBoundingClientRect();
            return [e.dataset.v, e.firstChild.textContent, (o.left + b.left) * k, (o.top + b.top) * k, (o.left + b.right) * k, (o.top + b.bottom) * k]; }); })())"""))
    return {x[0]: (x[1], at[0] + x[2], at[1] + x[3], at[0] + x[4], at[1] + x[5]) for x in l}


def still(sec=25):
    """把处理器全占满，盯着影像页这么多秒：{哪一路: 最久几秒没动过}，还有看了几次"""
    n = int(sh('grep -c ^processor /proc/cpuinfo'))
    busy = subprocess.Popen([ADB, '-s', SERIAL, 'shell', f'for i in {" ".join(map(str, range(n)))}; do timeout {sec + 2} sh -c "while :; do :; done" & done; wait'], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, stdin=subprocess.DEVNULL, env=ENV)
    time.sleep(2)
    l, was, most, t, k = tiles(), {}, {}, time.time(), 0
    while time.time() - t < sec:
        s, now, k = snap(), time.time(), k + 1
        for i, x in l.items():
            d = dots(s, x[1:], 6)
            if i not in was or apart(was[i][0], d, 10) > .01:
                was[i] = d, now
            most[i] = round(max(most.get(i, 0), now - was[i][1]), 1)
    busy.wait()
    return most, k


def inner(name, what='content'):
    """一个页面除去系统栏，自己能画的那一块：左上右下。整屏时 content 还是原来那么大，要看 visible"""
    b = next((b for b in sh('dumpsys window windows').split('Window #') if f'.{name}}}' in b.split('\n')[0]), '')
    m = re.search(rf'\b{what}=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]', b)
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
    say(wait(shown, 90, .3), '影像页上四路都有画面', tiles())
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
    say(wait(lambda: all(runs()[k]['live'] for k in ('left', 'right')), 70), '开着车，左右两路先热着', runs())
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


def lamp(q):
    """打转向的小窗：多快有画面，靠在哪，盖没盖住别的，打双闪弹不弹"""
    opts = lambda **k: do('camSet', set=k)
    at = lambda title: next((x[1:] for x in windows() if x[0] == title), None)

    def blink(name, f, sec=8):
        """打一边，等到 f，再回正，等小窗收掉。问得太勤会拖慢它"""
        q.turn(name)
        r = wait(f, sec, .2)
        q.turn('')
        wait(lambda: not windows(), 6, .1)
        time.sleep(1)
        return r
    around(q)
    # 顺利打开过一次，左右两路才会先热着
    page('eyes')
    say(wait(lambda: len(tiles()) == 4 and not any(x[0] for x in tiles().values()), 90, .3), '影像页四路都有画面', tiles())
    do('camSure')
    cast()
    opts(turn=True, turnAt='both', turnKeep=0, turnPos='side', turnSize=1)
    leave()
    q.gear('D')
    q.say('speed', 30)
    say(wait(lambda: all(runs()[k]['live'] for k in ('left', 'right')), 70), '开着车，左右两路先热着', runs())
    time.sleep(12)

    # ---------------------------------------------------------------- 多快
    def took(how):
        """{哪一块: 从灯亮起来到有画面，几毫秒}"""
        o = {}
        for x in logs('小窗'):
            m = re.match(r'(中控|仪表)的转向小窗等了 (\d+) 毫秒有画面，(.*)', x)
            if m and how in m[3]:
                o.setdefault(m[1], []).append(int(m[2]))
        return o
    mid = lambda l: sorted(l)[len(l) // 2]
    for i in range(20):
        blink('左右'[i % 2], lambda: [len(x) for x in took('').values()] == [i + 1, i + 1])
    l = took('早就开着')
    for k, x in l.items():
        note(f'{k}，摄像头开着的时候打转向，灯亮到有画面：一半不到 {mid(x)} 毫秒，最慢 {max(x)}。{x}')
    say(len(l) == 2 and all(len(x) == 20 for x in l.values()), '左右各十次，中控和仪表次次都有画面', f'{l} {took("现开")}')
    say(all(mid(x) < 600 for x in l.values()), '一多半 0.6 秒内就有画面', l)
    for i in range(3):
        opts(ring=False)
        wait(lambda: not q.filming(), 40, .5)
        time.sleep(EMPTY)
        opts(ring=True)
        wait(lambda: state()['cams']['ring']['on'], 20, .1)
        # 关掉环视，小窗也跟着关了
        opts(turn=True)
        blink('左右'[i % 2], lambda: [len(x) for x in took('现开').values()] == [i + 1, i + 1], 20)
    l = took('现开')
    note(f'摄像头现开的，灯亮到有画面：{l}')
    say(len(l) == 2 and all(len(x) == 3 for x in l.values()), '现开的三次，也都有画面', l)
    # 刚全停了就打转向：要等位子空出来，等的时候小窗里写着为什么
    opts(ring=False)
    wait(lambda: not q.filming(), 40, .5)
    opts(ring=True)
    wait(lambda: state()['cams']['ring']['on'], 20, .1)
    opts(turn=True)
    say(blink('左', lambda: [len(x) for x in took('现开').values()] == [4, 4], EMPTY + 15), '刚全停了就打转向，等位子空出来，也有画面', took('现开'))
    note(f'刚停就打转向，灯亮到有画面：{ {k: x[-1] for k, x in took("现开").items()} }')
    wait(lambda: all(runs()[k]['live'] for k in ('left', 'right')), 70)

    # ---------------------------------------------------------------- 靠在哪
    for pos in ('side', 'mid'):
        for z in range(3):
            opts(turnPos=pos, turnSize=z)
            for name in '左右':
                def both():
                    c, d = at(SIDE), at(DASH)
                    return c and d and rich(pixels('cluster', d)) and (c, d)
                q.turn(name)
                r = wait(both, 8, .1)
                time.sleep(.5)
                look(f'转向-{pos}{z}{name}')
                look(f'转向-{pos}{z}{name}-中控', 'center')
                q.turn('')
                wait(lambda: not windows(), 6, .1)
                if not say(r, f'{pos} {z} {name}：两个小窗都有', r):
                    continue
                c, d = r
                note(f'{pos} {z} {name}：仪表上 {d}，中控上 {c}')
                if pos == 'side':
                    say(d[0] == 150 and c[0] < 100 if name == '左' else d[2] == 1756, f'大小 {z}，{name}转靠最{name}边', r)
                    # 最大的那种会伸进中间一点，只在那里没放摄像头的时候
                    say(z == 2 or d[2] <= 612 or d[0] >= 1302, f'大小 {z}，{name}转不进仪表中间那一块', d)

    # ---------------------------------------------------------------- 别处已经放着摄像头
    opts(turnPos='side', turnSize=2)
    do('web', set={'cluster': 'cams'})
    wait(lambda: SKY['left'](*sky('cluster', (612, 130, 952, 356))), 30)
    for name in '左右':
        q.turn(name)
        d = wait(lambda: at(DASH), 8, .1)
        time.sleep(1.5)
        look(f'转向-仪表放着摄像头{name}')
        q.turn('')
        wait(lambda: not windows(), 6, .1)
        say(d and (d[2] <= 612 or d[0] >= 1302), f'仪表上放着摄像头，最大的小窗{name}转也不盖住它', d)
    plain()
    opts(turnSize=1)
    open_app('eyes')
    say(wait(lambda: len(tiles()) == 4 and not any(x[0] for x in tiles().values()), 90, .3), '影像页四路都有画面', tiles())
    page('eyes')

    def pops(name, sec=3):
        """打一边，这几秒里中控和仪表各弹没弹"""
        q.turn(name)
        t, got = time.time(), set()
        while time.time() - t < sec:
            got |= {x[0] for x in windows()}
        look(f'转向-影像页{name}', 'center')
        q.turn('')
        wait(lambda: not windows(), 6, .1)
        return got
    for name in '左右':
        got = pops(name)
        say(SIDE not in got and DASH in got, f'中控正看着影像页，打{name}转：中控不弹，仪表照弹', got)
    APP.run(f"DK.frame.contentDocument.querySelector('.cam[data-v={SEATS['right']}]').click()")
    say(wait(lambda: len(tiles()) == 1, 5), '影像页只看右边那一路', tiles())
    say(SIDE in pops('左'), '页上没有左边的画面，打左转就弹')
    say(SIDE not in pops('右'), '右边正放大着，打右转不弹')
    APP.run("DK.frame.contentDocument.querySelector('.cam').click()")
    wait(lambda: len(tiles()) == 4, 5)
    do('camTry', side='left')
    say(wait(lambda: at(SIDE), 6, .1), '点“试一下”，看着影像页也弹', windows())
    say(wait(lambda: not windows(), 14, .2), '八秒后自己收', windows())

    # ---------------------------------------------------------------- 双闪
    page('cluster')
    leave()
    q.lag = .02
    for i, sec in enumerate((10, 3.2, 3.4, 3.6, 3.8)):
        got = set()
        q.turn('双闪')
        t = time.time()
        while time.time() - t < sec + 2:
            if time.time() - t > sec:
                q.turn('')
            got |= {x[0] for x in windows()}
        say(not got, f'打双闪 {sec} 秒再关，没有弹小窗', got)
    q.lag = 0
    opts(turn=False)
    opts(ring=False)
    wait(lambda: not q.filming(), 40, .5)
    do('stop', out='cluster')
    q.gear('P')
    q.say('speed', 0)
    open_app()


def strip(q):
    """仪表上的转向小窗压住了车速，就在小窗上沿补一条：数跟着变，没压住的没有，回正就收"""
    opts = lambda **k: do('camSet', set=k)
    at = lambda: next((x[1:] for x in windows() if x[0] == DASH), None)
    bar = lambda: json.loads(DIAL.run("JSON.stringify((e => e && e.style.display !== 'none' ? [e.style.left, e.style.top, e.offsetWidth || e.width, e.offsetHeight || e.height].map(x => parseInt(x)) : null)(document.querySelector('.kmh')))"))
    around(q)
    page('eyes')
    say(wait(lambda: len(tiles()) == 4 and not any(x[0] for x in tiles().values()), 60, .3), '影像页四路都有画面', tiles())
    do('camSure')
    plain()
    cast()
    opts(turn=True, turnAt='cluster', turnKeep=0, turnPos='side', turnSize=1)
    leave()
    q.gear('D')
    q.say('speed', 83)
    say(wait(lambda: all(runs()[k]['live'] for k in ('left', 'right')), 40), '开着车，左右两路先热着', runs())
    time.sleep(8)
    ink = lambda b: pixels('cluster', (b[0], b[1], b[0] + b[2], b[1] + b[3]))
    for look_, what, sides in (({'cluster': '', 'theme': 'titan'}, '泰坦', '左'), ({'cluster': '', 'theme': 'offroad'}, '越野', '右'), ({'cluster': 'music'}, '音乐歌词', '右')):
        do('web', set=look_)
        time.sleep(4)
        for name in '左右':
            q.say('speed', 83)
            q.turn(name)
            w = wait(at, 8, .05)
            b = wait(bar, 1.5, .05)
            time.sleep(1.2)
            look(f'车速条-{what}-{name}')
            if name not in sides:
                say(w and not b and not bar(), f'{what}，打{name}转：车速没压住，不补', f'{w} {b}')
            elif say(w and b, f'{what}，打{name}转：小窗上沿补了一条车速', f'{w} {b}'):
                say(abs(w[0] - b[0]) < 3 and abs(b[0] + b[2] - w[2]) < 3 and 0 <= w[1] - b[1] - b[3] < 10, '它贴着小窗上沿，和小窗一样宽', f'小窗 {w}，条 {b}')
                one = ink(b)
                q.say('speed', 107)
                time.sleep(1)
                say(apart(one, ink(b), 40) > .02, '车速变了，条上的数跟着变', apart(one, ink(b), 40))
                look(f'车速条-{what}-{name}-107')
            q.turn('')
            t = time.time()
            shut = wait(lambda: not bar(), 5, .03)
            t = time.time() - t
            say(shut and t < 1.5, f'{what}，{name}转回正：{t:.1f} 秒后没有了' if b else f'{what}，{name}转回正', f'{t:.1f} {bar()} {windows()}')
            wait(lambda: not windows(), 6, .1)
            time.sleep(1)
    plain()
    opts(turn=False, turnAt='both')
    opts(ring=False)
    do('stop', out='cluster')
    q.gear('P')
    q.say('speed', 0)
    open_app()


def why(q):
    """没有画面时说清卡在哪；要先敲门的防火墙；应用突然没了，下次启动收拾干净。以前来过画面的就不敲门了，所以排在别的环视前面"""
    words = lambda: [x[0] for x in tiles().values()]
    fine = lambda: len(words()) == 4 and not any(words())
    # “刚停，要等十几秒”是还没轮到开，不是原因
    told = lambda: any(x and '正在' not in x and '要等' not in x for x in words())

    def again(k, v):
        """关掉环视，换一种毛病，再打开来看"""
        do('camSet', set={'ring': False})
        wait(lambda: not q.filming(), 40, .5)
        q.say(k, v)
        around(q)
        page('eyes')
    again('camWall', 2)
    say(wait(told, 90), '防火墙一直挡着：写了原因', words())
    note('格子里写的：' + '；'.join(sorted(set(words()))))
    again('camWall', 1)
    t = time.time()
    say(wait(fine, 180, 1), '防火墙要先敲门：敲过就有画面', words())
    note(f'{time.time() - t:.0f} 秒后四路都有了。' + '；'.join(logs('环视', '敲过门以后画面才来')[-1:]))
    q.say('camWall', 0)
    again('camQuit', 1)
    say(wait(told, 90), '录像程序自己退出：写了原因', words())
    note('格子里写的：' + '；'.join(sorted(set(words()))))
    say(logs('环视', 'input is busy'), '它说的那句话记进了日志', logs('环视')[-6:])
    q.say('camQuit', 0)
    say(wait(fine, 180, 1), '好了自己回来', words())

    # 登录一断，录像程序有的跟着没，有的留着。这里看留着的
    q.say('camHardy', 1)
    was = q.filming()
    sh(f'am force-stop {CAR}')
    time.sleep(3)
    say(len(was.split()) == 4 and q.filming() == was, '应用突然没了，四路录像程序还在跑', f'{was} → {q.filming()}')
    global FROM
    FROM = int(sh('date +%s')) * 1000
    open_app()
    say(wait(lambda: len([x for x in logs('环视') if '已停掉' in x]) >= len(was.split()), 90, 1), '下次启动，把上次留下的录像程序停掉', f'{was}：{logs("环视")[-8:]}')
    q.say('camHardy', 0)
    do('camSet', set={'ring': False})
    wait(lambda: not q.filming(), 40, .5)


def lull(q):
    """录像程序刚没的十几秒，谁也不开视频解码器：两路录着、仪表的背景正动着，应用突然没了，再打开。
    这期间仪表上是一张静止的画，不是黑的；到时间自己动起来，摄像头也才去开"""
    opts = lambda **k: do('camSet', set=k)
    both = lambda: all(runs()[k]['live'] for k in ('left', 'right'))
    now = lambda: int(float(sh('date +%s.%N')) * 1000)
    around(q)
    page('eyes')
    say(wait(lambda: len(tiles()) == 4 and not any(x[0] for x in tiles().values()), 90, .3), '影像页四路都有画面', tiles())
    do('camSure')
    cast()
    do('web', set={'cluster': '', 'theme': 'titan', 'motion': True})
    # 影像页刚看过，四路都还开着。关一次再开，只剩打转向要用的左右两路
    opts(ring=False)
    wait(lambda: not q.filming(), 40, .5)
    opts(ring=True)
    wait(lambda: state()['cams']['ring']['on'], 20, .1)
    opts(turn=True, turnAt='both', turnKeep=0)
    leave()
    q.gear('D')
    q.say('speed', 30)

    def decoders(since):
        """鸣野的哪个进程，什么时候开了视频解码器：[(毫秒, 进程)]"""
        own_, got = {v: k or '鸣野' for k, v in alive().items()}, []
        for l in sh('logcat -d -v epoch -s MediaCodec', 90).split('\n'):
            m = re.match(r'\s*(\d+)\.(\d{3})\s+(\d+)\s.*\[OMX\.\S*(?:264|265|avc|hevc|vp\d)\S*\] setting surface generation', l)
            if m and int(m[1] + m[2]) >= since and m[3] in own_:
                got.append((int(m[1] + m[2]), own_[m[3]]))
        return got

    def gone(what, hardy, kill):
        global FROM
        say(wait(lambda: both() and len(q.filming().split()) == 2, 90), f'{what}：先有两路录着', f'{runs()} {q.filming()}')
        say(wait(lambda: moves() > .05, 60, 1), f'{what}：先有背景在动', logs(t='视频')[-3:])
        # 上一次开得太近的话，会当成接连没撑过一分钟
        time.sleep(max(0, 65 - (time.time() - born[0])))
        q.say('camHardy', hardy)
        steady('cluster')
        FROM = at = now()
        kill()
        t, seen = time.time(), []
        if not say(wait(lambda: len(q.filming().split()) == (2 if hardy else 0), 5, .2), f'{what}：录像程序{"还在那边" if hardy else "跟着没了"}', q.filming()):
            return
        open_app('')
        born[0] = time.time()
        # 一秒看两眼仪表：有没有画，动没动
        while time.time() - t < 75:
            a = pixels('cluster', (640, 160, 1280, 520))
            time.sleep(.4)
            b = pixels('cluster', (640, 160, 1280, 520))
            seen.append((round(time.time() - t, 1), rich(b), rich(a) and apart(a, b) > .05))
            if seen[-1][2] and len([x for x in seen if x[2]]) > 2 and both():
                break
            if len(seen) == 12 and seen[-1][1]:
                look(f'刚没，{what}')
        # 位子从最后一路没了算起。留在那边的，应用起来以后才一路一路停；那以前开解码器，和平常一边录一边放一样，不要紧
        stops = [x for x, m in logs('环视', at=True) if '已停掉' in m and hardy] or [at]
        last = max(stops)
        starts = [x for x, m in logs('环视', at=True) if '已请它录' in m]
        d = [x for x in decoders(at) if x[0] >= at]
        first = next((i for i, x in enumerate(seen) if x[1]), None)
        move = next((x[0] for x in seen if x[2]), None)
        note(f'{what}：从没了算起，仪表 {seen[first][0] if first is not None else "-"} 秒有画，{move} 秒动起来；解码器 {[(round((x - last) / 1000, 1), k) for x, k in d][:6]}；开录 {[round((x - last) / 1000, 1) for x in starts]} 秒')
        note('；'.join(x for x in logs(t='录像程序刚停'))[-300:] or '日志里没有“录像程序刚停”')
        if first is None:
            say(False, f'{what}：仪表自己回来', seen[-5:])
            return
        dark = [x[0] for x in seen[first:] if not x[1]]
        say(not dark, f'{what}：等的时候仪表上一直有画，不是黑的', dark)
        say(d and not [1 for x, k in d for y in stops if 0 <= x - y < (EMPTY - 1) * 1000], f'{what}：录像程序没了的 {EMPTY - 1} 秒里，谁也没开解码器', [(x - last, k) for x, k in d])
        say(move and move < 60, f'{what}：到时间背景自己动起来', seen[-4:])
        say(starts and min(starts) - last >= (EMPTY - 1) * 1000, f'{what}：摄像头也歇够了才开', [x - last for x in starts])
        say(wait(both, 60), f'{what}：两路摄像头都回来了', f'{runs()} {state()["cams"]["hold"]} {logs("环视")[-5:]}')
        look(f'回来以后，{what}')
    born = [0]
    gone('强行停掉', 0, lambda: sh(f'am force-stop {CAR}'))
    gone('强行停掉，录像程序留着', 1, lambda: sh(f'am force-stop {CAR}'))
    gone('只有座舱的进程没了', 0, lambda: own(f'kill -9 {alive()[":cockpit"]}'))
    q.say('camHardy', 0)
    opts(turn=False)
    opts(ring=False)
    wait(lambda: not q.filming(), 40, .5)
    plain()
    do('stop', out='cluster')
    q.gear('P')
    q.say('speed', 0)
    open_app()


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
    say(wait(lambda: lit(dial, 1), 90, .2), '好了自己回来', items(dial))

    q.say('camLoss', 1.5)
    q.say('camSwap', 40)
    time.sleep(6)
    say(runs()['left']['live'] and lit(dial, 1), '丢包、乱序时画面还在', runs()['left'])
    note(f'丢 1.5%、四成乱序：{runs()["left"]}')
    q.say('camLoss', 0)
    q.say('camSwap', 0)

    # 四路合用一个画的线程，忙不过来时不能有哪一路一直轮不到
    page('eyes')
    say(wait(lambda: len(tiles()) == 4 and not any(x[0] for x in tiles().values()), 60, .3), '仪表、HUD 上有摄像头，影像页四路也都有画面', tiles())
    most, n = still()
    note(f'处理器全占满 25 秒，看了 {n} 次，每一路最久几秒没动：{most}')
    say(n > 8 and max(most.values()) < 3, '处理器全占满时，四路都还在动', f'{most} {n}')
    page('cluster')
    plain()
    say(wait(lambda: not any(x['users'] for x in runs().values()), 10), '两块屏都换成没有摄像头的，就没人在看了', runs())
    do('camSet', set={'ring': False})
    wait(lambda: not q.filming(), 40, .5)
    do('stop', out='hud')


# ---------------------------------------------------------------- 摄像头的故障


SIDES = {v: k for k, v in SEATS.items()}
# 安卓 9 的解码都在它里面；画面合成在另一个里面
CODEC, FLING = 'media.codec|hardware.media.omx', 'surfaceflinger'


def pids(who):
    """名字里有这几个字的进程，空格隔开"""
    return ' '.join(re.findall(r'(?m)^ *(\d+)', sh(f"ps -A -o PID,NAME | grep -E '{who}'")))


def seen(s, x, k):
    """这一格现在是不是它自己的画面：看天空的颜色"""
    l, t, r, b = x[1:]
    p = dots(s, (l + (r - l) * .3 - 20, t + 8, l + (r - l) * .3 + 20, t + 36), 4)
    return bool(p) and SKY[SIDES[k]](*(sum(x[i] for x in p) // len(p) for i in range(3)))


def flow(l, limit=12):
    """影像页这几格都在动：颜色对，接连两次看又不一样"""
    was, ok, t = {}, set(), time.time()
    while len(ok) < len(l) and time.time() - t < limit:
        s = snap()
        for k, x in l.items():
            d = dots(s, x[1:], 16) if seen(s, x, k) else None
            if d and was.get(k) and apart(was[k], d, 10) > .01:
                ok.add(k)
            was[k] = d
    return ok


def rate(sec=12):
    """影像页几格各一秒真的上屏几张。系统记着每一格最近一百多张是什么时候上屏的"""
    time.sleep(sec)
    o = []
    for n in re.findall(r'(?m)^SurfaceView - .*BoardActivity#\d+$', sh('dumpsys SurfaceFlinger --list')):
        t = [int(x.split()[1]) for x in sh(f"dumpsys SurfaceFlinger --latency '{n}'").split('\n')[1:] if len(x.split()) == 3]
        t = [x for x in t if 0 < x < 1 << 62]
        o.append(round((len(t) - 1) / (t[-1] - t[0]) * 1e9, 1) if len(t) > 9 else 0)
    return o


def record():
    """让影像页自己记：哪一格、什么时候、写着什么，空的就是有画面。截图太慢，几秒回来的要靠它"""
    APP.run("""(() => { const was = {}, d = DK.frame.contentDocument; clearInterval(window.taping); window.tape = [];
        window.taping = setInterval(() => d.querySelectorAll('.cam').forEach(e => { const t = e.firstChild.textContent, k = e.dataset.v; if (was[k] !== t) { was[k] = t; tape.push([Date.now(), k, t]); } }), 30); })()""")


def said(tag='摄像头'):
    """座舱自己记的话，带时间：[(毫秒, 话)]"""
    l = [json.loads(x) for x in own('cat files/cockpit/logs/*').split('\n') if x.startswith('{') and x.endswith('}')]
    return [(x['t'], x['msg']) for x in l if x.get('tag') == tag and x.get('t', 0) >= FROM]


def inside():
    """座舱进程里：几个解码线程、打开了几个文件"""
    p = alive()[':cockpit']
    return tuple(map(int, sh(f'cat /proc/{p}/task/*/comm 2>/dev/null | grep -c cam-dec; ls /proc/{p}/fd 2>/dev/null | wc -l').split()))


def jam(q):
    """造出摄像头的故障：解码服务停住、没了，画面合成停住，来回开关，处理器占满。都要自己回来，不留停住的旧画面"""
    if sh('id -u') != '0':
        return note('这台模拟器没有 root，造不出故障，跳过。见文件开头')
    note('显卡' + ('能' if int(sh('getprop ro.opengles.version') or 0) >= 196608 else '不能') + '问画完没有')
    around(q)
    page('eyes')
    four = lambda: len(tiles()) == 4 and not any(x[0] for x in tiles().values())
    say(wait(four, 60, .3), '影像页上四路都有画面', tiles())
    l, me = tiles(), alive()[':cockpit']
    say(len(flow(l)) == 4, '四路都在动')
    look('四路', 'center')
    base = inside()[1]
    # 模拟器的钟和电脑差几秒
    off = float(sh('date +%s.%N')) - time.time()
    note(f'四路都在放：{inside()[0]} 个解码线程，{base} 个文件')

    def tape(t):
        """影像页记下来的，离 t 几秒：[(几秒, 哪一路, 写着什么)]"""
        return [(round(at / 1000 - t - off, 1), k, x) for at, k, x in json.loads(APP.run('JSON.stringify(tape)'))]

    def told(t, mark):
        """这一段里座舱记的话，前面是离 t 几秒"""
        return ''.join(f'；{at / 1000 - t - off:+.1f} {x}' for at, x in said()[mark:] if not x.startswith('画面：'))

    def tidy(what, n):
        """线程和文件收没收，座舱重开没有"""
        say(wait(lambda: inside()[0] == n, 15), f'{what}：解码线程只剩 {n} 个', inside())
        # 画布有时多备几张，差十来个是常事
        say(wait(lambda: inside()[1] <= base + 14, 10), f'{what}：文件没有多', f'{base} → {inside()[1]}')
        say(alive().get(':cockpit') == me, f'{what}：座舱没有重开', alive())

    def after(what, t, mark, limit=5):
        """影像页上出过事以后：几秒回来的，收没收干净，换得合不合理。t 是放开的时候。先要 record 过"""
        # 遮起来要停够一秒。一直没遮过的，就是没停到一秒
        line = lambda: {k: [(at, x) for at, i, x in tape(t) if i == k] for k in l}
        wait(lambda: time.time() - t > 3 and not any(x[-1][1] for x in line().values()), 30, .3)
        got = {k: 99 if x[-1][1] else x[-1][0] if len(x) > 1 else 0 for k, x in line().items()}
        say(max(got.values()) < limit, f'{what}：{limit} 秒内四路都回来', f'{got} {tape(t)[-12:]}')
        say(len(flow(l)) == 4, f'{what}：回来以后四路都在动')
        tidy(what, 4)
        w = sorted({x[2] for x in tape(t)} - {''})
        say(not any('解码器卡住' in x for x in w), f'{what}：没有写“解码器卡住了”', w)
        note(f'{what}：' + (f'{min(got.values())}～{max(got.values())} 秒回来，写过 {w}' if w else '没停到一秒，没遮') + f'，线程和文件 {inside()}' + told(t, mark))

    def stuck(who, sec, what, limit=5):
        """停住这个进程几秒。停着的时候看屏上还有没有旧画面"""
        record()
        mark, p, old = len(said()), pids(who), []
        t = time.time()
        sh(f'kill -STOP {p}')
        try:
            # 画面合成停着的时候截不了图
            while who == CODEC and time.time() - t < min(sec - .8, 6):
                now, s = time.time() - t, snap()
                old.append((round(now, 1), [k for k, x in l.items() if seen(s, x, k)]))
            time.sleep(max(0, sec - (time.time() - t)))
        finally:
            sh(f'kill -CONT {p}')
        t = time.time()
        if old:
            say(not [x for x in old if x[0] > 1.6 and x[1]], f'{what}：停着的时候，旧画面遮起来了', old)
        after(what, t, mark, limit)

    # ---------------------------------------------------------------- 好好的
    # 假的摄像头一秒送 30 张，这个模拟器搬不动那么多，看电脑忙不忙，十几张上下
    fine, x = rate(), (wait(lambda: logs('摄像头', '画面：'), 90, 2) or [''])[0]
    note(f'好好地放着，一秒 {fine} 张。座舱自己记的：{x}')
    say(x.count('张/秒') == 4, '放够一分钟，日志里有一行四路各怎么样', x)
    say(len(fine) == 4 and min(fine) > 4 and int((re.search(r'跳过 (\d+) 张', x) or [0, 0])[1]) < 10, '四路都在放，显卡没有跟不上', f'{fine} {x}')
    say('换了' not in x, '没出事就不换解码器', x)

    # ---------------------------------------------------------------- 解码服务
    for i in range(2):
        stuck(CODEC, 5, f'解码服务停 5 秒，第 {i + 1} 次')
    stuck(CODEC, 20, '解码服务停 20 秒')
    for i in range(2):
        record()
        mark, p = len(said()), pids(CODEC)
        sh(f'kill -9 {p}')
        after(f'解码服务没了，第 {i + 1} 次', time.time(), mark)
        say(pids(CODEC) != p, '系统重开了解码服务', p)

    # ---------------------------------------------------------------- 画面合成
    stuck(FLING, 5, '画面合成停 5 秒')
    # 六秒没有应声，就整套丢下，隔三秒再开
    stuck(FLING, 9, '画面合成停 9 秒', 12)

    # ---------------------------------------------------------------- 来回开关
    mark, t, p = len(said()), time.time(), pids(CODEC)
    for i in range(20):
        if i == 8:
            sh(f'kill -STOP {p}')
            stop = time.time()
        page('eyes')
        time.sleep(.2 + i % 4 * .3)
        page(('cluster', 'set', 'hud')[i % 3])
        time.sleep(.1 + i % 3 * .3)
        if i > 7 and p and time.time() - stop > 5:
            sh(f'kill -CONT {p}')
            p = ''
    if p:
        sh(f'kill -CONT {p}')
    note(f'来回 20 次，花了 {time.time() - t:.0f} 秒')
    page('eyes')
    record()
    after('来回开关 20 次，中间解码服务停 5 秒', time.time(), mark)
    page('cluster')
    tidy('没人看影像页了', 0)

    # ---------------------------------------------------------------- 打转向的小窗
    do('camSure')
    cast()
    do('camSet', set={'turn': True, 'turnAt': 'both', 'turnKeep': 0})
    leave()
    q.gear('D')
    q.say('speed', 30)
    wait(lambda: runs()['left']['live'], 40)
    q.turn('左')
    w = wait(lambda: len(windows()) == 2 and windows(), 8, .1) or []
    # 两个小窗里有没有左边的画面
    left = lambda: [SKY['left'](*sky('center' if x[0] == SIDE else 'cluster', x[1:])) for x in w]
    say(len(w) == 2 and wait(lambda: all(left()), 10, .1), '打左转，两个小窗都有画面', w)
    mark, p, t = len(said()), pids(CODEC), time.time()
    sh(f'kill -STOP {p}')
    time.sleep(2)
    old = left()
    look('小窗-解码服务停住', 'center')
    look('仪表-解码服务停住')
    time.sleep(max(0, 5 - (time.time() - t)))
    sh(f'kill -CONT {p}')
    t = time.time()
    say(not any(old), '小窗开着，解码服务停 5 秒：旧画面遮起来了', old)
    ok = wait(lambda: all(left()), 12, .1)
    sec = time.time() - t
    say(ok and sec < 5, '小窗开着，解码服务停 5 秒：5 秒内都回来', f'{sec:.1f} {left()}')
    note(f'两个小窗 {sec:.1f} 秒回来' + told(t, mark))
    tidy('小窗开着', 1)
    q.turn('')
    wait(lambda: not windows(), 6, .1)
    tidy('小窗收了', 0)
    do('camSet', set={'turn': False})
    do('stop', out='cluster')
    q.gear('P')
    q.say('speed', 0)
    open_app('eyes')

    # ---------------------------------------------------------------- 处理器占满
    wait(four, 60, .3)
    was, mark, t = rate(), len(said()), time.time()
    most, n = still(30)
    now = rate()
    note(f'处理器占满 30 秒，看了 {n} 次，每一路最久几秒没动：{most}。一秒几张：之前 {was}，不占了以后 {now}' + told(t, mark))
    say(n > 8 and max(most.values()) < 3, '处理器占满时，四路都还在动', f'{most} {n}')
    say(len(now) == 4 and min(now) > min(was) * .6, '不占了就恢复原来的张数', f'{was} → {now}')
    say(len(said()) - mark < 9, '没有换来换去', told(t, mark))
    tidy('最后', 4)
    do('camSet', set={'ring': False})
    wait(lambda: not q.filming(), 40, .5)


# ---------------------------------------------------------------- 鸣野那边


UNDER = """((l, t, r, b) => { const k = devicePixelRatio, f = DK.frame, o = f.getBoundingClientRect(), hit = new Set();
  for (let i = 0; i < 169; i++) {
    const x = (l + (r - l) * (i % 13 + .5) / 13) / k, y = (t + (b - t) * (Math.floor(i / 13) + .5) / 13) / k; let e = document.elementFromPoint(x, y);
    if (e === f) e = f.contentDocument.elementFromPoint(x - o.left, y - o.top);
    e = e && e.closest('button,a,input,.sw,[data-do],[data-tab],[data-hold]'); if (e) hit.add((e.textContent || e.dataset.do || e.className).trim().slice(0, 12));
  }
  return Array.from(hit).join('、'); })"""


def under(box):
    """屏幕上这一块，底下压着哪些能点的"""
    x, y = inner('BoardActivity', 'visible')[:2]
    return APP.run(f'{UNDER}({box[0] - x}, {box[1] - y}, {box[2] - x}, {box[3] - y})')


def watch(act, sec=3):
    """办一件事，同时一秒几十次地看悬浮球在哪。返回 [(办了以后第几毫秒, 在哪)]，没挪的只记头一次，没露面的不记"""
    got = []
    t = threading.Thread(target=lambda: got.append(sh(f'e=$(($(date +%s) + {sec + 1})); while [ $(date +%s) -lt $e ]; do echo "== $(date +%s%N)"; '
                                                      f'dumpsys window windows | grep -E "Window #|mFrame=|mHasSurface=|isVisible="; done', sec + 30)))
    t.start()
    time.sleep(.6)
    began = int(sh('date +%s%N')[:13])
    act()
    t.join()
    r = []
    for one in got[0].split('== ')[1:]:
        b = next((b for b in one.split('Window #') if re.match(rf'\d+ Window\{{\w+ u\d+ {CAR}\}}', b)), '')
        f = re.search(r'mFrame=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]', b)
        if f and 'mHasSurface=true' in b and 'isVisible=false' not in b and f[1] != f[3]:
            f = tuple(map(int, f.groups()))
            if not r or r[-1][1] != f:
                r.append((int(one[:13]) - began, f))
    return r


@contextlib.contextmanager
def horn():
    """接上电脑上一只假的车外喇叭，用完换回来"""
    port = next(p for p in range(2399, 2300, -1) if p not in PORT.values() and not taken(p))
    with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as d:
        far = subprocess.Popen([sys.executable, '-I', str(ROOT.parent / 'car/test/fakeqnx/fake_qnx.py'), '--port', str(port), '--dir', d],
                               env=dict(os.environ, FAKE_DEV=str(port + 30000)), stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        try:
            api('channel/set', host='10.0.2.2', port=port)
            say(wait(lambda: APP.run('!S.noext'), 20), '接上了假的车外喇叭', APP.run('String(S.noext)'))
            yield
        finally:
            api('channel/reset')
            far.kill()
            # 它带起来的 shell 不会跟着没：每十来秒看一眼这个文件，旧了才自己停。目录先删掉的话，就一直空转下去
            if os.path.exists(d + '/.beat'):
                os.utime(d + '/.beat', (0, 0))
                time.sleep(15)


def ball(q):
    """悬浮球听自己的开关，仪表盘开着也一样；从关到开地打开仪表盘时，跟着打开一次。
    座舱里它停在页面留给它的那一块，底下什么也不压；拖走了停在拖到的地方，放回左边那一列就归位；关掉了那一块也收起来。
    闲着、没停在那一块时右上角有小叉，点了先问一句再关"""
    # 投在仪表、HUD 上的画面，窗口也叫这个名字。球是中控上的
    there = lambda: windows(CAR, 0)
    at = lambda: (there() or [('', 0, 0, 0, 0)])[0][1:]
    near = lambda a, b: a[2] > a[0] and max(abs(m - n) for m, n in zip(a, b)) < 3
    mid = lambda a: ((a[0] + a[2]) // 2, (a[1] + a[3]) // 2)

    def bay():
        """页面给它留的那一块，在屏幕的哪里"""
        b, (x, y, *_) = json.loads(APP.run('JSON.stringify(deckBay() || [0, 0, 0, 0])')), inner('BoardActivity', 'visible')
        return x + b[0], y + b[1], x + b[0] + b[2], y + b[1] + b[3]

    def home(what, shot=''):
        ok = wait(lambda: near(at(), bay()), 8)
        a = at()
        say(ok and not under(a), f'{what}：球停在留给它的地方，底下没有能点的', f'球 {a}，地方 {bay()}，压着“{under(a)}”')
        if shot:
            look('悬浮球-' + shot, 'center')

    def moved(act, what):
        """系统的栏收起、出来以后，球多快停到新的地方"""
        r = watch(act)
        ok = bool(r) and near(r[-1][1], bay())
        say(ok and r[-1][0] < 1500, f'{what}：球跟着到位，{r[-1][0] if r else "-"} 毫秒', r)
        note(f'{what}，球走过 {r}')

    def drag(x, y):
        sh('input swipe %d %d ' % mid(at()) + f'{x} {y} 500')
        time.sleep(.8)
        return at()

    def share(box, color):
        """这一块里，这种颜色占几成"""
        p = pixels('center', box)
        return sum(max(abs(m - n) for m, n in zip(x, color)) < 40 for x in p) / len(p)

    def fork(a, form='one'):
        """小叉在屏幕的哪里：(横, 竖, 半径)，照球的窗口 a 算。窗口比喊话键大一圈，是它的 1.24 倍"""
        d = (a[3] - a[1] if form == 'card' else a[2] - a[0]) / 1.24
        return a[0] + d * 1.02, a[1] + d * (.87 if form == 'duo' else .22), d * .17

    def forked(a, form='one'):
        """看得见小叉：正中是白的，四边是黑的"""
        s, (x, y, r) = snap(), fork(a, form)
        lum = lambda x, y: (lambda p: sum(sum(c[:3]) for c in p) / 3 / max(1, len(p)))(dots(s, (x - 2, y - 2, x + 3, y + 3), 1))
        return lum(x, y) > 190 and lum(x - r * .62, y) < 90 and lum(x, y + r * .62) < 90

    def away(want, what):
        leave()
        ok = wait(there, 6) if want else not wait(there, 3)
        say(ok, what, there())
        return there()
    api('settings', ball=True, ball_sz='m', ball_form='one')
    for n, what in (('panel', '面板'), ('cluster', '仪表'), ('hud', 'HUD'), ('eyes', '影像'), ('set', '设置')):
        page(n)
        home(what, what)
    # 服务刚起来，头一次露面
    sh(f'am force-stop {CAR}')
    r = watch(lambda: sh(f'am start -n {CAR}/.BoardActivity'), 14)
    open_app('panel')
    say(len(r) == 1 and near(r[0][1], bay()), '刚打开就进座舱：球一露面就在对的地方，没有跳', (r, bay()))
    for z, what in (('s', '小的'), ('l', '大的')):
        api('settings', ball_sz=z)
        home(what, what)
    moved(lambda: APP.run('Mega.full(true); 1'), '面板铺满整个屏')
    home('面板铺满整个屏，大的', '铺满大的')
    api('settings', ball_sz='m')
    home('面板铺满整个屏', '铺满')
    moved(lambda: APP.run('goBack(); 1'), '面板退出整屏')
    home('面板退出整屏')
    for n, what in (('cluster', '仪表'), ('hud', 'HUD')):
        page(n)
        moved(lambda: APP.run("DK.frame.contentWindow.eval('Editor.open(PAGE); 1')"), f'{what}进编辑')
        home(f'{what}的编辑画面', f'编辑{what}')
        moved(lambda: APP.run("DK.frame.contentWindow.eval('Editor.close(); 1')"), f'{what}退出编辑')
        home(f'{what}退出编辑')
    # 拖走。停在右边，三种样子都要整个看得见，换页、去别的软件再回来也不动
    page('panel')
    for form, what in (('one', '单个球'), ('duo', '带两句'), ('card', '卡片')):
        api('settings', ball_form=form, ball_sz='m')
        home(f'{what}，停着的时候只有喊话键')
        a = drag(2000, 560)
        look(f'悬浮球-拖走{what}', 'center')
        say(a[0] > 1400, f'{what}：拖到右边就停在右边', a)
        page('cluster')
        time.sleep(1)
        b = at()
        leave()
        c = wait(there, 6) and at()
        open_app('panel')
        time.sleep(1)
        say(b == a == at() and c and c != a, f'{what}：换页、去别的软件再回来，还在拖到的地方', (a, b, c, at()))
        for size, big in (('s', '小'), ('m', '中'), ('l', '大')):
            api('settings', ball_sz=size)
            time.sleep(.5)
            l, t, r, b = inner('BoardActivity', 'visible')
            for y in (90, 1070):
                a = drag(2100, y)
                # 喊话键外面那一圈声波可以伸出去，是直径的 12%。卡片有底板，要整个在里面
                x = 0 if form == 'card' else (a[2] - a[0]) * .1
                z = x if form == 'one' else 0
                say(a[0] > 1400 and a[1] >= t - z and a[3] <= b + z and a[2] <= r + x, f'{what}，{big}，拖到右边最{"上" if y < 500 else "下"}面：整个看得见', f'球 {a}，页面 {(l, t, r, b)}')
        look(f'悬浮球-右下{what}', 'center')
        drag(150, 700)
        home(f'{what}：拖回左边那一列')
    api('settings', ball_sz='m', ball_form='one')
    # 按住说话，车外那一头是假的
    with horn():
        a, live, orange, white = at(), lambda: APP.run("!!document.querySelector('#stop.live')"), (255, 106, 19), (242, 243, 245)

        def hold(mode, color, what):
            api('shout_mode', mode=mode)
            t = threading.Thread(target=sh, args=('input swipe %d %d %d %d 6000' % (mid(a) * 2),))
            t.start()
            say(wait(lambda: share(a, color) > .25, 4), what, share(a, color))
            look('悬浮球-按着，' + mode, 'center')
            t.join()

        def stop(what):
            """响着：球是橙的，左下角有「停止」，球没有盖住它，点一下就停"""
            say(wait(lambda: live() and share(a, orange) > .25, 12), f'{what}：球变橙，左下角有「停止」', share(a, orange))
            look('悬浮球-' + what, 'center')
            b, (x, y, *_) = json.loads(APP.run("JSON.stringify((b => [b.left, b.top, b.right, b.bottom].map(v => v * devicePixelRatio))(document.querySelector('#stop').getBoundingClientRect()))")), inner('BoardActivity', 'visible')
            say(y + b[1] >= at()[3] - 2, '球没有盖住「停止」', (at(), b))
            tap(x + (b[0] + b[2]) / 2, y + (b[1] + b[3]) / 2)
            say(wait(lambda: not live() and share(a, orange) < .02, 4), '点一下「停止」就停', share(a, orange))
        hold('send', white, '松手播出，按住球：在录，是白的')
        stop('松手以后在播')
        # 在别的软件里：按住小叉那里也是喊话，响着的时候没有小叉，点球就停
        leave()
        wait(there, 6)
        time.sleep(1)
        a, home_at = at(), a
        x, y, _ = fork(a)
        say(forked(a), '别的软件里有小叉', a)
        t = threading.Thread(target=sh, args=(f'input swipe {x:.0f} {y:.0f} {x:.0f} {y:.0f} 5000',))
        t.start()
        say(wait(lambda: share(a, white) > .25, 4), '按住小叉不放：也是喊话', share(a, white))
        look('悬浮球-按住小叉', 'center')
        t.join()
        say(wait(lambda: share(a, orange) > .25, 8) and not forked(a), '松手以后在播，没有小叉', share(a, orange))
        look('悬浮球-别的软件里在播', 'center')
        tap(*mid(a))
        say(wait(lambda: share(a, orange) < .02 and forked(a), 4), '点一下球就停，小叉又有了', share(a, orange))
        say(CAR not in front(), '停的时候没有打开鸣野', front())
        a = home_at
        open_app('panel')
        wait(lambda: near(at(), a), 6)
        APP.run('Mega.say(S.quick[0].ref); 1')
        stop('放一句')
        # 放在最后：刚换成假的那一头，实时要用的几条连接还得备一会儿
        hold('live', orange, '实时喊话，按住球：变橙')
        say(wait(lambda: share(a, orange) < .02, 4), '松手：不说了', share(a, orange))
        api('shout_mode', mode='send')

    # ---------------------------------------------------------------- 右上角的小叉
    page('panel')
    time.sleep(1)
    a, top = at(), inner('BoardActivity', 'visible')[1]
    say(near(a, bay()) and not forked(a), '停在座舱里的时候没有小叉', a)
    w = away(True, '离开应用，球在')
    say(w and w[0][1] < 60 and abs(mid(w[0][1:])[1] - 540) < 60, '别的软件里，球在左边中间', w)
    for form, what in (('one', '单个球'), ('duo', '带两句'), ('card', '卡片')):
        for z, big in (('s', '小'), ('m', '中'), ('l', '大')):
            api('settings', ball_form=form, ball_sz=z)
            time.sleep(.8)
            a = at()
            say(forked(a, form), f'{what}，{big}：在左边，有小叉', fork(a, form))
            cut = []
            for x, y, where in ((2700, 10, '右上角'), (2700, 1070, '右下角'), (100, 10, '左上角')):
                a = drag(x, y)
                look(f'悬浮球-小叉{what}{big}{where}', 'center')
                fx, fy, r = fork(a, form)
                cut.append(round(max(fx + r - 2880, top + r - fy, 0)))
                say(forked(a, form), f'{what}，{big}：{where}，有小叉', (a, fork(a, form)))
            say(max(cut) < 4, f'{what}，{big}：小叉在屏幕的三个角上都看得全', f'伸出去 {cut} 个点')
            drag(100, 540)
    api('settings', ball_form='one', ball_sz='m')
    time.sleep(.8)
    a = at()

    def ask(what=''):
        """点小叉，返回问话的那一块在哪、两个按钮在哪。没有出来是 None"""
        tap(*fork(a)[:2])
        b = wait(lambda: next((x[1:] for x in there() if x[1:] != a), None), 3, .1)
        if not b:
            return None
        d = (a[2] - a[0]) / 1.24
        x, y = b[0] + d * .645, b[3] - d * .46
        return b, (x, y), (x + d * 1.11, y)
    only = lambda: [x[1:] for x in there()] == [a]
    r = ask()
    time.sleep(.3)
    look('悬浮球-问一句', 'center')
    if say(r, '点小叉，出来一块问要不要关', there()):
        tap(*r[2])
        say(wait(only, 2, .1) and APP.run('S.deck.ball !== false'), '点“不关”就收起，球还在', there())
        ask()
        t = time.time()
        gone = wait(only, 12, .1)
        say(gone and 6 < time.time() - t < 10, '不理它，八秒自己收起', f'{time.time() - t:.1f} {there()}')
        ask()
        tap(*fork(a)[:2])
        say(wait(only, 2, .1), '再点一下小叉，也收起', there())
        tap(*ask()[1])
        say(wait(lambda: not there(), 2, .1), '点“关掉”，球没了', there())

    # ---------------------------------------------------------------- 它自己的开关
    empty = lambda: APP.run('deckBay() === null')
    off = lambda: APP.run('refresh().then(() => S.deck.ball === false)')
    open_app('panel')
    say(off() and empty() and not there(), '回到座舱：还是关着的，左下角那一块也收起来了', (APP.run('JSON.stringify(deckBay())'), there()))
    look('悬浮球-关着，面板', 'center')
    page('cluster')
    look('悬浮球-关着，仪表', 'center')
    sh(f'am force-stop {CAR}')
    r = watch(lambda: sh(f'am start -n {CAR}/.BoardActivity'), 14)
    open_app('panel')
    say(not r and off() and empty(), '重新打开软件，座舱开着：还是关着的，球没有露过面', r)
    away(False, '离开应用也没有球')
    open_app('panel')
    t = time.time()
    api('settings', ball=True)
    ok = wait(lambda: near(at(), bay()), 4, .05)
    say(ok and time.time() - t < 1.5, '在设置里再打开，马上回到座舱左下角', f'{time.time() - t:.1f} {at()} {bay()}')
    note(f'再打开，{time.time() - t:.1f} 秒后球在座舱左下角')
    r = watch(lambda: api('settings', ball=False))
    say(wait(lambda: not there() and empty(), 3, .1), '座舱开着时关掉：球没了，那一块收起来', (r, APP.run('JSON.stringify(deckBay())')))
    APP.run("deckSide('talk'); 1")
    time.sleep(1)
    say(not there(), '喊话这边也没有', there())
    turn(False)
    away(False, '仪表盘也关了：没有球')
    open_app()
    say(turn(True) and wait(lambda: APP.run('refresh().then(() => S.deck.ball !== false)'), 5), '从关到开地打开仪表盘：悬浮球跟着打开')
    w = away(True, '离开应用，球在')
    look('悬浮球-别的软件里', 'center')
    tap(*mid(w[0][1:]))
    say(wait(lambda: 'BoardActivity' in front(), 8), '点一下就回来了', front())
    APP.run("deckSide('talk'); 1")
    say(wait(lambda: not there(), 6), '回到喊话这边，球就藏起来', there())
    turn(False)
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
    leave()
    w = wait(lambda: windows(CAR, 0), 6)
    time.sleep(1)
    look('悬浮球-声浪响着', 'center')
    tap((w[0][1] + w[0][3]) / 2, (w[0][2] + w[0][4]) / 2)
    say(wait(lambda: not api('rev')['rev']['on'], 5), '声浪响着，在别的软件里点一下悬浮球就停', w)
    time.sleep(1)
    look('悬浮球-声浪停了', 'center')
    open_app()
    api('rev', op='follow', on=True)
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
    # 仪表上的画面也是网页，有它自己的进程
    open_app()
    cast()
    DIAL.crash()
    t = time.time()
    say(wait(lambda: DIAL.run("typeof old === 'undefined' && typeof Live !== 'undefined' && Live.seq > 0") and rich(pixels('cluster')), 30, .3), '仪表的网页没了，自己重开', out('cluster'))
    note(f'{time.time() - t:.1f} 秒重开好')
    do('stop', out='cluster')


def freeze(q):
    """仪表、HUD 的网页停住了：两秒多先把屏擦干净，又动了马上露出来，十秒还没动才收掉重开。画面进程整个卡住、自己擦不了的，三四秒收掉重开"""
    cast()
    cast('hud')
    q.gear('D')
    q.say('speed', 66)
    time.sleep(6)
    pages_ = {'cluster': DIAL, 'hud': HUD}
    said = lambda: [x for x in logs() if '又动了' in x or '收掉重开' in x]
    lit = lambda o: sum(max(x[:3]) > 90 for x in pixels(o)) > 12

    def see(o, sec):
        """从现在起这么多秒，屏上哪一段没有我们的画面：[(第几秒没了, 第几秒又有了), …]"""
        t, off, got = time.time(), None, []
        while time.time() - t < sec:
            now, on = time.time() - t, lit(o)
            if not on and off is None:
                off = now
            if on and off is not None:
                got.append((round(off, 1), round(now, 1)))
                off = None
        return got + ([(round(off, 1), None)] if off is not None else [])

    def hang(o, sec):
        """让那一页一口气忙这么多秒"""
        pages_[o].run(f'setTimeout(() => {{ const t = Date.now(); while (Date.now() - t < {sec * 1000}); }}, 60); 1')
    for o, name in (('cluster', '仪表'), ('hud', 'HUD')):
        say(lit(o), f'{name}投着，有画面')
        me, n = alive(), len(said())
        hang(o, 6)
        r = see(o, 9)
        l = said()[n:]
        say(len(r) == 1 and 1.5 < r[0][0] < 3.6 and r[0][1] and r[0][1] < 7.3, f'{name}的网页停 6 秒：旧画面两秒多就擦掉，忙完一秒内回来', r)
        say(alive().get(':' + o) == me.get(':' + o), f'{name}的进程没有换', (me, alive()))
        say(len(l) == 1 and '又动了' in l[0], '日志写了停了多久', l)
        note(f'{name}停 6 秒：第 {r[0][0] if r else "-"} 秒擦掉，第 {r[0][1] if r else "-"} 秒回来。{"；".join(l)}')
        me, n = alive(), len(said())
        hang(o, 14)
        r = see(o, 24)
        l = said()[n:]
        say(r and 1.5 < r[0][0] < 3.6 and r[-1][1], f'{name}的网页停 14 秒：先擦掉，后来又有了画面', r)
        say(any('画面停了 10 秒，收掉重开' in x for x in l) and alive().get(':' + o) not in (None, me.get(':' + o)), '十秒没动，收掉重开了', (l, me, alive()))
        note(f'{name}停 14 秒：屏上空着 {r}。{"；".join(l)}')
        say(wait(lambda: pages_[o].run("typeof Live !== 'undefined' && Live.seq > 0 && Live.get('speed') > 0") and lit(o), 30, .5), '重开以后照常有数据')
        time.sleep(4)
    # 画面进程整个卡住
    me, n = alive(), len(said())
    own(f'kill -STOP {me[":cluster"]}')
    r = see('cluster', 16)
    l = said()[n:]
    say(r and r[0][0] < 5.5 and r[-1][1] and any(re.search('画面停了 [34] 秒，收掉重开', x) for x in l), '仪表的进程整个卡住：三四秒收掉重开，旧画面没有留着', (r, l))
    say(alive().get(':cluster') not in (None, me[':cluster']) and alive()[':cockpit'] == me[':cockpit'], '换了新的进程，座舱没有重开', (me, alive()))
    note(f'仪表的进程卡住：屏上空着 {r}。{"；".join(l)}')
    wait(lambda: DIAL.run("typeof Live !== 'undefined' && Live.seq > 0") and lit('cluster'), 30, .5)
    time.sleep(4)
    # 座舱停住：仪表拿不到新数据
    me, n = alive(), len(said())
    own(f'kill -STOP {me[":cockpit"]}')
    threading.Timer(5, lambda: own(f'kill -CONT {me[":cockpit"]}')).start()
    r = see('cluster', 10)
    l = said()[n:]
    say(len(r) == 1 and r[0][0] < 4 and r[0][1] and r[0][1] < 7.5, '座舱停住 5 秒：仪表两秒多就擦掉，它好了自己回来', r)
    say(alive() == me, '哪个进程都没有换', (me, alive()))
    note(f'座舱停住 5 秒：屏上空着 {r}。{"；".join(l)}')
    # 平常不能无缘无故闪
    for o in ('cluster', 'hud'):
        do('stop', out=o)
    wait(lambda: set(alive()) <= {'', ':cockpit'}, 20)
    cast()
    n, slow = len(said()), []
    for x in json.loads(DIAL.run('JSON.stringify(Object.keys(THEMES))')):
        do('web', set={'cluster': '', 'theme': x})
        time.sleep(5)
        slow += [f'{x}：{y}' for y in said()[n:]]
        n = len(said())
    for x in ('scene', 'trail', 'cams', 'cinema', 'music', 'navi', 'video', 'bare'):
        do('web', set={'cluster': x})
        time.sleep(5)
        slow += [f'{x}：{y}' for y in said()[n:]]
        n = len(said())
    say(not slow, '每个主题、模板轮着换一遍，没有无缘无故擦掉', slow)
    plain()
    do('stop', out='cluster')
    q.gear('P')
    q.say('speed', 0)
    open_app()


def rough(q):
    """胡来几下，都不许闪退：网页连着崩六次，悬浮窗权限收走又给回来，手指按着球时把它关掉，仪表盘开关连点"""
    sh('logcat -c')
    me, fresh = alive()[''], lambda: APP.run("typeof old === 'undefined' && !!(window.S && window.deckAsk && DK.begun)")
    same = lambda: alive().get('') == me

    # 网页连着崩。第六次不再自己换，写明白，等人点
    t = time.time()
    for i in range(6):
        APP.crash()
        if i < 5:
            say(wait(fresh, 30, .2), f'第 {i + 1} 次崩：换上新的')
    l = wait(lambda: [x for x in nodes() if x[0] == '重新打开'], 12)
    say(l and same(), f'{time.time() - t:.0f} 秒里第六次崩：写着「界面打不开」，鸣野没跟着没', (nodes(), alive()))
    note('；'.join(x[0] for x in nodes()))
    look('界面打不开', 'center')
    sh('input keyevent 4')
    time.sleep(1.5)
    note(f'在这一页按返回键：{"退到后台了" if CAR not in front() else "没反应，还在这一页"}')
    if CAR not in front():
        sh(f'am start -n {CAR}/.BoardActivity')
        say(wait(fresh, 30, .5), '再打开，自己换上新的')
    elif l:
        tap(*l[0][1:])
        t = time.time()
        say(wait(fresh, 30, .2) and same(), '点「重新打开」：回来了', alive())
        note(f'点了以后 {time.time() - t:.1f} 秒回来')
    say(open_app(), '还能进座舱')

    # 悬浮窗权限收走
    there = lambda: windows(CAR, 0)
    sh(f'appops set --user {ME} {CAR} SYSTEM_ALERT_WINDOW deny')
    note(f'权限收走以后球{"还在" if there() else "没了"}')
    for i in range(4):
        for on in (False, True):
            api('settings', ball=on)
            time.sleep(.3)
    b = [api('setup')['ball'][k] for k in ('on', 'allowed', 'showing')]
    say(same() and not there() and b[1:] == [False, False], '没有悬浮窗权限时，开关了四次：没有球，也知道没有权限', (b, there()))
    leave()
    time.sleep(2)
    say(same() and not there(), '离开应用，没有球，没有出错', there())
    sh(f'appops set --user {ME} {CAR} SYSTEM_ALERT_WINDOW allow')
    t = time.time()
    open_app('panel')
    ok = wait(there, 6)
    note(f'权限给回来，再打开鸣野：球{f"{time.time() - t:.1f} 秒后自己出来" if ok else "没有出来，要再开关一次"}')
    api('settings', ball=False)
    api('settings', ball=True)
    say(wait(there, 6) and same(), '权限给回来以后，球能打开', there())

    # 手指按着球的时候关掉
    with horn():
        for mode, what in (('send', '松手播出'), ('live', '实时')):
            api('shout_mode', mode=mode)
            for i, (dx, hold) in enumerate(((0, 2500), (0, 2500), (500, 2500), (0, 700))):
                wait(there, 6)
                a = (there() or [('', 0, 0, 0, 0)])[0][1:]
                x, y = (a[0] + a[2]) // 2, (a[1] + a[3]) // 2
                f = threading.Thread(target=sh, args=(f'input swipe {x} {y} {x + dx} {y} {hold}',))
                f.start()
                time.sleep(.55 + i * .35)
                api('settings', ball=False)
                f.join()
                gone = wait(lambda: not there(), 3, .2)
                quiet = wait(lambda: APP.run("refresh().then(() => !S.talk.on && !document.querySelector('#stop.live'))"), 8, .5)
                say(same() and gone, f'{what}，{"拖着" if dx else "按着"}球时关掉（{i + 1}）：球没了，没有出错', (there(), alive()))
                if not quiet:
                    note('关掉以后还在说话：' + APP.run('JSON.stringify([S.talk, S.now])'))
                api('settings', ball=True)
        api('shout_mode', mode='send')

    # 仪表盘的开关连着点。要它开的时候，系统得在几秒里看到它的通知，不然就说“已停止运行”
    flip = lambda on: APP.run(f"api('deck', {{op: 'turn', on: {json.dumps(on)}, sure: true}}).catch(() => 0); 1")
    popup = lambda: [x[0] for x in windows('[^}]*(?:Application Error|已停止|Not Responding)[^}]*')]
    for start, steps, what in ((False, (True, False), '开、关'), (True, (False, True, False), '关、开、关'), (False, (True, False, True), '开、关、开')):
        for i in range(5):
            turn(start)
            time.sleep(1)
            for on in steps:
                flip(on)
                time.sleep(.2)
            ok = wait(lambda: APP.run('refresh().then(() => !!(S.deck.on && S.deck.up))') if steps[-1] else list(alive()) == [''] and APP.run('refresh().then(() => !S.deck.on)'), 40, .5)
            say(ok and same() and not popup(), f'仪表盘连点「{what}」（{i + 1}）：停在最后那一下', (alive(), popup(), APP.run('JSON.stringify(S.deck)')[:300]))
    l = sh("logcat -d | grep -E 'did not then call Service.startForeground|ForegroundServiceDidNot'")
    say(not l, '没有叫起来又不露通知的服务', l[:600])
    open_app('')
    say(turn(True), '仪表盘又打开了')


def long(q):
    """拿五分钟的声音当场景音，在车外放：先剪再算，Java 堆不能跟着多出上百兆"""
    me = alive()['']

    def heap(act, sec):
        """办一件事，看主进程的 Java 堆最多到多少：(之前, 最多)，MB。两样一起看：一秒几次问系统，和它自己回收内存时写的那几行。还有这段时间里几秒在响"""
        size = lambda: int((re.search(r'Dalvik Heap +(?:\d+ +){4}(\d+) +(\d+)', sh(f'dumpsys meminfo {me}')) or [0, 0, 0])[2]) / 1024
        sh('logcat -c')
        was, got, rung, t = size(), [], [], time.time()
        act()
        while time.time() - t < sec or not got:
            got.append(size())
            if APP.run('refresh().then(() => !!(S.now && S.now.sounding))'):
                rung.append(time.time() - t)
        gc = [float(a) * (.001 if u == 'KB' else 1) for a, u in re.findall(rf' {me} +\d+ I {CAR}[^\n]*GC freed[^\n]*free, (\d+)(KB|MB)/', sh('logcat -d'))]
        note(f'Java 堆 {was:.0f} MB，最多 {max(got + gc):.0f} MB（问了 {len(got)} 次，回收 {len(gc)} 次）' + (f'，第 {rung[0]:.0f} 到 {rung[-1]:.0f} 秒在响' if rung else ''))
        return max(got + gc) - was, rung
    with tempfile.TemporaryDirectory() as d:
        one = b''.join(struct.pack('<h', int(9000 * math.sin(i * .0627 * (1 + i / 90000)))) for i in range(44100))
        with wave.open(d + '/long.wav', 'wb') as f:
            f.setparams((1, 2, 44100, 0, 'NONE', ''))
            f.writeframes(one * 298)
        adb('push', d + '/long.wav', '/data/local/tmp/long.wav', timeout=180)
    own('cp /data/local/tmp/long.wav files/long.wav')
    sh('rm -f /data/local/tmp/long.wav')
    lib = {}
    note('导入五分钟的声音：')
    heap(lambda: lib.update(api('import', path=f'/data/user/{ME}/{CAR}/files/long.wav')), 4)
    own('rm -f files/long.wav')
    with horn():
        for key, loop, what in (('park', False, '停车，放一遍'), ('hazard', True, '双闪，循环')):
            note(f'{what}：先选上它，再在车外试听')
            # 车外喇叭一口气响了二十秒，要歇一会儿才肯再响
            a, _ = heap(lambda: api('scene/set', key=key, on=True, out=True, loop=loop, sound='lib:' + lib['id']), 25)
            b, rung = heap(lambda: api('scene/test', key=key), 26)
            say(max(a, b) < 80 and alive()[''] == me, f'{what}：没有多占上百兆内存', (a, b))
            say(rung and 15 < rung[-1] - rung[0] < 22, f'{what}：响了二十秒，自己停', rung)
        api('sound/delete', id=lib['id'])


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
    r = json.loads(APP.run("""(async () => { const nap = ms => new Promise(ok => setTimeout(ok, ms)), bad = [];
      for (const id of ['panel', 'cluster', 'hud', 'eyes', 'set']) for (let ms = 0; ms <= 400; ms += 20) {
        deckSide('talk'); deckAge(true); await nap(40); deckGo(id); await nap(ms);
        try { deckSide('talk'); } catch (e) { bad.push(id + ' ' + ms + ' ' + e.message); }
        await nap(30); if (tab === 'deck' || DK.frame || !document.querySelector('#view').children.length) bad.push(id + ' ' + ms + ' 没换过去');
      } return JSON.stringify(bad); })()"""))
    say(not r, '一页刚开始打开就换去喊话那边，105 次都换过去了', r)
    page('panel')
    for x in names:
        go(x)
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


def finger(sel, text=''):
    """手指点网页里的一样东西：上面写着 text 的头一个。先找喊话这边的，没有再找座舱那一页里的。返回“”，或者为什么没点成"""
    r = APP.run("""((sel, text) => { const f = DK.frame, pick = d => [].filter.call(d.querySelectorAll(sel), e => e.getBoundingClientRect().width && e.textContent.indexOf(text) >= 0)[0];
      let d = document, o = {left: 0, top: 0}, e = pick(d); if (!e && f) { o = f.getBoundingClientRect(); d = f.contentDocument; e = pick(d); }
      if (!e) return '没有';
      const s = e.getBoundingClientRect(); if (s.top < 0 || o.top + s.bottom > innerHeight) e.scrollIntoView({block: 'center'});
      const b = e.getBoundingClientRect(), x = b.left + b.width / 2, y = b.top + b.height / 2;
      let t = document.elementFromPoint(o.left + x, o.top + y); if (t === f && d !== document) t = d.elementFromPoint(x, y);
      return t && e.contains(t) ? JSON.stringify([(o.left + x) * devicePixelRatio, (o.top + y) * devicePixelRatio]) : '被盖住了：' + (t && (t.className || t.tagName)); })""" + f'({json.dumps(sel)}, {json.dumps(text)})')
    if r[:1] != '[':
        return f'{sel} {text} {r}'
    at = inner('BoardActivity', 'visible')
    tap(*(v + at[i] for i, v in enumerate(json.loads(r))))
    return ''


def setup(q):
    """「设置 → 通用」的“常用功能”直接到座舱那一项，按返回回到通用；座舱「设置 → 手机」里的开关和二维码。都用手指点"""
    q.gear('P')
    for o in ('cluster', 'hud'):
        do('stop', out=o)
    back = lambda: sh('input keyevent BACK')
    # 在哪：喊话这边是“页 哪一项”，座舱是“页 哪一项 标题”
    where = lambda: APP.run("tab !== 'deck' ? tab + ' ' + page : DK.at + ' ' + (DK.frame && DK.frame.className === 'on' && DK.at === 'set' ? DK.frame.contentWindow.eval('at') + ' ' + (DK.frame.contentDocument.querySelector('.top h1') || {}).textContent : '')")
    sheeted = lambda: APP.run("sheetPaint ? document.querySelector('#sheet h2').textContent : ''")

    def hand(sel, text, want, what, sec=12):
        """点一下，看到没到该到的地方。返回几秒"""
        t = time.time()
        no = finger(sel, text)
        ok = not no and wait(lambda: where() == want, sec, .05)
        say(ok, what, no or where())
        return time.time() - t

    def gen():
        APP.run("deckSide('talk'); 1")
        finger('[data-tab=setup]')
        wait(lambda: where().startswith('setup'), 5, .1)
        hand('.list .item', '通用', 'setup gen', '喊话这边，打开“设置 → 通用”')
    # 这种车机没有现成的配置，座舱的设置页会先问一句是不是这款车。答过就不再问
    asked = lambda: APP.run("!!(DK.frame && DK.frame.page === 'set' && DK.frame.ok && DK.frame.contentWindow.eval('Sheet.is()'))")
    page('set')
    if wait(asked, 6):
        no = finger('#sheet .btn', '先用着')
        wait(lambda: not asked(), 3, .1)
        time.sleep(1)
        APP.run("deckSide('talk'); deckAge(true); 1")
        page('set')
        say(not no and not wait(asked, 4), '问过是不是这款车、答了“先用着”，再打开就不问了', no)
    gen()
    say(APP.run("document.querySelector('.detail .scroll').innerText").find('常用功能') >= 0, '通用里有“常用功能”')
    look('常用功能', 'center')
    often = (('heat', '方向盘加热'), ('media', '图片和视频'), ('files', '文件'))
    for how in ('座舱那一页没打开过', '座舱那一页留着'):
        took = []
        for k, name in often:
            if how == '座舱那一页没打开过':
                APP.run('deckAge(true); 1')
            took.append(hand('[data-do^=deckItem]', name, f'set {k} {name}', f'{how}，点“{name}”，直接到座舱的那一项'))
            time.sleep(.6)
            look(f'常用功能-{k}', 'center')
            back()
            say(wait(lambda: where() == 'setup gen', 5, .05), f'{name}：按返回，回到通用', where())
        note(f'{how}：点下去到看见 ' + '、'.join(f'{x:.1f}' for x in took) + ' 秒')
    r = []
    for i in range(12):
        APP.run('deckAge(true); 1')
        finger('[data-do^=deckItem]', often[i % 3][1])
        time.sleep(i * .03)
        back()
        if not wait(lambda: where() == 'setup gen' and not APP.run('!!DK.frame') and '常用功能' in APP.run("document.querySelector('#view').innerText"), 4, .1):
            r.append(f'{i * 30} 毫秒 {where()}')
            back()
            time.sleep(1)
            gen()
    say(not r, '进去马上按返回，12 次都回到了通用', r)
    # 再进一层，返回一层一层退
    hand('[data-do^=deckItem]', '文件', 'set files 文件', '又进了“文件”')
    inside = lambda: APP.run("DK.frame.contentDocument.querySelector('.scroll').innerText.slice(0, 300)")
    time.sleep(1)
    top = inside()
    no = finger('.scroll [data-do]', 'Download')
    say(not no and wait(lambda: inside() != top, 5), '点开一个文件夹', no or inside())
    back()
    say(wait(lambda: inside() == top, 5) and where() == 'set files 文件', '按返回，先退出文件夹', f'{where()} {inside()[:60]}')
    back()
    say(wait(lambda: where() == 'setup gen', 5), '再按返回，回到通用', where())
    # 进来以后自己换了页，就不再是“从通用来的”
    hand('[data-do^=deckItem]', '图片和视频', 'set media 图片和视频', '又进了“图片和视频”')
    finger('[data-tab="deck:cluster"]')
    wait(lambda: where().startswith('cluster'), 20)
    back()
    say(wait(lambda: where().startswith('panel'), 20), '自己换去仪表以后，按返回是回面板', where())
    # 座舱歇着的时候
    time.sleep(1.5)
    gen()
    if say(wait(lambda: ':cockpit' not in alive(), 100, 1), '座舱没人看，自己歇了', alive()):
        t = hand('[data-do^=deckItem]', '方向盘加热', 'set heat 方向盘加热', '座舱歇着，点“方向盘加热”也能到', 30)
        time.sleep(1)
        look('常用功能-座舱歇着', 'center')
        ok = wait(lambda: ':cockpit' in alive() and APP.run('!!S.deck.up') and '没有启动' not in APP.run("(document.querySelector('.dk .down') || {}).innerText || ''"), 30, .2)
        say(ok, '座舱跟着起来了', alive())
        note(f'座舱歇着时：{t:.1f} 秒看见那一项')
    back()
    say(wait(lambda: where() == 'setup gen', 5), '按返回，还是回到通用', where())

    # ------------------------------------------------------------ 座舱「设置 → 手机」
    finger('[data-do="deckSide:deck"]')
    wait(lambda: APP.run("tab === 'deck'"), 10)
    finger('[data-tab="deck:set"]')
    wait(lambda: where().startswith('set'), 30)
    hand('.list .item', '手机', 'set phone 手机', '座舱里打开“设置 → 手机”')
    text = lambda: APP.run("DK.frame.contentDocument.querySelector('.scroll').innerText").replace('\n', ' ')
    time.sleep(1)
    look('座舱-手机', 'center')
    for on in (False, True):
        no = finger('[data-do=phone].sw')
        say(not no and wait(lambda: APP.run('S.phone.on') == on and ('当前连接' in text()) == on, 6), f'“允许手机连接”点一下，{"开" if on else "关"}了', no or text())
        time.sleep(1)
        say(api('state')['phone']['on'] == on, '真的' + ('开' if on else '关') + '了', api('state')['phone'])
    for v, row, title, shut, how in (('qr', '安装手机端', '手机当话筒', lambda: finger('#sheet .x'), '点右上角的叉'), ('in', '网页传文件', '手机传入', back, '按返回')):
        no = finger(f'[data-do=phone][data-v={v}]')
        say(not no and wait(lambda: sheeted() == title, 5), f'“{row}”的二维码弹出来了', no or sheeted())
        got = wait(lambda: APP.run("(l => l.length && l.every(x => x.naturalWidth > 50))([].slice.call(document.querySelectorAll('#sheet .qr img')))"), 8)
        say(got, '二维码画出来了', APP.run("document.querySelector('#sheet').innerText"))
        time.sleep(.6)
        look('座舱-' + row, 'center')
        box = APP.run("(b => JSON.stringify([b.left, b.top, b.right, b.bottom]))(document.querySelector('#sheet').getBoundingClientRect())")
        note(f'{title}，位置 {box}：' + APP.run("document.querySelector('#sheet').innerText").replace('\n', ' '))
        was = where()
        shut()
        say(wait(lambda: not sheeted(), 5) and where() == was, f'{how}，弹层收起，还在座舱的手机这一项', f'{sheeted()} {where()}')
        hand('.list .item', '诊断', 'set check 诊断', '座舱照常能点')
        hand('.list .item', '手机', 'set phone 手机', '换回来')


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


# ---------------------------------------------------------------- 手机 App 上看摄像头

NX, NY = 32, 24


def snap():
    """中控这一屏原样的点：(宽, 高, 一点四个字节)"""
    d = adb('exec-out', 'screencap', raw=True)
    w, h = struct.unpack('<II', d[:8])
    return w, h, d[len(d) - w * h * 4:]


def dots(s, b, step=2):
    """这一块里的点，隔几个取一个"""
    w, h, d = s
    return [d[(y * w + x) * 4:(y * w + x) * 4 + 4] for y in range(max(0, round(b[1])), min(h, round(b[3])), step) for x in range(max(0, round(b[0])), min(w, round(b[2])), step)]


def small(s, box, wide=0):
    """这一块缩成 32×24 个亮度。给了宽高比 wide，就只取正中那个比例的一块"""
    w, h, d = s
    l, t, r, b = box
    if wide:
        x, y = min(r - l, (b - t) * wide) / 2, min(b - t, (r - l) / wide) / 2
        l, t, r, b = (l + r) / 2 - x, (t + b) / 2 - y, (l + r) / 2 + x, (t + b) / 2 + y
    o = []
    for j in range(NY * 3):
        for i in range(NX * 3):
            k = (min(h - 1, int(t + (b - t) * (j + .5) / NY / 3)) * w + min(w - 1, int(l + (r - l) * (i + .5) / NX / 3))) * 4
            o.append((d[k] * 3 + d[k + 1] * 6 + d[k + 2]) / 10)
    return [sum(o[(j * 3 + a) * NX * 3 + i * 3 + c] for a in range(3) for c in range(3)) / 9 for j in range(NY) for i in range(NX)]


def like(a, b):
    """两张小图有多像：1 是一样，0 是不相干，负的是反着"""
    p, q = sum(a) / len(a), sum(b) / len(b)
    return sum((x - p) * (y - q) for x, y in zip(a, b)) / max(1e-9, sum((x - p) ** 2 for x in a) * sum((y - q) ** 2 for y in b)) ** .5


def same(a, b):
    """(整张像不像, 上下有没有反)。后一样只比不对称的地方，反了就是负的"""
    ud = lambda m: [m[j * NX + i] - m[(NY - 1 - j) * NX + i] for j in range(NY) for i in range(NX)]
    return round(like(a, b), 2), round(like(ud(a), ud(b)), 2)


def lean(s, box):
    """假的摄像头自己画在顶上的那块牌子，字比牌子的正中偏左一点。偏左是负的，左右反了就是正的，几千分之几；看不见字是 None"""
    w, h, d = s
    l, t, r, b = box
    lit = [x for x in range(round(l + (r - l) * .4), round(l + (r - l) * .6))
           if any(min(d[(y * w + x) * 4:(y * w + x) * 4 + 3]) > 150 for y in range(round(t + (b - t) * .045), round(t + (b - t) * .1)))]
    return round(((lit[0] + lit[-1] + 1) / 2 - (l + r) / 2) / (r - l) * 1000) if lit else None


def edge(s, box, far=5):
    """这一格的画面画到哪：左上右下各比框多出去几个点，往里缩是负的。全黑是 None"""
    w, h, d = s
    l, t, r, b = map(round, box)
    lit = lambda x, y: 0 <= x < w and 0 <= y < h and max(d[(y * w + x) * 4:(y * w + x) * 4 + 3]) > 24
    col, row = lambda x: any(lit(x, y) for y in range(t, b, 3)), lambda y: any(lit(x, y) for x in range(l, r, 3))
    o = [next((k for k in range(far, -40, -1) if f(k)), None) for f in (lambda k: col(l - k), lambda k: row(t - k), lambda k: col(r - 1 + k), lambda k: row(b - 1 + k))]
    return None if None in o else o


def phoneeye(q):
    """手机 App 上看车外的摄像头。App 装在同一台模拟器里，连 127.0.0.1，屏先改成手机那样"""
    z = zipfile.ZipFile(io.BytesIO(adb('exec-out', 'cat', re.search(r'package:(\S+)', sh(f'pm path --user {ME} {CAR}'))[1], raw=True, timeout=180)))
    if 'assets/phone/CarTalkPhone.apk' not in z.namelist():
        return say(False, '车机包里没有手机端：先打手机端，再打车机端')
    f = OUT / 'phone.apk'
    f.write_bytes(z.read('assets/phone/CarTalkPhone.apk'))

    # 车机自己的影像页是什么样，等会儿拿来对
    around(q)
    page('eyes')
    say(wait(lambda: len(tiles()) == 4 and not any(x[0] for x in tiles().values()), 60, .3), '车机上四路都有画面', tiles())
    time.sleep(1)
    s, l = snap(), tiles()
    ours = {k: small(s, x[1:]) for k, x in l.items()}
    _, a, b, c, d = l['q6']
    look('手机看-车机上的', 'center')
    leave()
    try:
        # 车机的悬浮球、“有人在看摄像头”那一条，和手机的画面挤在同一块屏上了，先不让它们出来。系统头一次全屏时的那张说明也先点掉
        sh(f'appops set --user {ME} {CAR} SYSTEM_ALERT_WINDOW deny; settings put --user {ME} secure immersive_mode_confirmations confirmed; wm size 1080x2340; wm density 440')
        adb('uninstall', TEL)
        r = adb('install', '-g', f, timeout=180)
        if 'Success' not in r:
            return say(False, '手机端装上了', r[-600:])
        eyeing(q, ours, (c - a) / (d - b))
    finally:
        sh(f'am force-stop {TEL}; wm size reset; wm density reset; appops set --user {ME} {CAR} SYSTEM_ALERT_WINDOW allow')
        time.sleep(2)


def eyeing(q, ours, wide):
    """ours 是车机影像页上四路各是什么样。那边每格宽高比是 wide，上下裁掉了一点；手机上是整张"""
    run = PHONE.run
    names = {v: k for k, v in SEATS.items()}
    there = lambda: inner('MainActivity')
    words = lambda: [x for x in json.loads(run('JSON.stringify(EY.list.map((c, i) => c && EY.say[i]))')) if x is not None]
    live = lambda: run("EY.on && EY.list.every((c, i) => !c || EY.say[i] === '')")
    text = lambda: run("(document.querySelector('.scroll') || {}).innerText || ''").replace('\n', ' ')
    saved = lambda: [x['name'] for x in do('files', do='list', root='disk', path='Pictures')['items'] if x['name'].startswith('车外 ')]

    def spot(sel):
        """网页里这一样东西在屏上哪里：左上右下"""
        at = there()
        b = json.loads(run(f"""JSON.stringify((e => {{ const b = e.getBoundingClientRect(), k = devicePixelRatio; return [b.left * k, b.top * k, b.right * k, b.bottom * k]; }})(document.querySelector({json.dumps(sel)})))"""))
        return [b[i] + at[i % 2] for i in range(4)]

    def touch(sel):
        """手指点它"""
        b = spot(sel)
        tap((b[0] + b[2]) / 2, (b[1] + b[3]) / 2)

    def cells():
        """网页留出来的几格：[(第几格, 哪一路, 左, 上, 右, 下)]"""
        at = there()
        return [(i, k, *(x + at[n % 2] for n, x in enumerate(b))) for i, k, *b in json.loads(run("""JSON.stringify([].map.call(document.querySelectorAll('#eye .ey'), (e, i) => {
            const b = e.getBoundingClientRect(), k = devicePixelRatio; return EY.list[i] && b.width ? [i, EY.list[i].id, b.left * k, b.top * k, b.right * k, b.bottom * k] : null; }).filter(Boolean))"""))]

    def mine(s, b, k):
        """画在 b 这一格里的是不是第 k 路：(天的颜色对不对, 整张像不像, 上下反没反, 左右反没反)"""
        x, w, h, d = b[0] + (b[2] - b[0]) * .7, *s
        p = [d[(y * w + i) * 4:(y * w + i) * 4 + 3] for y in range(round(b[1]) + 2, min(h, round(b[1]) + 30)) for i in range(round(x) - 15, min(w, round(x) + 15))]
        r = SKY[names[k]](*(sum(c[i] for c in p) // len(p) for i in range(3))), *same(ours[k], small(s, b, wide)), lean(s, b)
        return r[0] and r[1] > .6 and r[2] > .6 and (r[3] or 0) < 0, r

    def check(what, n=4):
        """这一屏上的几格：是不是它自己那一路，反没反，是不是正好画在框里，字和按钮看不看得见"""
        time.sleep(1)
        s, l = snap(), cells()
        look('手机看-' + what, 'center')
        got = {names[k]: mine(s, b, k) for i, k, *b in l}
        if not say(len(l) == n and all(x[0] for x in got.values()), f'{what}：每一格都是它自己那一路，没有左右反、上下倒', got) and not l:
            return s, l
        off = {names[k]: edge(s, b) for i, k, *b in l}
        say(all(x and max(map(abs, x)) <= 3 for x in off.values()), f'{what}：画面正好在网页留的框里', f'{off} {l}')
        lit = lambda b: sum(min(p[:3]) > 190 for p in dots(s, b)) / max(1, len(dots(s, b)))
        seen = [round(lit(spot(f'#eye .ey:nth-of-type({i + 1}) b')), 2) for i, *_ in l] + [round(lit(spot(f'#eye footer .btn:nth-of-type({i})')), 2) for i in (1, 2)]
        say(all(.01 < x < .8 for x in seen), f'{what}：名字和按钮没有被盖住', seen)
        return s, l

    def fits(what):
        """网页正好占满系统栏以外的那一块。多让一次、少让一次，按钮就点不准了"""
        l, t, r, b = there()
        w, h = json.loads(run('JSON.stringify([innerWidth * devicePixelRatio, innerHeight * devicePixelRatio])'))
        say(abs(w - r + l) < 4 and abs(h - b + t) < 4, f'{what}：网页正好占满系统栏以外的那一块', f'{w:.0f}×{h:.0f}，该是 {r - l}×{b - t}')

    flat = lambda: run('innerWidth > innerHeight')
    def wish():
        """手机 App 现在要横着还是竖着：13 手机怎么拿就怎么转，1 竖着，6 横着"""
        l = [x for x in sh('dumpsys window tokens').split('AppWindowToken{') if TEL in x.split('\n')[0] and 'mOrientation=' in x]
        return int(re.search(r'mOrientation=(-?\d+)', l[0])[1]) if l else None

    def turn(over):
        """把手机横过来、竖回来。这台模拟器是车机，屏不会转，改成换一个尺寸：App 收到的和真转了一样"""
        sh('wm size ' + ('2340x1080' if over else '1080x2340'))
        return wait(lambda: flat() == over, 10)

    def start():
        """点开，到四路都有画面用了几秒"""
        t = time.time()
        touch('.eyes')
        return wait(live, 40, .1) and time.time() - t

    # ---------------------------------------------------------------- 配对
    sh(f'am start -n {TEL}/.MainActivity')
    say(wait(lambda: run('!!(window.Q && window.eyeOpen)'), 60, 1), '手机 App 打开了')
    past(PHONE)
    run("api('me/join', {host: '127.0.0.1'}); 1")
    say(wait(lambda: api('state')['phone']['ask'], 20), '手机 App 来配对，车机上问了', run('JSON.stringify([Q.phase, Q.why])'))
    api('phone', op='allow')
    say(wait(lambda: run('!!on() && deckHas()'), 20), '连上了，有「座舱」这一页', run('JSON.stringify([Q.phase, Q.why])'))
    touch('[data-tab=deck]')
    say(wait(lambda: '投屏' in text(), 15), '「座舱」页读到了车机的情况', text())

    # ---------------------------------------------------------------- 看不了、投不了的时候写的什么
    o = next((o for o in state()['outs'] if not o['trusted']), None)
    if o:
        say('第一次要停好车、挂 P 挡，在车机「座舱 → ' in text(), '没在车上投过的屏：写了要先在车机上投', text())
        note('没投过的屏，手机上写：' + text()[-120:])
    do('camSet', set={'remote': False})
    say(wait(lambda: '手机远程看' in text() and not run("!!document.querySelector('[data-do=eyeOpen]')"), 12), '车机上没开「手机远程看」：写了去哪里打开', text())
    note('没开远程看，手机上写：' + text()[:90])
    do('camSet', set={'ring': False, 'remote': True})
    say(wait(lambda: '打开「环视摄像头」才能看' in text(), 12), '环视没打开：也写了', text())
    around(q)
    say(wait(lambda: run("!!document.querySelector('[data-do=eyeOpen]')"), 12), '都打开了，能点了', text())

    # ---------------------------------------------------------------- 一起看、放大、横过来
    n = start()
    say(n, '点开以后四路都有画面', words())
    note(f'点开到四路都有画面 {n or 0:.1f} 秒')

    def lit():
        """手机 App 让不让屏幕自己熄"""
        PHONE.part()
        time.sleep(1)
        return 'KEEP_SCREEN_ON' in sh("dumpsys window windows | grep -A9 'Window{.*MainActivity}:'")
    say(lit(), '看着的时候屏幕不自己熄')
    a, l = check('四路')
    time.sleep(.4)
    b = snap()
    far = {names[k]: round(apart(dots(a, x), dots(b, x), 10), 2) for i, k, *x in l}
    say(min(far.values()) > .01, '四路都在动', far)
    say(wish() == 13, '看的时候，手机怎么拿画面就怎么转', wish())
    say(turn(True), '手机横过来拿，网页也横过来')
    check('横着拿')
    say(turn(False), '竖着拿，又竖回来')
    check('又竖着拿')
    touch('#eye .ey:nth-of-type(2)')
    say(wait(lambda: run('EY.big') == 1, 5), '点「后」，它放大了')
    a, l = check('放大')
    say(len(l) == 4 and l[1][4] - l[1][2] > 2.5 * (l[0][4] - l[0][2]), '放大的那一格比别的大得多', l)
    touch('#eye footer .btn:nth-of-type(2)')
    say(wait(lambda: wish() == 6, 5) and turn(True), '点「横过来」，App 要横着了', wish())
    check('横着放大')
    touch('#eye .ey:nth-of-type(2)')
    say(wait(lambda: run('EY.big') == -1, 5), '再点一下，回到四路')
    check('横着四路')
    touch('#eye footer .btn:nth-of-type(2)')
    say(wait(lambda: wish() == 1, 5) and turn(False), '点「竖回来」，App 要竖着了', wish())
    check('竖回来')
    touch('#eye .ey:nth-of-type(3)')
    wait(lambda: run('EY.big') == 2, 5)
    sh('input keyevent BACK')
    say(wait(lambda: run('EY.big') == -1 and run('EY.on'), 5), '放大时按返回键，先回到四路')

    # ---------------------------------------------------------------- 截图
    def photo(what, want):
        """点「截图」，看存进相册的那张。want 是里面该有哪几路，几个一行"""
        was = saved_or_none()
        touch('#eye footer .btn:nth-of-type(1)')
        new = wait(lambda: [x for x in saved_or_none() if x not in was], 15)
        if not say(new, f'{what}：截图存进了相册', run("document.querySelector('#toast').textContent")):
            return
        pics = f'--user {ME} --uri content://media/external/images/media'
        k = wait(lambda: re.search(rf'_id=(\d+), _display_name={re.escape(new[0])}', sh(f'content query {pics} --projection _id:_display_name')), 10)
        b = adb('exec-out', f'content read {pics}/{k[1]}', raw=True) if k else b''
        (OUT / f'手机看-{what}-存的.jpg').write_bytes(b)
        cols = 2 if len(want) > 1 else 1
        w, h, px = json.loads(run("""(b => new Promise(ok => { const i = new Image(), c = document.createElement('canvas'), g = c.getContext('2d');
            i.onerror = () => ok('[0, 0, []]'); i.onload = () => { c.width = %d; c.height = %d; g.drawImage(i, 0, 0, c.width, c.height); ok(JSON.stringify([i.naturalWidth, i.naturalHeight, [].slice.call(g.getImageData(0, 0, c.width, c.height).data)])); };
            i.src = 'data:image/jpeg;base64,' + b; }))('%s')""" % (cols * 384, len(want) // cols * 288, base64.b64encode(b).decode())))
        s = cols * 384, len(want) // cols * 288, bytes(px)
        got = {names[k]: mine(s, (i % cols * 384, i // cols * 288, i % cols * 384 + 384, i // cols * 288 + 288), k) for i, k in enumerate(want)} if px else {}
        say(px and all(x[0] for x in got.values()), f'{what}：存的图和看到的一样，没有反', f'{w}×{h} {got}')
        note(f'{what}：{new[0]}，{w}×{h}，{len(b) // 1024} KB')

    def saved_or_none():
        try:
            return saved()
        except Refused:
            return []
    photo('一起截', [k for i, k, *b in cells()])
    touch('#eye .ey:nth-of-type(2)')
    wait(lambda: run('EY.big') == 1, 5)
    photo('单独截一路', [SEATS['rear']])
    touch('#eye .ey:nth-of-type(2)')
    wait(lambda: run('EY.big') == -1, 5)

    # ---------------------------------------------------------------- 切到后台、断了再接上
    gone = lambda: len(logs('摄像头', '没有人在远程看了'))
    color = lambda p: sum(max(x[:3]) - min(x[:3]) > 40 for x in p) / len(p)
    dark = lambda: all(color(dots(s, b)) < .005 for s in [snap()] for i, k, *b in cells())
    n = gone()
    leave()
    say(wait(lambda: gone() > n, 12), '切到后台，车机那边就停了', logs('摄像头')[-3:])
    sh(f'am start -n {TEL}/.MainActivity')
    t = time.time()
    say(wait(lambda: 'MainActivity' in front() and not live(), 5, .05) is not None and wait(live, 40, .1), '回来接着出画面', words())
    note(f'回来 {time.time() - t:.1f} 秒四路都有了')
    check('回来以后')
    n = gone()
    sh('input keyevent 223')
    say(wait(lambda: gone() > n, 12), '锁屏也停', logs('摄像头')[-3:])
    sh('input keyevent 224; wm dismiss-keyguard')
    say(wait(live, 40, .1), '亮屏又有了', words())

    own(f"kill -9 {alive()[':cockpit']}")
    t = time.time()
    say(wait(lambda: all(words()), 10, .1), '座舱的进程没了：每一格都写着原因', words())
    note('座舱没了，手机上写：' + '、'.join(sorted(set(words()))))
    say(dark(), '画面涂黑了，不留旧的')
    say(wait(lambda: all('车机「座舱 → 影像」里点「再试一次」' in x for x in words()), 60, .2), '座舱起来了。上次没有正常关，要在车机上点一下才开：手机上写了去哪里点', words())
    note(f'{time.time() - t:.1f} 秒后座舱起来了，手机上写：' + '、'.join(sorted(set(words()))))
    do('camAgain')
    t = time.time()
    say(wait(live, 60, .1), '在车机上点了「再试一次」：手机自己回来', words())
    note(f'{time.time() - t:.1f} 秒后四路都回来了')

    q.stop()
    t = time.time()
    say(wait(lambda: all(words()), 20, .1), '仪表系统断了：每一格都写着原因', words())
    say(dark(), '也涂黑了')
    time.sleep(8)
    note('仪表系统断了，手机上写：' + '、'.join(sorted(set(words()))))
    q.start()
    q.gear('P')
    t = time.time()
    say(wait(live, 120, .2), '仪表系统好了以后自己回来', words())
    note(f'{time.time() - t:.0f} 秒后四路都回来了')
    check('断过以后')

    do('camSet', set={'remote': False})
    say(wait(lambda: all('远程看' in x for x in words()), 10, .1), '正看着时车机上关掉「手机远程看」：写了原因', words())
    note('正看着被关掉，手机上写：' + '、'.join(sorted(set(words()))))
    do('camSet', set={'remote': True})
    if not wait(live, 8, .1):
        touch('#eye .ey:nth-of-type(1)')
    say(wait(live, 40, .1), '车机上又打开了：接着看', words())

    # ---------------------------------------------------------------- 只有一路
    touch('#eye .back')
    say(wait(lambda: not run('EY.on'), 5), '点左上角退出来')
    run("DK.s.cams.list = DK.s.cams.list.filter(c => c.seat === 'left'); eyeOpen(); 1")       # 一口气做完，不然几秒一次的刷新又把四路带回来
    say(wait(live, 40, .1), '只有一路的车，也打得开', words())
    a, l = check('只有一路', 1)
    touch('#eye .back')
    wait(lambda: not run('EY.on'), 5)
    wait(lambda: run('DK.s.cams.list.length') == 4, 15)

    fits('有背景')
    run("api('me/bg/clear')")
    time.sleep(2)
    fits('不用背景')
    if say(start(), '手机不用背景，也打得开', words()):
        check('不用背景')
        turn(True)
        check('不用背景横着')
        turn(False)
        touch('#eye .back')
        wait(lambda: not run('EY.on'), 10)
        time.sleep(1)
        fits('不用背景，看完退出来')
    run("api('me/bg/clear', {own: true})")
    time.sleep(2)
    fits('又用背景')

    # 横着看的时候，画网页的进程没了
    say(start(), '再打开', words())
    touch('#eye footer .btn:nth-of-type(2)')
    wait(lambda: wish() == 6, 5)
    turn(True)
    n, me = gone(), alive(TEL)['']
    PHONE.crash()
    say(wait(lambda: run("typeof old === 'undefined' && !!(window.Q && window.eyeOpen)"), 30, .5) and alive(TEL)[''] == me, '看着的时候网页没了：换上新的，手机 App 没跟着没', alive(TEL))
    say(wait(lambda: gone() > n, 12), '车机那边也停了', logs('摄像头')[-3:])
    say(wait(lambda: wish() == 1, 10), '又要竖着了', wish())
    turn(False)
    touch('[data-tab=deck]')
    say(wait(lambda: run("!!document.querySelector('[data-do=eyeOpen]')"), 15), '还能再点开', text())

    # ---------------------------------------------------------------- 开开关关、一直开着
    def shut():
        """退出来，返回界面顿了几毫秒：一秒里相邻两次重画最久隔了多久"""
        run('last = gap = 0; (function f() { const t = performance.now(); if (last) gap = Math.max(gap, t - last); last = t; if (gap >= 0) requestAnimationFrame(f); })(); 1')
        time.sleep(.3)
        run('gap = 0')
        touch('#eye .back')
        wait(lambda: not run('EY.on'), 5)
        time.sleep(1)
        return round(run('(g => { gap = NaN; return g; })(gap)'))

    def now():
        """收过垃圾以后，手机 App 占多少：(内存, 线程, 文件, 网页的内存, 看摄像头的线程)"""
        sh(f'run-as {TEL} --user {ME} kill -10 {alive(TEL)[""]}')
        PHONE.call('HeapProfiler.collectGarbage')
        time.sleep(3)
        w = weigh(TEL)
        return (*w[''][:3], w['/网页'][0], len(re.findall(r'(?m)^(?:eye-|CodecLooper|MediaCodec)', sh(f'cat /proc/{alive(TEL)[""]}/task/*/comm'))))
    say(start(), '先开关一次')
    touch('#eye .back')
    wait(lambda: not run('EY.on'), 5)
    a, slow, stuck, soon = now(), [], [], []
    for i in range(20):
        t = start()
        slow.append(t or 99)
        stuck.append(shut())
        if i % 4 == 3:          # 还没出画面就走
            for k in range(3):
                touch('.eyes')
                wait(lambda: run('EY.on'), 5, .05)
                time.sleep(.2 * k)
                soon.append(shut())
    b = now()
    slow.sort()
    note(f'退出来的那一下，界面停顿几毫秒：有画面时 {sorted(stuck)}，还没出画面时 {sorted(soon)}')
    say(max(stuck + soon) < 450, '退出来不卡', f'{stuck} {soon}')
    note(f'开关 20 次（另外 15 次还没出画面就关），四路都有画面要 {slow[0]:.1f}～{slow[-1]:.1f} 秒。内存 {a[0]:.0f} → {b[0]:.0f} MB，线程 {a[1]} → {b[1]}，文件 {a[2]} → {b[2]}，网页 {a[3]:.0f} → {b[3]:.0f} MB')
    say(slow[-1] < 40, '20 次都开得出来', slow)
    say(b[0] - a[0] < 12 and b[1] - a[1] <= 2 and b[2] - a[2] <= 6 and not b[4], '开关 20 次，内存、线程、文件都没有涨', f'{a} → {b}')
    say(start(), '再打开，放着')
    time.sleep(30)
    rows = []
    for i in range(6):
        w = weigh(TEL)
        rows.append((*w[''][:3], w['/网页'][0]))
        if i < 5:
            time.sleep(54)
    say(live() and ':cockpit' in alive(), '放着 5 分钟，四路还都有画面', words())
    note('放着 5 分钟，每分钟一次：内存 ' + '、'.join(f'{x[0]:.0f}' for x in rows) + ' MB，线程 ' + '、'.join(str(x[1]) for x in rows) + '，文件 ' + '、'.join(str(x[2]) for x in rows) + '，网页 ' + '、'.join(f'{x[3]:.0f}' for x in rows) + ' MB')
    say(min(x[0] for x in rows[-2:]) - min(x[0] for x in rows[:2]) < 8 and rows[-1][1] - rows[0][1] <= 2 and rows[-1][2] - rows[0][2] <= 6, '放着 5 分钟，内存、线程、文件都没有涨', rows)
    n = gone()
    touch('#eye .back')
    say(wait(lambda: gone() > n, 12), '退出来，车机那边就停了', logs('摄像头')[-3:])
    say(not lit(), '不看了，屏幕照常会熄')
    l = sh(f'logcat -d -v brief --pid={alive(TEL)[""]} "*:W"', 90)
    (OUT / 'phone-logcat.txt').write_text(l, encoding='utf-8')
    say('解码器没有反应' not in l, '解码器没有卡住，也没有把忙当成卡住', [x for x in l.split('\n') if '解码器没有反应' in x][:4])
    l = [x for x in l.split('\n') if re.match(r'[EF]/|W/(Eye|页面|CarLink)', x)]
    note(f'手机 App 自己记的警告和错误 {len(l)} 行' + ('，比如：' + '；'.join(l[-3:])[:400] if l else ''))


# ---------------------------------------------------------------- 重启


def steady(name):
    """稳定用过两次的屏，两分钟内断电、没了，才不上锁。这里把账补上，不用真等。座舱正跑着的话，马上就要停掉它，不然又会被它存掉"""
    f = 'files/cockpit/settings.json'
    s = json.loads(own(f'cat {f}'))
    s[f'good.{name}'] = 3
    s.pop(f'bad.{name}', None)
    own(f'echo {base64.b64encode(json.dumps(s).encode()).decode()} | base64 -d > {f}')


def boot(q):
    """车机重启：没人碰应用，仪表自己亮起来，数据也接上"""
    q.gear('P')
    do('auto', on=True)     # 前面锁过屏的话，它跟着关了
    cast()
    plain()
    turn(False)
    steady('cluster')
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


def drawers(app=CAR):
    """画网页的那几个进程，系统另外起的：{哪个进程的网页: 进程号}"""
    r = {}
    for b in sh(f'dumpsys activity services {app}').split('* ServiceRecord{')[1:]:
        pid, host = re.search(r'app=ProcessRecord\{\w+ (\d+):', b), re.search(rf'AppBindRecord\{{\w+ ProcessRecord\{{\w+ \d+:{app}([:\w]*)/', b)
        if 'SandboxedProcessService' in b.split('\n')[0] and pid and host:
            r[host[1] + '/网页'] = pid[1]
    return r


def weigh(app=CAR):
    """各进程现在占的：{进程: (内存 MB, 线程, 打开的文件, 处理器用过几秒, 图片缓存 MB, 原生堆里分出去的 MB, 起来以后画了几帧)}。
    线程不算 Binder 那一池：用到几条起几条，最多 16 条，起了就不收。
    画网页的进程里，内核自己留着的图片缓存单算：能到一百多兆，系统内存一紧就全还，不是漏。它打开了几个文件不让看，记成 0"""
    r = {}
    for who, pid in {**alive(app), **drawers(app)}.items():
        x = sh(f'dumpsys meminfo {pid} | grep -E "^ *(TOTAL|Ashmem|Native Heap) "; dumpsys gfxinfo {pid} | grep "Total frames"; echo Threads $(cat /proc/{pid}/task/*/comm | grep -vc "^Binder:"); cut -d" " -f14,15 /proc/{pid}/stat; run-as {app} --user {ME} ls /proc/{pid}/fd 2>/dev/null | wc -l')
        l, g = x.split('\n'), lambda k: int((re.search(rf'\b{k}:?\s+(\d+)', x) or [0, 0])[1])
        if g('TOTAL') and g('Threads'):
            held = g('Ashmem') if '网页' in who else 0
            heap = re.search(r'Native Heap((?: +\d+){6})', x)
            r[who] = ((g('TOTAL') - held) / 1024, g('Threads'), int(l[-1]), sum(map(int, l[-2].split())) / 100, held / 1024, int(heap[1].split()[5]) / 1024 if heap else 0, g('Total frames rendered'))
    return r


def called(who):
    return who if who[:1] == ':' else '鸣野' + who


def climb(l):
    """[(第几分钟, 多少)] 平均一分钟涨多少。两两之间的快慢排一排，取正中间的：偶尔跳一下的不算数"""
    s = sorted((b - a) / (j - i) for n, (i, a) in enumerate(l) for j, b in l[n + 1:])
    return s[len(s) // 2]


# 画一帧，模拟器的显卡驱动会让这两个进程多占几个字节，见 soak
DRIVER = {':cluster': 1800, ':hud': 700}


def soak(q, front=24, back=9):
    """投着两块屏、数据在走，座舱的页面先开着，再退到后台。每次量之前收一遍垃圾，剩下的还在涨就是漏。
    同一个画面放满 15 分钟才开始算，退到后台从第 2 分钟算：再早的是在装东西。一分钟 0.3 MB，开几个小时就是上百兆。
    :cluster 和 :hud 的内存另算，按每画一帧涨几个字节：模拟器的显卡驱动老说“还没画完”，网页内核给每帧留的记录就一直不删。
    这不是我们漏的，车机的驱动不该这样，看日志里“流畅”那一行就知道。2027-01-02 用发布的包量到 :cluster 一帧 1370 字节、:hud 445，
    先都当是驱动的，超过 DRIVER 里的数才算漏"""
    cast()
    cast('hud')
    plain()
    do('demo', on=True)
    page('panel')
    time.sleep(20)
    rows, t0 = [], time.time()
    with open(OUT / 'soak.csv', 'w', encoding='utf-8', newline='\n') as f:
        f.write('分钟,在哪,进程,内存MB,线程,打开的文件,处理器秒,图片缓存MB,原生分出去MB,一共画了几帧\n')
        for i in range(front + back + 1):
            time.sleep(max(0, t0 + i * 60 - time.time()))
            where = '前台' if i <= front else '后台'
            sh('; '.join(f'run-as {CAR} --user {ME} kill -10 {p}' for p in alive().values()))
            for p in (APP, DIAL, HUD):
                try:
                    p.run('1')
                    p.call('HeapProfiler.collectGarbage')
                except (Lost, OSError):
                    note(f'{p.who or "鸣野"}的网页没接上')
            time.sleep(1)
            w = weigh()
            rows.append((i, where, w))
            for k, v in w.items():
                f.write(f'{i},{where},{called(k)},{v[0]:.1f},{v[1]},{v[2]},{v[3]:.1f},{v[4]:.1f},{v[5]:.1f},{v[6]}\n')
            f.flush()
            note(f'{i} 分钟 {where}　' + '　'.join(f'{called(k)} {v[0]:.1f}{f"+{v[4]:.0f}" if v[4] else ""}MB（原生 {v[5]:.1f}） {v[1]}线程 {v[2]}文件' for k, v in w.items()))
            if i == front:
                # 退到后台时演示数据会自己停，换成假的 QNX 一直报着车速
                leave()
                q.gear('D')
                q.road = True
    q.road = False
    q.gear('P')
    q.say('speed', 0)
    l = logs('投屏', '重开')
    say(not l, '画面一直没有收掉重开（有的话多半是电脑太忙，这一轮不作数）', l[-3:])
    for where, skip in (('前台', 15), ('后台', front + 3)):
        part = [(i, w) for i, h, w in rows if h == where and i >= skip]
        for who in ('', ':cockpit', ':cluster', ':hud', '/网页', ':cluster/网页', ':hud/网页'):
            l = [(i, w[who]) for i, w in part if who in w]
            if len(l) < 5:
                say(False, f'{where}：{called(who)} 一直在', len(l))
                continue
            name, (a, b) = called(who), (l[0][1], l[-1][1])
            up = [climb([(i, v[k]) for i, v in l]) for k in (0, 5, 1, 2, 6)]
            one = max(up[:2]) * 1048576 / max(1, up[4]) if who in DRIVER else 1e9
            say((max(up[:2]) < .3 or one < DRIVER.get(who, 0)) and up[2] < .3 and up[3] < .5, f'{where}：{name} 没有一直涨', f'每分钟 内存 {up[0]:+.2f} MB，原生 {up[1]:+.2f} MB，线程 {up[2]:+.2f}，文件 {up[3]:+.2f}')
            note(f'{where} {name}：内存 {a[0]:.1f} → {b[0]:.1f} MB（每分钟 {up[0]:+.2f}），原生 {a[5]:.1f} → {b[5]:.1f}（{up[1]:+.2f}），线程 {a[1]} → {b[1]}，文件 {a[2]} → {b[2]}，处理器 {(b[3] - a[3]) / (l[-1][0] - l[0][0]) / 60 * 100:.0f}%'
                 + (f'，图片缓存 {a[4]:.0f} → {b[4]:.0f} MB' if '网页' in who else '') + (f'，每分钟画 {up[4]:.0f} 帧，一帧涨 {one:.0f} 字节' if one < 1e9 else ''))
    open_app()


# ---------------------------------------------------------------- 开头和结尾

PARTS = {f.__name__: f for f in (heat, media, motion, charge, music, navi, can, feeder, why, ring, lamp, lull, strip, cams, jam, ball, howl, capture, gone, crash, freeze, rough, long, pages, setup, phone, phoneeye, boot)}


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
    past(APP)
    say(turn(True) and page('cluster'), '仪表盘打开了', APP.run('JSON.stringify(S.deck)'))
    if not state()['qnx']:
        do('qnxlink', on=True)
    plain()
    hush()


def hush():
    """网上有比它新的版本，它会弹窗来问，正好盖住要看的地方：点“忽略此版本”"""
    wait(lambda: api('update')['up']['state'] != 'check', 20, 1)
    if api('update')['up']['ver']:
        api('update', op='skip')
        APP.run("sheetKind === 'update' && closeSheet(); 1")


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
                crew(q)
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
