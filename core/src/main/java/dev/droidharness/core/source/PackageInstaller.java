package dev.droidharness.core.source;

import dev.droidharness.core.error.ErrorCode;
import dev.droidharness.core.error.PlatformException;
import dev.droidharness.core.manifest.FileEntry;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 制品（zip）的校验与展开。
 *
 * <p>安装流程不执行任何东西：只把字节读出来、逐个对 sha256、再落盘。没有 post-install，
 * 也永远不会把文件当脚本跑。
 */
public final class PackageInstaller {

    /** 单个包展开后的上限，防止 zip 炸弹。 */
    public static final int MAX_TOTAL_BYTES = 8 * 1024 * 1024;

    private PackageInstaller() {
    }

    /**
     * 校验 zip 内容是否就是清单里描述的那几个文件。
     *
     * @return 路径 → 字节（只包含清单声明过的文件，顺序与清单一致）
     */
    public static Map<String, byte[]> verify(SourceDoc.Skill skill, byte[] zipBytes) {
        Map<String, byte[]> entries = readZip(zipBytes);

        Map<String, byte[]> out = new LinkedHashMap<>();
        long total = 0;
        for (FileEntry f : skill.files) {
            byte[] data = entries.get(f.path());
            if (data == null) {
                throw new PlatformException(ErrorCode.MANIFEST_INVALID,
                        "制品里缺 " + f.path());
            }
            String actual = SourceVerifier.hex(SourceVerifier.sha256(data));
            if (!actual.equalsIgnoreCase(f.sha256())) {
                throw new PlatformException(ErrorCode.VERSION_IMMUTABLE,
                        f.path() + " 的内容与清单里的 sha256 不一致");
            }
            if (f.size() > 0 && data.length != f.size()) {
                throw new PlatformException(ErrorCode.VERSION_IMMUTABLE,
                        f.path() + " 的大小与清单不一致");
            }
            total += data.length;
            out.put(f.path(), data);
        }
        if (total > MAX_TOTAL_BYTES) {
            throw new PlatformException(ErrorCode.MANIFEST_INVALID, "包太大，已拒绝");
        }

        byte[] manifestBytes = entries.get("manifest.json");
        if (manifestBytes == null) {
            throw new PlatformException(ErrorCode.MANIFEST_INVALID, "制品里没有 manifest.json");
        }
        checkInnerManifest(skill, manifestBytes);
        // manifest.json 不在 files[] 里（它描述 files），但要一起落盘：
        // 客户端装插件时读的就是它。
        out.put("manifest.json", manifestBytes);
        return out;
    }

    /** 包内的 manifest.json 必须说的和源清单一致，否则就是两个东西。 */
    private static void checkInnerManifest(SourceDoc.Skill skill, byte[] manifestBytes) {
        Map<String, Object> m;
        try {
            m = dev.droidharness.core.json.Json.asObject(
                    dev.droidharness.core.json.Json.parse(
                            new String(manifestBytes, StandardCharsets.UTF_8)));
        } catch (RuntimeException e) {
            throw new PlatformException(ErrorCode.MANIFEST_INVALID, "包内 manifest.json 无法解析");
        }
        String id = String.valueOf(m.getOrDefault("id", ""));
        String version = String.valueOf(m.getOrDefault("version", ""));
        if (!id.equals(skill.id) || !version.equals(skill.version)) {
            throw new PlatformException(ErrorCode.VERSION_IMMUTABLE,
                    "包内 manifest 是 " + id + "@" + version + "，与清单不符");
        }
        String pkg = String.valueOf(m.getOrDefault("package_sha256", ""));
        if (!skill.packageSha256.isEmpty() && !pkg.isEmpty()
                && !pkg.equalsIgnoreCase(skill.packageSha256)) {
            throw new PlatformException(ErrorCode.VERSION_IMMUTABLE,
                    "包内的 package_sha256 与清单不符");
        }
    }

    private static Map<String, byte[]> readZip(byte[] zipBytes) {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        long total = 0;
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                if (e.isDirectory()) {
                    continue;
                }
                String name = e.getName();
                if (!isSafeRelativePath(name)) {
                    throw new PlatformException(ErrorCode.PATH_ESCAPE, "包内路径非法：" + name);
                }
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                int n;
                while ((n = in.read(chunk)) > 0) {
                    buf.write(chunk, 0, n);
                    total += n;
                    if (total > MAX_TOTAL_BYTES) {
                        throw new PlatformException(ErrorCode.MANIFEST_INVALID, "包太大，已拒绝");
                    }
                }
                entries.put(name, buf.toByteArray());
            }
        } catch (IOException ex) {
            throw new PlatformException(ErrorCode.MANIFEST_INVALID, "制品不是合法 zip：" + ex.getMessage());
        }
        return entries;
    }

    public static boolean isSafeRelativePath(String path) {
        if (path == null || path.isEmpty() || path.startsWith("/") || path.contains("\\")) {
            return false;
        }
        for (String part : path.split("/")) {
            if (part.isEmpty() || part.equals("..") || part.equals(".")) {
                return false;
            }
        }
        return true;
    }

    /** 校验通过的包，展开到某个目录（调用方负责先清空/备份）。 */
    public static void extract(Map<String, byte[]> files, java.io.File dir) throws IOException {
        for (Map.Entry<String, byte[]> e : files.entrySet()) {
            java.io.File out = new java.io.File(dir, e.getKey());
            java.io.File parent = out.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                throw new IOException("mkdirs " + parent);
            }
            java.nio.file.Files.write(out.toPath(), e.getValue());
        }
    }

    /** 清单里声明的路径列表，便于核对"包里是不是只有这些"。 */
    public static List<String> declaredPaths(SourceDoc.Skill skill) {
        List<String> out = new ArrayList<>();
        for (FileEntry f : skill.files) {
            out.add(f.path());
        }
        return out;
    }
}
