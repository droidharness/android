package dev.droidharness.core.mcp;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.droidharness.core.error.ErrorCode;
import dev.droidharness.core.error.PlatformException;
import dev.droidharness.core.json.Json;
import dev.droidharness.core.net.HttpPost;

/**
 * MCP 客户端：只做三件事——initialize、tools/list、tools/call。
 *
 * <p>传输用 Streamable HTTP（POST JSON-RPC），兼容老式 SSE：响应
 * {@code Content-Type: text/event-stream} 时从 {@code data:} 里挑 id 对得上的那条。
 * stdio 传输在 Android 上不存在——平台不允许拉起任意可执行文件。
 *
 * <p>鉴权头由调用方给出（值里的 {@code ${secret:...}} 已经在外面换好了）。
 */
public final class McpClient {

    /** 本客户端支持的协议版本；服务器回别的版本也能跑，只是记下来。 */
    public static final String PROTOCOL_VERSION = "2025-06-18";

    private final String url;
    private final Map<String, String> headers;
    private String sessionId;
    private String negotiated;
    private int nextId = 1;

    public McpClient(String url, Map<String, String> headers) {
        this.url = url;
        this.headers = headers == null ? Map.of() : Map.copyOf(headers);
    }

    public String protocolVersion() {
        return negotiated == null ? PROTOCOL_VERSION : negotiated;
    }

    /** initialize → notifications/initialized → tools/list。 */
    public List<McpTool> connect() throws PlatformException {
        initialize();
        return listTools();
    }

    public void initialize() throws PlatformException {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("protocolVersion", PROTOCOL_VERSION);
        params.put("capabilities", Map.of());
        params.put("clientInfo", Json.obj("name", "droidharness", "version", "0.1.0"));

        Object result = request("initialize", params);
        if (result instanceof Map<?, ?> map) {
            Object v = map.get("protocolVersion");
            if (v instanceof String s && !s.isBlank()) {
                negotiated = s;
            }
        }
        notifyOnce("notifications/initialized");
    }

