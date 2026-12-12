package dev.droidharness.app

import android.app.Activity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 许可全文。全文随 APK 打包在 assets/licenses/ 下（见 build.gradle.kts 的 syncLicenses）。
 *
 * <p>「设置 → 关于」和「运行时状态」都能打开它，所以抽成一处。
 */
private val LICENSE_FILES = listOf(
    "LICENSE-Apache-2.0.txt",
    "NOTICE",
    "THIRD-PARTY.md",
)

fun readLicenseText(activity: Activity): String = buildString {
    for (name in LICENSE_FILES) {
        append("──── ").append(name).append(" ────\n\n")
        append(
            runCatching {
                activity.assets.open("licenses/$name")
                    .use { it.readBytes().toString(Charsets.UTF_8) }
            }.getOrElse { "（读取失败：$it）" },
        )
        append("\n\n")
    }
}

/** 入口：一个按钮式 API，内部自己管开关。 */
@Composable
fun LicenseDialogHost(activity: Activity, show: Boolean, onDismiss: () -> Unit) {
    if (!show) return
    val t = LocalDh.current
    val text = remember(show) { readLicenseText(activity) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
        title = { Text("许可证") },
        text = {
            Text(
                text = text,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(end = t.s1),
                color = t.colors.onBgMuted,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                lineHeight = 15.sp,
            )
        },
    )
}
