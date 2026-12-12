package dev.droidharness.core.source;

import dev.droidharness.core.error.ErrorCode;
import dev.droidharness.core.error.PlatformException;
import dev.droidharness.core.json.Json;
import dev.droidharness.core.manifest.FileEntry;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 订阅源清单（source.json）的只读视图。字段定义见 docs/schemas/source.schema.json。
 *
 * <p>只负责"读出来"；验签、指纹、命名空间校验在 {@link SourceVerifier}。
 * 解析时保留原始 Map，因为验签要对"去掉 signed 的原始结构"做规范化。
 */
public final class SourceDoc {

    /** 源里的一个包。 */
    public static final class Skill {
        public final String id;
        public final String version;
        public final String name;
        public final String description;
        public final String kind;
        public final String packaging;
        public final String engineName;
        public final String engineVersion;
        public final int abi;
        public final String mediation;
        public final String minClient;
        public final String packageSha256;
        public final long size;
        public final List<FileEntry> files;
        public final String url;
        public final boolean deprecated;

        Skill(String id, String version, String name, String description, String kind,
              String packaging, String engineName, String engineVersion, int abi,
              String mediation, String minClient, String packageSha256, long size,
              List<FileEntry> files, String url, boolean deprecated) {
            this.id = id;
            this.version = version;
            this.name = name;
            this.description = description;
            this.kind = kind;
            this.packaging = packaging;
            this.engineName = engineName;
            this.engineVersion = engineVersion;
            this.abi = abi;
            this.mediation = mediation;
            this.minClient = minClient;
            this.packageSha256 = packageSha256;
            this.size = size;
            this.files = files;
            this.url = url;
            this.deprecated = deprecated;
        }

        public String namespace() {
            int slash = id.indexOf('/');
            return slash > 0 ? id.substring(0, slash) : "";
        }

        public String packageName() {
            int slash = id.indexOf('/');
            return slash > 0 ? id.substring(slash + 1) : id;
        }
    }

    public final String sourceId;
    public final String sourceName;
    public final String sourceDesc;
    public final String sourceVersion;
    public final String updatedAt;
    public final String signatureAlgorithm;
    public final String publicKeyBase64;
    public final String keyFingerprint;
    public final List<String> namespaces;
    public final String minClient;
    public final List<Engine> engines;
    public final List<Skill> skills;
    public final List<String> revokedKeys;
    /** 去掉 signed 之后的原始结构：验签就是对它做规范化。 */
    public final Map<String, Object> signedPayload;
    public final String signatureBase64;
    /** 原始文本，便于原样落盘。 */
    public final String rawJson;

    public static final class Engine {
        public final String name;
        public final int abi;
        public final String version;
        public final String mediation;

        Engine(String name, int abi, String version, String mediation) {
            this.name = name;
            this.abi = abi;
            this.version = version;
            this.mediation = mediation;
        }
    }

    private SourceDoc(String sourceId, String sourceName, String sourceDesc, String sourceVersion,
                      String updatedAt, String signatureAlgorithm, String publicKeyBase64,
                      String keyFingerprint, List<String> namespaces, String minClient,
                      List<Engine> engines, List<Skill> skills, List<String> revokedKeys,
                      Map<String, Object> signedPayload, String signatureBase64, String rawJson) {
        this.sourceId = sourceId;
        this.sourceName = sourceName;
        this.sourceDesc = sourceDesc;
        this.sourceVersion = sourceVersion;
        this.updatedAt = updatedAt;
        this.signatureAlgorithm = signatureAlgorithm;
        this.publicKeyBase64 = publicKeyBase64;
        this.keyFingerprint = keyFingerprint;
        this.namespaces = namespaces;
        this.minClient = minClient;
        this.engines = engines;
        this.skills = skills;
        this.revokedKeys = revokedKeys;
        this.signedPayload = signedPayload;
        this.signatureBase64 = signatureBase64;
        this.rawJson = rawJson;
    }

    public static SourceDoc parse(String json) {
        Map<String, Object> root;
        try {
            root = Json.asObject(Json.parse(json));
        } catch (RuntimeException e) {
            throw new PlatformException(ErrorCode.MANIFEST_INVALID, "源清单不是合法 JSON");
        }

        String sourceId = str(root.get("source_id"));
        if (sourceId.isEmpty()) {
            throw new PlatformException(ErrorCode.MANIFEST_INVALID, "源清单缺 source_id");
        }

        Object signedRaw = root.get("signed");
        Map<String, Object> signed = null;
        if (signedRaw instanceof Map) {
            signed = Json.asObject(signedRaw);
        }

        List<String> namespaces = new ArrayList<>();
        for (Object n : asList(root.get("namespaces"))) {
            namespaces.add(str(n));
        }

        String minClient = "0.0.0";
        List<Engine> engines = new ArrayList<>();
        if (root.get("runtime") instanceof Map) {
            Map<String, Object> runtime = Json.asObject(root.get("runtime"));
            minClient = str(runtime.get("min_client"));
            for (Object e : asList(runtime.get("engines"))) {
                Map<String, Object> em = Json.asObject(e);
                engines.add(new Engine(str(em.get("name")),
                        (int) Json.asLong(em.getOrDefault("abi", 1L)),
                        str(em.get("version")), str(em.get("mediation"))));
            }
        }

        List<Skill> skills = new ArrayList<>();
        for (Object s : asList(root.get("skills"))) {
            skills.add(parseSkill(Json.asObject(s)));
        }

        List<String> revoked = new ArrayList<>();
        for (Object k : asList(root.get("revoked_keys"))) {
            revoked.add(str(k));
        }

        return new SourceDoc(
                sourceId,
                str(root.get("source_name")),
                str(root.get("source_desc")),
                str(root.get("source_version")),
                str(root.get("updated_at")),
                str(root.get("signature_algorithm")),
                str(root.get("public_key")),
                str(root.get("key_fingerprint")),
                namespaces,
                minClient,
                engines,
                skills,
                revoked,
                CanonicalJson.without(root, "signed"),
                signed == null ? "" : str(signed.get("signature")),
                json);
    }

    private static Skill parseSkill(Map<String, Object> m) {
        String engineName = "";
        String engineVersion = "";
        int abi = 1;
        if (m.get("engine") instanceof Map) {
            Map<String, Object> e = Json.asObject(m.get("engine"));
            engineName = str(e.get("name"));
            engineVersion = str(e.get("version"));
            abi = (int) Json.asLong(e.getOrDefault("abi", 1L));
        }
        List<FileEntry> files = new ArrayList<>();
        for (Object f : asList(m.get("files"))) {
            Map<String, Object> fm = Json.asObject(f);
            files.add(new FileEntry(str(fm.get("path")), str(fm.get("sha256")),
                    Json.asLong(fm.getOrDefault("size", 0L))));
        }
        return new Skill(
                str(m.get("id")),
                str(m.get("version")),
                str(m.get("name")),
                str(m.get("description")),
                str(m.getOrDefault("kind", "plugin")),
                str(m.getOrDefault("packaging", "bundle")),
                engineName,
                engineVersion,
                abi,
                str(m.get("mediation")),
                str(m.get("min_client")),
                str(m.get("package_sha256")),
                Json.asLong(m.getOrDefault("size", 0L)),
                files,
                str(m.get("url")),
                Boolean.TRUE.equals(m.get("deprecated")));
    }

    private static List<Object> asList(Object v) {
        return v instanceof List ? Json.asArray(v) : List.of();
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v);
    }
}
