package com.feige.v2.infrastructure.security;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

import com.feige.v2.identity.port.PasswordHasher;
import com.feige.v2.identity.port.PasswordVerifier;
import com.feige.v2.kernel.error.ErrorCode;
import org.springframework.security.crypto.bcrypt.BCrypt;

/**
 * BCrypt 口令摘要适配器（同时实现 {@link PasswordHasher} 与 {@link PasswordVerifier}）。
 *
 * <p>三条约束来自安全评审：
 * 1) cost 下限 10，低于它的存量摘要在首次登录成功时被透明重算（{@link #requiresRehash}）；
 * 2) 登录名不存在时也要付出等价成本（{@link #burnComparableVerificationTime}），
 *    否则响应时间差会把账号枚举接口开放给任何访客；
 * 3) 比较必须走常量时间路径，BCrypt 的 {@code checkpw} 已满足，禁止自行 {@code String.equals}。
 */
public final class BcryptPasswordAdapter implements PasswordHasher, PasswordVerifier {

    /** 与 V1 迁移期存量摘要兼容的下限。 */
    private static final int MIN_COST = 10;
    /** 2^cost 次迭代在服务器上约 60-120ms；再高会让登录成为瓶颈，交由配置项按硬件调。 */
    private static final int DEFAULT_COST = 12;
    private static final int MAX_COST = 15;

    private final int cost;
    private final SecureRandom random;
    /** 假校验用的固定摘要：只用于消耗时间，其内容不参与任何判定。 */
    private final String dummyDigest;

    public BcryptPasswordAdapter() {
        this(DEFAULT_COST);
    }

    public BcryptPasswordAdapter(int cost) {
        if (cost < MIN_COST || cost > MAX_COST) {
            throw ErrorCode.INTERNAL_ERROR.of("BCrypt cost 必须在 " + MIN_COST + ".." + MAX_COST + " 之间，实际 " + cost);
        }
        this.cost = cost;
        this.random = new SecureRandom();
        this.dummyDigest = BCrypt.hashpw("feige-v2-burn-placeholder", BCrypt.gensalt(cost, random));
    }

    @Override
    public String hash(String rawPassword) {
        requireRaw(rawPassword);
        // 显式 $2b$：$2a$ 保留了 1997 年的符号位回绕缺陷，$2y$ 则是 PHP 的兼容前缀。
        return BCrypt.hashpw(rawPassword, BCrypt.gensalt("$2b$", cost, random));
    }

    @Override
    public boolean matches(String rawPassword, String passwordDigest) {
        if (rawPassword == null || passwordDigest == null || passwordDigest.isBlank()) {
            // 缺摘要也要消耗一次校验时间：否则"该账号从未设置口令"能从时间上被区分。
            burnComparableVerificationTime(rawPassword == null ? "" : rawPassword);
            return false;
        }
        try {
            return BCrypt.checkpw(rawPassword, passwordDigest);
        } catch (IllegalArgumentException ex) {
            // 摘要被截断/手工改坏时按"不匹配"处理，异常不得冒泡成 500（会回显算法参数）。
            return false;
        }
    }

    @Override
    public boolean requiresRehash(String passwordDigest) {
        if (passwordDigest == null || passwordDigest.length() < 7) {
            return true;
        }
        int extracted = extractCost(passwordDigest);
        return extracted != cost;
    }

    @Override
    public void burnComparableVerificationTime(String rawPassword) {
        BCrypt.checkpw(rawPassword == null ? "" : rawPassword, dummyDigest);
    }

    private static void requireRaw(String rawPassword) {
        if (rawPassword == null || rawPassword.isEmpty()) {
            throw ErrorCode.VALIDATION_FAILED.of("口令不得为空");
        }
        // BCrypt 在 72 字节后静默截断：不拒绝就会把"前 72 字节相同"的两个口令判成同一个。
        if (rawPassword.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw ErrorCode.VALIDATION_FAILED.of("口令长度超过 BCrypt 的 72 字节安全上限，请在客户端先行截断或改用更长算法");
        }
    }

    private static int extractCost(String digest) {
        // 形如 $2b$10$...：前缀 4 字符，cost 固定在第 5-6 位（$2y$ 是 PHP 兼容前缀，同样接受）。
        if (digest.charAt(0) != '$' || digest.charAt(3) != '$' || digest.charAt(6) != '$') {
            return -1;
        }
        char major = digest.charAt(2);
        if (major != 'a' && major != 'b' && major != 'y') {
            return -1;
        }
        try {
            return Integer.parseInt(digest.substring(4, 6));
        } catch (NumberFormatException ex) {
            return -1;
        }
    }
}
