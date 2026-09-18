package com.feige.v2.identity.domain.event;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.kernel.id.PublicId;

/**
 * {@code accessPolicy.changed} 事件负载。
 *
 * <p>缓存 key 含 {@code schoolId + policyVersion + viewerVerificationClass}，因此策略换代
 * （含"开关关掉导致生效模式变 OFF"）必须让旧 key 整体失效，否则会出现"已经放开的策略还在挡人"
 * 或"已经收紧的策略还在放行"两种相反的故障。
 *
 * @param effectiveMode 生效模式（可能因开关关闭而比存储模式更宽，消费者只认这个值）
 */
public record AccessPolicyChanged(
        long schoolId,
        SchoolAccessPolicyMode storedMode,
        SchoolAccessPolicyMode effectiveMode,
        boolean studentVerificationEnabled,
        long policyVersion,
        Instant changedAt,
        PublicId changedBy) {

    public AccessPolicyChanged {
        Objects.requireNonNull(storedMode, "storedMode");
        Objects.requireNonNull(effectiveMode, "effectiveMode");
        Objects.requireNonNull(changedAt, "changedAt");
        if (policyVersion < 1) {
            throw new IllegalArgumentException("策略版本必须 >= 1");
        }
    }
}
