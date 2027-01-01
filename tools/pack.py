"""打包的最后一步：把 classes.dex 放进 aapt2 出的包里，再写进外壳的编号和上报用的地址。两个 build-*.sh 都用它。

用法: python -I tools/pack.py <aapt2 出的.apk> <放着 classes.dex 的文件夹> <AndroidManifest.xml> <输出.apk> <签名密钥文件> <它的证书.pem>

外壳的编号（assets/shell）决定用户那边怎么更新：
  和装着的那一版一样 → 软件自己换上，不经过系统安装器；
  不一样 → 只能走系统安装器，要用户点。
清单里除了版本号、注释和开机广播的先后（android:priority），改了任何一个字编号都会变，因为系统只认装着的那份清单。
开机广播的先后不算：旧外壳照样跑得了新版，只是开机时还按老次序轮到它，重新安装一次才会提前。
LATER 里的权限也不算：没有它们照样跑，软件自己会看装着的那份有没有，用到时再请用户重新安装一次。
座舱（com.cockpitlab.…）的组件也不算：不开仪表盘功能的人用不着，照旧自己换新版；开的时候软件会看装着的那份有没有。
外壳那几个类（shared/…/link 里的 Shell、Runs、Again）改得和旧版对不上时，把 PROTOCOL 加一。

上报用的地址和凭证（assets/tell）不写在源码里。shared/tell.txt 是加密过的，只有正式签名密钥打得开；放进安装包时换成
用证书加密，软件用自己的签名打开（Tell.java）。用别的密钥打的包没有它，软件里就不显示直接上报。

两份许可证也放进去（assets/LICENSE、assets/LICENSE-MIT），拿到安装包的人看得到。
"""
import base64
import hashlib
import hmac
import os
import re
import struct
import sys
import zipfile

PROTOCOL = 1
# 连这几样车机会重启，代码里一个字都不许出现
FORBIDDEN = [b'com.gwm.android.adapter', b'gwm_adapter', b'IGwmAdapterService']
LATER = ['ACCESS_FINE_LOCATION']                # 自动播放的「到达地点」，见 AutoPlay.can()
TOP = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..')


def shell(manifest):
    s = re.sub(r'<!--.*?-->', '', manifest, flags=re.S)
    s = re.sub(r'<(\w+)\s+android:name="com\.cockpitlab\.[^"]*"(?:[^>]*/>|[^>]*>.*?</\1>)', '', s, flags=re.S)
    s = re.sub(r'\sandroid:(versionCode|versionName|priority)="[^"]*"', '', s)
    # 可选踏板读数和定位一样，旧壳可用原功能，只有系统安装并授权后才读踏板。
    s = re.sub(r'<uses-permission android:name="android\.car\.permission\.READ_CAR_PEDALS"\s*/>', '', s)
    for p in LATER:
        s = re.sub(r'<uses-permission android:name="android\.permission\.%s"\s*/>' % p, '', s)
    s = re.sub(r'\s+', ' ', s).replace(' >', '>').replace(' />', '/>').replace('> <', '><').strip()
    return hashlib.sha256(('%d\n%s' % (PROTOCOL, s)).encode()).hexdigest()[:16]


def mac(key, *parts):
    return hmac.new(key, b''.join(parts), hashlib.sha256).digest()


def mix(key, data):
    """和一串由 key 算出来的字节异或。加密、解密是同一步"""
    pad = b''.join(mac(key, b'1', struct.pack('>I', i)) for i in range(len(data) // 32 + 1))
    return bytes(a ^ b for a, b in zip(data, pad))


def seal(secret, data, salt=None):
    """加密。secret = 密钥文件或证书的全部内容。Tell.java 的 open 是同一套"""
    salt = salt or os.urandom(16)
    key = mac(salt, secret)
    body = mix(key, data)
    return salt + mac(key, b'2', body)[:16] + body


def unseal(secret, box):
    """解密。secret 不对返回 None"""
    salt, tag, body = box[:16], box[16:32], box[32:]
    key = mac(salt, secret)
    return mix(key, body) if hmac.compare_digest(tag, mac(key, b'2', body)[:16]) else None


def tell(file, ks, pem):
    """放进安装包的那一份。没有，或者不是正式密钥打不开，返回 None"""
    if not os.path.isfile(file):
        return None
    with open(file, encoding='utf-8') as a, open(ks, 'rb') as b, open(pem, encoding='latin1') as c:
        box = [x for x in a.read().split() if len(x) > 60]
        data = unseal(b.read(), base64.b64decode(box[0])) if box else None
        return data and seal(base64.b64decode(re.search('BEGIN CERTIFICATE-+(.+?)-+END', c.read(), re.S).group(1)), data)


def main():
    base, dex, manifest, out, ks, pem = sys.argv[1:7]
    sys.stdout.reconfigure(encoding='utf-8')        # GitHub 上是英文 Windows，默认的编码写不出中文
    with open(manifest, encoding='utf-8') as f:
        mark = shell(f.read())
    box = tell(os.path.join(TOP, 'shared', 'tell.txt'), ks, pem)
    code = sorted(f for f in os.listdir(dex) if f.endswith('.dex'))         # 放不下时 D8 会分成几个
    for f in code:
        with open(os.path.join(dex, f), 'rb') as d:
            data = d.read()
        bad = [x.decode() for x in FORBIDDEN if x in data]
        if bad:
            sys.exit('代码里有不许碰的东西：' + '、'.join(bad))
    # 重新写一遍 zip（而不是往里追加），避免 zipalign 报 header mismatch
    with zipfile.ZipFile(base) as a, zipfile.ZipFile(out, 'w') as b:
        for i in a.infolist():
            b.writestr(i, a.read(i.filename))
        for f in code:
            b.write(os.path.join(dex, f), f, zipfile.ZIP_DEFLATED)
        b.writestr('assets/shell', mark)
        for n in ('LICENSE', 'LICENSE-MIT'):
            b.write(os.path.join(TOP, n), 'assets/' + n, zipfile.ZIP_DEFLATED)
        if box:
            b.writestr('assets/tell', box)
    print('外壳 ' + mark + ('' if box else '，没有上报的地址：不是用正式密钥打包'))


if __name__ == '__main__':
    main()
