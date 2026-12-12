package dev.droidharness.app

import android.app.Activity
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import java.io.File

/**
 * 版本更新页：选渠道 → 检查 → 断点续传下载 → 调系统安装器。
 *
 * <p>渠道是「上限」：预览版也会收到新的正式版，夜间版两种都收（见 [Updates]）。
 * 下载进度、半成品都在后台线程 / 私有目录里，退出这个页面不会中断已经发出的请求。
 */
@Composable
fun UpdatePage(activity: Activity) {
    val t = LocalDh.current
    val ctx = LocalContext.current
    val main = remember { Handler(Looper.getMainLooper()) }

    var channel by remember { mutableStateOf(Updates.channel(ctx)) }
    var checking by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var release by remember { mutableStateOf<Updates.Release?>(null) }
    var apk by remember { mutableStateOf<File?>(null) }
    var done by remember { mutableStateOf(0L) }
    var total by remember { mutableStateOf(0L) }
    var resumed by remember { mutableStateOf(false) }

    val installed = Updates.currentVersionName(ctx)
    val installedCode = Updates.currentVersionCode(ctx)

    fun check() {
        checking = true
        status = ""
        release = null
        apk = null
        Thread({
            val result = runCatching { Updates.latest(ctx, channel) }
            main.post {
                checking = false
                result.onSuccess { rel ->
                    if (rel == null) {
                        status = "已是最新版本"
                    } else {
                        release = rel
                        // 上次没下完/已下完的，直接给安装按钮
                        val file = UpdateDownloader.target(ctx, rel)
                        if (file.isFile && (rel.apkSize <= 0 || file.length() == rel.apkSize)) {
                            apk = file
                        }
                        status = "发现 ${rel.versionName}"
                    }
                }.onFailure {
                    status = "检查失败：${it.message ?: it}"
                }
            }
        }, "update-check").start()
    }

    fun startDownload(rel: Updates.Release) {
        downloading = true
        done = 0
        total = rel.apkSize
        status = ""
        Thread({
            val result = runCatching {
                UpdateDownloader.download(ctx, rel) { d, tot, res ->
                    main.post {
                        done = d
                        total = tot
                        resumed = res
                    }
                }
            }
            main.post {
                downloading = false
                result.onSuccess { file ->
                    apk = file
                    status = "下载完成"
                }.onFailure {
                    status = "下载失败：${it.message ?: it}（再点一次会接着下）"
                }
            }
        }, "update-download").start()
    }

    fun install(file: File) {
        if (!UpdateInstaller.canInstall(ctx)) {
            status = "系统还没允许本应用安装应用，去开关里打开后再点安装"
            UpdateInstaller.openSettings(activity)
            return
        }
        if (!UpdateInstaller.install(ctx, file)) {
            status = "没有可用的安装器"
            return
        }
        status = "已交给系统安装器"
    }

    Section("更新渠道") {
        Note("正式版只收正式版；预览版还会收正式版；夜间版每天从 main 构建，可能不稳定。")
        Row(horizontalArrangement = Arrangement.spacedBy(t.s2)) {
            listOf(
                Updates.CHANNEL_STABLE,
                Updates.CHANNEL_PREVIEW,
                Updates.CHANNEL_DEV,
            ).forEach { c ->
                DhChip(
                    text = Updates.channelName(c),
                    selected = channel == c,
                    onClick = {
                        channel = c
                        Updates.setChannel(ctx, c)
                        status = ""
                        release = null
                        apk = null
                    },
                )
            }
        }
    }

    Section("版本") {
        Note("当前安装：$installed（versionCode $installedCode）")
        Spacer(Modifier.height(t.s2))
        DhButton(
            text = if (checking) "检查中…" else "检查更新",
            primary = true,
            enabled = !checking && !downloading,
            onClick = { check() },
        )

        release?.let { rel ->
            Spacer(Modifier.height(t.s2))
            Note(
                "最新：${rel.versionName}（${Updates.humanSize(rel.apkSize)}）" +
                    if (rel.notes.isNullOrBlank()) "" else "\n" + rel.notes.trim(),
            )
            Spacer(Modifier.height(t.s2))
            if (apk == null) {
                DhButton(
                    text = if (downloading) "下载中…" else "下载 APK",
                    primary = false,
                    enabled = !downloading,
                    onClick = { startDownload(rel) },
                )
            }
        }

        if (downloading || (total > 0 && apk == null)) {
            Spacer(Modifier.height(t.s3))
            val ratio = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
            LinearProgressIndicator(
                progress = { ratio },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = buildString {
                    append(Updates.humanSize(done))
                    append(" / ")
                    append(Updates.humanSize(total))
                    if (resumed) append("（续传）")
                },
                modifier = Modifier.padding(top = t.s1).fillMaxWidth(),
                color = t.colors.onBgMuted,
                fontSize = t.type.caption,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        apk?.let { file ->
            Spacer(Modifier.height(t.s2))
            DhButton(
                text = "安装",
                primary = true,
                enabled = !downloading,
                onClick = { install(file) },
            )
        }

        if (status.isNotEmpty()) {
            Spacer(Modifier.height(t.s2))
            Note(status)
        }

        Note("下载放在应用私有目录，支持断点续传：中断后再点一次会从断点继续。")
    }
}

/** 首页入口上的副标题：渠道 + 当前版本。 */
fun updateSubtitle(ctx: android.content.Context): String {
    val channel = Updates.channelName(Updates.channel(ctx))
    val version = Updates.currentVersionName(ctx)
    return if (version.isEmpty()) channel else "$channel · $version"
}
