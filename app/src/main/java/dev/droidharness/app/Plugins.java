package dev.droidharness.app;

import android.content.Context;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.droidharness.core.agent.ToolSpec;
import dev.droidharness.core.error.ErrorCode;
import dev.droidharness.core.error.PlatformException;
import dev.droidharness.core.json.Json;
import dev.droidharness.core.manifest.Manifest;
import dev.droidharness.core.manifest.ManifestParser;

/**
 * 本地插件源（docs/platform/architecture.md §3.1 的"本地目录"形态）。
 *
 * 这里做三件事，全部是文档里承诺过的：
 *   1. 从 assets 安装示例插件到 filesDir/plugins/（无签名，仅本机可跑）
 *   2. 用 core 的 ManifestParser 校验 manifest
 *   3. 把 exposes 变成模型工具，调用时在 QuickJS 里跑该插件的 entry
 *
 * 还差的是：源签名、版本不可变、授权持久化。所以这里只接受随 APK 带的内置示例，
 * 不接受任意目录导入。
 */
final class Plugins {

    record LocalPlugin(Manifest manifest, String exposesJson, File dir) {
    }

    private Plugins() {
    }

    /**
     * 装随包的 skill：一个 skill 就是一个目录，里面是
     * {@code SKILL.md}（frontmatter 声明能力）+ 一个可执行脚本（QuickJS 直接跑）。
     *
     * <p>没有自定义容器：SKILL.md 是给人和模型看的说明，frontmatter 只放
     * 安装与调用需要的最小机器信息；脚本就是一个普通 .js 文件。
     */
    static void installBundled(Context ctx) {
        String[] skills;
        try {
            skills = ctx.getAssets().list("plugins");
        } catch (IOException e) {
            return;
        }
        if (skills == null) {
            return;
        }
        for (String skill : skills) {
            try {
                installSkill(ctx, skill);
            } catch (IOException | RuntimeException e) {
                // 坏 skill 跳过，不影响其它
            }
        }
    }

    private static void installSkill(Context ctx, String skillDir) throws IOException {
        String base = "plugins/" + skillDir;
        String[] files = ctx.getAssets().list(base);
        if (files == null || !contains(files, "SKILL.md")) {
            return;
        }

        Map<String, String> meta = parseFrontmatter(readAssetText(ctx, base + "/SKILL.md"));
        String id = meta.get("id");
        String entry = meta.getOrDefault("entry", "main.js");
        if (id == null || id.indexOf('/') <= 0) {
            throw new IOException("SKILL.md 缺 id（应形如 tools/units）");
        }
        if (!isSafeRelativePath(entry) || !contains(files, entry)) {
            throw new IOException("SKILL.md 的 entry 不存在：" + entry);
        }

        // 脚本就是普通 JS 文件：按字节读出，用它算 sha256
        byte[] code;
        try (InputStream in = ctx.getAssets().open(base + "/" + entry)) {
            code = in.readAllBytes();
        }

        String tool = meta.getOrDefault("tool", "run");
        Object parameters;
        try {
            parameters = Json.parse(meta.getOrDefault("parameters", "{\"type\":\"object\"}"));
        } catch (RuntimeException e) {
            throw new IOException("SKILL.md 的 parameters 不是合法 JSON");
        }

        List<Object> exposes = new ArrayList<>();
        exposes.add(Json.obj(
                "name", tool,
                "description", meta.getOrDefault("description", id),
                "input_schema", parameters));

        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("id", id);
        manifest.put("version", meta.getOrDefault("version", "1.0.0"));
        // title 是给人看的中文名；name 是 skill 的目录名（kebab-case）。
        manifest.put("name", meta.getOrDefault("title", meta.getOrDefault("name", id)));
        manifest.put("description", meta.getOrDefault("description", id));
        manifest.put("engine", Json.obj("name", "quickjs", "abi", 1));
        manifest.put("entry", entry);
        manifest.put("exposes", exposes);
        manifest.put("files", List.of(Json.obj(
                "path", entry, "sha256", sha256Hex(code), "size", code.length)));

        File dir = pluginDir(ctx, id);
        writeFile(dir, entry, code);
        writeFile(dir, "manifest.json",
                Json.write(manifest).getBytes(StandardCharsets.UTF_8));
    }

