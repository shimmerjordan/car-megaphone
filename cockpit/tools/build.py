#!/usr/bin/env python3
"""构建脚本，不用 Gradle：aapt2 → javac → d8 → zipalign → apksigner。

用法：python tools/build.py [car] [phone] [sim]     不写就全部构建，产物在 dist/ 里
      python tools/build.py test [正则]            编译并运行测试，正则用来只跑名字匹配的几组
      python tools/build.py car-test phone-test    可调试版，日志发到电脑上，只给模拟器自检用，不发布
      python tools/build.py hvac stage             假的空调、播放器和地图，见 smoke_more.py，也不发布
      python tools/build.py ladder                 更新自检用的一组包：旧的、新的、几个坏的，也不发布

JDK 和安卓 SDK 先找 toolchain/，没有就用系统里装好的（JAVA_HOME、ANDROID_HOME）。
"""
import concurrent.futures as cf
import hashlib
import os
import re
import secrets
import shutil
import subprocess
import sys
import time
import zipfile
import zlib
from pathlib import Path

import tell

ROOT = Path(__file__).resolve().parent.parent
SDK = next((Path(d) for d in (ROOT / 'toolchain/sdk', os.environ.get('ANDROID_HOME'), os.environ.get('ANDROID_SDK_ROOT'))
            if d and (Path(d) / 'platforms').is_dir()), ROOT / 'toolchain/sdk')
BT = SDK / 'build-tools/35.0.1'
OUT = ROOT / 'out/build'
DIST = ROOT / 'dist'
KEYS = ROOT / 'keys'
EXE = '.exe' if os.name == 'nt' else ''
# 坦克400 上，非白名单应用连车厂的车辆服务会触发整机重启，所以成品里一个字都不许出现
FORBIDDEN = [b'com.gwm.android.adapter', b'gwm_adapter', b'IGwmAdapterService']
# 应用去哪里查新版：接口的地址、网页的地址、国内镜像的地址
SITE = ('https://api.github.com/repos/shimmerjordan/GWM_simworld', 'https://github.com/shimmerjordan/GWM_simworld', 'https://cnb.cool/shimmerjordan/GWM_simworld/-')
# 只在电脑上用的网页，不进安装包
PC_PAGES = {'sim.html', 'garage.html', 'js/sim.js', 'js/garage.js', 'js/glb.js'}
# 车机自带的浏览器内核是 66 版，这些新写法它不认识，页面会整个打不开或者排乱
TOO_NEW = [r'\?\.(?!\d)', r'\?\?', r'\.flat(Map)?\(', r'(?<!M4)\.at\(', r'\b(replaceAll|matchAll|fromEntries|roundRect|getTransform|allSettled|replaceChildren|structuredClone)\(',
           r'\b(createConicGradient|OffscreenCanvas|queueMicrotask|globalThis)\b', r'\|\|=|&&=', r'\d_\d{3}\b', r'\b(conic-gradient|backdrop-filter|accent-color|color-mix|dvh)\b',
           r'\baspect-ratio\s*:', r'[{;\s]inset\s*:', r'[:\s(](min|max|clamp)\([^)]*(px|vw|vh|%)', r':(is|where|focus-visible)\b']


def java(tool):
    homes = sorted((ROOT / 'toolchain/jdk').glob('*/bin')) or [Path(os.environ[k]) / 'bin' for k in ('JAVA_HOME',) if os.environ.get(k)]
    if not homes:
        sys.exit('没有 JDK 17，先看 README 的“准备工具链”')
    return str(homes[-1] / (tool + EXE))


def need(*parts):
    miss = [p for p in parts if not (SDK / p).is_dir()]
    if miss:
        raise RuntimeError(f'安卓 SDK（{SDK}）里缺 {"、".join(miss)}，先看 README 的“准备工具链”')


def run(cmd, **kw):
    p = subprocess.run([str(c) for c in cmd], capture_output=True, text=True, encoding='utf-8', errors='replace', **kw)
    if p.returncode:
        raise RuntimeError(f'{Path(str(cmd[0])).name} 失败：\n{(p.stdout + p.stderr).strip()[:6000]}')
    return p.stdout


def wipe(d):
    """删掉一个文件夹。Windows 上只读的文件删不掉，先改成能写"""
    def again(f, path, e):
        try:
            os.chmod(path, 0o700)
            f(path)
        except OSError:
            pass
    shutil.rmtree(d, onerror=again)


def fresh(d):
    wipe(d)
    d.mkdir(parents=True)
    return d


def sources(*dirs):
    return [str(p) for d in dirs for p in sorted((ROOT / d).rglob('*.java'))]


