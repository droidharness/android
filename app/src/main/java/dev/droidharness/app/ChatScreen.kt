package dev.droidharness.app

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import dev.droidharness.core.agent.AgentLoop
import dev.droidharness.core.agent.LlmClient
import dev.droidharness.core.agent.OpenAiCompatClient
import dev.droidharness.core.agent.ToolCall
import dev.droidharness.core.audit.InMemoryAuditSink
import dev.droidharness.core.capability.GrantStore
import dev.droidharness.core.capability.RunContext
import dev.droidharness.core.error.ErrorCode
import dev.droidharness.core.error.PlatformException
import kotlinx.coroutines.launch

/** 一条消息。expanded 给可折叠块用：思考过程、工具调用。 */
class ChatMessage(val id: Long, val kind: String, val text: String, expanded: Boolean) {
    var expanded by mutableStateOf(expanded)
}

/**
 * 对话页的状态与副作用。
 *
 * <p>UI 是纯 Compose 的，但对话/落盘/LLM 调用仍然是原来那些 Java 类——
 * 这里只做三件事：维护消息列表（Compose 状态）、把回复绑定到发起时的会话、
 * 把后台线程的回调切回主线程。
 */
class ChatController(private val context: Context, private val appearance: Appearance) {

    companion object {
        private const val PREFS = "llm"
        private const val K_BASE = "base_url"
        private const val K_KEY = "api_key"
        private const val K_MODEL = "model"
        private const val K_PROXY = "proxy"
        /** 上下文预算（字符）。没设置过就用 core 的默认值。 */
        private const val K_CTX = "ctx_chars"

        /**
         * 系统提示词。**必须和沙箱的真实能力一致**：写大了模型就会去 fetch / 读文件，
         * 然后拿一个 ReferenceError 回来，用户看到的是"这助手连抓网页都不会还嘴硬"。
         */
        private const val SYSTEM_PROMPT =
            "你是运行在 Android 本地设备上的助手。回答用中文，简洁、准确；不确定就直说。\n\n" +
                "可用工具（只能通过这些，不要假设还有别的能力）：\n" +
                "1) device_info：读本机信息（型号、Android 版本、ABI、uid 等）。\n" +
                "2) fs_list(path)：列**应用私有目录**下的文件，不是整个文件系统。\n" +
                "3) run_javascript(code)：在设备上的 QuickJS 沙箱里跑一段 JS，必须 return 结果。\n" +
                "   沙箱里只有纯计算能力（数学、字符串、数组、JSON 等），另外可调 " +
                "host.call(name, argsJson) 去调上面这些本机工具。\n" +
                "   沙箱**没有**网络（fetch / XMLHttpRequest 不存在）、没有定时器、没有 console、" +
                "没有 require / 模块、没有文件系统 API、也不能访问浏览器 DOM。\n\n" +
                "所以：算术、格式转换、JSON 处理这类纯计算，用 run_javascript 直接算；\n" +
                "抓网页、调远程 API、下载文件这类需要联网的事，这里做不到——直接告诉用户做不到，" +
                "不要假装调用，也不要编造结果。"
    }

    val messages = mutableStateListOf<ChatMessage>()

    var title by mutableStateOf("")
        private set
    var busy by mutableStateOf(false)
        private set
    var identity by mutableStateOf(ModelIdentity.load(context))
        private set
    var convId by mutableStateOf("")
        private set
    /** 没配置模型时弹出的提示。 */
    var needConfig by mutableStateOf(false)

    var historyVersion by mutableIntStateOf(0)
        private set

    private var current: Conversations.Conversation? = null
    private var runningConv: Conversations.Conversation? = null
    private var seq = 0L
    private val main = Handler(Looper.getMainLooper())
    private var plugins: List<Plugins.LocalPlugin> = Plugins.installed(context)

