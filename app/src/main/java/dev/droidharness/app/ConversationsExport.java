package dev.droidharness.app;

import android.content.Context;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 会话导出：**Markdown**。
 *
 * <p>为什么不发明 JSON schema：聊天记录没有跨产品的正式交换标准（各家导出的 JSON
 * 结构互不兼容），能保证「任何编辑器、笔记软件、Git 仓库都读得懂」的只有纯文本。
 * 纯文本里有通用语义的只有 Markdown（标题 / 引用 / 分隔线），所以导出 .md，
 * 每段内容都是原文照抄，不转义、不改写——导出的东西和界面上看到的一致。
 *
 * <p>文件里只有用户输入与助手输出（思考过程、工具调用摘要），**不含** API Key、
 * 请求头、MCP 密钥这类配置。工具调用的完整参数与结果不落文件，只留一行摘要。
 */
final class ConversationsExport {

    private ConversationsExport() {
    }

    static String markdown(Context ctx, List<String> ids) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Droid Harness 会话\n\n");
        sb.append("- 导出时间：").append(stamp(System.currentTimeMillis())).append('\n');
        sb.append("- 会话数：").append(ids.size()).append('\n');
        sb.append("- 说明：工具调用只保留摘要；API Key 等配置不在导出内容里。\n");

        for (String id : ids) {
            Conversations.Conversation conv = Conversations.load(ctx, id);
            sb.append("\n---\n\n");
            sb.append("## ").append(titleOf(conv)).append("\n\n");
            sb.append("- 会话 ID：`").append(conv.id).append("`\n");
            sb.append("- 更新时间：").append(stamp(conv.updatedAt)).append("\n\n");
            appendBody(sb, conv);
        }
        return sb.toString();
    }

    /** 单会话导出时的建议文件名；多会话给一个带日期的通用名。 */
    static String fileName(Context ctx, List<String> ids) {
        if (ids.size() == 1) {
            String title = titleOf(Conversations.load(ctx, ids.get(0)));
            String safe = title.replaceAll("[\\\\/:*?\"<>|\\s]+", "-");
            if (safe.length() > 40) {
                safe = safe.substring(0, 40);
            }
            if (!safe.isEmpty()) {
                return safe + ".md";
            }
        }
        return "droidharness-chats-"
                + new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date())
                + ".md";
    }

    // ---------------- 渲染 ----------------

    private static void appendBody(StringBuilder sb, Conversations.Conversation conv) {
        boolean botOpen = false;
        for (Conversations.Item item : conv.items) {
            switch (item.kind) {
                case Conversations.KIND_USER -> {
                    botOpen = false;
                    sb.append("### 你\n\n").append(item.text.trim()).append("\n\n");
                }
                case Conversations.KIND_ASSISTANT -> {
                    botOpen = openBot(sb, botOpen);
                    sb.append(item.text.trim()).append("\n\n");
                }
                case Conversations.KIND_REASONING -> {
                    botOpen = openBot(sb, botOpen);
                    sb.append("> **思考过程**\n>\n").append(quote(item.text)).append("\n\n");
                }
                case Conversations.KIND_TOOL -> {
                    botOpen = openBot(sb, botOpen);
                    sb.append("> **工具调用** · ").append(toolLine(item.text)).append("\n\n");
                }
                default -> {
                    botOpen = openBot(sb, botOpen);
                    sb.append("> ").append(oneLine(item.text)).append("\n\n");
                }
            }
        }
    }

    private static boolean openBot(StringBuilder sb, boolean already) {
        if (!already) {
            sb.append("### 助手\n\n");
        }
        return true;
    }

    private static String toolLine(String text) {
        ToolBlocks.Block block = ToolBlocks.decode(text);
        if (block == null) {
            return oneLine(text);
        }
        return block.summary;
    }

    /** 引用块：每行都要带 {@code >}，否则只有第一行在引用里。 */
    private static String quote(String text) {
        StringBuilder out = new StringBuilder();
        for (String line : text.split("\n", -1)) {
            out.append("> ").append(line).append('\n');
        }
        // 去掉最后多出来的换行，避免出现空引用行
        if (out.length() > 0 && out.charAt(out.length() - 1) == '\n') {
            out.setLength(out.length() - 1);
        }
        return out.toString();
    }

    private static String oneLine(String text) {
        String t = text.replace('\n', ' ').trim();
        return t.length() > 160 ? t.substring(0, 160) + "…" : t;
    }

    private static String titleOf(Conversations.Conversation conv) {
        if (conv.title != null && !conv.title.trim().isEmpty()) {
            return conv.title.trim();
        }
        for (Conversations.Item item : conv.items) {
            if (Conversations.KIND_USER.equals(item.kind)) {
                return oneLine(item.text);
            }
        }
        return "未命名会话";
    }

    private static String stamp(long millis) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                .format(new Date(millis));
    }
}
