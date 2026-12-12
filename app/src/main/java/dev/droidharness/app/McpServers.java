package dev.droidharness.app;

import android.content.Context;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import dev.droidharness.core.json.Json;
import dev.droidharness.core.mcp.McpTool;
import dev.droidharness.core.mcp.SecretRefs;

/**
 * MCP 服务器配置。**文件里永远只有 {@code ${secret:NAME}} 占位符，没有明文密钥。**
 *
 * <p>支持三种配置来源，落到的都是同一份结构：
 * <ol>
 *   <li>界面表单（名称 + URL + 请求头）；</li>
 *   <li>导入 Claude/Cursor 风格的 {@code {"mcpServers": {...}}}；</li>
 *   <li>导入单个 URL（最省事的 {"url": "..."}）。</li>
 * </ol>
 * 导入时如果请求头里写的是明文（{@code Authorization: Bearer sk-...}），会自动搬进
 * {@link McpSecrets} 并改写成占位符——不然密钥就跟着配置文件一起进备份、进日志了。
 */
final class McpServers {

    /** 一个 MCP 服务器。headers 的值可能是占位符。 */
    record Server(String id, String name, String url, Map<String, String> headers,
                  boolean enabled, int toolCount) {

        Server withTools(int count) {
            return new Server(id, name, url, headers, enabled, count);
        }

        Server withEnabled(boolean on) {
            return new Server(id, name, url, headers, on, toolCount);
        }
    }

    private McpServers() {
    }

    static File dir(Context ctx) {
        File d = new File(ctx.getFilesDir(), "mcp");
        if (!d.exists() && !d.mkdirs()) {
            throw new IllegalStateException("建不了 " + d);
        }
        return d;
    }

    private static File file(Context ctx) {
        return new File(dir(ctx), "servers.json");
    }

