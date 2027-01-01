#!/usr/bin/env python3
"""座舱这一块自己的工具。安装包由 tools/build-car.sh 打，这里只管测试和电脑上的仿真器。

用法：python cockpit/tools/build.py test [正则]      编译并运行测试，正则用来只跑名字匹配的几组
      python cockpit/tools/build.py sim              仿真器，产物是 cockpit/dist/cockpit-sim.jar
      python cockpit/tools/build.py assets <文件夹>  把安装包里要带的网页、字体、车型配置放进去，build-car.sh 用
      python cockpit/tools/build.py check            只查网页里有没有车机不认识的写法
      python cockpit/tools/build.py compile          对着安卓 9 的接口把车机上跑的代码编译一遍，不打包
      python cockpit/tools/build.py prop hvac stage  模拟器检查用的假应用，产物是 cockpit/dist/prop-<名字>.apk

要 JDK 17：先认 JAVA_HOME，没有就用 toolchain/jdk 里的。compile 和 prop 还要 JAR（android-28 的 android.jar），没设就到 tools/.cache 里找；prop 还要 BT（build-tools），和 tools/build-car.sh 一样。
"""
import os
import re
import shutil
import subprocess
import sys
import time
import zipfile
import zlib
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / 'out/build'
DIST = ROOT / 'dist'
EXE = '.exe' if os.name == 'nt' else ''
# 只在电脑上用的网页，不进安装包
PC_PAGES = {'sim.html', 'garage.html', 'js/sim.js', 'js/garage.js', 'js/glb.js'}
# 车机自带的浏览器内核是 66 版，这些新写法它不认识，页面会整个打不开或者排乱
TOO_NEW = [r'\?\.(?!\d)', r'\?\?', r'\.flat(Map)?\(', r'(?<!M4)\.at\(', r'\b(replaceAll|matchAll|fromEntries|roundRect|getTransform|allSettled|replaceChildren|structuredClone)\(',
           r'\b(createConicGradient|OffscreenCanvas|queueMicrotask|globalThis)\b', r'\|\|=|&&=', r'\d_\d{3}\b', r'\b(conic-gradient|backdrop-filter|accent-color|color-mix|dvh)\b',
           r'\baspect-ratio\s*:', r'[{;\s]inset\s*:', r'[:\s(](min|max|clamp)\([^)]*(px|vw|vh|%)', r':(is|where|focus-visible)\b']


def java(tool):
    homes = [Path(os.environ[k]) / 'bin' for k in ('JAVA_HOME',) if os.environ.get(k)] or sorted((ROOT / 'toolchain/jdk').glob('*/bin'))
    if not homes:
        sys.exit('没有 JDK 17：先设好 JAVA_HOME')
    return str(homes[-1] / (tool + EXE))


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


def assets(to):
    """安装包里都放在 assets/cockpit/ 下面，不和鸣野自己的混"""
    to = Path(to) / 'cockpit'
    for f in [*pages(), *sorted((ROOT / 'cars').glob('*.json')), *sorted((ROOT / 'assets/fonts').iterdir())]:
        r = f.relative_to(ROOT).as_posix().replace('assets/fonts/', 'fonts/', 1)
        d = to / r
        d.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(f, d)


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


def jar28():
    jar = Path(os.environ.get('JAR') or ROOT.parent / 'tools/.cache/android-28/android-9/android.jar')
    if not jar.is_file():
        sys.exit('没有安卓 9 的 android.jar：先跑 export $(bash tools/get-tools.sh jar28)')
    return jar


def droid(w, srcs):
    """对着安卓 9 的接口编译到 w/classes"""
    a = ['-source', '8', '-target', '8', '-bootclasspath', jar28()]
    return javac(fresh(w / 'classes'), srcs, [*a, '-classpath', javac(fresh(w / 'stubs'), sources('../tools/stubs'), a)])


