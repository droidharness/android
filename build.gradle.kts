plugins {
    id("com.android.application") version "8.7.0" apply false
    // 界面用 Jetpack Compose：需要 Kotlin 与 Compose 编译器插件
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" apply false
}
