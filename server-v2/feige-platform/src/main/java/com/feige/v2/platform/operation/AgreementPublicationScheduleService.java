package com.feige.v2.platform.operation;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 规则文章预约发布；每条到期排期独立事务，失败不阻塞同批其他文章。 */
public final class AgreementPublicationScheduleService {
    private static final Logger LOG = LoggerFactory.getLogger(AgreementPublicationScheduleService.class);
    private final AgreementService agreements;
    private final AgreementPublicationScheduleStore store;
    private final UnitOfWork unitOfWork;
    private final TimeProvider time;

    public AgreementPublicationScheduleService(AgreementService agreements,
            AgreementPublicationScheduleStore store, UnitOfWork unitOfWork, TimeProvider time) {
        this.agreements = Objects.requireNonNull(agreements, "agreements");
        this.store = Objects.requireNonNull(store, "store");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.time = Objects.requireNonNull(time, "time");
    }

    public Optional<AgreementPublicationSchedule> latest(String docKey) {
        agreements.getByKey(docKey);
        return store.latest(docKey);
    }

    public AgreementPublicationSchedule schedule(String docKey, long expectedEditRevision,
            Instant effectiveAt, String scheduledBy, String reason) {
        if (effectiveAt == null || !effectiveAt.isAfter(time.now())) {
            throw ErrorCode.VALIDATION_FAILED.of("生效时间必须晚于当前时间");
        }
        if (expectedEditRevision < 0) throw ErrorCode.VALIDATION_FAILED.of("editRevision 不能为负数");
        if (scheduledBy == null || scheduledBy.isBlank() || scheduledBy.length() > 64) {
            throw ErrorCode.VALIDATION_FAILED.of("预约人非法");
        }
        if (reason == null || reason.trim().length() < 2 || reason.length() > 200) {
            throw ErrorCode.VALIDATION_FAILED.of("预约理由须为 2 到 200 字");
        }
        AgreementDocument draft = agreements.getByKey(docKey);
        if (draft.status() != AgreementDocument.Status.DRAFT
                || draft.editRevision() != expectedEditRevision) {
            throw ErrorCode.CONFLICT.of("待发布草稿已变更，请刷新后重试");
        }
        AgreementPublicationSchedule schedule = new AgreementPublicationSchedule(
                PublicId.random().value(), docKey, expectedEditRevision, effectiveAt,
                AgreementPublicationSchedule.Status.SCHEDULED, scheduledBy, reason.trim(),
                time.now(), null, null, null);
        if (!unitOfWork.inTransaction(() -> store.insert(schedule))) {
            throw ErrorCode.CONFLICT.of("待发布草稿已变更或已有预约，请刷新后重试");
        }
        return schedule;
    }

    public AgreementPublicationSchedule cancel(String docKey, String scheduleId, String cancelledBy) {
        agreements.getByKey(docKey);
        if (cancelledBy == null || cancelledBy.isBlank()) throw ErrorCode.VALIDATION_FAILED.of("取消人缺失");
        requireScheduleId(scheduleId);
        return unitOfWork.inTransaction(() -> {
            if (!store.cancel(docKey, scheduleId, cancelledBy, time.now())) {
                throw ErrorCode.CONFLICT.of("预约已变更或生效，请刷新后重试");
            }
            return store.find(docKey, scheduleId)
                    .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("取消后预约记录丢失"));
        });
    }

    public int activateDue(Instant now) {
        Objects.requireNonNull(now, "now");
        int applied = 0;
        for (String id : store.dueIds(now, 100)) {
            try {
                boolean changed = unitOfWork.inTransaction(() -> {
                    AgreementPublicationSchedule due = store.lockDue(id, now).orElse(null);
                    if (due == null) return false;
                    agreements.publish(due.docKey(), due.draftEditRevision(), "scheduled:" + due.scheduledBy());
                    if (!store.markApplied(id, now)) {
                        throw ErrorCode.INTERNAL_ERROR.of("预约发布状态写入失败");
                    }
                    return true;
                });
                if (changed) applied++;
            } catch (V2Exception failure) {
                if (failure.errorCode() == ErrorCode.CONFLICT || failure.errorCode() == ErrorCode.RESOURCE_NOT_FOUND) {
                    try {
                        store.markFailed(id, now, "DRAFT_CHANGED_OR_VERSION_CONFLICT");
                    } catch (RuntimeException markFailure) {
                        LOG.error("协议预约发布失败状态写入失败，等待重试 scheduleId={}", id, markFailure);
                    }
                } else {
                    LOG.error("协议预约发布失败，等待重试 scheduleId={}", id, failure);
                }
            } catch (RuntimeException failure) {
                LOG.error("协议预约发布基础设施失败，等待重试 scheduleId={}", id, failure);
            }
        }
        return applied;
    }

    private static void requireScheduleId(String scheduleId) {
        try {
            PublicId.of(java.util.UUID.fromString(scheduleId));
        } catch (RuntimeException invalid) {
            throw ErrorCode.VALIDATION_FAILED.of("scheduleId 非法");
        }
    }
}