    private static boolean contains(String[] names, String want) {
        for (String n : names) {
            if (n.equals(want)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 装一个来自订阅源的包。文件已由 core 的 PackageInstaller 校验过
     * （逐个 sha256 + 包内 manifest 与源清单一致），这里只负责落盘：
     * 先写到同名 .new 目录，成功后再替换旧版本，失败不留半截。
     */
    static void installPackage(Context ctx, dev.droidharness.core.source.SourceDoc.Skill skill,
                               Map<String, byte[]> files, String sourceId) {
        byte[] manifest = files.get("manifest.json");
        if (manifest == null) {
            throw new PlatformException(ErrorCode.MANIFEST_INVALID, "制品里没有 manifest.json");
        }
        File dir = pluginDir(ctx, skill.id);
        File staging = new File(dir.getParentFile(), dir.getName() + ".new");
        Sources.deleteRecursively(staging);
        try {
            Sources.ensureDir(staging);
            for (Map.Entry<String, byte[]> e : files.entrySet()) {
                writeFile(staging, e.getKey(), e.getValue());
            }
            Map<String, Object> origin = new LinkedHashMap<>();
            origin.put("source_id", sourceId);
            origin.put("version", skill.version);
            origin.put("installed_at", System.currentTimeMillis());
            writeFile(staging, "origin.json",
                    Json.write(origin).getBytes(StandardCharsets.UTF_8));

            Sources.deleteRecursively(dir);
            if (!staging.renameTo(dir)) {
                throw new IOException("替换目录失败");
            }
        } catch (IOException e) {
            Sources.deleteRecursively(staging);
            throw new PlatformException(ErrorCode.DOWNLOAD_FAILED, "装不上：" + e.getMessage());
        }
    }

    static void uninstall(Context ctx, String id) {
        Sources.deleteRecursively(pluginDir(ctx, id));
    }

    /** 这个插件是从哪个源装的（随包示例返回空串）。 */
    static String originOf(File pluginDir) {
        File f = new File(pluginDir, "origin.json");
        if (!f.isFile()) {
            return "";
        }
        try {
            return String.valueOf(Json.asObject(Json.parse(Sources.read(f)))
                    .getOrDefault("source_id", ""));
        } catch (IOException | RuntimeException e) {
            return "";
        }
    }

    private static String readAssetText(Context ctx, String path) throws IOException {
        try (InputStream in = ctx.getAssets().open(path)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /**
     * SKILL.md 的 frontmatter 子集：`---` 包起来、每行一个 {@code key: value}，
     * 值不跨行、可带引号；`parameters` 的值是一段 JSON。
     * 故意只支持这么多——markdown 里塞完整 YAML 解析器不值当。
     */
    static Map<String, String> parseFrontmatter(String markdown) throws IOException {
        String[] lines = markdown.replace("\r\n", "\n").split("\n", -1);
        if (lines.length == 0 || !lines[0].trim().equals("---")) {
            throw new IOException("SKILL.md 必须以 --- 开头");
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.equals("---")) {
                return out;
            }
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String key = line.substring(0, colon).trim();
            String value = line.substring(colon + 1).trim();
            if (value.length() >= 2
                    && ((value.startsWith("\"") && value.endsWith("\""))
                    || (value.startsWith("'") && value.endsWith("'")))) {
                value = value.substring(1, value.length() - 1);
            }
            out.put(key, value);
        }
        throw new IOException("SKILL.md 的 frontmatter 没有结束的 ---");
    }

    private static File pluginDir(Context ctx, String id) {
        int slash = id.indexOf('/');
        return new File(new File(new File(ctx.getFilesDir(), "plugins"), id.substring(0, slash)),
                id.substring(slash + 1));
    }

    private static void writeFile(File dir, String path, byte[] data) throws IOException {
        if (!isSafeRelativePath(path)) {
            throw new IOException("路径非法：" + path);
        }
        File out = new File(dir, path);
        File parent = out.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("mkdirs " + parent);
        }
        Files.write(out.toPath(), data);
    }

    /** 包内路径必须相对、不得越界。 */
    private static boolean isSafeRelativePath(String path) {
        if (path == null || path.isEmpty() || path.startsWith("/") || path.contains("\\")) {
            return false;
        }
        for (String part : path.split("/")) {
            if (part.equals("..") || part.isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private static String sha256Hex(byte[] data) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static List<LocalPlugin> installed(Context ctx) {
        List<LocalPlugin> out = new ArrayList<>();
        File root = new File(ctx.getFilesDir(), "plugins");
        File[] namespaces = root.listFiles(File::isDirectory);
        if (namespaces == null) {
            return out;
        }
        for (File ns : namespaces) {
            File[] names = ns.listFiles(File::isDirectory);
            if (names == null) {
                continue;
            }
            for (File nameDir : names) {
                File manifestFile = new File(nameDir, "manifest.json");
                if (!manifestFile.isFile()) {
                    continue;
                }
                try {
                    String json = new String(Files.readAllBytes(manifestFile.toPath()),
                            StandardCharsets.UTF_8);
                    Manifest m = ManifestParser.parse(json);
                    Map<String, Object> raw = Json.asObject(Json.parse(json));
                    Object exposes = raw.get("exposes");
                    if (exposes == null) {
                        continue;
                    }
                    out.add(new LocalPlugin(m, Json.write(exposes), nameDir));
                } catch (IOException | RuntimeException e) {
                    // 坏包不阻断其它插件；真实实现应把它标成"已损坏"并提示
                }
            }
        }
        return out;
    }

    static List<ToolSpec> toolSpecs(List<LocalPlugin> plugins) {
        List<ToolSpec> specs = new ArrayList<>();
        for (LocalPlugin p : plugins) {
            List<Object> exposes = Json.asArray(Json.parse(p.exposesJson()));
            for (Object item : exposes) {
                Map<String, Object> e = Json.asObject(item);
                String entry = String.valueOf(e.getOrDefault("name", ""));
                if (entry.isEmpty()) {
                    continue;
                }
                String desc = e.get("description") instanceof String s
                        ? s : p.manifest().description();
                Object schema = e.getOrDefault("input_schema", Map.of("type", "object"));
                specs.add(new ToolSpec(p.manifest().id() + ":" + entry, desc, Json.write(schema)));
            }
        }
        return specs;
    }

    /**
     * 在 QuickJS 里跑插件入口：input 是模型给的参数对象，插件必须提供 run(input, entry)。
     * 同一个插件可以有多个 exposes，靠 entry 名区分（老插件只写 run(input) 也能跑）。
     */
    static String run(LocalPlugin plugin, String toolName, String inputJson) {
        File entry = new File(plugin.dir(), plugin.manifest().entry());
        if (!entry.isFile()) {
            throw new PlatformException(ErrorCode.MODULE_NOT_FOUND, "缺少入口 " + entry.getName());
        }
        String source;
        try {
            source = new String(Files.readAllBytes(entry.toPath()), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new PlatformException(ErrorCode.MODULE_NOT_FOUND, e.getMessage());
        }

        String safeInput = inputJson == null || inputJson.isBlank() ? "{}" : inputJson;
        int colon = toolName.lastIndexOf(':');
        String entryName = colon > 0 ? toolName.substring(colon + 1) : "";
        String wrapped = "(function(){\n"
                + "const input = " + safeInput + ";\n"
                + "const entry = " + Json.write(entryName) + ";\n"
                + source + "\n"
                + "if (typeof run !== 'function') { throw new Error('插件必须提供 run(input, entry)'); }\n"
                + "return run(input, entry);\n"
                + "})()";
        return JsRuntime.eval(wrapped);
    }

    static LocalPlugin find(List<LocalPlugin> plugins, String toolName) {
        int idx = toolName.lastIndexOf(':');
        if (idx <= 0) {
            return null;
        }
        String id = toolName.substring(0, idx);
        String entry = toolName.substring(idx + 1);
        for (LocalPlugin p : plugins) {
            if (!p.manifest().id().equals(id)) {
                continue;
            }
            for (Object item : Json.asArray(Json.parse(p.exposesJson()))) {
                Map<String, Object> e = Json.asObject(item);
                if (entry.equals(String.valueOf(e.getOrDefault("name", "")))) {
                    return p;
                }
            }
        }
        return null;
    }

    static Map<String, Object> summary(List<LocalPlugin> plugins) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (LocalPlugin p : plugins) {
            m.put(p.manifest().id(), p.manifest().version());
        }
        return m;
    }
}
