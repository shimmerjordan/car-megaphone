#!/usr/bin/env python3
"""下载主题用的字体到 web/fonts。全部是 SIL OFL 1.1 授权，可以随应用一起发布。

用法：python tools/fonts.py [放原字体的文件夹]
英文数字只取拉丁字母那一小份。中文的三套要写路名、歌名、歌词和用户自己打的字，留常用汉字（GB2312 一级，3755 个），要先装 fonttools 和 brotli。
给了文件夹就先用里面的 kuaile.ttf、serif.ttf、brush.ttf，没有才下载。
"""
import io, re, sys, urllib.parse, urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / 'web/fonts'
UA = {'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36'}
LATIN = [('Rajdhani', 600), ('Rajdhani', 700), ('Orbitron', 700), ('Barlow Condensed', 500), ('Barlow Condensed', 700), ('Baloo 2', 700), ('Cinzel', 700), ('Titan One', 400), ('Kanit', '800i'), ('VT323', 400), ('Chakra Petch', 700)]  # 粗细后面带 i 的是斜体
RAW = 'https://raw.githubusercontent.com/google/fonts/main/ofl/'
FULL = [('ZCOOL KuaiLe', 400, 'kuaile.ttf', RAW + 'zcoolkuaile/ZCOOLKuaiLe-Regular.ttf'), ('Noto Serif SC', 700, 'serif.ttf', RAW + 'notoserifsc/NotoSerifSC%5Bwght%5D.ttf'), ('Ma Shan Zheng', 400, 'brush.ttf', RAW + 'mashanzheng/MaShanZheng-Regular.ttf')]
SHOWN = [*sorted((ROOT / 'web/themes').glob('*.js')), *sorted((ROOT / 'web/js').glob('*.js'))]
get = lambda u: urllib.request.urlopen(urllib.request.Request(u, headers=UA), timeout=120).read()
used = lambda: set(re.findall(r'[\u3000-\u30ff\u4e00-\u9fff\uff00-\uffef]', ''.join(p.read_text(encoding='utf-8') for p in SHOWN)))
common = lambda: {bytes([a, b]).decode('gb2312') for a in range(0xB0, 0xD8) for b in range(0xA1, 0xFF) if not (a == 0xD7 and b > 0xF9)}


def css(family, weight):
    axis = f'ital,wght@1,{weight[:-1]}' if str(weight).endswith('i') else f'wght@{weight}'
    return get(f'https://fonts.googleapis.com/css2?family={urllib.parse.quote_plus(family)}:{axis}').decode()


def cut(data, weight, chars):
    from fontTools import subset
    from fontTools.ttLib import TTFont
    f = TTFont(io.BytesIO(data))
    if 'fvar' in f:
        from fontTools.varLib.instancer import instantiateVariableFont
        f = instantiateVariableFont(f, {'wght': weight})
    o = subset.Options(); o.flavor = 'woff2'; o.layout_features = []; o.hinting = False; o.desubroutinize = True; o.name_IDs = [0, 1, 2, 13, 14]; o.notdef_outline = True
    s = subset.Subsetter(o); s.populate(unicodes=[ord(c) for c in chars]); s.subset(f); f.flavor = 'woff2'; b = io.BytesIO(); f.save(b); return b.getvalue()


def main():
    OUT.mkdir(parents=True, exist_ok=True); at = Path(sys.argv[1]) if len(sys.argv) > 1 else None; rules = ['/* 由 tools/fonts.py 生成。字体都是 SIL OFL 1.1 授权，授权全文在 OFL.txt */']; han = used()

    def put(fam, w, b):
        name = re.sub(r'\W', '', fam).lower() + f'-{w}.woff2'; (OUT / name).write_bytes(b); print(f'{fam} {w}: {len(b) // 1024} KB')
        rules.append(f"@font-face{{font-family:'{fam}';{'font-style:italic;' if str(w).endswith('i') else ''}font-weight:{str(w).rstrip('i')};font-display:block;src:url({name}) format('woff2')}}")
    for fam, w in LATIN:
        put(fam, w, get(re.findall(r'url\((https://[^)]+)\)', css(fam, w))[-1]))  # 拉丁字母的那一段总是最后一段
    text = ''.join(chr(i) for i in range(32, 127)) + '·…—“”‘’，。！？、：；（）《》°♪' + ''.join(sorted(common() | han))
    for fam, w, name, url in FULL:
        put(fam, w, cut((at / name).read_bytes() if at and (at / name).is_file() else get(url), w, text))
    (OUT / 'fonts.css').write_text('\n'.join(rules) + '\n', encoding='utf-8', newline='\n')


if __name__ == '__main__':
    if hasattr(sys.stdout, 'reconfigure'): sys.stdout.reconfigure(encoding='utf-8')
    main()
