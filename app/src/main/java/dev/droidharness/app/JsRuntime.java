package dev.droidharness.app;

/** QuickJS 的 Java 门面。eval 返回 {"ok":true,"value":…} / {"ok":false,"error":"…"}。 */
final class JsRuntime {

    static {
        System.loadLibrary("jsrt");
    }

    private JsRuntime() {
    }

    /** 默认执行预算，与引擎声明的单 run 预算一致。 */
    static final int DEFAULT_TIMEOUT_MS = 5000;

    /**
     * 沙箱预置：不改 C 层，只在脚本前面垫一小段。
     *
     * <p>模型（和大多数 JS 经验）默认以为有 fetch / console / 定时器，写出来就是
     * {@code ReferenceError: fetch is not defined}——对用户来说等于"这助手啥也不会"。
     * 这里给它们一个**说明白的错误**：模型能据此改成"做不到"，用户也能看懂原因。
     * console 直接吞掉，避免日志把结果挤掉。
     */
    private static final String PRELUDE = String.join("\n",
            "var console = { log: function(){}, info: function(){}, warn: function(){},"
                    + " error: function(){}, debug: function(){} };",
            "function fetch(){ throw new Error('沙箱没有网络：fetch 不可用'); }",
            "function XMLHttpRequest(){ throw new Error('沙箱没有网络：XMLHttpRequest 不可用'); }",
            "function WebSocket(){ throw new Error('沙箱没有网络：WebSocket 不可用'); }",
            "function setTimeout(){ throw new Error('沙箱没有定时器：setTimeout 不可用，请用同步代码'); }",
            "function setInterval(){ throw new Error('沙箱没有定时器：setInterval 不可用，请用同步代码'); }",
            "function require(){ throw new Error('沙箱没有模块系统：require 不可用'); }",
            "");

    static String eval(String source) {
        return nativeEval(PRELUDE + source, DEFAULT_TIMEOUT_MS);
    }

    /**
     * 执行一段 JS：内存上限 32 MB、栈 1 MB、超时即中断（引擎内计数，非内核级）。
     * 脚本里只有 host.call(name, argsJson) 一个对外出口。
     */
    static native String nativeEval(String source, int timeoutMs);
}
