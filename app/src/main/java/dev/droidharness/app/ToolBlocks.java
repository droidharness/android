package dev.droidharness.app;

import java.util.Map;

import dev.droidharness.core.json.Json;

/**
 * 工具调用块的存与显。
 *
 * <p>一次工具调用在会话里只占一条 {@link Conversations#KIND_TOOL}：text 是
 * {@code {"name":…,"args":…,"result":…}}。界面默认只画一行摘要，点开才看得到
 * 完整参数与结果——之前把 args/result 全文直接铺进对话，长结果会把整屏占满。
 */
public final class ToolBlocks {

    /** 摘要里参数最多显示多少个字符。 */
    private static final int SUMMARY_ARGS = 40;

    private ToolBlocks() {
    }

    public static final class Block {
        public final String name;
        public final String args;
        public final String result;
        /** 工具自己报的 ok=false 才算失败；结果不是 JSON 就当成功。 */
        public final boolean ok;
        /** 失败时的错误码或摘要，成功为空串。 */
        public final String error;
        /** 折叠状态下显示的那一行。 */
        public final String summary;

        Block(String name, String args, String result, boolean ok, String error) {
            this.name = name;
            this.args = args;
            this.result = result;
            this.ok = ok;
            this.error = error;
            this.summary = summarize(name, args, result, ok, error);
        }

        /** 展开后要显示的总字数，用来给用户一个"有多大"的预期。 */
        public int chars() {
            return args.length() + result.length();
        }
    }

    public static String encode(String name, String args, String result) {
        return Json.write(Json.obj(
                "name", name == null ? "" : name,
                "args", args == null ? "" : args,
                "result", result == null ? "" : result));
    }

    /** 解不出来（旧会话的纯文本日志）返回 null，调用方按普通日志渲染。 */
    public static Block decode(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        Object parsed;
        try {
            parsed = Json.parse(text);
        } catch (RuntimeException e) {
            return null;
        }
        if (!(parsed instanceof Map<?, ?> m)) {
            return null;
        }
        Object name = m.get("name");
        Object args = m.get("args");
        Object result = m.get("result");
        if (!(name instanceof String) || !(args instanceof String) || !(result instanceof String)) {
            return null;
        }
        String body = (String) result;
        String error = errorOf(body);
        return new Block((String) name, (String) args, body, error.isEmpty(), error);
    }

    private static String summarize(String name, String args, String result, boolean ok, String error) {
        StringBuilder sb = new StringBuilder();
        if (!ok) {
            sb.append("✗ ");
        }
        sb.append(name);
        String brief = oneLine(args, SUMMARY_ARGS);
        if (brief.equals("{}") || brief.equals("[]")) {
            brief = ""; // 无参数时不必占位
        }
        if (!brief.isEmpty()) {
            sb.append('(').append(brief).append(')');
        }
        sb.append(" · ").append(result == null ? 0 : result.length()).append(" 字");
        if (!error.isEmpty()) {
            sb.append(" · ").append(error);
        }
        return sb.toString();
    }

    /** 失败判定：{"ok":false,…} 或有 "error" 字段。顺带取错误码。 */
    private static String errorOf(String result) {
        if (result == null || result.isEmpty()) {
            return "";
        }
        try {
            Object parsed = Json.parse(result);
            if (parsed instanceof Map<?, ?> m) {
                Object okValue = m.get("ok");
                boolean failed = Boolean.FALSE.equals(okValue) || m.get("error") != null;
                if (!failed) {
                    return "";
                }
                Object code = m.get("code");
                if (code instanceof String s && !s.isEmpty()) {
                    return s;
                }
                Object message = m.get("message");
                if (message instanceof String s && !s.isEmpty()) {
                    return oneLine(s, SUMMARY_ARGS);
                }
                return "失败";
            }
        } catch (RuntimeException e) {
            // 不是 JSON：当普通文本结果
        }
        return "";
    }

    static String oneLine(String text, int max) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(Math.min(text.length(), max + 1));
        boolean space = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n' || c == '\r' || c == '\t' || c == ' ') {
                space = sb.length() > 0;
                continue;
            }
            if (space) {
                sb.append(' ');
                space = false;
            }
            if (sb.length() >= max) {
                return sb.append('…').toString();
            }
            sb.append(c);
        }
        return sb.toString();
    }
}