    /** 设置里装/卸了插件，回对话页时重读一遍，工具清单跟着变。 */
    fun refreshPlugins() {
        plugins = Plugins.installed(context)
    }
    private val prefsUi = context.getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE)

    /** 当前会话是否已经有标题（用于让抽屉里的历史列表及时出现新会话）。 */
    private var titled = false

    init {
        // 恢复上次打开的会话。返回前台、换主题导致的 Activity 重建都走这里，
        // 否则每次进来都是一个空会话，看着像「历史丢了」。
        val last = prefsUi.getString(K_LAST_CONV, "").orEmpty()
        if (last.isNotEmpty() && convFileExists(last)) open(last) else startNew()
    }

    private fun convFileExists(id: String): Boolean =
        java.io.File(context.filesDir, "conversations/$id.json").isFile

    private fun rememberCurrent() {
        prefsUi.edit().putString(K_LAST_CONV, convId).apply()
    }

    fun refreshIdentity() {
        identity = ModelIdentity.load(context)
    }

    fun history(): List<Conversations.Meta> = Conversations.list(context)

    /** 让抽屉里的历史列表重读一遍（落盘后、或每次打开抽屉时）。 */
    fun reloadHistory() {
        historyVersion++
    }

    fun startNew() {
        if (runningConv != null) return
        val conv = Conversations.Conversation(Conversations.newId())
        current = conv
        convId = conv.id
        title = ""
        titled = false
        messages.clear()
        rememberCurrent()
    }

    fun open(id: String) {
        val conv = Conversations.load(context, id)
        current = conv
        convId = conv.id
        title = conv.title
        titled = conv.title.isNotEmpty()
        messages.clear()
        for (item in conv.items) {
            messages.add(ChatMessage(nextId(), item.kind, item.text, expandedFor(item.kind)))
        }
        rememberCurrent()
    }

    fun rename(id: String, name: String) {
        Conversations.rename(context, id, name)
        if (convId == id) title = name.trim()
        historyVersion++
    }

    fun delete(id: String) {
        Conversations.delete(context, id)
        if (convId == id) startNew()
        historyVersion++
    }

    /** 批量删除。删到当前会话就换一个新的，免得界面停在一个不存在的会话上。 */
    fun deleteMany(ids: List<String>) {
        for (id in ids) Conversations.delete(context, id)
        if (ids.contains(convId)) startNew()
        historyVersion++
    }

    /** 导出成 Markdown 文本。读文件在调用线程上跑，界面自己切后台。 */
    fun exportMarkdown(ids: List<String>): String = ConversationsExport.markdown(context, ids)

    fun exportFileName(ids: List<String>): String = ConversationsExport.fileName(context, ids)

    /** 发送：整轮请求绑定到发起时的会话，切走也不会串台。 */
    fun send(text: String) {
        val body = text.trim()
        if (body.isEmpty() || busy) return
        val conv = current ?: return

        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val base = prefs.getString(K_BASE, "").orEmpty()
        val key = prefs.getString(K_KEY, "").orEmpty()
        val model = prefs.getString(K_MODEL, "").orEmpty()
        val proxy = prefs.getString(K_PROXY, "").orEmpty()
        val budget = prefs.getString(K_CTX, "").orEmpty().toIntOrNull()
            ?: dev.droidharness.core.agent.Transcript.DEFAULT_MAX_CHARS
        if (base.isBlank() || model.isBlank()) {
            needConfig = true
            return
        }

        fire(conv, Conversations.KIND_USER, body)
        busy = true
        runningConv = conv

        Thread({
            val client: LlmClient = OpenAiCompatClient(base, key, model, proxy)
            val tools = AgentTools(plugins, McpTools(context, McpSecrets(context)))
            val loop = AgentLoop(client, tools, tools.specs(), 6, InMemoryAuditSink())
            val ctx = RunContext("run-" + System.currentTimeMillis(), "agent/chat",
                "quickjs", GrantStore())
            try {
                loop.run(SYSTEM_PROMPT, conv.transcript, body, budget, ctx, object : AgentLoop.Listener {
                    override fun onStep(step: Int, maxSteps: Int) = Unit

                    override fun onToolCall(call: ToolCall, resultJson: String) {
                        fire(
                            conv,
                            Conversations.KIND_TOOL,
                            ToolBlocks.encode(call.name(), call.argumentsJson(), resultJson),
                        )
                    }

                    override fun onReasoning(text: String) {
                        fire(conv, Conversations.KIND_REASONING, text)
                    }

                    override fun onAssistant(reply: String) {
                        fire(conv, Conversations.KIND_ASSISTANT, reply)
                    }
                })
            } catch (e: PlatformException) {
                fire(conv, Conversations.KIND_LOG,
                    "[${e.code().code()}] ${e.code().userText()}\n${e.detail()}")
            } catch (t: Throwable) {
                fire(conv, Conversations.KIND_LOG, "[异常] $t")
            } finally {
                main.post {
                    runningConv = null
                    busy = false
                }
            }
        }, "agent-loop").start()
    }

    private fun fire(conv: Conversations.Conversation, kind: String, text: String) {
        if (text.isBlank()) return
        conv.add(kind, text)
        conv.ensureTitle()
        val justTitled = !titled && conv.title.isNotEmpty()
        if (justTitled) titled = true
        // 落盘完成后再刷新历史列表：先刷会读到还没写出来的旧文件
        Conversations.saveAsync(context, conv) {
            if (justTitled) main.post { historyVersion++ }
        }
        if (conv !== current) return
        main.post {
            messages.add(ChatMessage(nextId(), kind, text, expandedFor(kind)))
            title = conv.title
        }
    }

    /** 思考过程跟随设置默认展开；工具调用一律先收起，只留一行摘要。 */
    private fun expandedFor(kind: String): Boolean =
        kind == Conversations.KIND_REASONING && appearance.reasoningOpen

    private fun nextId(): Long = ++seq
}

