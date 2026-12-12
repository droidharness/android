package dev.droidharness.core.agent;

import dev.droidharness.core.error.ErrorCode;
import dev.droidharness.core.error.PlatformException;
import dev.droidharness.core.json.Json;
import dev.droidharness.core.net.Doh;
import dev.droidharness.core.net.TlsHttp;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URI;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OpenAI 兼容的 /chat/completions 客户端（OpenAI、DeepSeek、Moonshot、vLLM、Ollama /v1 都能用）。
 * 只依赖 JDK 的 HttpURLConnection，不打依赖。
 */
public final class OpenAiCompatClient implements LlmClient {

    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final int timeoutMillis;
    private final String proxyHost;
    private final int proxyPort;

    public OpenAiCompatClient(String baseUrl, String apiKey, String model) {
        // 思考模型（qwen3 / R1 / o 系列）单轮可能要一分钟以上，默认给宽一点
        this(baseUrl, apiKey, model, 120_000, null);
    }

    /** proxy 形如 "10.0.0.2:7890"，null/空 表示直连。 */
    public OpenAiCompatClient(String baseUrl, String apiKey, String model, String proxy) {
        this(baseUrl, apiKey, model, 120_000, proxy);
    }

    public OpenAiCompatClient(String baseUrl, String apiKey, String model, int timeoutMillis,
                              String proxy) {
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim();
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = model == null ? "" : model.trim();
        this.timeoutMillis = timeoutMillis;

        String host = null;
        int port = 0;
        if (proxy != null && !proxy.isBlank()) {
            String[] parts = proxy.trim().split(":");
            if (parts.length == 2) {
                try {
                    host = parts[0].trim();
                    port = Integer.parseInt(parts[1].trim());
                } catch (NumberFormatException ignored) {
                    host = null;
                }
            }
        }
        this.proxyHost = host;
        this.proxyPort = port;
    }

