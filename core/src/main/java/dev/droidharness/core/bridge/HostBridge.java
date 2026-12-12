package dev.droidharness.core.bridge;

import dev.droidharness.core.audit.AuditEvent;
import dev.droidharness.core.audit.AuditKind;
import dev.droidharness.core.audit.AuditSink;
import dev.droidharness.core.capability.RunContext;
import dev.droidharness.core.error.ErrorCode;
import dev.droidharness.core.error.PlatformException;
import dev.droidharness.core.gateway.CapabilityGateway;
import dev.droidharness.core.json.Json;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 宿主桥。引擎与内核之间唯一的通路：
 *   引擎 → hello/abi 握手 → 一次 ready → 之后 call / log / bye
 * 桥协议里没有“打开磁盘路径”这种消息，所以引擎被攻破也表达不出更多。
 */
public final class HostBridge {

    public static final int ABI = 1;

    private final LineTransport transport;
    private final CapabilityGateway gateway;
    private final AuditSink audit;

    public HostBridge(LineTransport transport, CapabilityGateway gateway, AuditSink audit) {
        this.transport = transport;
        this.gateway = gateway;
        this.audit = audit;
    }

    /** 阻塞跑完一个连接的完整对话。对端关闭或收到 bye 时返回。 */
    public void serve(RunContext ctx) throws IOException {
        Map<String, Object> hello = readFrame("hello");
        Object abiRaw = hello.get("abi");
        long abi = abiRaw instanceof Number n ? n.longValue() : 0;
        if (abi <= 0) {
            throw new PlatformException(ErrorCode.ENGINE_CONTRACT, "hello without abi");
        }
        if (abi > ABI) {
            throw new PlatformException(ErrorCode.ABI_MISMATCH, "engine abi " + abi + " > host abi " + ABI);
        }

        Map<String, Object> ready = new LinkedHashMap<>();
        ready.put("t", "ready");
        ready.put("abi", ABI);
        ready.put("run_id", ctx.runId());
        ready.put("engine", ctx.engineId());
        transport.writeLine(Json.write(ready));

        while (true) {
            String line = transport.readLine();
            if (line == null) {
                return;
            }
            if (line.isBlank()) {
                continue;
            }
            Map<String, Object> frame = parse(line);
            String type = String.valueOf(frame.getOrDefault("t", ""));
            switch (type) {
                case "call" -> handleCall(frame, ctx);
                case "log" -> handleLog(frame, ctx);
                case "bye" -> {
                    transport.writeLine("{\"t\":\"bye\"}");
                    return;
                }
                default -> throw new PlatformException(ErrorCode.ENGINE_CONTRACT, "unknown frame: " + type);
            }
        }
    }

    private Map<String, Object> readFrame(String expectedType) throws IOException {
        String line = transport.readLine();
        if (line == null) {
            throw new PlatformException(ErrorCode.ENGINE_CONTRACT, "engine closed before " + expectedType);
        }
        Map<String, Object> frame = parse(line);
        if (!expectedType.equals(frame.get("t"))) {
            throw new PlatformException(ErrorCode.ENGINE_CONTRACT,
                    "expected " + expectedType + ", got " + frame.get("t"));
        }
        return frame;
    }

    private static Map<String, Object> parse(String line) {
        try {
            return Json.asObject(Json.parse(line));
        } catch (RuntimeException e) {
            throw new PlatformException(ErrorCode.ENGINE_CONTRACT, "malformed frame: " + e.getMessage());
        }
    }

    private void handleCall(Map<String, Object> frame, RunContext ctx) throws IOException {
        Object id = frame.get("id");
        String capability;
        Map<String, Object> args;
        try {
            capability = Json.asString(frame.get("cap"));
            args = frame.get("args") == null ? Map.of() : Json.asObject(frame.get("args"));
        } catch (RuntimeException e) {
            throw new PlatformException(ErrorCode.ENGINE_CONTRACT, "malformed call: " + e.getMessage());
        }

        try {
            Object value = gateway.invoke(capability, args, ctx);
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("t", "result");
            result.put("id", id);
            result.put("value", value);
            transport.writeLine(Json.write(result));
        } catch (PlatformException e) {
            writeError(id, e);
        } catch (RuntimeException e) {
            writeError(id, new PlatformException(ErrorCode.ENGINE_CONTRACT, "capability failed: " + e));
        }
    }

    private void writeError(Object id, PlatformException e) throws IOException {
        Map<String, Object> err = new LinkedHashMap<>();
        err.put("t", "error");
        err.put("id", id);
        err.put("code", e.code().code());
        err.put("message", e.code().userText());
        err.put("detail", e.detail());
        transport.writeLine(Json.write(err));
    }

    private void handleLog(Map<String, Object> frame, RunContext ctx) throws IOException {
        String level = String.valueOf(frame.getOrDefault("level", "info"));
        String msg = String.valueOf(frame.getOrDefault("msg", ""));
        audit.record(new AuditEvent(System.currentTimeMillis(), AuditKind.LOG, ctx.runId(), ctx.pluginId(),
                ctx.engineId(), "log:" + level, "", ctx.triggeredBy(), msg));
    }
}
