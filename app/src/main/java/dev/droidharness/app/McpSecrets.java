package dev.droidharness.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

import dev.droidharness.core.mcp.SecretStore;

/**
 * MCP 密钥存放处。**明文只在这台设备的内存里出现一瞬**：
 *
 * <ul>
 *   <li>真正的 AES-256 密钥由 Android Keystore 生成，取不出来（不可导出）；</li>
 *   <li>密文（IV + GCM 输出）落在 SharedPreferences，文件里看不到明文；</li>
 *   <li>没有 toString / 不打日志；界面上只列名字，永远不回显值。</li>
 * </ul>
 *
 * <p>系统 API 30 以下没有 EncryptedSharedPreferences 时会走同一套 Keystore 逻辑，
 * 所以这里不依赖 security-crypto。
 */
final class McpSecrets implements SecretStore {

    private static final String PREFS = "mcp_secrets";
    private static final String KEYSTORE = "AndroidKeyStore";
    private static final String ALIAS = "droidharness-mcp-secrets";
    private static final String TRANSFORM = "AES/GCM/NoPadding";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final Context ctx;

    McpSecrets(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    @Override
    public String get(String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        String stored = prefs().getString(name, null);
        if (stored == null) {
            return null;
        }
        try {
            String[] parts = stored.split(":", 2);
            byte[] iv = Base64.decode(parts[0], Base64.NO_WRAP);
            byte[] ct = Base64.decode(parts[1], Base64.NO_WRAP);
            Cipher cipher = Cipher.getInstance(TRANSFORM);
            cipher.init(Cipher.DECRYPT_MODE, masterKey(), new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(ct), StandardCharsets.UTF_8);
        } catch (Exception e) {
            // 密钥被系统清掉（换锁屏/恢复出厂）时密文就解不开了：当作没有，别崩
            return null;
        }
    }

    void put(String name, String value) {
        if (name == null || name.isBlank() || value == null) {
            return;
        }
        try {
            byte[] iv = new byte[IV_BYTES];
            new java.security.SecureRandom().nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORM);
            cipher.init(Cipher.ENCRYPT_MODE, masterKey(), new GCMParameterSpec(TAG_BITS, iv));
            byte[] ct = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
            prefs().edit()
                    .putString(name, Base64.encodeToString(iv, Base64.NO_WRAP)
                            + ":" + Base64.encodeToString(ct, Base64.NO_WRAP))
                    .apply();
        } catch (Exception e) {
            throw new IllegalStateException("存密钥失败：" + e.getClass().getSimpleName());
        }
    }

    void remove(String name) {
        prefs().edit().remove(name).apply();
    }

    /** 只有名字，没有任何值。 */
    List<String> names() {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, ?> e : prefs().getAll().entrySet()) {
            out.add(e.getKey());
        }
        java.util.Collections.sort(out);
        return out;
    }

    private SharedPreferences prefs() {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private SecretKey masterKey() throws Exception {
        KeyStore ks = KeyStore.getInstance(KEYSTORE);
        ks.load(null);
        if (ks.containsAlias(ALIAS)) {
            return (SecretKey) ks.getKey(ALIAS, null);
        }
        KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
        gen.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return gen.generateKey();
    }
}