def javac(out, srcs, args):
    lst = out.parent / (out.name + '.txt')
    lst.write_text('\n'.join('"' + s.replace('\\', '/') + '"' for s in srcs), encoding='utf-8')
    run([java('javac'), '-encoding', 'UTF-8', '-Xlint:-options', '-nowarn', '-d', out, *args, f'@{lst}'])
    return out


def keystore():
    KEYS.mkdir(exist_ok=True)
    ks, pw = KEYS / 'cockpitlab.jks', KEYS / 'password.txt'
    if not ks.exists():
        pw.write_text(secrets.token_urlsafe(18), encoding='ascii')
        run([java('keytool'), '-genkeypair', '-keystore', ks, '-storetype', 'PKCS12', '-alias', 'cockpitlab', '-keyalg', 'RSA', '-keysize', '2048',
             '-validity', '10950', '-dname', 'CN=CockpitLab', '-storepass:file', pw, '-keypass:file', pw])
        print('已生成新的签名文件 keys/cockpitlab.jks。弄丢后就不能覆盖升级，只能卸载重装，请备份。')
    return ks, pw


def signers(w, module):
    """签名用的参数。keys/old 里放着车机应用以前用过的另一把签名：两把一起签，装着旧签名那一版的车机也能直接升级，安卓 9 起认"""
    ks, pw = keystore()
    now, old = ['--ks', ks, '--ks-pass', f'file:{pw}'], KEYS / 'old/cockpitlab.jks'
    if module != 'car' or not old.is_file():
        return now
    was = ['--ks', old, '--ks-pass', f'file:{old.parent / "password.txt"}']
    run([java('java'), '-jar', BT / 'lib/apksigner.jar', 'rotate', '--out', w / 'lineage', '--old-signer', *was, '--new-signer', *now])
    return [*was, '--next-signer', *now, '--lineage', w / 'lineage', '--rotation-min-sdk-version', '28', '--v3-signing-enabled', 'true']


def inside(f):
    """安装包里每个文件的内容，签名和收件地址不算（那是正式签名的电脑上才有的）。两台电脑打出来的包，比这个就知道一不一样"""
    with zipfile.ZipFile(f) as z:
        return {i.filename: (i.CRC, i.file_size) for i in z.infolist() if not i.filename.startswith('META-INF/') and i.filename != 'assets/tell'}


def pages():
    """车机上要用的网页文件，顺便查一遍有没有它不认识的写法"""
    web = ROOT / 'web'
    out = [p for p in sorted(web.rglob('*')) if p.is_file() and p.relative_to(web).as_posix() not in PC_PAGES]
    for p in out:
        if p.suffix not in ('.js', '.html', '.css'):
            continue
        text = p.read_text(encoding='utf-8')
        for r in TOO_NEW:
            m = re.search(r, text)
            if m:
                raise RuntimeError(f'{p.relative_to(ROOT).as_posix()} 里有车机不认识的写法：…{text[max(0, m.start() - 40):m.end() + 20]}…')
    return out


def shell(module):
    """清单、图标、字体的指纹。这些换代码换不掉，和车上装着的一样，新版才能不经过系统安装界面自己换上"""
    m = re.sub(r'(?s)<!--.*?-->|android:version(Code|Name)="[^"]*"', '', (ROOT / module / 'AndroidManifest.xml').read_text(encoding='utf-8'))
    h = hashlib.sha256(' '.join(m.split()).encode())
    for d in (ROOT / module / 'res', ROOT / 'assets/fonts'):
        # 按写出来的路径排，Windows 和 Linux 上顺序才一样
        for f in sorted((p for p in d.rglob('*') if p.is_file()), key=lambda p: p.relative_to(d).as_posix()):
            b = f.read_bytes()
            h.update(f.relative_to(d).as_posix().encode() + b'\0' + (b.replace(b'\r\n', b'\n') if f.suffix in ('.xml', '.txt') else b))
    return h.hexdigest()[:16]


