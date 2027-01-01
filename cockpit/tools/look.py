#!/usr/bin/env python3
"""看采集包：解开，说清读到了什么，再把日志和总线按动作对一遍，找出每个动作让什么变了。

  python tools/look.py 采集_1228_153000.zip              解到 采集/ 里同名的文件夹，结论写在里面的“看这里.txt”“逐步对照.txt”，录了总线的还有“总线对照.txt”
  python tools/look.py 采集_1228_153000.zip gear         只看时间线里带这个词的行，前面标着当时在做哪个动作
"""
import base64
import bisect
import json
import re
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
NUM = re.compile(r'0x[0-9a-fA-F]+|-?\d+(?:\.\d+)?')
# 月 日 时间 程序名.进程号 缓冲区 代码 内容
LOG = re.compile(r'\w{3}\s+\d+\s+\d\d:\d\d:\d\d\.\d+\s+(\S+?)\.\d+\S*\s+\S+\s+\d+\*?\s+(.*)$')
KINDS = {'K': '适配服务', 'C': '总线报文', 'P': '车辆属性', 'S': '设置', 'B': '广播', 'D': '显示屏', 'G': '应用读数', 'N': '备注', 'L': '安卓日志'}


def tape(z):
    """时间线：类型、毫秒、内容"""
    if 'timeline.txt' not in z.namelist():
        return
    with z.open('timeline.txt') as f:
        for raw in f:
            p = raw.decode('utf-8', 'replace').rstrip('\r\n').split(' ', 2)
            if len(p) == 3 and p[1].isdigit():
                yield p[0], int(p[1]), p[2]


def windows(z):
    """每个动作从哪一毫秒到哪一毫秒：[开始, 结束, 编号, 说明, 怎么结束的]"""
    w = []
    for t, ms, s in tape(z):
        if t != 'M':
            continue
        what, _, rest = s.partition(' ')
        if what == 'begin':
            name, _, text = rest.partition(' ')
            w.append([ms, None, name, text, ''])
        elif w and w[-1][1] is None and rest == w[-1][2]:
            w[-1][1], w[-1][4] = ms, what
    return w


def unpack(z, to):
    """车上的文件名区分大小写，电脑上不区分，撞名的后面加编号"""
    seen = set()
    for n in z.namelist():
        parts = [re.sub(r'[<>:"|?*\\\x00-\x1f]', '_', p) for p in n.split('/') if p not in ('', '.', '..')]
        if not parts or n.endswith('/'):
            continue
        name, k = '/'.join(parts), 2
        while name.lower() in seen:
            name, k = '/'.join(parts) + f'~{k}', k + 1
        seen.add(name.lower())
        p = to / name
        # Windows 上路径超过 260 个字要用这种写法
        p = Path('\\\\?\\' + str(p)) if sys.platform == 'win32' else p
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_bytes(z.read(n))


def binaries(z, info, to):
    """补采时用 od、base64 这类命令带回来的二进制文件，还原成原样"""
    made = []
    for i, l in enumerate(info.get('extra') or [], 1):
        m = re.match(r'qnx (od -An -v -tx1|xxd -p|hd -v|base64|openssl base64 -in) (/\S+)$', l)
        n = f'extra/{i:03d}.txt'
        if not m or n not in z.namelist():
            continue
        s = z.read(n).decode('latin-1')
        if m[1] == 'hd -v':
            s = ' '.join(x[1] for x in re.finditer(r'(?m)^[0-9a-fA-F]+:?\s+((?:[0-9a-fA-F]{2}[ -]+){1,16})', s)).replace('-', ' ')
        try:
            b = base64.b64decode(re.sub(r'\s+', '', s), validate=True) if 'base64' in m[1] else bytes.fromhex(re.sub(r'\s+', '', s))
        except ValueError as e:
            made.append(f'{l} 还原不了：{e}')
            continue
        f = to / f'extra/{i:03d}_{m[2].rsplit("/", 1)[1]}'
        f.write_bytes(b)
        made.append(f'{m[2]} -> {f.name}，{len(b)} 字节')
    return made


