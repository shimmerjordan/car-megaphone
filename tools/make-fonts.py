"""生成界面用的两个字体（只留用得到的字）。
用法: python make-fonts.py <NotoSansSC-Bold.otf> <BarlowCondensed-SemiBold.ttf> <fonttools 所在目录>
来源: github.com/notofonts/noto-cjk 、 github.com/google/fonts ，均为 SIL OFL 1.1
"""
import pathlib, sys
noto, barlow, lib = sys.argv[1:4]
sys.path.insert(0, lib)
from fontTools import subset

root = pathlib.Path(__file__).resolve().parent.parent / 'car'
out = root / 'assets/ui/fonts'
out.mkdir(exist_ok=True)

# 一级常用字 3755 个 + 界面和原生代码里出现过的所有字：歌名、音效名也基本都能用同一套粗体
chars = set()
for hi in range(0xB0, 0xD8):
    for lo in range(0xA1, 0xFF):
        try: chars.add(bytes([hi, lo]).decode('gb2312'))
        except UnicodeDecodeError: pass
for f in [*(root / 'assets/ui').glob('*.[jhc]*'), *root.glob('assets/ui/dash/*.js'), *root.glob('assets/lockchime/index.json'), *root.glob('src/**/*.java'),
          *root.parent.glob('phone/assets/ui/*.js'), *root.parent.glob('cockpit/web/js/**/*.js')]:
    chars |= set(f.read_text('utf-8'))
chars |= set(map(chr, range(0x20, 0x7F))) | set('，。、；：？！“”‘’（）《》「」—…·～￥％＋－×')

def make(src, text, name, drop):
    o = subset.Options()
    o.flavor = 'woff2'
    o.layout_features = [] if drop else ['kern', 'tnum']
    o.hinting = False
    o.notdef_outline = True
    font = subset.load_font(src, o)
    s = subset.Subsetter(o)
    s.populate(text=''.join(sorted(text)))
    s.subset(font)
    subset.save_font(font, str(out / name), o)
    print(name, len(font.getBestCmap()), '字', (out / name).stat().st_size // 1024, 'KB')

make(noto, chars, 'NotoSansSC-Bold.woff2', True)
make(barlow, set('0123456789:.-+%/ RDPN'), 'BarlowCondensed-SemiBold.woff2', False)
