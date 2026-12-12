package dev.droidharness.core.audit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/** 测试与本地调试用。 */
public final class InMemoryAuditSink implements AuditSink {

    private final List<AuditEvent> events = new ArrayList<>();

    @Override
    public synchronized void record(AuditEvent event) {
        events.add(event);
    }

    public synchronized List<AuditEvent> all() {
        return Collections.unmodifiableList(new ArrayList<>(events));
    }

    public synchronized List<AuditEvent> where(Predicate<AuditEvent> p) {
        return events.stream().filter(p).collect(Collectors.toList());
    }

    public synchronized long count(AuditKind kind) {
        return events.stream().filter(e -> e.kind() == kind).count();
    }

    public synchronized void clear() {
        events.clear();
    }
}
