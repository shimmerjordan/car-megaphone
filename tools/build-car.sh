#!/usr/bin/env bash
# 打包车机端。在 Git Bash 里跑：
#   BT=<build-tools 目录> JAR=<android-28/android.jar> JAVA_HOME=<jdk17> tools/build-car.sh <输出.apk>
# 签名用 keys/tank400-sign.jks（不入库），密码在 keys/password.txt。换了密钥就不能覆盖安装旧版
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../car" && pwd -W)"; KEYS="${KEYS:-$ROOT/../keys}"; OUT="$1"
: "${BT:?}" "${JAR:?}" "${JAVA_HOME:?}"
export JAVA_HOME
JB="$(cygpath -u "$JAVA_HOME")/bin"
B="$(cygpath -m "$(mktemp -d)")"; trap 'rm -rf "$B"' EXIT
mkdir -p "$B/gen" "$B/obj" "$B/dex" "$B/stubs" "$B/cockpit"
"$BT/aapt2.exe" compile --dir "$ROOT/res" -o "$B/res.zip"
# 座舱的网页、字体、车型配置，放在 assets/cockpit/ 里
python "$ROOT/../cockpit/tools/build.py" assets "$B/cockpit"
# assets/voices/ 里带着全部音色（见 tools/voices.py），App 第一次打开自动取出（Voices.unpack）
"$BT/aapt2.exe" link -o "$B/base.apk" -I "$JAR" --manifest "$ROOT/AndroidManifest.xml" \
    -R "$B/res.zip" --java "$B/gen" --auto-add-overlay -A "$ROOT/assets" -A "$B/cockpit"
COCKPIT="$ROOT/../cockpit"
find "$ROOT/src" "$ROOT/../shared/src" "$COCKPIT/core/src" "$COCKPIT/droid/src" "$COCKPIT/car/src" "$B/gen" -name '*.java' | sed 's/\\/\//g' > "$B/sources.txt"
# -encoding 必须显式给：Windows 默认 GBK 会把源码里的中文编坏。android.jar 里缺 lambda 要用的一个类，编译时拿 stubs 里的空壳顶上
"$JB/javac" -encoding UTF-8 -source 8 -target 8 -nowarn -Xlint:-options -bootclasspath "$JAR" -d "$B/stubs" $(find "$ROOT/../tools/stubs" -name '*.java')
"$JB/javac" -encoding UTF-8 -source 8 -target 8 -nowarn -Xlint:-options -bootclasspath "$JAR" -classpath "$B/stubs" -d "$B/obj" @"$B/sources.txt"
# 先装进一个 jar：几百个类的路径写成一行，会超过 Windows 命令行 32767 个字符的上限
"$JB/jar" cf "$B/classes.jar" -C "$B/obj" .
"$JB/java" -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --min-api 26 --lib "$JAR" --output "$B/dex" "$B/classes.jar"
"$JB/keytool" -list -rfc -keystore "$KEYS/tank400-sign.jks" -storepass:file "$KEYS/password.txt" > "$B/cert.pem" 2> /dev/null
python -I "$ROOT/../tools/pack.py" "$B/base.apk" "$B/dex" "$ROOT/AndroidManifest.xml" "$B/unsigned.apk" "$KEYS/tank400-sign.jks" "$B/cert.pem"
"$BT/zipalign.exe" -f -p 4 "$B/unsigned.apk" "$B/aligned.apk"
"$JB/java" -jar "$BT/lib/apksigner.jar" sign --ks "$KEYS/tank400-sign.jks" --ks-pass "file:$KEYS/password.txt" \
    --min-sdk-version 21 --out "$OUT" "$B/aligned.apk"
"$JB/java" -jar "$BT/lib/apksigner.jar" verify --print-certs "$OUT" | head -2
rm -f "$OUT.idsig"
ls -l "$OUT"
