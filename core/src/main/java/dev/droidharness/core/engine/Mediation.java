package dev.droidharness.core.engine;

/**
 * 裁决粒度。引擎必须如实声明：
 * - PER_CALL：每次能力调用都送上桥，可逐次裁决与归因（quickjs / node / wasm）
 * - PROCESS：黑盒进程，只接受 run 级策略（原生工具），审计只能记整次调用
 */
public enum Mediation {
    PER_CALL,
    PROCESS
}
