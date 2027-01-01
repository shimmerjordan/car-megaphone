#!/usr/bin/env python3
"""摄像头自检：在车机模拟器里看远程画面、转向小窗、悬浮窗是不是真的出来、该收的时候收掉。
摄像头是模拟器自带的两路假画面，挡位和转向灯从电脑上假的 QNX 来，和实车走同一条路。
先构建 python tools/build.py car-test sim，再 python tools/emu.py start。

  python tools/smoke_cam.py            全部
  python tools/smoke_cam.py old        只看安卓开放给应用的那几路
  python tools/smoke_cam.py around     只看环视四路：手机、设置页的小图、转向小窗、仪表的网页画面里的一块
  python tools/smoke_cam.py why        只看环视没有画面的时候：说清卡在哪，要先敲门的防火墙；应用突然没了，下次启动收拾干净
  python tools/smoke_cam.py page       只看画面页自己放的摄像头：仪表和 HUD 换布局，谁盖着谁，不要了收不收

环视的画面是假 QNX 里的录像程序用 UDP 发的。模拟器里的应用在一层路由后面，adb emu redir 转进去的包到不了它那里，
所以由应用先从收画面的端口往外发一个包，假 QNX 照着来路送回去（sim 里的 Gate）。不用 adb 帮忙，也不用另开转发程序。
假 QNX 要占着本机的 UDP 46001 到 46004，别同时跑单元测试。

截图和录下来的一小段放在 out/smoke/ 里。
"""
import base64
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

import emu
import smoke
from car import OPEN, Refused
from smoke import AT, CAR, OUT, TOKEN, adb, apk, b64, finish, link, note, paired, press, say, sh, shot

DASH, SIDE = '座舱工坊 转向', '座舱工坊 小窗'


def windows():
    """屏上现在有本应用的哪些小窗：[(标题, 左, 上, 右, 下)]"""
    out = []
    for b in sh('dumpsys window windows').split('Window #')[1:]:
        t = re.search(r'(座舱工坊 (?:转向|小窗))', b.split('\n')[0])
        f = re.search(r'mFrame=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]', b) or re.search(r'\bframe=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]', b)
        # 刚加上、还没摆好的先不算
        if t and f and f[3] != f[1]:
            out.append((t[1], *map(int, f.groups())))
    return out


def wait(f, limit=12, gap=.4):
    end = time.time() + limit
    while True:
        r = f()
        if r or time.time() > end:
            return r
        time.sleep(gap)


