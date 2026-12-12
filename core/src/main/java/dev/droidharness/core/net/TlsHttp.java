package dev.droidharness.core.net;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * 极简 HTTPS 客户端：直接连到指定 IP，但用真实域名做 SNI 与证书校验。
 *
 * <p>存在的理由只有一个场景：设备的系统 DNS 坏了（或不可信），我们已经通过 DoH 拿到 IP，
 * 但 {@code HttpsURLConnection} 没法"连 IP、验域名"。这里用 {@code SSLSocket} 的
 * peerHost 参数把两件事分开：TCP 连 IP，TLS 层仍然按域名握手并做 HTTPS 端点校验。
 *
 * <p>只支持 POST/GET + HTTP/1.1 + Content-Length / chunked 响应，够用即可。
 */
public final class TlsHttp {

    private TlsHttp() {
    }

    /** 一个响应：状态码 + 正文字符串。 */
    public static final class Result {
        public final int status;
        public final String body;

        Result(int status, String body) {
            this.status = status;
            this.body = body;
        }

        public boolean ok() {
            return status >= 200 && status < 300;
        }
    }

    public static Result post(String host, String ip, int port, String pathAndQuery,
                              Map<String, String> headers, String body, int timeoutMillis)
            throws IOException {
        return request("POST", host, ip, port, pathAndQuery, headers, body, timeoutMillis);
    }

    public static Result get(String host, String ip, int port, String pathAndQuery,
                             Map<String, String> headers, int timeoutMillis) throws IOException {
        return request("GET", host, ip, port, pathAndQuery, headers, null, timeoutMillis);
    }

    private static Result request(String method, String host, String ip, int port,
                                  String pathAndQuery, Map<String, String> headers, String body,
                                  int timeoutMillis) throws IOException {
        byte[] payload = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);

        Map<String, String> sent = new LinkedHashMap<>();
        sent.put("Host", port == 443 ? host : host + ":" + port);
        sent.put("User-Agent", "droidharness/1");
        sent.put("Accept", "application/json");
        sent.put("Accept-Encoding", "identity");
        sent.put("Connection", "close");
        if (body != null) {
            sent.put("Content-Type", "application/json; charset=utf-8");
            sent.put("Content-Length", Integer.toString(payload.length));
        }
        if (headers != null) {
            for (Map.Entry<String, String> e : headers.entrySet()) {
                sent.put(e.getKey(), e.getValue());
            }
        }

        StringBuilder head = new StringBuilder();
        head.append(method).append(' ').append(pathAndQuery).append(" HTTP/1.1\r\n");
        for (Map.Entry<String, String> e : sent.entrySet()) {
            head.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
        }
        head.append("\r\n");

        Socket raw = new Socket();
        try {
            raw.connect(new InetSocketAddress(ip, port), timeoutMillis);
            raw.setSoTimeout(timeoutMillis);
            raw.setTcpNoDelay(true);

            SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
            // 关键：peerHost 传域名 → SNI 用域名、证书也按域名校验；TCP 却连的是 ip。
            SSLSocket tls = (SSLSocket) factory.createSocket(raw, host, port, true);
            try {
                SSLParameters params = tls.getSSLParameters();
                params.setEndpointIdentificationAlgorithm("HTTPS");
                tls.setSSLParameters(params);
                tls.startHandshake();

                OutputStream out = tls.getOutputStream();
                out.write(head.toString().getBytes(StandardCharsets.UTF_8));
                if (payload.length > 0) {
                    out.write(payload);
                }
                out.flush();

                return read(tls.getInputStream());
            } finally {
                try {
                    tls.close();
                } catch (IOException ignored) {
                    // 关闭失败不影响结果
                }
            }
        } finally {
            try {
                raw.close();
            } catch (IOException ignored) {
                // ignore
            }
        }
    }

    private static Result read(InputStream in) throws IOException {
        String statusLine = readLine(in);
        if (statusLine == null || statusLine.isEmpty()) {
            throw new IOException("空响应");
        }
        String[] parts = statusLine.split(" ");
        int status;
        try {
            status = Integer.parseInt(parts.length > 1 ? parts[1] : "0");
        } catch (NumberFormatException e) {
            throw new IOException("状态行无法解析: " + statusLine);
        }

        Map<String, String> respHeaders = new LinkedHashMap<>();
        String line;
        while ((line = readLine(in)) != null && !line.isEmpty()) {
            int colon = line.indexOf(':');
            if (colon > 0) {
                respHeaders.put(line.substring(0, colon).trim().toLowerCase(java.util.Locale.ROOT),
                        line.substring(colon + 1).trim());
            }
        }

        String transferEncoding = respHeaders.get("transfer-encoding");
        String contentLength = respHeaders.get("content-length");
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();

        if (transferEncoding != null && transferEncoding.toLowerCase(java.util.Locale.ROOT)
                .contains("chunked")) {
            while (true) {
                String sizeLine = readLine(in);
                if (sizeLine == null) {
                    break;
                }
                int semi = sizeLine.indexOf(';');
                String hex = (semi >= 0 ? sizeLine.substring(0, semi) : sizeLine).trim();
                if (hex.isEmpty()) {
                    continue;
                }
                int size;
                try {
                    size = Integer.parseInt(hex, 16);
                } catch (NumberFormatException e) {
                    break;
                }
                if (size == 0) {
                    readLine(in);
                    break;
                }
                copy(in, buffer, size);
                readLine(in);
            }
        } else if (contentLength != null) {
            int len;
            try {
                len = Integer.parseInt(contentLength.trim());
            } catch (NumberFormatException e) {
                len = -1;
            }
            if (len > 0) {
                copy(in, buffer, len);
            }
        } else {
            byte[] chunk = new byte[8192];
            int n;
            while ((n = in.read(chunk)) > 0) {
                buffer.write(chunk, 0, n);
            }
        }

        return new Result(status, buffer.toString(StandardCharsets.UTF_8));
    }

    private static void copy(InputStream in, ByteArrayOutputStream out, int want) throws IOException {
        byte[] chunk = new byte[8192];
        int left = want;
        while (left > 0) {
            int n = in.read(chunk, 0, Math.min(chunk.length, left));
            if (n < 0) {
                return;
            }
            out.write(chunk, 0, n);
            left -= n;
        }
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) >= 0) {
            if (c == '\n') {
                break;
            }
            if (c != '\r') {
                line.write(c);
            }
        }
        if (c < 0 && line.size() == 0) {
            return null;
        }
        return line.toString(StandardCharsets.ISO_8859_1);
    }
}
