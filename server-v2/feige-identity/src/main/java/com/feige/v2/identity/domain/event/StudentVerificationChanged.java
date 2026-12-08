package com.feige.v2.identity.domain.event;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.kernel.id.PublicId;

/**
 * {@code studentVerification.changed} 事件负载。
 *
 * <p>消费者（内容/搜索/缓存）据此按 {@code accountId + schoolId} 批量失效详情、列表、搜索与分享缓存。
 * 负载里**不允许**出现学号摘要、HMAC 索引、材料引用或审核原因文本：事件会进 MQ 与死信表，
 * 那些地方的保留策略和访问控制都远弱于认证记录本身。
 *
 * @param policyVersion 变更时该校策略版本，消费者用它校验缓存 key 是否已换代
 */
public record StudentVerificationChanged(
        String verificationId,
        String accountId,
        long schoolId,
        VerificationStatus previousStatus,
        VerificationStatus status,
        Instant changedAt,
        long policyVersion) {

    public StudentVerificationChanged {
        PublicId.parse(Objects.requireNonNull(verificationId, "verificationId"));
        PublicId.parse(Objects.requireNonNull(accountId, "accountId"));
        Objects.requireNonNull(previousStatus, "previousStatus");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(changedAt, "changedAt");
        if (policyVersion < 1) {
            throw new IllegalArgumentException("事件必须携带策略版本");
        }
    }
}
