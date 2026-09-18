package com.feige.v2.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import com.feige.v2.infrastructure.channel.WechatPayV3Crypto;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.infrastructure.security.HmacIndexer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 字段加密、HMAC 索引与支付渠道签名/解密原语（附录B Task 5 / Task 7 的安全底座）。
 */
class InfrastructureSecurityTest {

    private static final byte[] KEY_32 = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final byte[] OTHER_KEY = "fedcba9876543210fedcba9876543210".getBytes(StandardCharsets.UTF_8);

    private final AesGcmCipher cipher = new AesGcmCipher(KEY_32);

    @Test
    @DisplayName("AES-GCM 往返并绑定 AAD")
    void roundTripsWithAad() {
        byte[] sealed = cipher.encrypt("手机号 13800000000", "content:42:body");
        assertThat(new String(sealed, StandardCharsets.US_ASCII)).doesNotContain("13800000000");
        assertThat(cipher.decryptToText(sealed, "content:42:body")).isEqualTo("手机号 13800000000");
        assertThatThrownBy(() -> cipher.decryptToText(sealed, "content:43:body"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("AAD 不一致");
    }

    @Test
    @DisplayName("同一明文两次加密得到不同密文（IV 随机）")
    void randomizedIv() {
        assertThat(cipher.encrypt("same", "aad")).isNotEqualTo(cipher.encrypt("same", "aad"));
    }

    @Test
    @DisplayName("篡改、换密钥、截断、未知版本都必须失败")
    void rejectsCorruption() {
        byte[] sealed = cipher.encrypt("payload", "aad");
        sealed[sealed.length - 1] ^= 0x01;
        assertThatThrownBy(() -> cipher.decrypt(sealed, "aad")).isInstanceOf(IllegalStateException.class);

        byte[] clean = cipher.encrypt("payload", "aad");
        assertThatThrownBy(() -> new AesGcmCipher(OTHER_KEY).decrypt(clean, "aad"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> cipher.decrypt(java.util.Arrays.copyOf(clean, 8), "aad"))
                .isInstanceOf(IllegalArgumentException.class);
        byte[] wrongVersion = clean.clone();
        wrongVersion[0] = 0x09;
        assertThatThrownBy(() -> cipher.decrypt(wrongVersion, "aad")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("密钥长度不合规直接拒绝启动")
    void rejectsWeakKeys() {
        assertThatThrownBy(() -> new AesGcmCipher(new byte[16])).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AesGcmCipher(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new HmacIndexer(new byte[8])).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("HMAC 索引确定性、跨密钥不可比、手机号归一化")
    void hmacIndexing() {
        HmacIndexer indexer = new HmacIndexer(KEY_32);
        assertThat(indexer.index("13800138000")).isEqualTo(indexer.index("13800138000"));
        assertThat(indexer.index("13800138000")).isNotEqualTo(new HmacIndexer(OTHER_KEY).index("13800138000"));
        assertThat(indexer.indexNormalizedPhone("+86 138-0013-8000")).isEqualTo(indexer.index("13800138000"));
        assertThat(indexer.matches("13800138000", indexer.index("13800138000"))).isTrue();
        assertThat(indexer.matches("13800138001", indexer.index("13800138000"))).isFalse();
        assertThatThrownBy(() -> indexer.indexNormalizedPhone("12345")).isInstanceOf(IllegalArgumentException.class);
        assertThat(indexer.index("13800138000")).hasSize(64).matches("^[0-9a-f]{64}$");
    }

    @Test
    @DisplayName("支付回调：验签通过/被篡改/字段缺失/超窗都必须可区分")
    void callbackSignatureVerification() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair platform = generator.generateKeyPair();
        KeyPair merchant = generator.generateKeyPair();
        WechatPayV3Crypto crypto = new WechatPayV3Crypto(platform.getPublic(), merchant.getPrivate(),
                KEY_32, "1900000001", "SERIAL-1");

        long timestamp = 1_789_000_000L;
        String nonce = "abcdef123456";
        String ciphertext = Base64.getEncoder().encodeToString(encryptResource("{}".getBytes(), nonce));
        String message = timestamp + "\n" + nonce + "\n" + ciphertext + "\n";
        String good = WechatPayV3Crypto.sign(message, platform.getPrivate());

        assertThat(crypto.verifyCallback(String.valueOf(timestamp), nonce, ciphertext, good)).isTrue();
        assertThat(crypto.verifyCallback(String.valueOf(timestamp), nonce, ciphertext + "x", good))
                .as("密文被改一个字符也必须验签失败")
                .isFalse();
        assertThat(crypto.verifyCallback(String.valueOf(timestamp), nonce, ciphertext, null)).isFalse();
        assertThat(crypto.verifyCallback(null, nonce, ciphertext, good)).isFalse();
        assertThat(crypto.verifyCallback(String.valueOf(timestamp), nonce, ciphertext, "@@bad-base64@@")).isFalse();
        assertThat(crypto.timestampWithinWindow(String.valueOf(timestamp), timestamp + 10, 300)).isTrue();
        assertThat(crypto.timestampWithinWindow(String.valueOf(timestamp), timestamp + 600, 300)).isFalse();
        assertThat(crypto.timestampWithinWindow("not-a-number", timestamp, 300)).isFalse();
    }

    @Test
    @DisplayName("回调解密：密钥不符不得产出任何明文")
    void callbackDecryption() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair platform = generator.generateKeyPair();
        String nonce = "123456789012";
        String associated = "transaction";
        byte[] plain = "{\"trade_state\":\"SUCCESS\",\"amount\":{\"total\":100}}" .getBytes(StandardCharsets.UTF_8);
        String sealed = Base64.getEncoder().encodeToString(
                encryptResourceWithKey(plain, nonce, associated, KEY_32));

        WechatPayV3Crypto crypto = new WechatPayV3Crypto(platform.getPublic(), platform.getPrivate(),
                KEY_32, "1900000001", "SERIAL-1");
        assertThat(crypto.decryptResource(nonce, sealed, associated)).contains("SUCCESS");
        WechatPayV3Crypto wrongKey = new WechatPayV3Crypto(platform.getPublic(), platform.getPrivate(),
                OTHER_KEY, "1900000001", "SERIAL-1");
        assertThatThrownBy(() -> wrongKey.decryptResource(nonce, sealed, associated))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("密钥不匹配");
        assertThatThrownBy(() -> crypto.decryptResource(nonce, sealed, "other-aad"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("商户号缺失无法构造适配器")
    void requiresMerchantId() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        assertThatThrownBy(() -> new WechatPayV3Crypto(pair.getPublic(), pair.getPrivate(), KEY_32, " ", "S"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("请求签名串包含方法/路径/时间戳/随机串/报文")
    void requestSignatureIsStable() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        WechatPayV3Crypto crypto = new WechatPayV3Crypto(pair.getPublic(), pair.getPrivate(), KEY_32, "m", "s");
        String first = crypto.signRequest("POST", "/v3/pay/transactions/native", 100L, "n", "{\"a\":1}");
        String second = crypto.signRequest("POST", "/v3/pay/transactions/native", 100L, "n", "{\"a\":1}");
        assertThat(first).isEqualTo(second);
        assertThat(crypto.signRequest("POST", "/v3/pay/transactions/native", 101L, "n", "{\"a\":1}"))
                .isNotEqualTo(first);
        assertThat(WechatPayV3Crypto.sign("100\nn\n\n", pair.getPrivate()))
                .isNotEqualTo(WechatPayV3Crypto.sign("101\nn\n\n", pair.getPrivate()));
    }

    private static byte[] encryptResource(byte[] plain, String nonce) throws Exception {
        return encryptResourceWithKey(plain, nonce, null, KEY_32);
    }

    private static byte[] encryptResourceWithKey(byte[] plain, String nonce, String associated, byte[] key)
            throws Exception {
        Cipher encryptor = Cipher.getInstance("AES/GCM/NoPadding");
        encryptor.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                new GCMParameterSpec(128, nonce.getBytes(StandardCharsets.UTF_8)));
        if (associated != null) {
            encryptor.updateAAD(associated.getBytes(StandardCharsets.UTF_8));
        }
        return encryptor.doFinal(plain);
    }
}
