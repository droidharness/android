package dev.droidharness.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.droidharness.core.agent.LlmClient
import dev.droidharness.core.agent.OpenAiCompatClient
import dev.droidharness.core.agent.ToolSpec
import dev.droidharness.core.error.PlatformException
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val PREFS_LLM = "llm"
private const val K_BASE = "base_url"
private const val K_KEY = "api_key"
private const val K_MODEL = "model"
private const val K_PROXY = "proxy"
private const val K_CTX = "ctx_chars"

/**
 * 设置页：一级分组 → 二级设置项。全部 Compose，样式只来自 [DhTheme]。
 */
@Composable
fun SettingsScreen(activity: Activity, appearance: Appearance, onClose: () -> Unit) {
    val t = LocalDh.current
    var section by remember { mutableStateOf("") }
    var showLicenses by remember { mutableStateOf(false) }

    BackHandler(enabled = section.isNotEmpty()) { section = "" }

    Column(
        Modifier
            .fillMaxSize()
            .background(t.colors.bg)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        TopBar(
            title = when (section) {
                "model" -> "模型"
                "appearance" -> "外观"
                "plugin" -> "插件管理"
                "source" -> "插件仓库"
                "mcp" -> "MCP 服务器"
                "transfer" -> "配置导入 / 导出"
                "update" -> "版本更新"
                "diag" -> "诊断"
                "about" -> "关于"
                else -> "设置"
            },
            backLabel = if (section.isEmpty()) "‹ 返回" else "‹ 设置",
            onBack = { if (section.isEmpty()) onClose() else section = "" },
        )

        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = t.s4, vertical = t.s3),
        ) {
            if (section.isEmpty()) {
                HomeList(
                    appearance = appearance,
                    onOpen = { section = it },
                )
            } else {
                when (section) {
                    "model" -> ModelSection()
                    "appearance" -> AppearanceSection(activity, appearance)
                    "plugin" -> PluginsPage(onOpenSources = { section = "source" })
                    "source" -> SourcesPage()
                    "mcp" -> McpPage()
                    "transfer" -> TransferSection(activity, appearance)
                    "update" -> UpdatePage(activity)
                    "diag" -> DiagSection(activity)
                    "about" -> AboutSection(onShowLicenses = { showLicenses = true })
                }
            }
        }
    }

    LicenseDialogHost(activity, showLicenses) { showLicenses = false }
}

@Composable
private fun TopBar(title: String, backLabel: String, onBack: () -> Unit) {
    val t = LocalDh.current
    Surface(color = t.colors.surface) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = t.s2, vertical = t.s1),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DhTextAction(backLabel, onBack)
                Text(
                    text = title,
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
}

// ---------------- 一级 ----------------

@Composable
private fun HomeList(appearance: Appearance, onOpen: (String) -> Unit) {
    val t = LocalDh.current
    val ctx = LocalContext.current
    val prefs = ctx.getSharedPreferences(PREFS_LLM, Context.MODE_PRIVATE)
    val model = prefs.getString(K_MODEL, "").orEmpty()
    val identity = remember(model) { ModelIdentity.load(ctx) }
    val plugins = remember { Plugins.installed(ctx) }
    // 已装版本 vs 订阅源里的版本：只为了在入口上提示“有几个可更新”
    val updatable = remember(plugins) {
        runCatching {
            val have = plugins.associate { it.manifest().id() to it.manifest().version() }
            Sources.all(ctx)
                .flatMap { row -> runCatching { Sources.doc(ctx, row.id()).skills.toList() }.getOrDefault(emptyList()) }
                .count { skill ->
                    !skill.deprecated && have[skill.id]?.let { it != skill.version } == true
                }
        }.getOrDefault(0)
    }

    DhCard(padding = 0.dp) {
        DhListRow(
            title = "模型",
            subtitle = if (model.isEmpty()) "未配置，点此选择服务与模型" else identity.name,
            onClick = { onOpen("model") },
        ) { Chevron() }
        DhDivider()
        DhListRow(
            title = "外观",
            subtitle = appearance.summary(),
            onClick = { onOpen("appearance") },
        ) { Chevron() }
        DhDivider()
        DhListRow(
            title = "插件管理",
            subtitle = when {
                plugins.isEmpty() && updatable == 0 -> "暂无插件"
                updatable > 0 -> "${plugins.size} 个已装 · $updatable 个可更新"
                else -> "${plugins.size} 个已装插件"
            },
            onClick = { onOpen("plugin") },
        ) { Chevron() }
        DhDivider()
        DhListRow(
            title = "插件仓库",
            subtitle = "订阅源、公钥指纹、安装与更新",
            onClick = { onOpen("source") },
        ) { Chevron() }
        DhDivider()
        DhListRow(
            title = "MCP 服务器",
            subtitle = "外部工具（HTTP / SSE），密钥存 Keystore",
            onClick = { onOpen("mcp") },
        ) { Chevron() }
    }

    Spacer(Modifier.height(t.s3))

    DhCard(padding = 0.dp) {
        DhListRow(title = "版本更新",
            subtitle = updateSubtitle(ctx),
            onClick = { onOpen("update") }) { Chevron() }
        DhDivider()
        DhListRow(title = "配置导入 / 导出",
            subtitle = "备份成文件或从文件恢复；含敏感项，可加密",
            onClick = { onOpen("transfer") }) { Chevron() }
        DhDivider()
        DhListRow(title = "诊断", subtitle = "网络自检、运行时状态",
            onClick = { onOpen("diag") }) { Chevron() }
        DhDivider()
        DhListRow(title = "关于", subtitle = "版本、许可证、源码",
            onClick = { onOpen("about") }) { Chevron() }
    }
}

