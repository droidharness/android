package dev.droidharness.core.net;

import dev.droidharness.core.json.Json;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * DNS over HTTPS 兜底解析。
 *
 * <p>用途：设备自带 DNS 坏了（Private DNS 配错、路由器 DHCP 发的 DNS 不解析公网、
 * 某些浏览器自己带 DoH 所以"浏览器能开、App 不能开"），此时用 IP 直连公共 DoH 服务拿 A 记录，
 * 再配合 {@link TlsHttp} 连 IP、按域名校验证书完成请求。
 *
 * <p>端点都是 IP 写死的，所以解析过程本身不需要 DNS。
 */
public final class Doh {

    private static final class Endpoint {
        final String ip;
        final String sni;
        final String path;

        Endpoint(String ip, String sni, String path) {
            this.ip = ip;
            this.sni = sni;
            this.path = path;
        }
    }

    private static final Endpoint[] ENDPOINTS = {
            new Endpoint("223.5.5.5", "dns.alidns.com", "/resolve"),   // 阿里公共 DNS
            new Endpoint("1.12.12.12", "doh.pub", "/resolve"),         // DNSPod
    };

    private Doh() {
    }

    /** 解析结果：用了哪个端点 + 拿到的 IPv4 列表。 */
    public static final class Answer {
        public final String endpoint;
        public final List<String> addresses;

        Answer(String endpoint, List<String> addresses) {
            this.endpoint = endpoint;
            this.addresses = addresses;
        }
    }

    public static Answer resolve(String host, int timeoutMillis) throws IOException {
        IOException last = null;
        for (Endpoint ep : ENDPOINTS) {
            try {
                Map<String, String> headers = new LinkedHashMap<>();
                headers.put("accept", "application/dns-json");
                TlsHttp.Result r = TlsHttp.get(ep.sni, ep.ip, 443,
                        ep.path + "?name=" + encode(host) + "&type=A", headers, timeoutMillis);
                if (!r.ok()) {
                    throw new IOException(ep.ip + " HTTP " + r.status);
                }
                List<String> addrs = parseAnswers(r.body);
                if (addrs.isEmpty()) {
                    throw new IOException(ep.ip + " 没有 A 记录");
                }
                return new Answer(ep.ip + " (" + ep.sni + ")", addrs);
            } catch (IOException e) {
                last = e;
            }
        }
        throw last != null ? last : new IOException("DoH 没有可用端点");
    }

    /**
     * 从 DoH 的 JSON 响应里取 A 记录。字段是 {"Answer":[{"type":1,"data":"1.2.3.4"}, ...]}，
     * CNAME（type=5）跳过；多个 CNAME 链会连带出现在 Answer 里，只需要 type=1。
     */
    public static List<String> parseAnswers(String json) {
        Set<String> out = new LinkedHashSet<>();
        if (json == null || json.isEmpty()) {
            return new ArrayList<>();
        }
        Object root = Json.parse(json);
        Map<String, Object> obj = Json.asObject(root);
        Object status = obj.get("Status");
        if (status instanceof Number n && n.longValue() != 0) {
            return new ArrayList<>();
        }
        Object answer = obj.get("Answer");
        if (!(answer instanceof List<?>)) {
            return new ArrayList<>();
        }
        for (Object item : Json.asArray(answer)) {
            if (!(item instanceof Map<?, ?>)) {
                continue;
            }
            Map<String, Object> rec = Json.asObject(item);
            if (!(rec.get("type") instanceof Number type) || type.longValue() != 1) {
                continue;
            }
            if (rec.get("data") instanceof String data && isIPv4(data)) {
                out.add(data);
            }
        }
        return new ArrayList<>(out);
    }

    private static boolean isIPv4(String s) {
        if (s == null) {
            return false;
        }
        String[] parts = s.split("\\.");
        if (parts.length != 4) {
            return false;
        }
        for (String part : parts) {
            try {
                int v = Integer.parseInt(part);
                if (v < 0 || v > 255) {
                    return false;
                }
            } catch (NumberFormatException e) {
                return false;
            }
        }
        return true;
    }

    private static String encode(String host) {
        try {
            return URLEncoder.encode(host, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return host;
        }
    }
}
