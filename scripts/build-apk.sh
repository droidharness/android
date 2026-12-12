#!/usr/bin/env bash
# 编 app 之前把所有前提一次性检查完，缺什么列清楚，不要编到一半才报错。
set -euo pipefail
cd "$(dirname "$0")/.."

# shellcheck source=dev-env.sh
. ./scripts/dev-env.sh

# Maven 源默认直连；要走镜像自己设 MAVEN_MIRROR（见 scripts/dev-env.sh）
echo "Maven 源：${MAVEN_MIRROR:-（直连 google() / mavenCentral()）}"

ABIS="${1:-armeabi-v7a,arm64-v8a,x86,x86_64}"
BUILD_TYPE="${BUILD_TYPE:-debug}"

fail() {
  echo "apk: $*" >&2
  exit 2
}

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
[ -n "$SDK" ] && [ -d "$SDK" ] || fail "缺 ANDROID_HOME（或 ANDROID_SDK_ROOT），需要 SDK platform 35"
[ -d "$SDK/platforms/android-35" ] || fail "SDK 里没有 platforms/android-35：sdkmanager 'platforms;android-35'"

NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
if [ -z "$NDK" ]; then
  NDK=$(ls -d "$SDK"/ndk/* 2>/dev/null | sort -V | tail -1 || true)
fi
[ -n "$NDK" ] && [ -d "$NDK" ] || fail "缺 NDK：设 ANDROID_NDK_HOME，或装到 \$ANDROID_HOME/ndk/"

# 只匹配「赋值语句」里的占位域名：About.isPlaceholder() 里本来就会出现这个串
if grep -qE 'SOURCE_URL *= *"https?://example\.invalid' \
    app/src/main/java/dev/droidharness/app/About.java 2>/dev/null; then
  echo "警告：About.SOURCE_URL 还是占位地址——发布时应在「关于」里给出真实源码地址（见 SOURCE.md）" >&2
fi

if [ -x ./gradlew ]; then
  GRADLE=./gradlew
elif command -v gradle >/dev/null 2>&1; then
  GRADLE=gradle
else
  fail "缺 Gradle：仓库没有 wrapper。装 gradle，或在有 gradle 的环境跑一次 'gradle wrapper'"
fi

echo "sdk=$SDK"
echo "ndk=$NDK"
echo "abis=$ABIS"
echo "gradle=$GRADLE"

# 签名：有 keystore.properties 就用它（debug/release 同一身份）；
# 没有的话 debug 会落到 ~/.android/debug.keystore——那是每台机器不同的，
# 换机器构建出来的包无法覆盖安装，release 则根本没有可用签名。
if [ -f keystore.properties ]; then
  echo "签名：keystore.properties（debug / release 共用同一张证书）"
else
  if [ "$BUILD_TYPE" = "release" ]; then
    fail "release 需要签名：先跑 scripts/gen-keystore.sh 生成 keystore.properties"
  fi
  echo "签名：未提供 keystore.properties，debug 用 ~/.android/debug.keystore（换机器就会签名不一致）" >&2
fi
echo

case "$BUILD_TYPE" in
  debug)
    TASK=":app:assembleDebug"
    APK="app/build/outputs/apk/debug/app-debug.apk"
    ;;
  release)
    TASK=":app:assembleRelease"
    APK="app/build/outputs/apk/release/app-release.apk"
    ;;
  *)
    fail "BUILD_TYPE 只能是 debug 或 release（现在是 $BUILD_TYPE）"
    ;;
esac

# skill 插件源码在 ../plugins/src（可多文件），用 esbuild 打成单文件后
# Gradle 再同步进 assets。缺 node / node_modules 时沿用已有 dist/，没有 dist 就明确失败。
PLUGIN_REPO="../plugins"
if [ -f "$PLUGIN_REPO/scripts/build.sh" ]; then
  if command -v node >/dev/null 2>&1 && [ -d "$PLUGIN_REPO/node_modules" ]; then
    echo "打包 skill 插件（esbuild → 单文件 main.js + 清单 + 制品）"
    ( cd "$PLUGIN_REPO" && ./scripts/build.sh ) || fail "插件打包失败（$PLUGIN_REPO/scripts/build.sh）"
  elif [ -d "$PLUGIN_REPO/dist" ]; then
    echo "提示：没有 node / node_modules，沿用已有 $PLUGIN_REPO/dist（要重新生成先 npm ci）" >&2
  else
    fail "插件未构建：cd ../plugins && npm ci && npm run build"
  fi
fi
"$GRADLE" "$TASK" -Pabis="$ABIS" --console=plain

[ -f "$APK" ] || fail "构建结束但没找到 $APK"
echo
echo "apk -> $APK ($(stat -c%s "$APK") bytes)"

# 签名校验（build-tools 里有 apksigner 就顺便验一下）
APKSIGNER="$(ls -d "$SDK"/build-tools/* 2>/dev/null | sort -V | tail -1)/apksigner"
if [ -x "$APKSIGNER" ] && { [ "$BUILD_TYPE" = "release" ] || [ -f keystore.properties ]; }; then
  "$APKSIGNER" verify --print-certs "$APK" | head -4
fi
