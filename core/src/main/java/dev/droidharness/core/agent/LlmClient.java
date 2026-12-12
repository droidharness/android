package dev.droidharness.core.agent;

import java.util.List;
import java.util.Map;

/** OpenAI 兼容的 chat/completions。实现可以是 HTTP，也可以是测试用假实现。 */
public interface LlmClient {

    LlmReply chat(List<Map<String, Object>> messages, List<ToolSpec> tools);

    /**
     * 拉服务端的模型列表：先试 OpenAI 的 {@code {base}/models}，
     * 再退到 Ollama 原生的 {@code {origin}/api/tags}。
     * 拿不到就返回空表或抛 {@code E_LLM_UNAVAILABLE}。
     */
    default List<String> listModels() {
        return List.of();
    }
}