@Composable
private fun Chevron() {
    val t = LocalDh.current
    Text("›", color = t.colors.onBgHint, fontSize = 20.sp)
}

private fun Appearance.summary(): String {
    val mode = when (nightMode) {
        NIGHT_LIGHT -> "浅色"
        NIGHT_DARK -> "深色"
        else -> "跟随系统"
    }
    return "${ACCENT_NAMES[accentIndex]} · ${RADIUS_NAMES[radiusLevel]}圆角 · $mode · 字号" +
        TEXT_SIZE_NAMES[textSizeLevel()]
}

// ---------------- 分组卡片工具 ----------------

@Composable
internal fun Section(title: String, content: @Composable () -> Unit) {
    SectionHeader(title)
    // 卡片内边距比默认的 s3 再宽一档：设置页里都是长句子和输入框，
    // 贴边会显得很挤
    DhCard(padding = LocalDh.current.s4) { content() }
}

@Composable
internal fun Note(text: String) {
    val t = LocalDh.current
    Text(
        text = text,
        modifier = Modifier.padding(bottom = t.s2),
        color = t.colors.onBgMuted,
        fontSize = t.type.caption,
        lineHeight = (t.type.caption.value * 1.4f).sp,
    )
}

@Composable
private fun Label(text: String, modifier: Modifier = Modifier) {
    val t = LocalDh.current
    Text(
        text = text,
        modifier = modifier.padding(top = t.s2, bottom = t.s1),
        color = t.colors.onBgMuted,
        fontSize = t.type.caption,
    )
}

@Composable
private fun Field(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    secret: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    placeholder: String? = null,
) {
    val t = LocalDh.current
    Label(label)
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        textStyle = androidx.compose.ui.text.TextStyle(
            fontSize = t.type.body,
            color = t.colors.onBg,
        ),
        placeholder = placeholder?.let { hint ->
            { Text(hint, color = t.colors.onBgHint, fontSize = t.type.body) }
        },
        visualTransformation = if (secret) PasswordVisualTransformation()
        else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Next),
        shape = RoundedCornerShape(t.shape.md),
    )
}

// ---------------- 模型 ----------------

