package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.bytes;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.instant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import com.feige.v2.commerce.port.SecondhandRestockSubscriptionRepository;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

public final class JooqSecondhandRestockSubscriptionRepository implements SecondhandRestockSubscriptionRepository {
    private static final Table<?> SUBSCRIPTIONS = table(name("secondhand_restock_subscription"));
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> LISTING = field(name("listing_id"), byte[].class);
    private static final Field<byte[]> SUBSCRIBER = field(name("subscriber_id"), byte[].class);
    private static final Field<LocalDateTime> EXPIRES = field(name("expires_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> NEXT_CHECK = field(name("next_check_at"), LocalDateTime.class);
    private final DSLContext dsl;

    public JooqSecondhandRestockSubscriptionRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public Optional<Subscription> find(long tenantId, PublicId listingId, PublicId subscriberId) {
        return dsl.select(ID, TENANT, LISTING, SUBSCRIBER, EXPIRES, NEXT_CHECK).from(SUBSCRIPTIONS)
                .where(TENANT.eq(tenantId).and(LISTING.eq(bytes(listingId))).and(SUBSCRIBER.eq(bytes(subscriberId))))
                .fetchOptional(JooqSecondhandRestockSubscriptionRepository::map);
    }

    @Override
    public void insert(Subscription subscription) {
        dsl.insertInto(SUBSCRIPTIONS).set(ID, bytes(subscription.id())).set(TENANT, subscription.tenantId())
                .set(LISTING, bytes(subscription.listingId())).set(SUBSCRIBER, bytes(subscription.subscriberId()))
                .set(EXPIRES, utc(subscription.expiresAt())).set(NEXT_CHECK, utc(subscription.nextCheckAt())).execute();
    }

    @Override
    public void delete(Subscription subscription) {
        dsl.deleteFrom(SUBSCRIPTIONS).where(scope(subscription)).execute();
    }

    @Override
    public void defer(Subscription subscription, Instant nextCheckAt) {
        dsl.update(SUBSCRIPTIONS).set(NEXT_CHECK, utc(nextCheckAt)).where(scope(subscription))
                .and(NEXT_CHECK.eq(utc(subscription.nextCheckAt()))).execute();
    }

    @Override
    public List<Subscription> due(Instant now, int limit) {
        return dsl.select(ID, TENANT, LISTING, SUBSCRIBER, EXPIRES, NEXT_CHECK).from(SUBSCRIPTIONS)
                .where(NEXT_CHECK.le(utc(now))).orderBy(NEXT_CHECK.asc(), ID.asc()).limit(limit)
                .fetch(JooqSecondhandRestockSubscriptionRepository::map);
    }

    private static Condition scope(Subscription subscription) {
        return TENANT.eq(subscription.tenantId()).and(ID.eq(bytes(subscription.id())));
    }

    private static Subscription map(Record row) {
        return new Subscription(id(row.get(ID)), row.get(TENANT), id(row.get(LISTING)), id(row.get(SUBSCRIBER)),
                instant(row.get(EXPIRES)), instant(row.get(NEXT_CHECK)));
    }
}
