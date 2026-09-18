package com.feige.v2.web.security;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.RequestContext;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.web.error.TraceIdFilter;
import jakarta.servlet.http.HttpServletRequest;

/**
 * 把 HTTP 请求翻成 application 层的入参对象。
 *
 * <p>application service 只接受 {@link RequestContext} 与 {@link ActiveTenant}，不接受
 * {@code HttpServletRequest}：否则领域逻辑会被 servlet API 绑住，也无法在无容器的单测里跑。
 */
public final class V2Requests {

    public static final String IDEMPOTENCY_HEADER = "Idempotency-Key";

    private V2Requests() {
    }

    public static RequestContext context(HttpServletRequest request) {
        String traceId = TraceIdFilter.of(request);
        V2Principal principal = V2Principal.from(request).orElse(null);
        RequestContext ctx = principal == null
                ? RequestContext.of(traceId)
                : RequestContext.authenticated(traceId, principal.claims().tokenId(), principal.claims().sessionId(),
                        principal.claims().expiresAt());
        IdempotencyKey key = idempotencyKey(request);
        return key == null ? ctx : ctx.withIdempotencyKey(key);
    }

    /** 写路径必须知道是谁、在哪个租户：匿名调用直接拒绝，不允许"由 service 自己判断"。 */
    public static ActiveTenant tenant(HttpServletRequest request) {
        return V2Principal.from(request)
                .map(V2Principal::tenant)
                .orElseThrow(() -> ErrorCode.TENANT_CONTEXT_MISSING.of("缺少已验签的登录态"));
    }

    public static IdempotencyKey idempotencyKey(HttpServletRequest request) {
        String raw = request.getHeader(IDEMPOTENCY_HEADER);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return IdempotencyKey.of(raw.trim());
        } catch (IllegalArgumentException ex) {
            throw ErrorCode.VALIDATION_FAILED.of(IDEMPOTENCY_HEADER + " 必须是 8~64 位字母/数字/-/_", ex);
        }
    }
}