@Composable
private fun ModelSection() {
    val t = LocalDh.current
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences(PREFS_LLM, Context.MODE_PRIVATE) }

    var base by remember { mutableStateOf(prefs.getString(K_BASE, "").orEmpty()) }
    var key by remember { mutableStateOf(prefs.getString(K_KEY, "").orEmpty()) }
    var model by remember { mutableStateOf(prefs.getString(K_MODEL, "").orEmpty()) }
    var proxy by remember { mutableStateOf(prefs.getString(K_PROXY, "").orEmpty()) }
    var ctxBudget by remember { mutableStateOf(prefs.getString(K_CTX, "").orEmpty()) }
    var nickname by remember {
        mutableStateOf(prefs.getString(ModelIdentity.K_NAME, "").orEmpty())
    }
    var avatarText by remember {
        mutableStateOf(prefs.getString(ModelIdentity.K_AVATAR, "").orEmpty())
    }

    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var choices by remember { mutableStateOf<List<String>>(emptyList()) }
    var modelsOpen by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf("") }
    val focus = LocalFocusManager.current

    val fallback = remember(model) { ModelIdentity.defaultName(model.ifBlank { null }) }

    /** 拉服务端的模型列表；成功后直接展开下拉，不用再点一次。 */
    fun loadModels() {
        if (base.isBlank()) {
            saved = "先填服务地址"
            return
        }
        loading = true
        error = ""
        Thread({
            try {
                val client: LlmClient = OpenAiCompatClient(base.trim(), key.trim(),
                    model.trim(), 15_000, proxy.trim())
                val ids = client.listModels()
                Handler(Looper.getMainLooper()).post {
                    loading = false
                    if (ids.isEmpty()) {
                        error = "服务端没有返回可用的模型"
                    } else {
                        choices = ids
                        modelsOpen = true
                    }
                }
            } catch (e: Throwable) {
                Handler(Looper.getMainLooper()).post {
                    loading = false
                    error = if (e is PlatformException) {
                        e.code().userText() + "\n" + e.detail()
                    } else {
                        e.toString()
                    }
                }
            }
        }, "model-list").start()
    }

    Section("连接") {
        Note("OpenAI 兼容端点：OpenAI / DeepSeek / Moonshot / vLLM / Ollama(/v1)。")
        Field("服务地址（base URL）", base, { base = it },
            keyboardType = KeyboardType.Uri, placeholder = "http(s)://")
        Field("API Key", key, { key = it }, secret = true, placeholder = "sk-******")
        ModelField(
            value = model,
            onValueChange = { model = it },
            loading = loading,
            choices = choices,
            expanded = modelsOpen && choices.isNotEmpty(),
            onExpandChange = { modelsOpen = it },
            onRefresh = {
                // 先收键盘：焦点还在别的输入框时，IME 的组合文本会把程序写入的值顶掉
                focus.clearFocus()
                loadModels()
            },
            onPick = { id ->
                focus.clearFocus()
                model = id
                modelsOpen = false
            },
        )
        Field("代理（host:port，可空）", proxy, { proxy = it })
    }

    Section("上下文") {
        Note("多轮对话会把本会话的历史一起发给模型，按整轮裁剪。默认 " +
            "${dev.droidharness.core.agent.Transcript.DEFAULT_MAX_CHARS} 字符；填 0 表示不限。")
        Field("预算（字符，按长度约等于 token 数）", ctxBudget, { ctxBudget = it },
            keyboardType = KeyboardType.Number)
    }

    Section("身份") {
        Note("聊天界面里怎么称呼它：名字显示在气泡上方，头像取一个字符。留空则按模型 id 推断。")
        Field("显示名称（留空＝$fallback）", nickname, { nickname = it })
        Field("头像字符（留空＝${ModelIdentity.firstChar(fallback)}，最多 2 个字符）",
            avatarText, { avatarText = it })
    }

    Spacer(Modifier.height(t.s3))
    DhButton("保存", primary = true) {
        prefs.edit()
            .putString(K_BASE, base.trim())
            .putString(K_KEY, key.trim())
            .putString(K_MODEL, model.trim())
            .putString(K_PROXY, proxy.trim())
            .putString(K_CTX, ctxBudget.trim().filter { it.isDigit() })
            .putString(ModelIdentity.K_NAME, nickname.trim())
            .putString(ModelIdentity.K_AVATAR, clipCodePoints(avatarText.trim(), 2))
            .apply()
        saved = "已保存"
    }

    if (saved.isNotEmpty()) {
        Text(
            text = saved,
            modifier = Modifier.padding(top = t.s2),
            color = t.colors.onBgMuted,
            fontSize = t.type.caption,
        )
    }

    if (error.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { error = "" },
            title = { Text("拉取失败") },
            text = { Text(error) },
            confirmButton = { TextButton(onClick = { error = "" }) { Text("好") } },
        )
    }
}

