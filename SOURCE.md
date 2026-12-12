# 对应源码

Apache-2.0 不要求你随二进制提供源码，但**我们承诺提供**——没有源码的“开源”只是话术。

分发 APK 时，对应源码就是本仓库：

- `core/`、`app/`、`app/src/main/cpp/`（含 `quickjs/`）、`scripts/`、`build.gradle.kts`
- 构建参数：`make build`，JDK 17 / Gradle 8.9 / NDK（见 `app/build.gradle.kts` 的 `ndkVersion`）
- 第三方版本：QuickJS-ng 见 `scripts/fetch-quickjs.sh` 的 `QJS_VERSION`

## 应用内必须给出入口

`app/src/main/java/dev/droidharness/app/About.java`：

```java
public static final String SOURCE_URL = "https://example.invalid/droidharness";
```

**发布前必须换成真实仓库地址**；`scripts/build-apk.sh` 检测到占位地址会告警。
「设置 → 关于」会直接把许可证与源码地址显示出来。

## 分发方式

推荐同时提供：

1. 带 tag 的源码归档（`.../archive/refs/tags/v<version>.tar.gz`）
2. 应用内可点的源码链接

只给“最新 master”不够：用户拿到的必须是能编出这个 APK 的那份代码。
