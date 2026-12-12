package dev.droidharness.app;

import android.content.Context;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dev.droidharness.core.json.Json;

/**
 * APK 下载，**支持断点续传**。
 *
 * <p>半成品落在 {@code filesDir/updates/<版本>.apk.part}，下一次（哪怕应用被杀掉重开）
 * 接着下：
 * <ul>
 *   <li>请求带 {@code Range: bytes=N-}，拿到 206 就续写；</li>
 *   <li>同时带 {@code If-Range}（ETag / Last-Modified），文件变了服务器会返回 200，
 *       这时清空重下——避免把两个版本的字节拼成一个坏包；</li>
 *   <li>416 表示本地已经有全部内容，核对长度后直接收尾。</li>
 * </ul>
 *
 * <p>下载完先核对字节数，再有 sha256（CI 写在 update.json 里）就核对摘要，
 * 都对得上才改名成 {@code .apk}，交给安装器。
 */
final class UpdateDownloader {

    interface Progress {
        void onProgress(long downloaded, long total, boolean resumed);
    }

    private static final Pattern CONTENT_RANGE = Pattern.compile("bytes\\s+\\d+-\\d+/(\\d+)");
    private static final int BUFFER = 64 * 1024;

    private UpdateDownloader() {
    }

    static File dir(Context ctx) {
        File d = new File(ctx.getFilesDir(), "updates");
        if (!d.exists() && !d.mkdirs()) {
            throw new IllegalStateException("建不了 " + d);
        }
        return d;
    }

    /** 该版本最终会落在哪个文件上（下载完成后才有意义）。 */
    static File target(Context ctx, Updates.Release rel) {
        return new File(dir(ctx), "droidharness-" + safe(rel.versionName) + ".apk");
    }

