package com.feige.v2.infrastructure.db.content;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.sum;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import com.feige.v2.content.port.AggregateSearchPort;
import com.feige.v2.infrastructure.db.AccountSearchVisibility;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.db.commerce.SecondhandSearchPredicate;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/**
 * {@link AggregateSearchPort} 的 MySQL 直连实现：身份表与二手商品表只读候选 +
 * {@code search_log}（V124）写入/聚合。
 *
 * <p>三域共同纪律：租户谓词永远第一个进 {@code WHERE}（account 用 {@code home_school_id}，
 * 这是账号归属学校；商品用 {@code tenant_id}），跨校候选绝不下发。关键词 LIKE 的
 * {@code %/_} 一律按显式转义符 {@code !} 转成字面量——用户输入不是通配符语法。
 */
public final class JooqAggregateSearchPort implements AggregateSearchPort {

    private static final Table<?> ACCOUNT = table(name("account"));
    private static final Table<?> LISTING = table(name("secondhand_listing"));
    private static final Table<?> SEARCH_LOG = table(name("search_log"));

    private static final Field<byte[]> ACCOUNT_ID = field(name("account", "id"), byte[].class);
    private static final Field<String> ACCOUNT_DISPLAY_NAME =
            field(name("account", "display_name"), String.class);
    private static final Field<Long> ACCOUNT_HOME_SCHOOL =
            field(name("account", "home_school_id"), Long.class);
    private static final Field<String> ACCOUNT_STATUS = field(name("account", "status"), String.class);
    private static final Field<LocalDateTime> ACCOUNT_DELETED_AT =
            field(name("account", "deleted_at"), LocalDateTime.class);

    private static final Field<byte[]> LISTING_ID = field(name("secondhand_listing", "id"), byte[].class);
    private static final Field<Long> LISTING_TENANT =
            field(name("secondhand_listing", "tenant_id"), Long.class);
    private static final Field<String> LISTING_TITLE = field(name("secondhand_listing", "title"), String.class);
    private static final Field<String> LISTING_CATEGORY = field(name("secondhand_listing", "category"), String.class);
    private static final Field<Long> LISTING_PRICE_MINOR =
            field(name("secondhand_listing", "price_minor"), Long.class);
    private static final Field<String> LISTING_CURRENCY =
            field(name("secondhand_listing", "currency"), String.class);
    private static final Field<String> LISTING_STATE = field(name("secondhand_listing", "state"), String.class);
    private static final Field<Boolean> LISTING_ANONYMOUS =
            field(name("secondhand_listing", "anonymous"), Boolean.class);
    private static final Field<LocalDateTime> LISTING_DELETED_AT =
            field(name("secondhand_listing", "deleted_at"), LocalDateTime.class);

