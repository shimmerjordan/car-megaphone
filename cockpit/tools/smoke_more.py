#!/usr/bin/env python3
"""车机模拟器里再看几样：方向盘加热、图片视频、会动的背景、充电画面、歌名歌词、高德导航、车内总线。
空调、播放器是 test/props 里的假应用，车上的日志和总线从电脑上假的 QNX 来，和实车走同一条路。
先构建 python tools/build.py car-test sim hvac stage，再 python tools/emu.py start。

  python tools/smoke_more.py               全部
  python tools/smoke_more.py heat media    只看这几样，可选 heat media motion charge music navi can boot

截图放在 out/smoke/ 里。
"""
import json
import re
import subprocess
import sys
import threading
import time
import traceback

import emu
import smoke
from smoke import CAR, OUT, adb, finish, note, say, sh
from smoke_cam import Page, Qnx, pixels, ready, rich, wait

HVAC, PROPS = 'com.gwm.app.hvac', 'com.cockpitlab.props'


def prop(name, pkg, me):
    f = smoke.apk(f'prop-{name}.apk')
    sh(f'pm uninstall {pkg}')
    smoke.install(f, f'装上自检道具 {name}', '-g')
    sh(f'appops set --user {me} {pkg} SYSTEM_ALERT_WINDOW allow')


def tell(cls, args='', me='10'):
    """叫道具里的一个服务做事"""
    pkg = HVAC if cls == 'HvacService' else PROPS
    return sh(f'am start-foreground-service --user {me} -n {pkg}/.{cls} {args}')


def signals(c):
    return {x['key']: x['v'] for x in c.get('/api/state')['signals'] if x.get('v') not in (None, '')}


class Relay:
    """假空调按了什么。加热变了就替车往 QNX 日志里报，和实车一样 0.2 秒内到"""

    def __init__(self, q):
        self.got, self.q = [], q
        self.p = subprocess.Popen([str(emu.ADB), '-s', emu.SERIAL, 'logcat', '-T', '1', '-v', 'raw', '-s', 'FakeHvac'], stdout=subprocess.PIPE, env=emu.ENV)
        threading.Thread(target=self.read, daemon=True).start()

    def read(self):
        for l in self.p.stdout:
            l = l.decode('utf-8', 'replace').strip()
            if not re.match(r'\w+=\w+$', l):
                continue
            self.got.append(l)
            if l.startswith('heat='):
                self.q.say('heat', l[5:])

    def take(self):
        g, self.got = self.got, []
        return g


# ---------------------------------------------------------------- 方向盘加热


def heat(c, q, me):
    r = Relay(q)
    try:
        warm(c, q, me, r)
    finally:
        r.p.kill()
        sh(f'am force-stop {HVAC}')


def warm(c, q, me, r):
    st = lambda: c.get('/api/state')['steerHeat']

    def go(on, how=None, was=None):
        """点一下，等它做完，返回 (它说的话, 空调那边发生了什么)"""
        if how is not None:
            tell('HvacService', f'--es how "{how}"' + ('' if was is None else f' --ez on {str(was).lower()}'), me)
            time.sleep(.5)
        r.take()
        c.do('steerHeat', on=on)
        wait(lambda: not st()['busy'], 25, .2)
        time.sleep(.4)
        return st()['msg'], r.take()

    say(not st()['service'], '没打开无障碍时知道没打开')
    sh(f'settings --user {me} put secure enabled_accessibility_services {CAR}/{CAR}.SteerHeatService; settings --user {me} put secure accessibility_enabled 1')
    say(wait(lambda: st()['service'], 10), '打开了无障碍')
    tell('DockService', '', me)
    q.gear('P')
    say(wait(lambda: st()['linked'] and signals(c).get('gear') == 'P', 20), '实车数据连着，停好了', str(signals(c)))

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
    say(m == '已打开' and g[-1] == 'shown=0', '返回键关不掉，就按左侧栏的空调收起来', f'{m} {g}')
    m, g = go(False, 'mute', True)
    say('没有反应' in m and st()['on'] is True, '按了没反应，不说成了', f'{m} {g}')
    m, g = go(False, 'name', True)
    say('没找到' in m and not any(x.startswith(('press', 'wrong')) for x in g), '按钮换了名字就不按，也不按错别的', f'{m} {g}')
    say('steel_heatView' not in m and any('空调画面' in x['tag'] for x in c.get('/api/logs', after=0)['items']), '找不到时把空调画面记进日志')
    sh('input keyevent 223')
    time.sleep(1)
    m, g = go(False, '', True)
    say(m == '已关掉', '屏幕黑着，先点亮再按', f'{m} {g}')
    sh('input keyevent 224')
    q.gear('D')
    say(wait(lambda: not c.get('/api/state')['parked'], 8), '挂了 D 挡')
    try:
        c.do('steerHeat', on=True)
        say(False, '不在 P 挡就不按')
    except Exception as e:
        say('P 挡' in str(e) and not r.take(), '不在 P 挡就不按', str(e))
    q.gear('P')


