package dev.droidharness.core.capability;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 一次运行的授权快照。绑定 (插件, 包摘要, 能力, scope) 的持久化在存储层，
 * 这里只承载本次运行实际裁决用的那一份——改了它不影响已存的授权记录。
 */
public final class GrantStore {

    private final Set<String> capabilities = new LinkedHashSet<>();
    private final Map<String, Set<String>> scopes = new LinkedHashMap<>();

    public GrantStore grant(String capability) {
        return grant(capability, Set.of());
    }

    public GrantStore grant(String capability, Set<String> scope) {
        capabilities.add(capability);
        scopes.put(capability, new LinkedHashSet<>(scope));
        return this;
    }

    public GrantStore revoke(String capability) {
        capabilities.remove(capability);
        scopes.remove(capability);
        return this;
    }

    public boolean hasCapability(String capability) {
        return capabilities.contains(capability);
    }

    /** 空 scope 视为未限定（由 handler 自己再收紧）。 */
    public Set<String> scopeOf(String capability) {
        return Collections.unmodifiableSet(scopes.getOrDefault(capability, Set.of()));
    }

    public Map<String, String> snapshot() {
        Map<String, String> out = new LinkedHashMap<>();
        for (String c : capabilities) {
            Set<String> s = scopes.getOrDefault(c, Set.of());
            out.put(c, s.isEmpty() ? "*" : String.join(",", s));
        }
        return out;
    }
}
