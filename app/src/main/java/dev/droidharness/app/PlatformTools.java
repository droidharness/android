package dev.droidharness.app;

import android.os.Build;
import android.os.Process;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.droidharness.core.json.Json;

/**
 * 模型/脚本可以调的"平台工具"。
 *
 * 现在只有三个只读的：device_info / fs_list / ping。
 * 真正的插件能力（net.http、fs.write…）要等源与授权模型落地后，
 * 从插件 exposes 生成，并走能力代理——这里不提前开洞。
 */
final class PlatformTools {

    private static File filesDir;

    private PlatformTools() {
    }

    static void init(File dir) {
        filesDir = dir;
    }

    static String dispatch(String name, String argsJson) {
        Map<String, Object> args;
        try {
            args = argsJson == null || argsJson.isBlank()
                    ? Map.of() : Json.asObject(Json.parse(argsJson));
        } catch (RuntimeException e) {
            return err("E_TOOL_CALL_INVALID", "参数不是 JSON 对象: " + e.getMessage());
        }

        try {
            switch (name) {
                case "ping":
                    return ok("pong");
                case "device_info":
                    return ok(deviceInfo());
                case "fs_list":
                    return ok(listFiles(String.valueOf(args.getOrDefault("path", "."))));
                default:
                    return err("E_TOOL_UNAVAILABLE", "没有这个工具: " + name);
            }
        } catch (RuntimeException e) {
            return err("E_TOOL_EXIT", String.valueOf(e));
        }
    }

    private static Map<String, Object> deviceInfo() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("model", Build.MODEL);
        m.put("manufacturer", Build.MANUFACTURER);
        m.put("android", Build.VERSION.RELEASE);
        m.put("sdk", Build.VERSION.SDK_INT);
        m.put("abi", Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "?");
        m.put("uid", Process.myUid());
        try {
            m.put("landlock_abi", Native.landlockAbi());
            m.put("kernel", Native.kernelRelease());
        } catch (Throwable t) {
            m.put("native", "unavailable: " + t);
        }
        return m;
    }

    private static List<Object> listFiles(String path) {
        if (filesDir == null) {
            throw new IllegalStateException("filesDir 未初始化");
        }
        File base = filesDir.getAbsoluteFile();
        File target = ".".equals(path) || path.isBlank() ? base : new File(base, path);
        try {
            String canonical = target.getCanonicalPath();
            if (!canonical.equals(base.getCanonicalPath()) && !canonical.startsWith(base.getCanonicalPath() + File.separator)) {
                throw new IllegalArgumentException("越出应用私有目录: " + path);
            }
            File[] children = target.listFiles();
            List<Object> out = new ArrayList<>();
            if (children != null) {
                for (File f : children) {
                    Map<String, Object> one = new LinkedHashMap<>();
                    one.put("name", f.getName());
                    one.put("dir", f.isDirectory());
                    one.put("size", f.length());
                    out.add(one);
                }
            }
            return out;
        } catch (Exception e) {
            throw new IllegalStateException("列目录失败: " + e.getMessage());
        }
    }

    private static String ok(Object value) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put("value", value);
        return Json.write(m);
    }

    private static String err(String code, String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", false);
        m.put("code", code);
        m.put("message", message);
        return Json.write(m);
    }
}
