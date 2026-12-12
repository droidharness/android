package dev.droidharness.core;

import dev.droidharness.core.audit.AuditKind;
import dev.droidharness.core.audit.InMemoryAuditSink;
import dev.droidharness.core.bridge.HostBridge;
import dev.droidharness.core.bridge.LineTransport;
import dev.droidharness.core.capability.Capabilities;
import dev.droidharness.core.capability.GrantStore;
import dev.droidharness.core.capability.RunContext;
import dev.droidharness.core.engine.Engine;
import dev.droidharness.core.engine.EngineDescriptor;
import dev.droidharness.core.engine.EngineRegistry;
import dev.droidharness.core.engine.EngineRequirement;
import dev.droidharness.core.engine.LaunchSpec;
import dev.droidharness.core.engine.Mediation;
import dev.droidharness.core.engine.ProbeResult;
import dev.droidharness.core.engine.ResolvedEngine;
import dev.droidharness.core.engine.RunSpec;
import dev.droidharness.core.engine.VersionRange;
import dev.droidharness.core.error.ErrorCode;
import dev.droidharness.core.error.PlatformException;
import dev.droidharness.core.gateway.CapabilityGateway;
import dev.droidharness.core.json.Json;
import dev.droidharness.core.manifest.Kind;
import dev.droidharness.core.manifest.Manifest;
import dev.droidharness.core.manifest.ManifestParser;
import dev.droidharness.core.manifest.Packaging;
import dev.droidharness.core.tool.InMemoryToolRegistry;
import dev.droidharness.core.tool.ToolDescriptor;
import dev.droidharness.core.tool.ToolLauncher;
import dev.droidharness.core.tool.ToolResult;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 自包含测试：不依赖 JUnit / Gradle，`javac` 编完直接 `java` 跑。
 * 覆盖四块契约：JSON、引擎协商、宿主桥、tool.exec、manifest 校验。
 */
public final class CoreTestRunner {

    private static int passed;
    private static final List<String> failures = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        jsonTests();
        versionTests();
        engineRegistryTests();
        bridgeTests();
        toolTests();
        manifestTests();
        netTests();
        toolNameTests();
        modelListTests();
        replyTests();
        contextTests();
        sourceTests();

