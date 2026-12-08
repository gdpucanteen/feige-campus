package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;

/**
 * 收货码仓储端口。一个订单一条收货码事实（PK order_id）；只存哈希，明文永不落库。
 * 尝试计数与锁定走条件更新（expected attempts/version），并发错误码提交只有一个能推进计数。
 */
public interface ErrandReceiptCodeRepository {

    boolean insert(ReceiptCode code);

    Optional<ReceiptCode> find(long tenantId, PublicId orderId);

    record Status(int attempts, int maxAttempts, Instant lockedUntil, int resetCount) {}

    Optional<Status> status(long tenantId, PublicId orderId);

    boolean exists(long tenantId, PublicId orderId);

    /**
     * 记录一次错误尝试并推进计数/锁定（CAS）；影响行数为 0 表示并发冲突，调用方重读。
     *
     * <p>本次失败触达上限（{@code lockedUntil != null}）时实现必须<b>同时把计数清零</b>：锁定状态由
     * {@code locked_until} 独立承载，锁定期满后应是一门新的尝试窗口。只增不清会让解锁后立刻再锁
     * （P2-25）。
     */
    boolean recordFailedAttempt(long tenantId, PublicId orderId, int expectedAttempts, Instant at,
                                Instant lockedUntil, long expectVersion);

    /** 记录一次成功核验（审计事实保留 attempts 终值，不删行）。 */
    boolean markVerified(long tenantId, PublicId orderId, int expectedAttempts, Instant at, long expectVersion);

    /** 重置：生成新哈希、清零计数（用户重生成或管理员重置），递增 reset_count。 */
    boolean reset(long tenantId, PublicId orderId, String nextHash, String saltVersion, byte[] displayCiphertext, int maxAttempts,
                  Instant at, long expectVersion);

    /**
     * 收货码事实。{@code hash} 为 BCrypt 摘要（60 字符）；{@code displayCiphertext} 为字段级加密的
     * 展示密文（AES-GCM，AAD 绑订单，仅发布者查看端点解密——骑手/管理员端点永不解密）；
     * {@code saltVersion} 记录生成参数版本。
     */
    record ReceiptCode(PublicId orderId, long tenantId, String hash, String saltVersion, byte[] displayCiphertext,
                       int maxAttempts, int attempts, Instant lockedUntil, int resetCount, Instant lastAttemptAt,
                       Instant generatedAt, long version) {

        public ReceiptCode {
            orderId = java.util.Objects.requireNonNull(orderId, "orderId");
            if (tenantId <= 0) {
                throw com.feige.v2.kernel.error.ErrorCode.TENANT_CONTEXT_MISSING
                        .of("收货码缺少租户归属");
            }
            hash = com.feige.v2.commerce.domain.support.Invariant.requireText(hash,
                    com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED, "收货码哈希不能为空");
            saltVersion = com.feige.v2.commerce.domain.support.Invariant.requireText(saltVersion,
                    com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED, "收货码参数版本不能为空");
            if (maxAttempts < 3 || maxAttempts > 10) {
                throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                        .of("收货码错误上限必须落在 3–10: " + maxAttempts);
            }
            displayCiphertext = displayCiphertext == null ? null : displayCiphertext.clone();
        }

        /** 密文字节数组可变：访问器逐次克隆，调用方拿到的是快照而非内部字段。 */
        @Override
        public byte[] displayCiphertext() {
            return displayCiphertext == null ? null : displayCiphertext.clone();
        }

        public boolean lockedAt(Instant now) {
            return lockedUntil != null && now.isBefore(lockedUntil);
        }

        public boolean exhausted() {
            return attempts >= maxAttempts;
        }

        public int remaining() {
            return Math.max(0, maxAttempts - attempts);
        }
    }
}
