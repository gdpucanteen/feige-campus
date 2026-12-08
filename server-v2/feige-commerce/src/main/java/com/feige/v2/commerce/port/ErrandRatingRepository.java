package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.ErrandRating;
import com.feige.v2.kernel.id.PublicId;

/**
 * 跑腿订单双向评价仓储端口（P0-1，append-only）。
 *
 * <p>唯一键 (order_id, rater_account_id) 是"一人一单一次"的最终裁决：insert 返回 false 即重复。
 * 订单事实（双方账号/状态/完成时刻）由本端口薄查询供给，避免为读四个事实重建整个订单聚合。
 */
public interface ErrandRatingRepository {

    /** 插入评价；唯一键冲突（同单同评价人已有评价）返回 false。 */
    boolean insert(ErrandRating rating);

    List<ErrandRating> findForOrder(long tenantId, PublicId orderId);

    List<ErrandRating> adminView(long tenantId, PublicId orderId, boolean includeComment);

    /**
     * 订单评价事实：发单人、接单骑手（未接单为空）、状态、最后变更时刻。
     * completed 语义 = state 以 COMPLETED 开头（COMPLETED_MANUAL/AUTO/ADMIN 三种完结态）；
     * 完成时刻以 updated_at 近似（完结即最后一次状态迁移，争议变更不影响窗口的量级）。
     */
    record OrderFacts(PublicId orderId, long tenantId, PublicId requesterId, PublicId riderId,
                      String state, Instant completedAt) {

        public boolean completed() {
            return state != null && state.startsWith("COMPLETED");
        }
    }

    Optional<OrderFacts> findOrderFacts(long tenantId, PublicId orderId);

    /** 被评人聚合：评价条数与平均星级万分比（avg(stars)/5*10000，四舍五入取整，禁止浮点出域）。 */
    record RateeSummary(long ratingCount, int avgScoreBp) {

        public static RateeSummary empty() {
            return new RateeSummary(0, 0);
        }
    }

    RateeSummary rateeSummary(long tenantId, PublicId rateeAccountId);
}
