package dev.droidharness.core.engine;

import dev.droidharness.core.error.ErrorCode;
import dev.droidharness.core.error.PlatformException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 引擎注册表。内核与具体引擎之间的第一层解耦：
 * 加引擎是往这里加一条描述，不是改生命周期。
 */
public final class EngineRegistry {

    /**
     * 需求名 -> 可满足它的引擎 id（按偏好排序）。
     * quickjs 只要求“是 JS + ABI 1 核心面”，所以 node 也能顶；
     * node / wasm 没有替身。
     */
    private static final Map<String, List<String>> PREFERENCE = Map.of(
            "quickjs", List.of("quickjs", "node"),
            "node", List.of("node"),
            "wasm", List.of("wasm"));

    private final Map<String, Engine> engines = new LinkedHashMap<>();

    public EngineRegistry register(Engine engine) {
        String id = engine.descriptor().id();
        if (engines.containsKey(id)) {
            throw new IllegalStateException("engine already registered: " + id);
        }
        engines.put(id, engine);
        return this;
    }

    public List<EngineDescriptor> descriptors() {
        List<EngineDescriptor> out = new ArrayList<>();
        for (Engine e : engines.values()) {
            out.add(e.descriptor());
        }
        return out;
    }

    /**
     * 按需求挑一个引擎。挑不到就给出最能解释原因的错误码：
     * 未知引擎名 / 已注册但探测不到 / ABI 太高 / 版本不满足 / 缺 feature。
     *
     * 版本范围只约束被点名的那个引擎：`quickjs: >=0.3` 回落到 node 时不能
     * 拿 node 的版本号去比对，否则 22 永远满足 >=0.3，语义就错了。
     */
    public ResolvedEngine resolve(EngineRequirement req) {
        List<String> candidates = PREFERENCE.get(req.name());
        if (candidates == null) {
            throw new PlatformException(ErrorCode.ENGINE_UNAVAILABLE,
                    "unknown engine name '" + req.name() + "'");
        }

        PlatformException firstFailure = null;
        for (String id : candidates) {
            Engine engine = engines.get(id);
            if (engine == null) {
                continue;
            }
            EngineDescriptor d = engine.descriptor();
            ProbeResult probe = engine.probe();
            if (!probe.available()) {
                firstFailure = firstFailure != null ? firstFailure : new PlatformException(
                        ErrorCode.ENGINE_UNAVAILABLE, id + " not available: " + probe.reason());
                continue;
            }
            if (req.abi() > d.abi()) {
                firstFailure = firstFailure != null ? firstFailure : new PlatformException(
                        ErrorCode.ABI_MISMATCH, "plugin abi " + req.abi() + " > " + id + " abi " + d.abi());
                continue;
            }
            if (id.equals(req.name()) && !VersionRange.satisfies(probe.version(), req.versionRange())) {
                firstFailure = firstFailure != null ? firstFailure : new PlatformException(
                        ErrorCode.RUNTIME_VERSION, id + " " + probe.version() + " !~ " + req.versionRange());
                continue;
            }
            if (!d.features().containsAll(req.features())) {
                List<String> missing = new ArrayList<>(req.features());
                missing.removeAll(d.features());
                firstFailure = firstFailure != null ? firstFailure : new PlatformException(
                        ErrorCode.FEATURE_MISSING, id + " lacks " + missing);
                continue;
            }
            return new ResolvedEngine(engine, d, probe);
        }

        if (firstFailure != null) {
            throw firstFailure;
        }
        throw new PlatformException(ErrorCode.ENGINE_UNAVAILABLE,
                "no engine satisfies '" + req.name() + "'");
    }
}