    @Override
    public LlmReply chat(List<Map<String, Object>> messages, List<ToolSpec> tools) {
        if (baseUrl.isEmpty()) {
            throw new PlatformException(ErrorCode.LLM_UNAVAILABLE, "base url 未配置");
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("messages", messages);
        if (tools != null && !tools.isEmpty()) {
            List<Object> toolJson = new ArrayList<>();
            for (ToolSpec spec : tools) {
                Map<String, Object> fn = new LinkedHashMap<>();
                // OpenAI 要求 ^[a-zA-Z0-9_-]{1,64}$；插件名是 <id>:<entry>，必须规整
                fn.put("name", ToolNames.of(spec.name()));
                fn.put("description", spec.description());
                try {
                    fn.put("parameters", Json.parse(spec.parametersJson()));
                } catch (RuntimeException e) {
                    throw new PlatformException(ErrorCode.LLM_RESPONSE,
                            "工具 " + spec.name() + " 的 parameters 不是合法 JSON");
                }
                Map<String, Object> one = new LinkedHashMap<>();
                one.put("type", "function");
                one.put("function", fn);
                toolJson.add(one);
            }
            body.put("tools", toolJson);
            body.put("tool_choice", "auto");
        }

        String endpoint = baseUrl.replaceAll("/+$", "") + "/chat/completions";
        byte[] payload = Json.write(body).getBytes(StandardCharsets.UTF_8);

        int status;
        String text;
        try {
            String[] resp = postByUrl(endpoint, payload);
            status = Integer.parseInt(resp[0]);
            text = resp[1];
        } catch (SecurityException e) {
            throw new PlatformException(ErrorCode.LLM_UNAVAILABLE,
                    "缺少 INTERNET 权限（manifest 没有声明）或被系统策略拦截", e);
        } catch (UnknownHostException e) {
            // 系统 DNS 坏了（浏览器自带 DoH 所以能开网页）→ 用 DoH 自己解析 + 直连 IP
            String[] resp = postByDoh(endpoint, payload, e);
            status = Integer.parseInt(resp[0]);
            text = resp[1];
        } catch (IOException e) {
            throw new PlatformException(ErrorCode.LLM_UNAVAILABLE, endpoint + ": " + e.getMessage(), e);
        }

        if (status == 401 || status == 403) {
            throw new PlatformException(ErrorCode.LLM_AUTH, "HTTP " + status + ": " + truncate(text));
        }
        if (status == 400 || status == 404 || status == 422) {
            throw new PlatformException(ErrorCode.LLM_REQUEST,
                    "HTTP " + status + "：" + reason(text));
        }
        if (status >= 400) {
            throw new PlatformException(ErrorCode.LLM_UNAVAILABLE, "HTTP " + status + ": " + truncate(text));
        }

        try {
            return parseReply(text);
        } catch (PlatformException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new PlatformException(ErrorCode.LLM_RESPONSE, "无法解析响应: " + truncate(text));
        }
    }

    /** 正常路径：交给系统 DNS + HttpURLConnection。返回 {status, body}。 */
    private String[] postByUrl(String endpoint, byte[] payload) throws IOException {
        URL url = new URL(endpoint);
        HttpURLConnection conn = (HttpURLConnection) (proxyHost != null
                ? url.openConnection(new Proxy(Proxy.Type.HTTP,
                        new InetSocketAddress(proxyHost, proxyPort)))
                : url.openConnection());
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setConnectTimeout(timeoutMillis);
        conn.setReadTimeout(timeoutMillis);
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("Accept", "application/json");
        if (!apiKey.isEmpty()) {
            conn.setRequestProperty("Authorization", "Bearer " + apiKey);
        }
        try (OutputStream os = conn.getOutputStream()) {
            os.write(payload);
        }
        int status = conn.getResponseCode();
        String text = readAll(status >= 400 ? conn.getErrorStream() : conn.getInputStream());
        conn.disconnect();
        return new String[] {Integer.toString(status), text};
    }

    /** 取一段文本（GET）。系统 DNS 失败时同样走 DoH 兜底。 */
    private String getText(String endpoint) throws IOException {
        try {
            URL url = new URL(endpoint);
            HttpURLConnection conn = (HttpURLConnection) (proxyHost != null
                    ? url.openConnection(new Proxy(Proxy.Type.HTTP,
                            new InetSocketAddress(proxyHost, proxyPort)))
                    : url.openConnection());
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(timeoutMillis);
            conn.setReadTimeout(timeoutMillis);
            conn.setRequestProperty("Accept", "application/json");
            if (!apiKey.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + apiKey);
            }
            int status = conn.getResponseCode();
            String text = readAll(status >= 400 ? conn.getErrorStream() : conn.getInputStream());
            conn.disconnect();
            if (status >= 400) {
                throw new IOException("HTTP " + status);
            }
            return text;
        } catch (UnknownHostException e) {
            return getTextByDoh(endpoint, e);
        }
    }

    private String getTextByDoh(String endpoint, UnknownHostException cause) throws IOException {
        URI uri = URI.create(endpoint);
        String host = uri.getHost();
        if (host == null || !"https".equalsIgnoreCase(uri.getScheme()) || proxyHost != null) {
            throw cause;
        }
        int port = uri.getPort() > 0 ? uri.getPort() : 443;
        String path = (uri.getRawPath() == null || uri.getRawPath().isEmpty())
                ? "/" : uri.getRawPath();
        Doh.Answer answer = Doh.resolve(host, Math.min(timeoutMillis, 8000));
        Map<String, String> headers = new LinkedHashMap<>();
        if (!apiKey.isEmpty()) {
            headers.put("Authorization", "Bearer " + apiKey);
        }
        IOException last = null;
        for (String ip : answer.addresses) {
            try {
                TlsHttp.Result r = TlsHttp.get(host, ip, port, path, headers, timeoutMillis);
                if (r.ok()) {
                    return r.body;
                }
                last = new IOException("HTTP " + r.status);
            } catch (IOException e) {
                last = e;
            }
        }
        throw last != null ? last : cause;
    }

