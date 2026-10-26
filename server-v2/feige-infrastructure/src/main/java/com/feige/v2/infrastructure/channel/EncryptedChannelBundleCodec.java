package com.feige.v2.infrastructure.channel;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.money.domain.payment.PaymentChannel;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 渠道凭据束的密文编解码（AES-256-GCM，AAD=渠道名）。
 *
 * <p>AAD 把密文与渠道钉死：把 WECHAT 的密文行挪到 TIANQUE 渠道名下（或改渠道列的
 * 任何搬运）在解密时直接失败——密文不是可以随意搬动的通用 blob。
 * 明文 JSON 的字段顺序按写入序（LinkedHashMap），加密前不落日志。
 */
public final class EncryptedChannelBundleCodec {

    private final AesGcmCipher cipher;
    private final JsonMapper mapper = new JsonMapper();

    public EncryptedChannelBundleCodec(AesGcmCipher cipher) {
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    /** 凭据束（有序键值）→ 密文容器。 */
    public byte[] encrypt(PaymentChannel channel, Map<String, String> bundle) {
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(bundle, "bundle");
        return cipher.encrypt(toJson(bundle), aadOf(channel));
    }

    /** 密文容器 → 凭据束；解密失败（错钥/AAD 不匹配/损坏）抛 {@code VALIDATION_FAILED}。 */
    public Map<String, String> decrypt(PaymentChannel channel, byte[] ciphertext) {
        Objects.requireNonNull(channel, "channel");
        if (ciphertext == null || ciphertext.length == 0) {
            throw ErrorCode.VALIDATION_FAILED.of("凭据束密文为空（渠道 " + channel + "）");
        }
        String json = cipher.decryptToText(ciphertext, aadOf(channel));
        try {
            Object parsed = mapper.readValue(json, Object.class);
            if (!(parsed instanceof Map<?, ?> raw)) {
                throw ErrorCode.VALIDATION_FAILED.of("凭据束明文不是 JSON 对象");
            }
            Map<String, String> bundle = new LinkedHashMap<>();
            raw.forEach((key, value) -> bundle.put(String.valueOf(key), value == null ? null
                    : String.valueOf(value)));
            return bundle;
        } catch (JacksonException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("凭据束明文 JSON 解析失败", ex);
        }
    }

    private static String aadOf(PaymentChannel channel) {
        return "payment-channel-config:" + channel.name();
    }

    private String toJson(Map<String, String> bundle) {
        try {
            return mapper.writeValueAsString(bundle);
        } catch (JacksonException ex) {
            throw ErrorCode.INTERNAL_ERROR.of("凭据束序列化失败", ex);
        }
    }
}
