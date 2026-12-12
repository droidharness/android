package dev.droidharness.app

import android.content.Context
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
import dev.droidharness.core.mcp.SecretRefs

/**
 * MCP 服务器：地址、请求头、密钥、工具。
 *
 * 三种配置方式都落到同一份结构：表单 / 粘贴 Claude·Cursor 风格的 JSON / 只给一个 URL。
 * 密钥一律进 Android Keystore（AES-GCM），配置里只留 `${secret:NAME}`，界面上只列名字。
 */
@Composable
fun McpPage() {
    val t = LocalDh.current
    val ctx = LocalContext.current
    val main = remember { Handler(Looper.getMainLooper()) }
    val secrets = remember { McpSecrets(ctx) }
    val tools = remember { McpTools(ctx, secrets) }

    var reload by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }

    var editing by remember { mutableStateOf<McpServers.Server?>(null) }
    var showImport by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf("") }
    var showSecrets by remember { mutableStateOf(false) }

    val servers = remember(reload) { runCatching { McpServers.all(ctx) }.getOrDefault(emptyList()) }
    val secretNames = remember(reload, showSecrets) { runCatching { secrets.names() }.getOrDefault(emptyList()) }

    fun run(label: String, task: () -> String) {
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
                message = text.ifBlank { label }
                reload++
            }
        }.start()
    }

    Note("支持 Streamable HTTP 与老式 SSE；stdio 传输在 Android 上不可用（平台不允许拉起任意进程）。" +
        "密钥存在 Android Keystore 里，配置只写 \${secret:名字}，模型和日志都看不到明文。")

    if (servers.isEmpty()) {
        Text("还没有 MCP 服务器", color = t.colors.onBgMuted, fontSize = t.type.section)
    }

    servers.forEach { s ->
        val count = remember(reload, s.id()) {
            runCatching { McpServers.cachedTools(ctx, s.id()).size }.getOrDefault(0)
        }
        Column(Modifier.fillMaxWidth().padding(vertical = t.s2)) {
            Text("${s.name()}${if (s.enabled()) "" else "（已停用）"}", color = t.colors.onBg, fontSize = t.type.section)
            Text(s.url(), color = t.colors.onBgMuted, fontSize = t.type.caption)
            Text(
                "工具 $count 个 · 请求头 ${s.headers().size} 条" +
                    if (s.headers().values.any { SecretRefs.hasRef(it) }) " · 含密钥" else "",
                color = t.colors.onBgMuted,
                fontSize = t.type.caption,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(t.s3)) {
                if (!busy) {
                    DhTextAction("刷新") {
                        run("已刷新") {
                            val n = tools.refresh(s).size
                            "「${s.name()}」拿到 $n 个工具"
                        }
                    }
                    DhTextAction(if (s.enabled()) "停用" else "启用") {
                        run("已保存") {
                            McpServers.upsert(ctx, s.withEnabled(!s.enabled()))
                            if (s.enabled()) "已停用「${s.name()}」" else "已启用「${s.name()}」"
                        }
                    }
                    DhTextAction("编辑") { editing = s }
                    DhTextAction("删除") {
                        run("已删除") {
                            McpServers.delete(ctx, s.id())
                            "已删除「${s.name()}」"
                        }
                    }
                }
            }
        }
    }

    Spacer(Modifier.height(t.s2))
    Row(horizontalArrangement = Arrangement.spacedBy(t.s3)) {
        DhTextAction("添加") {
            editing = McpServers.Server(McpServers.newId(), "", "", emptyMap(), true, 0)
        }
        DhTextAction("导入 JSON") {
            importText = ""
            showImport = true
        }
        DhTextAction("密钥（${secretNames.size}）") { showSecrets = true }
    }

    if (busy) {
        Spacer(Modifier.height(t.s2))
        Text("处理中…", color = t.colors.onBgMuted, fontSize = t.type.caption)
    }
    if (message.isNotEmpty()) {
        Spacer(Modifier.height(t.s2))
        Text(message, color = t.colors.onBgMuted, fontSize = t.type.caption)
    }

    editing?.let { server ->
        ServerDialog(
            ctx = ctx,
            secrets = secrets,
            server = server,
            onDismiss = { editing = null },
            onSaved = { saved ->
                editing = null
                run("已保存") {
                    McpServers.upsert(ctx, saved)
                    "已保存「${saved.name()}」，点「刷新」拉一次工具清单"
                }
            },
        )
    }

    if (showImport) {
        AlertDialog(
            onDismissRequest = { showImport = false },
            title = { Text("导入配置") },
            text = {
                Column {
                    Text(
                        "支持：\n· {\"mcpServers\": {\"名字\": {\"url\": \"...\", \"headers\": {...}}}}\n" +
                            "· {\"servers\": [...]}（本应用导出格式）\n· {\"url\": \"https://...\"}\n\n" +
                            "请求头里的明文密钥会被搬进 Keystore，只留占位符。",
                        color = t.colors.onBgMuted,
                        fontSize = t.type.caption,
                    )
                    Spacer(Modifier.height(t.s2))
                    OutlinedTextField(
                        value = importText,
                        onValueChange = { importText = it },
                        label = { Text("JSON") },
                        minLines = 5,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = importText.isNotBlank() && !busy, onClick = {
                    showImport = false
                    run("已导入") {
                        val n = McpServers.importJson(ctx, importText, secrets)
                        "导入了 $n 个服务器，记得逐个「刷新」"
                    }
                }) { Text("导入") }
            },
            dismissButton = { TextButton(onClick = { showImport = false }) { Text("取消") } },
        )
    }

    if (showSecrets) {
        SecretsDialog(
            secrets = secrets,
            names = secretNames,
            onDismiss = { showSecrets = false },
            onChanged = {
                showSecrets = false
                reload++
            },
        )
    }
}