# ---------------------------------------------------------------- 仪表上的画面


def look(name):
    (OUT / f'{name}.png').write_bytes(emu.ask('shot cluster'))


def cluster(c):
    """投上仪表，返回它的网页"""
    o = next(x for x in c.get('/api/state')['outs'] if x['id'] == 'cluster')
    if o['state'] != 'on':
        c.do('project', out='cluster', display=o['pick'], parked=True)
        c.do('confirm', out='cluster')
    p = Page('out.html?s=cluster')
    wait(lambda: p.run("typeof Live !== 'undefined' && Live.seq > 0"), 20)  # 刚投上时网页还在装
    return p


def leave(me):
    """和点通知上的“停止并退出”一样"""
    sh(f'run-as {CAR} --user {me} am startservice --user {me} -n {CAR}/.CockpitService -a quit')
    time.sleep(1.5)
    sh(f'am force-stop {CAR}')


def own(c, *items, bg='none'):
    c.do('web', set={'cluster': 'own', 'clusterLayout': {'name': '自检', 'bg': bg, 'items': list(items)}})


def item(k, x, y, w, h, **kw):
    return dict({'k': k, 'x': x, 'y': y, 'w': w, 'h': h, 'a': 100, 'f': 0, 'p': {}}, **kw)


def moves(box=(640, 160, 1280, 520)):
    """这一块半秒里有几成的点变了，画面杂不杂"""
    a = pixels('cluster', box)
    time.sleep(.5)
    b = pixels('cluster', box)
    return sum(any(abs(x - y) > 6 for x, y in zip(p[:3], r[:3])) for p, r in zip(a, b)) / len(a) if len({(r >> 4, g >> 4, x >> 4) for r, g, x, _ in a}) > 20 else 0


def told(c, t):
    """日志里有这几个字的"""
    return [x['msg'] for x in c.get('/api/logs', after=0, limit=300)['items'] if t in x['msg']]


def media(c, q, me):
    """图片视频：H.265 和 H.264 都放得动，透明度、边缘、层次对"""
    for n in ('h265.mp4', 'h264.mp4'):
        c.push((smoke.ROOT / 'test/props/video' / n).read_bytes(), 'media', n)
    page = cluster(c)
    for n in ('h265.mp4', 'h264.mp4'):
        own(c, item('media', 640, 160, 640, 360, p={'file': n}))
        say(wait(lambda: moves() > .05, 15), f'{n[:4].upper()} 的视频在仪表上放着', page.run("document.body.innerText"))
        look('视频-' + n[:4])
    a = lambda x, y: pixels('cluster', (x - 8, y - 8, x + 8, y + 8))[0][3]
    own(c, item('media', 640, 160, 640, 360, p={'file': 'h265.mp4'}, a=50, f=40, fs='lr'), item('speed', 860, 260, 200, 160))
    say(wait(lambda: 110 < a(700 + 200, 180) < 145 and a(650, 340) < 45 and a(620, 340) == 0, 10), '视频能调透明度，只淡左右两边，外面没有黑块', str([a(900, 180), a(650, 340), a(620, 340)]))
    look('视频-淡开')
    own(c, item('media', 640, 160, 640, 360, p={'file': 'h265.mp4'}), bg='theme')
    say(wait(lambda: moves() > .05, 15), '有主题打底，视频也露得出来')
    look('视频-主题里')
    # 铺满、不透明的单独一层；这台机器上单独一层不出画面，几秒里会自己换回来
    own(c, item('media', 0, 0, 1920, 720, p={'file': 'h264.mp4'}), item('speed', 860, 560, 200, 120), bg='black')
    say(wait(lambda: moves() > .05, 20), '铺满整屏的视频放着', str(told(c, '视频')[:4]))
    note('怎么放的：' + '；'.join(told(c, '视频出来了')[:1] + told(c, '换一种放法')[:1]))
    look('视频-铺满')
    c.do('web', set={'cluster': '', 'theme': 'titan'})
    for n in ('h265.mp4', 'h264.mp4'):
        c.do('mediaDrop', name=n)