    private static final Field<byte[]> LOG_ID = field(name("search_log", "id"), byte[].class);
    private static final Field<Long> LOG_TENANT = field(name("search_log", "tenant_id"), Long.class);
    private static final Field<byte[]> LOG_ACCOUNT_ID = field(name("search_log", "account_id"), byte[].class);
    private static final Field<String> LOG_KEYWORD = field(name("search_log", "keyword"), String.class);
    private static final Field<Integer> LOG_HITS = field(name("search_log", "hits"), Integer.class);
    private static final Field<Long> LOG_BUCKET_MINUTE =
            field(name("search_log", "bucket_minute"), Long.class);
    private static final Field<LocalDateTime> LOG_CREATED_AT =
            field(name("search_log", "created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> LOG_UPDATED_AT =
            field(name("search_log", "updated_at"), LocalDateTime.class);

    private final DSLContext dsl;

    public JooqAggregateSearchPort(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public List<UserHit> searchUsers(long tenantId, UUID readerId, String keyword, UUID cursor, int limit) {
        var select = dsl.select(ACCOUNT_ID, ACCOUNT_DISPLAY_NAME).from(ACCOUNT)
                .where(ACCOUNT_HOME_SCHOOL.eq(tenantId)
                        .and(ACCOUNT_STATUS.eq("ACTIVE"))
                        .and(ACCOUNT_DELETED_AT.isNull())
                        .and(AccountSearchVisibility.searchable(tenantId, readerId, ACCOUNT_ID))
                        .and(ACCOUNT_DISPLAY_NAME.likeIgnoreCase(like(keyword), '!')));
        if (cursor != null) {
            select = select.and(ACCOUNT_ID.gt(UuidBytes.toBytes(cursor)));
        }
        return select.orderBy(ACCOUNT_ID.asc()).limit(limit)
                .fetch(record -> new UserHit(UuidBytes.fromBytes(record.get(ACCOUNT_ID)),
                        record.get(ACCOUNT_DISPLAY_NAME)));
    }

    @Override
    public List<GoodsHit> searchGoods(long tenantId, String keyword, UUID cursor, int limit) {
        var select = dsl.select(LISTING_ID, LISTING_TITLE, LISTING_PRICE_MINOR, LISTING_CURRENCY).from(LISTING)
                .where(LISTING_TENANT.eq(tenantId)
                        .and(LISTING_STATE.eq(com.feige.v2.commerce.domain.trade.SecondhandListing.State.ON_SALE.name()))
                        .and(LISTING_ANONYMOUS.isFalse())
                        .and(LISTING_DELETED_AT.isNull())
                        .and(SecondhandSearchPredicate.matches(dsl, tenantId, keyword, LISTING_TITLE, LISTING_CATEGORY)));
        if (cursor != null) {
            select = select.and(LISTING_ID.gt(UuidBytes.toBytes(cursor)));
        }
        return select.orderBy(LISTING_ID.asc()).limit(limit)
                .fetch(record -> new GoodsHit(UuidBytes.fromBytes(record.get(LISTING_ID)),
                        record.get(LISTING_TITLE), record.get(LISTING_PRICE_MINOR),
                        record.get(LISTING_CURRENCY)));
    }

    @Override
    public void recordSearch(long tenantId, UUID accountId, String keyword, Instant now) {
        LocalDateTime moment = utc(now);
        long epochMinute = now.getEpochSecond() / 60L;
        long bucket = (epochMinute / 10L) * 10L;
        dsl.insertInto(SEARCH_LOG)
                .columns(LOG_ID, LOG_TENANT, LOG_ACCOUNT_ID, LOG_KEYWORD, LOG_HITS, LOG_BUCKET_MINUTE,
                        LOG_CREATED_AT, LOG_UPDATED_AT)
                .values(UuidBytes.toBytes(PublicId.random().uuid()), tenantId, UuidBytes.toBytes(accountId),
                        keyword, 1, bucket, moment, moment)
                .onDuplicateKeyUpdate()
                .set(LOG_HITS, LOG_HITS.add(1))
                .set(LOG_UPDATED_AT, moment)
                .execute();
    }

    @Override
    public List<HotWord> hotWords(long tenantId, Instant now, int limit) {
        LocalDateTime since = utc(now.minus(7, ChronoUnit.DAYS));
        var hits = sum(LOG_HITS);
        return dsl.select(LOG_KEYWORD, hits)
                .from(SEARCH_LOG)
                .where(LOG_TENANT.eq(tenantId).and(LOG_CREATED_AT.ge(since)))
                .groupBy(LOG_KEYWORD)
                .orderBy(hits.desc(), LOG_KEYWORD.asc())
                .limit(limit)
                .fetch(record -> new HotWord(record.get(LOG_KEYWORD), record.get(hits, Long.class)));
    }

    /** 用户输入归一为 LIKE 模式：%/_/! 按显式转义符 {@code !} 转义。 */
    private static String like(String keyword) {
        String escaped = keyword.trim()
                .replace("!", "!!").replace("%", "!%").replace("_", "!_");
        return "%" + escaped + "%";
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant.truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC);
    }
}
