package dev.droidharness.core.manifest;

import dev.droidharness.core.engine.EngineRequirement;
import dev.droidharness.core.error.ErrorCode;
import dev.droidharness.core.error.PlatformException;
import dev.droidharness.core.json.Json;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * manifest 校验。规则的机器可读权威是 docs/schemas/manifest.schema.json，
 * 这里实现的是同一套约束——改字段先改 schema，再改这里。
 */
public final class ManifestParser {

    private static final Pattern ID = Pattern.compile("^[a-z0-9][a-z0-9-]{1,31}/[a-z0-9][a-z0-9._-]{1,63}$");
    private static final Pattern VERSION = Pattern.compile("^\\d+\\.\\d+\\.\\d+([-+].*)?$");
    private static final Pattern SHA256 = Pattern.compile("^[a-f0-9]{64}$");

    private static final Set<String> ENGINE_NAMES = Set.of("quickjs", "node", "wasm");
    private static final Set<String> NODE_FEATURES = Set.of("worker", "stream", "longrun");
    private static final Set<String> CAPABILITY_IDS = Set.of(
            "fs.read", "fs.write", "net.http", "invoke.plugin", "tool.exec", "media.play",
            "api.package", "api.settings", "api.shell", "api.root");

    private ManifestParser() {
    }

    public static Manifest parse(String json) {
        Object root;
        try {
            root = Json.parse(json);
        } catch (RuntimeException e) {
            throw bad("not valid json: " + e.getMessage());
        }
        return parse(root);
    }

    public static Manifest parse(Object root) {
        Map<String, Object> m;
        try {
            m = Json.asObject(root);
        } catch (RuntimeException e) {
            throw bad("manifest must be an object");
        }

        String id = requireString(m, "id");
        if (!ID.matcher(id).matches()) {
            throw bad("id must look like namespace/name, got '" + id + "'");
        }
        String version = requireString(m, "version");
        if (!VERSION.matcher(version).matches()) {
            throw bad("version must be semver, got '" + version + "'");
        }
        String name = requireString(m, "name");
        String description = requireString(m, "description");

        Kind kind = Kind.PLUGIN;
        if (m.get("kind") != null) {
            String k = Json.asString(m.get("kind"));
            kind = switch (k) {
                case "plugin" -> Kind.PLUGIN;
                case "library" -> Kind.LIBRARY;
                default -> throw bad("kind must be plugin or library, got '" + k + "'");
            };
        }

        Packaging packaging = Packaging.BUNDLE;
        if (m.get("packaging") != null) {
            String p = Json.asString(m.get("packaging"));
            packaging = switch (p) {
                case "bundle" -> Packaging.BUNDLE;
                case "flat" -> Packaging.FLAT;
                default -> throw bad("packaging must be bundle or flat, got '" + p + "'");
            };
        }
        if (kind == Kind.LIBRARY && packaging != Packaging.FLAT) {
            throw bad("library must use packaging=flat, otherwise content dedupe is lost");
        }
        if (packaging == Packaging.FLAT && m.get("vendor_lock") == null) {
            throw bad("packaging=flat requires vendor_lock");
        }

        EngineRequirement engine = parseEngine(m.get("engine"));

        String entry = requireString(m, "entry");
        if (!isSafeRelativePath(entry)) {
            throw bad("entry must be a relative path inside the package, got '" + entry + "'");
        }
        if ("wasm".equals(engine.name()) && !entry.endsWith(".wasm")) {
            throw bad("engine=wasm requires entry to end with .wasm, got '" + entry + "'");
        }

        List<FileEntry> files = parseFiles(m.get("files"));
        List<CapabilityDecl> capabilities = parseCapabilities(m.get("capabilities"));
        List<Require> requires = parseRequires(m.get("requires"));

        long timeout = 60_000L;
        if (m.get("timeout_ms") != null) {
            timeout = Json.asLong(m.get("timeout_ms"));
            if (timeout < 1000 || timeout > 600_000) {
                throw bad("timeout_ms must be within [1000, 600000], got " + timeout);
            }
        }

        return new Manifest(id, version, name, description, kind, packaging, engine, entry,
                files, capabilities, requires, timeout);
    }

