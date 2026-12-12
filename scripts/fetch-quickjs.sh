#!/usr/bin/env bash
# 拉 quickjs-ng 源码到 app/src/main/cpp/quickjs/（随 APK 编译，不下载运行时）。
set -euo pipefail
cd "$(dirname "$0")/.."

VER="${QJS_VERSION:-v0.10.1}"
DEST=app/src/main/cpp/quickjs
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT

# 默认直连 GitHub；网络不通时用 QJS_GITHUB_PROXY 指一个代理前缀（原样拼在 URL 前面）：
#   QJS_GITHUB_PROXY=https://<代理>/ scripts/fetch-quickjs.sh
PROXY="${QJS_GITHUB_PROXY:-}"
URL="${PROXY}https://github.com/quickjs-ng/quickjs/archive/refs/tags/${VER}.tar.gz"
echo "取 ${VER}：$URL"
curl -fL --retry 3 -o "$TMP/qjs.tgz" "$URL"
tar xzf "$TMP/qjs.tgz" -C "$TMP" --strip-components=1

mkdir -p "$DEST"
cp "$TMP"/*.h "$DEST"/
cp "$TMP"/quickjs.c "$TMP"/libregexp.c "$TMP"/libunicode.c "$TMP"/cutils.c "$TMP"/xsum.c "$DEST"/
echo "已放入 $DEST："
ls "$DEST" | tr '\n' ' '
echo
echo "版本：$VER（记到 LICENSES.md 的第三方表里）"
