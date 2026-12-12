package dev.droidharness.app;

/**
 * 脚本回调 Java 的唯一入口：QuickJS 里的 host.call(name, argsJson) 落到这里。
 * 方法名与签名必须与 cpp/js_jni.c 中的查找保持一致。
 */
public final class Bridge {

    private Bridge() {
    }

    public static String dispatch(String name, String argsJson) {
        return PlatformTools.dispatch(name, argsJson);
    }
}