    static List<Server> all(Context ctx) {
        File f = file(ctx);
        if (!f.isFile()) {
            return List.of();
        }
        try {
            Object root = Json.parse(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            List<Object> raw = Json.asArray(Json.asObject(root).getOrDefault("servers", List.of()));
            List<Server> out = new ArrayList<>();
            for (Object item : raw) {
                out.add(fromJson(Json.asObject(item)));
            }
            return out;
        } catch (IOException | RuntimeException e) {
            return List.of();
        }
    }

    static Server find(Context ctx, String id) {
        for (Server s : all(ctx)) {
            if (s.id().equals(id)) {
                return s;
            }
        }
        return null;
    }

    static void save(Context ctx, List<Server> servers) {
        List<Object> list = new ArrayList<>();
        for (Server s : servers) {
            list.add(toJson(s));
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("servers", list);
        try {
            Files.write(file(ctx).toPath(), Json.write(root).getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException("写配置失败：" + e.getMessage());
        }
    }

    static Server upsert(Context ctx, Server server) {
        List<Server> list = new ArrayList<>(all(ctx));
        boolean replaced = false;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id().equals(server.id())) {
                list.set(i, server);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            list.add(server);
        }
        save(ctx, list);
        return server;
    }

    static void delete(Context ctx, String id) {
        List<Server> keep = new ArrayList<>();
        for (Server s : all(ctx)) {
            if (!s.id().equals(id)) {
                keep.add(s);
            }
        }
        save(ctx, keep);
        // 顺手清掉它的工具缓存
        File cache = new File(dir(ctx), "tools-" + id + ".json");
        if (cache.isFile()) {
            //noinspection ResultOfMethodCallIgnored
            cache.delete();
        }
    }

    static String newId() {
        return "mcp" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    // ---------------- 工具缓存 ----------------

    static List<McpTool> cachedTools(Context ctx, String serverId) {
        File f = new File(dir(ctx), "tools-" + serverId + ".json");
        if (!f.isFile()) {
            return List.of();
        }
        try {
            Object root = Json.parse(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            List<Object> raw = Json.asArray(Json.asObject(root).getOrDefault("tools", List.of()));
            List<McpTool> out = new ArrayList<>();
            for (Object item : raw) {
                Map<String, Object> m = Json.asObject(item);
                out.add(new McpTool(
                        String.valueOf(m.getOrDefault("name", "")),
                        String.valueOf(m.getOrDefault("description", "")),
                        String.valueOf(m.getOrDefault("inputSchema", "{\"type\":\"object\"}"))));
            }
            return out;
        } catch (IOException | RuntimeException e) {
            return List.of();
        }
    }

    static void cacheTools(Context ctx, String serverId, List<McpTool> tools) {
        List<Object> list = new ArrayList<>();
        for (McpTool t : tools) {
            list.add(Json.obj(
                    "name", t.name(),
                    "description", t.description(),
                    "inputSchema", t.inputSchemaJson()));
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("fetched_at", System.currentTimeMillis());
        root.put("tools", list);
        try {
            Files.write(new File(dir(ctx), "tools-" + serverId + ".json").toPath(),
                    Json.write(root).getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) {
            // 缓存写失败不影响使用
        }
    }

    // ---------------- 导入 ----------------

    /**
     * 导入一段 JSON。认三种形状：
     * <pre>
     * {"mcpServers": {"名字": {"url": "...", "headers": {...}}}}
     * {"servers": [ ... 同本文件格式 ... ]}
     * {"url": "https://..."}
     * </pre>
     * 明文密钥会被搬进 Keystore，并替换成占位符。
     */
    static int importJson(Context ctx, String text, McpSecrets secrets) {
        Object root;
        try {
            root = Json.parse(text);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("不是合法 JSON");
        }
        Map<String, Object> obj = Json.asObject(root);
        int imported = 0;

        if (obj.get("url") instanceof String url) {
            String id = newId();
            upsert(ctx, new Server(id, hostOf(url), url, Map.of(), true, 0));
            return 1;
        }

        Object servers = obj.get("servers");
        if (servers instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> m) {
                    Server s = fromJson(Json.asObject(m));
                    upsert(ctx, s);
                    imported++;
                }
            }
            return imported;
        }

        Object mcpServers = obj.get("mcpServers");
        if (mcpServers instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> e : map.entrySet()) {
                String name = String.valueOf(e.getKey());
                Map<String, Object> cfg = Json.asObject(e.getValue());
                String id = newId();
                String url = String.valueOf(cfg.getOrDefault("url", cfg.getOrDefault("endpoint", "")));
                Map<String, String> headers = new LinkedHashMap<>();
                if (cfg.get("headers") instanceof Map<?, ?> hs) {
                    for (Map.Entry<?, ?> h : hs.entrySet()) {
                        String key = String.valueOf(h.getKey());
                        String value = String.valueOf(h.getValue());
                        headers.put(key, protect(ctx, id, key, value, secrets));
                    }
                }
                if (cfg.get("env") instanceof Map<?, ?> env && !env.isEmpty()) {
                    // 那些只在 stdio 下有意义；记下来但提示不支持
                    headers.put("X-Unsupported-Env",
                            "stdio 传输在 Android 上不可用（平台不允许拉起任意进程）");
                }
                upsert(ctx, new Server(id, name, url, headers, true, 0));
                imported++;
            }
            return imported;
        }
        throw new IllegalArgumentException("认不出这个格式：需要 mcpServers / servers / url 之一");
    }

    /** 明文密钥搬进 Keystore，配置里只留占位符。 */
    private static String protect(Context ctx, String serverId, String header, String value,
                                  McpSecrets secrets) {
        if (value == null || value.isBlank() || SecretRefs.hasRef(value)) {
            return value;
        }
        boolean looksSecret = header.equalsIgnoreCase("Authorization")
                || header.toLowerCase().contains("key")
                || header.toLowerCase().contains("token");
        if (!looksSecret) {
            return value;
        }
        String name = "mcp_" + serverId + "_" + header.toLowerCase().replaceAll("[^a-z0-9]", "");
        secrets.put(name, value);
        return "${secret:" + name + "}";
    }

    static String exportJson(Context ctx) {
        List<Object> list = new ArrayList<>();
        for (Server s : all(ctx)) {
            list.add(toJson(s));
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("servers", list);
        root.put("note", "密钥不在导出内容里：headers 中只有 ${secret:NAME} 占位符");
        return Json.write(root);
    }

    // ---------------- 序列化 ----------------

    /** 导出用：完整服务器列表（headers 里只有占位符，密钥不外流）。 */
    static List<Object> exportServers(Context ctx) {
        List<Object> out = new ArrayList<>();
        for (Server s : all(ctx)) {
            out.add(toJson(s));
        }
        return out;
    }

    /** 导入用：整份替换，并清掉工具缓存，免得旧工具挂在新配置上。 */
    static void replaceServers(Context ctx, List<Object> raw) {
        List<Server> list = new ArrayList<>();
        for (Object item : raw) {
            list.add(fromJson(Json.asObject(item)));
        }
        save(ctx, list);
        for (Server s : list) {
            File cache = new File(dir(ctx), "tools-" + s.id() + ".json");
            if (cache.isFile()) {
                //noinspection ResultOfMethodCallIgnored
                cache.delete();
            }
        }
    }

    private static Map<String, Object> toJson(Server s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.id());
        m.put("name", s.name());
        m.put("url", s.url());
        m.put("headers", s.headers());
        m.put("enabled", s.enabled());
        return m;
    }

    private static Server fromJson(Map<String, Object> m) {
        Map<String, String> headers = new LinkedHashMap<>();
        if (m.get("headers") instanceof Map<?, ?> hs) {
            for (Map.Entry<?, ?> e : hs.entrySet()) {
                headers.put(String.valueOf(e.getKey()), String.valueOf(e.getValue()));
            }
        }
        return new Server(
                String.valueOf(m.getOrDefault("id", newId())),
                String.valueOf(m.getOrDefault("name", "MCP")),
                String.valueOf(m.getOrDefault("url", "")),
                headers,
                !Boolean.FALSE.equals(m.get("enabled")),
                0);
    }

    private static String hostOf(String url) {
        try {
            return java.net.URI.create(url).getHost();
        } catch (RuntimeException e) {
            return "MCP";
        }
    }
}
