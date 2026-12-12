package dev.droidharness.core.agent;

/**
 * 工具名规整。
 *
 * <p>OpenAI 兼容接口对 function name 有硬约束：{@code ^[a-zA-Z0-9_-]{1,64}$}。
 * 插件工具名是 {@code <包 id>:<入口名>}（如 {@code author.clock:clock}），
 * 直接发出去会被服务端 400 拒绝。所以出口统一过一遍这里，调用回来时再映射回原名。
 *
 * <p>规整必须幂等，且不能产生两个不同原名映射到同一个结果（调用方自己做去重）。
 */
public final class ToolNames {

    public static final int MAX_LENGTH = 64;

    private ToolNames() {
    }

    public static String of(String raw) {
        if (raw == null || raw.isBlank()) {
            return "tool";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length() && sb.length() < MAX_LENGTH; i++) {
            char c = raw.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z')
                    || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9')
                    || c == '_' || c == '-';
            sb.append(ok ? c : '_');
        }
        // 只做替换与截断，不做首尾裁剪：_ 本身合法，裁剪反而会让 of() 不幂等
        return sb.length() == 0 ? "tool" : sb.toString();
    }

    /** 是否已经符合服务端要求（不需要规整）。 */
    public static boolean isValid(String name) {
        return name != null && !name.isEmpty() && name.length() <= MAX_LENGTH && name.equals(of(name));
    }
}
