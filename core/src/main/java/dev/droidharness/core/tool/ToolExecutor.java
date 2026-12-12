package dev.droidharness.core.tool;

import dev.droidharness.core.audit.AuditEvent;
import dev.droidharness.core.audit.AuditKind;
import dev.droidharness.core.audit.AuditSink;
import dev.droidharness.core.capability.Capabilities;
import dev.droidharness.core.capability.RunContext;
import dev.droidharness.core.error.ErrorCode;
import dev.droidharness.core.error.PlatformException;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/**
 * tool.exec 的唯一实现。三道闸按顺序：
 *   1. 注册表里有这个 id           → 否则 E_TOOL_UNAVAILABLE
 *   2. 本次运行授予了 tool.exec     → 否则 E_TOOL_DENIED
 *   3. scope 里列了这个 id          → 否则 E_TOOL_DENIED
 * 过了三道闸，进程仍由启动器施加 rlimit / Landlock / seccomp。
 */
public final class ToolExecutor {

    private final ToolRegistry registry;
    private final ToolLauncher launcher;
    private final AuditSink audit;

    public ToolExecutor(ToolRegistry registry, ToolLauncher launcher, AuditSink audit) {
        this.registry = registry;
        this.launcher = launcher;
        this.audit = audit;
    }

    public ToolResult exec(String toolId, List<String> argv, Path workDir, long timeoutMillis, RunContext ctx) {
        ToolDescriptor descriptor = registry.find(toolId).orElseThrow(() -> new PlatformException(
                ErrorCode.TOOL_UNAVAILABLE, "tool '" + toolId + "' is not in this client's registry"));

        if (descriptor.surface()) {
            throw new PlatformException(ErrorCode.TOOL_UNAVAILABLE,
                    "tool '" + toolId + "' needs a surface; call media.play instead");
        }

        if (!ctx.grants().hasCapability(Capabilities.TOOL_EXEC)) {
            throw denied(ctx, toolId, "tool.exec not granted");
        }
        Set<String> scope = ctx.grants().scopeOf(Capabilities.TOOL_EXEC);
        if (!scope.isEmpty() && !scope.contains(toolId)) {
            throw denied(ctx, toolId, "not in scope " + scope);
        }

        AuditEvent start = new AuditEvent(System.currentTimeMillis(), AuditKind.TOOL_CALL, ctx.runId(),
                ctx.pluginId(), ctx.engineId(), "tool:" + toolId, workDir.toString(), ctx.triggeredBy(),
                "process-level; argv=" + argv);
        audit.record(start);

        ToolResult result;
        try {
            result = launcher.launch(new ToolInvocation(toolId, argv, workDir, timeoutMillis));
        } catch (IOException e) {
            throw new PlatformException(ErrorCode.TOOL_EXIT, "launch failed: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PlatformException(ErrorCode.TIMEOUT, "interrupted while waiting for " + toolId, e);
        }

        if (result.exitCode() < 0 || result.exitCode() >= 128) {
            throw new PlatformException(ErrorCode.TOOL_EXIT,
                    toolId + " ended abnormally, exit=" + result.exitCode());
        }

        audit.record(new AuditEvent(System.currentTimeMillis(), AuditKind.TOOL_CALL, ctx.runId(), ctx.pluginId(),
                ctx.engineId(), "tool:" + toolId, workDir.toString(), ctx.triggeredBy(),
                "finished, exit=" + result.exitCode()));
        return result;
    }

    private PlatformException denied(RunContext ctx, String toolId, String why) {
        audit.record(new AuditEvent(System.currentTimeMillis(), AuditKind.CAPABILITY_DENIED, ctx.runId(),
                ctx.pluginId(), ctx.engineId(), Capabilities.TOOL_EXEC, toolId, ctx.triggeredBy(), why));
        return new PlatformException(ErrorCode.TOOL_DENIED, toolId + ": " + why);
    }
}
