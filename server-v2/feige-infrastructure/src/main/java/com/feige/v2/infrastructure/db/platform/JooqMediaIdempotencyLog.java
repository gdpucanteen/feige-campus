package com.feige.v2.infrastructure.db.platform;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.identity.port.IdempotentRequestLog;
import com.feige.v2.platform.port.MediaIdempotencyLog;

/**
 * 媒体命令幂等的 jOOQ 适配：委托 identity 的 {@code idempotency_record} 事实表实现。
 *
 * <p>同一张表、同一套唯一索引（作用域 = 操作者 + 动作 + 客户端键），平台侧只是
 * 按 feige-platform 的端口形状重新暴露——platform 模块不依赖 identity，类型各说各话，
 * 存储事实只有一份。action 名（{@code media.create}）已把媒体键与其它业务的键隔离开。
 */
public final class JooqMediaIdempotencyLog implements MediaIdempotencyLog {

    private final IdempotentRequestLog delegate;

    public JooqMediaIdempotencyLog(IdempotentRequestLog delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public Optional<RecordedResult> find(String scopedKey) {
        return delegate.find(scopedKey).map(recorded -> new RecordedResult(recorded.requestFingerprint(),
                recorded.resultRef(), recorded.occurredAt()));
    }

    @Override
    public void record(String scopedKey, String requestFingerprint, String resultRef, Instant occurredAt) {
        delegate.record(scopedKey, requestFingerprint, resultRef, occurredAt);
    }
}