@Composable
fun ChatScreen(
    activity: Activity,
    appearance: Appearance,
    controller: ChatController,
    onOpenSettings: () -> Unit,
) {
    val t = LocalDh.current
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current

    // 抽屉打开时收起键盘（否则输入法会盖住抽屉底部），顺便重读历史列表
    LaunchedEffect(drawer.currentValue) {
        if (drawer.currentValue == DrawerValue.Open) {
            keyboard?.hide()
            controller.reloadHistory()
        }
    }

    ModalNavigationDrawer(
        drawerState = drawer,
        scrimColor = t.colors.scrim,
        drawerContent = {
            DrawerContent(
                controller = controller,
                onOpenSettings = onOpenSettings,
                onClose = { scope.launch { drawer.close() } },
            )
        },
    ) {
        Scaffold(
            modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
            containerColor = t.colors.bg,
            contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
            topBar = {
                ChatTopBar(
                    title = controller.title.ifEmpty { "新对话" },
                    busy = controller.busy,
                    onMenu = { scope.launch { drawer.open() } },
                    onNew = { controller.startNew() },
                    onSettings = onOpenSettings,
                )
            },
            bottomBar = { Composer(controller) },
        ) { inner ->
            Box(Modifier.padding(inner)) {
                MessageList(controller)
            }
        }
    }

    if (controller.needConfig) {
        AlertDialog(
            onDismissRequest = { controller.needConfig = false },
            title = { Text("还没有选择模型") },
            text = { Text("先去设置里填好服务地址和模型，再回来聊天。") },
            confirmButton = {
                TextButton(onClick = {
                    controller.needConfig = false
                    onOpenSettings()
                }) { Text("去设置") }
            },
            dismissButton = {
                TextButton(onClick = { controller.needConfig = false }) { Text("稍后") }
            },
        )
    }
}

// ---------------- 顶栏 / 输入区 ----------------

