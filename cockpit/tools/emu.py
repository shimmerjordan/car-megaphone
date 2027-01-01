#!/usr/bin/env python3
"""安卓 9 车机模拟器（Google 官方 Android Automotive 9 镜像），用独立的 adb 端口，不影响别的模拟器和真机。

用法：
  python tools/emu.py start [--mem 1536] [--window] [--gpu host]  启动，等开机完成，按车型档案加上仪表和 HUD 副屏
  python tools/emu.py app                               装上 dist 里的车机应用并打开
  python tools/emu.py screens [tank400|menglong|h7|off] 换一组副屏
  python tools/emu.py adb <参数…>                       对这台模拟器执行 adb
  python tools/emu.py shot 文件.png [cluster|hud]       截中控，或截某块副屏上真正显示的画面
  python tools/emu.py view                              在电脑上开一个窗口，实时看仪表和 HUD
  python tools/emu.py car speed=60 gear=D soc=70        改虚拟车辆的数据，应用从标准车辆接口读到，和实车走同一条路
                                                        可用：speed gear rpm soc fuel range temp coolant power ignition
  python tools/emu.py check                             检查送图线程：副屏不取画面时，界面不能被拖住
  python tools/emu.py stop
"""
import argparse
import json
import os
import socket
import struct
import subprocess
import sys
import time
from pathlib import Path

from build import SDK

ROOT = Path(__file__).resolve().parent.parent
AVD_HOME = ROOT / 'emu/avd'
NAME = 'tank400'
SERIAL = 'emulator-5584'
GRPC = 8584
SCREENS = 47502
IMAGE = 'system-images/android-28/android-automotive-playstore/x86/'
EXE = '.exe' if os.name == 'nt' else ''
ENV = dict(os.environ, ANDROID_SDK_ROOT=str(SDK), ANDROID_HOME=str(SDK), ANDROID_AVD_HOME=str(AVD_HOME), ANDROID_ADB_SERVER_PORT='5038',
           ANDROID_EMULATOR_HOME=str(ROOT / 'emu'))
ADB = SDK / f'platform-tools/adb{EXE}'


def adb(*a, check=True, timeout=60, raw=False):
    p = subprocess.run([str(ADB), '-s', SERIAL, *map(str, a)], capture_output=True, env=ENV, timeout=timeout)
    if check and p.returncode:
        raise SystemExit(f'adb {" ".join(map(str, a))} 失败：{(p.stdout + p.stderr).decode("utf-8", "replace").strip()[:2000]}')
    return p.stdout if raw else p.stdout.decode('utf-8', 'replace').replace('\r\n', '\n').strip()


def make_avd(mem):
    d = AVD_HOME / f'{NAME}.avd'
    d.mkdir(parents=True, exist_ok=True)
    (AVD_HOME / f'{NAME}.ini').write_text(f'avd.ini.encoding=UTF-8\npath={d}\npath.rel=avd{os.sep}{NAME}.avd\ntarget=android-28\n', encoding='utf-8')
    cfg = {
        'AvdId': NAME, 'avd.ini.displayname': NAME, 'avd.ini.encoding': 'UTF-8', 'abi.type': 'x86', 'hw.cpu.arch': 'x86', 'hw.cpu.ncore': '3',
        'hw.ramSize': f'{mem}M', 'vm.heapSize': '256M', 'image.sysdir.1': IMAGE.replace('/', '\\') if os.name == 'nt' else IMAGE,
        'tag.id': 'android-automotive-playstore', 'tag.display': 'Automotive', 'PlayStore.enabled': 'false', 'target': 'android-28',
        # 应用可用区 2736×980，再加系统栏，凑成坦克400 的 2880×1080
        'hw.lcd.width': '2880', 'hw.lcd.height': '1080', 'hw.lcd.density': '160', 'hw.initialOrientation': 'landscape',
        'hw.gpu.enabled': 'yes', 'hw.gpu.mode': 'auto', 'hw.keyboard': 'yes', 'hw.mainKeys': 'no', 'hw.accelerometer': 'yes',
        'hw.gps': 'yes', 'hw.audioInput': 'no', 'hw.audioOutput': 'no', 'hw.camera.back': 'emulated', 'hw.camera.front': 'emulated', 'hw.sdCard': 'no',
        'disk.dataPartition.size': '2G', 'fastboot.forceColdBoot': 'yes', 'showDeviceFrame': 'no', 'skin.name': '2880x1080', 'skin.path': '_no_skin',
    }
    (d / 'config.ini').write_text(''.join(f'{k}={v}\n' for k, v in cfg.items()), encoding='utf-8')