/**
 * 模型字段：可以手输，也可以点右侧 ↻ 拉列表后从下拉里挑。
 *
 * <p>下拉直接挂在输入框下面（而不是弹对话框）：选择就是改这个字段的值，
 * 不会再出现「选完跑到别的输入框里」的情况。
 */
@Composable
private fun ModelField(
    value: String,
    onValueChange: (String) -> Unit,
    loading: Boolean,
    choices: List<String>,
    expanded: Boolean,
    onExpandChange: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onPick: (String) -> Unit,
) {
    val t = LocalDh.current
    Label("模型（model）")
    Box(Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(
                fontSize = t.type.body,
                color = t.colors.onBg,
            ),
            placeholder = { Text("点右侧 ↻ 拉取，或直接输入", color = t.colors.onBgHint) },
            trailingIcon = {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clickable(enabled = !loading, onClick = onRefresh),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (loading) "⋯" else "↻",
                        color = if (loading) t.colors.onBgHint else t.colors.accent,
                        fontSize = 20.sp,
                    )
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            shape = RoundedCornerShape(t.shape.md),
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { onExpandChange(false) },
            modifier = Modifier.heightIn(max = 320.dp),
        ) {
            choices.forEach { id ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = id,
                            color = if (id == value) t.colors.accent else t.colors.onBg,
                            fontSize = t.type.body,
                        )
                    },
                    onClick = { onPick(id) },
                )
            }
        }
    }
}

private fun clipCodePoints(s: String, max: Int): String {
    if (s.isEmpty()) return ""
    val count = s.codePointCount(0, s.length)
    return if (count <= max) s else s.substring(0, s.offsetByCodePoints(0, max))
}

// ---------------- 外观 ----------------

@Composable
private fun AppearanceSection(activity: Activity, appearance: Appearance) {
    val t = LocalDh.current

    Section("主题") {
        Label("深浅模式")
        ChipRow(
            options = listOf("跟随系统", "浅色", "深色"),
            selectedIndex = appearance.nightMode,
        ) { index ->
            appearance.selectNightMode(index)
            applyNightMode(activity, index)
        }
        if (!canForceNightMode()) {
            Note("Android 12 以下由系统决定深浅色，应用内只能跟随。")
        }

        Label("强调色 · 按钮、选中态和你自己的气泡")
        Row(
            Modifier
                .fillMaxWidth()
                .padding(bottom = t.s1),
            horizontalArrangement = Arrangement.spacedBy(t.s2),
        ) {
            ACCENT_NAMES.forEachIndexed { index, name ->
                val selected = appearance.accentIndex == index
                val color = accentColor(index, t.colors.night)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 44.dp)
                        .background(
                            color.copy(alpha = if (selected) 1f else 0.35f),
                            RoundedCornerShape(t.shape.pill),
                        )
                        .clickable { appearance.selectAccent(index) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = name,
                        color = contrastOn(color),
                        fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    )
                }
            }
        }
    }

    Section("形状与字号") {
        Label("圆角")
        ChipRow(RADIUS_NAMES, appearance.radiusLevel) { appearance.selectRadius(it) }

        Label("头像形状")
        ChipRow(SHAPE_NAMES, appearance.avatarShapeLevel) { appearance.selectAvatarShape(it) }

        Label("对话正文字号")
        ChipRow(TEXT_SIZE_NAMES, appearance.textSizeLevel()) {
            appearance.selectTextSize(TEXT_SIZES[it])
        }
    }

    Section("对话") {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(vertical = t.s1),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "思考过程默认展开",
                modifier = Modifier.weight(1f),
                color = t.colors.onBg,
                fontSize = t.type.body,
            )
            Switch(
                checked = appearance.reasoningOpen,
                onCheckedChange = { appearance.selectReasoning(it) },
            )
        }
        Note("关闭时推理内容折成一行「思考过程 · N 字」，点一下展开。")
    }
}

// ---------------- 诊断 ----------------

