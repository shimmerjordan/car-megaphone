#!/usr/bin/env python3
"""把安装包装进模拟器，像在车上一样采集，再打开采集包，看该有的是不是都有。GitHub Actions 每次推送都跑，电脑上也能跑。

  python tools/smoke.py car      车机模拟器（安卓 9 车机版）。先构建 car-test 和 sim，再 python tools/emu.py start
                                 安卓、车辆接口、ADB 和它的授权弹窗都是真的，只有 QNX 是假的
  python tools/smoke.py phone    手机模拟器，要能 root。先构建 car、phone-test 和 sim。两个应用都装上，在手机界面上点着做完一次
                                 模拟器里原来装着的这两个应用会先被卸掉

截图、日志和采集包放在 out/smoke/ 里。
"""
import base64
import hashlib
import html
import http.client
import http.server
import io
import json
import os
import re
import secrets
import struct
import subprocess
import sys
import threading
import time
import traceback
import zipfile
import zlib
from pathlib import Path

import build
import emu
import look
import release
from car import Car

ROOT = build.ROOT
OUT = ROOT / 'out/smoke'
CAR, PHONE = 'com.cockpitlab.car', 'com.cockpitlab.phone'
TOKEN, ME = secrets.token_hex(24), 'smoke'
AT = '127.0.0.1:47501'
CI = bool(os.environ.get('GITHUB_ACTIONS'))
# 64×32，左红右蓝，照片信息里写着要顺时针转 90 度、2026-12-28 09:30 拍的
PHOTO = ('/9j/4QBCRXhpZgAASUkqAAgAAAACABIBAwABAAAABgAAADIBAgAUAAAAJgAAAAAAAAAyMDI2OjEyOjI4IDA5OjMwOjAwAP/gABBKRklGAAECAAABAAEAAP/bAEMAFA4PEg8NFBIQEhcV'
         'FBgeMiEeHBwePSwuJDJJQExLR0BGRVBac2JQVW1WRUZkiGVtd3uBgoFOYI2XjH2Wc36BfP/bAEMBFRcXHhoeOyEhO3xTRlN8fHx8fHx8fHx8fHx8fHx8fHx8fHx8fHx8fHx8fHx8fHx8'
         'fHx8fHx8fHx8fHx8fHx8fP/AABEIACAAQAMBIgACEQEDEQH/xAAfAAABBQEBAQEBAQAAAAAAAAAAAQIDBAUGBwgJCgv/xAC1EAACAQMDAgQDBQUEBAAAAX0BAgMABBEFEiExQQYT'
         'UWEHInEUMoGRoQgjQrHBFVLR8CQzYnKCCQoWFxgZGiUmJygpKjQ1Njc4OTpDREVGR0hJSlNUVVZXWFlaY2RlZmdoaWpzdHV2d3h5eoOEhYaHiImKkpOUlZaXmJmaoqOkpaanqKmqsrO0'
         'tba3uLm6wsPExcbHyMnK0tPU1dbX2Nna4eLj5OXm5+jp6vHy8/T19vf4+fr/xAAfAQADAQEBAQEBAQEBAAAAAAAAAQIDBAUGBwgJCgv/xAC1EQACAQIEBAMEBwUEBAABAncAAQID'
         'EQQFITEGEkFRB2FxEyIygQgUQpGhscEJIzNS8BVictEKFiQ04SXxFxgZGiYnKCkqNTY3ODk6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqCg4SFhoeIiYqSk5SVlpeYmZqi'
         'o6Slpqeoqaqys7S1tre4ubrCw8TFxsfIycrS09TV1tfY2dri4+Tl5ufo6ery8/T19vf4+fr/2gAMAwEAAhEDEQA/AMqiiivPPsAooooAzKKKK/QD4cKKKKANOiiivz8+4CiiigDMooor'
         '9APhwooooA//2Q==')
ASKED = '屏幕上弹出了“允许 USB 调试”，勾上一律允许，点了允许'
adb = emu.adb
bad, told = [], []
began = time.time()


def say(ok, what, more=''):
    """记一项结果。more 是没过时要看的话，也可以是一个没过时才去取它的函数"""
    if not ok and callable(more):
        more = more()
    print(f'{time.time() - began:6.0f}  {"通过" if ok else "失败"}  {what}' + (f'　{more}' if more and not ok else ''), flush=True)
    if not ok:
        bad.append(what)
        if CI:
            print('::error::' + f'{what} {more}'[:3000].replace('%', '%25').replace('\n', '%0A'), flush=True)
    return ok


def note(s):
    print(f'{time.time() - began:6.0f}        {s}', flush=True)
    told.append(s)


def sh(cmd, **kw):
    return adb('shell', cmd, check=False, **kw)


def install(f, what, *how):
    """装一个包。系统的“验证应用”会联网去查，有时一直等着，所以关掉它。还是卡住就再装一次"""
    sh('settings put global verifier_verify_adb_installs 0; settings put global package_verifier_enable 0')
    for i in range(2):
        try:
            return say('Success' in (r := adb('install', '-r', *how, f, timeout=90, check=False)), what, r[-600:])
        except subprocess.TimeoutExpired:
            note(f'装 {Path(f).name} 时模拟器 90 秒没有回话')
    return say(False, what, '两次都没有回话')


def shot(name):
    (OUT / f'{name}.png').write_bytes(adb('exec-out', 'screencap', '-p', raw=True, check=False))


# ---------------------------------------------------------------- 点画面


