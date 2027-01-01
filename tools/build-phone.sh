#!/usr/bin/env bash
# 打包手机端。在 Git Bash 里跑：
#   BT=<build-tools 目录> JAR34=<android-34/android.jar> JAVA_HOME=<jdk17> tools/build-phone.sh [输出.apk]
# 总会放一份进 car/assets/phone/，车机端打包时带上它，手机扫车机上的码就能装；写了输出就再复制一份过去。
# 签名和车机端用同一把密钥
set -euo pipefail
TOP="$(cd "$(dirname "$0")/.." && pwd -W)"; ROOT="$TOP/phone"; KEYS="${KEYS:-$TOP/keys}"; OUT="$TOP/car/assets/phone/CarTalkPhone.apk"
: "${BT:?}" "${JAR34:?}" "${JAVA_HOME:?}"
export JAVA_HOME
JB="$(cygpath -u "$JAVA_HOME")/bin"
B="$(cygpath -m "$(mktemp -d)")"; trap 'rm -rf "$B"' EXIT
mkdir -p "$B/gen" "$B/obj" "$B/dex" "$B/assets" "$(dirname "$OUT")"
# 字体和车机端共用一份
cp -r "$ROOT/assets/." "$B/assets/"; mkdir -p "$B/assets/ui/fonts"; cp "$TOP"/car/assets/ui/fonts/*.woff2 "$B/assets/ui/fonts/"
"$BT/aapt2.exe" compile --dir "$ROOT/res" -o "$B/res.zip"
"$BT/aapt2.exe" link -o "$B/base.apk" -I "$JAR34" --manifest "$ROOT/AndroidManifest.xml" \
    -R "$B/res.zip" --java "$B/gen" --auto-add-overlay -A "$B/assets"
find "$ROOT/src" "$TOP/shared/src" "$B/gen" -name '*.java' | sed 's/\\/\//g' > "$B/sources.txt"
"$JB/javac" -encoding UTF-8 -source 8 -target 8 -nowarn -Xlint:-options -bootclasspath "$JAR34" -d "$B/obj" @"$B/sources.txt"
# 先装进一个 jar：几百个类的路径写成一行，会超过 Windows 命令行 32767 个字符的上限
"$JB/jar" cf "$B/classes.jar" -C "$B/obj" .
"$JB/java" -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --release --min-api 26 --lib "$JAR34" --output "$B/dex" "$B/classes.jar"
"$JB/keytool" -list -rfc -keystore "$KEYS/tank400-sign.jks" -storepass:file "$KEYS/password.txt" > "$B/cert.pem" 2> /dev/null
python -I "$ROOT/../tools/pack.py" "$B/base.apk" "$B/dex" "$ROOT/AndroidManifest.xml" "$B/unsigned.apk" "$KEYS/tank400-sign.jks" "$B/cert.pem"
"$BT/zipalign.exe" -f -p 4 "$B/unsigned.apk" "$B/aligned.apk"
"$JB/java" -jar "$BT/lib/apksigner.jar" sign --ks "$KEYS/tank400-sign.jks" --ks-pass "file:$KEYS/password.txt" \
    --min-sdk-version 26 --out "$OUT" "$B/aligned.apk"
"$JB/java" -jar "$BT/lib/apksigner.jar" verify --print-certs "$OUT" | head -2
rm -f "$OUT.idsig"
[ $# = 0 ] || cp "$OUT" "$1"
ls -l "${1:-$OUT}"