    public List<McpTool> listTools() throws PlatformException {
        Object result = request("tools/list", Map.of());
        List<McpTool> out = new ArrayList<>();
        if (!(result instanceof Map<?, ?> map)) {
            return out;
        }
        Object raw = map.get("tools");
        if (!(raw instanceof List<?> list)) {
            return out;
        }
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> t)) {
                continue;
            }
            String name = str(t.get("name"));
            if (name.isEmpty()) {
                continue;
            }
            String desc = str(t.get("description"));
            Object schema = t.get("inputSchema");
            String schemaJson = schema == null ? "{\"type\":\"object\"}" : Json.write(schema);
            out.add(new McpTool(name, desc, schemaJson));
        }
        return out;
    }

    /** 调工具。返回给模型看的 JSON 文本（content 数组的文本项拼起来，或原始 result）。 */
    public String callTool(String tool, String argumentsJson) throws PlatformException {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("name", tool);
        params.put("arguments", parseObject(argumentsJson));

        Object result = request("tools/call", params);
        if (result instanceof Map<?, ?> map) {
            if (Boolean.TRUE.equals(map.get("isError"))) {
                throw new PlatformException(ErrorCode.MCP_TOOL_FAILED, textOf(map.get("content")));
            }
            Object content = map.get("content");
            String text = textOf(content);
            if (!text.isEmpty()) {
                return text;
            }
        }
        return Json.write(result == null ? Map.of("ok", true) : result);
    }

    // ---------------- 协议细节 ----------------

    private Object request(String method, Object params) throws PlatformException {
        String id = String.valueOf(nextId++);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("jsonrpc", "2.0");
        body.put("id", id);
        body.put("method", method);
        if (params != null) {
            body.put("params", params);
        }

        Map<String, String> all = new LinkedHashMap<>(headers);
        if (sessionId != null) {
            all.put("Mcp-Session-Id", sessionId);
        }
        if (negotiated != null) {
            all.put("MCP-Protocol-Version", negotiated);
        }

        HttpPost.Response resp;
        try {
            resp = HttpPost.json(url, all, Json.write(body));
        } catch (IOException e) {
            throw new PlatformException(ErrorCode.MCP_UNAVAILABLE,
                    SecretRefs.scrub(String.valueOf(e.getMessage())));
        }
        if (resp.sessionId() != null && !resp.sessionId().isBlank()) {
            sessionId = resp.sessionId();
        }
        if (resp.status() == 401 || resp.status() == 403) {
            throw new PlatformException(ErrorCode.MCP_AUTH, "HTTP " + resp.status());
        }
        if (!resp.ok()) {
            throw new PlatformException(ErrorCode.MCP_UNAVAILABLE,
                    "HTTP " + resp.status() + " " + SecretRefs.scrub(brief(resp.body())));
        }

        Map<String, Object> message = pickMessage(resp, id);
        if (message == null) {
            throw new PlatformException(ErrorCode.MCP_PROTOCOL, "回应里没有对应的 JSON-RPC 消息");
        }
        Object error = message.get("error");
        if (error != null) {
            throw new PlatformException(ErrorCode.MCP_PROTOCOL, SecretRefs.scrub(brief(Json.write(error))));
        }
        return message.get("result");
    }

    /** 单条通知：服务器可以不回，任何失败都吞掉。 */
    private void notifyOnce(String method) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("jsonrpc", "2.0");
        body.put("method", method);
        Map<String, String> all = new LinkedHashMap<>(headers);
        if (sessionId != null) {
            all.put("Mcp-Session-Id", sessionId);
        }
        try {
            HttpPost.json(url, all, Json.write(body));
        } catch (IOException ignored) {
            // 通知不需要结果
        }
    }

    /** JSON 直接解析；SSE 则逐条 data: 里找 id 相同的那条。 */
    private static Map<String, Object> pickMessage(HttpPost.Response resp, String id) {
        String text = resp.body() == null ? "" : resp.body();
        if (!resp.isEventStream()) {
            return asMessage(text, id);
        }
        for (String payload : dataLines(text)) {
            Map<String, Object> m = asMessage(payload, id);
            if (m != null) {
                return m;
            }
        }
        return null;
    }

    private static List<String> dataLines(String sse) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String line : sse.split("\n")) {
            String l = line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
            if (l.isEmpty()) {
                if (cur.length() > 0) {
                    out.add(cur.toString());
                    cur.setLength(0);
                }
                continue;
            }
            if (l.startsWith("data:")) {
                String data = l.substring(5);
                if (data.startsWith(" ")) {
                    data = data.substring(1);
                }
                if (cur.length() > 0) {
                    cur.append('\n');
                }
                cur.append(data);
            }
        }
        if (cur.length() > 0) {
            out.add(cur.toString());
        }
        return out;
    }

    private static Map<String, Object> asMessage(String json, String id) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            Map<String, Object> m = Json.asObject(Json.parse(json));
            Object mid = m.get("id");
            if (mid == null) {
                return null;
            }
            if (id.equals(String.valueOf(mid))) {
                return m;
            }
        } catch (RuntimeException ignored) {
            // 不是我们等的消息
        }
        return null;
    }

    private static Map<String, Object> parseObject(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return Json.asObject(Json.parse(json));
        } catch (RuntimeException e) {
            return Map.of();
        }
    }

    /** content 可能是 [{type:"text",text:"..."}] 或字符串。 */
    private static String textOf(Object content) {
        if (content instanceof String s) {
            return s;
        }
        if (content instanceof List<?> list) {
            StringBuilder sb = new StringBuilder();
            for (Object item : list) {
                if (item instanceof Map<?, ?> m) {
                    Object text = m.get("text");
                    if (text instanceof String s) {
                        if (sb.length() > 0) {
                            sb.append('\n');
                        }
                        sb.append(s);
                    }
                }
            }
            return sb.toString();
        }
        return "";
    }

    private static String str(Object v) {
        return v instanceof String s ? s : "";
    }

    private static String brief(String s) {
        if (s == null) {
            return "";
        }
        String one = s.replaceAll("\\s+", " ").trim();
        return one.length() <= 200 ? one : one.substring(0, 200) + "…";
    }
}
