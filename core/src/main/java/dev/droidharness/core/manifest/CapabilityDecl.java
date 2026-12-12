package dev.droidharness.core.manifest;

import java.util.Objects;
import java.util.Set;

/** 一条能力声明：id + scope + 给用户看的人话 reason。 */
public record CapabilityDecl(String id, Set<String> scope, String reason) {

    public CapabilityDecl {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(reason, "reason");
        scope = scope == null ? Set.of() : Set.copyOf(scope);
    }
}
