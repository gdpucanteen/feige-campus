package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.pageOf;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireColumn;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireFreshVersion;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireInstant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireNextVersion;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireWidth;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.splitCsv;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.writeCsv;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code secondhand_listing} 的 jOOQ 仓储：商品聚合唯一的落库通道。
 *
 * <p><b>描述正文是密文列</b>：V1 建表时就有 {@code description_ciphertext LONGBLOB}，
 * 但 V2 此前没有该表的适配器，所以"加密"这件事从来没有真正实现过。这里按公告/反馈侧同一口径处理：
 * AES-GCM + AAD 绑定商品 ID（{@link #aad}），密文搬到自己行之外就解不开。
 * 标题与类目是明文——它们是对外展示事实，加密会让搜索与人工审核两条读路径各自再解一遍，
 * 而"只加密真正敏感的那一列"才是这份 schema 的既有约定。
 *
 * <p><b>CAS 谓词是 {@code id + state + version}</b>：商品状态会随订单生命周期被动迁移
 * （LOCKED/SOLD），卖家下架与买家成交必须有一方失败，靠"读出来比一下再写"挡不住。
 *
 * <p><b>软删在端口内固定成立</b>：所有读路径都带 {@code deleted_at IS NULL}；
 * 商品聚合没有"已删除"这个状态，把过滤条件做成参数就等于让某次漏传参数的查询把历史商品放出来。
 */
public final class JooqSecondhandListingRepository implements SecondhandListingRepository {

    private static final Table<?> LISTINGS = table(name("secondhand_listing"));

    private static final int TITLE_WIDTH = 200;
    private static final int CATEGORY_WIDTH = 32;
    private static final int MEDIA_CSV_WIDTH = 512;

    private static final Field<byte[]> ID = field(name("secondhand_listing", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("secondhand_listing", "tenant_id"), Long.class);
    private static final Field<byte[]> SELLER_ID = field(name("secondhand_listing", "seller_id"), byte[].class);
    private static final Field<String> TITLE = field(name("secondhand_listing", "title"), String.class);
    private static final Field<byte[]> DESCRIPTION =
            field(name("secondhand_listing", "description_ciphertext"), byte[].class);
    private static final Field<byte[]> DISCLOSURE =
            field(name("secondhand_listing", "disclosure_ciphertext"), byte[].class);
    private static final Field<String> CONDITION_LEVEL =
            field(name("secondhand_listing", "condition_level"), String.class);
    private static final Field<String> CATEGORY = field(name("secondhand_listing", "category"), String.class);
    private static final Field<byte[]> CAMPUS_ID = field(name("secondhand_listing", "campus_id"), byte[].class);
    private static final Field<byte[]> FIRST_ON_SALE_CAMPUS_ID =
            field(name("secondhand_listing", "first_on_sale_campus_id"), byte[].class);
    /** V76：卖家声明的校内交易/自提地点（选填；历史行 NULL）。 */
    private static final Field<String> TRADE_LOCATION =
            field(name("secondhand_listing", "trade_location"), String.class);
    private static final Field<String> MEDIA_IDS = field(name("secondhand_listing", "media_ids"), String.class);
    private static final Field<String> CONTACT_POLICY =
            field(name("secondhand_listing", "contact_policy"), String.class);
    private static final Field<Boolean> ANONYMOUS =
            field(name("secondhand_listing", "anonymous"), Boolean.class);
    private static final Field<Long> VIEW_COUNT = field(name("secondhand_listing", "view_count"), Long.class);
    private static final Field<Long> PRICE_MINOR = field(name("secondhand_listing", "price_minor"), Long.class);
    /** V153：人工编排位。NULL = 未编排，排序时 COALESCE 到 Integer.MAX_VALUE 排在最后。 */
    private static final Field<Integer> RANK = field(name("secondhand_listing", "rank"), Integer.class);
    /** V116：原价（划线价，分，可空）；非空时必须大于 price_minor（构造器不变式）。 */
    private static final Field<Long> ORIGINAL_PRICE_MINOR =
            field(name("secondhand_listing", "original_price_minor"), Long.class);
    /** V116：交易方式 F2F/EXPRESS/EXPRESS_PAID，历史行 NULL=未指定。 */
    private static final Field<String> TRADE_MODE =
            field(name("secondhand_listing", "trade_mode"), String.class);
    /** V169：商品重量（克），0 = 卖家没填；跑腿费按这一列取档。 */
    private static final Field<Integer> WEIGHT_GRAMS =
            field(name("secondhand_listing", "weight_grams"), Integer.class);
    private static final Field<String> CURRENCY = field(name("secondhand_listing", "currency"), String.class);
    private static final Field<String> STATE = field(name("secondhand_listing", "state"), String.class);
    private static final Field<java.time.LocalDateTime> CREATED_AT =
            field(name("secondhand_listing", "created_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> UPDATED_AT =
            field(name("secondhand_listing", "updated_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> DELETED_AT =
            field(name("secondhand_listing", "deleted_at"), java.time.LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("secondhand_listing", "version"), Long.class);
    private static final Field<java.time.LocalDateTime> LAST_CONFIRMED_ON_SALE_AT =
            field(name("secondhand_listing", "last_confirmed_on_sale_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> SOLD_OFFLINE_AT =
            field(name("secondhand_listing", "sold_offline_at"), java.time.LocalDateTime.class);
    private static final Field<LocalDateTime> SALE_CYCLE_STARTED_AT =
            field(name("secondhand_listing", "sale_cycle_started_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> SALE_FRESHNESS_ANCHOR_AT =
            field(name("secondhand_listing", "sale_freshness_anchor_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> SALE_REMINDER_CYCLE_AT =
            field(name("secondhand_listing", "sale_reminder_cycle_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> SALE_REMINDED_AT =
            field(name("secondhand_listing", "sale_reminded_at"), LocalDateTime.class);
    private static final Field<Integer> SALE_REMINDER_COUNT =
            field(name("secondhand_listing", "sale_reminder_count"), Integer.class);
    private static final Field<LocalDateTime> SALE_EXPIRY_WARNED_AT =
            field(name("secondhand_listing", "sale_expiry_warned_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> SALE_EXPIRY_DEADLINE_AT =
            field(name("secondhand_listing", "sale_expiry_deadline_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> SALE_EXPIRED_AT =
            field(name("secondhand_listing", "sale_expired_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> TAKEDOWN_AT =
            field(name("secondhand_listing", "takedown_at"), LocalDateTime.class);
    private static final Field<Boolean> FIRST_SALE_OBSERVED =
            field(name("secondhand_listing", "first_sale_observed"), Boolean.class);
    private static final Field<LocalDateTime> FIRST_ON_SALE_AT =
            field(name("secondhand_listing", "first_on_sale_at"), LocalDateTime.class);
    private static final Field<Long> FIRST_ON_SALE_PRICE =
            field(name("secondhand_listing", "first_on_sale_price_minor"), Long.class);
    private static final Field<String> FIRST_ON_SALE_CATEGORY =
            field(name("secondhand_listing", "first_on_sale_category"), String.class);
    private static final Field<String> FIRST_ON_SALE_TRADE_MODE =
            field(name("secondhand_listing", "first_on_sale_trade_mode"), String.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, SELLER_ID, TITLE, DESCRIPTION, CONDITION_LEVEL, CATEGORY,
            MEDIA_IDS, CONTACT_POLICY, ANONYMOUS, VIEW_COUNT, PRICE_MINOR, ORIGINAL_PRICE_MINOR, TRADE_MODE,
            CURRENCY, STATE, CREATED_AT, UPDATED_AT, VERSION, TRADE_LOCATION, WEIGHT_GRAMS, LAST_CONFIRMED_ON_SALE_AT,
            CAMPUS_ID,
            SOLD_OFFLINE_AT, SALE_EXPIRED_AT, TAKEDOWN_AT};
    private static final Field<?>[] DETAIL_COLUMNS = java.util.stream.Stream.concat(
            java.util.Arrays.stream(COLUMNS), java.util.stream.Stream.of(DISCLOSURE)).toArray(Field<?>[]::new);

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqSecondhandListingRepository(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    @Override
    public Optional<SecondhandListing> findById(PublicId listingId) {
        Objects.requireNonNull(listingId, "listingId");
        return fetchOne(ID.eq(UuidBytes.toBytes(listingId.uuid())));
    }

    /**
     * 主键、租户与软删谓词在同一条 SQL 中收口；只有命中行才映射和解密正文。
     * 跨校与不存在都返回空，不向调用方泄露资源是否存在。
     */
    @Override
    public Optional<SecondhandListing> findByIdInTenant(PublicId listingId, long tenantId) {
        Objects.requireNonNull(listingId, "listingId");
        return fetchOne(ID.eq(UuidBytes.toBytes(listingId.uuid())).and(TENANT_ID.eq(tenantId)));
    }

    @Override
    public Optional<SecondhandListing> findByIdInTenantForUpdate(PublicId listingId, long tenantId) {
        Objects.requireNonNull(listingId, "listingId");
        return dsl.select(DETAIL_COLUMNS)
                .from(LISTINGS)
                .where(ID.eq(UuidBytes.toBytes(listingId.uuid())))
                .and(TENANT_ID.eq(tenantId))
                .and(DELETED_AT.isNull())
                .forUpdate()
                .fetchOptional(this::map);
    }

    @Override
    public boolean recordSaleConfirmation(long tenantId, PublicId listingId, Instant confirmedAt) {
        return dsl.update(LISTINGS)
                .set(LAST_CONFIRMED_ON_SALE_AT, utc(confirmedAt))
                .where(ID.eq(UuidBytes.toBytes(listingId.uuid())))
                .and(TENANT_ID.eq(tenantId))
                .and(STATE.eq(SecondhandListing.State.ON_SALE.name()))
                .and(ANONYMOUS.isFalse())
                .and(DELETED_AT.isNull())
                .execute() == 1;
    }

    @Override
    public boolean recordOfflineSale(long tenantId, PublicId listingId, long expectedVersion, Instant soldAt) {
        return dsl.update(LISTINGS)
                .set(STATE, SecondhandListing.State.SOLD.name())
                .set(SOLD_OFFLINE_AT, utc(soldAt))
                .set(UPDATED_AT, utc(soldAt))
                .set(VERSION, expectedVersion + 1)
                .where(ID.eq(UuidBytes.toBytes(listingId.uuid())))
                .and(TENANT_ID.eq(tenantId))
                .and(STATE.eq(SecondhandListing.State.ON_SALE.name()))
                .and(VERSION.eq(expectedVersion))
                .and(ANONYMOUS.isFalse())
                .and(DELETED_AT.isNull())
                .execute() == 1;
    }

    @Override
    public List<SaleReminderItem> scanSaleReminders(long tenantId, Instant firstCutoff, SaleReminderCursor after,
                                                  int limit) {
        Condition range = saleReminderScope(tenantId).and(SALE_FRESHNESS_ANCHOR_AT.le(utc(firstCutoff)));
        if (after != null) {
            LocalDateTime anchor = utc(after.anchor());
            range = range.and(SALE_FRESHNESS_ANCHOR_AT.gt(anchor).or(SALE_FRESHNESS_ANCHOR_AT.eq(anchor)
                    .and(ID.gt(UuidBytes.toBytes(after.listingId().uuid())))));
        }
        return dsl.select(ID, SALE_FRESHNESS_ANCHOR_AT, SALE_REMINDER_CYCLE_AT, SALE_REMINDED_AT,
                        SALE_REMINDER_COUNT, CATEGORY, SALE_EXPIRY_WARNED_AT, SALE_EXPIRY_DEADLINE_AT)
                .from(LISTINGS).where(range)
                .orderBy(SALE_FRESHNESS_ANCHOR_AT.asc(), ID.asc()).limit(limit)
                .fetch(row -> {
                    LocalDateTime anchor = row.get(SALE_FRESHNESS_ANCHOR_AT);
                    boolean sameCycle = anchor.equals(row.get(SALE_REMINDER_CYCLE_AT));
                    LocalDateTime lastSent = sameCycle ? row.get(SALE_REMINDED_AT) : null;
                    var cursor = new SaleReminderCursor(anchor.toInstant(ZoneOffset.UTC), id(row.get(ID)));
                    return new SaleReminderItem(cursor, sameCycle ? row.get(SALE_REMINDER_COUNT) : 0,
                            instant(lastSent), row.get(CATEGORY),
                            sameCycle ? instant(row.get(SALE_EXPIRY_WARNED_AT)) : null,
                            sameCycle ? instant(row.get(SALE_EXPIRY_DEADLINE_AT)) : null);
                });
    }

    @Override
    public Optional<SaleReminderCandidate> findSaleReminderForUpdate(long tenantId, PublicId listingId) {
        return dsl.select(SELLER_ID, SALE_FRESHNESS_ANCHOR_AT, SALE_REMINDER_CYCLE_AT, SALE_REMINDED_AT,
                        SALE_REMINDER_COUNT, CATEGORY, SALE_EXPIRY_WARNED_AT, SALE_EXPIRY_DEADLINE_AT)
                .from(LISTINGS).where(ID.eq(UuidBytes.toBytes(listingId.uuid())))
                .and(saleReminderScope(tenantId)).and(hasSellableStock(tenantId)).forUpdate().fetchOptional(row -> {
                    LocalDateTime anchor = row.get(SALE_FRESHNESS_ANCHOR_AT);
                    boolean sameCycle = anchor.equals(row.get(SALE_REMINDER_CYCLE_AT));
                    LocalDateTime lastSent = sameCycle ? row.get(SALE_REMINDED_AT) : null;
                    return new SaleReminderCandidate(id(row.get(SELLER_ID)), anchor.toInstant(ZoneOffset.UTC),
                            sameCycle ? row.get(SALE_REMINDER_COUNT) : 0, instant(lastSent), row.get(CATEGORY),
                            sameCycle ? instant(row.get(SALE_EXPIRY_WARNED_AT)) : null,
                            sameCycle ? instant(row.get(SALE_EXPIRY_DEADLINE_AT)) : null);
                });
    }

    @Override
    public boolean recordSaleReminder(long tenantId, PublicId listingId, Instant anchor, Instant sentAt, int ordinal) {
        return dsl.update(LISTINGS)
                .set(SALE_EXPIRY_WARNED_AT, ordinal == 1 ? org.jooq.impl.DSL.val(null, LocalDateTime.class)
                        : SALE_EXPIRY_WARNED_AT)
                .set(SALE_EXPIRY_DEADLINE_AT, ordinal == 1 ? org.jooq.impl.DSL.val(null, LocalDateTime.class)
                        : SALE_EXPIRY_DEADLINE_AT)
                .set(SALE_REMINDER_CYCLE_AT, utc(anchor))
                .set(SALE_REMINDED_AT, utc(sentAt)).set(SALE_REMINDER_COUNT, ordinal)
                .where(TENANT_ID.eq(tenantId)).and(ID.eq(UuidBytes.toBytes(listingId.uuid())))
                .and(SALE_FRESHNESS_ANCHOR_AT.eq(utc(anchor))).execute() == 1;
    }

    @Override
    public boolean recordSaleExpiryWarning(long tenantId, PublicId listingId, Instant anchor,
                                           Instant warnedAt, Instant deadline) {
        return dsl.update(LISTINGS).set(SALE_EXPIRY_WARNED_AT, utc(warnedAt))
                .set(SALE_EXPIRY_DEADLINE_AT, utc(deadline))
                .where(saleReminderScope(tenantId)).and(ID.eq(UuidBytes.toBytes(listingId.uuid())))
                .and(SALE_FRESHNESS_ANCHOR_AT.eq(utc(anchor))).and(SALE_REMINDER_CYCLE_AT.eq(utc(anchor)))
                .and(SALE_EXPIRY_DEADLINE_AT.isNull()).execute() == 1;
    }

    @Override
    public boolean hideExpiredSale(long tenantId, PublicId listingId, Instant anchor, Instant at) {
        return dsl.update(LISTINGS).set(STATE, SecondhandListing.State.REMOVED.name())
                .set(SALE_EXPIRED_AT, utc(at)).set(UPDATED_AT, utc(at)).set(VERSION, VERSION.add(1L))
                .where(saleReminderScope(tenantId)).and(ID.eq(UuidBytes.toBytes(listingId.uuid())))
                .and(SALE_FRESHNESS_ANCHOR_AT.eq(utc(anchor))).and(SALE_REMINDER_CYCLE_AT.eq(utc(anchor)))
                .and(SALE_EXPIRY_DEADLINE_AT.le(utc(at))).execute() == 1;
    }

    private static Instant instant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }

    private static Condition saleReminderScope(long tenantId) {
        return TENANT_ID.eq(tenantId).and(STATE.eq(SecondhandListing.State.ON_SALE.name()))
                .and(ANONYMOUS.isFalse()).and(DELETED_AT.isNull());
    }

    private static Condition hasSellableStock(long tenantId) {
        var stock = table(name("secondhand_listing_stock"));
        var stockListing = field(name("secondhand_listing_stock", "listing_id"), byte[].class);
        var stockTenant = field(name("secondhand_listing_stock", "tenant_id"), Long.class);
        var available = field(name("secondhand_listing_stock", "available"), Integer.class);
        return org.jooq.impl.DSL.exists(org.jooq.impl.DSL.selectOne().from(stock)
                .where(stockListing.eq(ID)).and(stockTenant.eq(tenantId)).and(available.gt(0)));
    }

    @Override
    public boolean insert(SecondhandListing listing) {
        Objects.requireNonNull(listing, "listing");
        requireFreshVersion(listing.version(), "二手商品", listing.listingId());
        String mediaCsv = mediaCsv(listing);
        requireWidth(listing.title(), TITLE_WIDTH, "title", "二手商品");
        requireWidth(listing.category(), CATEGORY_WIDTH, "category", "二手商品");
        requireWidth(mediaCsv, MEDIA_CSV_WIDTH, "media_ids", "二手商品");
        try {
            boolean publicSale = listing.state() == SecondhandListing.State.ON_SALE && !listing.anonymous();
            dsl.insertInto(LISTINGS)
                    .set(ID, UuidBytes.toBytes(listing.listingId().uuid()))
                    .set(TENANT_ID, listing.tenantId())
                    .set(SELLER_ID, UuidBytes.toBytes(listing.sellerId().uuid()))
                    .set(TITLE, listing.title())
                    .set(DESCRIPTION, cipher.encrypt(listing.description().getBytes(StandardCharsets.UTF_8),
                            aad(listing.listingId())))
                    .set(CONDITION_LEVEL, listing.conditionLevel().name())
                    .set(CATEGORY, listing.category())
                    .set(CAMPUS_ID, CommerceValues.bytes(listing.campusId()))
                    .set(TRADE_LOCATION, listing.tradeLocation())
                    .set(MEDIA_IDS, mediaCsv)
                    .set(CONTACT_POLICY, listing.contactPolicy().name())
                    .set(ANONYMOUS, listing.anonymous())
                    .set(PRICE_MINOR, listing.price().minor())
                    .set(ORIGINAL_PRICE_MINOR, listing.originalPrice() == null ? null : listing.originalPrice().minor())
                    .set(TRADE_MODE, listing.tradeMode() == null ? null : listing.tradeMode().name())
                    .set(WEIGHT_GRAMS, listing.weightGrams())
                    .set(CURRENCY, listing.price().currency())
                    .set(STATE, listing.state().name())
                    .set(FIRST_SALE_OBSERVED, true)
                    .set(FIRST_ON_SALE_AT, publicSale ? utc(listing.createdAt()) : null)
                    .set(FIRST_ON_SALE_PRICE, publicSale ? listing.price().minor() : null)
                    .set(FIRST_ON_SALE_CATEGORY, publicSale ? listing.category() : null)
                    .set(FIRST_ON_SALE_CAMPUS_ID, publicSale ? CommerceValues.bytes(listing.campusId()) : null)
                    .set(FIRST_ON_SALE_TRADE_MODE, publicSale && listing.tradeMode() != null ? listing.tradeMode().name() : null)
                    .set(CREATED_AT, utc(listing.createdAt()))
                    .set(UPDATED_AT, utc(listing.updatedAt()))
                    .set(VERSION, listing.version())
                    .set(DISCLOSURE, ListingDisclosureCodec.encrypt(listing.categoryDisclosure(), cipher,
                            disclosureAad(listing.tenantId(), listing.listingId())))
                    .execute();
        } catch (RuntimeException ex) {
            // 正常 INSERT、错误照抛，只把数据库判定的唯一键冲突当成 false：
            // onConflictDoNothing()/INSERT IGNORE 会把非空违规、列宽溢出这些真 bug 伪装成"已存在"。
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            return false;
        }
        return true;
    }

    /**
     * 条件更新。SET 清单刻意<b>不含</b> {@code price_minor}/{@code currency}/{@code view_count}：
     * 价格是下单时被比对的可信来源、浏览数是读路径的累加事实，商品聚合当前没有改价入口，
     * 把它们写进同一条 CAS 就会出现"下架动作顺手把并发中的改价与计数抹掉"。
     */
    @Override
    public boolean compareAndSet(SecondhandListing next, SecondhandListing.State expectedState, long expectVersion) {
        Objects.requireNonNull(next, "next");
        requireNextVersion(next.version(), expectVersion + 1, "二手商品", next.listingId());
        String mediaCsv = mediaCsv(next);
        requireWidth(next.title(), TITLE_WIDTH, "title", "二手商品");
        requireWidth(next.category(), CATEGORY_WIDTH, "category", "二手商品");
        requireWidth(mediaCsv, MEDIA_CSV_WIDTH, "media_ids", "二手商品");
        boolean restartedSale = next.state() == SecondhandListing.State.ON_SALE
                && (expectedState == SecondhandListing.State.REMOVED || expectedState == SecondhandListing.State.REVIEWING);
        boolean opensPublicSale = restartedSale && !next.anonymous();
        boolean relisted = expectedState == SecondhandListing.State.REMOVED
                && (next.state() == SecondhandListing.State.ON_SALE || next.state() == SecondhandListing.State.REVIEWING);
        Condition firstPublicSale = opensPublicSale
                ? FIRST_SALE_OBSERVED.isTrue().and(FIRST_ON_SALE_AT.isNull()) : org.jooq.impl.DSL.falseCondition();
        int affected = dsl.update(LISTINGS)
                .set(TITLE, next.title())
                .set(DESCRIPTION, cipher.encrypt(next.description().getBytes(StandardCharsets.UTF_8),
                        aad(next.listingId())))
                .set(CONDITION_LEVEL, next.conditionLevel().name())
                .set(CATEGORY, next.category())
                .set(TRADE_LOCATION, next.tradeLocation())
                .set(MEDIA_IDS, mediaCsv)
                .set(DISCLOSURE, relisted ? org.jooq.impl.DSL.val(ListingDisclosureCodec.encrypt(
                        next.categoryDisclosure(), cipher, disclosureAad(next.tenantId(), next.listingId()))) : DISCLOSURE)
                .set(CONTACT_POLICY, next.contactPolicy().name())
                .set(ORIGINAL_PRICE_MINOR, next.originalPrice() == null ? null : next.originalPrice().minor())
                .set(TRADE_MODE, next.tradeMode() == null ? null : next.tradeMode().name())
                .set(WEIGHT_GRAMS, next.weightGrams())
                .set(STATE, next.state().name())
                .set(SALE_EXPIRED_AT, next.state() == SecondhandListing.State.REMOVED ? SALE_EXPIRED_AT
                        : org.jooq.impl.DSL.val(null, LocalDateTime.class))
                .set(TAKEDOWN_AT, utc(next.takedownAt()))
                .set(SALE_CYCLE_STARTED_AT, restartedSale ? org.jooq.impl.DSL.val(utc(next.updatedAt())) : SALE_CYCLE_STARTED_AT)
                .set(FIRST_ON_SALE_PRICE, org.jooq.impl.DSL.when(firstPublicSale, PRICE_MINOR)
                        .otherwise(FIRST_ON_SALE_PRICE))
                .set(FIRST_ON_SALE_CATEGORY, org.jooq.impl.DSL.when(firstPublicSale, next.category())
                        .otherwise(FIRST_ON_SALE_CATEGORY))
                .set(FIRST_ON_SALE_CAMPUS_ID, org.jooq.impl.DSL.when(firstPublicSale, CAMPUS_ID)
                        .otherwise(FIRST_ON_SALE_CAMPUS_ID))
                .set(FIRST_ON_SALE_TRADE_MODE,
                        org.jooq.impl.DSL.when(firstPublicSale, next.tradeMode() == null ? null : next.tradeMode().name())
                                .otherwise(FIRST_ON_SALE_TRADE_MODE))
                .set(FIRST_ON_SALE_AT, org.jooq.impl.DSL.when(firstPublicSale, utc(next.updatedAt()))
                        .otherwise(FIRST_ON_SALE_AT))
                .set(UPDATED_AT, utc(next.updatedAt()))
                .set(VERSION, expectVersion + 1)
                .where(ID.eq(UuidBytes.toBytes(next.listingId().uuid())))
                .and(STATE.eq(expectedState.name()))
                .and(VERSION.eq(expectVersion))
                .and(DELETED_AT.isNull())
                .execute();
        return affected > 0;
    }

    /**
     * 软删（P2-4）：只写 deleted_at/updated_at/version，不动 state。
     *
     * <p>WHERE 谓词与 CAS 同规约（id + tenant + state=REMOVED + version + deleted_at IS NULL）：
     * 并发双删只有一方成功；状态不是 REMOVED 的行（在售/已售/审核中）不会被误删。
     */
    @Override
    public boolean softDelete(PublicId listingId, long tenantId, SecondhandListing.State expectedState,
                              long expectVersion, java.time.Instant at) {
        Objects.requireNonNull(listingId, "listingId");
        Objects.requireNonNull(expectedState, "expectedState");
        int affected = dsl.update(LISTINGS)
                .set(DELETED_AT, utc(Objects.requireNonNull(at, "at")))
                .set(UPDATED_AT, utc(at))
                .set(VERSION, expectVersion + 1)
                .where(ID.eq(UuidBytes.toBytes(listingId.uuid())))
                .and(TENANT_ID.eq(tenantId))
                .and(STATE.eq(expectedState.name()))
                .and(VERSION.eq(expectVersion))
                .and(DELETED_AT.isNull())
                .execute();
        return affected > 0;
    }

    /**
     * "我发布的"：倒序（最新发布的在最前），与校内浏览、卖家橱窗同口径。
     *
     * <p>此前这里与浏览列表都走升序 {@code scan}：UUIDv7 是时间序，升序即"最早发布的排在最前"，
     * 签约口径（openapi {@code listMySecondhandListings}）里"管理当前在售"的主用途要求新发在前，
     * 越翻越旧才合理。倒序的游标谓词必须同步翻成 {@code ID < cursor}（见 {@link #scanDesc}）。
     */
    @Override
    public CursorPage<SecondhandListing> findPageBySeller(long tenantId, PublicId sellerId, String cursor,
                                                          int pageSize) {
        Objects.requireNonNull(sellerId, "sellerId");
        return scanDesc(TENANT_ID.eq(tenantId).and(SELLER_ID.eq(UuidBytes.toBytes(sellerId.uuid()))), cursor,
                pageSize);
    }

    @Override
    public CursorPage<SecondhandListing> findPageBySeller(long tenantId, PublicId sellerId,
                                                          SecondhandListingRepository.SellerState state,
                                                          String cursor, int pageSize) {
        Objects.requireNonNull(sellerId, "sellerId");
        Objects.requireNonNull(state, "state");
        Condition predicate = TENANT_ID.eq(tenantId)
                .and(SELLER_ID.eq(UuidBytes.toBytes(sellerId.uuid())));
        predicate = predicate.and(switch (state) {
            case ON_SALE -> STATE.in(SecondhandListing.State.ON_SALE.name(), SecondhandListing.State.LOCKED.name(),
                    SecondhandListing.State.REVIEWING.name());
            case REMOVED -> STATE.eq(SecondhandListing.State.REMOVED.name());
            case OFFLINE_SOLD -> STATE.eq(SecondhandListing.State.SOLD.name()).and(SOLD_OFFLINE_AT.isNotNull());
        });
        String prefix = state.name() + "|";
        String idCursor = decodeSellerCursor(cursor, prefix);
        CursorPage<SecondhandListing> page = scanDesc(predicate, idCursor, pageSize);
        return new CursorPage<>(page.items(), page.nextCursor() == null ? null : prefix + page.nextCursor(),
                page.hasMore());
    }

    private static String decodeSellerCursor(String cursor, String prefix) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        if (!cursor.startsWith(prefix) || !PublicId.isValid(cursor.substring(prefix.length()))) {
            throw ErrorCode.VALIDATION_FAILED.of("游标与商品状态筛选不匹配");
        }
        return cursor.substring(prefix.length());
    }

    @Override
    public CursorPage<SecondhandListing> findAdminTimelinePage(long tenantId, PublicId sellerId, String cursor,
                                                              int limit) {
        Objects.requireNonNull(sellerId, "sellerId");
        return scanDesc(TENANT_ID.eq(tenantId).and(SELLER_ID.eq(UuidBytes.toBytes(sellerId.uuid()))), cursor, limit);
    }

    @Override
    public PhotoReviewSample sampleSellerPhotos(long tenantId, PublicId sellerId, PublicId listingId,
            String category, List<PublicId> currentMedia, Instant since, Instant until, int limit) {
        byte[] seller = CommerceValues.bytes(sellerId);
        LocalDateTime from = utc(since);
        LocalDateTime through = utc(until);
        // This index reads the newest seller rows in order. Apply the eligibility filters after the limit
        // so a seller with only old or ineligible goods cannot force a long scan for matching rows.
        var sample = dsl.select(ID, TITLE, CATEGORY, CREATED_AT, DELETED_AT, ANONYMOUS, PRICE_MINOR, MEDIA_IDS, STATE)
                .from(LISTINGS.forceIndex("idx_sh_photo_review_school_seller"))
                .where(TENANT_ID.eq(tenantId).and(SELLER_ID.eq(seller)))
                .orderBy(ID.desc())
                .limit(limit + 1)
                .fetch();
        var candidates = sample.stream().limit(limit)
                .filter(row -> SecondhandListing.State.ON_SALE.name().equals(row.get(STATE))
                        || SecondhandListing.State.LOCKED.name().equals(row.get(STATE)))
                .filter(row -> row.get(DELETED_AT) == null && !row.get(ANONYMOUS)
                        && row.get(PRICE_MINOR) > 0 && category.equals(row.get(CATEGORY)))
                .filter(row -> !row.get(CREATED_AT).isBefore(from) && !row.get(CREATED_AT).isAfter(through))
                .filter(row -> row.get(MEDIA_IDS) != null && !row.get(MEDIA_IDS).isBlank())
                .map(row -> {
                    PublicId id = id(row.get(ID));
                    return new PhotoReviewCandidate(id, row.get(TITLE), row.get(CREATED_AT).toInstant(ZoneOffset.UTC),
                            reviewMediaIds(row.get(MEDIA_IDS)));
                })
                .filter(row -> !row.listingId().equals(listingId))
                .toList();
        List<byte[]> media = Stream.concat(currentMedia.stream(), candidates.stream().flatMap(row -> row.mediaIds().stream()))
                .distinct().map(CommerceValues::bytes).toList();
        var digests = verifiedPhotoDigests(tenantId, seller, media);
        return new PhotoReviewSample(candidates, digests, Math.min(limit, sample.size()), sample.size() > limit);
    }

    private static List<PublicId> reviewMediaIds(String csv) {
        List<String> tokens = splitCsv(csv);
        return tokens.stream().allMatch(PublicId::isValid) ? tokens.stream().map(PublicId::parse).toList() : List.of();
    }

    private Map<PublicId, String> verifiedPhotoDigests(long tenantId, byte[] sellerId, List<byte[]> ids) {
        if (ids.isEmpty()) return Map.of();
        Table<?> media = table(name("media_object"));
        Field<byte[]> id = field(name("media_object", "id"), byte[].class);
        Field<String> sha256 = field(name("media_object", "sha256"), String.class);
        return dsl.select(id, sha256).from(media)
                .where(id.in(ids))
                .and(field(name("media_object", "tenant_id"), Long.class).eq(tenantId))
                .and(field(name("media_object", "owner_id"), byte[].class).eq(sellerId))
                .and(field(name("media_object", "moderation_state"), String.class).eq("APPROVED"))
                .and(field(name("media_object", "mime_type"), String.class).like("image/%"))
                .and(field(name("media_object", "quarantine"), Boolean.class).isFalse())
                .and(field(name("media_object", "deleted_at"), LocalDateTime.class).isNull())
                .fetch().stream().filter(row -> row.value2().matches("[0-9a-f]{64}"))
                .collect(Collectors.toMap(row -> id(row.value1()), row -> row.value2()));
    }

    @Override
    public CursorPage<SecondhandListing> findPageByTenantForBrowse(long tenantId,
                                                                   SecondhandListingRepository.ListingFilter filter,
                                                                   String cursor, int pageSize) {
        // null = 不过滤（契约 ListingFilter.isEmpty() 同语义；调用方无筛选参数时直传 null）
        SecondhandListingRepository.ListingFilter effective =
                filter == null ? new SecondhandListingRepository.ListingFilter(null, null, null, null, null, null)
                        : filter;
        Condition predicate = TENANT_ID.eq(tenantId)
                .and(STATE.eq(SecondhandListing.State.ON_SALE.name()))
                .and(ANONYMOUS.isFalse());
        if (effective.campusId() != null) {
            predicate = predicate.and(CAMPUS_ID.eq(CommerceValues.bytes(effective.campusId())));
        }
        if (effective.keyword() != null && !effective.keyword().isBlank()) {
            predicate = predicate.and(SecondhandSearchPredicate.matches(dsl, tenantId, effective.keyword(), TITLE, CATEGORY));
        }
        // category 是明文展示列：同样不区分大小写子串、元字符按字面量（契约口径：与 keyword 取交集）。
        if (effective.category() != null && !effective.category().isBlank()) {
            predicate = predicate.and(CATEGORY.likeIgnoreCase("%" + likeEscape(effective.category().trim()) + "%"));
        }
        if (effective.conditionLevel() != null) {
            predicate = predicate.and(CONDITION_LEVEL.eq(effective.conditionLevel().name()));
        }
        // 价格闭区间走 idx_listing_tenant 前缀后的 price_minor 明文列（V1 即有列）。
        if (effective.minPriceMinor() != null) {
            predicate = predicate.and(PRICE_MINOR.ge(effective.minPriceMinor()));
        }
        if (effective.maxPriceMinor() != null) {
            predicate = predicate.and(PRICE_MINOR.le(effective.maxPriceMinor()));
        }
        // P1：默认 LATEST 走历史 ID 倒序游标；其余三种排序走 (排序键, id) 复合键集游标。
        // 游标编码随排序方式变化，跨排序方式混用游标在解码期即 400。
        if (effective.sort() == SecondhandListingRepository.Sort.LATEST) {
            return scanDesc(predicate, cursor, pageSize);
        }
        return compositeScan(tenantId, predicate, effective.sort(), cursor, pageSize);
    }

    @Override
    public List<HomeCandidate> homeCandidates(long tenantId, PublicId anchor, boolean featured, int limit) {
        Condition scope = homeScope(tenantId);
        if (anchor != null) scope = scope.and(ID.le(CommerceValues.bytes(anchor)));
        if (featured) scope = scope.and(RANK.isNotNull());
        var candidates = dsl.select(ID, SELLER_ID).from(LISTINGS).where(scope);
        return (featured ? candidates.orderBy(RANK.asc(), ID.asc()) : candidates.orderBy(ID.desc()))
                .limit(limit).fetch(row -> new HomeCandidate(id(row.get(ID)), id(row.get(SELLER_ID))));
    }

    @Override
    public List<SecondhandListing> homeListings(long tenantId, List<PublicId> ids) {
        if (ids.isEmpty()) return List.of();
        var rows = dsl.select(COLUMNS).from(LISTINGS)
                .where(homeScope(tenantId).and(ID.in(ids.stream().map(CommerceValues::bytes).toList())))
                .fetch(this::map);
        var byId = rows.stream().collect(java.util.stream.Collectors.toMap(SecondhandListing::listingId, row -> row));
        return ids.stream().map(byId::get).filter(Objects::nonNull).toList();
    }

    @Override
    public CursorPage<SecondhandListing> homeRemainder(long tenantId, PublicId anchor, List<PublicId> excluded,
                                                      PublicId after, int limit) {
        Condition scope = homeScope(tenantId).and(ID.le(CommerceValues.bytes(anchor)));
        if (!excluded.isEmpty()) scope = scope.and(ID.notIn(excluded.stream().map(CommerceValues::bytes).toList()));
        return scanDesc(scope, after == null ? null : after.value(), limit);
    }

    private static Condition homeScope(long tenantId) {
        return saleReminderScope(tenantId).and(TAKEDOWN_AT.isNull()).and(hasSellableStock(tenantId));
    }

    /**
     * 复合键集游标分页（P1）：价格/好评排序。
     *
     * <p>排序列不是唯一键——同价商品多行、同卖家评分多行都存在——因此排序键必须与 id 组成双键：
     * {@code (sortKey, id)}。游标谓词为 {@code (key <op> cKey) OR (key = cKey AND id <op> cId)}，
     * 翻页不重不漏的前提是 id 为 PK（唯一）。
     *
     * <p>RATING_DESC 的评分键不在商品表：卖家好评平均分来自 {@code secondhand_transaction_rating}
     * （rated_side='BUYER'，与卖家档案聚合同一谓词、同一 ROUND 口径），LEFT JOIN 一个租户内的
     * 派生表；无评分的卖家 COALESCE 为 0。该聚合是租户级的小集合（一个学校的卖家数），
     * 浏览查询本身已被租户+ON_SALE 收口，不在全表上做 join。
     */
    private CursorPage<SecondhandListing> compositeScan(long tenantId, Condition predicate,
                                                        SecondhandListingRepository.Sort sort, String cursor,
                                                        int limit) {
        boolean ascending = sort == SecondhandListingRepository.Sort.PRICE_ASC
                || sort == SecondhandListingRepository.Sort.CURATED;
        CompositeCursor decoded = cursor == null || cursor.isBlank() ? null : decodeCompositeCursor(cursor);
        boolean byRating = sort == SecondhandListingRepository.Sort.RATING_DESC;
        boolean byRank = sort == SecondhandListingRepository.Sort.CURATED;
        // 排序键表达式：价格排序即 price_minor 列；好评排序是 LEFT JOIN 派生表后的卖家平均分（无评分 COALESCE 0）；
        // 人工编排（V153）是 rank 列，未编排的 NULL 视为排在所有已编排商品之后（键取 Integer.MAX_VALUE）。
        Field<Long> sortKeyExpr;
        org.jooq.SelectJoinStep<?> query;
        if (byRating) {
            Field<byte[]> rateeId = field(name("sr", "ratee_id"), byte[].class);
            Field<Integer> sellerScore = field(name("sr", "seller_score"), Integer.class);
            Table<?> sellerScores = dsl.select(
                            field(name("secondhand_transaction_rating", "ratee_id"), byte[].class)
                                    .as("ratee_id"),
                            org.jooq.impl.DSL.round(org.jooq.impl.DSL.avg(
                                            field(name("secondhand_transaction_rating", "score"), Integer.class)))
                                    .cast(Integer.class).as("seller_score"))
                    .from(table(name("secondhand_transaction_rating")))
                    .where(field(name("secondhand_transaction_rating", "tenant_id"), Long.class).eq(tenantId))
                    .and(field(name("secondhand_transaction_rating", "rated_side"), String.class).eq("BUYER"))
                    .groupBy(field(name("secondhand_transaction_rating", "ratee_id"), byte[].class))
                    .asTable("sr");
            sortKeyExpr = org.jooq.impl.DSL.coalesce(sellerScore.cast(Long.class), org.jooq.impl.DSL.inline(0L));
            query = dsl.select(appendColumn(sortKeyExpr)).from(LISTINGS)
                    .leftJoin(sellerScores).on(SELLER_ID.eq(rateeId));
        } else if (byRank) {
            // 人工编排：rank 升序，NULL（未编排）统一压到 Integer.MAX_VALUE 之后，同键按 id 升序。
            // 键必须是数值表达式而不是 rank 原列，否则 NULL 在 MySQL 升序里会排到最前，把没编排的商品顶到首页。
            sortKeyExpr = org.jooq.impl.DSL
                    .coalesce(RANK, org.jooq.impl.DSL.inline(Integer.MAX_VALUE)).cast(Long.class);
            query = dsl.select(appendColumn(sortKeyExpr)).from(LISTINGS);
        } else {
            sortKeyExpr = PRICE_MINOR;
            query = dsl.select(appendColumn(sortKeyExpr)).from(LISTINGS);
        }
        Condition condition = predicate.and(DELETED_AT.isNull());
        if (decoded != null) {
            // 双键谓词：(key, id) 字典序——方向随排序升降翻转。
            java.util.List<org.jooq.Condition> pair = ascending
                    ? java.util.List.<org.jooq.Condition>of(
                            sortKeyExpr.gt(decoded.sortKey()),
                            sortKeyExpr.eq(decoded.sortKey()).and(ID.gt(decoded.id())))
                    : java.util.List.<org.jooq.Condition>of(
                            sortKeyExpr.lt(decoded.sortKey()),
                            sortKeyExpr.eq(decoded.sortKey()).and(ID.lt(decoded.id())));
            condition = condition.and(org.jooq.impl.DSL.or(pair));
        }
        var rows = query.where(condition)
                .orderBy(ascending ? sortKeyExpr.asc() : sortKeyExpr.desc(),
                        ascending ? ID.asc() : ID.desc())
                .limit(limit + 1)
                .fetch();
        List<SecondhandListing> fetched = rows.stream().map(this::map).toList();
        boolean hasMore = fetched.size() > limit;
        List<SecondhandListing> items = hasMore ? List.copyOf(fetched.subList(0, limit)) : List.copyOf(fetched);
        String nextCursor = null;
        if (hasMore && !items.isEmpty()) {
            // 游标必须按本页末条"实际排到的键值"编码：RATING 的键是 join 出来的，从投影列 sort_key 取，
            // 不从聚合反推（那样会丢掉 COALESCE(0) 的无评分卖家的真实位次）。
            long lastKey = rows.get(items.size() - 1).get("sort_key", Long.class);
            nextCursor = lastKey + "|" + items.get(items.size() - 1).listingId().value();
        }
        return new CursorPage<>(items, nextCursor, hasMore);
    }

    /** 投影列追加：COLUMNS + 排序键（别名 sort_key，供游标回读末条实际键值）。 */
    private static Field<?>[] appendColumn(Field<Long> sortKeyExpr) {
        Field<?>[] selection = java.util.Arrays.copyOf(COLUMNS, COLUMNS.length + 1);
        selection[COLUMNS.length] = sortKeyExpr.as("sort_key");
        return selection;
    }

    /** 复合游标解码：{@code "<排序键数值>|<UUIDv7>"}；任何形状不对的游标 400，不透进领域。 */
    private static CompositeCursor decodeCompositeCursor(String cursor) {
        int sep = cursor.indexOf('|');
        if (sep <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("游标格式非法（复合键游标）: " + cursor);
        }
        long key;
        try {
            key = Long.parseLong(cursor.substring(0, sep));
        } catch (NumberFormatException malformed) {
            throw ErrorCode.VALIDATION_FAILED.of("游标排序键非法: " + cursor, malformed);
        }
        String idPart = cursor.substring(sep + 1);
        if (!PublicId.isValid(idPart)) {
            throw ErrorCode.VALIDATION_FAILED.of("游标 ID 非法: " + cursor);
        }
        return new CompositeCursor(key, UuidBytes.toBytes(PublicId.parse(idPart).uuid()));
    }

    private record CompositeCursor(long sortKey, byte[] id) {
    }

    /** 用户主页橱窗（V65 批次）：ON_SALE + 非匿名 + 未软删，匿名过滤固定在端口内；契约要求时间倒序。 */
    @Override
    public CursorPage<SecondhandListing> findPageBySellerForShowcase(long tenantId, PublicId sellerId,
                                                                     String cursor, int pageSize) {
        Objects.requireNonNull(sellerId, "sellerId");
        Condition predicate = TENANT_ID.eq(tenantId)
                .and(SELLER_ID.eq(UuidBytes.toBytes(sellerId.uuid())))
                .and(STATE.eq(SecondhandListing.State.ON_SALE.name()))
                .and(ANONYMOUS.isFalse());
        return scanDesc(predicate, cursor, pageSize);
    }

    /**
     * 编辑用条件更新（V65 批次）。SET 清单比 {@link #compareAndSet} 多出
     * {@code price_minor}/{@code currency}——改价（降价）是编辑的核心语义；
     * 仍不含 {@code view_count}（浏览数是读路径累加事实，编辑不得顺手抹掉）。
     */
    @Override
    public boolean updateFields(SecondhandListing next, SecondhandListing.State expectedState, long expectVersion) {
        Objects.requireNonNull(next, "next");
        requireNextVersion(next.version(), expectVersion + 1, "二手商品", next.listingId());
        String mediaCsv = mediaCsv(next);
        requireWidth(next.title(), TITLE_WIDTH, "title", "二手商品");
        requireWidth(next.category(), CATEGORY_WIDTH, "category", "二手商品");
        requireWidth(mediaCsv, MEDIA_CSV_WIDTH, "media_ids", "二手商品");
        int affected = dsl.update(LISTINGS)
                .set(TITLE, next.title())
                .set(DESCRIPTION, cipher.encrypt(next.description().getBytes(StandardCharsets.UTF_8),
                        aad(next.listingId())))
                .set(DISCLOSURE, ListingDisclosureCodec.encrypt(next.categoryDisclosure(), cipher,
                        disclosureAad(next.tenantId(), next.listingId())))
                .set(CONDITION_LEVEL, next.conditionLevel().name())
                .set(PRICE_MINOR, next.price().minor())
                .set(CURRENCY, next.price().currency())
                .set(CATEGORY, next.category())
                .set(TRADE_LOCATION, next.tradeLocation())
                .set(MEDIA_IDS, mediaCsv)
                .set(CAMPUS_ID, CommerceValues.bytes(next.campusId()))
                .set(CONTACT_POLICY, next.contactPolicy().name())
                .set(ANONYMOUS, next.anonymous())
                .set(ORIGINAL_PRICE_MINOR, next.originalPrice() == null ? null : next.originalPrice().minor())
                .set(TRADE_MODE, next.tradeMode() == null ? null : next.tradeMode().name())
                .set(WEIGHT_GRAMS, next.weightGrams())
                .set(STATE, next.state().name())
                .set(UPDATED_AT, utc(next.updatedAt()))
                .set(VERSION, expectVersion + 1)
                .where(ID.eq(UuidBytes.toBytes(next.listingId().uuid())))
                .and(TENANT_ID.eq(next.tenantId()))
                .and(STATE.eq(expectedState.name()))
                .and(VERSION.eq(expectVersion))
                .and(DELETED_AT.isNull())
                .execute();
        return affected > 0;
    }

    /** 浏览数原子 +1：不走 state/version CAS 轴（浏览数是读路径累加事实，与状态并发迁移正交）。 */
    @Override
    public boolean incrementViewCount(PublicId listingId) {
        Objects.requireNonNull(listingId, "listingId");
        int affected = dsl.update(LISTINGS)
                .set(VIEW_COUNT, VIEW_COUNT.plus(1L))
                .where(ID.eq(UuidBytes.toBytes(listingId.uuid())))
                .and(DELETED_AT.isNull())
                .execute();
        return affected > 0;
    }

    /** 想要计数批量（V65）：一条 GROUP BY，空清单不发查询。 */
    @Override
    public java.util.Map<PublicId, Long> wantCountsIn(long tenantId, java.util.Collection<PublicId> listingIds) {
        if (listingIds == null || listingIds.isEmpty()) {
            return java.util.Map.of();
        }
        java.util.List<java.util.UUID> uuids = listingIds.stream().map(PublicId::uuid).toList();
        return dsl.select(field(name("w", "listing_id"), byte[].class), org.jooq.impl.DSL.count())
                .from(table(name("secondhand_listing_want")).as("w"))
                .where(field(name("w", "tenant_id"), Long.class).eq(tenantId))
                .and(field(name("w", "listing_id"), byte[].class).in(
                        uuids.stream().map(UuidBytes::toBytes).toList()))
                .groupBy(field(name("w", "listing_id"), byte[].class))
                .fetchMap(row -> id(row.get(0, byte[].class)), row -> row.get(1, Long.class));
    }

    /** 订单卡封面批量取（订单视图快照）：media_ids CSV 的首个即封面，无图/软删缺席。 */
    @Override
    public java.util.Map<PublicId, PublicId> coverMediaIdsIn(long tenantId, java.util.Collection<PublicId> listingIds) {
        if (listingIds == null || listingIds.isEmpty()) {
            return java.util.Map.of();
        }
        java.util.List<java.util.UUID> uuids = listingIds.stream().map(PublicId::uuid).toList();
        java.util.Map<PublicId, PublicId> covers = new java.util.HashMap<>();
        dsl.select(ID, MEDIA_IDS)
                .from(LISTINGS)
                .where(TENANT_ID.eq(tenantId))
                .and(ID.in(uuids.stream().map(UuidBytes::toBytes).toList()))
                .and(DELETED_AT.isNull())
                .and(TAKEDOWN_AT.isNull())
                .fetch()
                .forEach(row -> {
                    java.util.List<String> tokens = splitCsv(row.get(MEDIA_IDS, String.class));
                    if (!tokens.isEmpty()) {
                        covers.put(id(row.get(ID, byte[].class)), PublicId.parse(tokens.get(0)));
                    }
                });
        return java.util.Map.copyOf(covers);
    }

    /** 卖家在线清单（V46）：ON_SALE/LOCKED，created_at 升序（旧→新），限额内。 */
    @Override
    public List<SecondhandListing> findOnlineBySellerOrdered(long tenantId, PublicId sellerId, int limit) {
        Objects.requireNonNull(sellerId, "sellerId");
        return dsl.select(COLUMNS)
                .from(LISTINGS)
                .where(TENANT_ID.eq(tenantId))
                .and(SELLER_ID.eq(UuidBytes.toBytes(sellerId.uuid())))
                .and(STATE.in(SecondhandListing.State.ON_SALE.name(), SecondhandListing.State.LOCKED.name()))
                .and(DELETED_AT.isNull())
                .orderBy(CREATED_AT.asc(), ID.asc())
                .limit(limit)
                .fetch(this::map);
    }

    /**
     * 卖家在线清单的锁定读（多副本配额守卫用）：同谓词同序，额外 {@code FOR UPDATE}。
     *
     * <p>必须在工作单元事务内调用，否则 {@code FOR UPDATE} 只是自动提交下的一条普通查询。
     * 后到事务会等先到事务提交后再读出最新在线行集——配额守卫据此按真实在线数重算超额量，
     * 两个副本不会各删一遍把卖家删到保留额度以下。
     */
    @Override
    public List<SecondhandListing> lockOnlineBySellerOrdered(long tenantId, PublicId sellerId, int limit) {
        Objects.requireNonNull(sellerId, "sellerId");
        return dsl.select(COLUMNS)
                .from(LISTINGS)
                .where(TENANT_ID.eq(tenantId))
                .and(SELLER_ID.eq(UuidBytes.toBytes(sellerId.uuid())))
                .and(STATE.in(SecondhandListing.State.ON_SALE.name(), SecondhandListing.State.LOCKED.name()))
                .and(DELETED_AT.isNull())
                .orderBy(CREATED_AT.asc(), ID.asc())
                .limit(limit)
                .forUpdate()
                .fetch(this::map);
    }

    /** 卖家在线计数分组（V46）：GROUP BY seller，仅两在架态、未软删。 */
    @Override
    public List<SecondhandListingRepository.SellerOnlineCount> countOnlineGroupBySeller(long tenantId) {
        return dsl.select(SELLER_ID, org.jooq.impl.DSL.count())
                .from(LISTINGS)
                .where(TENANT_ID.eq(tenantId))
                .and(STATE.in(SecondhandListing.State.ON_SALE.name(), SecondhandListing.State.LOCKED.name()))
                .and(DELETED_AT.isNull())
                .groupBy(SELLER_ID)
                .fetch(row -> {
                    byte[] seller = row.get(SELLER_ID, byte[].class);
                    Long count = row.get(1, Long.class);
                    if (seller == null || count == null) {
                        throw ErrorCode.INTERNAL_ERROR.of("租户 " + tenantId + " 的在线计数分组出现空行");
                    }
                    return new SecondhandListingRepository.SellerOnlineCount(
                            PublicId.of(UuidBytes.fromBytes(seller)), count);
                });
    }

    /** 有在线商品的租户枚举（V46 扫描入口）。 */
    @Override
    public List<Long> tenantsWithOnline() {
        return dsl.selectDistinct(TENANT_ID)
                .from(LISTINGS)
                .where(STATE.in(SecondhandListing.State.ON_SALE.name(), SecondhandListing.State.LOCKED.name()))
                .and(DELETED_AT.isNull())
                .fetch(row -> row.get(TENANT_ID));
    }

    @Override
    public CursorPage<SecondhandListingRepository.LegacyListingNotice> findLegacyAnonymousNoticePage(
            String cursor, int pageSize) {
        Condition condition = ANONYMOUS.isTrue().and(STATE.eq(SecondhandListing.State.ON_SALE.name()))
                .and(DELETED_AT.isNull());
        if (cursor != null && !cursor.isBlank()) {
            condition = condition.and(ID.gt(UuidBytes.toBytes(PublicId.parse(cursor).uuid())));
        }
        List<SecondhandListingRepository.LegacyListingNotice> fetched = dsl
                .select(TENANT_ID, SELLER_ID, ID).from(LISTINGS).where(condition).orderBy(ID)
                .limit(pageSize + 1)
                .fetch(row -> new SecondhandListingRepository.LegacyListingNotice(
                        requireColumn(row.get(TENANT_ID), "tenant_id", "LegacyListingNotice", null),
                        id(row.get(SELLER_ID)), id(row.get(ID))));
        return pageOf(fetched, pageSize, item -> item.listingId().value());
    }

    /** 档案状态统计（V45）：GROUP BY state 一条聚合，软删过滤固定成立。 */
    @Override
    public SecondhandListingRepository.ListingStats listingStatsFor(long tenantId, PublicId sellerId) {
        Objects.requireNonNull(sellerId, "sellerId");
        var stateField = STATE;
        var rows = dsl.select(stateField, org.jooq.impl.DSL.count())
                .from(LISTINGS)
                .where(TENANT_ID.eq(tenantId))
                .and(SELLER_ID.eq(UuidBytes.toBytes(sellerId.uuid())))
                .and(DELETED_AT.isNull())
                .groupBy(stateField)
                .fetch(row -> Map.entry(row.get(stateField, String.class), row.get(1, Long.class)));
        long total = 0;
        long onSale = 0;
        long reviewing = 0;
        long rejected = 0;
        long sold = 0;
        for (Map.Entry<String, Long> entry : rows) {
            long count = entry.getValue() == null ? 0 : entry.getValue();
            total += count;
            switch (entry.getKey()) {
                case "ON_SALE" -> onSale = count;
                case "REVIEWING" -> reviewing = count;
                case "REJECTED" -> rejected = count;
                case "SOLD" -> sold = count;
                default -> { /* REMOVED/LOCKED/DRAFT 只计入 total */ }
            }
        }
        return new SecondhandListingRepository.ListingStats(total, onSale, reviewing, rejected, sold);
    }

    /** 管理端按状态分页（V43 审核队列）：租户+状态进 WHERE，软删过滤与 scan 同一口径；升序=FIFO 队列。 */
    @Override
    public CursorPage<SecondhandListing> findPageByState(long tenantId, SecondhandListing.State state,
                                                         String cursor, int pageSize) {
        Objects.requireNonNull(state, "state");
        Condition predicate = TENANT_ID.eq(tenantId).and(STATE.eq(state.name()));
        return scan(predicate, cursor, pageSize);
    }

    /** 配额口径的在线计数：ON_SALE/LOCKED 两态、未软删，走 idx_listing_seller(seller_id, state)。 */
    @Override
    public long countOnlineBySeller(long tenantId, PublicId sellerId) {
        Objects.requireNonNull(sellerId, "sellerId");
        Long count = dsl.selectCount()
                .from(LISTINGS)
                .where(TENANT_ID.eq(tenantId))
                .and(SELLER_ID.eq(UuidBytes.toBytes(sellerId.uuid())))
                .and(STATE.in(SecondhandListing.State.ON_SALE.name(), SecondhandListing.State.LOCKED.name()))
                .and(DELETED_AT.isNull())
                .fetchOne(0, long.class);
        return count == null ? 0L : count;
    }

    /** LIKE 元字符转义：反斜杠、%、_ 三个都按字面量匹配（与 JooqAdminReadGateway.likeEscape 同口径）。 */
    private static String likeEscape(String raw) {
        StringBuilder escaped = new StringBuilder(raw.length() + 8);
        for (int index = 0; index < raw.length(); index++) {
            char ch = raw.charAt(index);
            if (ch == '\\' || ch == '%' || ch == '_') {
                escaped.append('\\');
            }
            escaped.append(ch);
        }
        return escaped.toString();
    }

    // ------------------------------------------------------------------ 内部

    /**
     * 升序键集翻页：**只给管理端审核队列用**（{@link #findPageByState}）。
     *
     * <p>审核队列是"工作队列"，口径是 FIFO——最久等待的那条先处理，管理员刷新时看到的头部
     * 不应被新提交的条目顶掉（否则队列越长越插队）。这与 C 端三处"最新优先"的倒序刻意不同：
     * 同一条 SQL 换个 ORDER BY 是两套业务语义，不是一个可以随手统一的排序。
     */
    private CursorPage<SecondhandListing> scan(Condition predicate, String cursor, int limit) {
        Condition condition = cursor == null || cursor.isBlank()
                ? predicate
                : predicate.and(ID.gt(UuidBytes.toBytes(PublicId.parse(cursor).uuid())));
        List<SecondhandListing> fetched = dsl.select(COLUMNS)
                .from(LISTINGS)
                .where(condition.and(DELETED_AT.isNull()))
                .orderBy(ID)
                .limit(limit + 1)
                .fetch(this::map);
        return pageOf(fetched, limit, listing -> listing.listingId().value());
    }

    /**
     * 倒序键集翻页（校内浏览 / 我的发布 / 用户橱窗三处共用）：契约三处都声明"时间倒序"，
     * 游标谓词必须跟着翻成 {@code ID < cursor}——只把 ORDER BY 改成 DESC 而留着 {@code ID > cursor}
     * 会自相矛盾：第一页之后的每一页都返回空集。UUIDv7 的字节序就是时间序，DESC 即"新的在前"。
     */
    private CursorPage<SecondhandListing> scanDesc(Condition predicate, String cursor, int limit) {
        Condition condition = cursor == null || cursor.isBlank()
                ? predicate
                : predicate.and(ID.lt(UuidBytes.toBytes(PublicId.parse(cursor).uuid())));
        List<SecondhandListing> fetched = dsl.select(COLUMNS)
                .from(LISTINGS)
                .where(condition.and(DELETED_AT.isNull()))
                .orderBy(ID.desc())
                .limit(limit + 1)
                .fetch(this::map);
        return pageOf(fetched, limit, listing -> listing.listingId().value());
    }

    private Optional<SecondhandListing> fetchOne(Condition condition) {
        return dsl.select(DETAIL_COLUMNS)
                .from(LISTINGS)
                .where(condition.and(DELETED_AT.isNull()))
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    private SecondhandListing map(Record row) {
        PublicId listingId = requireColumn(id(row.get(ID)), "id", "二手商品", null);
        Long originalPriceMinor = row.get(ORIGINAL_PRICE_MINOR);
        var saleConfirmation = row.get(LAST_CONFIRMED_ON_SALE_AT);
        var soldOffline = row.get(SOLD_OFFLINE_AT);
        return new SecondhandListing(
                listingId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "二手商品", listingId),
                requireColumn(id(row.get(SELLER_ID)), "seller_id", "二手商品", listingId),
                requireColumn(row.get(TITLE), "title", "二手商品", listingId),
                decryptDescription(row.get(DESCRIPTION), listingId),
                enumOf(requireColumn(row.get(CONDITION_LEVEL), "condition_level", "二手商品", listingId),
                        SecondhandListing.ConditionLevel.class, "condition_level", listingId),
                Money.ofMinor(requireColumn(row.get(PRICE_MINOR), "price_minor", "二手商品", listingId),
                        requireColumn(row.get(CURRENCY), "currency", "二手商品", listingId)),
                row.get(CATEGORY),
                mediaIdsOf(row.get(MEDIA_IDS), listingId),
                enumOf(requireColumn(row.get(CONTACT_POLICY), "contact_policy", "二手商品", listingId),
                        SecondhandListing.ContactPolicy.class, "contact_policy", listingId),
                Boolean.TRUE.equals(row.get(ANONYMOUS)),
                enumOf(requireColumn(row.get(STATE), "state", "二手商品", listingId),
                        SecondhandListing.State.class, "state", listingId),
                requireColumn(row.get(VIEW_COUNT), "view_count", "二手商品", listingId),
                requireInstant(row.get(CREATED_AT), "created_at", "二手商品", listingId),
                requireInstant(row.get(UPDATED_AT), "updated_at", "二手商品", listingId),
                requireColumn(row.get(VERSION), "version", "二手商品", listingId),
                row.get(TRADE_LOCATION),
                // 原价/交易方式是 V116 新增选填列：历史行 NULL 如实读成 null，不编造默认值。
                originalPriceMinor == null ? null
                        : Money.ofMinor(originalPriceMinor,
                                requireColumn(row.get(CURRENCY), "currency", "二手商品", listingId)),
                tradeModeOf(row.get(TRADE_MODE), listingId),
                // V169：列是 NOT NULL DEFAULT 0，历史行读回 0 = 没填；不编造"默认 1kg"这种假事实。
                row.get(WEIGHT_GRAMS) == null ? 0 : row.get(WEIGHT_GRAMS),
                saleConfirmation == null ? null : saleConfirmation.toInstant(java.time.ZoneOffset.UTC),
                instant(soldOffline), instant(row.get(SALE_EXPIRED_AT)), instant(row.get(TAKEDOWN_AT)),
                row.field(DISCLOSURE) == null ? SecondhandListing.CategoryDisclosure.empty()
                        : ListingDisclosureCodec.decrypt(row.get(DISCLOSURE), cipher,
                                disclosureAad(row.get(TENANT_ID), listingId)),
                row.field(CAMPUS_ID) == null ? null : id(row.get(CAMPUS_ID)));
    }

    private static String disclosureAad(long tenantId, PublicId listingId) {
        return "secondhand-listing-disclosure:" + tenantId + ":" + listingId.value();
    }

    /** 交易方式枚举读侧：NULL=历史行未指定（合法）；非空但不在枚举内 = 数据漂移，报错而不是静默放行。 */
    private static SecondhandListing.TradeMode tradeModeOf(String raw, PublicId listingId) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return SecondhandListing.TradeMode.valueOf(raw);
        } catch (IllegalArgumentException unknown) {
            throw ErrorCode.INTERNAL_ERROR.of("二手商品 " + listingId + " 的 trade_mode 取值 " + raw
                    + " 不在 TradeMode 之内（需要数据回填或补映射）", unknown);
        }
    }

    /**
     * 正文缺失（历史行为 NULL）按"无描述"处理而不是抛错：这一列在 V1 就是可空的，
     * 而商品标题与价格才是发布必需事实——为一个可选文案让整条列表分页 500 是不成比例的失败。
     */
    private String decryptDescription(byte[] ciphertext, PublicId listingId) {
        if (ciphertext == null || ciphertext.length == 0) {
            return "";
        }
        return cipher.decryptToText(ciphertext, aad(listingId));
    }

    /** 图片 ID CSV：非法元素直接报错而不是跳过——静默丢一张图，卖家看到的与买家看到的就不是同一份商品。 */
    private static List<PublicId> mediaIdsOf(String csv, PublicId listingId) {
        return splitCsv(csv).stream().map(token -> {
            if (!PublicId.isValid(token)) {
                throw ErrorCode.INTERNAL_ERROR.of("二手商品 " + listingId + " 的 media_ids 含非法 ID: " + token);
            }
            return PublicId.parse(token);
        }).toList();
    }

    private static String mediaCsv(SecondhandListing listing) {
        return writeCsv(listing.mediaIds().stream().map(PublicId::value).toList());
    }

    private static <E extends Enum<E>> E enumOf(String raw, Class<E> type, String column, PublicId listingId) {
        try {
            return Enum.valueOf(type, raw);
        } catch (IllegalArgumentException unknown) {
            throw ErrorCode.INTERNAL_ERROR.of("二手商品 " + listingId + " 的 " + column + " 取值 " + raw
                    + " 不在 " + type.getSimpleName() + " 之内（需要数据回填或补映射）", unknown);
        }
    }

    static String aad(PublicId listingId) {
        return "secondhand-listing:" + listingId.value() + ":description";
    }

    /** 编排位步长：留缝便于"只插一条"的局部调整，不必整批重写。 */
    private static final int RANK_STEP = 10;

    /**
     * 人工编排位写入（V153）：按入参顺序落 {@code rank = 10×序号}，整批在一个事务里。
     *
     * <p>只写本租户、{@code ON_SALE}、未软删的行：管理员只能编排当前在售的商品，
     * 已下架/已售出的行即使传入也不会被改（返回行数小于入参个数，由调用方决定是否提示）。
     * 未出现在 {@code orderedIds} 里的商品保持原 rank —— 只编排一部分不会把其余商品清空成"未编排"。
     */
    @Override
    public int writeCuratedRank(long tenantId, java.util.List<PublicId> orderedIds) {
        if (orderedIds == null || orderedIds.isEmpty()) {
            return 0;
        }
        java.util.List<PublicId> ids = List.copyOf(orderedIds);
        Integer written = dsl.transactionResult(cfg -> {
            org.jooq.DSLContext tx = cfg.dsl();
            int rows = 0;
            for (int i = 0; i < ids.size(); i++) {
                PublicId listingId = ids.get(i);
                rows += tx.update(LISTINGS)
                        .set(RANK, i * RANK_STEP)
                        .where(TENANT_ID.eq(tenantId))
                        .and(ID.eq(UuidBytes.toBytes(listingId.uuid())))
                        .and(STATE.eq(SecondhandListing.State.ON_SALE.name()))
                        .and(DELETED_AT.isNull())
                        .execute();
            }
            return rows;
        });
        return written == null ? 0 : written;
    }
}
