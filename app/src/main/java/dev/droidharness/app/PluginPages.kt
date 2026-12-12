package dev.droidharness.app

import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import dev.droidharness.core.error.PlatformException
import dev.droidharness.core.source.SourceDoc

/** 订阅源里的一个包，带上它来自哪个源（列表里要显示来源）。 */
private data class RemoteSkill(
    val sourceId: String,
    val sourceName: String,
    val skill: SourceDoc.Skill,
)

/**
 * 插件页，照 F-Droid 的路子：
 *   顶部 搜索 + 「更新源」（一次同步所有源）
 *   三个页签：已安装 / 可更新 / 全部
 * 安装不执行任何东西：下载制品 → 逐个 sha256 对过 → 落盘。
 */
@Composable
fun PluginsPage(onOpenSources: () -> Unit = {}) {
    val t = LocalDh.current
    val ctx = LocalContext.current
    val main = remember { Handler(Looper.getMainLooper()) }

    var reload by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var tab by remember { mutableIntStateOf(0) }

    val installed = remember(reload) {
        runCatching { Plugins.installed(ctx) }.getOrDefault(emptyList())
    }
    val installedVersions = remember(reload) {
        installed.associate { it.manifest().id() to it.manifest().version() }
    }
    val bySource = remember(reload) {
        runCatching {
            Sources.all(ctx).mapNotNull { row ->
                runCatching { row to Sources.doc(ctx, row.id()) }.getOrNull()
            }
        }.getOrDefault(emptyList())
    }
    val remote = remember(reload) {
        bySource.flatMap { (row, doc) ->
            doc.skills.map { RemoteSkill(row.id(), row.name(), it) }
        }
    }
    val updates = remember(reload) {
        remote.filter { r ->
            val have = installedVersions[r.skill.id]
            !r.skill.deprecated && have != null && have != r.skill.version
        }
    }

    val needle = query.trim().lowercase()
    fun match(vararg fields: String): Boolean =
        needle.isEmpty() || fields.any { it.lowercase().contains(needle) }

    fun runTask(task: () -> String) {
        if (busy) return
        busy = true
        message = ""
        Thread {
            val text = try {
                task()
            } catch (e: PlatformException) {
                "失败：${e.code().code()} ${e.detail()}"
            } catch (e: Exception) {
                "失败：${e.message ?: e.javaClass.simpleName}"
            }
            main.post {
                busy = false
                message = text.ifBlank { "完成" }
                reload++
            }
        }.start()
    }

    fun refreshSources() {
        runTask {
            if (bySource.isEmpty()) return@runTask "还没有订阅任何源。去「插件仓库」添加一个。"
            var ok = 0
            val errors = mutableListOf<String>()
            bySource.forEach { (row, _) ->
                try {
                    Sources.sync(ctx, row)
                    ok++
                } catch (e: Exception) {
                    errors += "${row.name()}：${e.message ?: e.javaClass.simpleName}"
                }
            }
            val tail = if (errors.isEmpty()) "" else "，失败 ${errors.size} 个（${errors.first()}）"
            "已更新 $ok 个源，共 ${remote.size} 个包$tail"
        }
    }

    OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        singleLine = true,
        label = { Text("搜索插件（名字 / id / 说明）") },
        modifier = Modifier.fillMaxWidth(),
    )

    Row(
        Modifier.fillMaxWidth().padding(top = t.s1),
        horizontalArrangement = Arrangement.spacedBy(t.s3),
    ) {
        if (remote.isNotEmpty()) {
            DhTextAction(if (busy) "更新中…" else "更新源") { refreshSources() }        } else {
            DhTextAction("添加源") { onOpenSources() }        }
        if (installed.isNotEmpty()) {
            DhTextAction("随包示例") {
                runTask {
                    Plugins.installBundled(ctx)
                    "已重新展开随包示例"
                }
            }
        }
    }

    Row(
        Modifier.fillMaxWidth().padding(vertical = t.s2),
        horizontalArrangement = Arrangement.spacedBy(t.s2),
    ) {
        DhChip("已安装 ${installed.size}", tab == 0, onClick = { tab = 0 })
        DhChip("可更新 ${updates.size}", tab == 1, onClick = { tab = 1 })
        DhChip("全部 ${remote.size}", tab == 2, onClick = { tab = 2 })
    }

    when (tab) {
        0 -> InstalledTab(
            installed = installed.filter { p ->
                match(p.manifest().name(), p.manifest().id(), p.manifest().description())
            },
            updates = updates.associateBy { it.skill.id },
            busy = busy,
            onUninstall = { id -> runTask { Plugins.uninstall(ctx, id); "已卸载 $id" } },
            onUpgrade = { r ->
                runTask {
                    Sources.install(ctx, r.sourceId, r.skill)
                    "已升级 ${r.skill.id} 到 ${r.skill.version}"
                }
            },
        )

        1 -> UpdateTab(
            updates = updates.filter { r ->
                match(r.skill.name.ifBlank { r.skill.id }, r.skill.id, r.skill.description)
            },
            installedVersions = installedVersions,
            busy = busy,
            onUpgrade = { r ->
                runTask {
                    Sources.install(ctx, r.sourceId, r.skill)
                    "已升级 ${r.skill.id} 到 ${r.skill.version}"
                }
            },
        )

        else -> CatalogTab(
            bySource = bySource,
            installedVersions = installedVersions,
            busy = busy,
            onOpenSources = onOpenSources,
            match = { skill -> match(skill.name.ifBlank { skill.id }, skill.id, skill.description) },
            onInstall = { sourceId, skill ->
                runTask {
                    Sources.install(ctx, sourceId, skill)
                    "已安装 ${skill.id} ${skill.version}"
                }
            },
        )
    }

    if (busy) {
        Spacer(Modifier.height(t.s2))
        Text("处理中…", color = t.colors.onBgMuted, fontSize = t.type.caption)
    }
    if (message.isNotEmpty()) {
        Spacer(Modifier.height(t.s2))
        Text(message, color = t.colors.onBgMuted, fontSize = t.type.caption)
    }
}