def running():
    p = subprocess.run([str(ADB), 'devices'], capture_output=True, env=ENV, timeout=30, text=True)
    return SERIAL in p.stdout


def start(a):
    if not running():
        make_avd(a.mem)
        log = open(ROOT / 'emu/emulator.log', 'wb')
        cmd = [str(SDK / f'emulator/emulator{EXE}'), '-avd', NAME, '-port', '5584', '-no-audio', '-no-boot-anim', '-no-snapshot', '-gpu',
               a.gpu, '-memory', str(a.mem), '-cores', '3', '-no-metrics', '-netdelay', 'none', '-netspeed', 'full',
               '-grpc', str(GRPC), '-grpc-use-token']
        if not a.window:
            cmd.append('-no-window')
        flags = 0x08000000 | 0x00000200 | 0x00004000 if os.name == 'nt' else 0  # 不弹黑色控制台，独立于这个终端，低一档优先级
        subprocess.Popen(cmd, env=ENV, stdout=log, stderr=log, stdin=subprocess.DEVNULL, creationflags=flags, start_new_session=os.name != 'nt')
        print('模拟器已启动，等待开机……')
    wait(a.wait)
    tidy()
    # 已经开着、副屏也在，就别重造：重造后编号会变，应用里要重新选屏
    if not screens_there(a.profile):
        screens(a.profile)


def wait(limit):
    end, t0 = time.time() + limit, time.time()
    while time.time() < end:
        try:
            if adb('shell', 'getprop', 'sys.boot_completed', check=False, timeout=10) == '1':
                print(f'开机完成，用了 {time.time() - t0:.0f} 秒')
                return
        except subprocess.TimeoutExpired:
            pass
        time.sleep(2)
    raise SystemExit(f'{limit} 秒内没有开机完成，可以再执行一次 start 接着等；日志在 emu/emulator.log')


def tidy():
    """让这个镜像跑得动：换渲染方式，停掉用不上的谷歌后台应用"""
    # 安卓 9 模拟器默认的绘制方式一帧要几秒，换成 Skia 后几十毫秒。只影响之后启动的应用，重启后要重设
    adb('shell', 'setprop debug.hwui.renderer skiagl')
    old = adb('shell', 'pm list packages -d --user 10', check=False)
    todo = [p for p in ('com.google.android.gms', 'com.android.vending', 'com.google.android.carassistant', 'com.google.android.googlequicksearchbox',
                        'com.google.android.apps.maps', 'com.google.android.tts') if p + '\n' not in old + '\n']
    if todo:
        adb('shell', ';'.join(f'pm disable-user --user {u} {p}' for p in todo for u in (0, 10)), check=False)


def ask(line, timeout=10):
    """问模拟器里的副屏小程序"""
    adb('forward', f'tcp:{SCREENS}', 'localabstract:cockpit-screens')
    with socket.create_connection(('127.0.0.1', SCREENS), timeout) as c:
        c.sendall(line.encode() + b'\n')
        out = b''
        while True:
            x = c.recv(1 << 16)
            if not x:
                return out
            out += x


def wanted(profile):
    p = json.loads((ROOT / f'profiles/{profile}.json').read_text(encoding='utf-8'))
    # 压在原厂仪表下面的那块也要造，编号才和真车一样，叫 under
    return p['name'], [dict(x, role='under') if x.get('under') else x for x in p['screens'] if x['role'] != 'center']


def tell(profile, got):
    name, s = wanted(profile)
    basis = {x['role']: x['basis'] for x in s}
    print(f"{name}：" + '，'.join('{0} 是屏 {1}，{2}（{3}）'.format(*x.split()[:3], basis[x.split()[0]]) for x in got))


def screens_there(profile):
    try:
        got = ask('list', 3).decode().split('\n')[:-1]
    except OSError:
        return False
    if sorted((x.split()[0], x.split()[2]) for x in got) != sorted((x['role'], f"{x['w']}x{x['h']}") for x in wanted(profile)[1]):
        return False
    tell(profile, got)
    return True


