package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.bytes;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.instant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.pageOf;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireColumn;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireInstant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.trade.SecondhandOffer;
import com.feige.v2.commerce.port.SecondhandOfferRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code secondhand_offer} 的 jOOQ 仓储（V131）。
 *
 * <p>有效报价唯一性由生成列 {@code uk_offer_active} 兜底；接受/拒绝/消费的 CAS 同时带
 * {@code version} 与期望状态，防止"读到时 PENDING、写入时已被另一人处理"的窗口。
 */
public final class JooqSecondhandOfferRepository implements SecondhandOfferRepository {

    private static final Table<?> OFFER = table(name("secondhand_offer"));

    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> LISTING = field(name("listing_id"), byte[].class);
    private static final Field<byte[]> BUYER = field(name("buyer_id"), byte[].class);
    private static final Field<byte[]> ACTIVE_BUYER = field(name("active_buyer"), byte[].class);
    private static final Field<byte[]> SELLER = field(name("seller_id"), byte[].class);
    private static final Field<Long> AMOUNT = field(name("amount_minor"), Long.class);
    private static final Field<String> CURRENCY = field(name("currency"), String.class);
    private static final Field<String> MESSAGE = field(name("message"), String.class);
    private static final Field<String> STATE = field(name("state"), String.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> UPDATED_AT = field(name("updated_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> EXPIRES_AT = field(name("expires_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> RESPONDED_AT = field(name("responded_at"), LocalDateTime.class);
    private static final Field<byte[]> ORDER = field(name("order_id"), byte[].class);
    private static final Field<Boolean> EXCLUSIVE = field(name("exclusive_reservation"), Boolean.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);
    private static final Field<Long> LISTING_VERSION = field(name("listing_version"), Long.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT, LISTING, BUYER, SELLER, AMOUNT, CURRENCY, MESSAGE, STATE,
            CREATED_AT, UPDATED_AT, EXPIRES_AT, RESPONDED_AT, ORDER, VERSION, EXCLUSIVE, LISTING_VERSION};

    private final DSLContext dsl;

    public JooqSecondhandOfferRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<SecondhandOffer> findById(long tenantId, PublicId offerId) {
        if (offerId == null) {
            return Optional.empty();
        }
        return dsl.select(COLUMNS)
                .from(OFFER)
                .where(ID.eq(bytes(offerId)))
                .and(TENANT.eq(tenantId))
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<SecondhandOffer> findActive(long tenantId, PublicId listingId, PublicId buyerId) {
        return dsl.select(COLUMNS)
                .from(OFFER)
                .where(TENANT.eq(tenantId))
                .and(LISTING.eq(bytes(listingId)))
                .and(ACTIVE_BUYER.eq(bytes(buyerId)))
                .fetchOptional(this::map);
    }

    @Override
    public Optional<SecondhandOffer> activeExclusive(long tenantId, PublicId listingId, Instant now) {
        return dsl.select(COLUMNS).from(OFFER)
                .where(exclusiveActive(tenantId, now).and(LISTING.eq(bytes(listingId))))
                .fetchOptional(this::map);
    }

    @Override
    public int activeExclusiveUnits(long tenantId, PublicId buyerId, Instant now) {
        return dsl.fetchCount(OFFER, exclusiveActive(tenantId, now).and(BUYER.eq(bytes(buyerId))));
    }

    @Override
    public boolean cancelledExclusiveAfter(long tenantId, PublicId buyerId, PublicId listingId, Instant cutoff) {
        return dsl.fetchExists(dsl.selectOne().from(OFFER).where(TENANT.eq(tenantId))
                .and(LISTING.eq(bytes(listingId))).and(BUYER.eq(bytes(buyerId))).and(EXCLUSIVE.isTrue())
                .and(STATE.eq(SecondhandOffer.State.CANCELLED.name())).and(UPDATED_AT.gt(utc(cutoff))));
    }

    private static Condition exclusiveActive(long tenantId, Instant now) {
        return TENANT.eq(tenantId).and(EXCLUSIVE.isTrue()).and(STATE.eq(SecondhandOffer.State.ACCEPTED.name()))
                .and(EXPIRES_AT.gt(utc(now)));
    }

    @Override
    public boolean insert(SecondhandOffer offer) {
        Objects.requireNonNull(offer, "offer");
        try {
            dsl.insertInto(OFFER)
                    .set(ID, bytes(offer.id()))
                    .set(TENANT, offer.tenantId())
                    .set(LISTING, bytes(offer.listingId()))
                    .set(BUYER, bytes(offer.buyerId()))
                    .set(SELLER, bytes(offer.sellerId()))
                    .set(AMOUNT, offer.amount().minor())
                    .set(CURRENCY, offer.amount().currency())
                    .set(MESSAGE, offer.message())
                    .set(STATE, offer.state().name())
                    .set(CREATED_AT, utc(offer.createdAt()))
                    .set(UPDATED_AT, utc(offer.updatedAt()))
                    .set(EXPIRES_AT, utc(offer.expiresAt()))
                    .set(RESPONDED_AT, utc(offer.respondedAt()))
                    .set(ORDER, bytes(offer.orderId()))
                    .set(EXCLUSIVE, offer.exclusiveReservation())
                    .set(VERSION, offer.version())
                    .set(LISTING_VERSION, offer.listingVersion())
                    .execute();
            return true;
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // 撞 uk_offer_active = 同一买家对同一商品已有有效报价；由服务层报 409。
            return false;
        }
    }

    @Override
    public boolean update(SecondhandOffer offer, long expectedVersion, SecondhandOffer.State expectedState) {
        Objects.requireNonNull(offer, "offer");
        Objects.requireNonNull(expectedState, "expectedState");
        return dsl.update(OFFER)
                .set(STATE, offer.state().name())
                .set(UPDATED_AT, utc(offer.updatedAt()))
                .set(EXPIRES_AT, utc(offer.expiresAt()))
                .set(RESPONDED_AT, utc(offer.respondedAt()))
                .set(ORDER, bytes(offer.orderId()))
                .set(EXCLUSIVE, offer.exclusiveReservation())
                .set(VERSION, offer.version())
                .where(ID.eq(bytes(offer.id())))
                .and(TENANT.eq(offer.tenantId()))
                .and(VERSION.eq(expectedVersion))
                .and(STATE.eq(expectedState.name()))
                .execute() == 1;
    }

    @Override
    public CursorPage<SecondhandOffer> pageForBuyer(long tenantId, PublicId buyerId,
                                                    SecondhandOffer.State state, PublicId cursor, int limit) {
        return page(TENANT.eq(tenantId).and(BUYER.eq(bytes(buyerId))), state, cursor, limit);
    }

    @Override
    public CursorPage<SecondhandOffer> pageForSeller(long tenantId, PublicId sellerId,
                                                     SecondhandOffer.State state, PublicId cursor, int limit) {
        return page(TENANT.eq(tenantId).and(SELLER.eq(bytes(sellerId))), state, cursor, limit);
    }

    @Override
    public int expireStale(long tenantId, Instant now) {
        return dsl.update(OFFER)
                .set(STATE, SecondhandOffer.State.EXPIRED.name())
                .set(UPDATED_AT, utc(now))
                .set(VERSION, VERSION.plus(1))
                .where(TENANT.eq(tenantId))
                .and(STATE.in(SecondhandOffer.State.PENDING.name(), SecondhandOffer.State.ACCEPTED.name()))
                .and(EXPIRES_AT.le(utc(now)))
                .execute();
    }

    private CursorPage<SecondhandOffer> page(Condition scope, SecondhandOffer.State state, PublicId cursor,
                                             int limit) {
        Condition condition = scope;
        if (state != null) {
            condition = condition.and(STATE.eq(state.name()));
        }
        if (cursor != null) {
            condition = condition.and(ID.lessThan(bytes(cursor)));
        }
        List<SecondhandOffer> fetched = dsl.select(COLUMNS)
                .from(OFFER)
                .where(condition)
                .orderBy(ID.desc())
                .limit(limit + 1)
                .fetch(this::map);
        return pageOf(fetched, limit, offer -> offer.id().value());
    }

    private SecondhandOffer map(Record row) {
        PublicId offerId = requireColumn(id(row.get(ID)), "id", "SecondhandOffer", null);
        return new SecondhandOffer(offerId,
                requireColumn(row.get(TENANT), "tenant_id", "SecondhandOffer", offerId),
                requireColumn(id(row.get(LISTING)), "listing_id", "SecondhandOffer", offerId),
                requireColumn(id(row.get(BUYER)), "buyer_id", "SecondhandOffer", offerId),
                requireColumn(id(row.get(SELLER)), "seller_id", "SecondhandOffer", offerId),
                Money.ofMinor(requireColumn(row.get(AMOUNT), "amount_minor", "SecondhandOffer", offerId),
                        requireColumn(row.get(CURRENCY), "currency", "SecondhandOffer", offerId)),
                row.get(MESSAGE),
                SecondhandOffer.State.valueOf(requireColumn(row.get(STATE), "state", "SecondhandOffer", offerId)),
                requireInstant(row.get(CREATED_AT), "created_at", "SecondhandOffer", offerId),
                requireInstant(row.get(UPDATED_AT), "updated_at", "SecondhandOffer", offerId),
                requireInstant(row.get(EXPIRES_AT), "expires_at", "SecondhandOffer", offerId),
                instant(row.get(RESPONDED_AT)),
                id(row.get(ORDER)),
                requireColumn(row.get(VERSION), "version", "SecondhandOffer", offerId), Boolean.TRUE.equals(row.get(EXCLUSIVE)),
                row.get(LISTING_VERSION));
    }
}