@Composable
private fun InstalledTab(
    installed: List<Plugins.LocalPlugin>,
    updates: Map<String, RemoteSkill>,
    busy: Boolean,
    onUninstall: (String) -> Unit,
    onUpgrade: (RemoteSkill) -> Unit,
) {
    val t = LocalDh.current
    if (installed.isEmpty()) {
        Text("没有匹配的已装插件", color = t.colors.onBgMuted, fontSize = t.type.section)
        return
    }
    installed.forEach { p ->
        val m = p.manifest()
        val pending = updates[m.id()]
        Row(
            Modifier.fillMaxWidth().padding(vertical = t.s2),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f)) {
                Text("${m.name()}  v${m.version()}", color = t.colors.onBg, fontSize = t.type.section)
                Text(
                    text = m.id() + Plugins.originOf(p.dir()).let { if (it.isEmpty()) "" else "  ← $it" },
                    color = t.colors.onBgMuted,
                    fontSize = t.type.caption,
                )
                if (pending != null) {
                    Text(
                        "有新版本 v${pending.skill.version}",
                        color = t.colors.accent,
                        fontSize = t.type.caption,
                    )
                }
            }
            if (!busy) {
                Row(horizontalArrangement = Arrangement.spacedBy(t.s2)) {
                    if (pending != null) DhTextAction("升级") { onUpgrade(pending) }
                    DhTextAction("卸载") { onUninstall(m.id()) }
                }
            }
        }
    }
}

@Composable
private fun UpdateTab(
    updates: List<RemoteSkill>,
    installedVersions: Map<String, String>,
    busy: Boolean,
    onUpgrade: (RemoteSkill) -> Unit,
) {
    val t = LocalDh.current
    if (updates.isEmpty()) {
        Text("全部是最新的", color = t.colors.onBgMuted, fontSize = t.type.section)
        return
    }
    updates.forEach { r ->
        Row(
            Modifier.fillMaxWidth().padding(vertical = t.s2),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "${r.skill.name.ifBlank { r.skill.id }}  ${r.skill.version}",
                    color = t.colors.onBg,
                    fontSize = t.type.section,
                )
                Text(
                    "v${installedVersions[r.skill.id] ?: "?"} → v${r.skill.version}　来自 ${r.sourceName}",
                    color = t.colors.onBgMuted,
                    fontSize = t.type.caption,
                )
            }
            if (!busy) DhTextAction("升级") { onUpgrade(r) }
        }
    }
}