    static File download(Context ctx, Updates.Release rel, Progress cb) throws IOException {
        File base = new File(dir(ctx), "droidharness-" + safe(rel.versionName));
        File apk = new File(base + ".apk");
        File part = new File(base + ".apk.part");
        File metaFile = new File(base + ".meta");

        // 已经下过且校验通过：直接用
        if (apk.isFile() && (rel.apkSize <= 0 || apk.length() == rel.apkSize)
                && verifySha(apk, rel.sha256)) {
            if (cb != null) {
                cb.onProgress(apk.length(), apk.length(), true);
            }
            return apk;
        }

        Map<String, Object> meta = readMeta(metaFile);
        String savedUrl = String.valueOf(meta.getOrDefault("url", ""));
        String etag = String.valueOf(meta.getOrDefault("etag", ""));
        String lastModified = String.valueOf(meta.getOrDefault("lastModified", ""));
        if (!savedUrl.equals(rel.apkUrl)) {
            // 换了下载地址：旧的半成品不可信
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            etag = "";
            lastModified = "";
        }

        IOException last = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                return fetch(rel, apk, part, metaFile, etag, lastModified, attempt > 0, cb);
            } catch (IOException e) {
                last = e;
            }
        }
        throw last == null ? new IOException("下载失败") : last;
    }

    private static File fetch(Updates.Release rel, File apk, File part, File metaFile,
                              String etag, String lastModified, boolean restart,
                              Progress cb) throws IOException {
        long have = !restart && part.isFile() ? part.length() : 0;
        boolean resumed = have > 0;

        HttpURLConnection con = (HttpURLConnection) new URL(rel.apkUrl).openConnection();
        long total;
        try {
            con.setConnectTimeout(20_000);
            con.setReadTimeout(30_000);
            con.setInstanceFollowRedirects(true);
            con.setRequestProperty("User-Agent", "DroidHarness-Updater");
            con.setRequestProperty("Accept", "application/octet-stream");
            if (have > 0) {
                con.setRequestProperty("Range", "bytes=" + have + "-");
                String ifRange = !etag.isEmpty() ? etag : lastModified;
                if (!ifRange.isEmpty()) {
                    con.setRequestProperty("If-Range", ifRange);
                }
            }

            int code = con.getResponseCode();
            if (code == 416 && have > 0) {
                // 本地已经是全部内容（或超了）：核一下长度就收尾
                if (rel.apkSize <= 0 || have == rel.apkSize) {
                    con.disconnect();
                    return finish(apk, part, rel, cb);
                }
                //noinspection ResultOfMethodCallIgnored
                part.delete();
                have = 0;
                con.disconnect();
                return fetch(rel, apk, part, metaFile, "", "", true, cb);
            }
            if (code != 200 && code != 206) {
                throw new IOException("HTTP " + code);
            }
            if (code == 200) {
                // 服务器忽略了 Range（或文件已变）：从头写
                have = 0;
                resumed = false;
            }
            total = totalOf(con, have, rel);
            writeMeta(metaFile, rel.apkUrl,
                    nullToEmpty(con.getHeaderField("ETag")),
                    nullToEmpty(con.getHeaderField("Last-Modified")));

            if (cb != null) {
                cb.onProgress(have, total, resumed);
            }
            try (InputStream in = con.getInputStream();
                 RandomAccessFile out = new RandomAccessFile(part, "rw")) {
                out.setLength(have);
                out.seek(have);
                byte[] buf = new byte[BUFFER];
                long done = have;
                long lastReport = 0;
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    done += n;
                    if (cb != null && (done - lastReport >= 512 * 1024 || done == total)) {
                        lastReport = done;
                        cb.onProgress(done, total, resumed);
                    }
                }
                if (total > 0 && done != total) {
                    throw new IOException("下载不完整：" + done + "/" + total);
                }
            }
        } finally {
            con.disconnect();
        }
        return finish(apk, part, rel, cb);
    }

    /** 校验长度与摘要，通过后改名交付。 */
    private static File finish(File apk, File part, Updates.Release rel, Progress cb)
            throws IOException {
        long size = part.length();
        if (rel.apkSize > 0 && size != rel.apkSize) {
            throw new IOException("大小不对：" + size + "，应为 " + rel.apkSize);
        }
        if (!verifySha(part, rel.sha256)) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw new IOException("校验失败（sha256 不匹配），已丢弃");
        }
        //noinspection ResultOfMethodCallIgnored
        apk.delete();
        if (!part.renameTo(apk)) {
            // 有些实现 rename 会失败，退化成正则拷贝
            Files.copy(part.toPath(), apk.toPath());
            //noinspection ResultOfMethodCallIgnored
            part.delete();
        }
        if (cb != null) {
            cb.onProgress(apk.length(), apk.length(), true);
        }
        return apk;
    }

    private static long totalOf(HttpURLConnection con, long have, Updates.Release rel) {
        String range = con.getHeaderField("Content-Range");
        if (range != null) {
            Matcher m = CONTENT_RANGE.matcher(range);
            if (m.find()) {
                try {
                    return Long.parseLong(m.group(1));
                } catch (NumberFormatException ignored) {
                    // 落到下面
                }
            }
        }
        long len = con.getContentLengthLong();
        if (len > 0) {
            return have + len;
        }
        return rel.apkSize;
    }

    private static boolean verifySha(File file, String expected) {
        if (expected == null || expected.isEmpty() || !file.isFile()) {
            return true;
        }
        try (InputStream in = Files.newInputStream(file.toPath())) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[BUFFER];
            int n;
            while ((n = in.read(buf)) > 0) {
                md.update(buf, 0, n);
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString().equalsIgnoreCase(expected);
        } catch (Exception e) {
            return false;
        }
    }

    private static Map<String, Object> readMeta(File f) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (!f.isFile()) {
            return out;
        }
        try {
            Object root = Json.parse(new String(Files.readAllBytes(f.toPath()),
                    StandardCharsets.UTF_8));
            out.putAll(Json.asObject(root));
        } catch (IOException | RuntimeException ignored) {
            // 坏文件当没有
        }
        return out;
    }

    private static void writeMeta(File f, String url, String etag, String lastModified) {
        try {
            Files.write(f.toPath(), Json.write(Json.obj(
                    "url", url,
                    "etag", etag,
                    "lastModified", lastModified)).getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) {
            // 元数据写不进去只影响下次续传，不影响本次
        }
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private static String safe(String name) {
        String n = name == null ? "" : name.replaceAll("[^0-9A-Za-z._-]", "_");
        return n.isEmpty() ? "nightly" : n;
    }
}
