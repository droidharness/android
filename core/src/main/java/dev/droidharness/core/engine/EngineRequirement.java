package dev.droidharness.core.engine;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * 插件在 manifest 里声明的引擎需求。它是需求不是绑定：
 * name=quickjs 只表示“负载是 JS，需要 ABI 1 核心面”。
 */
public record EngineRequirement(
        String name,
        String versionRange,
        int abi,
        Set<String> features) {

    public EngineRequirement {
        Objects.requireNonNull(name, "name");
        features = features == null
                ? Collections.emptySet()
                : Collections.unmodifiableSet(new LinkedHashSet<>(features));
    }

    public EngineRequirement(String name, String versionRange, int abi) {
        this(name, versionRange, abi, Set.of());
    }
}
