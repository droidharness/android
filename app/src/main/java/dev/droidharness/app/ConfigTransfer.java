package dev.droidharness.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

import dev.droidharness.core.json.Json;

/**
 * 配置的导入 / 导出。
 *
 * <p>导出的是**一份 JSON 文件**（走系统文件选择器，不碰应用私有目录）：
 * <pre>
 * {
 *   "format": "droidharness.config",
 *   "version": 1,
 *   "encrypted": false,
 *   "config": {
 *     "model":      { "base_url": "...", "api_key": "...", ... },
 *     "appearance": { "night_mode": 0, "accent": 1, ... },
 *     "mcp":        { "servers": [ ... ] }
 *   }
 * }
 * </pre>
 *
 * <p>里面有 API Key、内网地址这类东西，所以支持口令加密（可选）：
 * PBKDF2-HMAC-SHA256 派生 256 位密钥 → AES/GCM/NoPadding，盐和 IV 每次随机，
 * 加密后只留 <code>kdf / iterations / salt / iv / payload</code> 几个字段。
 * 不设密码就是明文，界面上必须先提示。
 *
 * <p>**MCP 密钥永远不导出**：真正取值在 Android Keystore 里、取不出来，
 * 导出的 headers 只有 {@code ${secret:NAME}} 占位符，导入后要重新填。
 */
final class ConfigTransfer {

    static final String FORMAT = "droidharness.config";
    static final int VERSION = 1;

    /** 与 {@code SettingsScreen.kt} / {@code DhTheme.kt} 里的键保持一致。 */
    private static final String PREFS_LLM = "llm";
    private static final String PREFS_UI = "ui";
    private static final String[] LLM_KEYS = {
            "base_url", "api_key", "model", "proxy", "ctx_chars",
            "display_name", "avatar_text",
    };
    private static final String[] UI_INT_KEYS = {
            "night_mode", "accent", "radius", "avatar_shape", "text_size",
    };
    private static final String UI_BOOL_KEY = "reasoning_open";

    private static final int ITERATIONS = 210_000;
    private static final int SALT_BYTES = 16;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int PASSWORD_MIN = 6;

    private static final SecureRandom RANDOM = new SecureRandom();

    private ConfigTransfer() {
    }

    // ---------------- 导出 ----------------

    /** 收集当前配置，返回 config 段（不含信封）的 JSON 文本。 */
    static String collect(Context ctx) {
        SharedPreferences llm = ctx.getSharedPreferences(PREFS_LLM, Context.MODE_PRIVATE);
        Map<String, Object> model = new LinkedHashMap<>();
        for (String k : LLM_KEYS) {
            model.put(k, llm.getString(k, ""));
        }

        SharedPreferences ui = ctx.getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE);
        Map<String, Object> appearance = new LinkedHashMap<>();
        for (String k : UI_INT_KEYS) {
            appearance.put(k, ui.getInt(k, k.equals("text_size") ? 14 : 0));
        }
        appearance.put(UI_BOOL_KEY, ui.getBoolean(UI_BOOL_KEY, false));