def bt():
    if not os.environ.get('BT'):
        sys.exit('没有 BT（build-tools）：先跑 export $(bash tools/get-tools.sh bt)')
    return Path(os.environ['BT'])


def d8(out, classes):
    # 先并成一个文件：几百个类一个个写在命令里，Windows 嫌太长
    one = classes.parent / 'classes.zip'
    with zipfile.ZipFile(one, 'w') as z:
        for p in classes.rglob('*.class'):
            z.write(p, p.relative_to(classes).as_posix())
    run([java('java'), '-cp', bt() / 'lib/d8.jar', 'com.android.tools.r8.D8', '--release', '--min-api', '26', '--lib', jar28(), '--output', out, one])


def dexjar(name, srcs):
    """给 app_process 直接跑的小程序，不用装"""
    w = fresh(OUT / name)
    d8(w / f'{name}.jar', droid(w, srcs))
    return w / f'{name}.jar'


def compile_car():
    t = time.time()
    droid(fresh(OUT / 'car'), sources('core/src', 'droid/src', 'car/src'))
    return f'车机上的代码编译通过  {time.time() - t:.1f} 秒'


def prop(name):
    """源码在 test/props。用临时的签名，只装进模拟器，不发布"""
    t = time.time()
    w, d = fresh(OUT / f'prop-{name}'), ROOT / 'test/props' / name
    (w / 'gen').mkdir()
    (w / 'dex').mkdir()
    run([bt() / f'aapt2{EXE}', 'compile', '--dir', d / 'res', '-o', w / 'res.zip'])
    run([bt() / f'aapt2{EXE}', 'link', '-o', w / 'base.apk', '-I', jar28(), '--manifest', d / 'AndroidManifest.xml', '--java', w / 'gen', w / 'res.zip'])
    d8(w / 'dex', droid(w, [str(p) for x in (d / 'src', w / 'gen') for p in sorted(x.rglob('*.java'))]))
    with zipfile.ZipFile(w / 'base.apk', 'a', zipfile.ZIP_DEFLATED) as z:
        z.write(w / 'dex/classes.dex', 'classes.dex')
    run([bt() / f'zipalign{EXE}', '-f', '-p', '4', w / 'base.apk', w / 'aligned.apk'])
    key = ['-storepass', 'props-only', '-keypass', 'props-only']
    run([java('keytool'), '-genkeypair', '-keystore', w / 'key', '-storetype', 'PKCS12', '-alias', 'a', '-keyalg', 'RSA', '-validity', '30', '-dname', 'CN=props', *key])
    DIST.mkdir(exist_ok=True)
    out = DIST / f'prop-{name}.apk'
    run([java('java'), '-jar', bt() / 'lib/apksigner.jar', 'sign', '--ks', w / 'key', '--ks-pass', 'pass:props-only', '--v4-signing-enabled', 'false', '--out', out, w / 'aligned.apk'])
    return f'{out.relative_to(ROOT).as_posix()}  {out.stat().st_size / 1024:.0f} KB  {time.time() - t:.1f} 秒'


def test(only):
    if not only:
        pages()     # 只跑几组时不查网页，cockpit/test.sh 会单独查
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


def main():
    if hasattr(sys.stdout, 'reconfigure'):
        sys.stdout.reconfigure(encoding='utf-8')
    a = sys.argv[1:]
    if a[:1] == ['test']:
        sys.exit(test(a[1:]))
    if a[:1] == ['assets'] and len(a) == 2:
        return assets(a[1])
    if a == ['check']:
        print(f'{len(pages())} 个网页文件没问题')
        return None
    if a in (['sim'], ['compile']) or a[:1] == ['prop'] and a[1:]:
        try:
            for f in [sim] if a == ['sim'] else [compile_car] if a == ['compile'] else [lambda n=n: prop(n) for n in a[1:]]:
                print(f())
        except RuntimeError as e:
            sys.exit(str(e))
        return None
    sys.exit(__doc__)


if __name__ == '__main__':
    main()
