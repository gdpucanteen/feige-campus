package com.feige.v2.bootstrap.event;

import java.util.List;
import java.util.Objects;

import com.feige.v2.content.application.ContentApplicationService;
import com.feige.v2.content.application.ContentCacheKeyFactory.ViewerClass;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.kernel.id.PublicId;

/**
 * {@code studentVerification.changed} 定向清理读者认证类别对应的内容缓存。
 *
 * <p>内容授权每次请求都先按当前身份判定，详情缓存也按读者类别分桶；认证变化不触发全校搜索
 * 重建或分享令牌撤销。事件不携带历史访问内容 ID，而当前生产列表不缓存，因此本处理器清理内容侧
 * 能从账户 ID 确定的作者流 key。若将来启用按读者缓存，必须先扩展事件/查询契约提供可界定的
 * key 集合，不能在此做全库扫描。
 */
public final class StudentVerificationChangeHandler {

    private final ContentApplicationService contents;

    public StudentVerificationChangeHandler(ContentApplicationService contents) {
        this.contents = Objects.requireNonNull(contents, "contents");
    }

    public String onStudentVerificationChanged(DomainEventEnvelope<?> envelope) {
        var payload = EventPayloads.payloadOf(envelope);
        PublicId accountId = EventPayloads.requirePublicId(payload, "accountId");
        long schoolId = EventPayloads.requireLong(payload, "schoolId");
        long policyVersion = EventPayloads.requireLong(payload, "policyVersion");
        if (schoolId <= 0 || policyVersion < 1) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                    .of("studentVerification.changed 负载 schoolId/policyVersion 非法");
        }
        if (envelope.tenantId() == null || envelope.tenantId() != schoolId) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                    .of("studentVerification.changed 信封 tenantId 与 schoolId 不一致");
        }

        VerificationStatus previousStatus = parseStatus(EventPayloads.requireText(payload, "previousStatus"),
                "previousStatus");
        VerificationStatus status = parseStatus(EventPayloads.requireText(payload, "status"), "status");
        ViewerClass previousClass = viewerClass(previousStatus);
        List<String> evicted = contents.invalidateForViewer(schoolId, accountId, previousClass, List.of());
        return "student-verification-changed:school=" + schoolId + ":account=" + accountId.value()
                + ":previous=" + previousStatus + ":current=" + status + ":policyVersion=" + policyVersion
                + ":evicted=" + (evicted == null ? 0 : evicted.size());
    }

    private static VerificationStatus parseStatus(String raw, String field) {
        try {
            return VerificationStatus.valueOf(raw);
        } catch (IllegalArgumentException exception) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                    .of("studentVerification.changed 负载字段 " + field + " 非法: " + raw);
        }
    }

    private static ViewerClass viewerClass(VerificationStatus status) {
        return switch (status) {
            case VERIFIED -> ViewerClass.VERIFIED_SAME_SCHOOL;
            case PENDING -> ViewerClass.PENDING;
            case REJECTED -> ViewerClass.REJECTED;
            case EXPIRED -> ViewerClass.EXPIRED;
            case REVOKED -> ViewerClass.REVOKED;
            case UNVERIFIED -> ViewerClass.UNVERIFIED;
        };
    }
}
