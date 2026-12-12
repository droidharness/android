package dev.droidharness.core.manifest;

import java.util.Objects;

/** requires 的一项。不做传递解析，只按范围取最大下界。 */
public record Require(String id, String versionRange) {

    public Require {
        Objects.requireNonNull(id, "id");
    }
}
