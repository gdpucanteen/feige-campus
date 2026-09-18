package com.feige.v2.identity.port;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.identity.domain.DomainGuard;
import com.feige.v2.kernel.error.ErrorCode;

/**
 * 幂等请求日志端口。
 *
 * <p>作用域 = 操作者 + 业务动作 + 客户端键（见 {@code IdempotencyKey#scopedTo}）。
 * Redis 只能做热点加速，MySQL 唯一索引才是事实：否则缓存过期后同一次提交会再产生一个账号或一条认证记录。
 *
 * <p>{@code requestFingerprint} 是请求体的规范化摘要：同键不同体必须拒绝
 * （{@link ErrorCode#IDEMPOTENT_KEY_REUSED}），否则客户端可以拿第一次的幂等键"套"任意后续请求。
 */
public interface IdempotentRequestLog {

    Optional<RecordedResult> find(String scopedKey);

    void record(String scopedKey, String requestFingerprint, String resultRef, Instant occurredAt);

    record RecordedResult(String requestFingerprint, String resultRef, Instant occurredAt) {

        public RecordedResult {
            DomainGuard.requireText(requestFingerprint, ErrorCode.VALIDATION_FAILED, "请求指纹");
            Objects.requireNonNull(occurredAt, "occurredAt");
        }
    }
}
