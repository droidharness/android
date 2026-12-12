package dev.droidharness.core.agent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 会话的可回放消息序列（OpenAI chat 格式）。
 *
 * <p>界面上的渲染块只是"给人看的"，回放需要另一份东西：assistant 的 tool_calls
 * 和它对应的 role=tool 结果必须成对出现，否则兼容端点会直接 400。
 * 所以会话文件里同时存渲染块和这份序列。
 *
 * <p>裁剪只按 user 轮次边界切：一次 run 从 user 开始，之后才是 assistant / tool，
 * 因此不会把 tool 结果和它的 tool_calls 拆散。至少保留最后一轮，哪怕它就超预算。
 */
public final class Transcript {

    /** 默认上下文预算（字符）。中文 1 字 ≈ 1 token 上下，留足余量。 */
    public static final int DEFAULT_MAX_CHARS = 24000;

    /** 单条消息参与预算计算的上限：超长工具输出不会把整轮挤没。 */
    private static final int MAX_MESSAGE_COST = 8000;

    private final List<Map<String, Object>> messages = new ArrayList<>();

    public synchronized boolean isEmpty() {
        return messages.isEmpty();
    }

    public synchronized int size() {
        return messages.size();
    }

    public synchronized void clear() {
        messages.clear();
    }

    public synchronized void addUser(String text) {
        messages.add(message("user", text == null ? "" : text));
    }

    public synchronized void addAssistant(LlmReply reply) {
        if (reply == null) {
            return;
        }
        messages.add(assistantMessage(reply));
    }

    public synchronized void addToolResult(String callId, String content) {
        messages.add(toolMessage(callId, content));
    }

    /** 完整序列的浅副本，落盘用。 */
    public synchronized List<Map<String, Object>> snapshot() {
        return new ArrayList<>(messages);
    }

    /** 从会话文件恢复。结构不完整的消息整条丢掉，不让坏数据把后续请求一起废掉。 */
    public synchronized void restore(List<?> raw) {
        messages.clear();
        if (raw == null) {
            return;
        }
        Set<String> pending = new LinkedHashSet<>();
        for (Object o : raw) {
            if (!(o instanceof Map<?, ?> m)) {
                continue;
            }
            Object roleObj = m.get("role");
            if (!(roleObj instanceof String role)) {
                continue;
            }
            if ("tool".equals(role)) {
                Object id = m.get("tool_call_id");
                if (!(id instanceof String callId) || !pending.remove(callId)) {
                    continue; // 没有配对的 tool_calls，留着也是 400
                }
                Map<String, Object> one = new LinkedHashMap<>();
                one.put("role", "tool");
                one.put("tool_call_id", callId);
                one.put("content", asText(m.get("content")));
                messages.add(one);
                continue;
            }
            if ("assistant".equals(role)) {
                List<Object> calls = callsOf(m.get("tool_calls"));
                Map<String, Object> one = new LinkedHashMap<>();
                one.put("role", "assistant");
                one.put("content", m.get("content") == null ? null : asText(m.get("content")));
                if (!calls.isEmpty()) {
                    one.put("tool_calls", calls);
                    collectIds(calls, pending);
                }
                messages.add(one);
                continue;
            }
            if ("user".equals(role) || "system".equals(role)) {
                Map<String, Object> one = new LinkedHashMap<>();
                one.put("role", role);
                one.put("content", asText(m.get("content")));
                messages.add(one);
            }
        }
    }

    /**
     * 本轮请求用的视图：system + 最近的整轮。返回的是副本，调用方可以继续往里面追加。
     *
     * @param maxChars 预算（字符）。&lt;= 0 表示不裁剪。
     */
    public synchronized List<Map<String, Object>> view(String systemPrompt, int maxChars) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (systemPrompt != null && !systemPrompt.isBlank()) {
            out.add(message("system", systemPrompt));
        }
        int start = windowStart(maxChars);
        for (int i = start; i < messages.size(); i++) {
            out.add(messages.get(i));
        }
        return out;
    }

    /** 窗口起点：总是落在 user 消息上，保证 tool 组完整。 */
    private int windowStart(int maxChars) {
        if (maxChars <= 0) {
            return 0;
        }
        List<Integer> users = new ArrayList<>();
        for (int i = 0; i < messages.size(); i++) {
            if ("user".equals(messages.get(i).get("role"))) {
                users.add(i);
            }
        }
        if (users.isEmpty()) {
            return 0;
        }
        int start = users.get(users.size() - 1);
        long chars = cost(start, messages.size());
        for (int k = users.size() - 2; k >= 0; k--) {
            int from = users.get(k);
            int to = users.get(k + 1);
            long add = cost(from, to);
            if (chars + add > maxChars) {
                break;
            }
            chars += add;
            start = from;
        }
        return start;
    }

    private long cost(int from, int to) {
        long total = 0;
        for (int i = from; i < to; i++) {
            total += messageCost(messages.get(i));
        }
        return total;
    }

    private static long messageCost(Map<String, Object> m) {
        long n = textLength(m.get("content"));
        Object calls = m.get("tool_calls");
        if (calls instanceof List<?> list) {
            for (Object c : list) {
                if (c instanceof Map<?, ?> cm && cm.get("function") instanceof Map<?, ?> fn) {
                    n += textLength(fn.get("name")) + textLength(fn.get("arguments"));
                }
            }
        }
        return Math.min(n, MAX_MESSAGE_COST);
    }

    private static long textLength(Object v) {
        return v instanceof String s ? s.length() : 0;
    }

    // ---- 消息构造：AgentLoop 与本类共用同一套，避免两边格式跑偏 ----

    public static Map<String, Object> assistantMessage(LlmReply reply) {
        List<Object> calls = new ArrayList<>();
        for (ToolCall c : reply.toolCalls()) {
            Map<String, Object> fn = new LinkedHashMap<>();
            fn.put("name", c.name());
            fn.put("arguments", c.argumentsJson());
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("id", c.id());
            one.put("type", "function");
            one.put("function", fn);
            calls.add(one);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("role", "assistant");
        m.put("content", reply.content() == null || reply.content().isEmpty() ? null : reply.content());
        if (!calls.isEmpty()) {
            m.put("tool_calls", calls);
        }
        return m;
    }

    public static Map<String, Object> toolMessage(String callId, String content) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("role", "tool");
        m.put("tool_call_id", callId);
        m.put("content", content == null ? "" : content);
        return m;
    }

    private static Map<String, Object> message(String role, String content) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("role", role);
        m.put("content", content);
        return m;
    }

    private static String asText(Object v) {
        return v instanceof String s ? s : (v == null ? "" : String.valueOf(v));
    }

    private static List<Object> callsOf(Object raw) {
        List<Object> out = new ArrayList<>();
        if (!(raw instanceof List<?> list)) {
            return out;
        }
        for (Object o : list) {
            if (!(o instanceof Map<?, ?> m) || !(m.get("function") instanceof Map<?, ?> fn)) {
                continue;
            }
            Object id = m.get("id");
            Object name = fn.get("name");
            if (!(id instanceof String callId) || !(name instanceof String fnName)) {
                continue;
            }
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("name", fnName);
            f.put("arguments", asText(fn.get("arguments")));
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("id", callId);
            one.put("type", "function");
            one.put("function", f);
            out.add(one);
        }
        return out;
    }

    private static void collectIds(List<Object> calls, Set<String> into) {
        for (Object o : calls) {
            if (o instanceof Map<?, ?> m && m.get("id") instanceof String id) {
                into.add(id);
            }
        }
    }
}
