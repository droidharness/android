import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 签名：根目录放一份 keystore.properties 就行（scripts/gen-keystore.sh 生成）。
// debug 与 release 共用同一个身份，否则换机器/换构建类型装不上：
// "INSTALL_FAILED_UPDATE_INCOMPATIBLE: signatures do not match"。
val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties()
if (keystorePropsFile.exists()) {
    keystorePropsFile.inputStream().use { keystoreProps.load(it) }
}
val hasKeystore = keystorePropsFile.exists() &&
    !keystoreProps.getProperty("storeFile", "").isNullOrBlank()

// 官方 skill 插件是独立仓库（../plugins）。源码可以多文件（ESM 模块），
// 由 esbuild 打成单个可执行 main.js，和 SKILL.md 一起放进 dist/<skill>/。
// 这里同步的就是这些产物：一个 skill 一个目录，随包分发。
val syncOfficialPlugins = tasks.register<Sync>("syncOfficialPlugins") {
    from(rootProject.file("../plugins/dist")) {
        include("*/SKILL.md")
        include("*/main.js")
    }
    into(layout.buildDirectory.dir("generated/assets/plugins"))
}

// 许可证全文随 APK 打包：MIT 要求保留声明，Apache-2.0 要求带 NOTICE。
// 直接从仓库根文件同步，避免出现两份不一致的副本。
val syncLicenses = tasks.register<Sync>("syncLicenses") {
    from(rootProject.file("LICENSE")) { rename { "LICENSE-Apache-2.0.txt" } }
    from(rootProject.file("NOTICE"))
    from(rootProject.file("THIRD-PARTY.md"))
    into(layout.buildDirectory.dir("generated/assets/licenses"))
}

tasks.matching { it.name.matches(Regex("merge.*Assets")) }.configureEach {
    dependsOn(syncOfficialPlugins, syncLicenses)
}

// release 才会跑 lintVital，而它同样要读 mergeAssets 的产物（许可证、插件清单）。
// 不在上面的 merge.*Assets 匹配里，得显式声明依赖，否则 Gradle 8 会把
// "用了别人的输出却没声明依赖" 当成错误直接让 release 构建失败。
tasks.matching { it.name.startsWith("lint") || it.name.contains("Lint") }.configureEach {
    dependsOn(syncOfficialPlugins, syncLicenses)
}

// 版本：CI 由 scripts/version.sh 算好从环境变量传进来；本地没有时也问同一份脚本，
// 免得本地包（code 1）和 CI 的 dev 包（code 10090）互相"降级"装不上。
val gitVersion: () -> Pair<String, Int> = {
    runCatching {
        val p = ProcessBuilder("bash", "scripts/version.sh", "--export")
            .directory(rootProject.projectDir)
            .redirectErrorStream(true)
            .start()
        val text = p.inputStream.bufferedReader().readText()
        p.waitFor()
        val map = text.lineSequence()
            .mapNotNull { line -> line.split('=', limit = 2).takeIf { it.size == 2 } }
            .associate { it[0].trim() to it[1].trim() }
        (map["VERSION_NAME"] ?: "0.1.0") to (map["VERSION_CODE"]?.toIntOrNull() ?: 1)
    }.getOrDefault("0.1.0" to 1)
}

android {
    namespace = "dev.droidharness.app"
    compileSdk = 35

    sourceSets.getByName("main") {
        assets.srcDir(layout.buildDirectory.dir("generated/assets"))
    }

    // 与 scripts/toolchain.env / README 的环境要求表保持一致；改一边就要改另一边
    ndkVersion = "27.0.12077973"

    defaultConfig {
        applicationId = "dev.droidharness"
        minSdk = 26
        targetSdk = 35
        // 版本由 scripts/version.sh 按渠道算好：打了 tag 就是 stable/preview，
        // 否则是 dev（0.1.0-dev.20261212.42）。本地直接用最新构建，不写死。
        versionCode = System.getenv("VERSION_CODE")?.toIntOrNull()
            ?: (project.findProperty("versionCode") as String?)?.toIntOrNull()
            ?: gitVersion().second
        versionName = System.getenv("VERSION_NAME")?.takeIf { it.isNotBlank() }
            ?: (project.findProperty("versionName") as String?)
            ?: gitVersion().first

        // 默认四个 ABI 全打：armeabi-v7a（老 32 位 ARM）、arm64-v8a（主力）、
        // x86 / x86_64（模拟器与 x86 平板、容器里的 redroid）。
        // 只要其中几个就覆盖：ABIS=arm64-v8a,x86_64 make apk（-Pabis 传进来）
        val abis = (project.findProperty("abis") as String?
            ?: "armeabi-v7a,arm64-v8a,x86,x86_64")
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        ndk {
            abiFilters += abis
        }

        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=none")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }

    // 等价于 android:extractNativeLibs="true"：lib*.so 必须被抽取到 nativeLibraryDir
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    signingConfigs {
        if (hasKeystore) {
            create("shared") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        getByName("debug") {
            // 有 keystore.properties 时，debug 包也用同一张证书：
            // 这样同一个包既能覆盖安装旧版本，也能直接升成 release。
            if (hasKeystore) {
                signingConfig = signingConfigs.getByName("shared")
            }
        }
        getByName("release") {
            isMinifyEnabled = false
            isDebuggable = false
            if (hasKeystore) {
                signingConfig = signingConfigs.getByName("shared")
            }
        }
    }
}

dependencies {
    implementation(project(":core"))

    // ---- 界面：Jetpack Compose（版本由 BOM 统一） ----
    val composeBom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.compose.ui:ui-tooling-preview")
}
