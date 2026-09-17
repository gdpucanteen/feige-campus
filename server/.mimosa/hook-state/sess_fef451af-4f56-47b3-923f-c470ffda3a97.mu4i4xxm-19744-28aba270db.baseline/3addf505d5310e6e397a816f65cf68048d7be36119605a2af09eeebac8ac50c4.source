package com.feige.common.security;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.concurrent.TimeUnit;

/**
 * TOTP (Time-based One-Time Password) 工具类 — RFC 6238
 *
 * Bug #45修复: 管理员2FA（双因素认证）
 *
 * 实现:
 * - 生成 TOTP 密钥（Base32编码，兼容 Google Authenticator）
 * - 生成 6 位 TOTP 验证码（30秒窗口）
 * - 验证 TOTP 验证码
 * - 一次性使用：每个验证码使用后加入 Redis 黑名单，防止重放
 *
 * 使用纯 Java 标准库实现，无需引入额外依赖。
 */
@Slf4j
@Component
public class TotpUtils {

    private static final int TOTP_PERIOD = 30;      // 30秒窗口（RFC 6238标准）
    private static final int TOTP_DIGITS = 6;       // 6位数字
    private static final String HMAC_ALGORITHM = "HmacSHA1";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final StringRedisTemplate redisTemplate;

    public TotpUtils(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    /**
     * 生成新的 TOTP 密钥
     * @return Base32 编码的密钥（20字节原始数据，32字符Base32）
     */
    public String generateSecret() {
        byte[] bytes = new byte[20];
        SECURE_RANDOM.nextBytes(bytes);
        return base32Encode(bytes);
    }

    /**
     * 根据 Base32 密钥生成 otpauth URL（用于二维码扫描）
     * @param secret Base32 密钥
     * @param account 账户名（如管理员userId）
     * @param issuer 发行方名称
     * @return otpauth URL
     */
    public String generateOtpAuthUrl(String secret, String account, String issuer) {
        return String.format("otpauth://totp/%s:%s?secret=%s&issuer=%s&algorithm=SHA1&digits=%d&period=%d",
                issuer, account, secret, issuer, TOTP_DIGITS, TOTP_PERIOD);
    }

    /**
     * 验证 TOTP 验证码
     * - BUG-F修复: 允许 ±1 时间窗口容差，兼容用户手机与服务端时钟轻微偏差
     *   RFC 6238 Section 5.2 建议: 允许前一个和后一个窗口的验证码
     * - 防重放：每个验证码使用后加入 Redis 黑名单，防止同一验证码被重复使用
     *
     * @param secret Base32 编码的密钥
     * @param code 用户输入的验证码
     * @return true=验证通过
     */
    public boolean verifyCode(String secret, String code) {
        if (secret == null || code == null || code.length() != TOTP_DIGITS) {
            return false;
        }

        long currentTime = System.currentTimeMillis() / 1000;
        long currentWindow = currentTime / TOTP_PERIOD;

        // BUG-F修复: 检查 3 个窗口 (前一个、当前、后一个)
        // 允许 ±1 窗口容差 (±30秒)，兼容用户手机时钟偏差
        for (long window : new long[]{currentWindow - 1, currentWindow, currentWindow + 1}) {
            // 计算该窗口的验证码
            String expectedCode = generateCode(secret, window);
            if (code.equals(expectedCode)) {
                // BUG-5修复: 用 setIfAbsent 原子占位（SET key val NX EX）替代 hasKey+set 两步操作，
                // 消除 check-then-act 竞态（并发携带同一验证码的请求可同时通过 hasKey 检查）；
                // 占位失败即视为重放，继续尝试其他窗口。
                // TTL = TOTP_PERIOD * 3（90秒）：窗口 W 的验证码在 {W-1, W, W+1} 容差内可被接受，
                // 即最早于 W*30-30（服务端还在 W-1、手机时钟偏快）、最晚于 W*30+60 被接受；
                // 旧实现 TTL=60s 自首次使用时刻起算，首用于未来窗口时会在最晚可接受点之前过期，
                // 留下最长约 30 秒的重放缺口。90s（2 个 step + 1 个 step 余量）自占位时刻起
                // 覆盖该码的整个剩余可接受期，缺口消除。
                String replayKey = "totp:used:" + secret + ":" + window;
                Boolean acquired = redisTemplate.opsForValue()
                        .setIfAbsent(replayKey, "1", TOTP_PERIOD * 3L, TimeUnit.SECONDS);
                if (Boolean.TRUE.equals(acquired)) {
                    return true;
                }
                log.warn("TOTP验证码重放被拦截: window={}", window);
                // 占位失败视为重放，继续尝试其他窗口
            }
        }

        return false;
    }

    /**
     * 生成指定时间窗口的 TOTP 验证码
     */
    private String generateCode(String secret, long window) {
        try {
            byte[] keyBytes = base32Decode(secret);
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(keyBytes, HMAC_ALGORITHM));

            // 时间窗口转为8字节大端序
            ByteBuffer buffer = ByteBuffer.allocate(8);
            buffer.putLong(window);
            byte[] timeBytes = buffer.array();

            byte[] hash = mac.doFinal(timeBytes);

            // Dynamic truncation（RFC 4226）
            int offset = hash[hash.length - 1] & 0x0F;
            int binary = ((hash[offset] & 0x7F) << 24) |
                         ((hash[offset + 1] & 0xFF) << 16) |
                         ((hash[offset + 2] & 0xFF) << 8) |
                         (hash[offset + 3] & 0xFF);

            int otp = binary % (int) Math.pow(10, TOTP_DIGITS);

            // 左补零至指定位数
            return String.format("%0" + TOTP_DIGITS + "d", otp);
        } catch (Exception e) {
            log.error("TOTP验证码生成失败: {}", e.getMessage());
            return null;
        }
    }

    // ============ Base32 编解码（RFC 4648） ============

    private static final String BASE32_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

    private static String base32Encode(byte[] data) {
        StringBuilder result = new StringBuilder();
        int buffer = 0;
        int bitsLeft = 0;
        for (byte b : data) {
            buffer = (buffer << 8) | (b & 0xFF);
            bitsLeft += 8;
            while (bitsLeft >= 5) {
                int index = (buffer >> (bitsLeft - 5)) & 0x1F;
                result.append(BASE32_CHARS.charAt(index));
                bitsLeft -= 5;
            }
        }
        if (bitsLeft > 0) {
            int index = (buffer << (5 - bitsLeft)) & 0x1F;
            result.append(BASE32_CHARS.charAt(index));
        }
        // 补齐到8的倍数
        while (result.length() % 8 != 0) {
            result.append('=');
        }
        return result.toString();
    }

    private static byte[] base32Decode(String data) {
        data = data.toUpperCase().replaceAll("=", "");
        StringBuilder result = new StringBuilder();
        int buffer = 0;
        int bitsLeft = 0;
        for (char c : data.toCharArray()) {
            int val = BASE32_CHARS.indexOf(c);
            if (val < 0) continue;
            buffer = (buffer << 5) | val;
            bitsLeft += 5;
            if (bitsLeft >= 8) {
                result.append((char) ((buffer >> (bitsLeft - 8)) & 0xFF));
                bitsLeft -= 8;
            }
        }
        byte[] bytes = new byte[result.length()];
        for (int i = 0; i < result.length(); i++) {
            bytes[i] = (byte) result.charAt(i);
        }
        return bytes;
    }
}
