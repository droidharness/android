#!/usr/bin/env bash
# 编并跑 core 的自包含测试（不需要 JUnit）。
set -euo pipefail
cd "$(dirname "$0")/.."

./scripts/build-core.sh

OUT=build/core
rm -rf "$OUT/test-classes"
mkdir -p "$OUT/test-classes"
find core/src/test/java -name '*.java' >"$OUT/test-sources.txt"
javac --release 17 -Xlint:all -Werror -cp "$OUT/classes" -d "$OUT/test-classes" @"$OUT/test-sources.txt"

java -cp "$OUT/classes:$OUT/test-classes" dev.droidharness.core.CoreTestRunner
