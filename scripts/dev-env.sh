#!/usr/bin/env bash
# 可 source：把 JDK / Android SDK 拼成构建需要的环境变量。
#
# 只做「找到已有的环境」，不安装任何东西，也不调用任何版本管理工具——
# 装什么版本、怎么装是每台机器自己的事，仓库只声明依赖（见 README 的环境要求表），
# 由 scripts/doctor.sh 检查是否满足。
set -o pipefail

# ---- 1. JDK ----------------------------------------------------------------
# 有 JAVA_HOME 就把它的 bin 提到 PATH 前面；没有就交给 PATH 里现成的 java。
if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
  case ":$PATH:" in
    *":$JAVA_HOME/bin:"*) ;;
    *) PATH="$JAVA_HOME/bin:$PATH" ;;
  esac
fi

# ---- 2. Maven 源（可选）----------------------------------------------------
# 默认直连 google() / mavenCentral()，不对任何网络环境做假设。
# 直连慢或不通时，自己给一个逗号分隔的镜像前缀（settings.gradle.kts 会读）：
#   MAVEN_MIRROR=https://<镜像>/google,https://<镜像>/central make apk
if [ "${MAVEN_MIRROR:-}" = "off" ]; then
  unset MAVEN_MIRROR
fi

# ---- 3. Android SDK / NDK --------------------------------------------------
export ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
export ANDROID_SDK_ROOT="$ANDROID_HOME"

if [ -z "${ANDROID_NDK_HOME:-}" ] && [ -d "$ANDROID_HOME/ndk" ]; then
  _ndk=$(ls -d "$ANDROID_HOME"/ndk/* 2>/dev/null | sort -V | tail -1 || true)
  [ -n "$_ndk" ] && export ANDROID_NDK_HOME="$_ndk"
fi

case ":$PATH:" in
  *":$ANDROID_HOME/platform-tools:"*) ;;
  *) PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH" ;;
esac
export PATH
