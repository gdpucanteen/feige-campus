package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.bytes;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;
import static org.jooq.impl.DSL.val;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.port.SecondhandPriceDropSubscriptionRepository;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

public final class JooqSecondhandPriceDropSubscriptionRepository implements SecondhandPriceDropSubscriptionRepository {
    private static final Table<?> SUBSCRIPTIONS = table(name("secondhand_price_drop_subscription"));
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> LISTING = field(name("listing_id"), byte[].class);
    private static final Field<byte[]> SUBSCRIBER = field(name("subscriber_id"), byte[].class);
    private static final Field<Long> PRICE = field(name("subscribed_price_minor"), Long.class);
    private static final Field<LocalDateTime> EXPIRES = field(name("expires_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> NEXT_CHECK = field(name("next_check_at"), LocalDateTime.class);
    private static final Field<String> EXPIRES_UTC_TEXT = field(
            "date_format({0}, '%Y-%m-%d %H:%i:%s.%f')", String.class, EXPIRES);
    private static final Field<String> NEXT_CHECK_UTC_TEXT = field(
            "date_format({0}, '%Y-%m-%d %H:%i:%s.%f')", String.class, NEXT_CHECK);
    private static final DateTimeFormatter UTC_DATETIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSSSSS");

    private final DSLContext dsl;

    public JooqSecondhandPriceDropSubscriptionRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl);
    }

    @Override
    public Optional<Subscription> find(long tenantId, PublicId listingId, PublicId subscriberId) {
        return dsl.select(ID, TENANT, LISTING, SUBSCRIBER, PRICE, EXPIRES_UTC_TEXT, NEXT_CHECK_UTC_TEXT)
                .from(SUBSCRIPTIONS)
                .where(TENANT.eq(tenantId).and(LISTING.eq(bytes(listingId))).and(SUBSCRIBER.eq(bytes(subscriberId))))
                .fetchOptional(JooqSecondhandPriceDropSubscriptionRepository::map);
    }

    @Override
    public void insert(Subscription subscription) {
        dsl.insertInto(SUBSCRIPTIONS).set(ID, bytes(subscription.id())).set(TENANT, subscription.tenantId())
                .set(LISTING, bytes(subscription.listingId())).set(SUBSCRIBER, bytes(subscription.subscriberId()))
                .set(PRICE, subscription.subscribedPriceMinor()).set(EXPIRES, datetime(subscription.expiresAt()))
                .set(NEXT_CHECK, datetime(subscription.nextCheckAt())).execute();
    }

    @Override
    public void delete(Subscription subscription) {
        dsl.deleteFrom(SUBSCRIPTIONS).where(scope(subscription)).execute();
    }

    @Override
    public void defer(Subscription subscription, Instant nextCheckAt) {
        dsl.update(SUBSCRIPTIONS).set(NEXT_CHECK, datetime(nextCheckAt)).where(scope(subscription))
                .and(NEXT_CHECK.eq(datetime(subscription.nextCheckAt()))).execute();
    }

    @Override
    public List<Subscription> due(Instant now, int limit) {
        return dsl.select(ID, TENANT, LISTING, SUBSCRIBER, PRICE, EXPIRES_UTC_TEXT, NEXT_CHECK_UTC_TEXT)
                .from(SUBSCRIPTIONS).where(NEXT_CHECK.le(datetime(now)))
                .orderBy(NEXT_CHECK, ID).limit(limit).fetch(JooqSecondhandPriceDropSubscriptionRepository::map);
    }

    private static Field<LocalDateTime> datetime(Instant instant) {
        String utcText = UTC_DATETIME.format(LocalDateTime.ofInstant(
                instant.truncatedTo(java.time.temporal.ChronoUnit.MICROS), ZoneOffset.UTC));
        return field("cast({0} as datetime(6))", LocalDateTime.class, val(utcText));
    }

    private static Instant instant(String utcText) {
        return utcText == null ? null : LocalDateTime.parse(utcText, UTC_DATETIME).toInstant(ZoneOffset.UTC);
    }

    private static Condition scope(Subscription subscription) {
        return TENANT.eq(subscription.tenantId()).and(ID.eq(bytes(subscription.id())));
    }

    private static Subscription map(Record row) {
        return new Subscription(id(row.get(ID)), row.get(TENANT), id(row.get(LISTING)), id(row.get(SUBSCRIBER)),
                row.get(PRICE), instant(row.get(EXPIRES_UTC_TEXT)), instant(row.get(NEXT_CHECK_UTC_TEXT)));
    }
}
