package com.feige.v2.commerce.port;

import com.feige.v2.kernel.id.PublicId;
import java.time.Instant;
import java.util.Optional;

/** 跑腿处置的共同请求身份及不可变原回执；与订单、成功审计和审批消费同一事务提交。 */
public interface ErrandActionReceiptRepository {
    Optional<Receipt> find(long tenantId, PublicId actorId, String keyHash);

    void insert(Receipt receipt);

    record Receipt(long tenantId, PublicId actorId, String keyHash, PublicId orderId,
                   String fingerprint, String json, Instant occurredAt) {}
}