@Composable
private fun ChatTopBar(
    title: String,
    busy: Boolean,
    onMenu: () -> Unit,
    onNew: () -> Unit,
    onSettings: () -> Unit,
) {
    val t = LocalDh.current
    Surface(color = t.colors.surface) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = t.s2, vertical = t.s1),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DhHamburger(onMenu)
                Text(
                    text = title,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = t.s1),
                    color = t.colors.onBg,
                    fontSize = t.type.title,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (busy) {
                    Text(
                        text = "回复中…",
                        color = t.colors.onBgHint,
                        fontSize = t.type.caption,
                        modifier = Modifier.padding(end = t.s1),
                    )
                }
                DhTextAction("＋", onNew)
                DhTextAction("设置", onSettings)
            }
            DhDivider()
        }
    }
}

@Composable
private fun Composer(controller: ChatController) {
    val t = LocalDh.current
    var draft by remember { mutableStateOf("") }

    Surface(color = t.colors.surface) {
        Column {
            DhDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = t.s2, vertical = t.s2),
                verticalAlignment = Alignment.Bottom,
            ) {
                TextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("发消息…", color = t.colors.onBgHint) },
                    maxLines = 5,
                    shape = RoundedCornerShape(t.shape.pill),
                    textStyle = androidx.compose.ui.text.TextStyle(
                        fontSize = t.type.body,
                        color = t.colors.onBg,
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = {
                        controller.send(draft)
                        draft = ""
                    }),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = t.colors.chipBg,
                        unfocusedContainerColor = t.colors.chipBg,
                        disabledContainerColor = t.colors.chipBg,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent,
                        cursorColor = t.colors.accent,
                    ),
                )
                Spacer(Modifier.width(t.s2))
                SendButton(
                    enabled = !controller.busy && draft.isNotBlank(),
                    onClick = {
                        controller.send(draft)
                        draft = ""
                    },
                )
            }
        }
    }
}

@Composable
private fun SendButton(enabled: Boolean, onClick: () -> Unit) {
    val t = LocalDh.current
    Box(
        modifier = Modifier
            .size(44.dp)
            .background(
                if (enabled) t.colors.accent else t.colors.accent.copy(alpha = 0.35f),
                CircleShape,
            )
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text("↑", color = t.colors.onAccent, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    }
}

// ---------------- 消息流 ----------------

/** 滚到底用的"无穷远"位移：超出边界后会被列表钳住，不会真的滚出范围。 */
private const val SCROLL_TO_END = 200_000f

/** 消息流按「轮次」聚合：用户一条一条，模型侧（思考 / 工具调用 / 回答）合成一轮。 */
private sealed interface ChatRow {
    val key: Long

    class User(val msg: ChatMessage) : ChatRow {
        override val key: Long get() = msg.id
    }

    class Bot(val parts: List<ChatMessage>) : ChatRow {
        override val key: Long get() = parts.first().id
    }
}

private fun groupRows(messages: List<ChatMessage>): List<ChatRow> {
    val rows = ArrayList<ChatRow>(messages.size)
    var bot: MutableList<ChatMessage>? = null

    fun flush() {
        bot?.let { rows += ChatRow.Bot(it) }
        bot = null
    }

    for (m in messages) {
        if (m.kind == Conversations.KIND_USER) {
            flush()
            rows += ChatRow.User(m)
        } else {
            val bucket = bot ?: ArrayList<ChatMessage>().also { bot = it }
            bucket += m
        }
    }
    flush()
    return rows
}

@Composable
private fun MessageList(controller: ChatController) {
    val t = LocalDh.current
    val state = rememberLazyListState()
    val rows = groupRows(controller.messages)

    // 列表可视高度。键盘弹出/收起时它会变矮变高。
    var viewportHeight by remember { mutableIntStateOf(0) }
    var anchoredHeight by remember { mutableIntStateOf(0) }

    // 新消息到达：滚到最后一轮。一轮可能比视口高，所以先对齐轮首再滚到底。
    LaunchedEffect(rows.size) {
        if (rows.isEmpty()) return@LaunchedEffect
        state.animateScrollToItem(rows.lastIndex)
        state.animateScrollBy(SCROLL_TO_END)
    }

    // 可视区变矮（键盘弹起）时重新贴底。只监听 rows.size 是不够的：键盘弹起时
    // 消息没变、滚动偏移也没变，但可视区变矮，最后一条就滑到输入条底下了——
    // 看起来像“输入法没把聊天框顶上去，而是盖住了”。
    // 变高（键盘收起）保持原位，否则会把正在翻旧消息的人强行拽回底部。
    LaunchedEffect(viewportHeight) {
        val now = viewportHeight
        if (now > 0 && now < anchoredHeight && rows.isNotEmpty()) {
            state.scrollToItem(rows.lastIndex)
            state.scrollBy(SCROLL_TO_END)
        }
        anchoredHeight = now
    }

    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { viewportHeight = it.height },
    ) {
        if (rows.isEmpty()) {
            DhEmptyState(
                letter = controller.identity.initial,
                color = Color(controller.identity.color),
                title = controller.identity.name,
                hint = "开始新的对话",
            )
        } else {
            LazyColumn(
                state = state,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = t.s3, vertical = t.s2),
                verticalArrangement = Arrangement.spacedBy(t.s1),
            ) {
                items(rows, key = { it.key }) { row ->
                    when (row) {
                        is ChatRow.User -> Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = t.s1),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            Bubble(
                                row.msg.text,
                                t.colors.bubbleUser,
                                t.colors.onBubbleUser,
                                tailAtStart = false,
                            )
                        }

                        is ChatRow.Bot -> BotTurn(row.parts, controller)
                    }
                }
            }
        }
    }
}