def compare(z, w):
    """每个动作期间，哪些日志头一回出现，或者里面的数和之前不一样了。很多动作里都在变的是计时、刷新之类，不列"""
    begins = [x[0] for x in w]
    last, where = {}, {}
    rows, other = [{} for _ in w], [[] for _ in w]
    for t, ms, s in tape(z):
        i = bisect.bisect_right(begins, ms) - 1
        if i < 0 or t == 'C' or t == 'M' and not s.startswith('note '):
            continue
        if t != 'Q':
            other[i].append(f'{KINDS.get(t, t)}  {s[:300]}')
            continue
        m = LOG.match(s)
        if not m:
            continue
        key, val = (m[1], NUM.sub('#', m[2])), NUM.findall(m[2])
        old = last.get(key)
        if old == val:
            continue
        last[key] = val
        where.setdefault(key, set()).add(i)
        rows[i].setdefault(key, []).append((ms, old, m[2]))
    out, common = [], max(3, len(w) // 4)
    for i, (a, b, name, text, did) in enumerate(w):
        out.append(f'【{name}】{text}　{a / 1000:.1f} 到 {(b or a) / 1000:.1f} 秒' + ('' if did == 'next' else f'　没有做完：{did or "中断"}'))
        # 第一步是静止时的样子，全都是“头一回出现”，不用列
        l = sorted((k for k in rows[i] if len(where[k]) <= common), key=lambda k: (len(where[k]), rows[i][k][0][0])) if i else []
        for k in l[:60]:
            for ms, old, s in rows[i][k][:3]:
                out.append(f'  +{(ms - a) / 1000:4.1f}  {k[0]}  {s[:240]}' + (f'　（之前 {" ".join(old)[:80]}）' if old else '　（头一回）'))
        if len(l) > 60:
            out.append(f'  …还有 {len(l) - 60} 种')
        out += ['  ' + x for x in list(dict.fromkeys(other[i]))[:30]] + ['']
    return out


def runs(mask, size, still):
    """变了的那几位，挨着的连成一段；中间隔着三位以内、一直没动过的，也算一段。从每个字节的高位数起。返回 [(第一位, 最后一位)]"""
    out = []
    for i in range(size * 8):
        if mask >> (size * 8 - 1 - i) & 1:
            if out and i - out[-1][1] <= 4 and all(still(k) for k in range(out[-1][1] + 1, i)):
                out[-1][1] = i
            else:
                out.append([i, i])
    return out


def bus(z, w):
    """每个动作期间，总线上哪几位变了。很多动作里都在变的是计数、校验、传感器，不列。位置的写法和车型配置里的 at、bit、len 一样"""
    begins = [x[0] for x in w]
    last, rows, where, new = {}, [{} for _ in w], {}, [[] for _ in w]
    for t, ms, s in tape(z):
        i = bisect.bisect_right(begins, ms) - 1
        if t != 'C' or i < 0:
            continue
        at, _, h = s.partition(' ')
        b = bytes.fromhex(h)
        old = last.get(at)
        last[at] = b
        # 平时不发、动了才发的报文，头一回来就说明和这一步有关。第一步里全都是头一回，不列
        if old is None and i:
            new[i].append(f'  头一回来　0x{at}　{h}')
        if old is None or len(old) != len(b) or old == b:
            continue
        x, y = int.from_bytes(old, 'big'), int.from_bytes(b, 'big')
        m = x ^ y
        # 这一步里每条报文变过的位合在一起；先后是什么样也留着
        r = rows[i].setdefault(at, [0, len(b), []])
        r[0] |= m
        if not r[2]:
            r[2].append(x)
        if len(r[2]) < 400:
            r[2].append(y)
    for i, r in enumerate(rows):
        for at, (m, n, _) in r.items():
            for k in range(n * 8):
                if m >> (n * 8 - 1 - k) & 1:
                    where.setdefault((at, k), set()).add(i)
    if not last:
        return []
    most, out = max(3, len(w) // 12), []
    for i, (a, b, name, text, did) in enumerate(w):
        found = []
        for at, (m, n, seen) in rows[i].items():
            keep = 0
            for k in range(n * 8):
                if (at, k) in where and i in where[at, k] and len(where[at, k]) <= most:
                    keep |= 1 << (n * 8 - 1 - k)
            for p, q in runs(keep, n, lambda k: (at, k) not in where):
                size, shift = q - p + 1, n * 8 - 1 - q
                v = []
                for x in seen:
                    x = x >> shift & (1 << size) - 1
                    if not v or v[-1] != x:
                        v.append(x)
                steps = sorted(set().union(*(where.get((at, k), ()) for k in range(p, q + 1))))
                found.append((len(steps), at, p // 8 * 8 + 7 - p % 8, size, v, [w[k][2] for k in steps if k != i]))
        if not found and not new[i]:
            continue
        out.append(f'【{name}】{text}' + ('' if did == 'next' else f'　没有做完：{did or "中断"}'))
        for _, at, bit, size, v, others in sorted(found)[:30]:
            out.append(f'  at 0x{at} bit {bit} len {size}　' + ' → '.join(map(str, v[:8])) + (' …' if len(v) > 8 else '') + ('　只有这一步' if not others else '　另外还有 ' + ' '.join(others[:5])))
        if len(found) > 30:
            out.append(f'  …还有 {len(found) - 30} 处')
        out += new[i][:20]
        out.append('')
    return out or ['没有哪一位是只跟着某几个动作变的']


def about(z, info, w):
    names = set(z.namelist())
    sec = info.get('ms', 0) // 1000
    o = [f"{ {'park': '停车采集', 'check': '核对数据', 'drive': '行车采集', 'extra': '补采'}.get(info.get('mode'), info.get('mode')) }　{info.get('time')}　{sec // 60} 分 {sec % 60} 秒　{info.get('app')}"]
    n = {}
    cut = []
    for t, ms, s in tape(z):
        n[t] = n.get(t, 0) + 1
        if t == 'N' and '断开' in s:
            cut.append(f'  {ms / 1000:.1f} 秒　{s}')
    o.append('时间线：' + '，'.join(f'{"QNX 日志" if k == "Q" else "动作标记" if k == "M" else KINDS.get(k, k)} {v} 行' for k, v in sorted(n.items(), key=lambda x: -x[1])))
    o += cut
    bad = [x for x in w if x[4] != 'next']
    if w:
        o.append(f'动作：{len(w) - len(bad)} 个做完' + (f'，{len(bad)} 个没做：' + '、'.join(x[3] for x in bad) if bad else ''))
    items = info.get('items') or []
    o.append(f"参数：读到 {sum(1 for x in items if x.get('ok'))} 项，没读到 {sum(1 for x in items if not x.get('ok'))} 项")
    o += ['', '安卓的显示屏']
    if 'android/displays.txt' in names:
        o += ['  ' + l for l in z.read('android/displays.txt').decode('utf-8', 'replace').splitlines() if re.match('==|real|state', l)]
    o += ['', 'QNX 的显示屏']
    dpy = sorted(x for x in names if re.match(r'qnx/screen/\d+/dpy-', x))
    for x in dpy:
        o.append('  ' + x)
        o += ['    ' + l.strip() for l in z.read(x).decode('utf-8', 'replace').splitlines()[:40] if l.strip()]
    if not dpy:
        o.append('  没有读到。看 qnx/files 里的 graphics.conf 和 qnx/pidin-ar.txt')
    o += ['', '没读到或只读到一部分的']
    o += [f"  {x['name']}（{x['file']}）：{x['note']}" for x in items if x.get('note')] or ['  没有']
    return o


def main(a):
    if not a or a[0] in ('-h', '--help'):
        return print(__doc__)
    f = Path(a[0])
    with zipfile.ZipFile(f) as z:
        w = windows(z)
        if len(a) > 1:
            begins = [x[0] for x in w]
            for t, ms, s in tape(z):
                if a[1].lower() in s.lower():
                    i = bisect.bisect_right(begins, ms) - 1
                    print(f'{ms / 1000:8.1f} {w[i][2] if i >= 0 else "":14} {t} {s}')
            return
        info = json.loads(z.read('info.json').decode('utf-8'))
        to = ROOT / '采集' / f.stem
        unpack(z, to)
        o = about(z, info, w)
        made = binaries(z, info, to)
        if made:
            o += ['', '还原的二进制文件'] + ['  ' + x for x in made]
        (to / '看这里.txt').write_text('\n'.join(o) + '\n', encoding='utf-8')
        print('\n'.join(o[:60]))
        if w:
            (to / '逐步对照.txt').write_text('\n'.join(compare(z, w)) + '\n', encoding='utf-8')
            b = bus(z, w)
            if b:
                (to / '总线对照.txt').write_text('\n'.join(b) + '\n', encoding='utf-8')
        print(f'\n全部在 {to}')


if __name__ == '__main__':
    if hasattr(sys.stdout, 'reconfigure'):
        sys.stdout.reconfigure(encoding='utf-8')
    main(sys.argv[1:])
