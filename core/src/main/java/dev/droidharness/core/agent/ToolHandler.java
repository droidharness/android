package dev.droidharness.core.agent;

import dev.droidharness.core.capability.RunContext;

/**
 * 工具执行入口。返回的字符串会原样作为 role=tool 的 content 回给模型，
 * 所以失败也要返回结构化 JSON，而不是抛异常把整轮打断。
 */
public interface ToolHandler {

    String handle(ToolCall call, RunContext ctx);
}