/**
 * 模型的一轮：头像与名字只出现一次，思考过程、工具调用、最终回答都排在它下面。
 * 之前每个块各自成行，思考块就"漂"在头像上面，看起来像别人说的话。
 */
@Composable
private fun BotTurn(parts: List<ChatMessage>, controller: ChatController) {
    val t = LocalDh.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = t.s1),
        verticalAlignment = Alignment.Top,
    ) {
        DhAvatar(
            letter = controller.identity.initial,
            color = Color(controller.identity.color),
            sizeDp = 30.dp,
            fontSize = 13.sp,
        )
        Spacer(Modifier.width(t.s2))
        Column {
            Text(
                text = controller.identity.name,
                modifier = Modifier.padding(start = 2.dp, bottom = 3.dp),
                color = t.colors.onBgMuted,
                fontSize = 11.sp,
            )
            parts.forEachIndexed { index, part ->
                if (index > 0) {
                    Spacer(Modifier.height(if (part.kind == Conversations.KIND_ASSISTANT) t.s2 else t.s1))
                }
                when (part.kind) {
                    Conversations.KIND_ASSISTANT -> Bubble(
                        part.text,
                        t.colors.bubbleBot,
                        t.colors.onBubbleBot,
                        tailAtStart = true,
                    )

                    Conversations.KIND_REASONING -> ReasoningBlock(part)
                    Conversations.KIND_TOOL -> ToolCallBlock(part)
                    else -> LogChip(part.text)
                }
            }
        }
    }
}

/** 工具调用 / 轮次这类非对话内容：小号灰块，跟在头像列里。 */
@Composable
private fun LogChip(text: String) {
    val t = LocalDh.current
    SelectionContainer {
        Text(
            text = text,
            modifier = Modifier
                .widthIn(max = 300.dp)
                .background(t.colors.bubbleSecondary, RoundedCornerShape(t.shape.xs))
                .padding(horizontal = t.s3, vertical = t.s2),
            color = t.colors.onBubbleSecondary,
            fontSize = (t.type.body.value - 2).sp,
        )
    }
}

