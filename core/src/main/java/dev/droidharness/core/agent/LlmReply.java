package dev.droidharness.core.agent;

import java.util.List;

/** 模型一轮回复：要么给最终文本，要么给若干工具调用。 */
public record LlmReply(String content, List<ToolCall> toolCalls, String finishReason,
                       String reasoning) {

    public LlmReply {
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
    }

    /** 兼容旧调用方：没有推理内容。 */
    public LlmReply(String content, List<ToolCall> toolCalls, String finishReason) {
        this(content, toolCalls, finishReason, "");
    }

    /** 思考模型的推理过程（reasoning_content / reasoning），界面折叠展示。 */
    @Override
    public String reasoning() {
        return reasoning == null ? "" : reasoning;
    }

    public boolean hasReasoning() {
        return !reasoning().isBlank();
    }

    public boolean wantsTools() {
        return !toolCalls.isEmpty();
    }
}
