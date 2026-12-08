package com.feige.v2.platform.operation;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.port.SecondhandOrderReportingGateway;
import com.feige.v2.platform.port.SecondhandOrderReportingGateway.Classification;

public final class SecondhandOrderReportingService {
    private final SecondhandOrderReportingGateway classifications;
    private final AdminAuditService audit;
    private final UnitOfWork transactions;
    private final TimeProvider time;

    public SecondhandOrderReportingService(SecondhandOrderReportingGateway classifications,
            AdminAuditService audit, UnitOfWork transactions, TimeProvider time) {
        this.classifications = classifications;
        this.audit = audit;
        this.transactions = transactions;
        this.time = time;
    }

    public Classification load(ActiveTenant actor, PublicId order) {
        return classifications.find(actor.tenantId(), order)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("二手订单不存在"));
    }

    public Classification classify(ActiveTenant operator, PublicId order, boolean testOrder, long expectedVersion,
                                   String reason, IdempotencyKey key, String clientIp, String traceId) {
        if (!operator.role().canReviewVerification()) {
            throw ErrorCode.ACCESS_DENIED.of("只有校级或平台管理员可修改订单报表分类");
        }
        long school = operator.tenantId();
        String scopedKey = key.scopedTo(operator.actorId(), SecondhandOrderReportingGateway.ACTION);
        String fingerprint = fingerprint(school, order, expectedVersion, testOrder, reason);
        Classification after = new Classification(testOrder, expectedVersion + 1);
        return transactions.inTransaction(() -> {
            if (!classifications.claim(scopedKey, operator.actorId(), school, order, fingerprint, time.now())) {
                return after;
            }
            Classification before = load(operator, order);
            if (before.version() != expectedVersion
                    || !classifications.compareAndSet(school, order, before, testOrder)) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("订单统计分类已更新，请刷新后再试");
            }
            audit.record(operator, AdminAuditService.SensitiveAction.SECONDHAND_ORDER_REPORT_CLASSIFICATION,
                    "secondhand_order", order, reason, null, "testOrder=" + before.testOrder(),
                    "testOrder=" + after.testOrder() + ",version=" + after.version(), clientIp, traceId);
            classifications.complete(scopedKey, order, time.now());
            return after;
        });
    }

    private static String fingerprint(long school, PublicId order, long version, boolean testOrder, String reason) {
        String canonical = school + "|" + order.value() + "|" + version + "|" + testOrder + "|" + reason;
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 unavailable", error);
        }
    }
}