@Composable
private fun Bubble(text: String, bg: Color, fg: Color, tailAtStart: Boolean) {
    val t = LocalDh.current
    val shape = if (tailAtStart) {
        RoundedCornerShape(t.shape.xs, t.shape.lg, t.shape.lg, t.shape.lg)
    } else {
        RoundedCornerShape(t.shape.lg, t.shape.xs, t.shape.lg, t.shape.lg)
    }
    SelectionContainer {
        Text(
            text = text,
            modifier = Modifier
                .widthIn(max = 300.dp)
                .background(bg, shape)
                .padding(horizontal = t.s3, vertical = t.s2),
            color = fg,
            fontSize = t.type.body,
            lineHeight = (t.type.body.value * 1.35f).sp,
        )
    }
}

@Composable
private fun ReasoningBlock(msg: ChatMessage) {
    val t = LocalDh.current
    Column {
        Text(
            text = (if (msg.expanded) "▾" else "▸") + " 思考过程 · ${msg.text.length} 字",
            modifier = Modifier
                .background(t.colors.chipBg, RoundedCornerShape(t.shape.xs))
                .clickable { msg.expanded = !msg.expanded }
                .padding(horizontal = t.s3, vertical = t.s2),
            color = t.colors.onBgMuted,
            fontSize = t.type.caption,
        )
        if (msg.expanded) {
            SelectionContainer {
                Text(
                    text = msg.text,
                    modifier = Modifier
                        .padding(top = t.s1)
                        .widthIn(max = 320.dp)
                        .background(t.colors.bubbleSecondary, RoundedCornerShape(t.shape.md))
                        .padding(horizontal = t.s3, vertical = t.s2),
                    color = t.colors.onBubbleSecondary,
                    fontSize = (t.type.body.value - 1).sp,
                    lineHeight = (t.type.body.value * 1.3f).sp,
                )
            }
        }
    }
}

/**
 * 工具调用：默认只占一行（工具名 + 参数摘要 + 结果大小），点开才看完整参数与结果。
 * 失败时用 danger 色并把错误码放进摘要，不用展开也能看出这步挂了。
 */
