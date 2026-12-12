package dev.droidharness.core.engine;

/** 极小版本范围：支持 ">=22"、">=0.3 <24"、"" 与裸版本。 */
public final class VersionRange {

    private VersionRange() {
    }

    public static boolean satisfies(String version, String range) {
        if (range == null || range.isBlank()) {
            return true;
        }
        String v = version == null ? "" : version;
        for (String token : range.trim().split("\\s+")) {
            if (!satisfiesToken(v, token)) {
                return false;
            }
        }
        return true;
    }

    private static boolean satisfiesToken(String version, String token) {
        String op = "==";
        String target = token;
        for (String candidate : new String[] {">=", "<=", "==", ">", "<", "="}) {
            if (token.startsWith(candidate)) {
                op = candidate.equals("=") ? "==" : candidate;
                target = token.substring(candidate.length()).trim();
                break;
            }
        }
        int cmp = compare(version, target);
        return switch (op) {
            case ">=" -> cmp >= 0;
            case "<=" -> cmp <= 0;
            case ">" -> cmp > 0;
            case "<" -> cmp < 0;
            default -> cmp == 0;
        };
    }

    /**
     * 点分数字比较；每段取前导数字，非数字段按 0 处理。
     * "22.0.1-beta" 与 "22.0.1" 视为相等——这里只用于客户端版本比较。
     */
    public static int compare(String a, String b) {
        String[] as = split(a);
        String[] bs = split(b);
        int n = Math.max(as.length, bs.length);
        for (int i = 0; i < n; i++) {
            long x = i < as.length ? num(as[i]) : 0;
            long y = i < bs.length ? num(bs[i]) : 0;
            if (x != y) {
                return Long.compare(x, y);
            }
        }
        return 0;
    }

    private static String[] split(String v) {
        String core = v.trim();
        int dash = core.indexOf('-');
        if (dash > 0) {
            core = core.substring(0, dash);
        }
        int plus = core.indexOf('+');
        if (plus > 0) {
            core = core.substring(0, plus);
        }
        if (core.isEmpty()) {
            return new String[0];
        }
        return core.split("\\.");
    }

    private static long num(String segment) {
        int end = 0;
        while (end < segment.length() && Character.isDigit(segment.charAt(end))) {
            end++;
        }
        if (end == 0) {
            return 0;
        }
        try {
            return Long.parseLong(segment.substring(0, end));
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