def screens(profile):
    adb('shell', 'settings put global overlay_display_devices null; pkill -f cockpit-screens', check=False)
    if profile == 'off':
        return print('副屏已关掉')
    src, jar = ROOT / 'tools/screens/Screens.java', ROOT / 'out/build/screens/screens.jar'
    if not jar.exists() or jar.stat().st_mtime < src.stat().st_mtime:
        import build
        build.dexjar('screens', [str(src)])
    s = wanted(profile)[1]
    adb('push', jar, '/data/local/tmp/screens.jar')
    want = ' '.join(f"{x['role']}:{x['w']}x{x['h']}/{x['dpi']}" for x in s)
    adb('shell', f'CLASSPATH=/data/local/tmp/screens.jar nohup app_process / --nice-name=cockpit-screens com.cockpitlab.screens.Screens {want} '
                 '>/data/local/tmp/screens.log 2>&1 </dev/null &')
    for _ in range(30):
        time.sleep(0.4)
        got = ask('list').decode().split('\n')[:-1]
        if len(got) == len(s):
            break
    else:
        raise SystemExit('副屏没有造出来：' + adb('shell', 'cat /data/local/tmp/screens.log', check=False)[-800:])
    tell(profile, got)


def app():
    """装上最新构建的车机应用并打开，再把调试端口接到电脑上"""
    l = sorted((ROOT / 'dist').glob('cockpit-car-*.apk'), key=os.path.getmtime)
    if not l:
        raise SystemExit('dist 里没有车机应用，先构建：python tools/build.py car')
    adb('install', '-r', l[-1], timeout=180)
    adb('shell', 'am start -n com.cockpitlab.car/.MainActivity')
    adb('forward', 'tcp:47501', 'tcp:47401')
    print(f'{l[-1].name} 已装好并打开。打开“手机调试”后，电脑端用地址 127.0.0.1:47501 连它')


def view():
    """实时看副屏"""
    import base64
    import threading
    import tkinter as tk
    roles = [x.split()[0] for x in ask('list').decode().split('\n')[:-1]]
    if not roles:
        raise SystemExit('没有副屏，先执行 start 或 screens')
    root = tk.Tk()
    root.title('仪表和 HUD')
    root.configure(bg='#0a0b0d')
    boxes, newest = {}, {}
    for r in roles:
        tk.Label(root, text={'cluster': '仪表', 'hud': 'HUD'}.get(r, r), fg='#f2efe8', bg='#0a0b0d', font=('Microsoft YaHei UI', 12, 'bold')).pack(anchor='w', padx=12, pady=(8, 2))
        boxes[r] = tk.Label(root, bg='#20304a')
        boxes[r].pack(anchor='w', padx=12, pady=(0, 8))
    tk.Label(root, text='蓝底是透明的部分，真车上那里会露出原车画面。全是蓝的，说明还没有投。', fg='#9aa3ab', bg='#0a0b0d',
             font=('Microsoft YaHei UI', 10)).pack(anchor='w', padx=12, pady=(0, 10))

    def fetch():  # 取图放在单独的线程，模拟器再慢窗口也能拖动
        while True:
            try:
                for r in roles:
                    newest[r] = ask(f'shot {r}')
                newest['title'] = '仪表和 HUD'
            except OSError:
                newest['title'] = '仪表和 HUD（模拟器没有回应）'
                time.sleep(1)
            time.sleep(0.05)

    def refresh():
        root.title(newest.pop('title', root.title()))
        for r, b in boxes.items():
            d = newest.pop(r, None)
            if d:
                m = tk.PhotoImage(data=base64.b64encode(d))
                if m.width() > 1300:
                    m = m.subsample(2)
                b.configure(image=m)
                b.image = m
        root.after(50, refresh)
    threading.Thread(target=fetch, daemon=True).start()
    refresh()
    root.mainloop()


def check():
    import build
    gen = ROOT / 'out/build/car/gen'
    if not gen.exists():
        raise SystemExit('先构建一次：python tools/build.py car')
    jar = build.dexjar('check', build.sources('core/src', 'droid/src', 'car/src', 'car/test') + [str(p) for p in gen.rglob('*.java')])
    adb('push', jar, '/data/local/tmp/check.jar')
    print(adb('shell', 'CLASSPATH=/data/local/tmp/check.jar app_process / com.cockpitlab.car.FeederCheck 2>&1', check=False))


# ---------------------------------------------------------------- 虚拟车辆

