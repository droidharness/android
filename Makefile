SHELL := /bin/bash
.DEFAULT_GOAL := help

ABIS ?= armeabi-v7a,arm64-v8a,x86,x86_64

.PHONY: help doctor wrapper build core test apk release keystore clean schemas

help:
	@echo "Droid Harness"
	@echo
	@echo "  make doctor      体检：JDK / Gradle / SDK / NDK / cmake / quickjs"
	@echo "  make build       全量构建：core -> test -> apk（缺前提就失败并说明原因）"
	@echo "  make core        只编契约层（纯 JDK，不需要 Android 工具链）"
	@echo "  make test        编并跑 core 的自包含测试"
	@echo "  make apk         只编 APK（需要 SDK + NDK + Gradle）"
	@echo "  make release     编 release 包（需要先 make keystore）"
	@echo "  make keystore    生成签名证书 keystore.properties（自己保管，别提交）"
	@echo "  make wrapper     重新生成 gradlew（wrapper 已内置，换 Gradle 版本时才需要）"
	@echo "  make schemas     校验 docs/schemas 下的 json"
	@echo "  make clean       清掉构建产物"
	@echo
	@echo "  ABIS=arm64-v8a,x86_64 make apk     只要其中几个 ABI（默认四个全打：$(ABIS)）"

doctor:
	@. ./scripts/dev-env.sh && ./scripts/doctor.sh

wrapper:
	@. ./scripts/dev-env.sh && gradle wrapper --gradle-version 8.9 --distribution-type bin

build:
	@ABIS="$(ABIS)" ./scripts/build-all.sh

core:
	@./scripts/build-core.sh

test:
	@./scripts/test-core.sh

apk:
	@./scripts/build-apk.sh "$(ABIS)"

release:
	@BUILD_TYPE=release ./scripts/build-apk.sh "$(ABIS)"

keystore:
	@./scripts/gen-keystore.sh

schemas:
	@./scripts/check-schemas.sh

clean:
	@rm -rf build app/build core/build app/.cxx app/.externalNativeBuild .gradle
	@echo "cleaned"