def apk(name, module, api, min_api, title, debug=False, code=0, ver='', site=SITE, frame='', twist=None, box=''):
    """code、ver、site、frame、twist 只给更新自检用的包用：换版本号，换查新版的地址，换指纹，改掉源码里的几个字。
    box 是上报日志发到哪里（地址、凭证两行），也只给自检用。正式的包用 keys/tell.bin，见 tools/tell.py"""
    t = time.time()
    need('build-tools/35.0.1', f'platforms/android-{api}')
    w = fresh(OUT / name)
    jar = SDK / f'platforms/android-{api}/android.jar'
    man = (ROOT / module / 'AndroidManifest.xml').read_text(encoding='utf-8')
    if code:
        man = re.sub(r'versionCode="\d+"', f'versionCode="{code}"', re.sub(r'versionName="[^"]+"', f'versionName="{ver}"', man))
    if (site != SITE or box) and 'usesCleartextTraffic' not in man:
        man = man.replace('<application', '<application android:usesCleartextTraffic="true"', 1)
    code, ver = int(re.search(r'versionCode="(\d+)"', man)[1]), re.search(r'versionName="([^"]+)"', man)[1]
    (w / 'AndroidManifest.xml').write_text(man, encoding='utf-8', newline='\n')
    run([BT / f'aapt2{EXE}', 'compile', '--dir', ROOT / module / 'res', '-o', w / 'res.zip'])
    (w / 'gen').mkdir()
    run([BT / f'aapt2{EXE}', 'link', '-o', w / 'base.apk', '-I', jar, '--manifest', w / 'AndroidManifest.xml',
         '--java', w / 'gen', '--auto-add-overlay', *(['--debug-mode'] if debug else []), w / 'res.zip'])
    # 核心也对着安卓的接口编译，用到车机上没有的类当场就报错
    classes = fresh(w / 'classes')
    (w / 'gen/com/cockpitlab/droid').mkdir(parents=True)
    (w / 'gen/com/cockpitlab/droid/Ver.java').write_text(
        '/** 由 tools/build.py 按清单里的版本写出来 */\npackage com.cockpitlab.droid;\n\nfinal class Ver {\n'
        f'    static final int CODE = {code};\n    static final String NAME = "{ver}", API = "{site[0]}", WEB = "{site[1]}", CDN = "{site[2]}";\n}}\n', encoding='utf-8')
    srcs = sources('core/src', 'droid/src', f'{module}/src') + [str(p) for p in (w / 'gen').rglob('*.java')]
    swap = {}
    for p, (old, new) in (twist or {}).items():
        text = (ROOT / p).read_text(encoding='utf-8')
        if old not in text:
            raise RuntimeError(f'{p} 里没有“{old}”')
        swap[str(ROOT / p)] = f = w / 'twist' / p
        f.parent.mkdir(parents=True, exist_ok=True)
        f.write_text(text.replace(old, new, 1), encoding='utf-8')
    javac(classes, [str(swap.get(s, s)) for s in srcs],
          ['-source', '8', '-target', '8', '-bootclasspath', jar, '-classpath', BT / 'core-lambda-stubs.jar'])
    with zipfile.ZipFile(w / 'classes.jar', 'w') as z:
        for p in classes.rglob('*.class'):
            z.write(p, p.relative_to(classes).as_posix())
    fresh(w / 'dex')
    run([java('java'), '-cp', BT / 'lib/d8.jar', 'com.android.tools.r8.D8', '--release', '--min-api', min_api, '--lib', jar,
         '--output', w / 'dex', w / 'classes.jar'])
    for d in (w / 'dex').glob('*.dex'):
        body = d.read_bytes()
        for bad in FORBIDDEN:
            if bad in body:
                raise RuntimeError(f'{name} 里出现了 {bad.decode()}：这会触发坦克400 重启，停止构建')
    with zipfile.ZipFile(w / 'base.apk', 'a', zipfile.ZIP_DEFLATED) as z:
        for d in sorted((w / 'dex').glob('*.dex')):
            z.write(d, d.name)
        z.writestr('assets/shell', frame or shell(module))
        for f in sorted((ROOT / 'assets/fonts').iterdir()):
            z.write(f, f'assets/fonts/{f.name}')
        if box:
            z.writestr('assets/tell', tell.seal(tell.cert(java('keytool'), *keystore()), box.encode()))
        elif name == module and (KEYS / 'tell.bin').is_file():
            z.write(KEYS / 'tell.bin', 'assets/tell')
        for f in pages():
            # 已经压过的不再压，读起来快
            z.write(swap.get(str(f), f), f'assets/{f.relative_to(ROOT).as_posix()}', zipfile.ZIP_STORED if f.suffix in ('.webp', '.woff2') else None)
        # 车型配置，手机上用不着
        for f in sorted((ROOT / 'cars').glob('*.json')) if module == 'car' else []:
            z.write(f, f'assets/cars/{f.name}')
    run([BT / f'zipalign{EXE}', '-f', '-p', '4', w / 'base.apk', w / 'aligned.apk'])
    DIST.mkdir(exist_ok=True)
    out = DIST / f'{title}-{ver}.apk'
    run([java('java'), '-jar', BT / 'lib/apksigner.jar', 'sign', *signers(w, module), '--v1-signing-enabled', 'true',
         '--v2-signing-enabled', 'true', '--min-sdk-version', min_api, '--out', out, w / 'aligned.apk'])
    run([java('java'), '-jar', BT / 'lib/apksigner.jar', 'verify', '--min-sdk-version', min_api, out])
    # 只删自己的，几个包可能在同时打
    Path(f'{out}.idsig').unlink(missing_ok=True)
    mark = hashlib.sha256(repr(sorted(inside(out).items())).encode()).hexdigest()[:12]
    return f'{out.relative_to(ROOT).as_posix()}  {out.stat().st_size / 1024:.0f} KB  内容 {mark}  {time.time() - t:.1f} 秒'


