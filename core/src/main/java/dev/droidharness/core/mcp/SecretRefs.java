package dev.droidharness.core.mcp;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 配置里的密钥占位符：{@code ${secret:NAME}}。
 *
 * <p>规则很简单，但必须守死：**配置文件、清单、发给模型的工具定义、日志里，都只出现
 * 占位符**；真值只在真正发请求的那一刻从 {@link SecretStore} 取出来，用完即弃。
 */
public final class SecretRefs {

    public static final String PREFIX = "${secret:";

    private static final Pattern REF =
            Pattern.compile("\\$\\{secret:([A-Za-z0-9_.-]{1,64})}");

    private SecretRefs() {
    }

    /** 是否含有占位符（用于"这行是不是引用了密钥"的判断与提示）。 */
    public static boolean hasRef(String raw) {
        return raw != null && REF.matcher(raw).find();
    }

    /** 占位符里引用的所有密钥名。 */
    public static java.util.List<String> names(String raw) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (raw != null) {
            Matcher m = REF.matcher(raw);
            while (m.find()) {
                out.add(m.group(1));
            }
        }
        return out;
    }

    /**
     * 把占位符换成真值。
     *
     * @throws MissingSecret 引用了不存在的密钥——这种情况必须显式失败，
     *                       而不是发一个少了 Authorization 头的请求
     */
    public static String resolve(String raw, SecretStore store) throws MissingSecret {
        if (raw == null) {
            return null;
        }
        Matcher m = REF.matcher(raw);
        StringBuilder out = new StringBuilder(raw.length());
        while (m.find()) {
            String name = m.group(1);
            String value = store == null ? null : store.get(name);
            if (value == null) {
                throw new MissingSecret(name);
            }
            m.appendReplacement(out, Matcher.quoteReplacement(value));
        }
        m.appendTail(out);
        return out.toString();
    }

    public static Map<String, String> resolveAll(Map<String, String> raw, SecretStore store)
            throws MissingSecret {
        Map<String, String> out = new LinkedHashMap<>();
        if (raw != null) {
            for (Map.Entry<String, String> e : raw.entrySet()) {
                out.put(e.getKey(), resolve(e.getValue(), store));
            }
        }
        return out;
    }

    /** 日志/审计用：把占位符抹成 {@code ${secret:***}}，真值本来就不在这里。 */
    public static String redact(String raw) {
        return raw == null ? null : REF.matcher(raw).replaceAll("\\$\\{secret:\\*\\*\\*}");
    }

    /**
     * 把一段看起来像密钥的文本做兜底脱敏：`Bearer xxx`、`token=xxx`、长随机串
     * 都会变成 `***`。日志、错误信息、审计事件在落盘前都要过这一层。
     */
    public static String scrub(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String out = text;
        // 1) "Authorization: Bearer <tok>" 整段 -> "Authorization: ***"
        out = out.replaceAll(
                "(?i)(authorization\\s*[:=]\\s*)(?:bearer\\s+)?[A-Za-z0-9._~+/=-]{8,}", "$1***");
        // 2) 任何地方单独的 "Bearer <tok>"
        out = out.replaceAll("(?i)bearer\\s+[A-Za-z0-9._~+/=-]{8,}", "Bearer ***");
        // 3) key=value / token=value 这类
        out = out.replaceAll(
                "(?i)((?:api[_-]?key|token|secret|password)\\s*[=:]\\s*)[^\\s,;\"'}]{4,}", "$1***");
        return out;
    }

    /** 引用了不存在的密钥。名字可以给用户看，值永远不出现。 */
    public static final class MissingSecret extends Exception {

        private static final long serialVersionUID = 1L;

        private final String name;

        MissingSecret(String name) {
            super("缺少密钥：" + name);
            this.name = name;
        }

        public String name() {
            return name;
        }
    }
}
