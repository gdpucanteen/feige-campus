package com.feige.v2.infrastructure.db.commerce;

import java.security.SecureRandom;
import java.util.Objects;

import com.feige.v2.commerce.port.ReceiptCodeCodec;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/**
 * 四位收货码的 BCrypt 编解码：明文生成与摘要比对收敛到本类，库里只落 BCrypt 摘要。
 *
 * <p>四位数字码的搜索空间只有 9000，裸 SHA 摘要可以被预计算彩虹表一秒撞穿；
 * BCrypt 自带随机盐与可调代价因子，同一码每次哈希结果不同，预计算无意义。
 * {@code matches} 对任何非四位输入直接 false（校验失败不是异常路径，不泄露格式信息）。
 */
public final class BcryptReceiptCodeCodec implements ReceiptCodeCodec {

    /** 生成参数版本：哈希算法/强度升级时换版本号，落 {@code code_salt} 列区分旧行。 */
    public static final String SALT_VERSION = "bcrypt-1";

    private static final int CODE_MIN = 1000;
    private static final int CODE_MAX = 9999;

    private final BCryptPasswordEncoder encoder;
    private final SecureRandom random = new SecureRandom();

    public BcryptReceiptCodeCodec(BCryptPasswordEncoder encoder) {
        this.encoder = Objects.requireNonNull(encoder, "encoder");
    }

    /** 默认强度（BCryptPasswordEncoder 自身缺省）；部署可用 {@link #BcryptReceiptCodeCodec(int)} 调整。 */
    public BcryptReceiptCodeCodec() {
        this(new BCryptPasswordEncoder());
    }

    public BcryptReceiptCodeCodec(int strength) {
        this(new BCryptPasswordEncoder(strength));
    }

    /** 生成四位 ASCII 数字码（1000–9999，避免前导零在 UI 输入框被吃掉）。 */
    @Override
    public String generate() {
        return String.valueOf(CODE_MIN + random.nextInt(CODE_MAX - CODE_MIN + 1));
    }

    @Override
    public String hash(String plainCode) {
        return encoder.encode(Objects.requireNonNull(plainCode, "plainCode"));
    }

    /** constant-time 比对；格式异常一律 false 而不是抛异常（不存在与否本身是信息）。 */
    @Override
    public boolean matches(String plainCode, String hash) {
        if (!ReceiptCodeCodec.isWellFormed(plainCode) || hash == null || hash.isBlank()) {
            return false;
        }
        return encoder.matches(plainCode, hash);
    }

    @Override
    public String saltVersion() {
        return SALT_VERSION;
    }
}