def pixels(screen, box=None):
    """一块屏上取一格一格的点：[(r, g, b, a)]。box 是左上右下"""
    if screen == 'center':
        d = adb('exec-out', 'screencap', raw=True)
        w, h = struct.unpack('<II', d[:8])
        d = d[len(d) - w * h * 4:]
    else:
        w, h = 1920, 720
        d = emu.ask('raw ' + screen)
    l, t, r, b = box or (0, 0, w, h)
    return [tuple(d[(y * w + x) * 4:(y * w + x) * 4 + 4]) for y in range(t + 6, b - 6, max(1, (b - t) // 24)) for x in range(l + 6, r - 6, max(1, (r - l) // 40))]


def rich(p):
    """有画面：颜色够杂。纯黑、纯色的一块不算"""
    return len({(r >> 3, g >> 3, b >> 3) for r, g, b, a in p}) > 12


def stream(cam, sec=4, w=640, raw='', came=None):
    """收几秒远程画面：[(种类, 时刻, 内容)]。来的时候顺便记下每一张等了几毫秒，放进 came"""
    r = urllib.request.Request(f'http://{AT}/api/cam?id={cam}&w={w}{raw}', headers={'Authorization': 'Bearer ' + TOKEN})
    out, from_ = [], time.time()
    with OPEN.open(r, timeout=20) as x:
        while time.time() < from_ + sec:
            h = x.read(13)
            if len(h) < 13:
                break
            k, n, us = struct.unpack('>cIQ', h)
            out.append((k.decode(), us, x.read(n)))
            if came is not None and k in b'KPJ':
                came.append(round((time.time() - from_) * 1000))
    return out


def told(c):
    return c.get('/api/state')['cams']


def refused(f):
    try:
        f()
        return ''
    except Refused as e:
        return str(e)
    except urllib.error.HTTPError as e:
        return f'{e.code} {json.loads(e.read().decode()).get("error", "")}'


class Qnx:
    """假的 QNX。转向灯和真车一样，0.36 秒亮、0.36 秒灭"""

    def __init__(self):
        log = open(OUT / 'qnx.txt', 'wb')
        self.p = smoke.sim('FakeQnx', stdin=subprocess.PIPE, stdout=log, stderr=log)
        self.side = ''
        threading.Thread(target=self.blink, daemon=True).start()

    def say(self, k, v):
        self.p.stdin.write(f'{k} {v}\n'.encode())
        self.p.stdin.flush()

    def blink(self):
        on = 0
        while True:
            time.sleep(.36)
            on = 1 - on
            for k in ('turnL', 'turnR'):
                self.say(k, on if k == self.side else 0)

    def gear(self, g):
        self.say('lever', {'P': 0, 'D': 5, 'N': 6, 'R': 7}[g])

    def turn(self, side):
        self.side = {'左': 'turnL', '右': 'turnR', '': ''}[side]


class Page:
    """应用里开着的一个网页，在里面跑一句脚本。走的是安卓自带的网页调试，只有自检用的包开着它"""

    def __init__(self, part):
        def find():
            for pid in sorted(set(re.findall(r'webview_devtools_remote_(\d+)', sh('cat /proc/net/unix')))):
                port = adb('forward', 'tcp:0', f'localabstract:webview_devtools_remote_{pid}', check=False)
                try:
                    for p in json.loads(OPEN.open(f'http://127.0.0.1:{port}/json', timeout=5).read()):
                        if part in p['url']:
                            return int(port), p['webSocketDebuggerUrl'].split('/', 3)[3]
                except (OSError, ValueError):
                    pass
        at = wait(find, 30)
        if not at:
            raise RuntimeError('没有找到页面 ' + part)
        self.s, self.n = socket.create_connection(('127.0.0.1', at[0]), 30), 0
        self.s.sendall((f'GET /{at[1]} HTTP/1.1\r\nHost: 127.0.0.1:{at[0]}\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n'
                        f'Sec-WebSocket-Key: {base64.b64encode(os.urandom(16)).decode()}\r\nSec-WebSocket-Version: 13\r\n\r\n').encode())
        self.f = self.s.makefile('rb')
        while self.f.readline().strip():
            pass

    def run(self, js):
        """返回它的值，是个 Promise 就等它"""
        self.n += 1
        b = json.dumps({'id': self.n, 'method': 'Runtime.evaluate', 'params': {'expression': js, 'returnByValue': True, 'awaitPromise': True}}).encode()
        m, n = os.urandom(4), len(b)
        self.s.sendall(bytes([0x81]) + (bytes([128 | n]) if n < 126 else bytes([254]) + struct.pack('>H', n) if n < 65536 else bytes([255]) + struct.pack('>Q', n)) + m + bytes(x ^ m[i % 4] for i, x in enumerate(b)))
        while True:
            n = self.f.read(2)[1]
            n = struct.unpack('>H', self.f.read(2))[0] if n == 126 else struct.unpack('>Q', self.f.read(8))[0] if n == 127 else n
            r = json.loads(self.f.read(n))
            if r.get('id') == self.n:
                if 'exceptionDetails' in r['result']:
                    raise RuntimeError(json.dumps(r['result'], ensure_ascii=False)[:600])
                return r['result']['result'].get('value')


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    q = Qnx()
    try:
        for k in sys.argv[1:] or PARTS:
            PARTS[k](q)
        smoke.clean()
        return finish('摄像头自检')
    finally:
        q.p.kill()


def ready(before):
    """装好、打开，接上手机接口和假的 QNX。before 是启动前要办的"""
    f, me = apk('test-car-*.apk'), sh('am get-current-user') or '0'
    sh(f'pm uninstall {CAR}')
    smoke.install(f, '装上车机应用', '-g')
    sh(before.format(me=me, car=CAR) + '; logcat -G 8M; logcat -c')
    sh(f"run-as {CAR} --user {me} sh -c 'mkdir -p files/cockpit && echo {b64(paired())} | base64 -d > files/cockpit/settings.json'")
    sh(f'am start -W -n {CAR}/.MainActivity')
    c = link()
    c.do('qnxlink', on=True)
    time.sleep(3)
    return c, me


def go(q):
    c, me = ready('pm revoke --user {me} {car} android.permission.CAMERA; appops set --user {me} {car} SYSTEM_ALERT_WINDOW ignore')

    # ---------------------------------------------------------------- 权限
    s = told(c)
    say(len(s['list']) == 2, '认出两路摄像头', json.dumps(s, ensure_ascii=False)[:600])
    note('；'.join(f'{x["name"]}：{x["about"]}' for x in s['list']))
    say(s['trouble'] == '还没有允许使用摄像头', '没有权限时说得明白', s['trouble'])
    c.do('camAsk')
    say(press('ALLOW|Allow|允许', 15), '弹出系统的权限窗，点了允许')
    say(wait(lambda: told(c)['trouble'] is None), '允许以后马上能用', str(told(c)['trouble']))
    a, b = (x['id'] for x in told(c)['list'][:2])

    # ---------------------------------------------------------------- 远程看
    q.gear('D')
    say(wait(lambda: '挂 P 挡' in (told(c)['hold'] or '')), '第一次打开要先停车挂 P 挡', str(told(c)['hold']))
    say('挂 P 挡' in refused(lambda: stream(a, 1)), '开着车时第一次打不开')
    q.gear('P')
    say(wait(lambda: told(c)['hold'] is None), '停好车就可以了', str(told(c)['hold']))
    t0 = time.time()
    got = stream(a, 6)
    kinds = ''.join(k for k, _, _ in got)
    v = [(u, d) for k, u, d in got if k in 'KPJ']
    note(f'收到 {len(v)} 张，{sum(len(d) for _, d in v) // 1024} KB，种类 {"".join(sorted(set(kinds)))}，开头 {kinds[:12]}')
    say(len(v) > 25, '远程画面在动', kinds[:80] + ' ' + ' '.join(d.decode() for k, _, d in got if k in 'NE')[:200])
    say('C' in kinds and kinds.index('C') < kinds.index('K') if 'K' in kinds else 'J' in kinds, '解码要用的参数在第一张画面前面', kinds[:40])
    (OUT / '远程画面.h264').write_bytes(b''.join(d for k, _, d in got if k in 'CKP'))
    s = [u for u, _ in v]
    say(s == sorted(s), '时刻是往前走的')
    j = c.raw('GET', '/api/shot?screen=center&w=1200&type=jpg')
    (OUT / '摄像头-中控.jpg').write_bytes(j)

    # ---------------------------------------------------------------- 转向小窗
    say('各选一路' in refused(lambda: c.do('camSet', set={'turn': True})), '左右没选好时开不了转向小窗')
    c.do('camSeat', id=a, seat='left')
    c.do('camSeat', id=b, seat='right')
    say('悬浮窗' in refused(lambda: c.do('camSet', set={'turn': True})) or '上层' in refused(lambda: c.do('camSet', set={'turn': True})), '没有悬浮窗权限时说得明白')
    sh(f'appops set --user {me} {CAR} SYSTEM_ALERT_WINDOW allow')
    sh(f'am start -n {CAR}/.MainActivity')
    time.sleep(1.5)
    c.do('camSet', set={'turn': True, 'turnKeep': 0})
    say(not windows(), '没打转向时没有小窗', str(windows()))
    sh('am start -a android.settings.SETTINGS')
    time.sleep(2.5)
    for name, half in (('左', 0), ('右', 1)):
        t0 = time.time()
        q.turn(name)
        w = wait(lambda: [x for x in windows() if x[0] == SIDE])
        say(w and (w[0][1] + w[0][3] > 2880) == bool(half), f'别的应用在前面时，打{name}转，{name}边弹出小窗', str(w))
        ok = w and wait(lambda: rich(pixels('center', w[0][1:])), 10)
        note(f'{name}：{time.time() - t0:.1f} 秒后有画面')
        shot(f'摄像头-{name}转')
        say(ok, f'{name}边的小窗里有画面')
        q.turn('')
        say(wait(lambda: not windows()), f'回正以后，{name}边的小窗收掉', str(windows()))
    say('先在“仪表”里投一次' in refused(lambda: c.do('camSet', set={'turnAt': 'both'})), '仪表没投过，不能弹到仪表上')

    # 投过一次、确认过的屏才能用
    sh(f'am start -n {CAR}/.MainActivity')
    time.sleep(1.5)
    at = next(o['pick'] for o in c.get('/api/state')['outs'] if o['id'] == 'cluster')
    c.do('project', out='cluster', display=at, parked=True)
    c.do('confirm', out='cluster')
    c.do('stop', out='cluster')
    time.sleep(2)
    c.do('camSet', set={'turnAt': 'both'})
    sh('am start -a android.settings.SETTINGS')
    time.sleep(2)
    say(not any(p[3] for p in pixels('cluster')), '没打转向时，仪表上什么都没有盖')
    q.turn('右')
    w = wait(lambda: [x for x in windows() if x[0] == DASH])
    say(w, '打转向，仪表上开了小窗', str(windows()))
    if w:
        box = w[0][1:]
        say(wait(lambda: rich(pixels('cluster', box)), 10), '仪表上的小窗有画面', str(box))
        (OUT / '摄像头-仪表右转.png').write_bytes(emu.ask('shot cluster'))
        out = [p for p in pixels('cluster', (0, 0, box[0], 720)) if p[3]]
        say(not out, '小窗外面还是原厂仪表', str(out[:3]))
    say(wait(lambda: len(windows()) == 2), '中控上也同时有', str(windows()))
    shot('摄像头-两块屏')
    q.turn('')
    say(wait(lambda: not windows()), '回正以后两边都收掉', str(windows()))
    say(wait(lambda: not any(p[3] for p in pixels('cluster'))), '仪表上收得干净，没有留下最后一张')

    # 点一下就收，这一次转向不再弹
    c.do('camSet', set={'turnAt': 'center'})
    q.turn('左')
    w = wait(lambda: [x for x in windows() if x[0] == SIDE])
    if w:
        smoke.tap((w[0][1] + w[0][3]) // 2, (w[0][2] + w[0][4]) // 2)
    say(wait(lambda: not windows(), 5), '点一下小窗就收', str(windows()))
    time.sleep(2)
    say(not windows(), '这一次转向不再弹', str(windows()))
    q.turn('')
    time.sleep(3)
    q.turn('左')
    say(wait(windows), '下一次打转向又会弹')
    q.gear('R')
    say(wait(lambda: not windows()), '挂 R 挡时让给原厂的倒车影像', str(windows()))
    q.gear('P')
    q.turn('')
    time.sleep(3)

    # ---------------------------------------------------------------- 悬浮窗
    c.do('camSet', set={'float': True, 'floatWhat': 'gauge'})
    w = wait(lambda: [x for x in windows() if x[0] == SIDE])
    say(w, '悬浮窗开出来了')
    q.gear('D')
    time.sleep(3)
    say(w and rich(pixels('center', w[0][1:])), '悬浮窗里是小仪表')
    shot('摄像头-悬浮仪表')
    l, t, r, b2 = w[0][1:]
    sh(f'input swipe {(l + r) // 2} {(t + b2) // 2} {(l + r) // 2 - 900} {(t + b2) // 2 + 300} 500')
    n = wait(lambda: [x for x in windows() if x[1] < l - 500])
    say(n, '能拖到别处', str(windows()))
    c.do('camSet', set={'floatWhat': 'left'})
    w = wait(lambda: [x for x in windows() if x[0] == SIDE])
    say(w and wait(lambda: rich(pixels('center', w[0][1:]))), '换成左边的摄像头，也有画面')
    shot('摄像头-悬浮左边')
    say(w and abs(w[0][1] - n[0][1]) < 400, '位置记得住', f'{n} {w}')
    sh('input keyevent 223; sleep 1; input keyevent 224')
    say(wait(windows), '熄屏再亮，悬浮窗还在')
    sh(f'am force-stop com.android.car.settings; am kill {CAR}')
    time.sleep(2)
    say(wait(windows), '从后台清掉界面，悬浮窗还在')

    # 有人远程看时，车上看得见
    seen = []
    t = threading.Thread(target=lambda: seen.append(stream(b, 5)))
    t.start()
    note('同时开第二路：' + str(wait(lambda: told(c)['list'][1]['bad'], 4)))
    say(len(wait(lambda: windows() if len(windows()) > 1 else [])) == 2, '手机在看的时候，中控上面有一条提示', str(windows()))
    shot('摄像头-有人在看')
    t.join()
    say(wait(lambda: len(windows()) == 1), '不看了，提示就没了', str(windows()))
    c.do('camSet', set={'float': False, 'turn': False})
    say(wait(lambda: not windows()), '关掉悬浮窗')
    t0 = time.time()
    off = wait(lambda: 'Active Camera Clients:\n[]' in sh('dumpsys media.camera'), 20)
    # 没关就说清谁还开着。云上的机器慢，光关一下就要好几秒
    say(off, '没人看以后摄像头关掉了', f'{time.time() - t0:.0f} 秒' if off else sh('dumpsys media.camera | grep -A6 "Active Camera Clients"') + str(told(c)))


# ---------------------------------------------------------------- 环视

# 假画面里四边的天空各是一种颜色，看颜色就知道是哪一路
SKY = {'front': lambda r, g, b: b > r + 40 and g > r, 'rear': lambda r, g, b: r > b + 60, 'left': lambda r, g, b: g > r + 25 and g > b, 'right': lambda r, g, b: b > g + 25 and r > g}
SEATS = {'q4': 'left', 'q5': 'rear', 'q6': 'right', 'q7': 'front'}


def clip(seat):
    """假录像里的一张张画面"""
    b = (smoke.ROOT / f'sim/cam/{["front", "rear", "left", "right"].index(seat)}.h264').read_bytes()
    return {x for x in re.split(rb'\x00?\x00\x00\x01', b) if x and x[0] & 31 in (1, 5)}


def sky(screen, box):
    """这一块上边正中间的颜色"""
    l, t, r, b = box
    p = pixels(screen, ((l + r) // 2 - 20, t + 2, (l + r) // 2 + 20, t + 30))
    return tuple(sum(x[i] for x in p) // len(p) for i in range(3))


def logs(c):
    """应用自己记的，一行一行的字"""
    out, at = [], 0
    while True:
        r = c.get('/api/logs', after=at, limit=500)
        out += [x['msg'] for x in r['items']]
        if len(r['items']) < 500:
            return out
        at = r['seq']


def waits(c, what):
    """应用自己记的：这个小窗每次等了几毫秒才有画面"""
    return [int(m[1]) for x in logs(c) for m in [re.search(what + r'等了 (\d+) 毫秒有画面', x)] if m]


def watch(cam, sec, into):
    """看一路，记下每张等了几毫秒、有几张不对、来的都是什么"""
    came = []
    got = stream(cam, sec, raw='&raw=1', came=came)
    want = clip(SEATS[cam])
    into[cam] = (came, sum(d[4:] not in want for k, _, d in got if k in 'KP'), ''.join(k for k, _, _ in got), got)


def ring(q):
    """装好，在车机上打开环视。返回手机接口、中控页、各路的情况"""
    c, me = ready('appops set --user {me} {car} SYSTEM_ALERT_WINDOW allow')
    run = lambda: {x['id']: x['run'] for x in told(c)['list'] if 'run' in x}
    q.gear('P')
    say('车机上改' in refused(lambda: c.do('camSet', set={'ring': True})), '手机上打不开“环视摄像头”，只能在车机上')
    page, t0 = Page('center.html'), time.time()
    page.run("call({act: 'camSet', set: {ring: true}})")
    say(wait(lambda: told(c)['ring']['on'], 15, .1), '在车机上打开了', str(told(c)['ring']))
    note(f'查这台车能不能用，花了 {time.time() - t0:.1f} 秒')
    say([x['id'] for x in told(c)['list']] == list(SEATS), '换成了四路环视', str(told(c)['list'])[:300])
    say(wait(lambda: told(c)['hold'] is None, 12), '停着车，可以打开', str(told(c)['hold']))
    return c, page, run


def around(q):
    c, page, run = ring(q)

    # ---------------------------------------------------------------- 手机：一路、四路一起
    one, all_ = {}, {}
    watch('q7', 6, one)
    came, odd, kinds, got = one['q7']
    say(re.match('N*LCKP', kinds) and not odd and len(came) > 60, '手机看一路：原样转来，一张不差', f'{len(came)} 张，不对的 {odd}，{kinds[:40]}')
    note(f'第一个看的：{came[0] if came else "-"} 毫秒后有第一张，之后一秒 {(len(came) - 1) * 1000 / max(1, came[-1] - came[0]) if came else 0:.0f} 张。录像程序自己启动占 700 毫秒')
    (OUT / '环视-前.h264').write_bytes(b''.join(d for k, _, d in got if k in 'CKP'))
    # 两路之间隔 2.2 秒开，第四路来得最晚
    ts = [threading.Thread(target=watch, args=(cam, 13, all_)) for cam in SEATS]
    [t.start() for t in ts]
    [t.join() for t in ts]
    say(len(all_) == 4 and all(len(v[0]) > 100 and not v[1] for v in all_.values()), '四路一起看：都在动，都不花', str({k: (len(v[0]), v[1]) for k, v in all_.items()}))
    note('四路一起：' + '；'.join(f'{k} {v[0][0]} 毫秒后有，之后一秒 {(len(v[0]) - 1) * 1000 / max(1, v[0][-1] - v[0][0]):.0f} 张' for k, v in sorted(all_.items()) if v[0]))
    came = []
    stream('q7', 1, raw='&raw=1', came=came)
    note(f'后来的：{came[0] if came else "-"} 毫秒')

    # ---------------------------------------------------------------- 设置页的小图
    r = page.run("""new Promise(ok => { const t = Date.now(); (function go() { const i = new Image(); i.onload = () => { const c = document.createElement('canvas'), w = c.width = i.width, h = c.height = i.height;
        const g = c.getContext('2d'); g.drawImage(i, 0, 0); ok({ms: Date.now() - t, size: [w, h], sky: Array.from(g.getImageData(w * .3 | 0, h * .15 | 0, 1, 1).data).slice(0, 3), all: c.toDataURL()}); };
        i.onerror = () => Date.now() - t > 9000 ? ok(null) : setTimeout(go, 100); i.src = '/cam/q5?t=' + Date.now(); })(); })""")
    if r:
        (OUT / '环视-设置页小图.png').write_bytes(base64.b64decode(r.pop('all').split(',')[1]))
    say(r and SKY['rear'](*r['sky']), '设置页的小图是后面那一路', str(r))
    note(f'设置页的小图：{r and r["ms"]} 毫秒后有，{r and r["size"]}')

    # ---------------------------------------------------------------- 转向小窗：中控、仪表
    say('标对了位置' in refused(lambda: c.do('camSet', set={'turn': True})), '没看过位置，不能打开转向小窗')
    c.do('camSure')
    at = next(o['pick'] for o in c.get('/api/state')['outs'] if o['id'] == 'cluster')
    c.do('project', out='cluster', display=at, parked=True)
    page.run("openTab('cluster')")
    left = lambda: re.search(r'(\d+) 秒后自动收回', page.run("document.querySelector('#see header p').textContent") or '')
    wait(left, 6, .2)
    say(left() and 3 < int(left()[1]) <= 15, '试投时写对了还剩几秒', page.run("document.querySelector('#see header').innerText"))
    c.do('confirm', out='cluster')
    c.do('camSet', set={'turn': True, 'turnAt': 'both', 'turnKeep': 0})
    q.gear('D')
    say(wait(lambda: all(run()[k]['live'] for k in ('q4', 'q6')), 15), '开着车，左右两路先热着', str(run()))
    for i in range(4):
        for name, seat in (('左', 'left'), ('右', 'right')):
            q.turn(name)
            w = wait(lambda: len(windows()) == 2 and windows(), 6, .1)
            say(w, f'打{name}转，中控和仪表都弹出小窗', str(w))
            # 截图很费模拟器，前三轮只量时间
            if w and i == 3:
                for t, *box in w:
                    s = 'center' if t == SIDE else 'cluster'
                    ok = wait(lambda: SKY[seat](*sky(s, box)) and rich(pixels(s, box)), 6, .1)
                    say(ok, f'{"中控" if s == "center" else "仪表"}的小窗里是{name}边', str(sky(s, box)))
                (OUT / f'环视-仪表{name}转.png').write_bytes(emu.ask('shot cluster'))
                shot(f'环视-{name}转')
            else:
                time.sleep(1.2)
            q.turn('')
            say(wait(lambda: not windows(), 6, .1), '回正就收', str(windows()))
    for what in ('中控的转向小窗', '仪表的转向小窗'):
        l = waits(c, what)
        note(f'{what}，从灯亮到有画面：{l[:6]} 毫秒')
        say(len(l) >= 8, f'{what}每次都有画面', str(l))

    # ---------------------------------------------------------------- 仪表的网页画面里的一块
    out = Page('out.html?s=cluster')
    out.run("""document.body.style.opacity = 0; window.C = {}; window.L = []; window.camState = (s, t) => { L.push(t); C[s] = [t, Math.round(performance.now() - window.T)]; };
        window.cam = l => { C = {}; T = performance.now(); Bridge.cam(JSON.stringify(l)); }; 1""")
    slot = lambda **k: json.dumps([dict({'slot': 'a', 'seat': 'left', 'x': 200, 'y': 100, 'w': 480, 'h': 270}, **k), {'slot': 1, 'seat': 'right', 'x': 1240, 'y': 100, 'w': 480, 'h': 360, 'feather': 20, 'opacity': 80}])
    a, b, off = (200, 100, 680, 370), (1240, 100, 1720, 460), (700, 0, 1220, 720)
    out.run(f'cam({slot()})')
    state = lambda: out.run('C')
    lit = lambda: all(state().get(k, ['?'])[0] == '' for k in 'a1')
    say(wait(lit, 10, .1), '网页要的两块都有画面，也告诉了网页', str(state()))
    note(f'网页开口到有画面：{state()} 毫秒')
    say(set(out.run('L')) <= {'正在打开', ''}, '有画面之前只说“正在打开”', str(out.run('L')))
    say(wait(lambda: SKY['left'](*sky('cluster', a)) and rich(pixels('cluster', a)), 5), '第一块是左边', str(sky('cluster', a)))
    mid, edge = pixels('cluster', (1460, 260, 1500, 300))[0], pixels('cluster', b)[0]
    say(rich(pixels('cluster', b)) and mid[3] in range(195, 213) and edge[3] < 60, '第二块是八成的透明度，边上羽化', str((mid, edge)))
    say(not any(x[3] for x in pixels('cluster', off)), '两块以外什么都没有', str(pixels('cluster', off)[:3]))
    (OUT / '环视-仪表里的一块.png').write_bytes(emu.ask('shot cluster'))
    out.run(f'cam({slot(x=300, opacity=50)})')
    say(wait(lambda: not any(x[3] for x in pixels('cluster', (200, 100, 290, 370))) and pixels('cluster', (500, 200, 540, 240))[0][3] in range(119, 137), 5), '挪地方、改透明度马上生效')
    say(wait(lit, 3, .1), '网页每说一次，每一块都再答一次', str(state()))
    out.run(f'cam({slot()})')
    out.run('L = []')
    q.say('camMute', 1 << 4)
    t0 = time.time()
    say(wait(lambda: not any(x[3] for x in pixels('cluster', a)), 6, .1), '画面停了，那一块就变透明，不留停住的画面')
    note(f'停了 {time.time() - t0:.1f} 秒后变透明')
    say(wait(lambda: state()['a'][0] not in ('', '正在打开'), 15), '也告诉网页为什么', str(state()))
    note('网页上写的：' + '，'.join(x for x in out.run('L') if x))
    say('正在打开' not in out.run('L'), '停了不会写成“正在打开”', str(out.run('L')))
    say(any(x[3] for x in pixels('cluster', b)), '另一块不受影响')
    q.say('camMute', 0)
    say(wait(lambda: any(x[3] for x in pixels('cluster', a)), 25), '好了自己回来', str(state()))
    out.run("Bridge.cam('')")
    say(wait(lambda: not any(x[3] for x in pixels('cluster')), 5), '不要了就收掉')
    out.run('cam([0, 1, 2, 3, 4].map(slot => ({slot, seat: "left", w: 0, h: 0})))')
    say(wait(lambda: '最多' in state().get('4', [''])[0], 5), '要多了说得明白', str(state()))
    out.run('cam([])')

    # ---------------------------------------------------------------- 丢包
    q.say('camLoss', 1.5)
    q.say('camSwap', 40)
    bad = {}
    watch('q4', 5, bad)
    say(bad['q4'][1] == 0 and len(bad['q4'][0]) > 25, '丢包、乱序时不花', str((len(bad['q4'][0]), bad['q4'][1])))
    note(f'丢 1.5%：5 秒收到 {len(bad["q4"][0])} 张，都是完整的。{run()["q4"]}')
    q.say('camLoss', 0)
    q.say('camSwap', 0)
    c.do('camSet', set={'turn': False})
    c.do('stop', out='cluster')
    q.gear('P')
    say(wait(lambda: not any(x['on'] for x in run().values()), 45, .5), '没人看了，四路自己停掉', str(run()))


def why(q):
    c, page, run = ring(q)

    # ---------------------------------------------------------------- 没有画面时说清卡在哪；要先敲门的防火墙
    idle = lambda: wait(lambda: not any(x['on'] for x in run().values()), 45, .5)
    says = lambda got: [d.decode('utf-8', 'replace') for k, _, d in got if k == 'N' and d]
    q.say('camQuit', 1)
    bad = {}
    watch('q5', 9, bad)
    say(any('自己退出了' in x and 'input is busy' in x for x in says(bad['q5'][3])), '录像程序自己退出：手机上写着它说的那句话', str(says(bad['q5'][3])))
    q.say('camQuit', 0)
    say(idle(), '不看了就停掉', str(run()))
    q.say('camWall', 2)
    bad = {}
    watch('q5', 14, bad)
    wrote = [x for x in says(bad['q5'][3]) if '正在' not in x]
    say(wrote and not bad['q5'][0], '防火墙一直挡着：没有画面，写了原因', str(wrote))
    note('手机上写的：' + '；'.join(wrote))
    for x in logs(c):
        if '这边的网口' in x or '还没有包过来' in x:
            note(x)
    say(idle(), '不看了就停掉', str(run()))
    q.say('camWall', 1)
    bad = {}
    watch('q5', 14, bad)
    say(len(bad['q5'][0]) > 60 and not bad['q5'][1], '防火墙要先敲门：敲过就有画面', str((len(bad['q5'][0]), says(bad['q5'][3]))))
    note(f'敲门的那一次：{bad["q5"][0][0] if bad["q5"][0] else "-"} 毫秒后有第一张')
    q.say('camWall', 0)

    sh(f'run-as {CAR} --user {sh("am get-current-user") or 0} kill -9 $(pidof {CAR})')
    time.sleep(2)
    sh(f'am start -W -n {CAR}/.MainActivity')
    c = link()
    say(wait(lambda: any('已停掉第 4、5、6、7 路' in x for x in logs(c)), 40), '应用突然没了，下次启动把上次留下的录像程序停掉')


# ---------------------------------------------------------------- 画面页自己放的

def page(q):
    """不替网页说话，只换布局，看它自己怎么要、要到了没有、不要了收不收"""
    c, me = ready('appops set --user {me} {car} SYSTEM_ALERT_WINDOW allow')
    own = lambda *items, bg='none': {'name': '自检', 'bg': bg, 'items': list(items)}
    cam = lambda seat, x, y, w, h, **k: dict({'k': 'cam', 'x': x, 'y': y, 'w': w, 'h': h, 'a': 100, 'f': 0, 'p': {'seat': seat}}, **k)
    q.gear('P')
    Page('center.html').run("call({act: 'camSet', set: {ring: true}})")
    say(wait(lambda: told(c)['ring']['on'] and told(c)['hold'] is None, 20), '打开了环视', str(told(c)['ring']))
    for o in ('cluster', 'hud'):
        c.do('project', out=o, display=next(x['pick'] for x in c.get('/api/state')['outs'] if x['id'] == o), parked=True)
        c.do('confirm', out=o)
    out, hud = Page('out.html?s=cluster'), Page('out.html?s=hud')
    # 页上的每一块：[哪边, 有没有画面, 写着什么]
    items = lambda p: p.run("(window.stage && stage.board ? stage.board.all('cam') : []).map(o => [o.q.p.seat, !!o.on, o.say || ''])")
    lit = lambda p, n: (lambda l: len(l) == n and all(x[1] for x in l))(items(p))
    lay = lambda *a, **k: c.do('web', set={'cluster': 'own', 'clusterLayout': own(*a, **k)})

    t0 = time.time()
    c.do('web', set={'cluster': 'cams'})
    say(wait(lambda: lit(out, 2), 15, .1), '模板“两侧影像”：网页知道两块都有画面', str(items(out)))
    note(f'换上模板 {time.time() - t0:.1f} 秒后有画面')
    say(wait(lambda: SKY['left'](*sky('cluster', (612, 130, 952, 356))) and SKY['right'](*sky('cluster', (1200, 130, 1302, 356))), 6), '左边是左，右边是右')
    (OUT / '画面页-两侧影像.png').write_bytes(emu.ask('shot cluster'))
    both = [cam('left', 612, 130, 340, 226), cam('right', 780, 130, 340, 226)]
    for name, l in (('right', both), ('left', both[::-1])):
        lay(*l)
        say(wait(lambda: SKY[name](*sky('cluster', (800, 130, 940, 356))) and lit(out, 2), 8), '叠在一起，后面的在上面', f'该是 {name}：{sky("cluster", (800, 130, 940, 356))}，{items(out)}')
    lay(cam('left', 700, 200, 400, 300, a=70, f=30, fs='lr'))
    solid = lambda x, y: pixels('cluster', (x - 8, y - 8, x + 8, y + 8))[0][3]
    say(wait(lambda: solid(900, 350) in range(170, 188) and solid(900, 212) in range(170, 188) and solid(712, 350) < 60 and lit(out, 1), 8), '七成的透明度，只淡左右两边', str([solid(900, 350), solid(900, 212), solid(712, 350)]))
    lay(cam('left', 700, 200, 400, 300, f=20), bg='theme')
    say(wait(lambda: SKY['left'](*sky('cluster', (700, 260, 1100, 500))) and lit(out, 1), 10), '有主题打底也露得出来', str(sky('cluster', (700, 260, 1100, 500))))
    (OUT / '画面页-主题里.png').write_bytes(emu.ask('shot cluster'))
    c.do('web', set={'hud': 'own', 'hudLayout': own(cam('right', 300, 20, 150, 94), {'k': 'speed', 'x': 100, 'y': 80, 'w': 120, 'h': 80})})
    say(wait(lambda: lit(hud, 1), 10, .1), 'HUD 上的一小块有画面', str(items(hud)))
    (OUT / '画面页-HUD.png').write_bytes(emu.ask('shot hud'))

    q.say('camMute', 1 << 4)
    seen = []
    def cut():
        for x in items(out):
            if x[2] not in seen:
                seen.append(x[2])
        return '画面断了' in seen
    say(wait(cut, 15, .1) and '正在打开' not in seen, '画面停了，网页写上原因', str(seen))
    q.say('camMute', 0)
    say(wait(lambda: lit(out, 1), 30, .2), '好了自己回来', str(items(out)))
    c.do('web', set={'cluster': 'theme', 'hud': 'clean'})
    users = lambda: {x['id']: x['run']['users'] for x in told(c)['list']}
    say(wait(lambda: not any(users().values()), 8), '两块屏都换成没有摄像头的，就没人在看了', str(users()))


PARTS = {'old': go, 'around': around, 'why': why, 'page': page}

if __name__ == '__main__':
    if hasattr(sys.stdout, 'reconfigure'):
        sys.stdout.reconfigure(encoding='utf-8', errors='replace')
    try:
        code = main()
    except Exception:
        say(False, '脚本出错', traceback.format_exc()[-2500:])
        code = finish('摄像头自检')
    sys.exit(code)
