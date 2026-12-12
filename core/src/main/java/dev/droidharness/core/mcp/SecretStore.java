package dev.droidharness.core.mcp;

/**
 * 取密钥的抽象。core 不认识 Android，也就永远碰不到明文存储。
 *
 * <p>实现放在客户端（Android Keystore 里的 AES-GCM 密钥 + 密文落盘）。
 * 约定：没这个密钥返回 {@code null}，不要抛异常、更不要把值写进日志。
 */
public interface SecretStore {

    String get(String name);
}
