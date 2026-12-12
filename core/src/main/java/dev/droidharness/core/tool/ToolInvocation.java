package dev.droidharness.core.tool;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/** 一次工具调用。argv 由平台构造，插件只能给参数。 */
public record ToolInvocation(
        String toolId,
        List<String> argv,
        Path workDir,
        long timeoutMillis) {

    public ToolInvocation {
        Objects.requireNonNull(toolId, "toolId");
        argv = argv == null ? List.of() : List.copyOf(argv);
        Objects.requireNonNull(workDir, "workDir");
    }
}
