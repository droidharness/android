package dev.droidharness.core.audit;

/** 审计事件种类。只增不改语义。 */
public enum AuditKind {
    RUN_START,
    ENGINE_RESOLVED,
    CAPABILITY_CALL,
    CAPABILITY_DENIED,
    TOOL_CALL,
    LOG,
    RUN_END
}
