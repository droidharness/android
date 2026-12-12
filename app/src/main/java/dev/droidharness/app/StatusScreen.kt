package dev.droidharness.app

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dev.droidharness.core.engine.EngineDescriptor
import dev.droidharness.core.engine.EngineRequirement
import dev.droidharness.core.error.PlatformException

/**
 * 运行时状态：引擎 / 工具 / 权限 / 关于。
 *
 * <p>这是「点进来看看怎么回事」的页面，所以它是独立页面、有返回、分卡片，
 * 而不是丢一坨等宽文本出来。
 */
@Composable
fun StatusScreen(activity: Activity, onBack: () -> Unit) {
    val t = LocalDh.current
    var reload by remember { mutableStateOf(0) }
    var showLicenses by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .background(t.colors.bg)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        Surface(color = t.colors.surface) {
            Column {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = t.s2, vertical = t.s1),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DhTextAction("‹ 返回", onBack)
                    Text(
                        text = "运行时状态",
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = t.s1),
                        color = t.colors.onBg,
                        fontSize = t.type.title,
                        fontWeight = FontWeight.Bold,
                    )
                }
                DhDivider()
            }
        }

        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = t.s4, vertical = t.s3),
        ) {
            Engines(reload)
            Tools(reload)
            PermissionsCard(
                activity = activity,
                onGranted = { reload++ },
            )
            AboutCard(onShowLicenses = { showLicenses = true })
        }
    }

    LicenseDialogHost(activity, showLicenses) { showLicenses = false }
}

@Composable
private fun Line(text: String, muted: Boolean = false) {
    val t = LocalDh.current
    Text(
        text = text,
        modifier = Modifier.padding(vertical = t.s1),
        color = if (muted) t.colors.onBgMuted else t.colors.onBg,
        fontSize = t.type.section,
    )
}

@Composable
private fun Engines(reload: Int) {
    val t = LocalDh.current
    val ctx = LocalContextHolder.current
    val engines = remember(reload) { Platform.engines(ctx) }
    val rows = remember(reload) {
        engines.descriptors().map { d: EngineDescriptor ->
            val ok = runCatching {
                engines.resolve(EngineRequirement(d.id(), null, 1)).probe() != null
            }.getOrElse { false }
            Triple(d.id(), d.version(), ok)
        }
    }

    SectionHeader("引擎")
    DhCard {
        if (rows.isEmpty()) {
            Line("没有可用引擎", muted = true)
        } else {
            rows.forEach { (id, version, ok) ->
                Line((if (ok) "● " else "○ ") + "$id  $version   " + if (ok) "可用" else "不可用",
                    muted = !ok)
            }
        }
        Spacer(Modifier.height(t.s2))
        Line(
            "QuickJS 以 in-process 引擎接入（libjsrt.so，内存 32 MB / 5 秒上限）。" +
                " node / wasm 缺失是如实反映：APK 里没有它们的 .so。",
            muted = true,
        )
    }
}

@Composable
private fun Tools(reload: Int) {
    val t = LocalDh.current
    val ctx = LocalContextHolder.current
    val tools = remember(reload) { Platform.tools().list() }
    val plugins = remember(reload) { Plugins.installed(ctx) }
    val specs = remember(reload) { Plugins.toolSpecs(plugins) }

    SectionHeader("工具")
    DhCard {
        if (tools.isEmpty()) {
            Line("无原生工具", muted = true)
        } else {
            tools.forEach { Line("${it.id()}  ${it.version()}") }
        }
        Line("模型可调用：device_info / fs_list / run_javascript", muted = true)
        if (plugins.isEmpty()) {
            Line("插件：无", muted = true)
        } else {
            Line("插件 ${plugins.size} 个")
            specs.forEach { Line("  · ${it.name()}", muted = true) }
        }
    }
}

@Composable
private fun PermissionsCard(activity: Activity, onGranted: () -> Unit) {
    val t = LocalDh.current
    var summary by remember { mutableStateOf(Permissions.summary(activity)) }

    SectionHeader("权限")
    DhCard {
        Text(
            text = summary,
            color = t.colors.onBgMuted,
            fontSize = t.type.caption,
            lineHeight = (t.type.caption.value * 1.4f).sp,
        )
        Spacer(Modifier.height(t.s3))
        DhButton("申请全部权限", primary = true) {
            Permissions.requestAll(activity, 100)
            Permissions.openSpecialSettings(activity)
            summary = Permissions.summary(activity)
            onGranted()
        }
        Spacer(Modifier.height(t.s2))
        Text(
            text = "权限只在用到对应工具时才有意义；不申请也能正常聊天。",
            color = t.colors.onBgHint,
            fontSize = t.type.caption,
        )
    }
}

@Composable
private fun AboutCard(onShowLicenses: () -> Unit) {
    val t = LocalDh.current
    val ctx = LocalContextHolder.current

    SectionHeader("关于")
    DhCard {
        Line("Droid Harness v${versionName(ctx)}")
        Line("许可证：${About.LICENSE}", muted = true)
        Text(
            text = "源码：${About.SOURCE_URL}",
            modifier = Modifier.padding(top = t.s2),
            color = t.colors.accent,
            fontSize = t.type.caption,
        )
        Spacer(Modifier.height(t.s3))
        DhButton("查看许可证与第三方声明", primary = false, onClick = onShowLicenses)
    }
}

private fun versionName(ctx: android.content.Context): String = runCatching {
    ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
}.getOrNull() ?: "?"

/** 这里只是给上面那些需要 Context 的地方取一下，避免层层传参。 */
private val LocalContextHolder = androidx.compose.ui.platform.LocalContext
