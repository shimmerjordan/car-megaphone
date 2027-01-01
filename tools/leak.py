#!/usr/bin/env python3
"""查公开出去的东西里有没有个人信息：仓库里的每个文件，和打好的安装包。每次推送都跑。

用法: python tools/leak.py [安装包.apk ...]

这里只认样子：邮箱、手机号、网卡地址、车架号、电脑上的路径、密钥和凭证。作者的联系方式是有意公开的，写在 credit.js 里，不算。
自己另外要防的词（真名、公司、用的哪家服务……）一行一个写进 keys/words.txt，那个文件不进 git，只在自己电脑上查得到。
"""
import io, re, subprocess, sys, zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MINE = re.search(r"mail: '([^']+)'", (ROOT / 'car/assets/ui/credit.js').read_text('utf-8')).group(1)
KINDS = {
    '邮箱': r'[\w.%+-]{2,40}@(?:[A-Za-z0-9-]{1,30}\.){1,3}(?:com|cn|net|org|io|me|dev|cc|global|uk)\b',
    '手机号': r'(?<![\w.])1[3-9]\d{9}(?![\w.])',
    '网卡地址': r'(?i)(?<![\w:])[0-9a-f]{2}(?::[0-9a-f]{2}){5}(?![\w:])',
    '车架号': r'(?<!\w)L(?=[A-HJ-NPR-Z]*\d)[A-HJ-NPR-Z0-9]{10}\d{6}(?!\w)',
    '电脑上的路径': r'[A-Za-z]:[\\/]{1,2}Users[\\/]{1,2}[\w.-]+|(?<![\w.])/(?:home|Users)/[\w.-]+/',
    '密钥、凭证': r'(?<![\w-])[\w-]{40}:[\w-]{27}=:[\w=-]{40,}|(?<!\w)sk-\w{20,}|gh[pousr]_\w{30,}|github_pat_\w+|(?<!\w)(?:AKIA|LTAI)\w{12,}|BEGIN [A-Z ]*PRIVATE KEY',
}
# 编出来测试用的，和本来就是公开的
FINE = re.compile(r'noreply|@(?:[\w.-]+\.)?example\.|^' + re.escape(MINE) + r'$|^1381234|^13800138000$|^02:|^LTEST|runneradmin|^/home/(?:you|user|runner)/')
# 字体的许可文件要原样带着，里面有字体作者自己公开的邮箱
LICENSE = re.compile(r'(?:^|/)(?:[\w-]+-)?OFL(?:-[\w-]+)?\.txt$')
# 图片、视频、字体、声音里没有中文，硬当中文读会凭空凑出邮箱来
MEDIA = re.compile(r'(?i)\.(?:png|jpe?g|webp|gif|ico|mp4|webm|ttf|otf|woff2?|ogg|opus|mp3|wav|m4a|glb)$')
OWN = ROOT / 'keys' / 'words.txt'
if OWN.is_file():
    w = [re.escape(x.strip()) for x in OWN.read_text('utf-8').splitlines() if x.strip() and not x.startswith('#')]
    if w: KINDS['自己列的词'] = '(?i)' + '|'.join(w)
RULES = {k: re.compile(v) for k, v in KINDS.items()}


def mask(s):
    """报出来的也遮住：GitHub 上的运行记录谁都看得到"""
    return s[:3] + '…' + s[-2:] if len(s) > 6 else s[:1] + '…'


def scan(name, data, found):
    if name.endswith(('.apk', '.zip', '.jar')) and data[:2] == b'PK':
        with zipfile.ZipFile(io.BytesIO(data)) as z:
            for n in z.namelist(): scan(name + ' 里的 ' + n, z.read(n), found)
        return
    for s in {data.decode('latin1')} if MEDIA.search(name) else {data.decode('latin1'), data.decode('utf-8', 'ignore')}:       # 界面和文档是中文，代码包里是一段段的字
        for k, r in RULES.items():
            if k == '邮箱' and LICENSE.search(name): continue
            for m in r.finditer(s):
                if not FINE.search(m.group(0)): found.add((name, k, mask(m.group(0))))


def main():
    sys.stdout.reconfigure(encoding='utf-8')
    found, n = set(), 0
    if len(sys.argv) > 1: files = [(Path(a).name, Path(a)) for a in sys.argv[1:]]
    else:
        ls = subprocess.run(['git', '-C', str(ROOT), 'ls-files', '-z', '-co', '--exclude-standard'], capture_output=True, check=True).stdout.decode()
        files = [(f, ROOT / f) for f in ls.split('\0') if f]
    for name, f in files:
        if f.is_file(): n += 1; scan(name, f.read_bytes(), found)
    print('== 有没有个人信息')
    for x in sorted(found): print('  失败  %s：%s %s' % x)
    if not found: print('  通过  %s，%d 个文件，都没有' % ('安装包' if len(sys.argv) > 1 else '源码', n))
    sys.exit(1 if found else 0)


if __name__ == '__main__':
    main()
