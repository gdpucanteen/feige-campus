package com.feige.v2.infrastructure.security;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * RFC 6238 TOTP（HMAC-SHA1 / 6 位 / 30 秒步长）与 RFC 4648 Base32 的纯函数实现。
 *
 * <p>不用第三方 MFA 库：需要的只有这两个算法，而库带来的传递依赖会进入生产镜像 SBOM。
 * 步长与位数写死为行业默认值，避免"每个租户不同参数"造成的运维与支援复杂度。
 */
public final class Totp {

    public static final int SECRET_BYTES = 20;
    public static final int DIGITS = 6;
    public static final long STEP_SECONDS = 30;
    /** 容忍 ±1 步（前后各 30 秒）：客户端时钟偏移与人工输入延迟都落在这个范围内。 */
    public static final int ALLOWED_DRIFT_STEPS = 1;

    private static final char[] BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".toCharArray();
    private static final int[] BASE32_LOOKUP = buildLookup();

    private Totp() {
    }

    /**
     * @param step TOTP 时间步（{@code epochSecond / STEP_SECONDS}）
     */
    public static String code(byte[] secret, long step) {
        byte[] hash = hmac(secret, ByteBuffer.allocate(8).putLong(step).array());
        int offset = hash[hash.length - 1] & 0x0F;
        int binary = ((hash[offset] & 0x7F) << 24) | ((hash[offset + 1] & 0xFF) << 16)
                | ((hash[offset + 2] & 0xFF) << 8) | (hash[offset + 3] & 0xFF);
        int otp = binary % pow10(DIGITS);
        // Locale.ROOT：某些语言环境的 %d 会输出本地数字字形，校验码必须是 ASCII 十进制。
        return String.format(java.util.Locale.ROOT, "%0" + DIGITS + "d", otp);
    }

    /** 定长比较：校验码是短数字，任何"提前退出"的比较都会成为计时侧信道。 */
    public static boolean matches(String candidate, String expected) {
        if (candidate == null || expected == null || candidate.length() != expected.length()) {
            return false;
        }
        int diff = 0;
        for (int i = 0; i < candidate.length(); i++) {
            diff |= candidate.charAt(i) ^ expected.charAt(i);
        }
        return diff == 0;
    }

    public static long stepOf(long epochSecond) {
        return Math.floorDiv(epochSecond, STEP_SECONDS);
    }

    public static String base32(byte[] value) {
        StringBuilder out = new StringBuilder((value.length * 8 + 4) / 5);
        int buffer = 0;
        int bits = 0;
        for (byte b : value) {
            buffer = (buffer << 8) | (b & 0xFF);
            bits += 8;
            while (bits >= 5) {
                out.append(BASE32_ALPHABET[(buffer >>> (bits - 5)) & 0x1F]);
                bits -= 5;
            }
        }
        if (bits > 0) {
            out.append(BASE32_ALPHABET[(buffer << (5 - bits)) & 0x1F]);
        }
        return out.toString();
    }

    public static byte[] base32Decode(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("Base32 文本不得为空");
        }
        byte[] decoded = new byte[text.length() * 5 / 8];
        int buffer = 0;
        int bits = 0;
        int index = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '=') {
                break;
            }
            int value = BASE32_LOOKUP[c < BASE32_LOOKUP.length ? c : 0];
            if (value < 0) {
                throw new IllegalArgumentException("Base32 含非法字符: " + c);
            }
            buffer = (buffer << 5) | value;
            bits += 5;
            if (bits >= 8) {
                decoded[index++] = (byte) ((buffer >>> (bits - 8)) & 0xFF);
                bits -= 8;
            }
        }
        return index == decoded.length ? decoded : java.util.Arrays.copyOf(decoded, index);
    }

    /**
     * RFC 6238 §5.1 规定的默认 OTP 哈希就是 HMAC-SHA1（与 Google/Microsoft Authenticator 等
     * 标准验证器互通的必选项；SHA256/512 是可选扩展）。HMAC-SHA1 的构造安全性不受裸 SHA1
     * 碰撞攻击影响——安全扫描会按"SHA1"字样报 CWE-327，此处为已评审的接受项，勿"顺手升级"：
     * 换算法等于让所有已扫码绑定的设备集体失效。
     */
    private static byte[] hmac(byte[] secret, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret, "HmacSHA1"));
            return mac.doFinal(data);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HmacSHA1 不可用", ex);
        }
    }

    private static int pow10(int exponent) {
        int result = 1;
        for (int i = 0; i < exponent; i++) {
            result *= 10;
        }
        return result;
    }

    private static int[] buildLookup() {
        int[] table = new int[128];
        java.util.Arrays.fill(table, -1);
        for (int i = 0; i < BASE32_ALPHABET.length; i++) {
            table[BASE32_ALPHABET[i]] = i;
            // 小写与 Base32 等价：扫码结果常被粘贴成小写。
            table[Character.toLowerCase(BASE32_ALPHABET[i])] = i;
        }
        return table;
    }
}