# 名字：[(属性编号, 换算)]。整数属性编号里带 0x400000，浮点带 0x600000
GEARS = {'P': 4, 'R': 2, 'N': 1, 'D': 8}
CAR = {
    'speed': [(0x11600207, lambda v: float(v) / 3.6)],
    'gear': [(0x11400401, lambda v: GEARS[v.upper()]), (0x11400400, lambda v: GEARS[v.upper()])],
    'rpm': [(0x11600305, float)],
    'soc': [(0x11600106, lambda v: 100.0), (0x11600309, float)],
    'fuel': [(0x11600104, lambda v: 100.0), (0x11600307, float)],
    'range': [(0x11600308, lambda v: float(v) * 1000)],
    'temp': [(0x11600703, float)],
    'coolant': [(0x11600301, float)],
    'power': [(0x1160030C, lambda v: -float(v) * 1e6)],
    'ignition': [(0x11400409, int)],
}


def _varint(n):
    n &= (1 << 64) - 1
    o = b''
    while True:
        b, n = n & 127, n >> 7
        o += bytes([b | (128 if n else 0)])
        if not n:
            return o


def _field(n, v):
    if isinstance(v, int):
        return _varint(n << 3) + _varint(v)
    if isinstance(v, float):
        return _varint(n << 3 | 5) + struct.pack('<f', v)
    return _varint(n << 3 | 2) + _varint(len(v)) + v


def car(kv):
    """走模拟器自带的 CarService，把属性写进虚拟车辆，等于车身控制器发来新数据"""
    try:
        import grpc
    except ImportError:
        raise SystemExit('缺少 grpc 模块：pip install grpcio')
    d = Path(os.environ.get('LOCALAPPDATA', '')) / 'Temp/avd/running'
    ini = [f for f in d.glob('pid_*.ini') if f'port.serial={SERIAL[-4:]}' in f.read_text(encoding='utf-8', errors='replace')]
    if not ini:
        raise SystemExit('模拟器没有在运行')
    conf = dict(x.split('=', 1) for x in max(ini, key=os.path.getmtime).read_text(encoding='utf-8', errors='replace').splitlines() if '=' in x)
    ch = grpc.insecure_channel(f"127.0.0.1:{conf['grpc.port']}")
    send = ch.unary_unary('/android.emulation.control.incubating.CarService/sendCarEvent', request_serializer=bytes, response_deserializer=bytes)
    for k, v in (x.split('=', 1) for x in kv):
        if k not in CAR:
            raise SystemExit(f'不认识 {k}，可用：{" ".join(CAR)}')
        for prop, conv in CAR[k]:
            x = conv(v)
            # 整数用 zigzag 编码
            val = _field(1, prop) + _field(2, prop & 0xff0000) + (_field(7, float(x)) if prop & 0x200000 else _field(5, x << 1 ^ x >> 31))
            msg = _field(1, 8) + _field(5, val)  # 8 = SET_PROPERTY_CMD
            send(_field(1, msg), timeout=5, metadata=[('authorization', 'Bearer ' + conf['grpc.token'])])


def main():
    if len(sys.argv) > 1 and sys.argv[1] == 'adb':
        r = subprocess.run([str(ADB), '-s', SERIAL, *sys.argv[2:]], env=ENV)
        sys.exit(r.returncode)
    p = argparse.ArgumentParser()
    p.add_argument('cmd', choices=['start', 'app', 'screens', 'shot', 'view', 'car', 'check', 'stop'])
    p.add_argument('args', nargs='*')
    p.add_argument('--mem', type=int, default=1536)
    p.add_argument('--window', action='store_true')
    p.add_argument('--gpu', default='host', help='host 用显卡；没有显卡或花屏时用 swiftshader_indirect，会很慢')
    p.add_argument('--profile', default='tank400')
    p.add_argument('--wait', type=int, default=90)
    a = p.parse_args()
    if a.cmd == 'start':
        start(a)
    elif a.cmd == 'app':
        app()
    elif a.cmd == 'screens':
        screens(a.args[0] if a.args else 'tank400')
    elif a.cmd == 'shot':
        d = ask('shot ' + a.args[1]) if len(a.args) > 1 else adb('exec-out', 'screencap', '-p', raw=True)
        if not d:
            raise SystemExit('没有这块屏')
        Path(a.args[0]).write_bytes(d)
    elif a.cmd == 'view':
        view()
    elif a.cmd == 'car':
        car(a.args)
    elif a.cmd == 'check':
        check()
    elif a.cmd == 'stop':
        adb('emu', 'kill', check=False)
        for _ in range(20):
            if not running():
                break
            time.sleep(1)
        subprocess.run([str(ADB), 'kill-server'], env=ENV, capture_output=True)
        print('已关闭')


if __name__ == '__main__':
    if hasattr(sys.stdout, 'reconfigure'):
        sys.stdout.reconfigure(encoding='utf-8')
    main()
