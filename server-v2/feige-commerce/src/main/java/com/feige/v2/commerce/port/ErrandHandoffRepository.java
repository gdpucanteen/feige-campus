package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 骑手中转交接仓储端口（6.1）。
 *
 * <p>一行一次交接提议；UNIQUE {@code uk_handoff_open (order_id, from_rider, open_token)} 是
 * "同单同发起骑手同时只有一条 OPEN（OFFERED）"的落库裁决——{@code open_token} 是生成列
 * （OFFERED→'OPEN'，终态→NULL，见 V87），只对 OPEN 行施加唯一性，终态行不占键位（P1-11：
 * 旧键 {@code (order_id, status, from_rider)} 覆盖三态全域，第二条终态行会撞键 500）。
 * insert 冲突按 false 返回，幂等/并发语义由服务层 find-existing 兜完。OFFERED→CONFIRMED/CANCELLED
 * 走 {@code row_version} CAS：承接确认与发起撤回并发时单胜，输家拿到 0 行 → CONFLICT。本表只记
 * 商定事实，订单 rider 换人由服务层在同一工作单元内对 {@code errand_order} 条件更新完成。
 */
public interface ErrandHandoffRepository {

    /** false = (order_id, OFFERED, from_rider) 唯一键冲突（该骑手对本单已有一条 OPEN）。 */
    boolean insert(HandoffRow row);

    /**
     * CAS：OFFERED→CONFIRMED/CANCELLED；影响行数为 0 表示已被并发处理，调用方翻译成 CONFLICT。
     * 目标行若因唯一键冲突无法写入也返回 false（同样翻 CONFLICT），不抛裸 1062。
     */
    boolean compareAndSet(HandoffRow next, long expectRowVersion);

    Optional<HandoffRow> find(long tenantId, PublicId id);

    /**
     * 该订单的 OPEN 交接；唯一键只按（订单，发起人）收口，本方法在多行并存时取发起最早的一条——
     * 服务层只在"当前骑手本人"发起，正常数据下至多一条，多行本身就是可核查的异常事实。
     */
    Optional<HandoffRow> findOpenByOrder(long tenantId, PublicId orderId);

    /** 幂等键查询：该骑手对本单的既有 OPEN 交接（无论目标是谁）。 */
    Optional<HandoffRow> findOpenByOrderAndRider(long tenantId, PublicId orderId, PublicId fromRider);

    /**
     * 被指派给该骑手、仍在 OFFERED 的交接（发现入口）：按发起时间升序，量级小不分页。
     * 承接人未接单前不在订单参与方之列，没有这条查询就永远看不到"别人要转给我"的事实。
     */
    java.util.List<HandoffRow> findIncoming(long tenantId, PublicId toRider);

    /**
     * 后台/参与方交接流水翻页：按状态收窄（{@code status=null} = 不限），按发起时间升序，
     * 游标是本页最后一条的 {@code <fromEpochMillis>|<id>}。
     */
    CursorPage<HandoffRow> page(long tenantId, HandoffStatus status, String cursor, int limit);

    /** 交接行（与表列一一对应）。 */
    record HandoffRow(PublicId id, long tenantId, PublicId orderId, PublicId fromRider, PublicId toRider,
                      String stage, PublicId evidenceMediaId, Instant fromConfirmedAt, Instant toConfirmedAt,
                      HandoffStatus status, PublicId createdBy, Instant createdAt, Instant updatedAt,
                      long rowVersion) {

        public HandoffRow {
            id = Objects.requireNonNull(id, "id");
            Invariant.check(tenantId > 0, ErrorCode.TENANT_CONTEXT_MISSING, "交接行缺少租户归属");
            orderId = Objects.requireNonNull(orderId, "orderId");
            fromRider = Objects.requireNonNull(fromRider, "fromRider");
            toRider = Objects.requireNonNull(toRider, "toRider");
            Invariant.check(fromRider.equals(createdBy), ErrorCode.VALIDATION_FAILED,
                    "交接行 createdBy 必须是发起骑手本人");
            stage = Invariant.requireText(stage, ErrorCode.VALIDATION_FAILED, "交接行缺少订单阶段");
            fromConfirmedAt = Objects.requireNonNull(fromConfirmedAt, "fromConfirmedAt");
            status = Objects.requireNonNull(status, "status");
        }
    }

    /** 交接状态（6.1 词表）。OFFERED→CONFIRMED/CANCELLED，终态不可再推进。 */
    enum HandoffStatus {
        OFFERED,
        CONFIRMED,
        CANCELLED
    }
}
