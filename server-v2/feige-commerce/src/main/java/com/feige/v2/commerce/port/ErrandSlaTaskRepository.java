package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.ErrandSlaLayer;
import com.feige.v2.commerce.domain.errand.ErrandSlaTaskKind;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 分层 SLA 救援任务仓储端口（6.2）。
 *
 * <p>每轮一行，OPEN 状态下同一"（租户, 订单, 任务类型）"；同键唯一索引 {@code uk_sla_task_dedupe} 是
 * "重复告警不重复建任务"的落库裁决——insert 冲突按 false 返回，幂等语义由服务层
 * find-existing 兜完。状态推进（升级/关闭/取消）全部走 {@code row_version} CAS。
 */
public interface ErrandSlaTaskRepository {

    /** false = (tenant_id, order_id, kind) 唯一键冲突（并发同告警），调用方改走 find-existing。 */
    boolean insert(SlaTaskRow row);

    /** CAS：层级/状态/结论推进；影响行数为 0 表示并发修改，调用方翻译成 CONFLICT。 */
    boolean compareAndSet(SlaTaskRow next, long expectRowVersion);

    Optional<SlaTaskRow> find(long tenantId, PublicId id);

    Optional<SlaTaskRow> findSummary(long tenantId, PublicId id);

    /** 幂等键查询：同单同类型优先 OPEN，否则最近一轮终态。 */
    Optional<SlaTaskRow> findByDedupe(long tenantId, PublicId orderId, ErrandSlaTaskKind kind);

    /**
     * 救援队列翻页：按 {@code due_at} 升序、NULL 最后（与 rescue-queue 同一排序事实），
     * 游标是本页最后一条的 {@code <ISO instant>|<id>}（无截止写 {@code n|<id>}）。
     */
    CursorPage<SlaTaskRow> page(long tenantId, SlaTaskStatus status, ErrandSlaLayer layer,
                                ErrandSlaTaskKind kind, String cursor, int limit);

    default CursorPage<SlaTaskRow> history(SlaTaskRow anchor, PublicId before, int limit) {
        return history(anchor, before, limit, true);
    }

    CursorPage<SlaTaskRow> history(SlaTaskRow anchor, PublicId before, int limit, boolean includeResult);

    CursorPage<SlaTaskRow> page(long tenantId, SlaTaskStatus status, ErrandSlaLayer layer,
            ErrandSlaTaskKind kind, String cursor, int limit, boolean includeResult);

    java.util.List<SlaTaskRow> openForOrders(long tenantId, java.util.List<PublicId> orderIds);

    /** 任务行（与表列一一对应）。 */
    record SlaTaskRow(PublicId id, long tenantId, PublicId orderId, ErrandSlaTaskKind kind,
                      ErrandSlaLayer layer, PublicId owner, Instant dueAt, SlaTaskStatus status,
                      String result, PublicId createdBy, Instant createdAt, Instant updatedAt,
                      long rowVersion, Instant firstRespondedAt, Instant nextFollowUpAt, String ownerDisplayName) {

        public SlaTaskRow(PublicId id, long tenantId, PublicId orderId, ErrandSlaTaskKind kind,
                          ErrandSlaLayer layer, PublicId owner, Instant dueAt, SlaTaskStatus status,
                          String result, PublicId createdBy, Instant createdAt, Instant updatedAt,
                          long rowVersion, Instant firstRespondedAt, Instant nextFollowUpAt) {
            this(id, tenantId, orderId, kind, layer, owner, dueAt, status, result, createdBy, createdAt,
                    updatedAt, rowVersion, firstRespondedAt, nextFollowUpAt, null);
        }

        public SlaTaskRow(PublicId id, long tenantId, PublicId orderId, ErrandSlaTaskKind kind,
                          ErrandSlaLayer layer, PublicId owner, Instant dueAt, SlaTaskStatus status,
                          String result, PublicId createdBy, Instant createdAt, Instant updatedAt, long rowVersion) {
            this(id, tenantId, orderId, kind, layer, owner, dueAt, status, result, createdBy, createdAt,
                    updatedAt, rowVersion, null, null);
        }

        public SlaTaskRow withoutResult() {
            return new SlaTaskRow(id, tenantId, orderId, kind, layer, owner, dueAt, status, null, createdBy,
                    createdAt, updatedAt, rowVersion, firstRespondedAt, nextFollowUpAt, ownerDisplayName);
        }

        public SlaTaskRow {
            id = Objects.requireNonNull(id, "id");
            if (tenantId <= 0) {
                throw ErrorCode.TENANT_CONTEXT_MISSING.of("SLA 任务行缺少租户归属");
            }
            orderId = Objects.requireNonNull(orderId, "orderId");
            kind = Objects.requireNonNull(kind, "kind");
            layer = Objects.requireNonNull(layer, "layer");
            status = Objects.requireNonNull(status, "status");
            createdBy = Objects.requireNonNull(createdBy, "createdBy");
        }
    }

    /** 任务状态（6.2 词表）。OPEN→DONE/CANCELLED，终态不可再推进。 */
    enum SlaTaskStatus {
        OPEN,
        DONE,
        CANCELLED
    }
}
