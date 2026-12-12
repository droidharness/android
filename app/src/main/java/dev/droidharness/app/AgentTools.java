package dev.droidharness.app;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dev.droidharness.core.agent.ToolCall;
import dev.droidharness.core.agent.ToolHandler;
import dev.droidharness.core.agent.ToolNames;
import dev.droidharness.core.agent.ToolSpec;
import dev.droidharness.core.capability.RunContext;
import dev.droidharness.core.json.Json;

/**
 * 模型能看到的工具清单 = 内置工具 ∪ 已装插件的 exposes ∪ JS 执行器。
 *
 * <p>插件工具名形如 "<插件 id>:<入口名>"，但模型侧 function name 只允许
 * {@code ^[a-zA-Z0-9_-]{1,64}$}，所以对外用 {@link ToolNames} 规整后的名字，
 * 调用回来时再映射回原名（{@link #llmToRaw}）。
 */
final class AgentTools implements ToolHandler {

    private static final List<String> BUILTIN = List.of("device_info", "fs_list", "run_javascript", "ping");

    private final List<Plugins.LocalPlugin> plugins;
    private final McpTools mcp;
    /** 规整后的名字 → 插件工具原名。 */
    private final Map<String, String> llmToRaw;

    AgentTools(List<Plugins.LocalPlugin> plugins, McpTools mcp) {
        this.plugins = plugins == null ? List.of() : List.copyOf(plugins);
        this.mcp = mcp;

        Map<String, String> map = new LinkedHashMap<>();
        Set<String> used = new HashSet<>(BUILTIN);
        for (ToolSpec spec : Plugins.toolSpecs(this.plugins)) {
            String raw = spec.name();
            String base = ToolNames.of(raw);
            String name = base;
            int n = 2;
            while (used.contains(name)) {
                name = base + "_" + n++;
            }
            used.add(name);
            map.put(name, raw);
        }
        this.llmToRaw = Map.copyOf(map);
    }

    List<ToolSpec> specs() {
        List<ToolSpec> specs = new ArrayList<>(List.of(
                new ToolSpec("device_info",
                        "返回本机信息（型号、Android 版本、ABI、uid、Landlock ABI、内核版本）。",
                        "{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}"),
                new ToolSpec("fs_list",
                        "列出应用私有目录下的文件。path 为相对路径，缺省为根。",
                        "{\"type\":\"object\",\"properties\":{\"path\":{\"type\":\"string\"}},\"additionalProperties\":false}"),
                new ToolSpec("run_javascript",
                        "在本机 QuickJS 沙箱里执行一段 JavaScript 并返回结果（必须 return）。"
                                + "只有纯计算能力：数学、字符串、数组、JSON。"
                                + "没有网络（fetch/XMLHttpRequest 不存在）、没有定时器、没有 console、"
                                + "没有 require、没有文件系统。"
                                + "需要本机信息时用 host.call(name, argsJson) 调 device_info / fs_list。",
                        "{\"type\":\"object\",\"properties\":{\"code\":{\"type\":\"string\"}},"
                                + "\"required\":[\"code\"],\"additionalProperties\":false}")
        ));
        for (ToolSpec spec : Plugins.toolSpecs(plugins)) {
            String name = ToolNames.of(spec.name());
            for (Map.Entry<String, String> e : llmToRaw.entrySet()) {
                if (e.getValue().equals(spec.name())) {
                    name = e.getKey();
                    break;
                }
            }
            specs.add(new ToolSpec(name, spec.description(), spec.parametersJson()));
        }
        if (mcp != null) {
            // MCP 工具：名字已是 mcp__<服务器>__<工具>，定义里不含任何请求头/密钥
            specs.addAll(mcp.specs());
        }
        return specs;
    }

    @Override
    public String handle(ToolCall call, RunContext ctx) {
        String name = call.name();
        String raw = llmToRaw.getOrDefault(name, name);

        Plugins.LocalPlugin plugin = Plugins.find(plugins, raw);
        if (plugin != null) {
            return Plugins.run(plugin, raw, call.argumentsJson());
        }

        if (mcp != null && mcp.handles(name)) {
            return mcp.call(name, call.argumentsJson());
        }

        Map<String, Object> args = parseArgs(call.argumentsJson());
        switch (name) {
            case "run_javascript": {
                Object code = args.get("code");
                if (!(code instanceof String s) || s.isBlank()) {
                    return error("E_TOOL_CALL_INVALID", "run_javascript 需要非空的 code");
                }
                return JsRuntime.eval(s);
            }
            case "device_info":
            case "fs_list":
            case "ping":
                return PlatformTools.dispatch(name, call.argumentsJson());
            default:
                return error("E_TOOL_UNAVAILABLE", "没有这个工具: " + name);
        }
    }

    private static Map<String, Object> parseArgs(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return Json.asObject(Json.parse(json));
        } catch (RuntimeException e) {
            return Map.of();
        }
    }

    private static String error(String code, String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", false);
        m.put("code", code);
        m.put("message", message);
        return Json.write(m);
    }
}