@Composable
private fun DiagSection(activity: Activity) {
    val t = LocalDh.current
    val prefs = remember {
        activity.getSharedPreferences(PREFS_LLM, Context.MODE_PRIVATE)
    }
    var base by remember {
        mutableStateOf(prefs.getString(K_BASE, "https://api.deepseek.com").orEmpty())
    }
    var running by remember { mutableStateOf(false) }
    var output by remember { mutableStateOf("") }

    Section("运行时状态") {
        Note("引擎 / 工具 / 权限一览，排查问题时先看这里。")
        Text(
            text = "打开运行时状态 ›",
            modifier = Modifier
                .fillMaxWidth()
                .clickable { MainActivity.start(activity) }
                .padding(vertical = t.s2),
            color = t.colors.accent,
            fontSize = t.type.body,
            fontWeight = FontWeight.Medium,
        )
    }

    Section("网络自检") {
        Note("按当前服务地址逐步探测：DNS → TCP → TLS → HTTP → 模型列表。")
        Field("服务地址", base, { base = it }, keyboardType = KeyboardType.Uri)
        Spacer(Modifier.height(t.s2))
        DhButton(if (running) "自检中…" else "开始自检", primary = true, enabled = !running) {
            if (base.isBlank()) return@DhButton
            running = true
            output = ""
            Thread({
                val result = try {
                    NetDiag.run(activity, base)
                } catch (x: Throwable) {
                    "[自检异常] $x"
                }
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    running = false
                    output = result
                }
            }, "net-diag").start()
        }
        if (output.isNotEmpty()) {
            Text(
                text = output,
                modifier = Modifier
                    .padding(top = t.s3)
                    .fillMaxWidth()
                    .background(t.colors.bg, RoundedCornerShape(t.shape.md))
                    .border(1.dp, t.colors.divider, RoundedCornerShape(t.shape.md))
                    .padding(t.s3),
                color = t.colors.onBgMuted,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                lineHeight = 17.sp,
            )
        }
    }
}

// ---------------- 导入 / 导出 ----------------

/**
 * 配置文件通过系统文件选择器读写（SAF），不落应用私有目录：
 * 导出走“新建文件”，导入走“打开文件”，用户自己选目录。
 *
 * <p>里面带 API Key，所以加密是可选项：留空密码就是明文，界面上先讲清楚风险。
 */