        Map<String, Object> root = new LinkedHashMap<>();
        root.put("model", model);
        root.put("appearance", appearance);
        Map<String, Object> mcp = new LinkedHashMap<>();
        mcp.put("servers", McpServers.exportServers(ctx));
        root.put("mcp", mcp);
        return Json.write(root);
    }

    /**
     * 明文信封。
     *
     * @param configJson {@link #collect} 的结果
     */
    static String plainFile(String configJson) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("format", FORMAT);
        envelope.put("version", VERSION);
        envelope.put("encrypted", false);
        envelope.put("config", Json.parse(configJson));
        return Json.write(envelope);
    }

    /**
     * 口令加密信封。密码为空时退化成明文（界面上由用户决定）。
     */
    static String sealedFile(String configJson, String password) {
        if (password == null || password.isEmpty()) {
            return plainFile(configJson);
        }
        if (password.length() < PASSWORD_MIN) {
            throw new IllegalArgumentException("密码至少 " + PASSWORD_MIN + " 位");
        }
        byte[] salt = new byte[SALT_BYTES];
        byte[] iv = new byte[IV_BYTES];
        RANDOM.nextBytes(salt);
        RANDOM.nextBytes(iv);
        byte[] key = derive(password, salt);
        byte[] cipher = gcm(Cipher.ENCRYPT_MODE, key, iv,
                configJson.getBytes(StandardCharsets.UTF_8));

        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("format", FORMAT);
        envelope.put("version", VERSION);
        envelope.put("encrypted", true);
        envelope.put("kdf", "PBKDF2WithHmacSHA256");
        envelope.put("iterations", ITERATIONS);
        envelope.put("salt", b64(salt));
        envelope.put("iv", b64(iv));
        envelope.put("payload", b64(cipher));
        return Json.write(envelope);
    }

    // ---------------- 导入 ----------------

    /** 文件是不是加密的。格式不对直接抛 {@link IllegalArgumentException}。 */
    static boolean isEncrypted(String text) {
        return Boolean.TRUE.equals(envelope(text).get("encrypted"));
    }

    /**
     * 解出 config 段 JSON。明文信封直接返回；加密信封必须给对密码。
     *
     * @throws IllegalArgumentException 格式不对 / 密码不对
     */
    static String unseal(String text, String password) {
        Map<String, Object> envelope = envelope(text);
        if (!Boolean.TRUE.equals(envelope.get("encrypted"))) {
            Object config = envelope.get("config");
            if (!(config instanceof Map<?, ?>)) {
                throw new IllegalArgumentException("文件里没有配置内容");
            }
            return Json.write(config);
        }
        if (password == null || password.isEmpty()) {
            throw new IllegalArgumentException("这个文件已加密，需要密码");
        }
        byte[] salt;
        byte[] iv;
        byte[] payload;
        try {
            salt = Base64.decode(String.valueOf(envelope.get("salt")), Base64.NO_WRAP);
            iv = Base64.decode(String.valueOf(envelope.get("iv")), Base64.NO_WRAP);
            payload = Base64.decode(String.valueOf(envelope.get("payload")), Base64.NO_WRAP);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("文件内容不完整");
        }
        long iterations = Json.asLong(envelope.getOrDefault("iterations", ITERATIONS));
        byte[] key = derive(password, salt, iterations);
        byte[] plain;
        try {
            plain = gcm(Cipher.DECRYPT_MODE, key, iv, payload);
        } catch (IllegalStateException e) {
            throw new IllegalArgumentException("密码不对，或文件已损坏");
        }
        return new String(plain, StandardCharsets.UTF_8);
    }

    // ---------------- 应用 ----------------

    /**
     * 把 config 段写回本地。只覆盖文件里出现过的键，不会把没提到的设置清空。
     *
     * @return 覆盖了哪些东西，用来给用户一句人话
     */
    static String apply(Context ctx, String configJson) {
        Map<String, Object> root;
        try {
            root = Json.asObject(Json.parse(configJson));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("配置内容不是合法 JSON");
        }

        List<String> touched = new ArrayList<>();
        if (root.get("model") instanceof Map<?, ?> model) {
            SharedPreferences.Editor edit = ctx
                    .getSharedPreferences(PREFS_LLM, Context.MODE_PRIVATE).edit();
            int n = 0;
            for (String k : LLM_KEYS) {
                if (model.get(k) instanceof String s) {
                    edit.putString(k, s);
                    n++;
                }
            }
            edit.apply();
            if (n > 0) {
                touched.add("模型 " + n + " 项");
            }
        }

        if (root.get("appearance") instanceof Map<?, ?> look) {
            SharedPreferences.Editor edit = ctx
                    .getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE).edit();
            int n = 0;
            for (String k : UI_INT_KEYS) {
                if (look.get(k) instanceof Number num) {
                    edit.putInt(k, num.intValue());
                    n++;
                }
            }
            if (look.get(UI_BOOL_KEY) instanceof Boolean b) {
                edit.putBoolean(UI_BOOL_KEY, b);
                n++;
            }
            edit.apply();
            if (n > 0) {
                touched.add("外观 " + n + " 项");
            }
        }

        if (root.get("mcp") instanceof Map<?, ?> mcp) {
            List<Object> servers;
            try {
                servers = Json.asArray(mcp.get("servers"));
            } catch (RuntimeException e) {
                servers = List.of();
            }
            if (!servers.isEmpty()) {
                McpServers.replaceServers(ctx, servers);
                touched.add("MCP " + servers.size() + " 个");
            }
        }

        if (touched.isEmpty()) {
            throw new IllegalArgumentException("文件里没有可用的配置项");
        }
        return String.join("、", touched);
    }

    // ---------------- 信封 / 密码学 ----------------

    private static Map<String, Object> envelope(String text) {
        Object root;
        try {
            root = Json.parse(text);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("不是合法 JSON");
        }
        Map<String, Object> o;
        try {
            o = Json.asObject(root);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("不是本应用的配置文件");
        }
        if (!FORMAT.equals(o.get("format"))) {
            throw new IllegalArgumentException("不是本应用的配置文件");
        }
        long version = Json.asLong(o.getOrDefault("version", 0));
        if (version > VERSION) {
            throw new IllegalArgumentException("文件来自更新的版本（v" + version + "）");
        }
        return o;
    }

    private static byte[] derive(String password, byte[] salt) {
        return derive(password, salt, ITERATIONS);
    }

    private static byte[] derive(String password, byte[] salt, long iterations) {
        try {
            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt,
                    (int) Math.max(1, Math.min(iterations, 1_000_000)), 256);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec).getEncoded();
        } catch (Exception e) {
            throw new IllegalStateException("密钥派生失败：" + e.getMessage());
        }
    }

    private static byte[] gcm(int mode, byte[] key, byte[] iv, byte[] input) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, iv));
            return cipher.doFinal(input);
        } catch (javax.crypto.AEADBadTagException e) {
            throw new IllegalStateException("密码不对");
        } catch (Exception e) {
            throw new IllegalStateException("加解密失败：" + e.getMessage());
        }
    }

    private static String b64(byte[] bytes) {
        return Base64.encodeToString(bytes, Base64.NO_WRAP);
    }
}
