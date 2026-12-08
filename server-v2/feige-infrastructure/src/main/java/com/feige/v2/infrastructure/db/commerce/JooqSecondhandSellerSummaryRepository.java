package com.feige.v2.infrastructure.db.commerce;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.round;
import static org.jooq.impl.DSL.table;

import java.util.Objects;
import com.feige.v2.commerce.port.SecondhandSellerSummaryRepository;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record1;
import org.jooq.Record2;
import org.jooq.Record3;
import org.jooq.Table;

/**
 * 卖家成交/评价概览（V65 批次）的 jOOQ 直读：两条 COUNT/AVG，各一行，无写路径。
 *
 * <p>事实源都是既有表：成交件数取 {@code secondhand_order}（卖家侧 COMPLETED 终态，排除测试订单，退款与赠送按学校策略过滤，
 * 走 {@code idx_sh_order_seller (seller_id, id)} 前缀 + 租户谓词）；评分聚合取
 * {@code secondhand_transaction_rating}（{@code rated_side='BUYER'} = 买家评卖家，
 * 即卖家收到的评分，走 {@code idx_sh_rating_ratee (tenant_id, ratee_id, created_at)}）。
 * AVG 的四舍五入交给 SQL ROUND，与"平均分取整展示"的契约口径一致；无评分行 average 为 NULL，
 * 不编造默认分。
 */
public final class JooqSecondhandSellerSummaryRepository implements SecondhandSellerSummaryRepository {

    private static final Table<?> ORDERS = table(name("secondhand_order"));
    private static final Table<?> RATINGS = table(name("secondhand_transaction_rating"));

    private static final Field<Long> ORDER_TENANT_ID = field(name("secondhand_order", "tenant_id"), Long.class);
    private static final Field<byte[]> ORDER_SELLER_ID =
            field(name("secondhand_order", "seller_id"), byte[].class);
    private static final Field<String> ORDER_STATE =
            field(name("secondhand_order", "order_state"), String.class);
    private static final Field<String> ORDER_PAYMENT_STATE =
            field(name("secondhand_order", "payment_state"), String.class);
    private static final Field<Boolean> FREE_GIFT =
            field(name("secondhand_order", "free_gift"), Boolean.class);
    private static final Field<Boolean> REPORTING_TEST_ORDER =
            field(name("secondhand_order", "reporting_test_order"), Boolean.class);

    private static final Field<Long> RATING_TENANT_ID =
            field(name("secondhand_transaction_rating", "tenant_id"), Long.class);
    private static final Field<byte[]> RATING_RATEE_ID =
            field(name("secondhand_transaction_rating", "ratee_id"), byte[].class);
    private static final Field<String> RATING_SIDE =
            field(name("secondhand_transaction_rating", "rated_side"), String.class);
    private static final Field<Integer> RATING_SCORE =
            field(name("secondhand_transaction_rating", "score"), Integer.class);

    private final DSLContext dsl;

    public JooqSecondhandSellerSummaryRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public long countSold(long tenantId, PublicId sellerUserId,
                          SecondhandGlobalSettings.SellerCountPolicy policy) {
        Objects.requireNonNull(sellerUserId, "sellerUserId");
        Objects.requireNonNull(policy, "policy");
        var scope = ORDER_TENANT_ID.eq(tenantId)
                .and(ORDER_SELLER_ID.eq(UuidBytes.toBytes(sellerUserId.uuid())))
                .and(ORDER_STATE.eq("COMPLETED"))
                .and(REPORTING_TEST_ORDER.isFalse());
        if (!policy.includeFullyRefunded()) {
            scope = scope.and(ORDER_PAYMENT_STATE.ne("REFUNDED_FULL"));
        }
        if (!policy.includePartiallyRefunded()) {
            scope = scope.and(ORDER_PAYMENT_STATE.ne("REFUNDED_PARTIAL"));
        }
        if (!policy.includeFreeGifts()) {
            scope = scope.and(FREE_GIFT.isFalse());
        }
        Long count = dsl.selectCount().from(ORDERS).where(scope).fetchOne(0, long.class);
        return count == null ? 0L : count;
    }

    @Override
    public SoldCountPreview previewSoldCount(long tenantId,
                                             SecondhandGlobalSettings.SellerCountPolicy current,
                                             SecondhandGlobalSettings.SellerCountPolicy proposed) {
        Objects.requireNonNull(current, "current");
        Objects.requireNonNull(proposed, "proposed");
        long currentCount = 0;
        long proposedCount = 0;
        long affectedOrders = 0;
        for (Record3<String, Boolean, Integer> group : dsl
                .select(ORDER_PAYMENT_STATE, FREE_GIFT, org.jooq.impl.DSL.count())
                .from(ORDERS)
                .where(ORDER_TENANT_ID.eq(tenantId))
                .and(ORDER_STATE.eq("COMPLETED"))
                .and(REPORTING_TEST_ORDER.isFalse())
                .groupBy(ORDER_PAYMENT_STATE, FREE_GIFT)
                .fetch()) {
            long count = group.value3();
            boolean before = included(current, group.value1(), Boolean.TRUE.equals(group.value2()));
            boolean after = included(proposed, group.value1(), Boolean.TRUE.equals(group.value2()));
            if (before) currentCount += count;
            if (after) proposedCount += count;
            if (before != after) affectedOrders += count;
        }
        return new SoldCountPreview(currentCount, proposedCount, affectedOrders);
    }

    private static boolean included(SecondhandGlobalSettings.SellerCountPolicy policy,
                                    String paymentState, boolean freeGift) {
        return (policy.includeFreeGifts() || !freeGift)
                && (policy.includeFullyRefunded() || !"REFUNDED_FULL".equals(paymentState))
                && (policy.includePartiallyRefunded() || !"REFUNDED_PARTIAL".equals(paymentState));
    }

    @Override
    public RatingAggregate ratingAggregateFor(long tenantId, PublicId rateeUserId) {
        Objects.requireNonNull(rateeUserId, "rateeUserId");
        Record2<Integer, java.math.BigDecimal> row = dsl.select(org.jooq.impl.DSL.count(), round(org.jooq.impl.DSL.avg(RATING_SCORE)))
                .from(RATINGS)
                .where(RATING_TENANT_ID.eq(tenantId))
                .and(RATING_RATEE_ID.eq(UuidBytes.toBytes(rateeUserId.uuid())))
                .and(RATING_SIDE.eq("BUYER"))
                .fetchOne();
        if (row == null) {
            return new RatingAggregate(0L, null);
        }
        Long count = row.get(0, Long.class);
        Integer average = row.get(1, Integer.class);
        long safeCount = count == null ? 0L : count;
        return new RatingAggregate(safeCount, safeCount == 0 ? null : average);
    }
}
