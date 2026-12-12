package dev.droidharness.core.error;

/**
 * 稳定错误码。与 docs/schemas/errors.json 保持一一对应；
 * 新增码先改 schema 与 docs/platform/features.md §3。
 */
public enum ErrorCode {

    ENGINE_UNAVAILABLE("E_ENGINE_UNAVAILABLE", "当前客户端不支持该插件要求的引擎", false),
    ENGINE_CONTRACT("E_ENGINE_CONTRACT", "引擎异常，请升级客户端", false),
    ABI_MISMATCH("E_ABI_MISMATCH", "插件太新，请升级客户端", false),
    RUNTIME_VERSION("E_RUNTIME_VERSION", "请升级客户端", false),
    FEATURE_MISSING("E_FEATURE_MISSING", "该插件需要 Node 引擎或某项扩展能力", false),

    MODULE_NOT_FOUND("E_MODULE_NOT_FOUND", "插件缺少模块，请重新安装", false),
    LIBRARY_MISSING("E_LIBRARY_MISSING", "缺少共享库，点此安装", true),
    LIBRARY_CONFLICT("E_LIBRARY_CONFLICT", "插件之间所需的共享库版本不兼容", false),

    CAPABILITY_DENIED("E_CAPABILITY_DENIED", "缺少授权", true),
    CAPABILITY_UNDECLARED("E_CAPABILITY_UNDECLARED", "插件试图越权（已拦截并记录）", false),

    TOOL_UNAVAILABLE("E_TOOL_UNAVAILABLE", "当前客户端没有该工具", false),
    TOOL_DENIED("E_TOOL_DENIED", "你未授权使用该工具", true),
    TOOL_EXIT("E_TOOL_EXIT", "工具执行失败", false),

    LLM_UNAVAILABLE("E_LLM_UNAVAILABLE", "连不上模型服务，检查 base URL 与网络", true),
    LLM_AUTH("E_LLM_AUTH", "API Key 不对，或没开通该模型", true),
    LLM_REQUEST("E_LLM_REQUEST", "模型服务拒绝了这次请求（参数/工具定义不合法）", false),
    LLM_RESPONSE("E_LLM_RESPONSE", "模型返回无法解析，已中止本轮", false),
    AGENT_STEPS("E_AGENT_STEPS", "本次会话步骤过多，已停止", false),
    TOOL_CALL_INVALID("E_TOOL_CALL_INVALID", "模型给出的参数不合法，已拒绝执行", false),

    PLAYER_UNAVAILABLE("E_PLAYER_UNAVAILABLE", "当前客户端没有可用的播放器", false),

    SOURCE_UNTRUSTED("E_SOURCE_UNTRUSTED", "这个源不可信，已拒绝", false),
    SIGNATURE_INVALID("E_SIGNATURE_INVALID", "源清单的签名不对，可能是被改过", false),
    FINGERPRINT_CHANGED("E_FINGERPRINT_CHANGED", "源的公钥变了，核对后手动替换", false),
    NAMESPACE_VIOLATION("E_NAMESPACE_VIOLATION", "包名占了别人的命名空间，已拒绝", false),
    VERSION_IMMUTABLE("E_VERSION_IMMUTABLE", "同一版本的内容被换过，已拒绝", false),
    DOWNLOAD_FAILED("E_DOWNLOAD_FAILED", "下载失败，检查网络后重试", true),

    MCP_UNAVAILABLE("E_MCP_UNAVAILABLE", "连不上这个 MCP 服务器，检查地址与网络", true),
    MCP_AUTH("E_MCP_AUTH", "MCP 服务器拒绝了鉴权，检查密钥与请求头", true),
    MCP_PROTOCOL("E_MCP_PROTOCOL", "MCP 服务器的回应不合协议，已中止", false),
    MCP_TOOL_FAILED("E_MCP_TOOL_FAILED", "MCP 工具执行失败", false),
    MCP_SECRET_MISSING("E_MCP_SECRET_MISSING", "缺少这个 MCP 服务器要用的密钥", true),

    PATH_ESCAPE("E_PATH_ESCAPE", "插件试图访问工作目录外的文件", false),
    MANIFEST_INVALID("E_MANIFEST_INVALID", "包清单不合法，已拒绝", false),
    TIMEOUT("E_TIMEOUT", "运行超时", false),
    RLIMIT("E_RLIMIT", "插件超出资源限制", false);

    private final String code;
    private final String userText;
    private final boolean actionable;

    ErrorCode(String code, String userText, boolean actionable) {
        this.code = code;
        this.userText = userText;
        this.actionable = actionable;
    }

    public String code() {
        return code;
    }

    /** 界面直接展示的人话；带占位符的由调用方补参数。 */
    public String userText() {
        return userText;
    }

    /** 用户能否自己解决（去授权页 / 去安装缺的库）。 */
    public boolean actionable() {
        return actionable;
    }

    public static ErrorCode fromCode(String code) {
        for (ErrorCode c : values()) {
            if (c.code.equals(code)) {
                return c;
            }
        }
        throw new IllegalArgumentException("unknown error code: " + code);
    }
}
