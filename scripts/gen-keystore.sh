#!/usr/bin/env bash
# 生成一张自己的签名证书，并写出 keystore.properties。
#
#   scripts/gen-keystore.sh                 # 生成到 keystore/droidharness.jks
#   scripts/gen-keystore.sh --force         # 已存在时覆盖（会换掉身份！已装的包将无法覆盖升级）
#
# 密码随机生成并写进 keystore.properties（chmod 600）。这两个东西是"发布身份"：
#   - 不要提交到仓库，不要发到聊天里；
#   - 丢了就再也无法用同一身份发布更新（只能换 applicationId 或让用户卸载重装）。
set -euo pipefail
cd "$(dirname "$0")/.."

FORCE=0
[ "${1:-}" = "--force" ] && FORCE=1

OUT_DIR="keystore"
JKS="$OUT_DIR/droidharness.jks"
PROPS="keystore.properties"

command -v keytool >/dev/null || {
  echo "缺 keytool：JDK 17 的 bin 目录需要在 PATH 里" >&2
  exit 2
}

if [ -e "$JKS" ] && [ "$FORCE" -ne 1 ]; then
  echo "$JKS 已存在，不动它。要重新生成加 --force（会更换签名身份）" >&2
  exit 1
fi

mkdir -p "$OUT_DIR"

STORE_PASS="$(head -c 32 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c 24)"
KEY_PASS="$STORE_PASS"
ALIAS="droidharness"

keytool -genkeypair \
  -keystore "$JKS" \
  -storetype PKCS12 \
  -alias "$ALIAS" \
  -keyalg RSA \
  -keysize 4096 \
  -validity 10000 \
  -storepass "$STORE_PASS" \
  -keypass "$KEY_PASS" \
  -dname "CN=Droid Harness, OU=Local, O=Droid Harness, C=CN"

cat > "$PROPS" <<EOF
# 由 scripts/gen-keystore.sh 生成。这是发布身份，别提交、别外传。
storeFile=$JKS
storePassword=$STORE_PASS
keyAlias=$ALIAS
keyPassword=$KEY_PASS
EOF
chmod 600 "$PROPS"

echo
echo "生成完成："
echo "  $JKS        （证书库）"
echo "  $PROPS  （路径/别名/密码）"
echo
echo "之后 make apk / make release 都会用这张证书，debug 与 release 同一个身份。"
echo "校验："
echo "  \$(ls -d \"\$ANDROID_HOME\"/build-tools/* | tail -1)/apksigner verify --print-certs \\"
echo "      app/build/outputs/apk/release/app-release.apk"
