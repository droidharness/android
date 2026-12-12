package dev.droidharness.core.net;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * POST 一个 JSON 请求体（MCP 的 JSON-RPC 用）。
 *
 * <p>与 {@link HttpFetch} 的区别：这里要发 body、要自带请求头（含鉴权）、要读回
 * {@code Mcp-Session-Id}、还要能拿到 {@code text/event-stream} 的原文自己解析。
 * 不在这里做 DoH 兜底——POST 走 DoH 需要把 TLS 连接自己拼起来，暂不做；
 * 域名解析失败会原样抛出 IOException，由上层给出人话。
 */
public final class HttpPost {

    private static final int DEFAULT_MAX_BYTES = 4 * 1024 * 1024;

    public record Response(int status, String contentType, String body, String sessionId) {

        public boolean ok() {
            return status >= 200 && status < 300;
        }

        public boolean isEventStream() {
            return contentType != null && contentType.toLowerCase().contains("text/event-stream");
        }
    }

    private HttpPost() {
    }

    public static Response json(String url, Map<String, String> headers, String body)
            throws IOException {
        return json(url, headers, body, DEFAULT_MAX_BYTES);
    }

    public static Response json(String url, Map<String, String> headers, String body, int maxBytes)
            throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(15_000);
            conn.setReadTimeout(120_000);
            conn.setDoOutput(true);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("Accept", "application/json, text/event-stream");
            conn.setRequestProperty("User-Agent", "DroidHarness/1 (+https://github.com/droidharness)");
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    if (e.getKey() != null && e.getValue() != null) {
                        conn.setRequestProperty(e.getKey(), e.getValue());
                    }
                }
            }
            byte[] payload = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(payload.length);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(payload);
            }

            int status = conn.getResponseCode();
            String contentType = conn.getContentType();
            String sessionId = conn.getHeaderField("Mcp-Session-Id");
            InputStream in = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String text = new String(readAll(in, maxBytes), StandardCharsets.UTF_8);
            return new Response(status, contentType, text, sessionId);
        } finally {
            conn.disconnect();
        }
    }

    private static byte[] readAll(InputStream in, int maxBytes) throws IOException {
        if (in == null) {
            return new byte[0];
        }
        try (InputStream src = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = src.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > maxBytes) {
                    throw new IOException("响应超过 " + maxBytes + " 字节");
                }
            }
            return out.toByteArray();
        }
    }
}
