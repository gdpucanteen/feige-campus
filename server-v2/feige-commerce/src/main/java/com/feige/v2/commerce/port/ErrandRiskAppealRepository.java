package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 风险误判申诉仓储端口（6.4）。
 *
 * <p>一行一个"（租户, 订单）"；UNIQUE {@code (tenant_id, order_id)} 是"一单一申诉"的落库裁决——
 * 翻案（OVERTURNED）之后同单不得再申诉。裁决 PENDING→UPHELD/OVERTURNED 走
 * {@code row_version} CAS：并发裁决单胜，输家拿到 CONFLICT。
 */
public interface ErrandRiskAppealRepository {

    /** false = (tenant_id, order_id) 唯一键冲突（该单已有申诉行，含并发提交）。 */
    boolean insert(AppealRow row);

    /** CAS：裁决推进；影响行数为 0 表示已被并发裁决。 */
    boolean compareAndSet(AppealRow next, long expectRowVersion);

    Optional<AppealRow> find(long tenantId, PublicId appealId);

    /** 一单一申诉键查询。 */
    Optional<AppealRow> findByOrder(long tenantId, PublicId orderId);

    /**
     * 后台申诉列表：按状态收窄（{@code status=null} = 全部），提交时间升序。
     * 上限 200——申诉是低频人工处置面，超出的分页留给后续需要时再立游标。
     */
    List<AppealRow> list(long tenantId, AppealStatus status);

    record AppealSummary(PublicId id, PublicId orderId, PublicId appealedBy, AppealStatus status,
            PublicId resolvedBy, Instant resolvedAt, Instant createdAt, Instant updatedAt, long rowVersion) {}

    List<AppealSummary> summaries(long tenantId, AppealStatus status);

    /** 申诉行（与表列一一对应）。 */
    record AppealRow(PublicId id, long tenantId, PublicId orderId, PublicId appealedBy, String reason,
                     AppealStatus status, String resolution, PublicId resolvedBy, Instant resolvedAt,
                     Instant createdAt, Instant updatedAt, long rowVersion) {

        public AppealRow {
            id = Objects.requireNonNull(id, "id");
            if (tenantId <= 0) {
                throw ErrorCode.TENANT_CONTEXT_MISSING.of("申诉行缺少租户归属");
            }
            orderId = Objects.requireNonNull(orderId, "orderId");
            appealedBy = Objects.requireNonNull(appealedBy, "appealedBy");
            reason = Objects.requireNonNull(reason, "reason");
            status = Objects.requireNonNull(status, "status");
        }
    }

    /**
     * 申诉结论（6.4 词表）：UPHELD=维持高风险判定；OVERTURNED=误判翻案。
     * 翻案只记录结论，不回写订单风险列（风险调整仍走 markRisk 的既有通道与审计）。
     */
    enum AppealStatus {
        PENDING,
        UPHELD,
        OVERTURNED
    }
}
