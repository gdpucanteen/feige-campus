package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireColumn;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.instant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireInstant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.ErrandRating;
import com.feige.v2.commerce.domain.errand.ErrandRating.RaterRole;
import com.feige.v2.commerce.port.ErrandRatingRepository;
import com.feige.v2.commerce.port.ErrandRatingRepository.OrderFacts;
import com.feige.v2.commerce.port.ErrandRatingRepository.RateeSummary;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;

/**
 * {@code errand_rating} 的 jOOQ 仓储（P0-1 双向评价，append-only）。
 * 租户谓词进每一条查询；唯一键 (order_id, rater_account_id) 是"一人一单一次"的最终裁决。
 */
public final class JooqErrandRatingRepository implements ErrandRatingRepository {

    private static final Table<?> RATING = table(name("errand_rating"));
    private static final Table<?> ERRAND_ORDER = table(name("errand_order"));

    private static final Field<byte[]> ID = field("errand_rating", "id");
    private static final Field<Long> TENANT_ID = fieldLong("errand_rating", "tenant_id");
    private static final Field<byte[]> ORDER_ID = field("errand_rating", "order_id");
    private static final Field<byte[]> RATER = field("errand_rating", "rater_account_id");
    private static final Field<byte[]> RATEE = field("errand_rating", "ratee_account_id");
    private static final Field<String> RATER_ROLE = fieldStr("errand_rating", "rater_role");
    private static final Field<Integer> STARS = fieldInt("errand_rating", "stars");
    private static final Field<String> TAGS = fieldStr("errand_rating", "tags");
    private static final Field<String> COMMENT = fieldStr("errand_rating", "comment");
    private static final Field<Byte> IS_POSITIVE = fieldPos("errand_rating", "is_positive");
    private static final Field<LocalDateTime> CREATED_AT = fieldTs("errand_rating", "created_at");

    private static Field<byte[]> field(String table, String name) {
        return DSL.field(name(table, name), byte[].class);
    }

    private static Field<String> fieldStr(String table, String name) {
        return DSL.field(name(table, name), String.class);
    }

    private static Field<Integer> fieldInt(String table, String name) {
        return DSL.field(name(table, name), Integer.class);
    }

    private static Field<Long> fieldLong(String table, String name) {
        return DSL.field(name(table, name), Long.class);
    }

    private static Field<LocalDateTime> fieldTs(String table, String name) {
        return DSL.field(name(table, name), LocalDateTime.class);
    }

    private static Field<Byte> fieldPos(String table, String name) {
        return DSL.field(name(table, name), Byte.class);
    }

    private final DSLContext dsl;

    public JooqErrandRatingRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean insert(ErrandRating rating) {
        Objects.requireNonNull(rating, "rating");
        return dsl.insertInto(RATING)
                .set(ID, UuidBytes.toBytes(rating.ratingId().uuid()))
                .set(TENANT_ID, rating.tenantId())
                .set(ORDER_ID, UuidBytes.toBytes(rating.orderId().uuid()))
                .set(RATER, UuidBytes.toBytes(rating.raterAccountId().uuid()))
                .set(RATEE, UuidBytes.toBytes(rating.rateeAccountId().uuid()))
                .set(RATER_ROLE, rating.raterRole().name())
                .set(STARS, rating.stars())
                .set(TAGS, rating.tagsJoined())
                .set(COMMENT, rating.comment())
                .set(IS_POSITIVE, (byte) (rating.isPositive() ? 1 : 0))
                .set(CREATED_AT, utc(rating.createdAt()))
                .execute() > 0;
    }

    @Override
    public List<ErrandRating> findForOrder(long tenantId, PublicId orderId) {
        return adminView(tenantId, orderId, true);
    }

    @Override
    public List<ErrandRating> adminView(long tenantId, PublicId orderId, boolean includeComment) {
        Field<String> comment = includeComment ? COMMENT : org.jooq.impl.DSL.inline((String) null).as(COMMENT.getName());
        return dsl.select(ID, TENANT_ID, ORDER_ID, RATER, RATEE, RATER_ROLE, STARS, TAGS, comment, CREATED_AT)
                .from(RATING)
                .where(TENANT_ID.eq(tenantId))
                .and(ORDER_ID.eq(UuidBytes.toBytes(orderId.uuid())))
                .orderBy(CREATED_AT.asc())
                .fetch(this::map);
    }