@Composable
private fun ServerDialog(
    ctx: Context,
    secrets: McpSecrets,
    server: McpServers.Server,
    onDismiss: () -> Unit,
    onSaved: (McpServers.Server) -> Unit,
) {
    val t = LocalDh.current
    var nameText by remember { mutableStateOf(server.name()) }
    var urlText by remember { mutableStateOf(server.url()) }
    var headersText by remember {
        mutableStateOf(server.headers().entries.joinToString("\n") { "${it.key}: ${it.value}" })
    }
    var secretHeader by remember { mutableStateOf("") }
    var secretValue by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (server.url().isBlank()) "添加 MCP 服务器" else "编辑服务器") },
        text = {
            Column {
                OutlinedTextField(
                    value = nameText,
                    onValueChange = { nameText = it },
                    singleLine = true,
                    label = { Text("名称") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(t.s2))
                OutlinedTextField(
                    value = urlText,
                    onValueChange = { urlText = it },
                    singleLine = true,
                    label = { Text("URL（如 https://host/mcp）") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(t.s2))
                OutlinedTextField(
                    value = headersText,
                    onValueChange = { headersText = it },
                    label = { Text("请求头，每行 名称: 值（可写 \${secret:名字}）") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(t.s2))
                Text("要放密钥？填下面两行，会存进 Keystore 并自动替换成占位符：",
                    color = t.colors.onBgMuted, fontSize = t.type.caption)
                Row(horizontalArrangement = Arrangement.spacedBy(t.s2)) {
                    OutlinedTextField(
                        value = secretHeader,
                        onValueChange = { secretHeader = it },
                        singleLine = true,
                        label = { Text("头名") },
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = secretValue,
                        onValueChange = { secretValue = it },
                        singleLine = true,
                        label = { Text("密钥值") },
                        modifier = Modifier.weight(1f),
                    )
                }
                TextButton(
                    enabled = secretHeader.isNotBlank() && secretValue.isNotBlank(),
                    onClick = {
                        val key = "mcp_" + server.id() + "_" +
                            secretHeader.lowercase().replace(Regex("[^a-z0-9]"), "")
                        secrets.put(key, secretValue)
                        val line = "$secretHeader: \${secret:$key}"
                        headersText = if (headersText.isBlank()) line else "$headersText\n$line"
                        secretHeader = ""
                        secretValue = ""
                    },
                ) { Text("存为密钥并插入请求头") }
            }
        },
        confirmButton = {
            TextButton(
                enabled = nameText.isNotBlank() && urlText.startsWith("http"),
                onClick = {
                    val headers = LinkedHashMap<String, String>()
                    headersText.lines().forEach { line ->
                        val i = line.indexOf(':')
                        if (i > 0) {
                            headers[line.substring(0, i).trim()] = line.substring(i + 1).trim()
                        }
                    }
                    onSaved(
                        McpServers.Server(
                            server.id(),
                            nameText.trim(),
                            urlText.trim(),
                            headers,
                            true,
                            0,
                        )
                    )
                },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun SecretsDialog(
    secrets: McpSecrets,
    names: List<String>,
    onDismiss: () -> Unit,
    onChanged: () -> Unit,
) {
    val t = LocalDh.current
    var newName by remember { mutableStateOf("") }
    var newValue by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("MCP 密钥") },
        text = {
            Column {
                Text(
                    "存在 Android Keystore（AES-GCM）里，取不出明文；界面上只显示名字。",
                    color = t.colors.onBgMuted,
                    fontSize = t.type.caption,
                )
                if (names.isEmpty()) {
                    Text("还没有密钥", color = t.colors.onBgMuted, fontSize = t.type.section)
                } else {
                    names.forEach { n ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = t.s1),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(n, color = t.colors.onBg, fontSize = t.type.section)
                            DhTextAction("删除") {
                                secrets.remove(n)
                                onChanged()
                            }
                        }
                    }
                }
                Spacer(Modifier.height(t.s2))
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    singleLine = true,
                    label = { Text("名字（如 github_token）") },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = newValue,
                    onValueChange = { newValue = it },
                    singleLine = true,
                    label = { Text("值") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = newName.isNotBlank() && newValue.isNotBlank(),
                onClick = {
                    secrets.put(newName.trim(), newValue)
                    onChanged()
                },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}
