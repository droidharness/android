package dev.droidharness.app;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 模型在界面上的身份：显示名 / 头像字符 / 头像颜色。
 *
 * <p>默认从 model id 推：名字取第一个单词（{@code qwen3:4b → qwen3}），
 * 头像取名字首字，颜色按名字哈希取。用户可以在「设置 → 模型」里覆盖名字和头像字符，
 * 覆盖值存 llm 偏好，不写进会话文件。
 */
public final class ModelIdentity {

    public static final String PREFS = "llm";
    public static final String K_MODEL = "model";
    public static final String K_NAME = "display_name";
    public static final String K_AVATAR = "avatar_text";

    /** 没配模型时展示的名字。 */
    public static final String FALLBACK = "助手";

    public final String modelId;
    public final String name;
    public final String initial;
    public final int color;

    private ModelIdentity(String modelId, String name, String initial, int color) {
        this.modelId = modelId;
        this.name = name;
        this.initial = initial;
        this.color = color;
    }

    public static ModelIdentity load(Context c) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String modelId = p.getString(K_MODEL, "");
        String custom = trim(p.getString(K_NAME, ""));
        String name = custom.isEmpty() ? defaultName(modelId) : custom;

        String avatarText = trim(p.getString(K_AVATAR, ""));
        String initial = avatarText.isEmpty() ? firstChar(name) : avatarText;
        return new ModelIdentity(modelId, name, initial, avatarColor(name));
    }

    /** 只按 model id 推出的默认身份（忽略用户覆盖），设置页用来展示「留空＝…」。 */
    public static ModelIdentity defaults(Context c) {
        String modelId = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(K_MODEL, "");
        String name = defaultName(modelId);
        return new ModelIdentity(modelId, name, firstChar(name), avatarColor(name));
    }

    /** model id 的第一个单词：qwen3:4b → qwen3，llama3.1:8b → llama3.1，gpt-4o-mini → gpt-4o-mini。 */
    public static String defaultName(String modelId) {
        if (modelId == null) {
            return FALLBACK;
        }
        String id = modelId.trim();
        // 去掉路径式前缀（ollama 有时给 library/xxx），再从第一个非字母数字处截断
        int slash = id.lastIndexOf('/');
        if (slash >= 0) {
            id = id.substring(slash + 1);
        }
        int cut = id.length();
        for (int i = 0; i < id.length(); i++) {
            char ch = id.charAt(i);
            boolean keep = Character.isLetterOrDigit(ch) || ch == '.' || ch == '-';
            if (!keep) {
                cut = i;
                break;
            }
        }
        String word = id.substring(0, cut).trim();
        if (word.isEmpty()) {
            return FALLBACK;
        }
        return word.length() > 18 ? word.substring(0, 18) + "…" : word;
    }

    /** 首字符：英文大写，中文原样。按 code point 取，避免把 emoji 劈成半个。 */
    public static String firstChar(String text) {
        if (text == null || text.isEmpty()) {
            return "?";
        }
        int cp = text.codePointAt(0);
        String s = new String(Character.toChars(cp));
        return s.toUpperCase(java.util.Locale.ROOT);
    }

    /** 头像配色：按名字哈希取稳定颜色，同名同色、不同模型不同色。 */
    public static int avatarColor(String seed) {
        int[] palette = {
                0xFF5B8DEF, 0xFF34A853, 0xFFF29900, 0xFFE8710A,
                0xFF9C27B0, 0xFF00A0A0, 0xFFD93025, 0xFF7B61FF,
        };
        if (seed == null || seed.isEmpty()) {
            return palette[0];
        }
        int h = 0;
        for (int i = 0; i < seed.length(); i++) {
            h = h * 31 + seed.charAt(i);
        }
        return palette[Math.abs(h) % palette.length];
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }
}