def prop(name):
    """模拟器自检用的假应用，源码在 test/props。用临时的签名，不发布"""
    t = time.time()
    need('build-tools/35.0.1', 'platforms/android-28')
    w, d, jar = fresh(OUT / f'prop-{name}'), ROOT / 'test/props' / name, SDK / 'platforms/android-28/android.jar'
    (w / 'gen').mkdir()
    (w / 'dex').mkdir()
    run([BT / f'aapt2{EXE}', 'compile', '--dir', d / 'res', '-o', w / 'res.zip'])
    run([BT / f'aapt2{EXE}', 'link', '-o', w / 'base.apk', '-I', jar, '--manifest', d / 'AndroidManifest.xml', '--java', w / 'gen', w / 'res.zip'])
    classes = javac(fresh(w / 'classes'), [str(p) for x in (d / 'src', w / 'gen') for p in x.rglob('*.java')],
                    ['-source', '8', '-target', '8', '-bootclasspath', jar, '-classpath', BT / 'core-lambda-stubs.jar'])
    run([java('java'), '-cp', BT / 'lib/d8.jar', 'com.android.tools.r8.D8', '--release', '--min-api', '26', '--lib', jar, '--output', w / 'dex', *classes.rglob('*.class')])
    with zipfile.ZipFile(w / 'base.apk', 'a', zipfile.ZIP_DEFLATED) as z:
        z.write(w / 'dex/classes.dex', 'classes.dex')
    run([BT / f'zipalign{EXE}', '-f', '-p', '4', w / 'base.apk', w / 'aligned.apk'])
    run([java('keytool'), '-genkeypair', '-keystore', w / 'key', '-storetype', 'PKCS12', '-alias', 'a', '-keyalg', 'RSA', '-validity', '30', '-dname', 'CN=props', '-storepass', 'props-only', '-keypass', 'props-only'])
    DIST.mkdir(exist_ok=True)
    out = DIST / f'prop-{name}.apk'
    run([java('java'), '-jar', BT / 'lib/apksigner.jar', 'sign', '--ks', w / 'key', '--ks-pass', 'pass:props-only', '--out', out, w / 'aligned.apk'])
    Path(f'{out}.idsig').unlink(missing_ok=True)
    return f'{out.relative_to(ROOT).as_posix()}  {out.stat().st_size / 1024:.0f} KB  {time.time() - t:.1f} 秒'


def dexjar(name, srcs, extra=()):
    """给 app_process 直接运行的小程序，不用装 APK"""
    need('build-tools/35.0.1', 'platforms/android-28')
    w = fresh(OUT / name)
    jar = SDK / 'platforms/android-28/android.jar'
    classes = javac(fresh(w / 'classes'), srcs, ['-source', '8', '-target', '8', '-bootclasspath', jar, '-classpath', BT / 'core-lambda-stubs.jar', *extra])
    out = w / f'{name}.jar'
    run([java('java'), '-cp', BT / 'lib/d8.jar', 'com.android.tools.r8.D8', '--release', '--min-api', '28', '--lib', jar, '--output', out,
         *classes.rglob('*.class')])
    return out


def sim():
    t = time.time()
    w = fresh(OUT / 'sim')
    core = javac(fresh(w / 'core'), sources('core/src'), ['--release', '8'])
    app = javac(fresh(w / 'app'), sources('sim/src'), ['--release', '17', '-cp', core])
    DIST.mkdir(exist_ok=True)
    out = DIST / 'cockpit-sim.jar'
    with zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED) as z:
        z.writestr('META-INF/MANIFEST.MF', 'Manifest-Version: 1.0\r\nMain-Class: com.cockpitlab.sim.SimMain\r\n\r\n')
        for base in (core, app):
            for p in base.rglob('*.class'):
                z.write(p, p.relative_to(base).as_posix())
        # 只拿到这一个文件也能跑
        for d in ('web', 'profiles', 'cars', 'assets', 'sim/cam'):
            for p in sorted((ROOT / d).rglob('*')):
                if p.is_file():
                    z.write(p, p.relative_to(ROOT).as_posix())
    return f'{out.relative_to(ROOT)}  {out.stat().st_size / 1024:.0f} KB  {time.time() - t:.1f} 秒'


