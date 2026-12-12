package dev.droidharness.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dev.droidharness.core.json.Json;

/**
 * 版本渠道与「最新版本」查询。
 *
 * <p>三个渠道对应仓库里三种发布物（见 .github/workflows）：
 * <ul>
 *   <li>stable —— tag 形如 {@code v1.2.3} 的正式 Release；</li>
 *   <li>preview —— {@code v1.2.3-beta.1} 这类 pre-release；</li>
 *   <li>dev —— tag 固定为 {@code nightly}、资产固定为 {@code droidharness-dev.apk} 的夜间构建。</li>
 * </ul>
 *
 * <p>渠道是「上限」而不是「只看这一种」：预览版也会收到新的正式版，夜间版两种都收——
 * 否则用户切到预览版以后，正式版发了新版本反而收不到。
 *
 * <p>版本比较以 versionCode 为准（{@code major*1e6 + minor*1e4 + patch*1e2 + 渠道位}，
 * 见 scripts/version.sh），跟系统装的包一致，不靠字符串比较。
 *
 * <p>夜间版的 tag 里没有版本号，所以优先读发布里的 {@code update.json}
 * （CI 生成，含 versionName / versionCode / sha256）；老发布没有这个资产时，
 * 退化成从发布说明里抠 versionCode，再不行就按资产更新时间比。
 */
final class Updates {

    static final String CHANNEL_STABLE = "stable";
    static final String CHANNEL_PREVIEW = "preview";
    static final String CHANNEL_DEV = "dev";

    static final String PREFS_UI = "ui";
    static final String K_CHANNEL = "update_channel";

    private static final String REPO = "droidharness/android";
    private static final String API =
            "http://127.0.0.1:8765/releases.json"; // TEMP-TEST

    private static final Pattern TAG_STABLE = Pattern.compile("^v(\\d+)\\.(\\d+)\\.(\\d+)$");
    private static final Pattern TAG_PREVIEW =
            Pattern.compile("^v(\\d+)\\.(\\d+)\\.(\\d+)-.+$");
    private static final Pattern CODE_IN_BODY = Pattern.compile("versionCode\\s+(\\d+)");

    private Updates() {
    }

    /** 一个可安装的发布物。 */
    static final class Release {
        final String tag;
        final String versionName;
        final long versionCode;
        final String apkUrl;
        final long apkSize;
        final String sha256;
        final String notes;
        final long builtAt;

        Release(String tag, String versionName, long versionCode, String apkUrl, long apkSize,
                String sha256, String notes, long builtAt) {
            this.tag = tag;
            this.versionName = versionName;
            this.versionCode = versionCode;
            this.apkUrl = apkUrl;
            this.apkSize = apkSize;
            this.sha256 = sha256;
            this.notes = notes;
            this.builtAt = builtAt;
        }
    }

    // ---------------- 当前安装的版本 ----------------

    static String currentVersionName(Context ctx) {
        try {
            return ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    static long currentVersionCode(Context ctx) {
        try {
            PackageInfo info = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return info.getLongVersionCode();
        } catch (PackageManager.NameNotFoundException e) {
            return 0;
        }
    }

    static long currentInstallTime(Context ctx) {
        try {
            PackageInfo info = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return info.lastUpdateTime;
        } catch (PackageManager.NameNotFoundException e) {
            return 0;
        }
    }

    /** 没设置过渠道时按当前版本名推断：装的是夜间版就继续收夜间版。 */
    static String channel(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE);
        String saved = p.getString(K_CHANNEL, "");
        if (CHANNEL_STABLE.equals(saved) || CHANNEL_PREVIEW.equals(saved)
                || CHANNEL_DEV.equals(saved)) {
            return saved;
        }
        String name = currentVersionName(ctx);
        if (name.contains("-dev.")) {
            return CHANNEL_DEV;
        }
        if (name.contains("-")) {
            return CHANNEL_PREVIEW;
        }
        return CHANNEL_STABLE;
    }

    static void setChannel(Context ctx, String channel) {
        ctx.getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE)
                .edit().putString(K_CHANNEL, channel).apply();
    }

    static String channelName(String channel) {
        return switch (channel) {
            case CHANNEL_STABLE -> "正式版";
            case CHANNEL_PREVIEW -> "预览版";
            default -> "夜间版";
        };
    }

    // ---------------- 查询 ----------------

    /** 查该渠道有没有比当前更新的版本；没有就返回 null。 */
    static Release latest(Context ctx, String channel) throws IOException {
        String body = get(API, null);
        List<Object> releases;
        try {
            releases = Json.asArray(Json.parse(body));
        } catch (RuntimeException e) {
            throw new IOException("发布列表不是合法 JSON");
        }

        long installedCode = currentVersionCode(ctx);
        long installedAt = currentInstallTime(ctx);
        Release best = null;
        for (Object item : releases) {
            Map<String, Object> obj = Json.asObject(item);
            if (Boolean.TRUE.equals(obj.get("draft"))) {
                continue;
            }
            Release rel = parse(obj, channel);
            if (rel == null) {
                continue;
            }
            boolean newer = rel.versionCode > 0
                    ? rel.versionCode > installedCode
                    : rel.builtAt > installedAt;
            if (!newer) {
                continue;
            }
            if (best == null || rel.versionCode > best.versionCode) {
                best = rel;
            }
        }
        return best;
    }

