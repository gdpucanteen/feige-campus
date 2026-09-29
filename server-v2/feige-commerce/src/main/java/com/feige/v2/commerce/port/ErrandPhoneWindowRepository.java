package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;

/**
 * 手机号展示窗口仓储端口。完成事务内写入（可见区间按订单快照分钟数）；
 * 管理员冻结/隐藏原因由后台敏感操作更新，普通读取只认区间。
 */
public interface ErrandPhoneWindowRepository {

    boolean upsert(Window window);

    Optional<Window> find(long tenantId, PublicId orderId);

    record Window(PublicId orderId, long tenantId, String audience, Instant visibleFrom, Instant visibleUntil,
                  String hiddenReason, long version) {

        public Window {
            orderId = java.util.Objects.requireNonNull(orderId, "orderId");
            if (tenantId <= 0) {
                throw com.feige.v2.kernel.error.ErrorCode.TENANT_CONTEXT_MISSING.of("手机号窗口缺少租户归属");
            }
            audience = com.feige.v2.commerce.domain.support.Invariant.requireText(audience,
                    com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED, "手机号窗口缺少可见对象");
            visibleFrom = java.util.Objects.requireNonNull(visibleFrom, "visibleFrom");
            visibleUntil = java.util.Objects.requireNonNull(visibleUntil, "visibleUntil");
        }

        public boolean openAt(Instant now) {
            return !now.isBefore(visibleFrom) && now.isBefore(visibleUntil);
        }
    }
}