@Composable
private fun ToolCallBlock(msg: ChatMessage) {
    val t = LocalDh.current
    val block = remember(msg.text) { ToolBlocks.decode(msg.text) }
    if (block == null) {
        LogChip(msg.text)
        return
    }

    Column {
        Text(
            text = (if (msg.expanded) "▾ " else "▸ ") + block.summary,
            modifier = Modifier
                .widthIn(max = 320.dp)
                .background(t.colors.chipBg, RoundedCornerShape(t.shape.xs))
                .clickable { msg.expanded = !msg.expanded }
                .padding(horizontal = t.s3, vertical = t.s2),
            color = if (block.ok) t.colors.onBgMuted else t.colors.danger,
            fontSize = t.type.caption,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (msg.expanded) {
            ToolPart("参数", block.args)
            if (block.result.isNotEmpty()) {
                Spacer(Modifier.height(t.s1))
                ToolPart("结果", block.result)
            }
        }
    }
}

@Composable
private fun ToolPart(label: String, text: String) {
    val t = LocalDh.current
    Column(modifier = Modifier.padding(top = t.s1)) {
        Text(label, color = t.colors.onBgMuted, fontSize = t.type.caption)
        SelectionContainer {
            Text(
                text = text,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .widthIn(max = 320.dp)
                    .background(t.colors.bubbleSecondary, RoundedCornerShape(t.shape.md))
                    .padding(horizontal = t.s3, vertical = t.s2),
                color = t.colors.onBubbleSecondary,
                fontSize = (t.type.body.value - 2).sp,
                fontFamily = FontFamily.Monospace,
                lineHeight = (t.type.body.value * 1.25f).sp,
            )
        }
    }
}

// ---------------- 抽屉 ----------------

@Composable
private fun DrawerContent(
    controller: ChatController,
    onOpenSettings: () -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalDh.current
    val context = LocalContext.current
    val main = remember { Handler(Looper.getMainLooper()) }
    var renameTarget by remember { mutableStateOf<Conversations.Meta?>(null) }
    var deleteTarget by remember { mutableStateOf<Conversations.Meta?>(null) }

    // 多选：批量导出 / 批量删除
    var selecting by remember { mutableStateOf(false) }
    val selected = remember { mutableStateListOf<String>() }
    var exporting by remember { mutableStateOf(false) }
    var pendingText by remember { mutableStateOf("") }
    var askDelete by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }

    val history = remember(controller.historyVersion) { controller.history() }

    // 导出走系统"新建文件"，用户自己选目录；Markdown 是唯一跨工具都能读的通用文本格式。
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown"),
    ) { uri ->
        val text = pendingText
        pendingText = ""
        if (uri == null || text.isEmpty()) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openOutputStream(uri)?.use {
                it.write(text.toByteArray(Charsets.UTF_8))
            } ?: error("打不开目标文件")
        }.onSuccess {
            message = "已导出 ${selected.size} 个会话"
            selecting = false
            selected.clear()
        }.onFailure {
            message = "导出失败：${it.message ?: it}"
        }
    }

    fun startExport() {
        if (selected.isEmpty()) return
        val ids = selected.toList()
        exporting = true
        Thread({
            val text = runCatching { controller.exportMarkdown(ids) }
            val name = controller.exportFileName(ids)
            main.post {
                exporting = false
                text.onSuccess {
                    pendingText = it
                    runCatching { exportLauncher.launch(name) }.onFailure { e ->
                        pendingText = ""
                        message = "这台设备没有文件选择器：${e.message ?: e}"
                    }
                }.onFailure { message = "导出失败：${it.message ?: it}" }
            }
        }, "conv-export").start()
    }

    ModalDrawerSheet(
        drawerContainerColor = t.colors.bg,
        drawerShape = RoundedCornerShape(topEnd = t.shape.lg, bottomEnd = t.shape.lg),
    ) {
        Column(
            Modifier
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(t.s4),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (selecting) "已选 ${selected.size}" else "会话",
                    modifier = Modifier.weight(1f),
                    color = t.colors.onBg,
                    fontSize = t.type.title,
                    fontWeight = FontWeight.Bold,
                )
                if (selecting) {
                    DhTextAction(if (selected.size == history.size) "取消全选" else "全选") {
                        if (selected.size == history.size) {
                            selected.clear()
                        } else {
                            selected.clear()
                            selected.addAll(history.map { it.id })
                        }
                    }
                    DhTextAction("完成") {
                        selecting = false
                        selected.clear()
                    }
                } else if (history.isNotEmpty()) {
                    DhTextAction("选择") { selecting = true }
                }
            }
            Spacer(Modifier.width(t.s2))
            DhButton("＋ 新对话", primary = true, onClick = {
                selecting = false
                selected.clear()
                controller.startNew()
                onClose()
            })
            Spacer(Modifier.width(t.s2))

            if (history.isEmpty()) {
                Text(
                    text = "还没有历史会话",
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .padding(vertical = t.s3),
                    color = t.colors.onBgHint,
                    fontSize = t.type.section,
                )
            } else {
                val listState = rememberLazyListState()
                // 新会话会插到最前面（按更新时间倒序）。LazyColumn 默认按 key 保持滚动
                // 锚点，会把刚插入的会话留在视口上方——看起来就像"刚发的会话不见了"。
                // 所以列表顶部一变就回到顶部。
                LaunchedEffect(history.firstOrNull()?.id) {
                    listState.scrollToItem(0)
                }
                LazyColumn(state = listState, modifier = Modifier.weight(1f)) {
                    items(history, key = { it.id }) { meta ->
                        HistoryRow(
                            meta = meta,
                            active = meta.id == controller.convId,
                            selecting = selecting,
                            checked = selected.contains(meta.id),
                            onOpen = {
                                controller.open(meta.id)
                                onClose()
                            },
                            onToggle = {
                                if (!selected.remove(meta.id)) selected.add(meta.id)
                            },
                            onRename = { renameTarget = meta },
                            onDelete = { deleteTarget = meta },
                        )
                    }
                }
            }

            if (message.isNotEmpty()) {
                Text(
                    text = message,
                    modifier = Modifier.fillMaxWidth().padding(bottom = t.s2),
                    color = t.colors.onBgMuted,
                    fontSize = t.type.caption,
                )
            }

            DhDivider()
            if (selecting) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = t.s2),
                    horizontalArrangement = Arrangement.spacedBy(t.s2),
                ) {
                    Box(Modifier.weight(1f)) {
                        DhButton(
                            text = if (exporting) "导出中…" else "导出所选",
                            primary = true,
                            enabled = selected.isNotEmpty() && !exporting,
                            onClick = { startExport() },
                        )
                    }
                    Box(Modifier.weight(1f)) {
                        DhButton(
                            text = "删除",
                            primary = false,
                            enabled = selected.isNotEmpty() && !exporting,
                            onClick = { askDelete = true },
                        )
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    DhTextAction("权限", onClick = {
                        Permissions.requestAll(context as Activity, 100)
                        Permissions.openSpecialSettings(context)
                        onClose()
                    })
                    DhTextAction("设置", onClick = {
                        onOpenSettings()
                        onClose()
                    })
                }
            }
        }
    }

    renameTarget?.let { meta ->
        RenameDialog(
            initial = meta.title,
            onDismiss = { renameTarget = null },
            onConfirm = { name ->
                controller.rename(meta.id, name)
                renameTarget = null
            },
        )
    }

    deleteTarget?.let { meta ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除会话") },
            text = { Text(meta.title.ifEmpty { "（未命名会话）" }) },
            confirmButton = {
                TextButton(onClick = {
                    controller.delete(meta.id)
                    deleteTarget = null
                }) { Text("删除", color = t.colors.danger) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("取消") }
            },
        )
    }
    if (askDelete) {
        AlertDialog(
            onDismissRequest = { askDelete = false },
            title = { Text("删除 ${selected.size} 个会话") },
            text = { Text("删除后不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    controller.deleteMany(selected.toList())
                    askDelete = false
                    selecting = false
                    selected.clear()
                    message = ""
                }) { Text("删除", color = t.colors.danger) }
            },
            dismissButton = {
                TextButton(onClick = { askDelete = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun HistoryRow(
    meta: Conversations.Meta,
    active: Boolean,
    selecting: Boolean,
    checked: Boolean,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    val t = LocalDh.current
    var menu by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 当前会话指示条：单独占一条竖线，不压在标题上
        Box(
            Modifier
                .width(3.dp)
                .height(24.dp)
                .background(
                    if (active) t.colors.accent else Color.Transparent,
                    CircleShape,
                ),
        )
        DhListRow(
            modifier = Modifier.weight(1f),
            title = meta.title.ifEmpty { "（未命名会话）" },
            subtitle = meta.time(),
            onClick = { if (selecting) onToggle() else onOpen() },
            trailing = {
                if (selecting) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clickable { onToggle() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (checked) "✓" else "○",
                            color = if (checked) t.colors.accent else t.colors.onBgHint,
                            fontSize = 18.sp,
                        )
                    }
                } else {
                    Box {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clickable { menu = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("⋯", color = t.colors.onBgMuted, fontSize = 18.sp)
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("重命名") }, onClick = {
                                menu = false
                                onRename()
                            })
                            DropdownMenuItem(text = { Text("删除") }, onClick = {
                                menu = false
                                onDelete()
                            })
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun RenameDialog(initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var value by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("重命名会话") },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(value.trim()) }) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
        properties = DialogProperties(),
    )
}
