package com.feige.v2.money.port;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 命令级幂等仓储（落 MySQL，Redis 只能做加速，不作为永久事实）。
 *
 * <p>作用域 = 操作者 + 业务动作 + 客户端幂等键，由 {@code IdempotencyKey#scopedTo} 生成。
 * 同键同请求体 → 返回首次结果；同键不同请求体 → {@code IDEMPOTENT_KEY_REUSED}，
 * 否则攻击者可以用一个泄露的幂等键把 100 元的支付换成 1 元。
 */
public interface IdempotentCommandRepository {

    Optional<CommandRecord> find(String scopedKey);

    /**
     * 抢占幂等槽位。
     *
     * @return 首次占有时 {@code reserved.createdThisCall() == true}；重放时返回既有记录
     * @throws com.feige.v2.kernel.error.V2Exception {@code IDEMPOTENT_KEY_REUSED}
     */
    CommandRecord reserve(String scopedKey, PublicId actorId, String requestDigest, Instant now);

    /** 记录业务结果引用（订单号/退款号），使后续重放能直接返回首次结果。 */
    CommandRecord complete(String scopedKey, String resultRef, Instant now);

    /**
     * 释放槽位：本次调用没有产生任何业务事实时必须撤销占有，否则同一把键会永久停在
     * "正在受理中"，客户端只能换键——而换键重试在退款这类动作上等于绕开幂等。
     *
     * <p>只在"零副作用"的失败分支调用。已经落了资金事实的失败绝不 abandon，否则会开出双笔。
     */
    void abandon(String scopedKey);

    record CommandRecord(String scopedKey, PublicId actorId, String requestDigest, String resultRef,
                        Instant createdAt, Instant completedAt, boolean createdThisCall) {

        public CommandRecord {
            if (scopedKey == null || scopedKey.isBlank()) {
                throw ErrorCode.VALIDATION_FAILED.of("幂等键作用域不得为空");
            }
        }

        public boolean completed() {
            return completedAt != null && resultRef != null;
        }

        public void requireSameRequest(String otherDigest) {
            if (!requestDigest.equals(otherDigest)) {
                throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("幂等键 " + scopedKey + " 被不同请求体复用");
            }
        }
    }
}
