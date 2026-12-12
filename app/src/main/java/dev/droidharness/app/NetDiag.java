package dev.droidharness.app;

import android.content.Context;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Looper;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.util.List;

import dev.droidharness.core.net.Doh;
import dev.droidharness.core.net.TlsHttp;

/**
 * 网络自检：把"连不上模型"拆成可判断的几步。
 * 顺序：权限 → 活动网络 → 系统 DNS → TCP（按 base URL 的端口）→ DoH 解析 → DoH 直连试请求。
 *
 * <p>为什么要测 DoH：常见现象是"浏览器能打开、App 打不开"，因为浏览器自带 DoH，
 * 而系统 DNS 坏了。程序里已经内置 DoH 兜底，这里把两条链路都说清楚。
 */
final class NetDiag {

    private NetDiag() {
    }

    static String run(Context ctx, String baseUrl) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return "[自检] 必须在后台线程运行（主线程做网络 IO 会被系统拦成 "
                    + "NetworkOnMainThreadException）\n";
        }

        StringBuilder sb = new StringBuilder();
        sb.append("网络自检\n");

        boolean internet = ctx.checkSelfPermission(android.Manifest.permission.INTERNET)
                == PackageManager.PERMISSION_GRANTED;
        sb.append("1. INTERNET 权限：").append(internet ? "已授予" : "未授予（这就是原因）").append('\n');

        sb.append("2. 网络：");
        try {
            sb.append(network(ctx));
        } catch (Throwable t) {
            sb.append("读取失败（").append(t.getClass().getSimpleName()).append("）");
        }
        sb.append('\n');
        String proxy = System.getProperty("http.proxyHost");
        if (proxy != null && !proxy.isEmpty()) {
            sb.append("   系统代理（JVM 属性）：").append(proxy).append(':')
                    .append(System.getProperty("http.proxyPort", "?"))
                    .append("（未在本应用设置里填写时不会用到）\n");
        }

        String host;
        String scheme;
        int port;
        try {
            URI uri = URI.create(baseUrl.trim());
            host = uri.getHost();
            scheme = uri.getScheme();
            boolean https = "https".equalsIgnoreCase(scheme);
            port = uri.getPort() > 0 ? uri.getPort() : (https ? 443 : 80);
        } catch (RuntimeException e) {
            host = null;
            scheme = null;
            port = 443;
        }
        if (host == null) {
            sb.append("3. base URL 无效：").append(baseUrl).append('\n');
            return sb.toString();
        }

        List<InetAddress> addrs = null;
        try {
            long t0 = System.currentTimeMillis();
            InetAddress[] all = InetAddress.getAllByName(host);
            addrs = List.of(all);
            sb.append("3. 系统 DNS ").append(host).append("：")
                    .append(addrs.size()).append(" 个地址，")
                    .append(System.currentTimeMillis() - t0).append(" ms\n");
            for (InetAddress a : addrs) {
                sb.append("     ").append(a.getHostAddress()).append('\n');
            }
        } catch (Exception e) {
            sb.append("3. 系统 DNS ").append(host).append("：失败 → ")
                    .append(e.getClass().getSimpleName()).append(' ')
                    .append(String.valueOf(e.getMessage())).append('\n');
        }

        if (addrs != null) {
            int ok = 0;
            for (InetAddress a : addrs) {
                try (Socket socket = new Socket()) {
                    socket.connect(new InetSocketAddress(a, port), 5000);
                    ok++;
                    sb.append("4. TCP ").append(a.getHostAddress()).append(':')
                            .append(port).append(" → 通\n");
                } catch (Exception e) {
                    sb.append("4. TCP ").append(a.getHostAddress()).append(':')
                            .append(port).append(" → 不通（")
                            .append(e.getClass().getSimpleName()).append("）\n");
                }
            }
            sb.append("4. 小结：").append(ok).append('/').append(addrs.size())
                    .append(" 个地址 ").append(port).append(" 端口可达\n");
        } else {
            sb.append("4. TCP：跳过（系统 DNS 没拿到地址）\n");
        }

        if (!"https".equalsIgnoreCase(scheme)) {
            sb.append("5. DoH：跳过（base URL 不是 https）\n");
            return sb.toString();
        }

        String firstIp;
        try {
            long t0 = System.currentTimeMillis();
            Doh.Answer answer = Doh.resolve(host, 6000);
            sb.append("5. DoH 解析（").append(answer.endpoint).append("）：")
                    .append(answer.addresses.size()).append(" 个地址，")
                    .append(System.currentTimeMillis() - t0).append(" ms\n");
            for (String ip : answer.addresses) {
                sb.append("     ").append(ip).append('\n');
            }
            firstIp = answer.addresses.get(0);
        } catch (Exception e) {
            sb.append("5. DoH 解析：失败 → ").append(e.getClass().getSimpleName())
                    .append(' ').append(String.valueOf(e.getMessage())).append('\n');
            if (addrs == null) {
                sb.append("结论：系统 DNS 和 IP 直连 DoH 都不通 → 这个 App 根本出不了网。\n")
                        .append("      常见原因：系统对该应用禁了联网（省电/流量/管家类 App、“应用联网控制”开关），\n")
                        .append("      或 Wi-Fi 需要网页认证（ captive portal ）、或分身/工作资料环境。\n")
                        .append("      浏览器能开是因为它在另一套网络策略下/自带 DoH。\n");
            } else {
                sb.append("     → 系统 DNS 给了地址，但直连公共 DoH 失败，可能只允许访问已解析的域名（DNS 劫持）。\n");
            }
            return sb.toString();
        }

        try {
            TlsHttp.Result r = TlsHttp.get(host, firstIp, 443, "/", null, 8000);
            sb.append("6. DoH 直连试请求 https://").append(host).append("/ → HTTP ")
                    .append(r.status).append("（TLS 证书已按域名校验通过）\n");
            sb.append("结论：网络通。App 走 DoH 兜底即可正常调用模型。\n");
        } catch (Exception e) {
            sb.append("6. DoH 直连试请求 → 失败：")
                    .append(e.getClass().getSimpleName()).append(' ')
                    .append(String.valueOf(e.getMessage())).append('\n');
            sb.append("结论：DNS 能解析、但 TLS 请求失败，检查是否处于需要认证的网络/代理。\n");
        }
        return sb.toString();
    }

    private static String network(Context ctx) {
        ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) {
            return "无法取到 ConnectivityManager";
        }

        StringBuilder sb = new StringBuilder();
        Network active = cm.getActiveNetwork();
        sb.append(active == null ? "活动网络=无" : "活动网络=" + describe(cm.getNetworkCapabilities(active)));

        Network[] all = cm.getAllNetworks();
        sb.append("\n   全部网络（").append(all.length).append("）：");
        for (Network n : all) {
            sb.append("\n     · ").append(describe(cm.getNetworkCapabilities(n)));
        }
        return sb.toString();
    }

    private static String describe(NetworkCapabilities caps) {
        if (caps == null) {
            return "（无能力描述）";
        }
        StringBuilder sb = new StringBuilder();
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            sb.append("Wi-Fi ");
        }
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
            sb.append("蜂窝 ");
        }
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
            sb.append("以太网 ");
        }
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
            sb.append("VPN ");
        }
        sb.append(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ? "有 INTERNET " : "无 INTERNET ");
        sb.append(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ? "已验证" : "未验证（无法访问外网）");
        return sb.toString();
    }
}
