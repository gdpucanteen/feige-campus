package com.feige.v2.infrastructure.db.commerce;

import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.count;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.sum;
import static org.jooq.impl.DSL.table;

import java.util.Objects;

import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

import com.feige.v2.commerce.port.UserReputationQuery;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;

/**
 * {@link UserReputationQuery} 的 jOOQ 实现：跨校汇总跑腿 + 二手评价里该账号被评的好评数与总数。
 *
 * <p>两张表的被评人列都是账号 id（BINARY(16)），这里不挂租户谓词——好评率是账号级信誉，
 * 跨校跟随账号（与积分/签到同口径）。聚合列显式别名，按索引取值（与
 * {@code JooqErrandRatingRepository#rateeSummary} 同一 jOOQ 未别名列名陷阱规避）。
 */
public final class JooqUserReputationQuery implements UserReputationQuery {

    private static final Table<?> ERRAND = table(name("errand_rating"));
    private static final Field<byte[]> ERRAND_RATEE = field(name("errand_rating", "ratee_account_id"), byte[].class);
    private static final Field<Integer> ERRAND_POSITIVE = field(name("errand_rating", "is_positive"), Integer.class);

    private static final Table<?> SECONDHAND = table(name("secondhand_transaction_rating"));
    private static final Field<byte[]> SECONDHAND_RATEE =
            field(name("secondhand_transaction_rating", "ratee_id"), byte[].class);
    private static final Field<Integer> SECONDHAND_POSITIVE =
            field(name("secondhand_transaction_rating", "is_positive"), Integer.class);

    private final DSLContext dsl;

    public JooqUserReputationQuery(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Reputation summary(PublicId accountId) {
        Objects.requireNonNull(accountId, "accountId");
        byte[] id = UuidBytes.toBytes(accountId.uuid());

        long[] errand = countFor(ERRAND, ERRAND_RATEE, ERRAND_POSITIVE, id);
        long[] secondhand = countFor(SECONDHAND, SECONDHAND_RATEE, SECONDHAND_POSITIVE, id);

        long total = errand[0] + secondhand[0];
        long positive = errand[1] + secondhand[1];
        if (total == 0) {
            return Reputation.empty();
        }
        return new Reputation(total, positive);
    }

    /** 返回 [totalCount, positiveCount]：COUNT(*) 与 SUM(is_positive)。 */
    private long[] countFor(Table<?> table, Field<byte[]> rateeColumn, Field<Integer> positiveColumn,
                            byte[] accountId) {
        Field<Integer> totalAlias = count().as("cnt");
        Field<?> positiveAlias = coalesce(sum(positiveColumn), 0).as("pos");
        org.jooq.Record row = dsl.select(totalAlias, positiveAlias)
                .from(table)
                .where(rateeColumn.eq(accountId))
                .fetchOne();
        if (row == null) {
            return new long[] {0, 0};
        }
        Integer cnt = row.get(totalAlias);
        Object posRaw = row.get(positiveAlias);
        long pos = (posRaw instanceof Number number) ? number.longValue() : 0L;
        return new long[] {cnt == null ? 0L : cnt, pos};
    }
}