    @Override
    public List<String> listModels() {
        if (baseUrl.isEmpty()) {
            throw new PlatformException(ErrorCode.LLM_UNAVAILABLE, "base url 未配置");
        }
        String base = baseUrl.replaceAll("/+$", "");
        IOException first = null;

        // 1) OpenAI 兼容：{base}/models
        try {
            List<String> ids = ModelList.parse(getText(base + "/models"));
            if (!ids.isEmpty()) {
                return ids;
            }
        } catch (IOException e) {
            first = e;
        } catch (SecurityException e) {
            throw new PlatformException(ErrorCode.LLM_UNAVAILABLE,
                    "缺少 INTERNET 权限或被系统策略拦截", e);
        }

        // 2) Ollama 原生：{origin}/api/tags（base 里通常带 /v1）
        String origin = originOf(base);
        if (origin != null && !origin.equals(base)) {
            try {
                List<String> ids = ModelList.parse(getText(origin + "/api/tags"));
                if (!ids.isEmpty()) {
                    return ids;
                }
            } catch (IOException e) {
                if (first == null) {
                    first = e;
                }
            }
        }

        throw new PlatformException(ErrorCode.LLM_UNAVAILABLE,
                "拉不到模型列表：" + (first == null ? "服务端没有返回可用模型" : first.getMessage()),
                first);
    }

    /** 从 base 里去掉路径得到 scheme://host:port。 */
    private static String originOf(String base) {
        try {
            URI uri = URI.create(base);
            if (uri.getScheme() == null || uri.getHost() == null) {
                return null;
            }
            StringBuilder sb = new StringBuilder(uri.getScheme()).append("://").append(uri.getHost());
            if (uri.getPort() > 0) {
                sb.append(':').append(uri.getPort());
            }
            return sb.toString();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * 兜底路径：系统 DNS 失败时，用 DoH 拿 IP，再"连 IP + 域名 SNI/证书校验"发同一份请求。
     * 证书仍然按真实域名校验，不是"忽略证书"。
     */
    private String[] postByDoh(String endpoint, byte[] payload, UnknownHostException cause) {
        URI uri;
        try {
            uri = URI.create(endpoint);
        } catch (RuntimeException e) {
            throw new PlatformException(ErrorCode.LLM_UNAVAILABLE, "base url 无法解析: " + endpoint, cause);
        }
        String host = uri.getHost();
        if (host == null || !"https".equalsIgnoreCase(uri.getScheme())) {
            throw new PlatformException(ErrorCode.LLM_UNAVAILABLE,
                    "DNS 解析失败：" + endpoint + "（DoH 兜底仅支持 https）", cause);
        }
        if (proxyHost != null) {
            throw new PlatformException(ErrorCode.LLM_UNAVAILABLE,
                    "DNS 解析失败，且已配置代理 " + proxyHost + ":" + proxyPort
                            + "（DoH 兜底不走代理，请先确认代理可用）", cause);
        }

        int port = uri.getPort() > 0 ? uri.getPort() : 443;
        String path = (uri.getRawPath() == null || uri.getRawPath().isEmpty())
                ? "/" : uri.getRawPath();
        if (uri.getRawQuery() != null) {
            path = path + "?" + uri.getRawQuery();
        }

        IOException last = null;
        try {
            Doh.Answer answer = Doh.resolve(host, Math.min(timeoutMillis, 8000));
            Map<String, String> headers = new LinkedHashMap<>();
            if (!apiKey.isEmpty()) {
                headers.put("Authorization", "Bearer " + apiKey);
            }
            for (String ip : answer.addresses) {
                try {
                    TlsHttp.Result r = TlsHttp.post(host, ip, port, path, headers,
                            new String(payload, StandardCharsets.UTF_8), timeoutMillis);
                    return new String[] {Integer.toString(r.status), r.body};
                } catch (IOException e) {
                    last = e;
                }
            }
            throw last != null ? last : new IOException("DoH 没有返回 A 记录");
        } catch (IOException e) {
            throw new PlatformException(ErrorCode.LLM_UNAVAILABLE,
                    "系统 DNS 解析 " + host + " 失败（" + cause.getMessage()
                            + "），DoH 兜底也失败：" + e.getMessage(), cause);
        }
    }

    /**
     * 解析 /chat/completions 的响应体。公开出来是为了单测能直接喂样例 JSON。
     *
     * <p>思考模型的推理文本在不同服务端字段名不同：
     * DeepSeek 用 {@code reasoning_content}，部分实现用 {@code reasoning}，
     * 也有把 {@code content} 写成 [{type:"thinking"},{type:"text"}] 数组的。
     */
    public static LlmReply parseReply(String text) {
        Map<String, Object> root = Json.asObject(Json.parse(text));
        List<Object> choices = Json.asArray(root.get("choices"));
        if (choices.isEmpty()) {
            throw new PlatformException(ErrorCode.LLM_RESPONSE, "choices 为空");
        }
        Map<String, Object> choice = Json.asObject(choices.get(0));
        Map<String, Object> message = Json.asObject(choice.get("message"));

        String content = textOf(message.get("content"));
        String reasoning = firstNonBlank(
                message.get("reasoning_content"),
                message.get("reasoning"),
                thinkingParts(message.get("content")));
        String finish = choice.get("finish_reason") instanceof String s ? s : "";

        List<ToolCall> calls = new ArrayList<>();
        Object rawCalls = message.get("tool_calls");
        if (rawCalls instanceof List<?>) {
            for (Object item : Json.asArray(rawCalls)) {
                Map<String, Object> call = Json.asObject(item);
                String id = call.get("id") instanceof String s ? s : "";
                Map<String, Object> fn = Json.asObject(call.get("function"));
                String name = fn.get("name") instanceof String s ? s : "";
                String args = fn.get("arguments") instanceof String s ? s : "{}";
                calls.add(new ToolCall(id, name, args));
            }
        }
        return new LlmReply(content, calls, finish, reasoning);
    }

    /** content 可能是字符串，也可能是分块数组；只取 text/纯字符串部分。 */
    private static String textOf(Object content) {
        if (content instanceof String s) {
            return s;
        }
        if (!(content instanceof List<?> parts)) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Object part : parts) {
            if (part instanceof String s) {
                sb.append(s);
            } else if (part instanceof Map<?, ?> map) {
                Map<String, Object> m = Json.asObject(map);
                // thinking/reasoning 段属于推理，不算正文
                if (isThinking(m)) {
                    continue;
                }
                if (m.get("text") instanceof String s) {
                    sb.append(s);
                }
            }
        }
        return sb.toString();
    }

    /** 分块 content 里的 thinking 段（Anthropic 风格 / 部分网关）。 */
    private static String thinkingParts(Object content) {
        if (!(content instanceof List<?> parts)) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Object part : parts) {
            if (!(part instanceof Map<?, ?> map)) {
                continue;
            }
            Map<String, Object> m = Json.asObject(map);
            if (isThinking(m) && m.get("text") instanceof String s) {
                sb.append(s);
            }
        }
        return sb.toString();
    }

