package com.feige.v2.money.port;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.money.domain.payment.PaymentChannel;

/**
 * 支付渠道凭据保险柜的持久化端口（V119 {@code payment_channel_config}）。
 *
 * <p>行级存储按渠道唯一；{@code bundleCiphertext} 是 AES-GCM 密文，端口不负责加解密
 * （编解码在 infrastructure 的 codec，密钥由装配层域分离派生）。任何读路径都不该把
 * 密文之外的任何形态写日志——密文本身不泄密，但也不必到处留。
 */
public interface PaymentChannelConfigStore {

    /** 保存（insert 或按版本的乐观 update）；{@code expectedVersion<0} 表示首存。 */
    ChannelConfigEntry save(ChannelConfigEntry entry, long expectedVersion);

    Optional<ChannelConfigEntry> findByChannel(PaymentChannel channel);

    /** 保险柜一行（密文 + 启停 + 版本；解密归 codec/manager，不进本记录职责）。 */
    record ChannelConfigEntry(PaymentChannel channel, boolean enabled, byte[] bundleCiphertext,
                              long version, String updatedBy, Instant updatedAt) {

        public ChannelConfigEntry {
            Objects.requireNonNull(channel, "channel");
            bundleCiphertext = bundleCiphertext == null ? null : bundleCiphertext.clone();
            Objects.requireNonNull(bundleCiphertext, "bundleCiphertext");
            if (bundleCiphertext.length == 0) {
                throw ErrorCode.VALIDATION_FAILED.of("凭据束密文不得为空");
            }
            if (version < 0) {
                throw ErrorCode.VALIDATION_FAILED.of("版本不得为负");
            }
            updatedBy = updatedBy == null || updatedBy.isBlank() ? "system" : updatedBy.trim();
        }

        /** 密文引用不外泄：accessor 每次返回克隆。 */
        @Override
        public byte[] bundleCiphertext() {
            return bundleCiphertext == null ? null : bundleCiphertext.clone();
        }

        /** 保存前的首存形态（版本从 0 起）。 */
        public static ChannelConfigEntry initial(PaymentChannel channel, boolean enabled,
                                                 byte[] ciphertext, String updatedBy, Instant now) {
            return new ChannelConfigEntry(channel, enabled, ciphertext, 0L, updatedBy, now);
        }
    }
}
