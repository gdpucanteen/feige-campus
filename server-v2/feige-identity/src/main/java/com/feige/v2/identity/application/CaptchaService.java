package com.feige.v2.identity.application;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Objects;
import java.util.Locale;
import javax.imageio.ImageIO;

import com.feige.v2.identity.domain.CaptchaChallenge;
import com.feige.v2.identity.port.CaptchaStore;
import com.feige.v2.identity.port.PasswordHasher;
import com.feige.v2.identity.port.PasswordVerifier;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 图形验证码：4 位签发与一次性校验（账密登录 + 忘记密码挑战两类入口共用）。
 *
 * <p>四条不变量：
 * <ol>
 *   <li>字符表去掉 {@code 0/O/1/I/L} 等易混字形——验证码的价值在"人能读对"，字形歧义直接
 *       变成正常用户的重试成本；</li>
 *   <li>答案明文只在签发瞬间存在：入库前先 BCrypt，渲染后即丢弃，不进日志与审计
 *       （4 位码的明文哈希空间小，BCrypt 的成本把拖库后的离线穷举也挡在有效窗口外）；</li>
 *   <li><b>一次校验尝试即作废</b>（无论对错）：消费走 CAS，自动脚本无法在有效期内对同一码穷举；
 *       客户端答错必须重新拉图；</li>
 *   <li>判定只用服务端时刻（{@link TimeProvider}），过期、消费、用途不符一律同一错误——
 *       不给探测者区分"码错了"与"码过期了"的信号。</li>
 * </ol>
 */
public class CaptchaService {

    /** 无易混字形的 4 位码字符表（31 个字符）。 */
    private static final String ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";
    private static final int CODE_LENGTH = 4;
    private static final Duration CAPTCHA_TTL = Duration.ofMinutes(5);
    private static final int IMAGE_WIDTH = 132;
    private static final int IMAGE_HEIGHT = 44;

    private final CaptchaStore store;
    private final PasswordHasher hasher;
    private final PasswordVerifier verifier;
    private final TimeProvider time;
    private final SecureRandom random;

    public CaptchaService(CaptchaStore store, PasswordHasher hasher, PasswordVerifier verifier,
                          TimeProvider time, SecureRandom random) {
        this.store = Objects.requireNonNull(store, "store");
        this.hasher = Objects.requireNonNull(hasher, "hasher");
        this.verifier = Objects.requireNonNull(verifier, "verifier");
        this.time = Objects.requireNonNull(time, "time");
        this.random = Objects.requireNonNull(random, "random");
    }

    /** 一次签发的结果：图片以 PNG data URL 表达，客户端可直接作为 img src。 */
    public record IssuedCaptcha(String captchaId, String imagePngDataUrl, long expiresInSeconds) {
    }

    public IssuedCaptcha issue() {
        // 顺手清理：把已作废/过期的行删掉，表不随时间膨胀；失败不阻断签发。
        try {
            store.purgeExpired(time.now());
        } catch (RuntimeException cleanupFailure) {
            // 卫生动作失败只影响存储体积，不影响本次签发；不吞 Error。
        }
        String code = generateCode();
        String codeHash = hasher.hash(code);
        CaptchaChallenge challenge = store.insert(
                CaptchaChallenge.issue(PublicId.random(), CaptchaChallenge.PURPOSE_AUTH, codeHash,
                        time.now(), CAPTCHA_TTL));
        String dataUrl = "data:image/png;base64," + Base64.getEncoder().encodeToString(render(code));
        return new IssuedCaptcha(challenge.captchaId().value(), dataUrl, CAPTCHA_TTL.toSeconds());
    }

