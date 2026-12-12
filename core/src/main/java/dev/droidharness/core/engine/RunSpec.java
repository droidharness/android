package dev.droidharness.core.engine;

import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;

/** 一次运行的输入。宿主桥端点由平台分配，引擎不许自己造。 */
public record RunSpec(
        String runId,
        String pluginId,
        Path workDir,
        Path packageDir,
        String entry,
        String bridgeEndpoint,
        Map<String, String> grants) {

    public RunSpec {
        Objects.requireNonNull(runId, "runId");
        Objects.requireNonNull(pluginId, "pluginId");
        Objects.requireNonNull(workDir, "workDir");
        Objects.requireNonNull(packageDir, "packageDir");
        Objects.requireNonNull(entry, "entry");
        grants = grants == null ? Map.of() : Map.copyOf(grants);
    }
}