def motion(c, q, me):
    """会动的背景：放得出来；关掉就停在一张画上"""
    page = cluster(c)
    q.gear('P')
    c.do('web', set={'cluster': '', 'theme': 'titan', 'motion': True})
    say(wait(lambda: moves() > .15, 20), '背景动起来了', f"{page.run('stage.wallError')} {told(c, '视频')[:3]}")
    look('背景-动')
    c.do('web', set={'motion': False})
    say(wait(lambda: moves() < .03 and rich(pixels('cluster')), 10), '关掉就停在一张画上')


def charge(c, q, me):
    """充电画面：停着、发动机没转、电一直往电池里进，十几秒后换上；挂了 D 挡马上换回来"""
    page = cluster(c)
    c.do('web', set={'cluster': '', 'theme': 'titan', 'charge': True})
    q.gear('P')
    for k, v in (('rpm', 0), ('soc', 64), ('volt', 380), ('amp', -18)):
        q.say(k, v)
    on = lambda: page.run('stage.charging')
    say(wait(on, 60), '停着充电，仪表换成充电画面', str(page.run("(D => ({chg: D.chg, use: Live.get('use')}))(Live.D)")))
    time.sleep(3)
    look('充电')
    q.gear('D')
    say(wait(lambda: not on(), 5, .2), '挂了 D 挡，马上换回来')
    q.gear('P')
    q.say('amp', 0)


def music(c, q, me):
    """假播放器在放歌：歌名、歌手、歌词跟着走，封面拿得到，暂停和退出都知道"""
    src = lambda: c.get('/api/state')['sources'].get('音乐', '')
    say(wait(lambda: '读取通知' in src(), 10), '没允许“读取通知”时说清楚', src())
    sh(f'cmd notification allow_listener {CAR}/{CAR}.MediaListener {me}')
    page = cluster(c)
    own(c, item('music', 640, 160, 560, 120), item('lyric', 640, 320, 560, 200))
    words = '|'.join(f'[00:{t:02d}.00]第{n}句歌词' for n, t in enumerate(range(0, 60, 4), 1))
    play = lambda pos, on=True, title='自检之歌': tell('PlayerService', f"--es title '{title}' --es artist 小明 --ei dur 60 --ei pos {pos} --ez play {str(on).lower()} --es words '{words}'", me)
    play(9)
    d = lambda: page.run("(D => ({t: Live.get('title'), a: Live.get('artist'), p: D.music.play, l: D.lyric, pic: D.music.pic, at: D.music.pos}))(Live.D)") or {}
    say(wait(lambda: d().get('t') == '自检之歌' and d().get('a') == '小明' and d().get('p'), 12), '歌名和歌手到了仪表', str(d()))
    say(wait(lambda: '第' in json.dumps(d().get('l'), ensure_ascii=False), 8), '播放器自己带的歌词用上了', str(d()))
    say(wait(lambda: d().get('pic'), 8), '封面拿到了', str(d()))
    time.sleep(1)
    look('歌词')
    play(20, False)
    say(wait(lambda: d().get('p') is False, 8), '暂停了知道', str(d()))
    sh(f'am force-stop {PROPS}')
    say(wait(lambda: '没有在放歌' in src(), 10), '播放器退出了知道', src())
    c.do('web', set={'cluster': '', 'theme': 'titan'})


def navi(c, q, me):
    """假的高德走一段：转向、红绿灯、车道、限速、路况到仪表，坏数据不出错，结束了就收"""
    adb('push', smoke.ROOT / 'test/props/drive.sh', '/data/local/tmp/drive.sh')
    page = cluster(c)
    own(c, item('nav', 620, 140, 320, 150), item('light', 960, 140, 150, 150), item('lane', 620, 310, 420, 90), item('tmc', 620, 420, 560, 60))
    d = lambda: page.run("(D => ({icon: D.nav.icon, dist: D.nav.dist, road: D.nav.road, light: D.light, lanes: D.nav.lanes, on: D.nav.on}))(Live.D)") or {}
    p = subprocess.Popen([str(emu.ADB), '-s', emu.SERIAL, 'shell', 'sh /data/local/tmp/drive.sh left; sh /data/local/tmp/drive.sh odd; sh /data/local/tmp/drive.sh end'], env=emu.ENV, stdout=subprocess.DEVNULL)
    say(wait(lambda: d().get('road') and d().get('light'), 15), '转向、路名和红绿灯到了仪表', str(d()))
    time.sleep(1)
    look('导航')
    note(str(d()))
    p.wait(90)
    bad = [x['msg'] for x in c.get('/api/logs', after=0, limit=300)['items'] if x['lv'] >= 2 or x['tag'] == '画面' and '.js' in x['msg']]
    say(not bad, '坏数据不出错', str(bad)[:400])
    say(wait(lambda: not d().get('icon'), 15), '导航结束，仪表上收了', str(d()))
    c.do('web', set={'cluster': '', 'theme': 'titan'})


