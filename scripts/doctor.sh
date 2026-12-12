#!/usr/bin/env bash
# 环境体检：只检查、只报告，不安装任何东西。--strict 时缺任何一项就非 0 退出。
#
#   make doctor
#   ./scripts/doctor.sh --strict
set -uo pipefail
cd "$(dirname "$0")/.."

# shellcheck source=dev-env.sh
. ./scripts/dev-env.sh

STRICT=0
[ "${1:-}" = "--strict" ] && STRICT=1

missing=0
pass() { printf '  %-14s \033[32m%-4s\033[0m %s\n' "$1" "OK" "$2"; }
miss() {
  printf '  %-14s \033[31m%-4s\033[0m %s\n' "$1" "MISS" "$2"
  missing=$((missing + 1))
}

echo "JDK 17+"
if command -v javac >/dev/null 2>&1; then
  ver="$(javac -version 2>&1 | awk '{print $2}')"
  if [ "${ver%%.*}" -ge 17 ] 2>/dev/null; then
    pass javac "$ver"
  else
    miss javac "$ver（需要 17+）"
  fi
else
  miss javac "PATH 里没有 javac"
fi

echo
echo "Gradle 8.9"
if [ -x ./gradlew ]; then
  pass gradlew "$(sed -n 's/^distributionUrl=.*gradle-\([0-9.]*\)-.*/\1/p' \
    gradle/wrapper/gradle-wrapper.properties | head -1)（./gradlew）"
else
  miss gradlew "缺 ./gradlew（make wrapper 可重新生成）"
fi

echo
echo "Android SDK"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$sdk" ]; then
  miss ANDROID_HOME "未设置"
elif [ ! -d "$sdk" ]; then
  miss ANDROID_HOME "$sdk 不存在"
else
  pass ANDROID_HOME "$sdk"
  [ -d "$sdk/platforms/android-35" ] \
    && pass platform-35 "$sdk/platforms/android-35" \
    || miss platform-35 "缺 $sdk/platforms/android-35（compileSdk 35）"

  ndk="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
  [ -n "$ndk" ] || ndk="$(ls -d "$sdk"/ndk/* 2>/dev/null | sort -V | tail -1 || true)"
  [ -n "$ndk" ] && [ -d "$ndk" ] \
    && pass ndk "$(basename "$ndk")" \
    || miss ndk "缺 \$ANDROID_HOME/ndk/27.0.12077973 或 ANDROID_NDK_HOME"

  [ -d "$sdk/cmake" ] && [ -n "$(ls "$sdk/cmake" 2>/dev/null)" ] \
    && pass cmake "$(ls "$sdk/cmake" | sort -V | tail -1)" \
    || miss cmake "缺 \$ANDROID_HOME/cmake/"
fi

echo
echo "QuickJS-ng v0.10.1（源码随仓库）"
if [ -f app/src/main/cpp/quickjs/quickjs.c ]; then
  pass quickjs "app/src/main/cpp/quickjs/"
else
  miss quickjs "缺 app/src/main/cpp/quickjs/（scripts/fetch-quickjs.sh 可重新拉取）"
fi

echo
if [ "$missing" -eq 0 ]; then
  echo "全部就绪：make build 可以编出 core + APK。"
  exit 0
fi
echo "缺 $missing 项。core 与 test 不依赖 Android 工具链，现在就能跑。"
[ "$STRICT" -eq 1 ] && exit 1
exit 0