    private static boolean isThinking(Map<String, Object> part) {
        return "thinking".equals(part.get("type")) || "reasoning".equals(part.get("type"));
    }

    private static String firstNonBlank(Object... candidates) {
        for (Object c : candidates) {
            if (c instanceof String s && !s.isBlank()) {
                return s;
            }
        }
        return "";
    }

    private static String readAll(InputStream in) throws IOException {
        if (in == null) {
            return "";
        }
        try (InputStream is = in) {
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** 从 OpenAI 风格错误体里取出 error.message，取不到就退回原文。 */
    private static String reason(String text) {
        if (text == null || text.isBlank()) {
            return "（空响应）";
        }
        try {
            Map<String, Object> root = Json.asObject(Json.parse(text));
            if (root.get("error") instanceof Map<?, ?> err) {
                Object msg = err.get("message");
                if (msg instanceof String s && !s.isBlank()) {
                    return s;
                }
            }
            if (root.get("message") instanceof String s && !s.isBlank()) {
                return s;
            }
        } catch (RuntimeException ignored) {
            // 不是 JSON，直接返回原文
        }
        return truncate(text);
    }

    private static String truncate(String s) {
        if (s == null) {
            return "";
        }
        return s.length() > 300 ? s.substring(0, 300) + "…" : s;
    }
}
