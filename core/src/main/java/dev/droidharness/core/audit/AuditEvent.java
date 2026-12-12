package dev.droidharness.core.audit;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 一条审计事件。triggeredBy 用来把 library 触发的调用归到主机插件上：
 * triggered_by=lib:author/csv-lib@1.3:fetchRemote
 */
public record AuditEvent(
        long atMillis,
        AuditKind kind,
        String runId,
        String pluginId,
        String engineId,
        String subject,
        String target,
        String triggeredBy,
        String detail) {

    public Map<String, Object> toJsonObject() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("at", atMillis);
        m.put("kind", kind.name());
        m.put("run_id", runId);
        m.put("plugin", pluginId);
        m.put("engine", engineId);
        m.put("subject", subject);
        m.put("target", target);
        m.put("triggered_by", triggeredBy);
        m.put("detail", detail);
        return m;
    }
}
