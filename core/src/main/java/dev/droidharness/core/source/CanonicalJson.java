package dev.droidharness.core.source;

import dev.droidharness.core.json.Json;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * RFC 8785（JSON Canonicalization Scheme）语义的规范化：递归按键排序、无空白。
 *
 * <p>签名只对这段字节做，不对排过版的 JSON 原文做——缩进、键序、换行任何变动都会
 * 让验签失败，所以服务端与客户端必须用同一套规则。
 */
public final class CanonicalJson {

    private CanonicalJson() {
    }

    public static String of(Object value) {
        StringBuilder sb = new StringBuilder();
        write(sb, value);
        return sb.toString();
    }

    private static void write(StringBuilder sb, Object v) {
        if (v == null) {
            sb.append("null");
        } else if (v instanceof Boolean b) {
            sb.append(b ? "true" : "false");
        } else if (v instanceof Number n) {
            sb.append(number(n));
        } else if (v instanceof String s) {
            sb.append(Json.write(s));
        } else if (v instanceof List<?> list) {
            sb.append('[');
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                write(sb, list.get(i));
            }
            sb.append(']');
        } else if (v instanceof Map<?, ?> map) {
            // JCS 要求按 UTF-16 码元排序；String.compareTo 正是这个语义
            TreeMap<String, Object> sorted = new TreeMap<>();
            for (Map.Entry<?, ?> e : map.entrySet()) {
                sorted.put(String.valueOf(e.getKey()), e.getValue());
            }
            sb.append('{');
            boolean first = true;
            for (Map.Entry<String, Object> e : sorted.entrySet()) {
                if (e.getValue() == null) {
                    continue;
                }
                if (!first) {
                    sb.append(',');
                }
                first = false;
                sb.append(Json.write(e.getKey())).append(':');
                write(sb, e.getValue());
            }
            sb.append('}');
        } else {
            throw new IllegalArgumentException("不支持的类型：" + v.getClass());
        }
    }

    /** 数字按 ECMAScript 的 ToString：整数不带小数点，浮点去掉多余的 .0。 */
    private static String number(Number n) {
        if (n instanceof Long || n instanceof Integer || n instanceof Short || n instanceof Byte) {
            return n.toString();
        }
        double d = n.doubleValue();
        if (!Double.isFinite(d)) {
            throw new IllegalArgumentException("JSON 里不该出现 NaN/Infinity");
        }
        if (d == Math.rint(d) && Math.abs(d) < 1e15) {
            return Long.toString((long) d);
        }
        return Double.toString(d);
    }

    /** 复制一份去掉某些顶层键的对象，用于"签名时排除 signed 自身"。 */
    public static Map<String, Object> without(Map<String, Object> doc, String... keys) {
        Map<String, Object> copy = new java.util.LinkedHashMap<>(doc);
        for (String k : keys) {
            copy.remove(k);
        }
        return copy;
    }

    /** 便于日志/界面展示：只取顶层键名。 */
    public static List<String> keys(Map<String, Object> doc) {
        return new ArrayList<>(new TreeMap<>(doc).keySet());
    }
}
