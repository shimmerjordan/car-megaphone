"""方块主题的字：把 Fusion Pixel 12px 点阵字（SIL OFL 1.1，github.com/TakWolf/fusion-pixel-font）排成一张黑白图。
python tools/art/pixeltext.py fusion-pixel-font-12px-proportional-bdf-*.zip
每格 12×12。第 0 行是 ! 到 ~，第 1 行是国标码 A1 区的标点，后面 72 行是 B0 到 F7 区的汉字，和国标码同一个顺序，页面照码表就找得到。
英文字母和标点各有多宽，打印出来抄进 web/themes/block.js 的 ADV。要 Pillow。"""
import sys, zipfile
from pathlib import Path
from PIL import Image

OUT = Path(__file__).resolve().parents[2] / 'web/art/block/text.png'


def glyphs(bdf):
    out = {}; code = None; box = None; adv = 0; rows = None
    for line in bdf.splitlines():
        word, _, rest = line.partition(' ')
        if word == 'ENCODING': code = int(rest)
        elif word == 'DWIDTH': adv = int(rest.split()[0])
        elif word == 'BBX': box = [int(x) for x in rest.split()]
        elif word == 'BITMAP': rows = []
        elif word == 'ENDCHAR': out[code] = (adv, box, rows); rows = None
        elif rows is not None: rows.append(line)
    return out


def main():
    with zipfile.ZipFile(sys.argv[1]) as z: g = glyphs(z.read('fusion-pixel-12px-proportional-zh_hans.bdf').decode())
    im = Image.new('1', (94 * 12, 74 * 12)); lost = []
    def put(ch, col, row, top):
        q = g.get(ord(ch))
        if not q: lost.append(ch); return 0
        adv, (w, h, x0, y0), rows = q
        for j, r in enumerate(rows):
            bits = int(r, 16); n = len(r) * 4; y = top - (y0 + h - 1 - j)
            for i in range(w):
                if bits >> (n - 1 - i) & 1 and 0 <= x0 + i < 12 and 0 <= y < 12: im.putpixel((col * 12 + x0 + i, row * 12 + y), 1)
        return adv
    def line(a, row):
        out = ''
        for i in range(94):
            try: w = put(bytes([a, 0xA1 + i]).decode('gb18030'), i, row, 10)
            except UnicodeDecodeError: w = 0
            out += '%x' % min(w, 15)
        return out
    print(''.join('%x' % put(chr(33 + i), i, 0, 9) for i in range(94))); print(line(0xA1, 1))
    for a in range(0xB0, 0xF8): line(a, a - 0xB0 + 2)
    OUT.parent.mkdir(parents=True, exist_ok=True); im.save(OUT, optimize=True); print(OUT, OUT.stat().st_size, '字节，字体里没有：', ''.join(lost))


main()
