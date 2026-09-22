package com.feige.web.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;

/**
 * 管理员登录图形验证码服务（零第三方依赖）
 *
 * 流程: GET /v1/auth/admin/captcha 签发 {captchaKey, image(SVG data URI)}，
 * 答案存 Redis（3分钟TTL，一次性消费）；登录/忘记密码请求携带 key+code 校验。
 *
 * 安全设计:
 *  - 字符集剔除易混淆字符（0/O/1/I/L）
 *  - 验证后立即删除（无论对错），防重放
 *  - MessageDigest.isEqual 常量时间比较，防时序攻击
 *  - 输入统一大写比较，大小写不敏感
 *  - SecureRandom 保证随机性（旋转/抖动/码本均不可预测）
 */
@Service
public class CaptchaService {

    private static final String KEY_PREFIX = "captcha:admin:";
    private static final Duration TTL = Duration.ofMinutes(3);
    /** 去除易混淆字符的安全字母表 */
    private static final char[] ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ".toCharArray();
    private static final int CODE_LENGTH = 4;
    /** 字符填充色板 — 与管理端品牌色呼应，浅底深字保证可读性 */
    private static final String[] FILLS = {"#4338CA", "#4F46E5", "#6D28D9", "#0E7490", "#B45309"};

    private final SecureRandom random = new SecureRandom();
    private final StringRedisTemplate redisTemplate;

    public CaptchaService(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    /** 验证码签发结果 */
    public record CaptchaIssue(String captchaKey, String image) {}

    /** 签发新验证码 */
    public CaptchaIssue issue() {
        String key = UUID.randomUUID().toString().replace("-", "");
        StringBuilder code = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) {
            code.append(ALPHABET[random.nextInt(ALPHABET.length)]);
        }
        redisTemplate.opsForValue().set(KEY_PREFIX + key, code.toString(), TTL);
        return new CaptchaIssue(key, toSvgDataUri(code.toString()));
    }

    /**
     * 校验并一次性消费验证码（对错均删除，防爆破重放）
     * <p>
     * 并发修复: 原实现 GET 与 DELETE 两次独立往返 — 两个携带同一 captchaKey+code 的并发
     * 请求可在 GET 与 DELETE 的窗口内都读到同一答案，一次破解的验证码即可并行通过 N 次
     * 校验，"一次性消费"（防爆破重放）的既定安全语义被竞态击穿。
     * 改用原子 GETDEL（Redis >= 6.2；本项目 Redis 7.4）：读值与删除单命令完成，
     * 仅第一个到达的请求能取到答案，其余一律按"已消费"拒绝。
     */
    public boolean verifyAndConsume(String key, String code) {
        if (key == null || key.isBlank() || code == null || code.isBlank()) {
            return false;
        }
        String redisKey = KEY_PREFIX + key;
        // 原子取值并删除（无论对错都消费，防重放）
        String stored = redisTemplate.opsForValue().getAndDelete(redisKey);
        if (stored == null) {
            return false;
        }
        String normalized = code.trim().toUpperCase();
        return MessageDigest.isEqual(
                stored.getBytes(StandardCharsets.UTF_8),
                normalized.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 生成 SVG 验证码图片（data URI）— 无 headless 字体/awt 依赖
     * 每字符独立随机旋转/纵向抖动/配色 + 噪声线与噪声点
     */
    private String toSvgDataUri(String code) {
        int width = 160;
        int height = 48;
        StringBuilder svg = new StringBuilder();
        svg.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"").append(width)
                .append("\" height=\"").append(height).append("\" viewBox=\"0 0 ").append(width)
                .append(' ').append(height).append("\">");
        // 底色（自包含，明暗页面均清晰）
        svg.append("<rect width=\"100%\" height=\"100%\" fill=\"#eef0ff\"/>");
        // 噪声线
        for (int i = 0; i < 3; i++) {
            svg.append("<line x1=\"").append(rand(width)).append("\" y1=\"").append(rand(height))
                    .append("\" x2=\"").append(rand(width)).append("\" y2=\"").append(rand(height))
                    .append("\" stroke=\"#4F46E5\" stroke-opacity=\"0.25\" stroke-width=\"1.5\"/>");
        }
        // 噪声点
        for (int i = 0; i < 12; i++) {
            svg.append("<circle cx=\"").append(rand(width)).append("\" cy=\"").append(rand(height))
                    .append("\" r=\"").append(1 + random.nextInt(2))
                    .append("\" fill=\"#4338CA\" fill-opacity=\"0.3\"/>");
        }
        // 字符（等距排布 + 随机旋转/抖动/颜色）
        int slot = width / (CODE_LENGTH + 1);
        for (int i = 0; i < CODE_LENGTH; i++) {
            char ch = code.charAt(i);
            int cx = slot * (i + 1);
            int cy = height / 2 + 9 + random.nextInt(7) - 3;
            int rotate = random.nextInt(51) - 25;
            String fill = FILLS[random.nextInt(FILLS.length)];
            svg.append("<text x=\"").append(cx).append("\" y=\"").append(cy)
                    .append("\" font-family=\"Georgia, 'Times New Roman', monospace\" font-size=\"")
                    .append(26 + random.nextInt(5))
                    .append("\" font-weight=\"700\" fill=\"").append(fill)
                    .append("\" text-anchor=\"middle\" transform=\"rotate(").append(rotate)
                    .append(' ').append(cx).append(' ').append(cy).append(")\">").append(ch)
                    .append("</text>");
        }
        svg.append("</svg>");
        String svgStr = svg.toString();
        String base64 = Base64.getEncoder().encodeToString(svgStr.getBytes(StandardCharsets.UTF_8));
        return "data:image/svg+xml;base64," + base64;
    }

    private int rand(int bound) {
        return random.nextInt(bound);
    }
}
