package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;

/** 持久化催单命令的首次成功回执，供相同幂等键恢复原结果。 */
public interface ErrandUrgeReceiptRepository {

    record Receipt(long tenantId, PublicId actorId, String keyHash, PublicId orderId,
                   String requestFingerprint, int urgeCount, Instant urgedAt, Instant cooldownUntil) {
    }

    Optional<Receipt> find(long tenantId, PublicId actorId, String keyHash);

    Optional<Receipt> findCurrent(long tenantId, PublicId actorId, String keyHash);

    /** 唯一键冲突时返回 false，其它存储错误原样传播。 */
    boolean insert(Receipt receipt);
}
