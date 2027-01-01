#!/usr/bin/env bash
# GitHub Actions 里准备签名密钥，放进 KEYS 指的空目录。
# 给了 SIGN_KEYSTORE_BASE64 和 SIGN_PASSWORD（来自仓库的 Secrets）就用它们；没给就现做一把临时的：
# 能装，但不能覆盖用正式密钥签的版本。build.yml 只在 main 和 beta 上、这一版还没发布过的时候给。
# 最后打印包名后缀：正式的为空，临时的是 -testkey
set -euo pipefail
: "${KEYS:?}" "${JAVA_HOME:?}"
mkdir -p "$KEYS"
[ -z "$(ls -A "$KEYS")" ] || { echo "$KEYS 不是空的，不敢动" >&2; exit 1; }
KT="$(cygpath -u "$JAVA_HOME")/bin/keytool" JKS="$(cygpath -m "$KEYS/tank400-sign.jks")" PW="$(cygpath -m "$KEYS/password.txt")"
if [ -n "${SIGN_KEYSTORE_BASE64:-}" ] && [ -n "${SIGN_PASSWORD:-}" ]; then
  printf %s "$SIGN_PASSWORD" | tr -d '\r\n' > "$KEYS/password.txt"
  printf %s "$SIGN_KEYSTORE_BASE64" | tr -d '\r\n ' | base64 -d > "$KEYS/tank400-sign.jks" &&
    "$KT" -list -keystore "$JKS" -storepass:file "$PW" > /dev/null 2>&1 ||
    { echo "::error::Secrets 里的签名密钥打不开。看看 SIGN_KEYSTORE_BASE64 和 SIGN_PASSWORD 是不是贴全了、有没有贴反" >&2; exit 1; }
else
  echo "::notice::这次用临时密钥签名：能安装，但不能覆盖已经装着的正式版" >&2
  openssl rand -hex 16 | tr -d '\r\n' > "$KEYS/password.txt"
  "$KT" -genkeypair -keystore "$JKS" -storetype PKCS12 \
    -storepass:file "$PW" -alias test -keyalg RSA -keysize 2048 -validity 3650 -dname "CN=CarTalk test build" >&2
  echo "-testkey"
fi