@Composable
private fun CatalogTab(
    bySource: List<Pair<Sources.Row, SourceDoc>>,
    installedVersions: Map<String, String>,
    busy: Boolean,
    onOpenSources: () -> Unit,
    match: (SourceDoc.Skill) -> Boolean,
    onInstall: (String, SourceDoc.Skill) -> Unit,
) {
    val t = LocalDh.current
    if (bySource.isEmpty()) {
        Text("还没有订阅任何源。", color = t.colors.onBgMuted, fontSize = t.type.section)
        Spacer(Modifier.height(t.s2))
        DhButton("去添加源", primary = true) { onOpenSources() }
        return
    }
    var shown = 0
    bySource.forEach { (row, doc) ->
        val hits = doc.skills.filter(match)
        if (hits.isEmpty()) return@forEach
        shown += hits.size
        Text(
            "${row.name()}（${hits.size}）",
            modifier = Modifier.padding(top = t.s2, bottom = t.s1),
            color = t.colors.onBg,
            fontSize = t.type.section,
        )
        hits.forEach { skill ->
            val have = installedVersions[skill.id]
            val state = when {
                skill.deprecated -> "已废弃，不再提供"
                have == null -> "未安装"
                have == skill.version -> "已装 v$have"
                else -> "已装 v$have，可升级到 ${skill.version}"
            }
            Row(
                Modifier.fillMaxWidth().padding(vertical = t.s1),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "${skill.name.ifBlank { skill.id }}  ${skill.version}",
                        color = t.colors.onBg,
                        fontSize = t.type.section,
                    )
                    Text(skill.id, color = t.colors.onBgMuted, fontSize = t.type.caption)
                    Text(state, color = t.colors.onBgMuted, fontSize = t.type.caption)
                }
                if (!busy && !skill.deprecated && have != skill.version) {
                    DhTextAction(if (have == null) "安装" else "升级") { onInstall(row.id(), skill) }
                }
            }
        }
    }
    if (shown == 0) {
        Text("没有匹配的插件", color = t.colors.onBgMuted, fontSize = t.type.section)
    }
}

/**
 * 插件仓库：源 = 一个签名公钥身份 + 它下面的包。
 *
 * 第一次添加时展示公钥指纹让用户确认（TOFU）；之后指纹一变就拦下来，没有"忽略一次"。
 */
