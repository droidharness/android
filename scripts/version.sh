#!/usr/bin/env bash
# 由 tag / 渠道算出发布版本。三个渠道：
#
#   stable   正式版    tag 形如 v1.2.3
#   preview  预览版    tag 形如 v1.2.3-beta.1（带 - 的一律算预览）
#   dev      夜间版    不看 tag，用最近的 tag 当基数，每天重建
#
#   scripts/version.sh                    # 打印 channel / versionName / versionCode
#   scripts/version.sh --export           # 输出 export 语句，给 CI 里 eval 用
#   CHANNEL=dev scripts/version.sh        # 手动指定渠道
#   REF=v1.2.3-rc.1 scripts/version.sh    # CI 里用 GITHUB_REF_NAME，本地可模拟
#
# versionCode = major*1000000 + minor*10000 + patch*100 + 渠道位
#   渠道位：stable 0 / preview 50 / dev 90
# 这样同一版本内 dev > preview > stable，而更高的 patch 永远压过任何渠道。
set -euo pipefail
cd "$(dirname "$0")/.."

ref="${REF:-${GITHUB_REF_NAME:-}}"
if [ -z "$ref" ]; then
  ref="$(git describe --tags --exact-match 2>/dev/null || true)"
fi

channel="${CHANNEL:-}"
if [ -z "$channel" ]; then
  case "$ref" in
    v[0-9]*-*) channel=preview ;;   # v1.2.3-beta.1
    v[0-9]*)   channel=stable ;;    # v1.2.3
    *)         channel=dev ;;       # 没有 tag：夜间构建
  esac
fi

# 基数版本：tag 去掉 v；dev 用最近的 tag，没有就从 0.1.0 起
case "$channel" in
  dev)
    latest="$(git describe --tags --abbrev=0 2>/dev/null || true)"
    base="${latest#v}"
    [ -n "$base" ] || base="0.1.0"
    base="${base%%-*}"                       # 1.2.3-beta.1 → 1.2.3
    stamp="${SOURCE_DATE_EPOCH:-}"
    if [ -n "$stamp" ]; then
      day="$(date -u -d "@$stamp" +%Y%m%d)"
    else
      day="$(date -u +%Y%m%d)"
    fi
    build="${GITHUB_RUN_NUMBER:-$(git rev-parse --short HEAD 2>/dev/null || echo 0)}"
    name="${base}-dev.${day}.${build}"
    ;;
  preview|stable)
    name="${ref#v}"
    [ -n "$name" ] || {
      echo "渠道 $channel 需要 tag（如 v1.2.3）" >&2
      exit 1
    }
    base="${name%%-*}"
    ;;
  *)
    echo "CHANNEL 只能是 stable / preview / dev（现在是 $channel）" >&2
    exit 2
    ;;
esac

# 只取 major.minor.patch
major="${base%%.*}"
rest="${base#*.}"
minor="${rest%%.*}"
rest="${rest#*.}"
patch="${rest%%[!0-9]*}"
patch="${patch:-0}"

case "$channel" in
  stable) offset=0 ;;
  preview) offset=50 ;;
  *) offset=90 ;;
esac
code=$(( 10#${major:-0} * 1000000 + 10#${minor:-0} * 10000 + 10#${patch:-0} * 100 + offset ))

if [ "${1:-}" = "--export" ]; then
  # 不带 export：GITHUB_ENV 要 NAME=value，eval 也能直接用
  printf 'CHANNEL=%s\nVERSION_NAME=%s\nVERSION_CODE=%s\n' \
    "$channel" "$name" "$code"
else
  printf 'channel     %s\n' "$channel"
  printf 'versionName %s\n' "$name"
  printf 'versionCode %s\n' "$code"
fi
