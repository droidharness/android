package dev.droidharness.core.engine;

import java.util.Objects;

/** 协商结果：引擎实例 + 它的自我描述 + 实际探测值（审计要记探测值）。 */
public record ResolvedEngine(Engine engine, EngineDescriptor descriptor, ProbeResult probe) {

    public ResolvedEngine {
        Objects.requireNonNull(engine, "engine");
        Objects.requireNonNull(descriptor, "descriptor");
        Objects.requireNonNull(probe, "probe");
    }
}
