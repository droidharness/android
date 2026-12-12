package dev.droidharness.core.agent;

import java.util.List;

/** 给模型看的工具说明。parametersJson 是 JSON Schema 原文。 */
public record ToolSpec(String name, String description, String parametersJson) {
}