@Composable
fun SourcesPage() {
    val t = LocalDh.current
    val ctx = LocalContext.current
    val main = remember { Handler(Looper.getMainLooper()) }

    var reload by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var addOpen by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<Sources.Fetched?>(null) }

    val rows = remember(reload) { runCatching { Sources.all(ctx) }.getOrDefault(emptyList()) }

    fun fetchFeed(rawUrl: String) {
        if (busy) return
        busy = true
        message = ""
        Thread {
            var result: Sources.Fetched? = null
            val text = try {
                result = Sources.fetch(rawUrl)
                "读到 ${result.doc().sourceName}（${result.doc().skills.size} 个包），确认指纹后生效"
            } catch (e: PlatformException) {
                "失败：${e.code().code()} ${e.detail()}"
            } catch (e: Exception) {
                "失败：${e.message ?: e.javaClass.simpleName}"
            }
            main.post {
                busy = false
                message = text
                if (result != null) pending = result
            }
        }.start()
    }

    fun runTask(task: () -> String, done: () -> Unit = {}) {
        if (busy) return
        busy = true
        message = ""
        Thread {
            val text = try {
                task()
            } catch (e: PlatformException) {
                "失败：${e.code().code()} ${e.detail()}"
            } catch (e: Exception) {
                "失败：${e.message ?: e.javaClass.simpleName}"
            }
            main.post {
                busy = false
                message = text
                reload++
                done()
            }
        }.start()
    }

    Section("已订阅") {
        Note("源 = 一个签名公钥身份及其下的插件包。清单一律先验签（ed25519 + RFC 8785 规范化），" +
            "公钥指纹只在第一次添加时确认，之后变了就拦下来。")
        if (rows.isEmpty()) {
            Text("还没有订阅任何源", color = t.colors.onBgMuted, fontSize = t.type.section)
        } else {
            rows.forEach { row ->
                Column(Modifier.fillMaxWidth().padding(vertical = t.s2)) {
                    Text("${row.name()}  (${row.id()})", color = t.colors.onBg, fontSize = t.type.section)
                    Text(row.url(), color = t.colors.onBgMuted, fontSize = t.type.caption)
                    Text(
                        text = "指纹 ${row.fingerprint().take(23)}…   ${row.skills()} 个包",
                        color = t.colors.onBgMuted,
                        fontSize = t.type.caption,
                    )
                    if (row.error().isNotEmpty()) {
                        Text("上次同步：${row.error()}", color = t.colors.onBgMuted, fontSize = t.type.caption)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(t.s3)) {
                        if (!busy) {
                            DhTextAction("同步") {
                                runTask({ Sources.sync(ctx, row); "已同步 ${row.name()}" })
                            }
                            DhTextAction("删除") {
                                runTask({ Sources.delete(ctx, row.id()); "已删除 ${row.name()}" })
                            }
                        }
                    }
                }
            }
        }
    }

    Spacer(Modifier.height(t.s3))
    DhButton("添加源", primary = true) {
        url = ""
        message = ""
        addOpen = true
    }
    Spacer(Modifier.height(t.s1))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        DhTextAction("一键读取官方源") { fetchFeed(Sources.OFFICIAL_FEED) }
    }

    if (busy) {
        Spacer(Modifier.height(t.s2))
        Text("处理中…", color = t.colors.onBgMuted, fontSize = t.type.caption)
    }
    if (message.isNotEmpty()) {
        Spacer(Modifier.height(t.s2))
        Text(message, color = t.colors.onBgMuted, fontSize = t.type.caption)
    }

    if (addOpen) {
        AlertDialog(
            onDismissRequest = { addOpen = false },
            title = { Text("添加源") },
            text = {
                Column {
                    Text(
                        "填 source.json 的地址，例如：\n" +
                            "https://github.com/<owner>/<repo>/releases/latest/download/source.json",
                        color = t.colors.onBgMuted,
                        fontSize = t.type.caption,
                    )
                    Spacer(Modifier.height(t.s2))
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it.trim() },
                        singleLine = true,
                        label = { Text("地址") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = url.startsWith("http") && !busy,
                    onClick = {
                        addOpen = false
                        fetchFeed(url)
                    },
                ) { Text("读取") }
            },
            dismissButton = { TextButton(onClick = { addOpen = false }) { Text("取消") } },
        )
    }

    val fetched = pending
    if (fetched != null) {
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("确认这个源") },
            text = {
                Column {
                    Text("${fetched.doc().sourceName}  (${fetched.doc().sourceId})")
                    Spacer(Modifier.height(t.s2))
                    Text("公钥指纹", color = t.colors.onBgMuted, fontSize = t.type.caption)
                    Text(fetched.fingerprint(), fontSize = 12.sp)
                    Spacer(Modifier.height(t.s2))
                    Text(
                        "命名空间：${fetched.doc().namespaces.joinToString(", ")}",
                        color = t.colors.onBgMuted,
                        fontSize = t.type.caption,
                    )
                    Text(
                        "包：${fetched.doc().skills.size} 个",
                        color = t.colors.onBgMuted,
                        fontSize = t.type.caption,
                    )
                    Spacer(Modifier.height(t.s2))
                    Text(
                        "记下这个指纹，之后它变了就会拦下来。",
                        color = t.colors.onBgMuted,
                        fontSize = t.type.caption,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    pending = null
                    runTask({
                        Sources.trust(ctx, url, fetched)
                        "已订阅 ${fetched.doc().sourceName}"
                    })
                }) { Text("信任并添加") }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("取消") } },
        )
    }
}