def nodes(pkg=''):
    """画面上有字的地方：[(字, 中心 x, 中心 y)]。画面一直在动时系统量不出来，过一会儿再试。pkg：只要这个应用的"""
    x = sh('rm -f /data/local/tmp/ui.xml; uiautomator dump /data/local/tmp/ui.xml >/dev/null 2>&1; cat /data/local/tmp/ui.xml 2>/dev/null', timeout=60)
    out = []
    for n in re.findall(r'<node [^>]*>', x):
        a = {k: html.unescape(v).strip() for k, v in re.findall(r'(\S+?)="([^"]*)"', n)}
        b = list(map(int, re.findall(r'-?\d+', a.get('bounds', ''))))
        if len(b) == 4 and b[2] > b[0] and b[3] > b[1] and pkg in ('', a.get('package')):
            out += [(a[k], (b[0] + b[2]) // 2, (b[1] + b[3]) // 2) for k in ('text', 'content-desc') if a.get(k)]
    return out


def screen():
    return '画面上只有：' + ' | '.join(t for t, x, y in nodes())[:900]


def tap(x, y):
    sh(f'input tap {x} {y}')


def allow(l):
    """画面上（l 是 nodes() 的结果）要是系统的“允许 USB 调试”，就像人一样勾上“一律允许”，再点允许"""
    at = lambda want: [(x, y) for t, x, y in l if re.fullmatch(want, t)]
    ok = at('OK|Ok|ALLOW|Allow|允许|确定')
    if not ok or not at(r'Allow USB debugging\?|(要)?允许 ?USB 调试吗？'):
        return False
    shot('允许USB调试')
    for p in at('Always allow from this computer|一律允许.*')[:1] + ok[:1]:
        tap(*p)
        time.sleep(.6)
    note(ASKED)
    return True


def patient(l):
    """画得太慢时系统会说应用没有响应，弹窗盖住画面。替人点“等待”；算不算卡死，最后看 stuck()"""
    if not any(re.search("isn.t responding|没有响应|无响应", t) for t, x, y in l):
        return False
    for t, x, y in l:
        if re.fullmatch('(?i)wait|等待', t):
            tap(x, y)
            time.sleep(.6)
            return True
    return False


def seek(want, limit=30, scroll=''):
    """等画面上出现写着这些字的地方，要整个对上。scroll 是一边等一边往哪头翻：down、up。返回它们的位置"""
    r, end, n = re.compile(want), time.time() + limit, 0
    while True:
        l = nodes()
        # 车机应用和手机应用装在同一台模拟器上，ADB 的弹窗会盖住手机的画面，先替人点掉
        if allow(l) or patient(l):
            l = nodes()
        got = [(x, y) for t, x, y in l if r.fullmatch(t)]
        if got or time.time() > end:
            return got
        n += 1
        if scroll and n > 1:
            sh('input swipe 540 1600 540 900 300' if scroll == 'down' else 'input swipe 540 900 540 1600 300')
        time.sleep(.5)


def press(want, limit=30, must=True, scroll=''):
    got = seek(want, limit, scroll)
    if got:
        tap(*got[0])
        time.sleep(.6)
    elif must:
        shot('没找到')
        say(False, f'点“{want}”', screen)
    return bool(got)


# ---------------------------------------------------------------- 准备


def sim(main, *a, **kw):
    """在电脑上跑仿真器里的一个程序"""
    return subprocess.Popen([build.java('java'), '-Dfile.encoding=UTF-8', '-Dstdout.encoding=UTF-8', '-Djava.awt.headless=true', '-cp', str(ROOT / 'dist/cockpit-sim.jar'),
                             f'com.cockpitlab.sim.{main}', *map(str, a)], **kw)


def qnx():
    log = open(OUT / 'qnx.txt', 'wb')
    return sim('FakeQnx', stdout=log, stderr=log)


def apk(name):
    l = sorted((ROOT / 'dist').glob(name), key=os.path.getmtime)
    if not l:
        raise SystemExit(f'dist 里没有 {name}，先构建')
    return l[-1]


def b64(s):
    return base64.b64encode(s if isinstance(s, bytes) else s.encode()).decode()


def paired(ver=''):
    """车机应用的设置：手机调试开着，已经和这个脚本配过对，ver 这一版的使用声明和使用引导也看过了"""
    return json.dumps({'noticed': ver or release.manifest('car')[0], 'guided': True, 'debug': True, 'port': 47401, 'id': ME, 'carName': '自检',
                       'peers': [{'name': '自检', 'hash': hashlib.sha256(TOKEN.encode()).hexdigest(), 'at': int(time.time() * 1000), 'dev': ME}]}, ensure_ascii=False)


# 要接的线：从这里到车机应用的接口。车机那项还有一条，从应用到模拟器真正的 adbd
WIRES = [('forward', 'tcp:47501', 'tcp:47401')]


def wire():
    adb('wait-for-device', timeout=120)
    for w in WIRES:
        adb(*w, check=False)


def wires():
    """接不上的时候看看卡在哪：线接上没有，应用在不在，它的端口开了没有"""
    def ask(*a):
        p = subprocess.run([str(emu.ADB), '-s', emu.SERIAL, *a], capture_output=True, env=emu.ENV, timeout=30)
        return re.sub(r'\s+', ' ', (p.stdout + p.stderr).decode('utf-8', 'replace')).strip()
    return '；'.join([f'接线：{ask(*WIRES[0])}', f'接着的：{ask("forward", "--list")}', f'设备：{ask("get-state")}', f'应用：{ask("shell", "pidof", CAR)}',
                     f'端口：{ask("shell", "cat /proc/net/tcp /proc/net/tcp6 | grep -i :B929")}', ask('shell', 'logcat -d -t 3000 | grep -i cockpit | tail -12')])


class Wired(Car):
    """隔着模拟器的 ADB 连车机应用。应用关掉它自己那条 ADB 连接时，模拟器偶尔会把这条也断掉，线就全没了，重接再试"""

    def raw(self, method, *a, **kw):
        end = time.time() + 60
        while True:
            try:
                return super().raw(method, *a, **kw)
            except (OSError, http.client.HTTPException) as e:
                # 根本没连上的，什么请求都能再发。发出去没回音的，只有读的能再发
                if time.time() > end or method != 'GET' and not isinstance(getattr(e, 'reason', None), ConnectionRefusedError):
                    raise
                time.sleep(1)
                wire()
                note(f'断了一下，重接了：{e!r}。adbd 的进程号 {sh("pidof adbd")}')


def link(limit=90):
    wire()
    c, end, why = Car(AT, TOKEN), time.time() + limit, None
    while time.time() < end:
        try:
            c.get('/api/state')
            say(True, '车机应用起来了，手机接口能用')
            return Wired(AT, TOKEN)
        except Exception as e:  # 还没起来时什么错都可能有
            why = e
            time.sleep(1)
            # 这边就没人接：线断了，或者没接上
            if isinstance(getattr(e, 'reason', None), ConnectionRefusedError):
                wire()
    shot('没起来')
    say(False, '车机应用起来了，手机接口能用', f'{why}\n{wires()}\n' + sh('logcat -d -b crash -t 60'))
    raise SystemExit(finish('没起来'))


def follow(c, step=None, limit=600):
    """一直看着，到采集结束。要在屏幕上点允许时替人点。step 决定每一步怎么走"""
    end, seen, asked = time.time() + limit, None, 0
    while time.time() < end:
        s = c.get('/api/capture')
        ph = s['phase']
        if ph != seen:
            seen = ph
            note(f'进到 {ph}，读到 {s["ok"]} 项，没读到 {s["bad"]} 项，QNX 日志 {s["qnxLines"]} 行')
        if ph == 'idle':
            return s
        if s['adb'].startswith('等'):
            time.sleep(1)
            l = nodes()
            if allow(l):
                asked = 0
                continue
            asked += 1
            if asked == 6:
                shot('没有弹窗')
                say(False, '“允许 USB 调试”弹出来了', ' | '.join(t for t, x, y in l)[:900] + '\n' + sh('logcat -d -s UsbDebuggingManager adbd')[-1200:])
                c.post('/api/capture', {'do': 'skip'} if ph == 'read' else {'do': 'read'})
        elif ph == 'steps' and step:
            step(c, s)
        time.sleep(.25)
    say(False, f'{limit} 秒内采完', json.dumps(s, ensure_ascii=False)[:900])
    return s


def extra(c, *lines):
    """照清单补采一次，返回打开的包"""
    s = c.post('/api/capture', {'do': 'start', 'mode': 'extra', 'list': list(lines)})
    say(s['phase'] != 'idle', '开始补采', s['said'])
    return pack(c, follow(c, limit=120)['packs'][0]['name'])


def pack(c, name):
    f = OUT / name
    f.write_bytes(c.pull('captures', name))
    look.main([str(f)])
    return zipfile.ZipFile(f)


def text(z, n):
    return z.read(n).decode('utf-8', 'replace') if n in z.namelist() else None


def has(z, *want):
    for n, pattern, what in want:
        s = text(z, n)
        say(s is not None and re.search(pattern, s) is not None, f'{what}（{n}）', lack(z) if s is None else '内容不对：' + s[:300])


def lack(z):
    """包里少了文件时，应用自己记的原因"""
    why = [f'{x["file"]} {x["note"]}' for x in json.loads(text(z, 'info.json') or '{}').get('items', []) if not x['ok']]
    return '没有这个文件。没读到的：' + ('；'.join(why)[:900] or '一项都没记')


def clean():
    """两个应用都没有闪退、没有卡死"""
    l = sh('logcat -d -b crash')
    (OUT / 'crash.txt').write_text(l, encoding='utf-8')
    (OUT / 'logcat.txt').write_text(sh('logcat -d', timeout=90), encoding='utf-8')
    k = l.find('com.cockpitlab')
    say(k < 0, '没有闪退', l[max(0, k - 300):k + 1500])
    a = stuck((OUT / 'logcat.txt').read_text(encoding='utf-8'))
    say(not a, '没有卡死', '\n'.join(a[:3]))


def stuck(log):
    """系统说过没有响应的那几次。模拟器没有显卡，头一次画什么都要好几秒，界面只是在等它画完：那种只记一笔。
    要看得到系统存的记录才分得清，所以只有能 root 的手机模拟器上这样分"""
    a = re.findall(r'ANR in com\.cockpitlab\S*.*', log)
    if not a:
        return a
    t = sh("for f in /data/anr/anr_*; do grep -am1 'Cmd line:' $f; grep -am1 -A 30 '^\"main\" prio' $f; echo =====; done")
    slow = [x for x in t.split('=====') if 'com.cockpitlab' in x and re.search('DrawFrameTask|[sS]yncAndDrawFrame', x)]
    if len(slow) < len(a):
        return a
    note(f'系统说过 {len(a)} 次没有响应，都是在等模拟器把画面画完')
    return []


def finish(name):
    end = f'{name}：{"全部通过" if not bad else f"{len(bad)} 项没过：" + "；".join(bad)}，用了 {time.time() - began:.0f} 秒'
    print(end)
    if CI:
        print(f'::notice title={name}::' + '\n'.join([end] + told)[:6000].replace('%', '%25').replace('\n', '%0A'))
    return 1 if bad else 0


# ---------------------------------------------------------------- 车机


def lit(png):
    """一张 PNG 里亮着的点占多少、有几种颜色。不靠文件大小猜：HUD 大半是黑的，画得少文件就小"""
    at, d, w, h, kind = 8, b'', 0, 0, 0
    while at < len(png):
        n, t = struct.unpack('>I4s', png[at:at + 8])
        b = png[at + 8:at + 8 + n]
        at += n + 12
        if t == b'IHDR':
            w, h, _, kind = struct.unpack('>IIBB', b[:10])
        elif t == b'IDAT':
            d += b
    k = {2: 3, 6: 4}[kind]
    d, row, old, on, seen = zlib.decompress(d), w * k, bytes(w * k), 0, set()
    for y in range(h):
        f, r = d[y * (row + 1)], bytearray(d[y * (row + 1) + 1:(y + 1) * (row + 1)])
        for i in range(row):
            a, u, c = r[i - k] if i >= k else 0, old[i], old[i - k] if i >= k else 0
            if f == 4:
                p = a + u - c
                q = min((abs(p - a), 0, a), (abs(p - u), 1, u), (abs(p - c), 2, c))[2]
            else:
                q = (0, a, u, a + u >> 1)[f]
            r[i] = r[i] + q & 255
        old = r
        for x in range(0, row, k):
            if max(r[x:x + 3]) > 60:
                on += 1
                seen.add((r[x] >> 4, r[x + 1] >> 4, r[x + 2] >> 4))
    return on / (w * h), len(seen)


def pictures(c):
    """仪表和 HUD 各投一次：画面要自己出来、一直在动，收回后画面进程要退干净"""
    find = lambda o: o['windows'] if 'windows' in o else next((x for x in map(find, [v for v in o.values() if isinstance(v, dict)]) if x), None)
    for out, name in (('cluster', '仪表'), ('hud', 'HUD')):
        # 应用退到后台会关掉演示数据，下面正好退过。没有数据的 HUD 差不多是空的
        c.do('demo', on=True)
        s = c.get('/api/state')
        at = next(o['pick'] for o in s['outs'] if o['id'] == out)
        # 1920×720 的有两块，编号大的那块在原厂仪表上面
        want = max(x['id'] for x in s['screens'] if (x['w'], x['h']) == ((1920, 720) if out == 'cluster' else (480, 240)))
        say(at == want, f'{name}自己认对了屏', f'认成了屏 {at}，应该是 {want}')
        c.do('project', out=out, display=at, parked=True)
        c.do('confirm', out=out)
        w, end = {}, time.time() + 60
        while time.time() < end and not w.get('ready'):
            time.sleep(1)
            w = next((x for x in find(c.get('/api/report')) or [] if x['out'] == out), {})
        say(w.get('ready'), f'{name}的画面出来了', str(w))
        time.sleep(6)
        l = [next((x for x in find(c.get('/api/report')) or [] if x['out'] == out), {})]
        time.sleep(4)
        l.append(next((x for x in find(c.get('/api/report')) or [] if x['out'] == out), {}))
        say(l[1].get('pulls', 0) > l[0].get('pulls', 0) and not l[1].get('restarts'), f'{name}的画面一直在动，没有重开过', str(l))
        note(f'{name}：{l[1].get("page")}')
        j = c.raw('GET', f'/api/shot?screen={out}&w=1920&type=jpg')
        (OUT / f'{name}.jpg').write_bytes(j)
        # 仪表铺满一屏；HUD 只有几行字，亮的地方占百分之一就算有
        part, kinds = (len(j) > 60000, 99) if out == 'cluster' else lit(c.raw('GET', f'/api/shot?screen={out}&w=480&type=png'))
        say(part > .01 and kinds > 4, f'{name}的画面不是空的', f'{len(j)} 字节，亮着 {part:.1%}，{kinds} 种颜色')
        if out == 'cluster':
            # 不按 Home：这个镜像没有地图应用，它的桌面第二次打开就崩，又退回我们这里
            away, home = '-a android.settings.SETTINGS', f'-n {CAR}/.MainActivity'
            for go, want, what in ((away, 'on', '切到别的应用，仪表还开着'), (home, 'on', '回到应用，仪表还开着'), (away, 'off', '打开“离开应用时收回画面”再切走，仪表变回原厂'), (home, 'on', '回到应用，仪表自动投回去')):
                if want == 'off':
                    c.do('fgonly', on=True)
                sh('am start ' + go)
                time.sleep(2)
                state, end = '', time.time() + 15
                while time.time() < end and state != want:
                    time.sleep(1)
                    state = next(o['state'] for o in c.get('/api/state')['outs'] if o['id'] == out)
                say(state == want, what, state)
            c.do('fgonly', on=False)
        c.do('stop', out=out)
        time.sleep(4)
        left = sh(f'ps -A -o ARGS | grep {CAR}:{out} | grep -v grep')
        say(not left, f'{name}收回后，画面进程退干净了', left)
    c.do('demo', on=False)


def car():
    f = apk('test-car-*.apk')
    me = sh('am get-current-user') or '0'
    note(f'安卓 {sh("getprop ro.build.version.release")}，{sh("getprop ro.build.type")} 版，当前用户 {me}，ro.adb.secure={sh("getprop ro.adb.secure")}')
    sh(f'pm uninstall {CAR}')
    install(f, '装上车机应用', '-g')
    put = lambda name, body: sh(f"run-as {CAR} --user {me} sh -c 'mkdir -p files/cockpit && echo {b64(body)} | base64 -d > files/cockpit/{name}'")
    put('settings.json', paired())
    # 应用连自己这台机器的 5555，转一圈回到这台模拟器真正的 adbd。车机的 ADB 走网络，所以把端口也写上：
    # 不写的话系统以为是插着线调试，一看没插线，“允许 USB 调试”刚弹出来就自己关了
    WIRES.append(('reverse', 'tcp:5555', f'tcp:{int(emu.SERIAL[-4:]) + 1}'))
    sh('setprop service.adb.tcp.port 5555; logcat -G 8M; logcat -c')
    adbd = sh('pidof adbd')
    note(sh(f'am start -W -n {CAR}/.MainActivity').replace('\n', '，')[-200:])
    c = link()
    time.sleep(6)
    shot('中控页')
    say(len(c.raw('GET', '/api/shot?screen=center&w=1600&type=jpg')) > 60000, '手机上能看到中控页')
    c.do('tools', on=True)
    time.sleep(1.5)
    shot('采集页')

    s = c.post('/api/capture', {'do': 'start', 'mode': 'park'})
    say(s['phase'] == 'steps', '开始停车采集', json.dumps(s, ensure_ascii=False)[:600])
    seen = []

    # 同一台模拟器再跑一遍时，要和上次设的不一样
    bright = 78 if sh('settings --user current get system screen_brightness').strip() == '77' else 77

    def step(c, s):
        n = s['step']
        if n['id'] == 'turn.left' and not seen:
            seen.append(1)
            shot('采集中')
            sh(f'settings --user current put system screen_brightness {bright}')
            time.sleep(1.2)
        # 刚换步骤的 0.3 秒里按了不算，所以没走就再按
        if not n['auto'] and not n['settling']:
            c.post('/api/capture', {'do': 'next'})
    s = follow(c, step)
    shot('采完了')
    say(s['said'].startswith('已存好'), '停车采集存好了', s['said'])
    say(told.count(ASKED) == 1, '系统弹出“允许 USB 调试”，点了允许', f'弹了 {told.count(ASKED)} 次')
    z = pack(c, s['packs'][0]['name'])
    info = json.loads(text(z, 'info.json'))
    say([x['did'] for x in info['steps']] == ['next'] * 37, '37 个动作都做完了', str([(x['id'], x['did']) for x in info['steps'] if x['did'] != 'next']))
    miss = [f"{x['name']}（{x['file']}）：{x['note']}" for x in info['items'] if x['note'] or not x['ok']]
    note(f'参数一共 {len(info["items"])} 项。没读全的 {len(miss)} 项：\n' + '\n'.join(miss[:60]))
    slow = sorted(info['items'], key=lambda x: -x['ms'])[:6]
    note('最慢的几项：' + '，'.join(f'{x["name"]} {x["ms"] / 1000:.1f} 秒' for x in slow))
    has(z, ('android/displays.txt', r'(?s)1920x720.*480x240|480x240.*1920x720', '仪表和 HUD 两块副屏记下来了'), ('android/window.txt', r'content \d+x\d+', '应用窗口'),
        ('android/build.txt', r'VERSION\.SDK_INT = 28', '系统版本'), ('android/getprop.txt', r'\[ro\.build\.version\.sdk\]: \[28\]', '系统属性'),
        ('android/settings.txt', r'(?s)== system\n\S+ = .*== global\n\S+ = ', '系统设置'), ('android/packages.txt', r'== com\.android\.car ', '应用清单'),
        ('android/services.txt', r'(?m)^car_service$', '服务名单'), ('android/gl.txt', r'renderer ', '显卡'),
        ('props/list.txt', r'共 \d{2,} 个', '车辆属性清单'), ('props/values.txt', r'0x11600207 区域 0 = ', '车辆属性的值'),
        ('qnx/pidin-ar.txt', r'screen', 'QNX 进程表'), ('qnx/slog2info.txt', r'tt_gear', 'QNX 全部日志'),
        ('adb/display.txt', r'DISPLAY MANAGER', '从真的 adbd 读到了显示设备'), ('adb/surfaceflinger.txt', r'Display', '从真的 adbd 读到了显示合成'),
        ('adb/car_service.txt', r'\w', '车辆服务'), ('adb/getprop.txt', r'\[ro\.build\.type\]', '从真的 adbd 读到了系统属性'), ('adb/logcat.txt', r'\d\d-\d\d \d\d:\d\d:\d\d', '安卓日志'))
    say(any(re.match(r'qnx/screen/\d+/dpy-', n) for n in z.namelist()), 'QNX 屏幕参数')
    say((z.read('adb/screen0.png') if 'adb/screen0.png' in z.namelist() else b'')[:8] == b'\x89PNG\r\n\x1a\n', '中控截图是完整的图片')
    t = text(z, 'timeline.txt')
    say(t.count('\nQ ') > 200, 'QNX 日志录进来了', f'{t.count(chr(10) + "Q ")} 行')
    say(re.search(rf'\nS \d+ system/screen_brightness \S+ -> {bright}\n', t), '系统设置一变就记下来', '\n'.join(re.findall(r'\nS .*', t)[:10]))
    say('\nP ' in t, '车辆属性录进来了')
    no = sh('getprop ro.serialno')
    say(not no or no not in t + text(z, 'android/getprop.txt') + (text(z, 'adb/getprop.txt') or ''), '序列号没有进包')

    more = ('# 补采', 'qnx od -An -v -tx1 /opt/hmi/res/arrow.png', 'dir /system/media', 'prop 0x11600207', 'adb dumpsys display')
    z = extra(c, *more)
    if text(z, 'extra/004.txt') is None:
        # 在这里，应用连的 ADB 要从电脑上绕一圈才回到模拟器，偶尔有一条命令发出去没有回音。真坏了的话，再来一次也一样没有
        note('ADB 那一条头一次没读到，再来一次。' + lack(z))
        z = extra(c, *more)
    has(z, ('extra/001.txt', r'89 50 4e 47', '补采 QNX 上的图片'), ('extra/002.txt', r'/system/media', '补采目录'), ('extra/003.txt', r'0x11600207 区域 0 = ', '补采车辆属性'),
        ('extra/004.txt', r'DISPLAY MANAGER', '补采 ADB 命令'))
    keys = re.findall(r'Received public key: (\S+)', sh('logcat -d -s UsbDebuggingManager'))
    say(len(keys) > 1 and len(set(keys)) == 1, '再连一次，用的还是原来那把钥匙', f'连了 {len(keys)} 次，用了 {len(set(keys))} 把')
    # 系统认得的钥匙，签名对就直接放行，不弹窗。这台模拟器的系统存不下“一律允许”，但它开机时就认得电脑的钥匙，所以换上那一把来试
    put('adb.key', ''.join(l for l in (Path.home() / '.android/adbkey').read_text().split('\n') if not l.startswith('---')))
    n = told.count(ASKED)
    has(extra(c, 'adb getprop'), ('extra/001.txt', r'ro\.build', '系统认得的钥匙也能读'))
    say(told.count(ASKED) == n, '系统认得的钥匙，签名对，不再弹窗')

    # 手机连不上时的退路：在车机上点最新那个包的“存到下载目录”
    name = c.get('/api/capture')['packs'][0]['name']
    time.sleep(0.6)  # 界面一秒画四次，等它从“正在采集”换回清单
    c.do('tap', x=2354 / 2736, y=394 / 980)
    time.sleep(2)
    shot('存到下载目录')
    got = [f['name'] for f in c.get('/api/files', root='shared')['items']]
    say(name in got and c.pull('shared', name) == c.pull('captures', name), '车机上点“存到下载目录”，包就到了公共下载目录', str(got))
    say(sh('pidof adbd') == adbd, '连了几次，系统的 adbd 一直没有重启', f'{adbd} -> {sh("pidof adbd")}')
    pictures(c)
    clean()
    return finish('车机自检')


# ---------------------------------------------------------------- 手机


def own(pkg, path, body):
    """替应用写一个它自己的文件（要 root）"""
    d = f'/data/data/{pkg}'
    sh(f'mkdir -p $(dirname {d}/{path}) && echo {b64(body)} | base64 -d > {d}/{path} && chown -R $(stat -c %u:%g {d}) {d} && restorecon -R {d}')


def host():
    """手机模拟器不是 emu.py 开的，用系统默认的 ADB"""
    emu.SERIAL = os.environ.get('ANDROID_SERIAL', 'emulator-5554')
    emu.ENV['ANDROID_ADB_SERVER_PORT'] = os.environ.get('ANDROID_ADB_SERVER_PORT', '5037')


def steady():
    """手机模拟器开跑前：不要动画，清掉旧的卡死记录，关掉定位。
    安卓 16 的模拟器，用着定位的应用一停，系统的定位服务会自己锁死，一分钟后整个系统重启，应用全没了"""
    sh('settings put global window_animation_scale 0; settings put global transition_animation_scale 0; settings put global animator_duration_scale 0; '
       'rm -f /data/anr/*; cmd location set-location-enabled false')


class Box(http.server.ThreadingHTTPServer):
    """假的上报收件箱。发来的日志包放在 got 里：[(编号, zip)]"""
    daemon_threads = True

    def __init__(self):
        super().__init__(('127.0.0.1', 47404), Post)
        self.got = []
        threading.Thread(target=self.serve_forever, daemon=True).start()
        WIRES.append(('reverse', 'tcp:47404', 'tcp:47404'))
        wire()


class Post(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def do_POST(self):
        b, f = self.rfile.read(int(self.headers['Content-Length'])), {}
        for p in b.split(b'--' + self.headers['Content-Type'].split('boundary=')[1].encode()):
            h, _, v = p.partition(b'\r\n\r\n')
            m = re.search(rb'name="(\w+)"', h)
            if m:
                f[m[1].decode()] = v[:-2]
        key = f['key'].decode()
        self.server.got.append((Path(key).stem, f['file']))
        r = json.dumps({'key': key}).encode()
        self.send_response(200)
        self.send_header('Content-Length', str(len(r)))
        self.end_headers()
        self.wfile.write(r)


def aim(run, hit):
    """网页里的点在屏上是哪：盖一层空的，点一下，看它收到的是哪，返回 [左右, 上下, 倍数]。run 在网页里跑一句，hit 去点。
    只靠拦下触摸不行，网页一忙，系统等不及就照样点下去了"""
    run("""(()=>{window.T0=null;const d=window.LAYER=document.createElement('div');d.style.cssText='position:fixed;left:0;top:0;right:0;bottom:0;z-index:99999';
        d.onclick=e=>{e.stopPropagation();T0=[e.clientX,e.clientY,devicePixelRatio]};document.body.appendChild(d)})()""")
    if not (n := hits(hit, lambda: run('window.T0'))):
        raise RuntimeError('网页没有收到点击，' + screen())
    # 点了不止一次的，前面那下也许只是慢，别让它落到底下去
    time.sleep(4 if n > 1 else 0)
    run('LAYER.remove()')
    return run('window.T0')


def hits(hit, got, tries=3, limit=12):
    """点到网页收到为止，返回点了几次，一直没收到就是 0。机器太慢时，按下到松开隔了半秒以上，网页会当成长按，那一下就不算点击"""
    for i in range(tries):
        hit()
        end = time.time() + limit
        while time.time() < end:
            if got():
                return i + 1
            time.sleep(.1)
        patient(nodes())
    return 0


class Face:
    """手机主界面那张网页。画面一直在动，系统量不出字在哪，就问网页自己；点还是在屏上真的点，被别的东西盖住就点不到"""
    FIND = """((w,last)=>{const r=new RegExp('^(?:'+w+')$'),all=[...document.querySelectorAll('body *')];if(last)all.reverse();for(const e of all){
        const t=[...e.childNodes].filter(n=>n.nodeType===3).map(n=>n.nodeValue).join('').trim();if(!r.test(t))continue;
        let b=e.getBoundingClientRect();if(b.width<1||b.height<1)continue;
        if(b.top<0||b.bottom>innerHeight||!e.contains(document.elementFromPoint(b.left+b.width/2,b.top+b.height/2))){e.scrollIntoView({block:'center'});b=e.getBoundingClientRect()}
        const x=b.left+b.width/2,y=b.top+b.height/2,a=document.elementFromPoint(x,y);if(a&&(a===e||e.contains(a)||a.contains(e)))return [x,y,t]}return null})"""

    def __init__(self):
        self.page = self.map = None

    def run(self, js):
        """应用重开以后，原来那张网页就没了，重新找。刚打开时脚本可能还没跑完，也再试一次"""
        from smoke_cam import Page
        for i in range(3):
            try:
                self.page = self.page or Page('phone=1')
                return self.page.run(js)
            except (OSError, TypeError, IndexError, ValueError, RuntimeError, struct.error) as e:
                self.page, why = None, e
                time.sleep(1.5)
        raise RuntimeError(f'网页连不上，或者脚本出错：{why}')

    def front(self):
        """上面没有盖着别的页。盖着的时候应用会把网页藏起来"""
        return not self.run('document.hidden')

    def seek(self, want, limit=30, last=False):
        """等网页上出现写着这些字的地方，要整个对上。看不见的先翻到中间。last 是有几处时要最后一处"""
        end = time.time() + limit
        while True:
            got = self.run(f'{self.FIND}({json.dumps(want)},{json.dumps(last)})')
            if got or time.time() > end:
                return got
            time.sleep(.3)

    def wait(self, js, limit=15):
        """等一句脚本成真"""
        end = time.time() + limit
        while not (ok := self.run(f'!!({js})')) and time.time() < end:
            time.sleep(.4)
        return ok

    def said(self):
        return '网页上写着：' + re.sub(r'\s+', ' ', self.run("[...document.querySelectorAll('.mask')].map(e=>'【弹窗】'+e.innerText+'【后面】').join('')+document.body.innerText") or '')[:900]

    def tap(self, x, y):
        if not self.map:
            at = aim(self.run, lambda: tap(540, 900))
            self.map = (at[2], 540 - at[0] * at[2], 900 - at[1] * at[2])
        k, dx, dy = self.map

        def hit():
            # 先等画面空下来：正卡着时点下去，系统等五秒就说应用没有响应。页面藏着时不画，所以也不能一直等
            self.run("new Promise(ok=>{setTimeout(ok,9000);requestAnimationFrame(()=>requestAnimationFrame(()=>requestAnimationFrame(ok)))}).then(()=>0)")
            self.run("window.HIT||addEventListener('click',()=>{HIT=2},true);window.HIT=1")
            tap(round(x * k + dx), round(y * k + dy))
        # 点完应用自己重开了的，是另一张网页，没有这个记号
        hits(hit, lambda: self.run('window.HIT') != 1)

    def press(self, want, limit=30, must=True, last=False):
        got = self.seek(want, limit, last)
        if got:
            self.tap(*got[:2])
            time.sleep(.6)
        elif must:
            shot('没找到')
            say(False, f'点“{want}”', self.said)
        return bool(got)

    def home(self):
        """退掉盖在上面的页和弹窗，回到网页"""
        for i in range(9):
            if self.front() and not self.run("document.querySelectorAll('.mask').length"):
                return True
            if i > 2:
                patient(nodes())
            sh('input keyevent BACK')
            time.sleep(.8)
        return say(False, '回到主界面', screen)

    def shut(self, want, which):
        """点到弹窗真的关掉。引导里一直在动，安卓 9 的模拟器画得慢，按下去会被当成长按，那一下不算"""
        for i in range(5):
            self.press(want, 10, must=not i)
            if self.wait(f'!Sheet.is("{which}")', 8):
                return True
        return say(False, f'点“{want}”，弹窗就关了', self.said)

    def welcome(self):
        """头一次打开、更新以后：使用声明，然后是使用引导"""
        if say(bool(self.seek('使用声明', 40)), '第一次打开，先看到使用声明', self.said):
            self.shut('知道了', 'notice')
        if say(bool(self.seek('跳过', 25)), '接着是使用引导', self.said):
            shot('手机-引导')
            self.shut('跳过', 'guide')


def meet():
    """头一次用手机：没有车机也能换主题；它自己搜到车机；再手动填地址、输配对码。
    车机应用的配对码画在屏上，脚本读不到，所以和电脑上不开窗口的仿真车机配"""
    p = sim('SimMain', '--home', ROOT, '--data', OUT / 'sim', '--serve', '47402', stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    try:
        pin = p.stdout.readline().decode('utf-8', 'replace').strip()
        if not say(re.fullmatch(r'配对码 \d{6}', pin), '电脑上的仿真车机起来了', pin):
            return
        sh(f'am start -W -n {PHONE}/.MainActivity')
        f = Face()
        f.welcome()
        if f.press('仪表') and f.press('红夜'):
            say(f.wait("S.set.theme==='rouge'"), '没连车机，也能换仪表主题', str(f.run('S.set.theme')))
        shot('手机-没连车机')
        f.press('连接')
        say(bool(seek('自检', 25)), '手机自己搜到了车机', screen)
        shot('手机-连接')
        press(r'192\.168\.1\.20')
        sh('input text 10.0.2.2:47402')
        press('连接')
        if say(bool(seek('和 .+ 配对', 20)), '填了地址，问配对码', screen):
            shot('手机-配对码')
            sh('input text ' + pin[-6:])
            if say(bool(f.seek('送到车上', 25)), '输完配对码就连上了，问没连时改的要不要送过去', f.said):
                shot('手机-配好了')
                f.press('送到车上')
                time.sleep(2)
                say(f.wait("S.link.on&&!S.unsent&&!S.sending&&S.set.theme==='rouge'"), '没连时改的送到了车上', str(f.run('[S.link, S.unsent, S.sending, S.set.theme]')))
    finally:
        p.kill()
        sh(f'am force-stop {PHONE}')


def files(f):
    """在手机上翻到车机的下载目录，删掉一个文件"""
    there = '/sdcard/Download/自检 删掉我.txt'
    sh(f'mkdir -p /sdcard/Download; echo hi > "{there}"')
    if not f.press('设置') or not f.press('传文件') or not say(bool(seek('车机存储')), '手机上看得到车机的整个存储', screen):
        return f.home()
    press('Download', scroll='down')
    shot('手机-文件')
    press('自检 删掉我.txt', scroll='down')
    press('删除')
    if say(bool(seek('删除“自检 删掉我.txt”？')), '删之前先问', screen):
        press('删除')
        end = time.time() + 15
        while time.time() < end and sh(f'ls "{there}" 2>/dev/null'):
            time.sleep(.5)
        say(not sh(f'ls "{there}" 2>/dev/null'), '在手机上删掉了车机里的文件', sh('ls -l /sdcard/Download'))
    f.home()


def cams(f):
    """有没有摄像头要看模拟器怎么配，所以只看这一页说得清不清楚"""
    if f.press('影像') and f.press('看摄像头'):
        time.sleep(5)
        shot('手机-摄像头')
        # 画面在动时系统量不出字，那就是有画面
        l = [t for t, x, y in nodes()]
        say(not l or any('摄像头' in t and len(t) > 5 for t in l), '摄像头页有画面，或者说清楚为什么没有', ' | '.join(l)[:600])
    f.home()


def report(c, f):
    box = Box()
    if not f.press('设置') or not f.press('上报日志'):
        return
    f.press('数据不对')
    shot('手机-上报日志')
    f.press('发给作者')
    seen = f.seek(r'(编号 )?R\d{4}-\w{4}', 40)
    if say(bool(box.got) and bool(seen), '日志发给了作者，换回一个编号', f.said):
        shot('手机-上报完了')
        z = zipfile.ZipFile(io.BytesIO(box.got[0][1]))
        say({'哪里不对.txt', '手机/手机情况.txt', '车机/检查结果.txt', 'report.json'} <= set(z.namelist()), '里面有手机和车机两边的情况', str(z.namelist()))
        all_ = '\n'.join(text(z, n) for n in z.namelist())
        say('【座舱工坊】数据不对' in all_ and '删掉我' not in all_ and not re.search(r'\b(10|192\.168)\.\d+\.\d+\b', all_), '日志包里没有文件名和局域网地址', all_[:900])
    f.press('知道了')


def phone():
    host()
    adb('root', check=False)
    time.sleep(2)
    adb('wait-for-device')
    api = int(sh('getprop ro.build.version.sdk'))
    note(f'安卓 {sh("getprop ro.build.version.release")}（API {api}），{sh("id")}')
    steady()
    for p in (CAR, PHONE):
        sh(f'pm uninstall {p}')
    install(apk('cockpit-car-*.apk'), '装上车机应用', '-g')
    # 手机应用不预先给权限，和用户自己装的一样，要的时候再弹窗问
    install(apk('test-phone-*.apk'), '装上手机应用')
    own(CAR, 'files/cockpit/settings.json', paired())
    sh('logcat -G 8M; logcat -c')
    sh(f'am start -W -n {CAR}/.MainActivity')
    c = link()
    shot('车机')
    meet()

    own(PHONE, 'shared_prefs/cars.xml', "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map><string name=\"dev\">" + ME + '</string><string name="list">'
        + html.escape(json.dumps([{'id': ME, 'name': '自检', 'host': '127.0.0.1', 'port': 47401, 'token': TOKEN}], ensure_ascii=False)) + '</string></map>')
    sh('mkdir -p /sdcard/Pictures')
    (OUT / 'side.jpg').write_bytes(base64.b64decode(PHOTO))
    adb('push', OUT / 'side.jpg', '/sdcard/Pictures/side.jpg')
    sh('am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Pictures/side.jpg; content call --uri content://media --method scan_volume --arg external_primary')
    sh(f'am start -W -n {PHONE}/.MainActivity')

    f = Face()
    if f.press('仪表', 60) and f.press('夜骑'):
        end = time.time() + 15
        while time.time() < end and c.get('/api/state')['web']['theme'] != 'rider':
            time.sleep(.5)
        say(c.get('/api/state')['web']['theme'] == 'rider', '在手机上换了仪表主题', str(c.get('/api/state')['web']))
        shot('手机-仪表页')
    files(f)
    cams(f)
    report(c, f)
    if f.press('设置') and f.press('调试') and f.press('采集'):
        say(bool(seek('开始停车采集', scroll='down')), '手机连上车机，打开了采集页')
        shot('手机-采集页')
    press('开始停车采集', scroll='down')
    press('都好了，开始')
    # 存到手机、显示进度要的权限，第一次会问
    press('Allow|ALLOW|允许|始终允许', 10, must=False)
    big = seek('做完了，下一步', 60)
    say(bool(big), '停车采集开始了，等到了第一个要按的动作')
    shot('手机-动作')
    at = lambda: c.get('/api/capture')['step']['i']
    n = at()
    for i in range(3):
        press('做完了，下一步')
    time.sleep(1.2)
    say(at() == n + 3, '按三下“做完了”，走了三步', f'{n} -> {at()}')
    press('上一步')
    press('跳过')
    press('跳过这组')
    if press('记一句'):
        sh('input text hello-note')
        press('记下')
    press('剩下的不做了')
    press('不做了')
    time.sleep(1.5)
    shot('手机-读参数')
    s = follow(c)
    say(s['said'].startswith('已存好'), '停车采集存好了', s['said'])
    name = s['packs'][0]['name']
    there = f'/sdcard/Download/座舱助手/{name}'
    end = time.time() + 40
    while time.time() < end and not sh(f'ls "{there}" 2>/dev/null'):
        time.sleep(1)
    want = c.pull('captures', name)
    got = adb('exec-out', f'cat "{there}"', raw=True, check=False)
    say(got == want, '采集包自己存到了手机的“下载/座舱助手”，一个字节不差', f'{len(got)} / {len(want)} 字节，' + sh('ls -lR /sdcard/Download'))
    z = pack(c, name)
    t = text(z, 'timeline.txt')
    did = [x['did'] for x in json.loads(text(z, 'info.json'))['steps']]
    say(all(x in did for x in ('next', 'back', 'skip', 'group', 'read')), '上一步、跳过、跳过这组、剩下的不做了，都记下来了', str(did))
    say('note hello-note' in t, '“记一句”记下来了')
    has(z, ('android/getprop.txt', r'ro\.build', '系统属性'), ('qnx/pidin-ar.txt', r'screen', 'QNX 进程表'))
    say(any(re.match(r'qnx/screen/\d+/dpy-', n) for n in z.namelist()), 'QNX 屏幕参数')
    items = {x['file']: x['note'] for x in json.loads(text(z, 'info.json'))['items']}
    if 'adb/getprop.txt' in items:
        # 有的模拟器自己就开着 ADB，应用连上去读到了
        has(z, ('adb/getprop.txt', r'\[ro\.build\.type\]', '从真的 adbd 读到了系统属性'), ('adb/display.txt', r'DISPLAY MANAGER', '从真的 adbd 读到了显示设备'))
    else:
        say('没有开 USB 调试' in (items.get('adb/') or ''), '没开 USB 调试时说清楚，不影响别的', str(items.get('adb/')))

    if press('加照片', 40, scroll='down'):
        time.sleep(3)
        shot('手机-选照片')
        # 新系统是相册选择器，老系统是文件选择器
        if api >= 33:
            press(r'(?i)(photo|image|media item)\b.*(taken|on|,).*', 30)
            shot('手机-选中照片')
            press(r'(?i)(add|done|select)( *\(\d+\)| \d+.*)?|添加.*|完成', 30)
        else:
            press(r'side\.jpg', 30)
        if say(bool(seek(r'(?s).*加了 1 张照片.*', 60)), '照片加进了采集包', screen):
            f = OUT / '带照片.zip'
            f.write_bytes(adb('exec-out', f'cat "{there[:-4]}_1张照片.zip"', raw=True, check=False))
            m = zipfile.ZipFile(io.BytesIO(f.read_bytes()))
            say(set(z.namelist()) | {'photos/01.jpg', 'photos/list.txt'} == set(m.namelist()), '合并后原来的内容一样不少')
            j = m.read('photos/01.jpg')
            k = j.find(b'\xff\xc0')
            say((j[k + 7] << 8 | j[k + 8], j[k + 5] << 8 | j[k + 6]) == (32, 64) and b'Exif' not in j, '照片转正了，照片信息没带进去', str(j[k:k + 10]))
            say('2026:12:28 09:30:00' in text(m, 'photos/list.txt'), '拍摄时间留下了', text(m, 'photos/list.txt'))
    shot('手机-采完了')
    if press('分享', 40, scroll='down'):
        time.sleep(2.5)
        shot('手机-分享')
        say('ResolverActivity' in sh('dumpsys activity activities') or 'ChooserActivity' in sh('dumpsys activity activities'), '分享面板打开了')
        sh('input keyevent BACK')
        time.sleep(1)

    if big and press('开始行车采集', 40, scroll='up'):
        time.sleep(6)
        shot('手机-行车')
        say(c.get('/api/capture')['phase'] == 'drive', '行车采集开始了')
        # 时钟一直在走，系统量不出画面。大按钮的位置是固定的，直接点
        tap(*big[0])
        s = follow(c, limit=60)
        z = pack(c, s['packs'][0]['name'])
        say(text(z, 'timeline.txt').count('\nQ ') > 10, '行车采集录到了 QNX 日志')
    clean()
    return finish(f'手机自检（API {api}）')


if __name__ == '__main__':
    if hasattr(sys.stdout, 'reconfigure'):
        sys.stdout.reconfigure(encoding='utf-8')
    what = {'car': car, 'phone': phone}.get(' '.join(sys.argv[1:]))
    if not what:
        raise SystemExit(__doc__)
    OUT.mkdir(parents=True, exist_ok=True)
    fake = qnx()
    try:
        code = what()
    except Exception:
        # 不登录看不到 Actions 的日志，所以脚本自己出的错也写成批注
        say(False, '自检脚本没有出错', traceback.format_exc()[-2500:])
        code = finish('自检中断')
    finally:
        fake.kill()
    sys.exit(code)
