package com.feige.v2.kernel.anon;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Objects;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 匿名 persona 生成器：由种子字节确定性派生 昵称 + 头像 的纯函数集合。
 *
 * <p>为什么放 kernel 且无状态：派生算法必须与 Spring 装配、DB 无关，content/social 两侧
 * 复用同一实现；「同种子同结果」是同帖同人身份恒定的根，任何随机源、时钟、环境读取都会
 * 破坏它，因此这里只做字节到词的纯映射。
 *
 * <p>种子字节布局（长度不足先折叠，见 {@link #normalizedSeed}）：
 * <pre>
 *   seed[0] &amp; 1   风格位：0 = 中文诗意风（修饰词 × 主体词），1 = 外国虚构风（特质词 × 名字）
 *   seed[1..2]    中文风使用的两个词索引字节
 *   seed[3..4]    外国风使用的两个词索引字节
 *   seed[5]       头像索引（mod 16）
 *   seed[6]       兜底昵称序号（mod 90 + 10）
 * </pre>
 *
 * <p>attempt ∈ [0, {@value #MAX_ATTEMPTS})：写路径与「本帖已占用昵称冲突集」比对，
 * 冲突则 attempt+1 重派生；attempt 只平移昵称索引，头像与风格保持稳定，重派生只换昵称。
 */
public final class AnonymousPersonaGenerator {

    /** 重派生尝试上界。相邻 attempt 的昵称索引整体平移，故 5 次候选必互异。 */
    public static final int MAX_ATTEMPTS = 5;

    /** 派生索引最多消费 seed[0..6]。 */
    private static final int MIN_SEED_LENGTH = 7;

    private AnonymousPersonaGenerator() {
    }

    /**
     * 计算写路径种子：HMAC-SHA256(personaSecret, "persona:" + contentId + ":" + authorId)。
     *
     * <p>为什么掺 contentId：同一作者跨帖必须不可关联（跨帖重随机），只掺作者会让全体帖子
     * 派生同一 persona。personaSecret 未配置时直接抛错（fail-closed），由装配层决定拒绝
     * 匿名发布，绝不静默用空密钥派生。
     */
    public static byte[] deriveSeed(byte[] personaSecret, String contentId, String authorId) {
        if (personaSecret == null || personaSecret.length == 0) {
            throw new IllegalArgumentException("personaSecret 未配置，拒绝派生匿名 persona");
        }
        if (contentId == null || contentId.isBlank() || authorId == null || authorId.isBlank()) {
            throw new IllegalArgumentException("contentId/authorId 不能为空");
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(personaSecret, "HmacSHA256"));
            // 显式 UTF-8：默认编码随运行环境漂移会直接破坏确定性
            return mac.doFinal(("persona:" + contentId + ":" + authorId)
                    .getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException("JVM 缺少 HmacSHA256，无法派生匿名 persona", e);
        }
    }

    /**
     * 由种子派生 persona（attempt=0 即首选候选）。
     *
     * <p>为什么头像不随 attempt 漂移：冲突重派生只解决昵称撞名，头像跟着换会让同一个人
     * 在重试链上呈现不同视觉身份；固定头像让「昵称冲突重派生」的观感收敛为改名。
     */
    public static AnonymousPersona derive(byte[] seedBytes, int attempt) {
        if (attempt < 0 || attempt >= MAX_ATTEMPTS) {
            throw new IllegalArgumentException("attempt 必须在 [0," + MAX_ATTEMPTS + ") 内: " + attempt);
        }
        byte[] seed = normalizedSeed(seedBytes);
        boolean zhStyle = ((seed[0] & 0xFF) & 1) == 0;
        String alias = zhStyle
                ? pick(AnonymousPersonaCatalog.ZH_MODIFIERS, seed[1], attempt)
                        + pick(AnonymousPersonaCatalog.ZH_SUBJECTS, seed[2], attempt)
                : pick(AnonymousPersonaCatalog.FOREIGN_TRAITS, seed[3], attempt)
                        + pick(AnonymousPersonaCatalog.FOREIGN_NAMES, seed[4], attempt);
        String avatarKey = AnonymousPersonaCatalog.AVATARS.get((seed[5] & 0xFF)
                % AnonymousPersonaCatalog.AVATARS.size());
        return new AnonymousPersona(alias, avatarKey);
    }

    /**
     * attempt 耗尽后的兜底 persona：「匿名同学#NN」（NN ∈ [10,99]）。
     *
     * <p>为什么仍要落库而不是返回临时值：兜底身份同样必须「同 (帖, 人) 恒定」，靠种子
     * 而非随机数生成，读侧随时可复现同一兜底身份。两位序号 + 独立头像索引把同帖兜底
     * 碰撞压到 1/1440，残余碰撞按同人同身份处理即可接受。
     */
    public static AnonymousPersona deriveFallback(byte[] seedBytes) {
        byte[] seed = normalizedSeed(seedBytes);
        int ordinal = (seed[6] & 0xFF) % 90 + 10;
        String avatarKey = AnonymousPersonaCatalog.AVATARS.get((seed[5] & 0xFF)
                % AnonymousPersonaCatalog.AVATARS.size());
        return new AnonymousPersona("匿名同学#" + ordinal, avatarKey);
    }

    /**
     * 存量读兜底（D10）：旧数据只有 pseudonymId、没有 persona 列时，以存量 ID 为种子
     * 按同算法现算 persona。不落库、幂等——同一存量行永远映射到同一匿名身份。
     */
    public static AnonymousPersona legacyDerive(byte[] pseudonymIdBytes) {
        return derive(pseudonymIdBytes, 0);
    }

    /**
     * 按风格词池取词：索引字节 + attempt 后对池长取模。
     * 平移而不是换字节，保证 [0, MAX_ATTEMPTS) 内同一 seed 的候选昵称两两互异。
     */
    private static String pick(List<String> pool, byte indexByte, int attempt) {
        return pool.get(((indexByte & 0xFF) + attempt) % pool.size());
    }

    /**
     * 种子规范化：短于 7 字节的输入（存量 pseudonymId 长度不保证）折叠成 32 字节。
     * 读侧兜底必须全定义——不能因种子太短抛异常中断内容读取——且折叠本身确定。
     */
    private static byte[] normalizedSeed(byte[] seedBytes) {
        Objects.requireNonNull(seedBytes, "seedBytes");
        if (seedBytes.length >= MIN_SEED_LENGTH) {
            return seedBytes;
        }
        try {
            return MessageDigest.getInstance("SHA-256").digest(seedBytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 缺少 SHA-256，无法折叠派生种子", e);
        }
    }
}
