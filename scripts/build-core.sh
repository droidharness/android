#!/usr/bin/env bash
# 用 JDK 直接编 core，不依赖 Gradle / Android SDK。
set -euo pipefail
cd "$(dirname "$0")/.."

OUT=build/core
rm -rf "$OUT/classes"
mkdir -p "$OUT/classes"
find core/src/main/java -name '*.java' >"$OUT/sources.txt"
javac --release 17 -Xlint:all -Werror -d "$OUT/classes" @"$OUT/sources.txt"
echo "core built -> $OUT/classes"
