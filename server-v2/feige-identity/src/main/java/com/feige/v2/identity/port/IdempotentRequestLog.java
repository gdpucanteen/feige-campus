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

    /**
     * 原子抢占幂等键。返回 {@code true} 表示本次请求首次占有该键，可以执行副作用；
     * 返回 {@code false} 表示已有请求占有或完成了该键。
     */
    boolean tryReserve(String scopedKey, String requestFingerprint, Instant occurredAt);

    /** 将已抢占的幂等键标记为完成，并保存可重放的响应引用。 */
    void complete(String scopedKey, String requestFingerprint, String resultRef, Instant occurredAt);

    /** 业务失败时释放尚未完成的抢占，允许客户端重试。 */
    void abandon(String scopedKey);

    /** 兼容只记录最终结果的调用方；新写路径应使用 tryReserve/complete。 */
    void record(String scopedKey, String requestFingerprint, String resultRef, Instant occurredAt);

    record RecordedResult(String requestFingerprint, String resultRef, Instant occurredAt) {

        public RecordedResult {
            DomainGuard.requireText(requestFingerprint, ErrorCode.VALIDATION_FAILED, "请求指纹");
            Objects.requireNonNull(occurredAt, "occurredAt");
        }
    }
}
