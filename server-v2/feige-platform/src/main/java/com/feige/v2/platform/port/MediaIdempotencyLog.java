package com.feige.v2.platform.port;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;

/**
 * 媒体创建的命令幂等端口（fullaudit-20261015 H5 报告第 19 条登记的缺口修复）。
 *
 * <p>作用域 = 操作者 + 业务动作 + 客户端键（{@code IdempotencyKey#scopedTo} 的产物），
 * 与 identity 的 {@code idempotency_record} 同一张事实表——MySQL 唯一索引是唯一事实，
 * 键冲突/重放判定不依赖任何缓存。{@code requestFingerprint} 是请求体规范化摘要：
 * 同键不同体必须拒绝（{@code IDEMPOTENT_KEY_REUSED}），否则客户端可拿首次的键"套"后续请求。
 */
public interface MediaIdempotencyLog {

    Optional<RecordedResult> find(String scopedKey);

    /**
     * 兼容只记录最终结果的调用形态（与 identity.register 同款）。媒体创建的副作用是
     * 内容寻址的单行 insert（objectKey 唯一索引天然吸收并发重复），落键放在成功出口即可：
     * 崩溃在落键前时，重试走内容寻址复用分支而不是产生第二行。
     */
    void record(String scopedKey, String requestFingerprint, String resultRef, Instant occurredAt);

    record RecordedResult(String requestFingerprint, String resultRef, Instant occurredAt) {

        public RecordedResult {
            if (requestFingerprint == null || requestFingerprint.isBlank()) {
                throw ErrorCode.VALIDATION_FAILED.of("媒体幂等记录缺少请求指纹");
            }
            Objects.requireNonNull(occurredAt, "occurredAt");
        }
    }
}
