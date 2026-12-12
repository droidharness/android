# DroidHarness

Android 客户端 + 纯 JVM 契约层。在线模型在对话里调用工具，工具在本地执行（含 QuickJS
跑 JS），结果回填给模型。

## 概述

这是一个跑在手机上的 AI 助手**执行底座**，目标是三件事，按依赖顺序：

1. **本地执行**——请求编排与工具执行都在设备内完成，会话、产物、授权只存本机；
2. **开放生态**——能力由插件扩展，第三方凭公开协议即可自建源、自签名、自分发；
3. **对话即开发**——模型不只调用工具，还能在对话里生成、试跑、签发并装回插件。

设计上采用单进程、事件驱动的架构：插件脚本由嵌入式引擎（QuickJS）在同一进程内承载，
不依赖外部运行时；没有后台常驻服务与周期性轮询，只在用户交互时工作。能力以声明表达，
安装前可见，随时可撤销。定位与验收条件见 **[docs/vision.md](docs/vision.md)**。

平台设计见 [docs/](docs/)，插件开发见
[plugin-template](https://github.com/droidharness/plugin-template)，官方插件见
[plugins](https://github.com/droidharness/plugins)。

## 环境要求

| 需要 | 版本 | 检测 |
|---|---|---|
| JDK | 17+ | `java -version` |
| Gradle | 8.9 | `./gradlew --version` |
| Android SDK | `platforms;android-35` | `ls $ANDROID_HOME/platforms/android-35` |
| NDK | 27.0.12077973 | `ls $ANDROID_HOME/ndk` |
| CMake | 3.22.1 | `ls $ANDROID_HOME/cmake` |
| QuickJS-ng | v0.10.1（源码随仓库） | `ls app/src/main/cpp/quickjs` |

一次全查：`make doctor`。它只报告缺什么，不安装任何东西。

`ANDROID_HOME` 指向 SDK 根目录；NDK 也可用 `ANDROID_NDK_HOME` 单独指定。版本以
`scripts/toolchain.env` 与 `app/build.gradle.kts` 为准。

## 构建

```sh
make build      # core → test → apk
make core       # 只编契约层（纯 JDK，不需要 Android 工具链）
make test       # core 的自包含测试
make apk        # 只编 APK
```

产物：`app/build/outputs/apk/debug/app-debug.apk`。默认四个 ABI 全打
（`armeabi-v7a` / `arm64-v8a` / `x86` / `x86_64`，一份通用包，装哪台都能跑）；
只要其中几个就显式指定：

```sh
ABIS=arm64-v8a,x86_64 make apk
```

## 使用

装 APK → 「设置 → 模型」填 base URL、API Key、model（OpenAI 兼容即可）→ 回「对话」提问。
工具调用与思考过程在消息流里折成次要样式。

## 项目结构

```
core/                纯 JVM 契约层：engine / bridge / gateway / tool / agent / manifest
app/src/main/java/   界面（Compose）+ 会话落盘、插件安装、网络等 Java 实现
app/src/main/cpp/    platform_jni.c、js_jni.c、vendored quickjs/
scripts/             工具链与构建脚本（bash + curl / unzip / awk / java）
```

## 发布

三个渠道，都是 `make release` 出来的同一张证书签的包：

| 渠道 | 怎么触发 | 版本 | 发到哪 |
|---|---|---|---|
| 正式版 | 打 tag `v1.2.3` | `1.2.3` / code `1020300` | Release，成为 latest |
| 预览版 | 打 tag `v1.2.3-beta.1` | `1.2.3-beta.1` / code `1020350` | Release，标 pre-release |
| dev | 每天 UTC 18:00，或手动跑 `nightly` | `1.2.3-dev.20261212.42` / code `1020390` | `nightly` 这个 pre-release，资产名固定，每晚覆盖 |

版本号与 versionCode 由 `scripts/version.sh` 按渠道算出，不用手填；本地直接 `make apk`
时用默认的 `0.1.0` / `1`。

CI 上发布需要四个 secret：

```sh
make keystore                                    # 生成 keystore/droidharness.jks
base64 -w0 keystore/droidharness.jks > /tmp/ks.b64

gh secret set ANDROID_KEYSTORE_BASE64 -R droidharness/android < /tmp/ks.b64
gh secret set ANDROID_KEYSTORE_PASSWORD -R droidharness/android \
  --body "$(grep '^storePassword=' keystore.properties | cut -d= -f2-)"
gh secret set ANDROID_KEY_ALIAS -R droidharness/android \
  --body "$(grep '^keyAlias=' keystore.properties | cut -d= -f2-)"
gh secret set ANDROID_KEY_PASSWORD -R droidharness/android \
  --body "$(grep '^keyPassword=' keystore.properties | cut -d= -f2-)"
```

没有这些 secret 时 `build` 照常跑，`release` / `nightly` 会直接失败并说明缺哪个。
私钥与密码丢了就再也发不出能覆盖升级的包（只能换 applicationId），自己离线备份。

## 签名

debug 包默认用本机 `~/.android/debug.keystore`，换台机器构建就装不上。要一张固定身份：

```sh
make keystore   # 生成 keystore/ + keystore.properties（含明文密码，不提交）
make apk        # debug 也改用这张证书
make release    # app/build/outputs/apk/release/app-release.apk
```

校验：`apksigner verify --print-certs <apk>`。

## 许可证

Apache-2.0，见 `LICENSE` 与 `NOTICE`。相邻仓库的分工见 `LICENSES.md`，第三方组件见
`THIRD-PARTY.md`。发布前把 `app/.../About.java` 的 `SOURCE_URL` 换成真实仓库地址。
