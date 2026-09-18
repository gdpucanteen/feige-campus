package com.feige.v2.identity.application;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.identity.domain.DomainGuard;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 一次请求的追踪上下文：由 web 适配层在验签成功后组装，application 只消费不猜测。
 *
 * <p>{@code tokenId}/{@code sessionId} 来自服务端签发的 access 令牌声明，不是客户端字段；
 * {@link ActiveTenant} 是冻结契约、不携带这两个字段，所以撤销当前令牌这类"针对本次调用"的动作
 * 必须经由本对象传入。
 *
 * @param traceId        必填：审计与事件都要能回链到一次调用
 * @param tokenId        当前 access 令牌的撤销清单键；无登录态时为 {@code null}
 * @param sessionId      当前设备会话；无登录态时为 {@code null}
 * @param tokenExpiresAt 当前 access 令牌的到期时刻，决定黑名单条目存活多久；可为 {@code null}
 * @param idempotencyKey 客户端幂等键；缺省时依赖数据库唯一索引兜底
 */
public record RequestContext(
        String traceId,
        String tokenId,
        PublicId sessionId,
        Instant tokenExpiresAt,
        IdempotencyKey idempotencyKey) {

    public RequestContext {
        DomainGuard.requireMaxLength(traceId, 64, ErrorCode.VALIDATION_FAILED, "traceId");
    }

    public static RequestContext of(String traceId) {
        return new RequestContext(traceId, null, null, null, null);
    }

    public static RequestContext authenticated(String traceId, String tokenId, PublicId sessionId) {
        return new RequestContext(traceId, tokenId, sessionId, null, null);
    }

    /** 撤销当前令牌需要知道它的自然过期时刻，黑名单条目才能自动收缩。 */
    public static RequestContext authenticated(String traceId, String tokenId, PublicId sessionId,
                                               Instant tokenExpiresAt) {
        return new RequestContext(traceId, tokenId, sessionId, tokenExpiresAt, null);
    }

    public RequestContext withIdempotencyKey(IdempotencyKey key) {
        return new RequestContext(traceId, tokenId, sessionId, tokenExpiresAt, key);
    }

    /** 幂等键缺省时的降级说明由调用方写进审计；这里只判断有没有键。 */
    public boolean hasIdempotencyKey() {
        return idempotencyKey != null;
    }

    /** 同一操作者 + 动作 + 键值构成作用域，跨用户/跨动作复用同一字符串不会互相命中。 */
    public String scopedIdempotencyKey(Object actorScope, String action) {
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        return idempotencyKey.scopedTo(actorScope, action);
    }
}
