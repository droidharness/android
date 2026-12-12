package dev.droidharness.core.capability;

import java.util.Objects;

/**
 * 一次调用的上下文。triggeredBy 为空表示插件自己的代码在调；
 * 由 library 触发时填 "lib:<source>/<id>@<version>:<symbol>"，审计据此归因。
 */
public final class RunContext {

    private final String runId;
    private final String pluginId;
    private final String engineId;
    private final GrantStore grants;
    private final String triggeredBy;

    public RunContext(String runId, String pluginId, String engineId, GrantStore grants) {
        this(runId, pluginId, engineId, grants, null);
    }

    private RunContext(String runId, String pluginId, String engineId, GrantStore grants, String triggeredBy) {
        this.runId = Objects.requireNonNull(runId, "runId");
        this.pluginId = Objects.requireNonNull(pluginId, "pluginId");
        this.engineId = engineId == null ? "" : engineId;
        this.grants = Objects.requireNonNull(grants, "grants");
        this.triggeredBy = triggeredBy;
    }

    public RunContext withTriggeredBy(String triggeredBy) {
        return new RunContext(runId, pluginId, engineId, grants, triggeredBy);
    }

    public String runId() {
        return runId;
    }

    public String pluginId() {
        return pluginId;
    }

    public String engineId() {
        return engineId;
    }

    public GrantStore grants() {
        return grants;
    }

    public String triggeredBy() {
        return triggeredBy;
    }
}
