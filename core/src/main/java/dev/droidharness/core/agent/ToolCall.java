package dev.droidharness.core.agent;

/** 模型要求调用的一次工具。argumentsJson 是模型填的参数原文。 */
public record ToolCall(String id, String name, String argumentsJson) {
}
