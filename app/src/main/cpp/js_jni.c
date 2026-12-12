#include <jni.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include "quickjs.h"

/**
 * QuickJS 的 JNI 外壳。
 *
 * 契约（对 Java 侧）：
 *   eval(source) -> {"ok":true,"value":<json>} 或 {"ok":false,"error":"..."}
 *
 * 脚本里可以用 host.call(name, argsJson)：它同步回调到 Java 的
 * Bridge.dispatch(name, argsJson)，返回值原样作为字符串交回脚本。
 * 这样"模型生成脚本 → 脚本调平台工具"依旧走能力代理，不新开一条特权路。
 */

static JavaVM *g_vm = NULL;
static jclass g_bridge = NULL;
static jmethodID g_dispatch = NULL;

/* 资源上限：内存与栈由 QuickJS 自己卡，时长靠中断回调。 */
#define JS_MEMORY_LIMIT (32u * 1024u * 1024u)
#define JS_STACK_LIMIT  (1024u * 1024u)

static int64_t g_deadline_ms = 0;

static int64_t now_ms(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (int64_t) ts.tv_sec * 1000 + ts.tv_nsec / 1000000;
}

static int js_interrupt(JSRuntime *rt, void *opaque) {
    (void) rt;
    (void) opaque;
    return now_ms() > g_deadline_ms;
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void) reserved;
    g_vm = vm;

    JNIEnv *env = NULL;
    if ((*vm)->GetEnv(vm, (void **) &env, JNI_VERSION_1_6) != JNI_OK || env == NULL) {
        return JNI_VERSION_1_6; /* 不阻断加载：host.call 会返回错误串 */
    }

    jclass local = (*env)->FindClass(env, "dev/droidharness/app/Bridge");
    if (local == NULL) {
        (*env)->ExceptionClear(env);
        return JNI_VERSION_1_6;
    }
    g_bridge = (jclass) (*env)->NewGlobalRef(env, local);
    (*env)->DeleteLocalRef(env, local);

    if (g_bridge != NULL) {
        g_dispatch = (*env)->GetStaticMethodID(
                env, g_bridge, "dispatch",
                "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;");
        if (g_dispatch == NULL) {
            (*env)->ExceptionClear(env);
        }
    }
    return JNI_VERSION_1_6;
}

static void json_escape(const char *in, char *out, size_t cap) {
    size_t o = 0;
    for (size_t i = 0; in != NULL && in[i] != '\0' && o + 8 < cap; i++) {
        unsigned char c = (unsigned char) in[i];
        switch (c) {
            case '"': out[o++] = '\\'; out[o++] = '"'; break;
            case '\\': out[o++] = '\\'; out[o++] = '\\'; break;
            case '\n': out[o++] = '\\'; out[o++] = 'n'; break;
            case '\r': out[o++] = '\\'; out[o++] = 'r'; break;
            case '\t': out[o++] = '\\'; out[o++] = 't'; break;
            default:
                if (c < 0x20) {
                    o += (size_t) snprintf(out + o, cap - o, "\\u%04x", c);
                } else {
                    out[o++] = (char) c;
                }
        }
    }
    out[o] = '\0';
}

/** host.call(name, argsJson) -> String */
static JSValue js_host_call(JSContext *ctx, JSValueConst this_val, int argc,
                            JSValueConst *argv) {
    (void) this_val;
    if (argc < 2) {
        return JS_ThrowTypeError(ctx, "host.call(name, argsJson)");
    }

    const char *name = JS_ToCString(ctx, argv[0]);
    const char *args = JS_ToCString(ctx, argv[1]);
    if (name == NULL || args == NULL) {
        if (name != NULL) JS_FreeCString(ctx, name);
        if (args != NULL) JS_FreeCString(ctx, args);
        return JS_ThrowTypeError(ctx, "host.call: 参数必须是字符串");
    }

    char *result_utf = NULL;
    JNIEnv *env = NULL;
    if (g_vm != NULL && g_bridge != NULL && g_dispatch != NULL &&
        (*g_vm)->GetEnv(g_vm, (void **) &env, JNI_VERSION_1_6) == JNI_OK) {
        jstring jn = (*env)->NewStringUTF(env, name);
        jstring ja = (*env)->NewStringUTF(env, args);
        jstring jr = (jstring) (*env)->CallStaticObjectMethod(env, g_bridge, g_dispatch, jn, ja);
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
        if (jr != NULL) {
            const char *s = (*env)->GetStringUTFChars(env, jr, NULL);
            if (s != NULL) {
                size_t n = strlen(s);
                result_utf = (char *) malloc(n + 1);
                if (result_utf != NULL) {
                    memcpy(result_utf, s, n + 1);
                }
                (*env)->ReleaseStringUTFChars(env, jr, s);
            }
            (*env)->DeleteLocalRef(env, jr);
        }
        (*env)->DeleteLocalRef(env, jn);
        (*env)->DeleteLocalRef(env, ja);
    }

    JSValue out = JS_NewString(ctx, result_utf != NULL ? result_utf
                                                       : "{\"error\":\"host bridge unavailable\"}");
    free(result_utf);
    JS_FreeCString(ctx, name);
    JS_FreeCString(ctx, args);
    return out;
}