    /**
     * 校验并消费：成功返回签发记录（含 {@code captchaId}），任何失败抛 {@code AUTH_CAPTCHA_INVALID}。
     * "先消费再比对"是一次性语义的实现方式：消费成功的才有资格比对，比对失败码已作废。
     */
    public CaptchaChallenge requireValid(String purpose, String captchaId, String input) {
        if (captchaId == null || captchaId.isBlank() || input == null || input.isBlank()) {
            throw ErrorCode.AUTH_CAPTCHA_INVALID.of("图形验证码不正确或已过期，请刷新后重试");
        }
        PublicId id;
        try {
            id = PublicId.parse(captchaId.trim());
        } catch (IllegalArgumentException malformed) {
            throw ErrorCode.AUTH_CAPTCHA_INVALID.of("图形验证码不正确或已过期，请刷新后重试");
        }
        CaptchaChallenge challenge = store.find(id)
                .orElseThrow(() -> ErrorCode.AUTH_CAPTCHA_INVALID.of("图形验证码不正确或已过期，请刷新后重试"));
        // 用途不符、已过期都按同一错误拒绝；过期行顺手不删（purge 统一清）。
        if (!challenge.purpose().equals(purpose) || !challenge.usableAt(time.now())) {
            throw ErrorCode.AUTH_CAPTCHA_INVALID.of("图形验证码不正确或已过期，请刷新后重试");
        }
        if (!store.consume(id, time.now())) {
            // 并发请求抢先消费：同样作废，绝不放行。
            throw ErrorCode.AUTH_CAPTCHA_INVALID.of("图形验证码不正确或已过期，请刷新后重试");
        }
        if (!verifier.matches(normalize(input), challenge.codeHash())) {
            throw ErrorCode.AUTH_CAPTCHA_INVALID.of("图形验证码不正确或已过期，请刷新后重试");
        }
        return challenge;
    }

    /** 答案归一化：去首尾空白 + 大写——图形码本身全大写渲染，大小写差异不算错。 */
    private static String normalize(String input) {
        return input.trim().toUpperCase(Locale.ROOT);
    }

    private String generateCode() {
        StringBuilder code = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) {
            code.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return code.toString();
    }

    /**
     * 渲染 4 位码为 PNG：逐字符随机旋转与错位 + 干扰弧线 + 噪点。
     * Java2D 无第三方依赖；headless 环境下 BufferedImage 渲染不依赖显示设备。
     *
     * <p>使用实例上注入的共享 {@link #random}，不在每次渲染时新建 {@code SecureRandom}——
     * 后者每次构造都会重新播种，在签发高频路径上是可测量的资源浪费（SpotBugs
     * DMI_RANDOM_USED_ONLY_ONCE）。渲染用随机数无需密码学强度之外的性质，共享实例即满足。
     */
    private byte[] render(String code) {
        BufferedImage image = new BufferedImage(IMAGE_WIDTH, IMAGE_HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(new Color(0xF3, 0xF5, 0xF9));
            g.fillRect(0, 0, IMAGE_WIDTH, IMAGE_HEIGHT);
            SecureRandom random = this.random;
            // 干扰弧线 3 条 + 噪点 60 个，先画在字符下层。
            for (int i = 0; i < 3; i++) {
                g.setColor(new Color(150 + random.nextInt(60), 150 + random.nextInt(60), 160 + random.nextInt(60)));
                g.setStroke(new BasicStroke(1.2f));
                g.drawArc(random.nextInt(IMAGE_WIDTH) - 40, random.nextInt(IMAGE_HEIGHT) - 20,
                        60 + random.nextInt(70), 30 + random.nextInt(30),
                        random.nextInt(360), 120 + random.nextInt(200));
            }
            for (int i = 0; i < 60; i++) {
                g.setColor(new Color(random.nextInt(200), random.nextInt(200), random.nextInt(200)));
                g.fillRect(random.nextInt(IMAGE_WIDTH), random.nextInt(IMAGE_HEIGHT), 1, 1);
            }
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 28));
            for (int i = 0; i < code.length(); i++) {
                // 每个字符独立坐标系：水平错位 + ±28° 旋转 + 深浅变化，防模板切割识别。
                double angle = (random.nextInt(57) - 28) * Math.PI / 180.0;
                int x = 12 + i * 28 + random.nextInt(6);
                int y = 31 + random.nextInt(5);
                g.setColor(new Color(30 + random.nextInt(60), 40 + random.nextInt(60), 90 + random.nextInt(90)));
                java.awt.geom.AffineTransform original = g.getTransform();
                g.rotate(angle, x + 8, y - 8);
                g.drawString(String.valueOf(code.charAt(i)), x, y);
                g.setTransform(original);
            }
        } finally {
            g.dispose();
        }
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            boolean written = ImageIO.write(image, "png", out);
            if (!written) {
                throw ErrorCode.INTERNAL_ERROR.of("PNG 编码器不可用");
            }
            return out.toByteArray();
        } catch (java.io.IOException streamFailure) {
            throw ErrorCode.INTERNAL_ERROR.of("验证码图片渲染失败", streamFailure);
        }
    }
}
