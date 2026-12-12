package dev.droidharness.core.source;

import java.math.BigInteger;
import java.security.MessageDigest;
import java.util.Arrays;

/**
 * Ed25519 验签的纯 Java 实现（RFC 8032）。
 *
 * <p>为什么不用 {@code KeyFactory.getInstance("Ed25519")}：Android 的系统 provider
 * 不保证有 EdDSA（AOSP 上一律没有，部分厂商 ROM 才带），一验签就
 * {@code NoSuchAlgorithmException}。订阅源验签是"能不能相信这个源"的地基，不能依赖
 * 某台设备碰巧有 provider，所以在这里自己算——只做验证，不做签名，一次同步算一遍，
 * 性能足够。
 *
 * <p>曲线：-x² + y² = 1 + d·x²·y²（edwards25519），用扩展坐标做点加与标量乘。
 */
public final class Ed25519 {

    private static final BigInteger P = BigInteger.TWO.pow(255)
            .subtract(BigInteger.valueOf(19));
    private static final BigInteger L = BigInteger.TWO.pow(252)
            .add(new BigInteger("27742317777372353535851937790883648493"));
    private static final BigInteger D = BigInteger.valueOf(-121665)
            .multiply(BigInteger.valueOf(121666).modInverse(P))
            .mod(P);
    private static final BigInteger D2 = D.shiftLeft(1).mod(P);
    private static final BigInteger SQRT_M1 = BigInteger.TWO
            .modPow(P.subtract(BigInteger.ONE).shiftRight(2), P);

    /** 基点 B（y = 4/5）。 */
    private static final Point BASE = basePoint();

    private Ed25519() {
    }

    public static boolean verify(byte[] publicKey, byte[] signature, byte[] message) {
        if (publicKey == null || publicKey.length != 32
                || signature == null || signature.length != 64) {
            return false;
        }
        byte[] rBytes = Arrays.copyOfRange(signature, 0, 32);
        byte[] sBytes = Arrays.copyOfRange(signature, 32, 64);

        Point a = decompress(publicKey);
        Point r = decompress(rBytes);
        if (a == null || r == null) {
            return false;
        }
        BigInteger s = leToInt(sBytes);
        if (s.compareTo(L) >= 0) {
            return false;
        }

        byte[] h = sha512(concat(rBytes, publicKey, message));
        BigInteger k = leToInt(h).mod(L);

        Point left = scalarMul(BASE, s);
        Point right = add(r, scalarMul(a, k));
        return left.equalsPoint(right);
    }

    /** 从 SPKI DER 里取出 32 字节公钥（{@code 302a300506032b6570032100 || key}）。 */
    public static byte[] fromSpki(byte[] der) {
        if (der == null) {
            return null;
        }
        if (der.length == 44 && (der[0] & 0xff) == 0x30) {
            return Arrays.copyOfRange(der, 12, 44);
        }
        if (der.length == 32) {
            return der;
        }
        return null;
    }

    // ---- 点运算 ----

    private static final class Point {
        final BigInteger x;
        final BigInteger y;
        final BigInteger z;
        final BigInteger t;

        Point(BigInteger x, BigInteger y, BigInteger z, BigInteger t) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.t = t;
        }

        boolean equalsPoint(Point o) {
            BigInteger x1 = x.multiply(o.z).mod(P);
            BigInteger x2 = o.x.multiply(z).mod(P);
            BigInteger y1 = y.multiply(o.z).mod(P);
            BigInteger y2 = o.y.multiply(z).mod(P);
            return x1.equals(x2) && y1.equals(y2);
        }
    }

    private static Point add(Point p, Point q) {
        BigInteger a = p.y.subtract(p.x).multiply(q.y.subtract(q.x)).mod(P);
        BigInteger b = p.y.add(p.x).multiply(q.y.add(q.x)).mod(P);
        BigInteger c = p.t.multiply(D2).multiply(q.t).mod(P);
        BigInteger d = p.z.multiply(BigInteger.TWO).multiply(q.z).mod(P);
        BigInteger e = b.subtract(a);
        BigInteger f = d.subtract(c);
        BigInteger g = d.add(c);
        BigInteger h = b.add(a);
        return new Point(e.multiply(f).mod(P), g.multiply(h).mod(P),
                f.multiply(g).mod(P), e.multiply(h).mod(P));
    }

    private static Point scalarMul(Point p, BigInteger n) {
        Point result = new Point(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO);
        Point addend = p;
        for (int i = 0; i < n.bitLength(); i++) {
            if (n.testBit(i)) {
                result = add(result, addend);
            }
            addend = add(addend, addend);
        }
        return result;
    }

    /** 由 32 字节压缩点还原；不在曲线上返回 null。 */
    private static Point decompress(byte[] bytes) {
        byte[] copy = Arrays.copyOf(bytes, 32);
        int sign = (copy[31] >> 7) & 1;
        copy[31] &= 0x7f;
        BigInteger y = leToInt(copy);
        if (y.compareTo(P) >= 0) {
            return null;
        }
        BigInteger y2 = y.multiply(y).mod(P);
        BigInteger u = y2.subtract(BigInteger.ONE).mod(P);
        BigInteger v = D.multiply(y2).add(BigInteger.ONE).mod(P);
        BigInteger v3 = v.multiply(v).mod(P).multiply(v).mod(P);
        BigInteger v7 = v3.multiply(v3).mod(P).multiply(v).mod(P);
        BigInteger x = u.multiply(v3).mod(P)
                .multiply(u.multiply(v7).mod(P).modPow(
                        P.subtract(BigInteger.valueOf(5)).shiftRight(3), P)).mod(P);
        BigInteger vx2 = v.multiply(x).mod(P).multiply(x).mod(P);
        if (!vx2.equals(u)) {
            if (vx2.equals(P.subtract(u).mod(P))) {
                x = x.multiply(SQRT_M1).mod(P);
            } else {
                return null;
            }
        }
        if (x.testBit(0) != (sign == 1)) {
            x = P.subtract(x).mod(P);
        }
        return new Point(x, y, BigInteger.ONE, x.multiply(y).mod(P));
    }

    private static Point basePoint() {
        // y = 4/5, x 取偶数解
        BigInteger y = BigInteger.valueOf(4)
                .multiply(BigInteger.valueOf(5).modInverse(P)).mod(P);
        byte[] encoded = leFromInt(y, 32);
        Point p = decompress(encoded);
        if (p == null) {
            throw new IllegalStateException("ed25519 基点还原失败");
        }
        return p;
    }

    // ---- 编码 ----

    private static BigInteger leToInt(byte[] bytes) {
        byte[] be = new byte[bytes.length];
        for (int i = 0; i < bytes.length; i++) {
            be[i] = bytes[bytes.length - 1 - i];
        }
        return new BigInteger(1, be);
    }

    private static byte[] leFromInt(BigInteger n, int len) {
        byte[] be = n.toByteArray();
        byte[] out = new byte[len];
        for (int i = 0; i < len && i < be.length; i++) {
            out[i] = be[be.length - 1 - i];
        }
        // be 可能是 33 字节（符号位），超出部分自然被截掉，最高字节小于 P 的高位
        return out;
    }

    private static byte[] sha512(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-512").digest(data);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] concat(byte[]... parts) {
        int len = 0;
        for (byte[] p : parts) {
            len += p.length;
        }
        byte[] out = new byte[len];
        int at = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, out, at, p.length);
            at += p.length;
        }
        return out;
    }
}