@Composable
private fun TransferSection(activity: Activity, appearance: Appearance) {
    val t = LocalDh.current
    val ctx = LocalContext.current
    val main = remember { Handler(Looper.getMainLooper()) }

    var askingExport by remember { mutableStateOf(false) }
    var askingPassword by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    // 已经封装好的文件内容，等系统选择器回来再写
    var pending by remember { mutableStateOf("") }
    // 已读进来的文件原文，等确认/解密后应用
    var incoming by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }

    fun applyImport(pwd: String) {
        val raw = incoming
        if (raw.isEmpty()) return
        busy = true
        Thread({
            val result = runCatching {
                ConfigTransfer.apply(ctx, ConfigTransfer.unseal(raw, pwd))
            }
            main.post {
                busy = false
                askingPassword = false
                result.onSuccess { what ->
                    incoming = ""
                    password = ""
                    // 外观是内存里的令牌，导入后当场重读，不用退出设置页
                    appearance.reload()
                    applyNightMode(activity, appearance.nightMode)
                    message = "已导入：$what（模型配置回到聊天页即生效）"
                }.onFailure {
                    message = it.message ?: "导入失败"
                }
            }
        }, "config-import").start()
    }

    val createDoc = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val text = pending
        pending = ""
        if (uri == null || text.isEmpty()) return@rememberLauncherForActivityResult
        runCatching {
            ctx.contentResolver.openOutputStream(uri)?.use {
                it.write(text.toByteArray(Charsets.UTF_8))
            } ?: error("打不开目标文件")
        }.onSuccess {
            message = "已导出"
        }.onFailure {
            message = "导出失败：${it.message ?: it}"
        }
    }

    val openDoc = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val text = runCatching {
            ctx.contentResolver.openInputStream(uri)?.use {
                String(it.readBytes(), Charsets.UTF_8)
            } ?: error("打不开所选文件")
        }.getOrElse {
            message = "读取失败：${it.message ?: it}"
            return@rememberLauncherForActivityResult
        }
        val encrypted = runCatching { ConfigTransfer.isEncrypted(text) }.getOrElse {
            message = it.message ?: "不是本应用的配置文件"
            return@rememberLauncherForActivityResult
        }
        incoming = text
        password = ""
        if (encrypted) {
            askingPassword = true
        } else {
            applyImport("")
        }
    }

    fun startExport(pwd: String) {
        busy = true
        Thread({
            val result = runCatching {
                ConfigTransfer.sealedFile(ConfigTransfer.collect(ctx), pwd)
            }
            main.post {
                busy = false
                askingExport = false
                password = ""
                result.onSuccess { text ->
                    pending = text
                    runCatching { createDoc.launch(configFileName()) }.onFailure {
                        pending = ""
                        message = "这台设备没有文件选择器：${it.message ?: it}"
                    }
                }.onFailure {
                    message = "导出失败：${it.message ?: it}"
                }
            }
        }, "config-export").start()
    }

    Section("导出") {
        Note(
            "文件里是模型服务地址、API Key、代理和 MCP 服务器（含请求头）等配置。" +
                "设密码会用 AES-256-GCM（PBKDF2-SHA256 派生）加密，导入时要输同一个密码；" +
                "留空则不加密，能拿到文件的人就能看到这些内容。",
        )
        DhButton("导出到文件…", primary = false, enabled = !busy) {
            password = ""
            askingExport = true
        }
    }

    Section("导入") {
        Note(
            "会覆盖文件里出现的那些项（模型、外观、MCP 服务器），没提到的保持不动。" +
                "MCP 密钥不进文件——它只存在本机 Keystore 里，导入后要在 MCP 页面重新填一次。",
        )
        DhButton(if (busy) "处理中…" else "从文件导入…", primary = false, enabled = !busy) {
            runCatching { openDoc.launch(arrayOf("*/*")) }.onFailure {
                message = "这台设备没有文件选择器：${it.message ?: it}"
            }
        }
    }

    if (message.isNotEmpty()) {
        Spacer(Modifier.height(t.s2))
        Note(message)
    }

    if (askingExport) {
        AlertDialog(
            onDismissRequest = { askingExport = false },
            title = { Text("导出配置") },
            text = {
                Column {
                    Text(
                        text = "密码留空＝明文保存。",
                        color = t.colors.onBgMuted,
                        fontSize = t.type.caption,
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = t.s2),
                        singleLine = true,
                        label = { Text("密码（至少 6 位，可留空）") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done,
                        ),
                        shape = RoundedCornerShape(t.shape.md),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { startExport(password) }) {
                    Text(if (password.isEmpty()) "明文导出" else "加密导出")
                }
            },
            dismissButton = {
                TextButton(onClick = { askingExport = false }) { Text("取消") }
            },
        )
    }

    if (askingPassword) {
        AlertDialog(
            onDismissRequest = { askingPassword = false; incoming = "" },
            title = { Text("这个文件已加密") },
            text = {
                Column {
                    Text(
                        text = "输入导出时设的密码。",
                        color = t.colors.onBgMuted,
                        fontSize = t.type.caption,
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = t.s2),
                        singleLine = true,
                        label = { Text("密码") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done,
                        ),
                        shape = RoundedCornerShape(t.shape.md),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { applyImport(password) }, enabled = !busy) {
                    Text(if (busy) "解密中…" else "解密导入")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    askingPassword = false
                    incoming = ""
                    password = ""
                }) { Text("取消") }
            },
        )
    }
}

private fun configFileName(): String {
    val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
    return "droidharness-config-$stamp.json"
}

// ---------------- 关于 ----------------

@Composable
private fun AboutSection(onShowLicenses: () -> Unit) {
    val t = LocalDh.current
    val ctx = LocalContext.current

    Section("版本") {
        Note(versionLine(ctx))
        Note("许可证：${About.LICENSE}（本应用）。协议文档 CC BY 4.0 · " +
            "插件 SDK Apache-2.0 · 官方插件 MIT。")
        Note("第三方：QuickJS-ng（MIT）。")
        Note("源码：${About.SOURCE_URL}")
    }

    Spacer(Modifier.height(t.s3))
    DhButton("查看许可证与第三方声明", primary = false, onClick = onShowLicenses)
    Spacer(Modifier.height(t.s2))
    DhButton("打开运行时状态", primary = false) { MainActivity.start(ctx) }
}

private fun versionLine(ctx: Context): String = try {
    val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
    val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
    "Droid Harness v${info.versionName}（build $code）"
} catch (e: Exception) {
    "Droid Harness"
}
