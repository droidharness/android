package dev.droidharness.core.engine;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/** 一次探测的结果。available=false 时 reason 只用于审计，不展示给用户。 */
public record ProbeResult(boolean available, String version, Set<String> features, String reason) {

    public ProbeResult {
        features = features == null
                ? Collections.emptySet()
                : Collections.unmodifiableSet(new LinkedHashSet<>(features));
    }

    public static ProbeResult available(String version, Set<String> features) {
        return new ProbeResult(true, version, features, "");
    }

    public static ProbeResult missing(String reason) {
        return new ProbeResult(false, "", Collections.emptySet(), reason);
    }
}