JNIEXPORT jstring JNICALL
Java_dev_droidharness_app_JsRuntime_nativeEval(JNIEnv *env, jclass clazz, jstring source,
                                               jint timeoutMs) {
    (void) clazz;
    static char envelope[65536];

    if (source == NULL) {
        return (*env)->NewStringUTF(env, "{\"ok\":false,\"error\":\"empty source\"}");
    }

    const char *code = (*env)->GetStringUTFChars(env, source, NULL);
    if (code == NULL) {
        return (*env)->NewStringUTF(env, "{\"ok\":false,\"error\":\"bad source\"}");
    }

    JSRuntime *rt = JS_NewRuntime();
    if (rt == NULL) {
        (*env)->ReleaseStringUTFChars(env, source, code);
        return (*env)->NewStringUTF(env, "{\"ok\":false,\"error\":\"quickjs runtime\"}");
    }
    JSContext *ctx = JS_NewContext(rt);
    if (ctx == NULL) {
        JS_FreeRuntime(rt);
        (*env)->ReleaseStringUTFChars(env, source, code);
        return (*env)->NewStringUTF(env, "{\"ok\":false,\"error\":\"quickjs context\"}");
    }

    JS_SetMemoryLimit(rt, JS_MEMORY_LIMIT);
    JS_SetMaxStackSize(rt, JS_STACK_LIMIT);
    g_deadline_ms = now_ms() + (timeoutMs > 0 ? timeoutMs : 5000);
    JS_SetInterruptHandler(rt, js_interrupt, NULL);

    /* 只放一个东西进全局：host.call。没有 require / 没有文件系统。 */
    JSValue global = JS_GetGlobalObject(ctx);
    JSValue host = JS_NewObject(ctx);
    JS_SetPropertyStr(ctx, host, "call",
                      JS_NewCFunction(ctx, js_host_call, "call", 2));
    JS_SetPropertyStr(ctx, global, "host", host);
    JS_FreeValue(ctx, global);

    JSValue result = JS_Eval(ctx, code, strlen(code), "<agent>", JS_EVAL_TYPE_GLOBAL);

    if (JS_IsException(result)) {
        JSValue exc = JS_GetException(ctx);
        const char *msg = JS_ToCString(ctx, exc);
        char escaped[4096];
        json_escape(msg != NULL ? msg : "unknown error", escaped, sizeof escaped);
        snprintf(envelope, sizeof envelope, "{\"ok\":false,\"error\":\"%s\"}", escaped);
        if (msg != NULL) JS_FreeCString(ctx, msg);
        JS_FreeValue(ctx, exc);
    } else {
        JSValue json = JS_JSONStringify(ctx, result, JS_UNDEFINED, JS_UNDEFINED);
        if (JS_IsException(json) || JS_IsUndefined(json)) {
            const char *txt = JS_ToCString(ctx, result);
            char escaped[8192];
            json_escape(txt != NULL ? txt : "", escaped, sizeof escaped);
            snprintf(envelope, sizeof envelope, "{\"ok\":true,\"value\":\"%s\"}", escaped);
            if (txt != NULL) JS_FreeCString(ctx, txt);
            if (!JS_IsException(json)) JS_FreeValue(ctx, json);
        } else {
            const char *txt = JS_ToCString(ctx, json);
            snprintf(envelope, sizeof envelope, "{\"ok\":true,\"value\":%s}",
                     txt != NULL ? txt : "null");
            if (txt != NULL) JS_FreeCString(ctx, txt);
            JS_FreeValue(ctx, json);
        }
        JS_FreeValue(ctx, result);
    }

    JS_FreeContext(ctx);
    JS_FreeRuntime(rt);
    (*env)->ReleaseStringUTFChars(env, source, code);
    return (*env)->NewStringUTF(env, envelope);
}