    private static EngineRequirement parseEngine(Object raw) {
        if (raw == null) {
            throw bad("engine is required");
        }
        Map<String, Object> e = obj(raw, "engine");
        String name = requireString(e, "name");
        if (!ENGINE_NAMES.contains(name)) {
            throw bad("engine.name must be one of " + ENGINE_NAMES + ", got '" + name + "'");
        }
        long abi = e.get("abi") == null ? 0 : Json.asLong(e.get("abi"));
        if (abi != 1) {
            throw bad("engine.abi must be 1, got " + abi);
        }
        String range = e.get("version") == null ? null : Json.asString(e.get("version"));

        Set<String> features = new LinkedHashSet<>();
        if (e.get("features") != null) {
            for (Object f : Json.asArray(e.get("features"))) {
                String feature = Json.asString(f);
                if (!NODE_FEATURES.contains(feature)) {
                    throw bad("unknown feature '" + feature + "'; allowed " + NODE_FEATURES);
                }
                features.add(feature);
            }
        }
        if (!features.isEmpty() && !"node".equals(name)) {
            throw bad("features are node-only; engine.name=" + name + " cannot declare " + features);
        }
        return new EngineRequirement(name, range, (int) abi, features);
    }

    private static List<FileEntry> parseFiles(Object raw) {
        if (raw == null) {
            throw bad("files is required");
        }
        List<Object> arr = arr(raw, "files");
        if (arr.isEmpty()) {
            throw bad("files must not be empty");
        }
        List<FileEntry> out = new ArrayList<>();
        for (Object item : arr) {
            Map<String, Object> f = obj(item, "files[]");
            String path = requireString(f, "path");
            if (!isSafeRelativePath(path)) {
                throw bad("files[].path must be relative and must not escape: '" + path + "'");
            }
            String sha = requireString(f, "sha256");
            if (!SHA256.matcher(sha).matches()) {
                throw bad("files[].sha256 must be 64 lowercase hex chars: '" + path + "'");
            }
            long size = f.get("size") == null ? 0 : Json.asLong(f.get("size"));
            out.add(new FileEntry(path, sha, size));
        }
        return out;
    }

    private static List<CapabilityDecl> parseCapabilities(Object raw) {
        List<CapabilityDecl> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        for (Object item : arr(raw, "capabilities")) {
            Map<String, Object> c = obj(item, "capabilities[]");
            String capId = requireString(c, "id");
            if (!CAPABILITY_IDS.contains(capId)) {
                throw bad("unknown capability '" + capId + "'; allowed " + CAPABILITY_IDS);
            }
            String reason = requireString(c, "reason");
            if (reason.isBlank()) {
                throw bad("capabilities[].reason must be human readable, got empty");
            }
            Set<String> scope = new LinkedHashSet<>();
            if (c.get("scope") != null) {
                for (Object s : Json.asArray(c.get("scope"))) {
                    scope.add(Json.asString(s));
                }
            }
            out.add(new CapabilityDecl(capId, scope, reason));
        }
        return out;
    }

    private static List<Require> parseRequires(Object raw) {
        List<Require> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        for (Object item : arr(raw, "requires")) {
            Map<String, Object> r = obj(item, "requires[]");
            String rid = requireString(r, "id");
            String range = r.get("version") == null ? null : Json.asString(r.get("version"));
            out.add(new Require(rid, range));
        }
        return out;
    }

    // ---- 小工具 ----

    static boolean isSafeRelativePath(String p) {
        if (p == null || p.isBlank() || p.indexOf('\0') >= 0) {
            return false;
        }
        if (p.startsWith("/") || p.startsWith("\\") || p.contains("\\")) {
            return false;
        }
        for (String seg : p.split("/")) {
            if (seg.isEmpty() || ".".equals(seg) || "..".equals(seg)) {
                return false;
            }
        }
        return true;
    }

    private static String requireString(Map<String, Object> m, String key) {
        Object v = m.get(key);
        if (v == null) {
            throw bad("missing required field '" + key + "'");
        }
        try {
            return Json.asString(v);
        } catch (RuntimeException e) {
            throw bad("field '" + key + "' must be a string");
        }
    }

    private static Map<String, Object> obj(Object raw, String what) {
        try {
            return Json.asObject(raw);
        } catch (RuntimeException e) {
            throw bad(what + " must be an object");
        }
    }

    private static List<Object> arr(Object raw, String what) {
        try {
            return Json.asArray(raw);
        } catch (RuntimeException e) {
            throw bad(what + " must be an array");
        }
    }

    private static PlatformException bad(String detail) {
        return new PlatformException(ErrorCode.MANIFEST_INVALID, detail);
    }
}
