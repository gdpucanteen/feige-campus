package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.domain.policy.SecondhandOrderImageRetentionSettings;
import com.feige.v2.commerce.port.SecondhandOrderImageRetentionPort;
import com.feige.v2.commerce.port.SecondhandOrderImageRetentionPort.HoldAudit;
import com.feige.v2.commerce.port.SecondhandOrderImageRetentionPort.HoldResult;
import com.feige.v2.commerce.port.SecondhandOrderImageRetentionPort.HoldType;
import com.feige.v2.commerce.port.SecondhandOrderImageRetentionPort.OrderSnapshot;
import com.feige.v2.commerce.port.SecondhandOrderImageRetentionPort.SettingsSnapshot;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/** Coordinates order-image retention configuration, manual holds and scheduled reference release. */
public final class SecondhandOrderImageRetentionService {

    private final SecondhandOrderImageRetentionPort port;

    public SecondhandOrderImageRetentionService(SecondhandOrderImageRetentionPort port) {
        this.port = Objects.requireNonNull(port, "port");
    }

    public SettingsView settings(long tenantId) {
        return port.settings(tenantId)
                .map(row -> new SettingsView(row.settings(), row.revision(), true))
                .orElseGet(() -> new SettingsView(SecondhandOrderImageRetentionSettings.DEFAULTS, 0, false));
    }

    public SettingsView saveSettings(long tenantId, int retentionDays, PublicId actorId, Instant at,
                                     long expectedRevision) {
        SecondhandOrderImageRetentionSettings next = new SecondhandOrderImageRetentionSettings(retentionDays);
        if (!port.saveSettings(tenantId, next, actorId, at, expectedRevision)) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("订单图片保留策略已被并发修改，请刷新后重试");
        }
        return new SettingsView(next, expectedRevision + 1, true);
    }

    public OrderSnapshot order(long tenantId, PublicId orderId) {
        return port.order(tenantId, orderId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("订单图片快照不存在"));
    }

    public HoldResult applyHold(long tenantId, PublicId orderId, HoldType type, String reason,
                                PublicId actorId, String idempotencyKey, String requestHash, Instant at) {
        return port.applyHold(tenantId, orderId, type, requireReason(reason), actorId,
                requireKey(idempotencyKey), requestHash, at);
    }

    public HoldResult releaseHold(long tenantId, PublicId orderId, HoldType type, String reason,
                                  PublicId actorId, String idempotencyKey, String requestHash, Instant at) {
        return port.releaseHold(tenantId, orderId, type, requireReason(reason), actorId,
                requireKey(idempotencyKey), requestHash, at);
    }

    public List<HoldAudit> holdAudit(long tenantId, PublicId orderId) {
        return port.holdAudit(tenantId, orderId);
    }

    public int releaseDueImageReferences(Instant now, int limit) {
        return port.releaseDueImageReferences(now, limit);
    }

    private static String requireReason(String reason) {
        if (reason == null || reason.isBlank() || reason.strip().length() > 500) {
            throw ErrorCode.VALIDATION_FAILED.of("保全操作理由须为 1..500 个字符");
        }
        return reason.strip();
    }

    private static String requireKey(String key) {
        if (key == null || key.isBlank() || key.strip().length() > 128) {
            throw ErrorCode.VALIDATION_FAILED.of("保全操作必须携带有效 Idempotency-Key");
        }
        return key.strip();
    }

    public record SettingsView(SecondhandOrderImageRetentionSettings settings, long revision, boolean configured) { }
}
