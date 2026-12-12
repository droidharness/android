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

import dev.droidharness.core.error.ErrorCode;
import dev.droidharness.core.error.PlatformException;
import dev.droidharness.core.json.Json;
import dev.droidharness.core.net.HttpFetch;
import dev.droidharness.core.source.PackageInstaller;
import dev.droidharness.core.source.SourceDoc;
import dev.droidharness.core.source.SourceVerifier;

/**
 * 订阅源：拉清单、验签、记住指纹、装包。
 *
 * <p>落盘结构：{@code filesDir/sources/<source_id>/{source.json,meta.json}}。
 * 指纹只在第一次订阅时确认（TOFU），之后每次同步都拿它比对；对不上就是换源，
 * 没有"忽略一次"这条路径。
 */
final class Sources {

    /** 源列表里的一行。error 非空表示上次同步失败，界面上直接给人话。 */
    record Row(String id, String name, String url, String fingerprint, long syncedAt,
               int skills, String error) {
    }

    /** 拉下来的清单 + 指纹，供界面展示"要不要信任"用。 */
    record Fetched(SourceDoc doc, String fingerprint) {
    }

    private Sources() {
    }

    /**
     * 官方源清单地址。只是一个方便入口：仍然要走同一套 fetch → 展示指纹 → 用户确认。
     * 官方仓库还没发版时这里会 404，界面会直接把原因给人看。
     */
    static final String OFFICIAL_FEED =
            "https://github.com/droidharness/plugins/releases/latest/download/source.json";

    static File root(Context ctx) {
        return new File(ctx.getFilesDir(), "sources");
    }

    static File dir(Context ctx, String id) {
        return new File(root(ctx), safeName(id));
    }

    static String safeName(String id) {
        return id.replaceAll("[^a-zA-Z0-9._-]", "_");
    }

    static List<String> ids(Context ctx) {
        File[] dirs = root(ctx).listFiles(File::isDirectory);
        List<String> out = new ArrayList<>();
        if (dirs == null) {
            return out;
        }
        for (File d : dirs) {
            if (new File(d, "meta.json").isFile()) {
                out.add(d.getName());
            }
        }
        out.sort(String::compareTo);
        return out;
    }

    static List<Row> all(Context ctx) {
        List<Row> rows = new ArrayList<>();
        for (String dirName : ids(ctx)) {
            Row row = load(ctx, dirName);
            if (row != null) {
                rows.add(row);
            }
        }
        return rows;
    }