def test(only):
    pages()
    # 每组条件用自己的目录，几组可以同时跑
    w = fresh(OUT / ('test' + (f'-{zlib.crc32(" ".join(only).encode()):08x}' if only else '')))
    core = javac(fresh(w / 'core'), sources('core/src'), ['--release', '8'])
    app = javac(fresh(w / 'app'), sources('sim/src', 'test/src'), ['--release', '17', '-cp', core])
    (ROOT / 'out/snap').mkdir(parents=True, exist_ok=True)
    (w / 'tmp').mkdir()
    # 英文版 Windows 上，Java 收到的中文参数会变成问号，换成 \u91c7 这种写法就没事，正则认得
    only = [re.sub(r'[^\x00-\x7f]', lambda m: f'\\u{ord(m[0]):04x}', x) for x in only]
    p = subprocess.run([java('java'), '-Dfile.encoding=UTF-8', '-Dstdout.encoding=UTF-8', f'-Dtmp={w / "tmp"}', '-Djava.awt.headless=true', '-cp',
                        os.pathsep.join([str(core), str(app)]), 'com.cockpitlab.sim.T', *only], cwd=ROOT)
    wipe(w / 'tmp')
    return p.returncode


JOBS = {
    'car': lambda: apk('car', 'car', 28, '26', 'cockpit-car'),
    'phone': lambda: apk('phone', 'phone', 35, '26', 'cockpit-phone'),
    'sim': sim,
}
# 不写名字时不会构建它们
MAILBOX = 'http://127.0.0.1:47404/\ntest'
EXTRA = {'car-test': lambda: apk('car-test', 'car', 28, '26', 'test-car', debug=True, box=MAILBOX),
         'phone-test': lambda: apk('phone-test', 'phone', 35, '26', 'test-phone', debug=True, box=MAILBOX),
         'hvac': lambda: prop('hvac'), 'stage': lambda: prop('stage')}


def ladder():
    """更新自检用的包，都去电脑上假的 GitHub 查新版（见 smoke_up.py）。old 是很旧的一版，new 就是现在的代码，后面几个各有各的坏法"""
    site = tuple('http://127.0.0.1:47403/' + p for p in ('repos/o/r', 'o/r', 'cdn/o/r/-'))
    start = {m: {f'{m}/src/com/cockpitlab/{m}/App.java': ('super.onCreate();', 'super.onCreate(); if (true) throw new IllegalStateException("自检：一启动就闪退");')} for m in ('car', 'phone')}
    for m, api in (('car', 28), ('phone', 35)):
        for k, kw in {'old': dict(code=1, ver='0.0.1'), 'new': {}, 'crash': dict(code=901, ver='9.0.1', twist=start[m]),
                      'blank': dict(code=902, ver='9.0.2', twist={'web/center.html': ('<div id=link></div>', '<!--')}), 'moved': dict(code=903, ver='9.0.3', frame='另一份清单')}.items():
            if m == 'car' or k != 'blank':
                EXTRA[f'{m}-{k}'] = lambda m=m, api=api, k=k, kw=kw: apk(f'{m}-{k}', m, api, '26', f'up-{m}-{k}', debug=True, site=site, **kw)


ladder()


def main():
    if sys.argv[1:2] == ['test']:
        sys.exit(test(sys.argv[2:]))
    known = {**JOBS, **EXTRA}
    unknown = [a for a in sys.argv[1:] if a not in known and sys.argv[1:] != ['ladder']]
    if unknown:
        sys.exit(f'不认识：{unknown}，可选 {list(known)}')
    want = sys.argv[1:] or list(JOBS)
    if want == ['ladder']:
        want = [k for k in EXTRA if k.startswith(('car-', 'phone-')) and not k.endswith('-test')]
    keystore()
    bad = 0
    with cf.ThreadPoolExecutor(3) as ex:
        fs = {ex.submit(known[j]): j for j in want}
        for f in cf.as_completed(fs):
            try:
                print('完成', fs[f], f.result())
            except Exception as e:
                bad += 1
                print('失败', fs[f], e)
    sys.exit(1 if bad else 0)


if __name__ == '__main__':
    if hasattr(sys.stdout, 'reconfigure'):
        sys.stdout.reconfigure(encoding='utf-8')
    main()
