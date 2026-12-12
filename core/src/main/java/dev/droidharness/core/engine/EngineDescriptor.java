package dev.droidharness.core.engine;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/** 引擎的自我描述。内核只依赖这个接口，不认识具体引擎。 */
public record EngineDescriptor(
        String id,
        String version,
        int abi,
        Set<String> features,
        Mediation mediation) {

    public EngineDescriptor {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(mediation, "mediation");
        features = features == null
                ? Collections.emptySet()
                : Collections.unmodifiableSet(new LinkedHashSet<>(features));
    }

    /** JS 引擎家族：quickjs 的需求可由 node 满足，反向不成立。 */
    public boolean isJs() {
        return "quickjs".equals(id) || "node".equals(id);
    }
}
