#!/usr/bin/env bash
# 全量构建：core → test → apk。
# 任何一步不成立就列清原因并以非 0 退出——不静默跳过。
set -uo pipefail
cd "$(dirname "$0")/.."

# shellcheck source=dev-env.sh
. ./scripts/dev-env.sh

ABIS="${ABIS:-armeabi-v7a,arm64-v8a,x86,x86_64}"
LOG=build/logs
mkdir -p "$LOG"

NAMES=()
STATUS=()
DETAIL=()

stage() {
  local name="$1"
  shift
  printf '\n==> %s\n' "$name"
  "$@" 2>&1 | tee "$LOG/$name.log"
  local rc=${PIPESTATUS[0]}

  NAMES+=("$name")
  if [ "$rc" -eq 0 ]; then
    STATUS+=("OK")
    DETAIL+=("")
  else
    local reason
    reason=$(grep -E '^(apk|core|test): ' "$LOG/$name.log" | tail -1 |
             sed -E 's/^[a-z]+: //')
    [ -n "$reason" ] || reason=$(tail -1 "$LOG/$name.log")
    STATUS+=("FAIL")
    DETAIL+=("$reason")
  fi
}

stage core ./scripts/build-core.sh
stage test ./scripts/test-core.sh
stage apk ./scripts/build-apk.sh "$ABIS"

echo
echo "=================== 构建结果 ==================="
failed=0
for i in "${!NAMES[@]}"; do
  if [ "${STATUS[$i]}" = "OK" ]; then
    printf '  %-6s \033[32mOK\033[0m\n' "${NAMES[$i]}"
  else
    printf '  %-6s \033[31mFAIL\033[0m  %s\n' "${NAMES[$i]}" "${DETAIL[$i]}"
    failed=$((failed + 1))
  fi
done
echo "==============================================="
echo "日志：$LOG/"

if [ "$failed" -gt 0 ]; then
  echo
  echo "全量构建未完成（$failed 个阶段失败）。"
  echo "契约层可单独构建：make core / make test"
  echo "补齐缺失项：make doctor"
  exit 1
fi

echo "全部完成。"
