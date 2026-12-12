package dev.droidharness.core.net;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.URL;
import java.net.UnknownHostException;
import java.util.List;

/**
 * 文本/二进制下载：默认走系统 DNS + HttpURLConnection；系统 DNS 抛
 * {@link UnknownHostException} 时用 DoH 拿到 IP，再连 IP 但按真实域名做 SNI 与
 * 证书校验（不是"忽略证书"）。
 *
 * <p>与 {@code OpenAiCompatClient} 是同一条策略，抽出来给订阅源用。
 */
public final class HttpFetch {

    /** 一份清单最多 2 MB，一个包最多 8 MB。 */
    public static final int DEFAULT_MAX_BYTES = 8 * 1024 * 1024;

    public record Response(int status, byte[] body, String url, boolean viaDoh) {
        public boolean ok() {
            return status >= 200 && status < 300;
        }

        public String text() {
            return new String(body, java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    private HttpFetch() {
    }

    public static Response get(String url) throws IOException {
        return get(url, DEFAULT_MAX_BYTES);
    }

    public static Response get(String url, int maxBytes) throws IOException {
        URI uri = URI.create(url);
        if (!"https".equalsIgnoreCase(uri.getScheme()) && !"http".equalsIgnoreCase(uri.getScheme())) {
            throw new IOException("只支持 http/https：" + url);
        }
        try {
            Response plain = viaSystemDns(url, maxBytes);
            if (plain.status == 301 || plain.status == 302 || plain.status == 303
                    || plain.status == 307 || plain.status == 308) {
                // HttpURLConnection 默认跟随重定向；这里保留兜底，防止被关掉跟随
                String location = plain.url;
                if (location != null && !location.isEmpty() && !location.equals(url)) {
                    return get(location, maxBytes);
                }
            }
            return plain;
        } catch (UnknownHostException e) {
            return viaDoh(url, maxBytes, e);
        }
    }

    private static Response viaSystemDns(String url, int maxBytes) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(15_000);
        conn.setReadTimeout(30_000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("Accept", "application/json, application/zip, text/plain, */*");
        conn.setRequestProperty("User-Agent", "DroidHarness/1 (+https://github.com/droidharness)");
        try {
            int status = conn.getResponseCode();
            byte[] body = readAll(status >= 400 ? conn.getErrorStream() : conn.getInputStream(), maxBytes);
            return new Response(status, body, url, false);
        } finally {
            conn.disconnect();
        }
    }

    private static Response viaDoh(String url, int maxBytes, UnknownHostException cause) throws IOException {
        URI uri = URI.create(url);
        String host = uri.getHost();
        int port = effectivePort(uri);
        List<String> ips = Doh.resolve(host, 5_000).addresses;
        if (ips.isEmpty()) {
            throw new IOException("DNS 与 DoH 都解析不到 " + host, cause);
        }
        String ip = ips.get(0);
        String pathAndQuery = uri.getRawPath() == null || uri.getRawPath().isEmpty()
                ? "/" : uri.getRawPath();
        if (uri.getRawQuery() != null && !uri.getRawQuery().isEmpty()) {
            pathAndQuery += "?" + uri.getRawQuery();
        }

        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            // 明文 http：DoH 只解决"DNS 坏了"，连 IP 即可
            return viaPlainIp(host, ip, port, pathAndQuery, maxBytes);
        }
        TlsHttp.Result r = TlsHttp.get(host, ip, port, pathAndQuery,
                java.util.Map.of("User-Agent", "DroidHarness/1",
                        "Accept", "application/json, application/zip, */*"),
                30_000);
        return new Response(r.status, r.body.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                url, true);
    }

    private static Response viaPlainIp(String host, String ip, int port, String pathAndQuery,
                                       int maxBytes) throws IOException {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(ip, port), 15_000);
            socket.setSoTimeout(30_000);
            String req = "GET " + pathAndQuery + " HTTP/1.1\r\n"
                    + "Host: " + host + "\r\n"
                    + "User-Agent: DroidHarness/1\r\n"
                    + "Connection: close\r\n\r\n";
            socket.getOutputStream().write(req.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            byte[] raw = readAll(socket.getInputStream(), maxBytes + 4096);
            String text = new String(raw, java.nio.charset.StandardCharsets.ISO_8859_1);
            int split = text.indexOf("\r\n\r\n");
            if (split < 0) {
                throw new IOException("DoH 直连返回无法解析");
            }
            int status = 0;
            String firstLine = text.substring(0, text.indexOf("\r\n"));
            String[] parts = firstLine.split(" ");
            if (parts.length >= 2) {
                try {
                    status = Integer.parseInt(parts[1]);
                } catch (NumberFormatException ignored) {
                    // 保留 0，调用方按失败处理
                }
            }
            byte[] body = text.substring(split + 4).getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
            return new Response(status, body, "http://" + host + pathAndQuery, true);
        }
    }

    private static int effectivePort(URI uri) {
        if (uri.getPort() > 0) {
            return uri.getPort();
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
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
                    throw new IOException("响应超过 " + maxBytes + " 字节上限");
                }
            }
            return out.toByteArray();
        }
    }
}