    /** @param dirName 目录名（即 safeName(source_id)） */
    static Row load(Context ctx, String dirName) {
        File dir = new File(root(ctx), dirName);
        try {
            Map<String, Object> meta = Json.asObject(Json.parse(read(new File(dir, "meta.json"))));
            int skills = 0;
            File feed = new File(dir, "source.json");
            if (feed.isFile()) {
                skills = SourceDoc.parse(read(feed)).skills.size();
            }
            return new Row(
                    String.valueOf(meta.getOrDefault("source_id", dirName)),
                    String.valueOf(meta.getOrDefault("source_name", dirName)),
                    String.valueOf(meta.getOrDefault("url", "")),
                    String.valueOf(meta.getOrDefault("fingerprint", "")),
                    Json.asLong(meta.getOrDefault("synced_at", 0L)),
                    skills,
                    String.valueOf(meta.getOrDefault("last_error", "")));
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    static Row find(Context ctx, String sourceId) {
        for (Row r : all(ctx)) {
            if (r.id().equals(sourceId)) {
                return r;
            }
        }
        return null;
    }

    /** 网络 + 验签；不落盘。第一次订阅时 fingerprint 由界面确认。 */
    static Fetched fetch(String url) {
        String trimmed = url == null ? "" : url.trim();
        if (trimmed.isEmpty()) {
            throw new PlatformException(ErrorCode.DOWNLOAD_FAILED, "地址是空的");
        }
        HttpFetch.Response r;
        try {
            r = HttpFetch.get(trimmed, 2 * 1024 * 1024);
        } catch (IOException e) {
            throw new PlatformException(ErrorCode.DOWNLOAD_FAILED, e.getMessage());
        }
        if (!r.ok()) {
            throw new PlatformException(ErrorCode.DOWNLOAD_FAILED, "HTTP " + r.status());
        }
        SourceDoc doc = SourceDoc.parse(r.text());
        SourceVerifier.Verified v = SourceVerifier.verify(doc, null);
        return new Fetched(v.doc(), v.fingerprint());
    }

    /** 同步一个已信任的源：指纹必须与记下的一致。 */
    static void sync(Context ctx, Row row) {
        try {
            FetchResult raw = rawFetch(row.url());
            SourceDoc doc = SourceDoc.parse(raw.body());
            SourceVerifier.Verified v = SourceVerifier.verify(doc, row.fingerprint());
            write(ctx, row.url(), v, raw.body());
        } catch (PlatformException e) {
            markError(ctx, row.id(), e.getMessage());
            throw e;
        }
    }

    private record FetchResult(String body) {
    }

    private static FetchResult rawFetch(String url) {
        try {
            HttpFetch.Response r = HttpFetch.get(url, 2 * 1024 * 1024);
            if (!r.ok()) {
                throw new PlatformException(ErrorCode.DOWNLOAD_FAILED, "HTTP " + r.status());
            }
            return new FetchResult(r.text());
        } catch (IOException e) {
            throw new PlatformException(ErrorCode.DOWNLOAD_FAILED, e.getMessage());
        }
    }

    /** 第一次订阅：把清单与指纹一起记下。 */
    static void trust(Context ctx, String url, Fetched fetched) {
        SourceVerifier.Verified v = SourceVerifier.verify(fetched.doc(), fetched.fingerprint());
        write(ctx, url, v, fetched.doc().rawJson);
    }

    private static void write(Context ctx, String url, SourceVerifier.Verified v, String rawJson) {
        File dir = dir(ctx, v.doc().sourceId);
        try {
            ensureDir(dir);
            Files.write(new File(dir, "source.json").toPath(), rawJson.getBytes(StandardCharsets.UTF_8));
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("source_id", v.doc().sourceId);
            meta.put("source_name", v.doc().sourceName);
            meta.put("url", url);
            meta.put("fingerprint", v.fingerprint());
            meta.put("synced_at", System.currentTimeMillis());
            meta.put("last_error", "");
            Files.write(new File(dir, "meta.json").toPath(),
                    Json.write(meta).getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new PlatformException(ErrorCode.DOWNLOAD_FAILED, "写盘失败：" + e.getMessage());
        }
    }

    private static void markError(Context ctx, String sourceId, String message) {
        File dir = dir(ctx, sourceId);
        File metaFile = new File(dir, "meta.json");
        if (!metaFile.isFile()) {
            return;
        }
        try {
            Map<String, Object> meta = new LinkedHashMap<>(
                    Json.asObject(Json.parse(read(metaFile))));
            meta.put("last_error", message);
            Files.write(metaFile.toPath(), Json.write(meta).getBytes(StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException ignored) {
            // 错误标记失败不影响主流程
        }
    }

    static void delete(Context ctx, String sourceId) {
        deleteRecursively(dir(ctx, sourceId));
    }

    /** 本地缓存的清单（不联网）。 */
    static SourceDoc doc(Context ctx, String sourceId) {
        File feed = new File(dir(ctx, sourceId), "source.json");
        try {
            return SourceDoc.parse(read(feed));
        } catch (IOException e) {
            throw new PlatformException(ErrorCode.SOURCE_UNTRUSTED, "本地没有这个源的清单");
        }
    }

    /**
     * 装一个包：下载制品 → 逐个对 sha256 → 落盘。
     * 安装过程不执行任何东西（没有 post-install）。
     */
    static void install(Context ctx, String sourceId, SourceDoc.Skill skill) {
        HttpFetch.Response r;
        try {
            r = HttpFetch.get(skill.url, PackageInstaller.MAX_TOTAL_BYTES + 1024 * 1024);
        } catch (IOException e) {
            throw new PlatformException(ErrorCode.DOWNLOAD_FAILED, e.getMessage());
        }
        if (!r.ok()) {
            throw new PlatformException(ErrorCode.DOWNLOAD_FAILED, "HTTP " + r.status());
        }
        Map<String, byte[]> files = PackageInstaller.verify(skill, r.body());
        Plugins.installPackage(ctx, skill, files, sourceId);
    }

    static void ensureDir(File dir) throws IOException {
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("mkdirs " + dir);
        }
    }

    static void deleteRecursively(File f) {
        if (f == null || !f.exists()) {
            return;
        }
        File[] children = f.listFiles();
        if (children != null) {
            for (File c : children) {
                deleteRecursively(c);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    static String read(File f) throws IOException {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }
}
