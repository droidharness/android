package dev.droidharness.core.gateway;

import dev.droidharness.core.audit.AuditEvent;
import dev.droidharness.core.audit.AuditKind;
import dev.droidharness.core.audit.AuditSink;
import dev.droidharness.core.capability.RunContext;
import dev.droidharness.core.error.ErrorCode;
import dev.droidharness.core.error.PlatformException;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 能力的唯一入口。先查授权，再查是否注册过处理者，最后执行；每次调用都记审计。
 * 引擎攻破也绕不过这里：桥协议里只有“调某能力”这一种消息。
 */
public final class CapabilityGateway {

    public interface Handler {
        Object handle(Map<String, Object> args, RunContext ctx);
    }

    private final AuditSink audit;
    private final Map<String, Handler> handlers = new LinkedHashMap<>();

    public CapabilityGateway(AuditSink audit) {
        this.audit = audit;
    }

    public CapabilityGateway register(String capability, Handler handler) {
        handlers.put(capability, handler);
        return this;
    }

    public boolean supports(String capability) {
        return handlers.containsKey(capability);
    }

    public Object invoke(String capability, Map<String, Object> args, RunContext ctx) {
        Map<String, Object> safeArgs = args == null ? Map.of() : args;
        if (!ctx.grants().hasCapability(capability)) {
            audit.record(event(AuditKind.CAPABILITY_DENIED, ctx, capability, target(safeArgs),
                    "not granted on this run"));
            throw new PlatformException(ErrorCode.CAPABILITY_DENIED, capability);
        }
        Handler handler = handlers.get(capability);
        if (handler == null) {
            audit.record(event(AuditKind.CAPABILITY_DENIED, ctx, capability, target(safeArgs),
                    "no handler registered (undeclared)"));
            throw new PlatformException(ErrorCode.CAPABILITY_UNDECLARED, capability);
        }
        audit.record(event(AuditKind.CAPABILITY_CALL, ctx, capability, target(safeArgs), ""));
        return handler.handle(safeArgs, ctx);
    }

    private static String target(Map<String, Object> args) {
        Object t = args.get("target");
        if (t == null) {
            t = args.get("url");
        }
        if (t == null) {
            t = args.get("path");
        }
        return t == null ? "" : String.valueOf(t);
    }

    private static AuditEvent event(AuditKind kind, RunContext ctx, String subject, String target, String detail) {
        return new AuditEvent(System.currentTimeMillis(), kind, ctx.runId(), ctx.pluginId(), ctx.engineId(),
                subject, target, ctx.triggeredBy(), detail);
    }
}
