package dev.droidharness.app;

import android.content.Context;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.droidharness.core.agent.ToolNames;
import dev.droidharness.core.agent.ToolSpec;
import dev.droidharness.core.error.ErrorCode;
import dev.droidharness.core.error.PlatformException;
import dev.droidharness.core.mcp.McpClient;
import dev.droidharness.core.mcp.McpTool;
import dev.droidharness.core.mcp.SecretRefs;

/**
 * 把 MCP 服务器的工具变成模型能调的工具。
 *
 * <p>名字空间用 {@code mcp__<服务器 id>__<工具名>}，规整成服务端允许的
 * {@code ^[a-zA-Z0-9_-]{1,64}$}。发给模型的只有名字、说明和 inputSchema——
 * **请求头与密钥一个字节都不会出现在工具定义里**。
 */
final class McpTools {

    private record Target(String serverId, String serverName, String url,
                          Map<String, String> headers, String tool) {
    }

    private final Context ctx;
    private final McpSecrets secrets;

    McpTools(Context ctx, McpSecrets secrets) {
        this.ctx = ctx.getApplicationContext();
        this.secrets = secrets;
    }

    /** 名字 → 目标。每次现算：服务器/工具都很少，省掉失效判断。 */
    private Map<String, Target> index() {
        Map<String, Target> out = new LinkedHashMap<>();
        for (McpServers.Server server : McpServers.all(ctx)) {
            if (!server.enabled() || server.url().isBlank()) {
                continue;
            }
            for (McpTool tool : McpServers.cachedTools(ctx, server.id())) {
                String name = ToolNames.of("mcp__" + server.id() + "__" + tool.name());
                out.put(name, new Target(server.id(), server.name(), server.url(),
                        server.headers(), tool.name()));
            }
        }
        return out;
    }

    List<ToolSpec> specs() {
        List<ToolSpec> specs = new ArrayList<>();
        for (Map.Entry<String, Target> e : index().entrySet()) {
            Target t = e.getValue();
            McpTool tool = findTool(t);
            String desc = tool == null || tool.description().isBlank()
                    ? "MCP 工具：" + t.tool() + "（来自 " + t.serverName() + "）"
                    : tool.description();
            specs.add(new ToolSpec(e.getKey(), desc,
                    tool == null ? "{\"type\":\"object\"}" : tool.inputSchemaJson()));
        }
        return specs;
    }

    boolean handles(String name) {
        return index().containsKey(name);
    }

    String call(String name, String argumentsJson) {
        Target target = index().get(name);
        if (target == null) {
            return error("E_TOOL_UNAVAILABLE", "没有这个工具: " + name);
        }
        try {
            Map<String, String> headers = SecretRefs.resolveAll(target.headers(), secrets);
            McpClient client = new McpClient(target.url(), headers);
            client.initialize();
            return client.callTool(target.tool(), argumentsJson);
        } catch (SecretRefs.MissingSecret e) {
            return error(ErrorCode.MCP_SECRET_MISSING.code(), "缺少密钥「" + e.name() + "」，去「MCP 服务器 → 密钥」补上");
        } catch (PlatformException e) {
            return error(e.code().code(), e.detail());
        } catch (RuntimeException e) {
            return error(ErrorCode.MCP_UNAVAILABLE.code(), SecretRefs.scrub(String.valueOf(e.getMessage())));
        }
    }

    /** 联网拉一次 tools/list 并缓存。失败抛 PlatformException（消息已脱敏）。 */
    List<McpTool> refresh(McpServers.Server server) throws PlatformException {
        Map<String, String> headers;
        try {
            headers = SecretRefs.resolveAll(server.headers(), secrets);
        } catch (SecretRefs.MissingSecret e) {
            throw new PlatformException(ErrorCode.MCP_SECRET_MISSING,
                    "缺少密钥「" + e.name() + "」，去「MCP 服务器 → 密钥」补上");
        }
        McpClient client = new McpClient(server.url(), headers);
        List<McpTool> tools = client.connect();
        McpServers.cacheTools(ctx, server.id(), tools);
        return tools;
    }

    /** 未缓存时也尽量看到工具定义（返回 null 表示没有）。 */
    private McpTool findTool(Target t) {
        for (McpTool tool : McpServers.cachedTools(ctx, t.serverId())) {
            if (tool.name().equals(t.tool())) {
                return tool;
            }
        }
        return null;
    }

    private static String error(String code, String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", false);
        m.put("code", code);
        m.put("message", SecretRefs.scrub(message));
        return dev.droidharness.core.json.Json.write(m);
    }
}
