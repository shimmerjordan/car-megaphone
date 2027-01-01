#!/usr/bin/env bash
# 给模拟器里试更新用的几个安装包，全用现做的临时密钥签，只能装进空的模拟器，不会发给用户。
# 要试的是「装着这一版的人，以后还换不换得了新版」：更新的代码要是坏了，发出去就再也叫不回来。
#   old-*    这一版的代码，版本号写成 1.0.0，当作用户手上装着的
#   new-*    这一版，当作 GitHub 上来的新版。外壳一样，软件自己换
#   moved-*  和 new 一样，只是外壳的编号不同，当作动过清单的新版，要走系统安装器
# 用法: BT= JAR= JAR34= JAVA_HOME= tools/make-ladder.sh <放着这一版两个安装包的目录> <输出目录>
set -euo pipefail
: "${BT:?}" "${JAR:?}" "${JAR34:?}" "${JAVA_HOME:?}"
TOP="$(cd "$(dirname "$0")/.." && pwd)"; mkdir -p "$2"; DIST="$(cd "$1" && pwd -W)" OUT="$(cd "$2" && pwd -W)"
W="$(cygpath -m "$(mktemp -d)")"; trap 'rm -rf "$W"' EXIT
export KEYS="$W/keys"
SIGN_KEYSTORE_BASE64='' SIGN_PASSWORD='' bash "$TOP/tools/ci-key.sh" > /dev/null 2>&1

# 换一份源码的版本号重新打包。编号一改，界面、代码、清单三处都要跟着
mkdir -p "$W/src/tools" "$W/src/cockpit"; cp -r "$TOP"/{car,phone,shared} "$W/src/"; cp -r "$TOP"/cockpit/{assets,car,cars,core,droid,tools,web} "$W/src/cockpit/"
cp -r "$TOP"/tools/stubs "$TOP"/tools/*.{sh,py} "$W/src/tools/"; cp "$TOP"/LICENSE* "$W/src/"
sed -i -E 's/versionCode="[0-9]+"/versionCode="10000"/; s/versionName="[^"]+"/versionName="1.0.0"/' "$W"/src/{car,phone}/AndroidManifest.xml
sed -i -E 's/NAME = "[^"]+"/NAME = "1.0.0"/; s/CODE = [0-9]+/CODE = 10000/' "$W/src/shared/src/com/car/talk/link/AppVersion.java"
bash "$W/src/tools/build-phone.sh" "$OUT/old-phone.apk" > "$W/log" 2>&1 || { cat "$W/log"; exit 1; }
bash "$W/src/tools/build-car.sh" "$OUT/old-car.apk" > "$W/log" 2>&1 || { cat "$W/log"; exit 1; }

sign() {   # 没签名的包 输出
  "$BT/zipalign.exe" -f -p 4 "$1" "$W/aligned.apk"
  "$(cygpath -u "$JAVA_HOME")/bin/java" -jar "$BT/lib/apksigner.jar" sign --ks "$KEYS/tank400-sign.jks" --ks-pass "file:$KEYS/password.txt" --min-sdk-version 26 --out "$2" "$W/aligned.apk"
  rm -f "$2.idsig"
}
for who in car phone; do
  python -I - "$(ls "$DIST"/car-megaphone-$who-*.apk)" "$W/new.apk" "$W/moved.apk" <<'PY'
import copy, sys, zipfile
src, new, moved = sys.argv[1:]
with zipfile.ZipFile(src) as a, zipfile.ZipFile(new, 'w') as b, zipfile.ZipFile(moved, 'w') as c:
    for i in a.infolist():
        if i.filename.startswith('META-INF/'): continue        # 原来的签名
        d = a.read(i.filename)
        b.writestr(copy.copy(i), d)         # 写进去时会改这份记录，两个包不能共用
        c.writestr(copy.copy(i), b'0123456789abcdef' if i.filename == 'assets/shell' else d)
PY
  sign "$W/new.apk" "$OUT/new-$who.apk"
  sign "$W/moved.apk" "$OUT/moved-$who.apk"
done
ls -l "$OUT"