    private static Release parse(Map<String, Object> obj, String channel) {
        String tag = str(obj.get("tag_name"));
        boolean prerelease = Boolean.TRUE.equals(obj.get("prerelease"));
        String notes = str(obj.get("body"));

        Matcher stable = TAG_STABLE.matcher(tag);
        Matcher preview = TAG_PREVIEW.matcher(tag);
        String kind;
        String versionName;
        long versionCode;
        if (stable.matches()) {
            kind = CHANNEL_STABLE;
            versionName = tag.substring(1);
            versionCode = codeOf(stable, 0);
        } else if (preview.matches()) {
            kind = CHANNEL_PREVIEW;
            versionName = tag.substring(1);
            versionCode = codeOf(preview, 50);
        } else if ("nightly".equals(tag)) {
            kind = CHANNEL_DEV;
            versionName = "";
            versionCode = 0;
        } else {
            return null;
        }
        // 渠道是「上限」：稳定版只收稳定版，预览版再收预览版，夜间版全收
        boolean allowed = switch (channel) {
            case CHANNEL_STABLE -> kind.equals(CHANNEL_STABLE);
            case CHANNEL_PREVIEW -> !kind.equals(CHANNEL_DEV);
            default -> true;
        };
        if (!allowed) {
            return null;
        }
        // pre-release 标记和 tag 形状不一致时以形状为准（正式版必须是正式 Release）
        if (kind.equals(CHANNEL_STABLE) && prerelease) {
            return null;
        }

        Map<String, Object> apk = null;
        Map<String, Object> meta = null;
        long apkSize = 0;
        long assetAt = 0;
        List<Object> assets = Json.asArray(obj.getOrDefault("assets", List.of()));
        for (Object a : assets) {
            Map<String, Object> asset = Json.asObject(a);
            String name = str(asset.get("name"));
            if (name.equals("update.json")) {
                meta = asset;
            } else if (name.endsWith(".apk")) {
                apk = asset;
                apkSize = Json.asLong(asset.getOrDefault("size", 0));
                assetAt = Math.max(assetAt, parseTime(str(asset.get("updated_at"))));
            }
        }
        if (apk == null) {
            return null;
        }

        String sha256 = "";
        long builtAt = assetAt > 0 ? assetAt : parseTime(str(obj.get("published_at")));
        if (meta != null) {
            // CI 生成的权威版本信息：夜间版只有这里有版本号
            try {
                Map<String, Object> m = Json.asObject(
                        Json.parse(get(str(meta.get("browser_download_url")), null)));
                String name = str(m.get("versionName"));
                long code = Json.asLong(m.getOrDefault("versionCode", 0));
                if (!name.isEmpty() && code > 0) {
                    versionName = name;
                    versionCode = code;
                }
                sha256 = str(m.get("sha256"));
                long at = parseTime(str(m.get("builtAt")));
                if (at > 0) {
                    builtAt = at;
                }
            } catch (IOException | RuntimeException ignored) {
                // update.json 拿不到就退回下面的兜底
            }
        }
        if (versionCode <= 0 && kind.equals(CHANNEL_DEV)) {
            Matcher m = CODE_IN_BODY.matcher(notes == null ? "" : notes);
            if (m.find()) {
                versionCode = Long.parseLong(m.group(1));
            }
            if (versionName.isEmpty()) {
                versionName = "nightly";
            }
        }

        return new Release(tag, versionName, versionCode,
                str(apk.get("browser_download_url")), apkSize, sha256, notes, builtAt);
    }

    private static long codeOf(Matcher m, int offset) {
        long major = Long.parseLong(m.group(1));
        long minor = Long.parseLong(m.group(2));
        long patch = Long.parseLong(m.group(3));
        return major * 1_000_000L + minor * 10_000L + patch * 100L + offset;
    }

    private static long parseTime(String iso) {
        if (iso == null || iso.isEmpty() || "null".equals(iso)) {
            return 0;
        }
        try {
            return Instant.parse(iso).toEpochMilli();
        } catch (RuntimeException e) {
            return 0;
        }
    }

    private static String str(Object v) {
        return v instanceof String s ? s : "";
    }

    /** 极简 GET：只用于 GitHub API 与小体积资产，超时给足但不会无限等。 */
    static String get(String url, String etag) throws IOException {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        try {
            con.setConnectTimeout(15_000);
            con.setReadTimeout(30_000);
            con.setRequestProperty("Accept", "application/vnd.github+json");
            con.setRequestProperty("User-Agent", "DroidHarness-Updater");
            if (etag != null && !etag.isEmpty()) {
                con.setRequestProperty("If-None-Match", etag);
            }
            int code = con.getResponseCode();
            if (code == 304) {
                return "";
            }
            if (code != 200) {
                throw new IOException("HTTP " + code + "：" + url);
            }
            try (InputStream in = con.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[16 * 1024];
                int n;
                int total = 0;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > 4 * 1024 * 1024) {
                        throw new IOException("响应过大");
                    }
                    out.write(buf, 0, n);
                }
                return out.toString(StandardCharsets.UTF_8.name());
            }
        } finally {
            con.disconnect();
        }
    }

    static String humanSize(long bytes) {
        if (bytes <= 0) {
            return "未知大小";
        }
        double mb = bytes / (1024.0 * 1024.0);
        return String.format(Locale.getDefault(), "%.1f MB", mb);
    }
}
