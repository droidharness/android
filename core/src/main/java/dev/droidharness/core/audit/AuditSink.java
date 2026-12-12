package dev.droidharness.core.audit;

/** 审计落地。Android 侧写 SQLite，测试用内存实现。 */
public interface AuditSink {

    void record(AuditEvent event);

    AuditSink NOOP = event -> {
    };
}