def can(c, q, me):
    """车内总线：停好车才头一次去读，读到转速和油门；关了开关就断开"""
    src = lambda: c.get('/api/state')['sources'].get('车内总线', '')
    page = cluster(c)
    q.gear('P')
    q.say('rpm', 1500)
    q.say('pedal', 20)
    d = lambda: page.run("(D => ({rpm: D.rpm, pedal: D.pedal, real: D.rpmReal}))(Live.D)") or {}
    say(wait(lambda: abs((d().get('rpm') or 0) - 1500) < 5 and abs((d().get('pedal') or 0) - 20) < 1, 40), '读到了转速和油门', f'{src()} {d()}')
    note(src())
    q.say('rpm', 2600)
    t = time.time()
    say(wait(lambda: abs((d().get('rpm') or 0) - 2600) < 5, 5, .05), '转速跟着变', str(d()))
    note(f'变了以后 {time.time() - t:.2f} 秒到仪表')
    c.post('/api/page', {'act': 'bus', 'on': False})
    say(wait(lambda: d().get('rpm') is None, 8), '关了开关，数就没了', str(d()))
    c.post('/api/page', {'act': 'bus', 'on': True})
    say(wait(lambda: abs((d().get('rpm') or 0) - 2600) < 5, 30), '再打开又有了', f'{src()} {d()}')


def boot(c, q, me):
    """车机重启：没人碰应用，仪表自己亮起来，数据也接上"""
    state = lambda x: next(o for o in x.get('/api/state')['outs'] if o['id'] == 'cluster')
    cluster(c)
    c.do('web', set={'cluster': '', 'theme': 'titan'})
    leave(me)
    # 稳定用过两次的屏，两分钟内断电才不上锁。这里把账补上，不用真等
    mine, f = f'run-as {CAR} --user {me}', 'files/cockpit/settings.json'
    s = json.loads(sh(f'{mine} cat {f}'))
    s['good.cluster'] = 3
    sh(f"{mine} sh -c 'echo {smoke.b64(json.dumps(s))} | base64 -d > {f}'")
    sh(f'am start -W -n {CAR}/.MainActivity')
    c = smoke.link()
    say(wait(lambda: state(c)['state'] == 'on', 20, .5), '打开应用，仪表自己投上', str(state(c)))
    sh('sync')
    adb('reboot', check=False)
    time.sleep(10)
    emu.wait(150)
    emu.tidy()
    up = time.time()
    emu.screens('tank400')
    c = smoke.link(120)
    # 用着用着重启的，应用会多等一会儿：启动一分钟后才投
    say(wait(lambda: state(c)['state'] == 'on', 100, 1), '重启后没人碰，仪表自己投上', str(state(c)))
    note(f'屏接上后 {time.time() - up:.0f} 秒投上')
    say(not re.search(CAR + '/.MainActivity', sh('dumpsys activity activities | grep mResumedActivity')), '没有自己打开界面')
    say(wait(lambda: signals(c).get('gear') == 'P', 30), '实车数据也接上了', str(signals(c)))
    time.sleep(2)
    look('开机自动投')
    c.do('stop', out='cluster')


PARTS = {'heat': heat, 'media': media, 'motion': motion, 'charge': charge, 'music': music, 'navi': navi, 'can': can, 'boot': boot}


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    want = sys.argv[1:] or list(PARTS)
    q = Qnx()
    try:
        c, me = ready('appops set --user {me} {car} SYSTEM_ALERT_WINDOW allow')
        prop('hvac', HVAC, me)
        prop('stage', PROPS, me)
        for k in want:
            note(f'—— {k}')
            PARTS[k](c, q, me)
        smoke.clean()
        return finish('车机自检（别的应用）')
    finally:
        q.p.kill()


if __name__ == '__main__':
    if hasattr(sys.stdout, 'reconfigure'):
        sys.stdout.reconfigure(encoding='utf-8', errors='replace')
    try:
        code = main()
    except Exception:
        say(False, '脚本出错', traceback.format_exc()[-2500:])
        code = finish('车机自检（别的应用）')
    sys.exit(code)
