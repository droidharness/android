package dev.droidharness.core.mcp;

/** MCP 服务器暴露的一个工具（tools/list 的条目）。工具名不带服务器前缀。 */
public record McpTool(String name, String description, String inputSchemaJson) {
}
