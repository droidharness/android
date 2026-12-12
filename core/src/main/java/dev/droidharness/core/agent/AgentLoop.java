package dev.droidharness.core.agent;

import dev.droidharness.core.audit.AuditEvent;
import dev.droidharness.core.audit.AuditKind;
import dev.droidharness.core.audit.AuditSink;
import dev.droidharness.core.capability.RunContext;
import dev.droidharness.core.error.ErrorCode;
import dev.droidharness.core.error.PlatformException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 对话 → 工具调用 → 执行 → 回填，直到模型给最终回答或触到轮数上限。
 *
 * 与 docs/platform/architecture.md §9.1 一致：
 * - 工具清单只来自调用方给的 ToolSpec（因此只可能来自已装且已授权的插件 + 内置工具）
 * - 每次工具调用都记审计
 * - 工具失败以 role=tool 回填，不打断整轮
 */
public final class AgentLoop {

    public interface Listener {
        default void onAssistant(String text) {
        }

        /**
         * 思考模型的推理过程（DeepSeek reasoning_content 等）。界面应扇叠展示，
         * 不要当正文直接铺开。
         */
        default void onReasoning(String text) {
        }

        default void onToolCall(ToolCall call, String resultJson) {
        }

        default void onStep(int step, int maxSteps) {
        }
    }

    private final LlmClient client;
    private final ToolHandler handler;
    private final List<ToolSpec> tools;
    private final int maxSteps;
    private final AuditSink audit;

    public AgentLoop(LlmClient client, ToolHandler handler, List<ToolSpec> tools, int maxSteps,
                     AuditSink audit) {
        this.client = client;
        this.handler = handler;
        this.tools = tools == null ? List.of() : List.copyOf(tools);
        this.maxSteps = maxSteps <= 0 ? 8 : maxSteps;
        this.audit = audit;
    }

    /** 单轮：不带任何历史。 */
    public String run(String systemPrompt, String userText, RunContext ctx, Listener listener) {
        return run(systemPrompt, null, userText, Transcript.DEFAULT_MAX_CHARS, ctx, listener);
    }

    /**
     * 多轮：{@code transcript} 里的历史会一并送给模型，本轮产生的消息也会追加进去。
     * 传 {@code null} 等价于单轮。
     */
    public String run(String systemPrompt, Transcript transcript, String userText, RunContext ctx,
                      Listener listener) {
        return run(systemPrompt, transcript, userText, Transcript.DEFAULT_MAX_CHARS, ctx, listener);
    }

    /**
     * @param maxChars 上下文预算（字符），按整轮裁剪；&lt;= 0 表示不限。
     */
    public String run(String systemPrompt, Transcript transcript, String userText, int maxChars,
                      RunContext ctx, Listener listener) {
        Transcript history = transcript == null ? new Transcript() : transcript;
        // 先落历史再取视图：UI 落盘时机与消息序列保持一致
        history.addUser(userText);
        List<Map<String, Object>> messages = new ArrayList<>(history.view(systemPrompt, maxChars));

        for (int step = 0; step < maxSteps; step++) {
            listener.onStep(step + 1, maxSteps);

            LlmReply reply = client.chat(messages, tools);
            if (reply.hasReasoning()) {
                listener.onReasoning(reply.reasoning());
            }
            if (!reply.wantsTools()) {
                history.addAssistant(reply);
                listener.onAssistant(reply.content());
                return reply.content();
            }

            history.addAssistant(reply);
            messages.add(Transcript.assistantMessage(reply));

            for (ToolCall call : reply.toolCalls()) {
                String result = invokeSafely(call, ctx);
                history.addToolResult(call.id(), result);
                messages.add(Transcript.toolMessage(call.id(), result));
                // 通知界面放在最后：此时 transcript 已经完整，落盘不会缺 tool 结果
                listener.onToolCall(call, result);
            }
        }

        throw new PlatformException(ErrorCode.AGENT_STEPS, "超过 " + maxSteps + " 轮工具调用");
    }

    private String invokeSafely(ToolCall call, RunContext ctx) {
        String result;
        try {
            result = handler.handle(call, ctx);
            if (result == null) {
                result = "{\"ok\":true,\"value\":null}";
            }
        } catch (PlatformException e) {
            result = "{\"ok\":false,\"code\":\"" + e.code().code() + "\",\"message\":\""
                    + escape(e.detail()) + "\"}";
        } catch (RuntimeException e) {
            result = "{\"ok\":false,\"code\":\"E_TOOL_EXIT\",\"message\":\""
                    + escape(String.valueOf(e)) + "\"}";
        }

        audit.record(new AuditEvent(System.currentTimeMillis(), AuditKind.TOOL_CALL, ctx.runId(),
                ctx.pluginId(), ctx.engineId(), "agent:" + call.name(), "", ctx.triggeredBy(),
                "args=" + truncate(call.argumentsJson()) + " result=" + truncate(result)));
        return result;
    }


    private static String escape(String s) {
        return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
    }

    private static String truncate(String s) {
        if (s == null) {
            return "";
        }
        return s.length() > 400 ? s.substring(0, 400) + "…" : s;
    }
}
