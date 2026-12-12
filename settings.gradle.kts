pluginManagement {
    // pluginManagement 是隔离块：看不到 settings 脚本里声明的函数/变量，必须在这里自己解
    val mirrors = System.getenv("MAVEN_MIRROR")
        ?.split(",")
        ?.map { it.trim() }
        ?.filter { it.isNotEmpty() }
        .orEmpty()

    repositories {
        mirrors.forEach { maven { url = uri(it) } }
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    val mirrors = System.getenv("MAVEN_MIRROR")
        ?.split(",")
        ?.map { it.trim() }
        ?.filter { it.isNotEmpty() }
        .orEmpty()

    repositories {
        mirrors.forEach { maven { url = uri(it) } }
        google()
        mavenCentral()
    }
}

rootProject.name = "droidharness"
include(":core", ":app")

/**
 * 镜像用法：dl.google.com 在部分网络下不可达（AGP、androidx 都从那儿来），
 * 这时用 MAVEN_MIRROR 指定逗号分隔的仓库前缀即可，不设则与默认行为一致：
 *
 *   MAVEN_MIRROR=https://maven.aliyun.com/repository/google,https://maven.aliyun.com/repository/central make apk
 *
 * scripts/build-apk.sh 会先探测 dl.google.com，不可达时自动带上默认镜像。
 * 逻辑没有抽成函数：pluginManagement 是隔离块，拿不到脚本级声明。
 */
