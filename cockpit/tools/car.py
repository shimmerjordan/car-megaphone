#!/usr/bin/env python3
"""在电脑上连接车机应用（和手机版用同一套接口）。

  python tools/car.py pair 123456 --at 192.168.1.20      配对，口令存在 emu/car.json，之后不用再写地址
  python tools/car.py state [字段]
  python tools/car.py do project out=cluster display=2 parked=true
  python tools/car.py ls inbox | push 本地文件 [root] | pull root 文件名 本地文件 | rm root 文件名
  python tools/car.py logs [-f] | shot cluster 图.png | report 诊断包.zip
  python tools/car.py capture                            采集进行到哪了
  python tools/car.py capture park | drive | extra 清单.txt    开始停车采集、行车采集、补采
  python tools/car.py capture next | back | skip | group | read | stop | cancel | note 一句话
  python tools/car.py capture get [文件夹]                 把最新的采集包下载回来
连模拟器时先执行 python tools/emu.py adb forward tcp:47501 tcp:47401，地址写 127.0.0.1:47501。
"""
import hashlib
import json
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from pathlib import Path

SAVE = Path(__file__).resolve().parent.parent / 'emu/car.json'
OPEN = urllib.request.build_opener(urllib.request.ProxyHandler({}))


class Refused(Exception):
    def __init__(self, code, body):
        super().__init__(f'{code} {body.get("error", "")}')
        self.code, self.body = code, body


class Car:
    def __init__(self, at, token=None):
        self.at, self.token = at if ':' in at else at + ':47401', token

    def raw(self, method, path, body=None, timeout=20, headers=None):
        r = urllib.request.Request(f'http://{self.at}{path}', data=body, method=method, headers=dict(headers or {}))
        if self.token:
            r.add_header('Authorization', 'Bearer ' + self.token)
        try:
            with OPEN.open(r, timeout=timeout) as x:
                return x.read()
        except urllib.error.HTTPError as e:
            t = e.read().decode('utf-8', 'replace')
            try:
                m = json.loads(t)
            except ValueError:
                m = {'error': t}
            raise Refused(e.code, m) from None

    def ask(self, method, path, body=None, headers=None):
        """车机界面正忙时会回 503，那一次就不办了，所以可以再问"""
        for i in range(4):
            try:
                return json.loads(self.raw(method, path, body, headers=headers))
            except Refused as e:
                if e.code != 503 or i == 3:
                    raise

    def get(self, path, /, **q):
        return self.ask('GET', path + ('?' + urllib.parse.urlencode(q) if q else ''))

    def post(self, path, body):
        return self.ask('POST', path, json.dumps(body).encode(), {'Content-Type': 'application/json'})

    def do(self, act, /, **kv):
        return self.post('/api/do', dict(act=act, **kv))

    def pair(self, pin, name='电脑', dev=''):
        self.token = self.post('/api/pair', {'pin': pin, 'name': name, 'dev': dev})['token']

    def push(self, data, root, path, offset=0, replace=True, total=None, sha=None):
        q = urllib.parse.urlencode(dict(root=root, path=path, offset=offset, total=len(data) if total is None else total,
                                        sha=sha or hashlib.sha256(data).hexdigest(), replace=int(replace)))
        return json.loads(self.raw('PUT', '/api/file?' + q, data[offset:], timeout=120))

    def pull(self, root, path, rng=None):
        q = urllib.parse.urlencode(dict(root=root, path=path))
        return self.raw('GET', '/api/file?' + q, timeout=120, headers={'Range': rng} if rng else None)

    def rm(self, root, path):
        return json.loads(self.raw('DELETE', '/api/file?' + urllib.parse.urlencode(dict(root=root, path=path))))


def saved():
    if not SAVE.is_file():
        raise SystemExit('还没有配对，先执行 pair')
    d = json.loads(SAVE.read_text(encoding='utf-8'))
    return Car(d['at'], d['token'])


def value(s):
    try:
        return json.loads(s)
    except ValueError:
        return s


def main(a):
    if not a or a[0] in ('-h', '--help'):
        return print(__doc__)
    cmd, a = a[0], a[1:]
    show = lambda v: print(json.dumps(v, ensure_ascii=False, indent=1))
    if cmd == 'pair':
        at = a[a.index('--at') + 1] if '--at' in a else '127.0.0.1:47501'
        c = Car(at)
        # 随机编号，重新配对时车机据此认出是同一台电脑
        dev = (json.loads(SAVE.read_text(encoding='utf-8')) if SAVE.is_file() else {}).get('dev') or uuid.uuid4().hex
        c.pair(a[0], dev=dev)
        SAVE.parent.mkdir(exist_ok=True)
        SAVE.write_text(json.dumps({'at': c.at, 'token': c.token, 'dev': dev}), encoding='utf-8')
        return print('已配对', c.at)
    c = saved()
    if cmd == 'state':
        s = c.get('/api/state')
        show(s[a[0]] if a else s)
    elif cmd == 'do':
        show(c.do(a[0], **{k: value(v) for k, v in (x.split('=', 1) for x in a[1:])}))
    elif cmd == 'ls':
        show(c.get('/api/files', root=a[0], path=a[1] if len(a) > 1 else ''))
    elif cmd == 'push':
        f = Path(a[0])
        show(c.push(f.read_bytes(), a[1] if len(a) > 1 else 'inbox', f.name))
    elif cmd == 'pull':
        Path(a[2]).write_bytes(c.pull(a[0], a[1]))
    elif cmd == 'rm':
        show(c.rm(a[0], a[1]))
    elif cmd == 'logs':
        after, run = 0, ''
        while True:
            q = {'after': after, 'wait': 8000 if '-f' in a and after else 0, 'limit': 300}
            r = c.get('/api/logs', **(dict(q, run=run) if run else q))
            for x in r['items']:
                print(time.strftime('%H:%M:%S', time.localtime(x['t'] / 1000)), ('　', '警', '错')[x['lv']], x['tag'] + '：' + x['msg'])
            after, run = r['seq'], r['run']
            if '-f' not in a:
                break
    elif cmd == 'shot':
        Path(a[1]).write_bytes(c.raw('GET', f'/api/shot?screen={a[0]}&w=1280&type=' + ('png' if a[1].endswith('.png') else 'jpg')))
    elif cmd == 'capture':
        what = a[0] if a else ''
        if what == 'get':
            p = c.get('/api/capture')['packs']
            if not p:
                raise SystemExit('车上还没有采集包')
            f = Path(a[1] if len(a) > 1 else '.') / p[0]['name']
            f.write_bytes(c.pull('captures', p[0]['name']))
            return print(f)
        if what == 'extra':
            s = c.post('/api/capture', {'do': 'start', 'mode': what, 'list': Path(a[1]).read_text(encoding='utf-8').splitlines()})
        elif what in ('park', 'drive'):
            s = c.post('/api/capture', {'do': 'start', 'mode': what})
        elif what:
            s = c.post('/api/capture', {'do': what, 'text': ' '.join(a[1:])})
        else:
            s = c.get('/api/capture')
        show(s)
    elif cmd == 'report':
        Path(a[0]).write_bytes(c.raw('GET', '/api/report.zip'))
    else:
        raise SystemExit(__doc__)


if __name__ == '__main__':
    if hasattr(sys.stdout, 'reconfigure'):
        sys.stdout.reconfigure(encoding='utf-8')
    try:
        main(sys.argv[1:])
    except Refused as e:
        raise SystemExit(str(e))
