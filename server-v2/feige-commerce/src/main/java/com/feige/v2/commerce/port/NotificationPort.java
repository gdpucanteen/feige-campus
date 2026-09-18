package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 交易通知端口：接单成功、发货、放款、退款结果等触达用户的通知。
 *
 * <p>通知是"尽力而为"的旁路，不得成为状态迁移的前置条件；模板渲染在 platform 上下文，
 * 交易域只提供模板键与参数，避免把文案写进领域代码。
 */
public interface NotificationPort {

    void notify(Notice notice);

    record Notice(long tenantId, PublicId recipientId, String templateKey, PublicId relatedOrderId,
                  Map<String, String> params, Instant at) {

        public Notice {
            recipientId = Objects.requireNonNull(recipientId, "recipientId");
            relatedOrderId = Objects.requireNonNull(relatedOrderId, "relatedOrderId");
            templateKey = Invariant.requireText(templateKey, ErrorCode.VALIDATION_FAILED, "通知缺少模板键");
            params = params == null ? Map.of() : Map.copyOf(params);
            at = Objects.requireNonNull(at, "at");
            if (tenantId <= 0) {
                throw ErrorCode.VALIDATION_FAILED.of("通知缺少租户归属");
            }
        }
    }
}