    @Override
    public Optional<OrderFacts> findOrderFacts(long tenantId, PublicId orderId) {
        Field<byte[]> eoId = field("errand_order", "id");
        Field<Long> eoTenant = fieldLong("errand_order", "tenant_id");
        Field<byte[]> eoRequester = field("errand_order", "requester_id");
        Field<byte[]> eoRider = field("errand_order", "rider_id");
        Field<String> eoState = fieldStr("errand_order", "order_state");
        // 评价窗口必须从"完成时刻"起算：updated_at 会被后续争议/救援扫描刷新，
        // 用它当基准会把 7 天窗口无限续期（最长可拖到十余天）。
        Field<LocalDateTime> eoCompleted = fieldTs("errand_order", "completed_at");
        return dsl.select(eoId, eoTenant, eoRequester, eoRider, eoState, eoCompleted)
                .from(ERRAND_ORDER)
                .where(eoTenant.eq(tenantId))
                .and(eoId.eq(UuidBytes.toBytes(orderId.uuid())))
                .limit(1)
                .fetch(r -> {
                    PublicId id = requireColumn(id(r.get(eoId)), "id", "跑腿订单", null);
                    return new OrderFacts(id,
                            requireColumn(r.get(eoTenant), "tenant_id", "跑腿订单", id),
                            requireColumn(id(r.get(eoRequester)), "requester_id", "跑腿订单", id),
                            id(r.get(eoRider)),
                            requireColumn(r.get(eoState), "order_state", "跑腿订单", id),
                            instant(r.get(eoCompleted)));
                })
                .stream().findFirst();
    }

    @Override
    public RateeSummary rateeSummary(long tenantId, PublicId rateeAccountId) {
        // 聚合列必须显式别名并按索引取值：jOOQ 会把未别名的表达式规范化成整串列名，
        // 按名字取直接 indexFail（线上 400 的根因）。
        Field<Integer> cnt = DSL.count().as("cnt");
        Field<Integer> avgBp = DSL.field("ROUND(COALESCE(AVG({0}), 0) * 2000)", Integer.class, STARS).as("avg_bp");
        Record row = dsl.select(cnt, avgBp)
                .from(RATING)
                .where(TENANT_ID.eq(tenantId))
                .and(RATEE.eq(UuidBytes.toBytes(rateeAccountId.uuid())))
                .fetchOne();
        if (row == null) {
            return RateeSummary.empty();
        }
        Integer count = row.get(0, Integer.class);
        Integer bp = row.get(1, Integer.class);
        if (count == null || count == 0 || bp == null) {
            return RateeSummary.empty();
        }
        return new RateeSummary(count, bp);
    }

    // ------------------------------------------------------------------ 内部

    private ErrandRating map(Record row) {
        PublicId ratingId = requireColumn(id(row.get(ID)), "id", "跑腿评价", null);
        return new ErrandRating(
                ratingId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "跑腿评价", ratingId),
                requireColumn(id(row.get(ORDER_ID)), "order_id", "跑腿评价", ratingId),
                requireColumn(id(row.get(RATER)), "rater_account_id", "跑腿评价", ratingId),
                requireColumn(id(row.get(RATEE)), "ratee_account_id", "跑腿评价", ratingId),
                RaterRole.valueOf(requireColumn(row.get(RATER_ROLE), "rater_role", "跑腿评价", ratingId)),
                requireColumn(row.get(STARS), "stars", "跑腿评价", ratingId),
                splitTags(row.get(TAGS)),
                row.get(COMMENT),
                requireInstant(row.get(CREATED_AT), "created_at", "跑腿评价", ratingId));
    }

    private static List<String> splitTags(String joined) {
        return joined == null || joined.isBlank() ? List.of() : List.of(joined.split(","));
    }
}
