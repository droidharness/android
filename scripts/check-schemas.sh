#!/usr/bin/env bash
# 校验 docs/schemas 下的 JSON：能解析、顶层形状合理。
# 只用 JDK（javac/java），不依赖 python / node / jq。
set -euo pipefail
cd "$(dirname "$0")/.."

SCHEMA_DIR=docs/schemas
if [ ! -d "$SCHEMA_DIR" ]; then
  echo "找不到 $SCHEMA_DIR（schema 应该随仓库一起提交）。" >&2
  exit 2
fi

./scripts/build-core.sh

OUT=build/core
mkdir -p "$OUT/schema-check"
javac --release 17 -Xlint:all -Werror -cp "$OUT/classes" -d "$OUT/schema-check" \
  core/src/test/java/dev/droidharness/core/json/SchemaCheck.java

java -cp "$OUT/classes:$OUT/schema-check" dev.droidharness.core.json.SchemaCheck \
  docs/schemas/errors.json \
  docs/schemas/manifest.schema.json \
  docs/schemas/source.schema.json
