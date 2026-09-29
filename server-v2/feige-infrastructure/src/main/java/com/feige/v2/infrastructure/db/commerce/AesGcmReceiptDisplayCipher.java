package com.feige.v2.infrastructure.db.commerce;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.config.CommerceConfiguration;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;

/**
 * 收货码展示密文的字段级加密：AES-256-GCM，AAD 绑定订单（{@code errand-receipt:<orderId>}），
 * 密文搬不到别的订单行上解密。
 *
 * <p>解密失败（密钥轮换/密文被改）按密文损坏上抛而不是返回 empty：empty 的语义是"没存展示密文"
 * （历史行），把损坏装成缺失会让"收货码看不到了"变成静默故障，排障无从下手。
 */
public final class AesGcmReceiptDisplayCipher
        implements CommerceConfiguration.PortBundle.ErrandReceiptServiceCipher {

    private final AesGcmCipher cipher;

    public AesGcmReceiptDisplayCipher(AesGcmCipher cipher) {
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    @Override
    public byte[] encrypt(PublicId orderId, String plain) {
        Objects.requireNonNull(orderId, "orderId");
        return cipher.encrypt(Objects.requireNonNull(plain, "plain"), aad(orderId));
    }

    @Override
    public Optional<String> decrypt(PublicId orderId, byte[] ciphertext) {
        Objects.requireNonNull(orderId, "orderId");
        if (ciphertext == null) {
            return Optional.empty();
        }
        return Optional.of(new String(cipher.decrypt(ciphertext, aad(orderId)), StandardCharsets.UTF_8));
    }

    /** AAD 绑订单：与 {@code errand_receipt_code.code_ciphertext} 列注释的口径一致。 */
    private static String aad(PublicId orderId) {
        return "errand-receipt:" + orderId.value();
    }
}
