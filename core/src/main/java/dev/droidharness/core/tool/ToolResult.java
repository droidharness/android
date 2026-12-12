package dev.droidharness.core.tool;

/** 工具执行结果。非 0 退出码是正常返回值，崩溃 / 被信号杀掉才抛 E_TOOL_EXIT。 */
public record ToolResult(int exitCode, String stdout, String stderr) {
}