        System.out.println();
        System.out.println("passed: " + passed + ", failed: " + failures.size());
        for (String f : failures) {
            System.out.println("  FAIL " + f);
        }
        if (!failures.isEmpty()) {
            System.exit(1);
        }
    }

    // ---------------- json ----------------

    static void jsonTests() {
        String src = "{\"a\":[1,2.5,true,null,\"x\\\"y\\n\"],\"b\":{\"c\":-3}}";
        Object v = Json.parse(src);
        Map<String, Object> m = Json.asObject(v);
        T.eq("json array size", 5, Json.asArray(m.get("a")).size());
        T.eq("json long", 1L, Json.asArray(m.get("a")).get(0));
        T.eq("json double", 2.5, Json.asArray(m.get("a")).get(1));
        T.eq("json string unescape", "x\"y\n", Json.asArray(m.get("a")).get(4));
        T.eq("json negative", -3L, Json.asObject(m.get("b")).get("c"));

        String written = Json.write(v);
        T.eq("json roundtrip", src, written);

        boolean threw = false;
        try {
            Json.parse("{} x");
        } catch (RuntimeException e) {
            threw = true;
        }
        T.check("json rejects trailing characters", threw);
    }

    // ---------------- version ----------------

    static void versionTests() {
        T.check("range blank", VersionRange.satisfies("22.1", ""));
        T.check("range gte ok", VersionRange.satisfies("22", ">=22"));
        T.check("range gte fail", !VersionRange.satisfies("21", ">=22"));
        T.check("range pair ok", VersionRange.satisfies("23.4", ">=22 <24"));
        T.check("range pair fail", !VersionRange.satisfies("24.0", ">=22 <24"));
        T.check("range suffix", VersionRange.satisfies("22.0.1-beta", ">=22"));
        T.check("range bare", VersionRange.satisfies("1.2.3", "1.2.3"));
        T.check("range bare fail", !VersionRange.satisfies("1.2.4", "1.2.3"));
    }

    // ---------------- engine registry ----------------

    static void engineRegistryTests() {
        EngineRegistry r = new EngineRegistry()
                .register(engine("quickjs", "0.3.1", 1, Set.of(), true))
                .register(engine("node", "22.4.0", 1, Set.of("worker", "stream", "longrun"), true));

        ResolvedEngine quick = r.resolve(new EngineRequirement("quickjs", ">=0.3", 1));
        T.eq("resolve quickjs", "quickjs", quick.descriptor().id());

        ResolvedEngine stream = r.resolve(new EngineRequirement("node", ">=22", 1, Set.of("stream")));
        T.eq("resolve node with feature", "node", stream.descriptor().id());

        T.throwsCode("unknown engine name", ErrorCode.ENGINE_UNAVAILABLE,
                () -> r.resolve(new EngineRequirement("deno", null, 1)));
        T.throwsCode("missing wasm engine", ErrorCode.ENGINE_UNAVAILABLE,
                () -> r.resolve(new EngineRequirement("wasm", null, 1)));
        T.throwsCode("abi too new", ErrorCode.ABI_MISMATCH,
                () -> r.resolve(new EngineRequirement("quickjs", null, 2)));

        EngineRegistry partialNode = new EngineRegistry()
                .register(engine("node", "22.4.0", 1, Set.of("worker"), true));
        T.throwsCode("missing node feature", ErrorCode.FEATURE_MISSING,
                () -> partialNode.resolve(new EngineRequirement("node", null, 1, Set.of("stream"))));

        EngineRegistry quickjsOnly = new EngineRegistry()
                .register(engine("quickjs", "0.3.1", 1, Set.of(), true));
        T.throwsCode("version too new", ErrorCode.RUNTIME_VERSION,
                () -> quickjsOnly.resolve(new EngineRequirement("quickjs", ">=9.9", 1)));

        // quickjs 需求在只装了 node 的客户端上应回落到 node
        EngineRegistry nodeOnly = new EngineRegistry()
                .register(engine("node", "22.4.0", 1, Set.of("worker", "stream", "longrun"), true));
        T.eq("quickjs falls back to node", "node",
                nodeOnly.resolve(new EngineRequirement("quickjs", null, 1)).descriptor().id());

        // 探测不到就不可用
        EngineRegistry broken = new EngineRegistry().register(engine("quickjs", "0.3.1", 1, Set.of(), false));
        T.throwsCode("probe unavailable", ErrorCode.ENGINE_UNAVAILABLE,
                () -> broken.resolve(new EngineRequirement("quickjs", null, 1)));
    }

    // ---------------- host bridge ----------------

    static void bridgeTests() throws IOException {
        InMemoryAuditSink audit = new InMemoryAuditSink();
        CapabilityGateway gateway = new CapabilityGateway(audit)
                .register(Capabilities.FS_READ, (args, ctx) -> "bytes:" + args.get("path"))
                .register(Capabilities.NET_HTTP, (args, ctx) -> "should-not-run");

        GrantStore grants = new GrantStore().grant(Capabilities.FS_READ);
        RunContext ctx = new RunContext("run-1", "author/demo", "quickjs", grants);

        FakeTransport t = new FakeTransport(
                frame("t", "hello", "abi", 1, "engine", "quickjs"),
                frame("t", "call", "id", 1, "cap", Capabilities.FS_READ, "args", Map.of("path", "a.txt")),
                frame("t", "call", "id", 2, "cap", Capabilities.NET_HTTP, "args", Map.of("url", "x")),
                frame("t", "log", "level", "info", "msg", "hi"),
                frame("t", "bye"));

        new HostBridge(t, gateway, audit).serve(ctx);

        T.eq("bridge output lines", 4, t.out.size());
        T.eq("bridge ready", "ready", Json.asObject(Json.parse(t.out.get(0))).get("t"));
        Map<String, Object> ok = Json.asObject(Json.parse(t.out.get(1)));
        T.eq("bridge result value", "bytes:a.txt", ok.get("value"));
        Map<String, Object> err = Json.asObject(Json.parse(t.out.get(2)));
        T.eq("bridge error code", "E_CAPABILITY_DENIED", err.get("code"));
        T.eq("bridge bye", "bye", Json.asObject(Json.parse(t.out.get(3))).get("t"));

        T.eq("audit: one call", 1L, audit.count(AuditKind.CAPABILITY_CALL));
        T.eq("audit: one denial", 1L, audit.count(AuditKind.CAPABILITY_DENIED));
        T.eq("audit: one log", 1L, audit.count(AuditKind.LOG));

        // abi 过高
        FakeTransport hi = new FakeTransport(frame("t", "hello", "abi", 2));
        T.throwsCode("bridge abi too high", ErrorCode.ABI_MISMATCH,
                () -> new HostBridge(hi, gateway, audit).serve(ctx));

        // 首帧不是 hello
        FakeTransport bad = new FakeTransport(frame("t", "call", "id", 1, "cap", "fs.read"));
        T.throwsCode("bridge without hello", ErrorCode.ENGINE_CONTRACT,
                () -> new HostBridge(bad, gateway, audit).serve(ctx));
    }

    // ---------------- tool.exec ----------------

    static void toolTests() {
        InMemoryAuditSink audit = new InMemoryAuditSink();
        InMemoryToolRegistry registry = new InMemoryToolRegistry()
                .add(new ToolDescriptor("ffprobe", "6.1", false, Set.of()))
                .add(new ToolDescriptor("tar", "1.35", false, Set.of()))
                .add(new ToolDescriptor("surface-tool", "1.0", true, Set.of()));

        List<String> launched = new ArrayList<>();
        ToolLauncher launcher = inv -> {
            launched.add(inv.toolId() + " " + inv.argv());
            return new ToolResult(0, "ok", "");
        };
        var executor = new dev.droidharness.core.tool.ToolExecutor(registry, launcher, audit);

        RunContext granted = new RunContext("run-2", "author/demo", "quickjs",
                new GrantStore().grant(Capabilities.TOOL_EXEC, Set.of("ffprobe")));

        ToolResult r = executor.exec("ffprobe", List.of("-show_format", "in.mp4"), Path.of("/tmp"), 5000, granted);
        T.eq("tool exit", 0, r.exitCode());
        T.eq("tool launched once", 1, launched.size());
        T.eq("tool audit events", 2L, audit.count(AuditKind.TOOL_CALL));

        T.throwsCode("unregistered tool", ErrorCode.TOOL_UNAVAILABLE,
                () -> executor.exec("rm", List.of(), Path.of("/tmp"), 5000, granted));

        T.throwsCode("tool outside scope", ErrorCode.TOOL_DENIED,
                () -> executor.exec("tar", List.of(), Path.of("/tmp"), 5000, granted));

        T.throwsCode("tool not granted", ErrorCode.TOOL_DENIED,
                () -> executor.exec("ffprobe", List.of(), Path.of("/tmp"), 5000,
                        new RunContext("run-3", "author/demo", "quickjs", new GrantStore())));

        // 退出码 137 视为异常终止
        var crashing = new dev.droidharness.core.tool.ToolExecutor(
                new InMemoryToolRegistry().add(new ToolDescriptor("ffprobe", "6.1", false, Set.of())),
                inv -> new ToolResult(137, "", ""), audit);
        T.throwsCode("tool killed", ErrorCode.TOOL_EXIT,
                () -> crashing.exec("ffprobe", List.of(), Path.of("/tmp"), 5000, granted));

        // surface 工具不能走 tool.exec
        RunContext surfaceGrant = new RunContext("run-4", "author/demo", "quickjs",
                new GrantStore().grant(Capabilities.TOOL_EXEC, Set.of("surface-tool")));
        T.throwsCode("surface tool rejected", ErrorCode.TOOL_UNAVAILABLE,
                () -> executor.exec("surface-tool", List.of(), Path.of("/tmp"), 5000, surfaceGrant));
    }

    // ---------------- manifest ----------------

    static void manifestTests() {
        String quickjsDoc = """
                {
                  "id": "author/demo",
                  "version": "1.0.0",
                  "name": "demo",
                  "description": "d",
                  "engine": {"name":"quickjs","abi":1},
                  "entry": "main.js",
                  "files": [{"path":"main.js","sha256":"%s","size":10}],
                  "capabilities": [{"id":"fs.read","scope":["$WORKDIR"],"reason":"读你导入的文件"}],
                  "requires": [{"id":"author/csv-lib","version":"^1.3"}]
                }
                """.formatted("a".repeat(64));

        Manifest m = ManifestParser.parse(quickjsDoc);
        T.eq("manifest id", "author/demo", m.id());
        T.eq("manifest kind", Kind.PLUGIN, m.kind());
        T.eq("manifest packaging", Packaging.BUNDLE, m.packaging());
        T.eq("manifest engine", "quickjs", m.engine().name());
        T.eq("manifest capabilities", 1, m.capabilities().size());
        T.eq("manifest requires", 1, m.requires().size());
        T.eq("manifest default timeout", 60_000L, m.timeoutMillis());

        String wasmBadEntry = quickjsDoc.replace("\"quickjs\"", "\"wasm\"");
        T.throwsCode("wasm entry must be .wasm", ErrorCode.MANIFEST_INVALID,
                () -> ManifestParser.parse(wasmBadEntry));

        T.throwsCode("library must be flat", ErrorCode.MANIFEST_INVALID,
                () -> ManifestParser.parse(quickjsDoc.replace("\"description\": \"d\",",
                        "\"description\": \"d\", \"kind\": \"library\", \"packaging\": \"bundle\",")));

        T.throwsCode("flat needs vendor_lock", ErrorCode.MANIFEST_INVALID,
                () -> ManifestParser.parse(quickjsDoc.replace("\"description\": \"d\",",
                        "\"description\": \"d\", \"packaging\": \"flat\",")));

        T.throwsCode("path escape", ErrorCode.MANIFEST_INVALID,
                () -> ManifestParser.parse(quickjsDoc.replace("\"entry\": \"main.js\"", "\"entry\": \"../x.js\"")));

        T.throwsCode("features on quickjs", ErrorCode.MANIFEST_INVALID,
                () -> ManifestParser.parse(quickjsDoc.replace("\"abi\":1", "\"abi\":1,\"features\":[\"stream\"]")));

        T.throwsCode("bad id", ErrorCode.MANIFEST_INVALID,
                () -> ManifestParser.parse(quickjsDoc.replace("author/demo", "Author/Demo")));

        T.throwsCode("unknown capability", ErrorCode.MANIFEST_INVALID,
                () -> ManifestParser.parse(quickjsDoc.replace("fs.read", "fs.everything")));

        T.throwsCode("bad sha", ErrorCode.MANIFEST_INVALID,
                () -> ManifestParser.parse(quickjsDoc.replace("a".repeat(64), "zz")));
    }

    // ---------------- 网络：DoH 兜底 ----------------

    static void netTests() {
        String doh = "{\"Status\":0,\"Answer\":["
                + "{\"name\":\"api.deepseek.com.\",\"type\":5,\"data\":\"api.deepseek.com.eo.dnse1.com.\"},"
                + "{\"name\":\"api.deepseek.com.eo.dnse1.com.\",\"type\":1,\"data\":\"113.240.66.218\"},"
                + "{\"name\":\"api.deepseek.com.eo.dnse1.com.\",\"type\":1,\"data\":\"175.12.122.167\"},"
                + "{\"name\":\"api.deepseek.com.eo.dnse1.com.\",\"type\":28,\"data\":\"240e::1\"}]}";
        List<String> addrs = dev.droidharness.core.net.Doh.parseAnswers(doh);
        T.eq("doh keeps only A records", 2, addrs.size());
        T.eq("doh first address", "113.240.66.218", addrs.get(0));

        T.eq("doh nxdomain returns empty", 0,
                dev.droidharness.core.net.Doh.parseAnswers("{\"Status\":3}").size());
        T.eq("doh garbage returns empty", 0,
                dev.droidharness.core.net.Doh.parseAnswers("{\"Answer\":\"x\"}").size());
    }

    // ---------------- 工具名规整 ----------------

    static void toolNameTests() {
        T.eq("tool name plugin mapped", "author_clock_clock",
                dev.droidharness.core.agent.ToolNames.of("author.clock:clock"));
        T.eq("tool name builtin unchanged", "device_info",
                dev.droidharness.core.agent.ToolNames.of("device_info"));
        T.check("tool name idempotent",
                dev.droidharness.core.agent.ToolNames.of("author.clock:clock")
                        .equals(dev.droidharness.core.agent.ToolNames.of(
                                dev.droidharness.core.agent.ToolNames.of("author.clock:clock"))));
        T.eq("tool name max length", 64,
                dev.droidharness.core.agent.ToolNames.of("x".repeat(100)).length());
        T.check("tool name validates builtin",
                dev.droidharness.core.agent.ToolNames.isValid("run_javascript"));
        T.check("tool name rejects colon",
                !dev.droidharness.core.agent.ToolNames.isValid("a:b"));
    }

    // ---------------- 模型列表解析 ----------------

    static void modelListTests() {
        String openai = "{\"object\":\"list\",\"data\":[{\"id\":\"gpt-4o-mini\"},"
                + "{\"id\":\"o3-mini\"}]}";
        List<String> a = dev.droidharness.core.agent.ModelList.parse(openai);
        T.eq("models openai size", 2, a.size());
        T.eq("models openai first", "gpt-4o-mini", a.get(0));

        String ollama = "{\"models\":[{\"name\":\"qwen2.5:7b\",\"size\":5},"
                + "{\"name\":\"llama3.2:3b\"}]}";
        List<String> b = dev.droidharness.core.agent.ModelList.parse(ollama);
        T.eq("models ollama size", 2, b.size());
        T.eq("models ollama tag", "qwen2.5:7b", b.get(0));

        T.eq("models garbage empty", 0,
                dev.droidharness.core.agent.ModelList.parse("<html>").size());
        T.eq("models dedupe", 1,
                dev.droidharness.core.agent.ModelList.parse(
                        "{\"data\":[{\"id\":\"a\"},{\"id\":\"a\"}]}").size());
    }

    // ---------------- 订阅源：验签与规范化 ----------------

    static void sourceTests() {
        // RFC 8032 §7.1 测试向量：不依赖任何系统 provider
        T.check("ed25519 rfc8032 test1",
                dev.droidharness.core.source.Ed25519.verify(
                        hex("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a"),
                        hex("e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155"
                                + "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b"),
                        new byte[0]));
        T.check("ed25519 rfc8032 test2",
                dev.droidharness.core.source.Ed25519.verify(
                        hex("3d4017c3e843895a92b70aa74d1b7ebc9c982ccf2ec4968cc0cd55f12af4660c"),
                        hex("92a009a9f0d4cab8720e820b5f642540a2b27b5416503f8fb3762223ebdb69da"
                                + "085ac1e43e15996e458f3613d0f11d8c387b2eaeb4302aeeb00d291612bb0c00"),
                        hex("72")));
        T.check("ed25519 rejects tampered",
                !dev.droidharness.core.source.Ed25519.verify(
                        hex("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a"),
                        hex("e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155"
                                + "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7b100b"),
                        new byte[0]));

        // 规范化：键排序、无空白、整数不带小数点
        T.eq("canonical sorts keys",
                "{\"a\":1,\"b\":[true,null,\"x\"]}",
                dev.droidharness.core.source.CanonicalJson.of(
                        Json.parse("{ \"b\": [true, null, \"x\"], \"a\": 1.0 }")));

        // 一个最小的签名清单：字段不全时应当被拒
        T.throwsCode("source unsigned rejected", ErrorCode.SOURCE_UNTRUSTED, () -> {
            dev.droidharness.core.source.SourceVerifier.verify(
                    dev.droidharness.core.source.SourceDoc.parse(
                            "{\"source_id\":\"t\",\"namespaces\":[\"t\"],\"skills\":[]}"),
                    null);
        });
        T.throwsCode("source bad signature", ErrorCode.SIGNATURE_INVALID, () -> {
            dev.droidharness.core.source.SourceVerifier.verify(
                    dev.droidharness.core.source.SourceDoc.parse("{\"source_id\":\"t\","
                            + "\"namespaces\":[\"t\"],\"skills\":[],"
                            + "\"signature_algorithm\":\"ed25519\","
                            + "\"public_key\":\"AAAA\","
                            + "\"signed\":{\"algorithm\":\"ed25519\",\"signature\":\"AAAA\"}}"),
                    null);
        });

        // 制品：zip 里的文件必须与清单的 files[] 逐个对上，manifest.json 也要一起落盘
        packageTests();
    }

    static void packageTests() {
        byte[] skillMd = "---\nid: t/hello\n---\nbody\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] mainJs = "function run(i){return i;}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String mainSha = dev.droidharness.core.source.SourceVerifier.hex(
                dev.droidharness.core.source.SourceVerifier.sha256(mainJs));
        String skillSha = dev.droidharness.core.source.SourceVerifier.hex(
                dev.droidharness.core.source.SourceVerifier.sha256(skillMd));
        String manifest = "{\"id\":\"t/hello\",\"version\":\"1.0.0\","
                + "\"name\":\"hi\",\"description\":\"d\","
                + "\"engine\":{\"name\":\"quickjs\",\"abi\":1},\"entry\":\"main.js\","
                + "\"files\":[{\"path\":\"main.js\",\"sha256\":\"" + mainSha + "\",\"size\":"
                + mainJs.length + "}]}";
        byte[] manifestBytes = manifest.getBytes(java.nio.charset.StandardCharsets.UTF_8);

        String feed = "{\"id\":\"t/hello\",\"version\":\"1.0.0\",\"name\":\"hi\","
                + "\"package_sha256\":\"\",\"url\":\"http://x/a.zip\",\"files\":["
                + "{\"path\":\"SKILL.md\",\"sha256\":\"" + skillSha + "\",\"size\":" + skillMd.length + "},"
                + "{\"path\":\"main.js\",\"sha256\":\"" + mainSha + "\",\"size\":" + mainJs.length + "}]}";
        dev.droidharness.core.source.SourceDoc.Skill skill =
                dev.droidharness.core.source.SourceDoc
                        .parse("{\"source_id\":\"t\",\"namespaces\":[\"t\"],\"skills\":[" + feed + "]}")
                        .skills.get(0);

        byte[] zip = zipOf(new String[]{"SKILL.md", "main.js", "manifest.json"},
                new byte[][]{skillMd, mainJs, manifestBytes});
        java.util.Map<String, byte[]> files =
                dev.droidharness.core.source.PackageInstaller.verify(skill, zip);
        T.check("package keeps manifest.json", files.containsKey("manifest.json"));
        T.check("package has declared files",
                files.containsKey("SKILL.md") && files.containsKey("main.js"));

        // 改一个字节就该被拒
        byte[] tampered = mainJs.clone();
        tampered[0] ^= 1;
        byte[] badZip = zipOf(new String[]{"SKILL.md", "main.js", "manifest.json"},
                new byte[][]{skillMd, tampered, manifestBytes});
        T.throwsCode("package tampered rejected", ErrorCode.VERSION_IMMUTABLE,
                () -> dev.droidharness.core.source.PackageInstaller.verify(skill, badZip));

        // 内层 manifest 与清单不符也要被拒
        byte[] wrongManifest = manifest.replace("1.0.0", "9.9.9")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] mismatch = zipOf(new String[]{"SKILL.md", "main.js", "manifest.json"},
                new byte[][]{skillMd, mainJs, wrongManifest});
        T.throwsCode("inner manifest mismatch rejected", ErrorCode.VERSION_IMMUTABLE,
                () -> dev.droidharness.core.source.PackageInstaller.verify(skill, mismatch));
    }

    private static byte[] zipOf(String[] names, byte[][] bodies) {
        try {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(out)) {
                for (int i = 0; i < names.length; i++) {
                    zip.putNextEntry(new java.util.zip.ZipEntry(names[i]));
                    zip.write(bodies[i]);
                    zip.closeEntry();
                }
            }
            return out.toByteArray();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] hex(String s) {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    // ---------------- 思考模型响应解析 ----------------

    static void replyTests() {
        String deepseek = "{\"choices\":[{\"message\":{\"content\":\"答案\","
                + "\"reasoning_content\":\"先想一下\"},\"finish_reason\":\"stop\"}]}";
        dev.droidharness.core.agent.LlmReply r =
                dev.droidharness.core.agent.OpenAiCompatClient.parseReply(deepseek);
        T.eq("reply content", "答案", r.content());
        T.eq("reply reasoning", "先想一下", r.reasoning());
        T.check("reply hasReasoning", r.hasReasoning());
        T.eq("reply finish", "stop", r.finishReason());

        String alt = "{\"choices\":[{\"message\":{\"content\":\"x\","
                + "\"reasoning\":\"r2\"}}]}";
        T.eq("reply alt field", "r2",
                dev.droidharness.core.agent.OpenAiCompatClient.parseReply(alt).reasoning());

        String parts = "{\"choices\":[{\"message\":{\"content\":["
                + "{\"type\":\"thinking\",\"text\":\"t1\"},"
                + "{\"type\":\"text\",\"text\":\"final\"}]}}]}";
        dev.droidharness.core.agent.LlmReply p =
                dev.droidharness.core.agent.OpenAiCompatClient.parseReply(parts);
        T.eq("reply parts content", "final", p.content());
        T.eq("reply parts thinking", "t1", p.reasoning());

        String plain = "{\"choices\":[{\"message\":{\"content\":\"hi\"}}]}";
        T.check("reply no reasoning",
                !dev.droidharness.core.agent.OpenAiCompatClient.parseReply(plain).hasReasoning());
    }

    // ---------------- 上下文 ----------------

    static void contextTests() {
        var tr = new dev.droidharness.core.agent.Transcript();
        tr.addUser("u1");
        tr.addAssistant(new dev.droidharness.core.agent.LlmReply("a1", List.of(), "stop"));
        tr.addUser("u2");
        List<Map<String, Object>> view = tr.view("SYS", 0);
        T.eq("ctx view size", 4, view.size());
        T.eq("ctx view system first", "system", view.get(0).get("role"));
        T.eq("ctx view last user", "u2", view.get(3).get("content"));

        // 预算不够就把较早的整轮丢掉，至少留最后一轮
        String big = "x".repeat(100);
        var trim = new dev.droidharness.core.agent.Transcript();
        trim.addUser(big);
        trim.addAssistant(new dev.droidharness.core.agent.LlmReply(big, List.of(), "stop"));
        trim.addUser(big);
        T.eq("ctx trim to last turn", 1, trim.view(null, 250).size());
        T.eq("ctx keep all when budget fits", 3, trim.view(null, 1000).size());

        // assistant(tool_calls) 与它的 tool 结果不能被剪开
        var tool = new dev.droidharness.core.agent.Transcript();
        tool.addUser(big);
        tool.addAssistant(new dev.droidharness.core.agent.LlmReply("",
                List.of(new dev.droidharness.core.agent.ToolCall("c1", "device_info", "{}")),
                "tool_calls"));
        tool.addToolResult("c1", "{\"ok\":true}");
        tool.addAssistant(new dev.droidharness.core.agent.LlmReply("done", List.of(), "stop"));
        tool.addUser("q2");
        List<Map<String, Object>> trimmed = tool.view(null, 30);
        T.eq("ctx tool trim starts at user", "user", trimmed.get(0).get("role"));
        T.eq("ctx tool trim keeps one turn", 1, trimmed.size());

        // 落盘 → 恢复
        String json = Json.write(tool.snapshot());
        var back = new dev.droidharness.core.agent.Transcript();
        back.restore(Json.asArray(Json.parse(json)));
        T.eq("ctx restore size", tool.size(), back.size());

        // 没有配对的 tool 消息在恢复时丢掉，否则下一轮直接 400
        var orphan = new dev.droidharness.core.agent.Transcript();
        orphan.restore(Json.asArray(Json.parse("[{\"role\":\"user\",\"content\":\"hi\"},"
                + "{\"role\":\"tool\",\"tool_call_id\":\"x\",\"content\":\"r\"},"
                + "{\"role\":\"assistant\",\"content\":\"ok\"}]")));
        T.eq("ctx restore drops orphan tool", 2, orphan.size());
    }

    // ---------------- 支撑 ----------------

    static String frame(Object... kv) {
        return Json.write(Json.obj(kv));
    }

    static Engine engine(String id, String version, int abi, Set<String> features, boolean available) {
        return new Engine() {
            @Override
            public EngineDescriptor descriptor() {
                return new EngineDescriptor(id, version, abi, features, Mediation.PER_CALL);
            }

            @Override
            public ProbeResult probe() {
                return available
                        ? ProbeResult.available(version, features)
                        : ProbeResult.missing("native lib missing");
            }

            @Override
            public LaunchSpec prepare(RunSpec run) {
                return new LaunchSpec(List.of(id), Map.of(), run.bridgeEndpoint(), List.of());
            }
        };
    }

    static final class FakeTransport implements LineTransport {
        private final Deque<String> in = new ArrayDeque<>();
        final List<String> out = new ArrayList<>();
        boolean closed;

        FakeTransport(String... lines) {
            for (String l : lines) {
                in.add(l);
            }
        }

        @Override
        public String readLine() {
            return in.poll();
        }

        @Override
        public void writeLine(String line) {
            out.add(line);
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    static final class T {
        static void check(String name, boolean cond) {
            if (cond) {
                passed++;
            } else {
                failures.add(name);
            }
        }

        static void eq(String name, Object expected, Object actual) {
            boolean ok = expected == null ? actual == null : expected.equals(actual);
            if (!ok) {
                failures.add(name + " (expected " + expected + ", got " + actual + ")");
            } else {
                passed++;
            }
        }

        interface Body {
            void run() throws Exception;
        }

        static void throwsCode(String name, ErrorCode expected, Body body) {
            try {
                body.run();
                failures.add(name + " (expected " + expected.code() + ", nothing thrown)");
            } catch (PlatformException e) {
                if (e.code() == expected) {
                    passed++;
                } else {
                    failures.add(name + " (expected " + expected.code() + ", got " + e.code().code() + ")");
                }
            } catch (Exception e) {
                failures.add(name + " (unexpected " + e.getClass().getSimpleName() + ": " + e.getMessage() + ")");
            }
        }
    }
}
