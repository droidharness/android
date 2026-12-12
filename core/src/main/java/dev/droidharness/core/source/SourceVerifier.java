package dev.droidharness.core.source;

import dev.droidharness.core.error.ErrorCode;
import dev.droidharness.core.error.PlatformException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;

/**
 * 订阅源的验签与信任判断。
 *
 * <p>规则（docs/schemas/source.schema.json）：
 * <ul>
 *   <li>签名对象是"去掉 signed 之后的结构"按 RFC 8785 规范化的字节；</li>
 *   <li>公钥指纹 = 公钥 DER 的 SHA-256，首次信任时记下来（TOFU）；</li>
 *   <li>指纹变了就是换源，没有"忽略一次"；</li>
 *   <li>每个包的 id 前缀必须在源的 namespaces 里。</li>
 * </ul>
 */
public final class SourceVerifier {

    private SourceVerifier() {
    }

    /** 验签结果。fingerprint 形如 {@code sha256:<hex>}。 */
    public record Verified(SourceDoc doc, String fingerprint) {
    }

    /**
     * @param expectedFingerprint 已信任的指纹；第一次添加源时传 null（TOFU）
     */
    public static Verified verify(SourceDoc doc, String expectedFingerprint) {
        if (doc.signatureBase64.isEmpty()) {
            throw new PlatformException(ErrorCode.SOURCE_UNTRUSTED, "这个源没有签名，不能订阅");
        }
        if (!"ed25519".equalsIgnoreCase(doc.signatureAlgorithm)) {
            throw new PlatformException(ErrorCode.SIGNATURE_INVALID,
                    "不认识的签名算法：" + doc.signatureAlgorithm);
        }

        byte[] der;
        try {
            der = Base64.getDecoder().decode(doc.publicKeyBase64);
        } catch (IllegalArgumentException e) {
            throw new PlatformException(ErrorCode.SIGNATURE_INVALID, "公钥不是合法 base64");
        }

        String fingerprint = "sha256:" + hex(sha256(der));
        if (doc.keyFingerprint != null && !doc.keyFingerprint.isEmpty()
                && !doc.keyFingerprint.equalsIgnoreCase(fingerprint)) {
            throw new PlatformException(ErrorCode.SIGNATURE_INVALID,
                    "清单里写的指纹与公钥对不上");
        }
        if (expectedFingerprint != null && !expectedFingerprint.isBlank()
                && !expectedFingerprint.equalsIgnoreCase(fingerprint)) {
            throw new PlatformException(ErrorCode.FINGERPRINT_CHANGED,
                    "源的公钥指纹变了：" + expectedFingerprint + " → " + fingerprint);
        }

        byte[] payload = CanonicalJson.of(doc.signedPayload).getBytes(StandardCharsets.UTF_8);
        byte[] signature;
        try {
            signature = Base64.getDecoder().decode(doc.signatureBase64);
        } catch (IllegalArgumentException e) {
            throw new PlatformException(ErrorCode.SIGNATURE_INVALID, "签名不是合法 base64");
        }

        boolean ok;
        try {
            ok = Ed25519.verify(rawPublicKey(der), signature, payload);
        } catch (RuntimeException e) {
            throw new PlatformException(ErrorCode.SIGNATURE_INVALID, "验签失败：" + e.getMessage());
        }
        if (!ok) {
            throw new PlatformException(ErrorCode.SIGNATURE_INVALID, "签名与清单内容不符");
        }

        if (doc.revokedKeys.stream().anyMatch(k -> k.equalsIgnoreCase(fingerprint))) {
            throw new PlatformException(ErrorCode.SOURCE_UNTRUSTED, "这个源的公钥已被吊销");
        }
        for (SourceDoc.Skill s : doc.skills) {
            String ns = s.namespace();
            if (ns.isEmpty() || !doc.namespaces.contains(ns)) {
                throw new PlatformException(ErrorCode.NAMESPACE_VIOLATION,
                        "包 " + s.id + " 的前缀不在源的命名空间里");
            }
            if (s.version.isEmpty() || s.files.isEmpty() || s.url.isEmpty()) {
                throw new PlatformException(ErrorCode.MANIFEST_INVALID,
                        "包 " + s.id + " 缺版本/文件/地址");
            }
        }
        return new Verified(doc, fingerprint);
    }

    public static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format(Locale.ROOT, "%02x", b));
        }
        return sb.toString();
    }

    /**
     * SPKI DER → 裸 32 字节公钥。
     *
     * <p>Android 的 Conscrypt 没有 EdDSA（{@code KeyFactory.getInstance("Ed25519")}
     * 会抛 NoSuchAlgorithmException），所以不靠它解析，直接找 DER 里那段
     * {@code 03 21 00} 后的 BIT STRING。
     */
    private static byte[] rawPublicKey(byte[] der) {
        if (der.length == 32) {
            return der;
        }
        for (int i = 0; i + 2 < der.length; i++) {
            if (der[i] == 0x03 && der[i + 1] == 33 && der[i + 2] == 0x00
                    && i + 3 + 32 <= der.length) {
                return Arrays.copyOfRange(der, i + 3, i + 3 + 32);
            }
        }
        throw new PlatformException(ErrorCode.SIGNATURE_INVALID, "公钥不是 ed25519 的 SPKI");
    }

    public static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
