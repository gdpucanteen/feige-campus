package com.feige.v2.infrastructure.db.commerce;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import com.feige.v2.commerce.port.SecondhandCampaignReminderRepository;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/** MySQL persistence for campaign subscriptions and durable start dispatch. */
public final class JooqSecondhandCampaignReminderRepository implements SecondhandCampaignReminderRepository {
    private static final Table<?> SUBSCRIPTIONS = table(name("secondhand_campaign_subscription"));
    private static final Table<?> OUTBOX = table(name("secondhand_campaign_start_outbox"));
    private static final Table<?> DELIVERIES = table(name("secondhand_campaign_start_delivery"));

    private static final Field<Long> TENANT = field(name("tenant_id"), Long.class);
    private static final Field<String> CAMPAIGN_KEY = field(name("campaign_key"), String.class);
    private static final Field<byte[]> RECIPIENT = field(name("recipient_id"), byte[].class);
    private static final Field<LocalDateTime> SUBSCRIBED_AT = field(name("subscribed_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> CANCELLED_AT = field(name("cancelled_at"), LocalDateTime.class);
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<byte[]> OCCURRENCE_ID = field(name("occurrence_id"), byte[].class);
    private static final Field<String> TITLE = field(name("campaign_title"), String.class);
    private static final Field<LocalDateTime> STARTS_AT = field(name("starts_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> ENDS_AT = field(name("ends_at"), LocalDateTime.class);
    private static final Field<Long> REVISION = field(name("revision"), Long.class);
    private static final Field<String> STATE = field(name("state"), String.class);
    private static final Field<LocalDateTime> AVAILABLE_AT = field(name("available_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> LEASE_UNTIL = field(name("lease_until"), LocalDateTime.class);
    private static final Field<Integer> ATTEMPTS = field(name("attempts"), Integer.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);

    private final DSLContext dsl;
    private final UnitOfWork unitOfWork;

    public JooqSecondhandCampaignReminderRepository(DSLContext dsl) {
        this(dsl, new JooqUnitOfWork(dsl));
    }

    public JooqSecondhandCampaignReminderRepository(DSLContext dsl, UnitOfWork unitOfWork) {
        this.dsl = java.util.Objects.requireNonNull(dsl);
        this.unitOfWork = java.util.Objects.requireNonNull(unitOfWork);
    }

    @Override
    public Optional<Subscription> findSubscription(long tenantId, String campaignKey, PublicId recipientId) {
        return dsl.select(TENANT, CAMPAIGN_KEY, RECIPIENT, SUBSCRIBED_AT, CANCELLED_AT).from(SUBSCRIPTIONS)
                .where(TENANT.eq(tenantId)).and(CAMPAIGN_KEY.eq(campaignKey))
                .and(RECIPIENT.eq(UuidBytes.toBytes(recipientId.uuid())))
                .fetchOptional(JooqSecondhandCampaignReminderRepository::mapSubscription);
    }

    @Override
    public Optional<Subscription> findSubscriptionForShare(long tenantId, String campaignKey, PublicId recipientId) {
        return dsl.select(TENANT, CAMPAIGN_KEY, RECIPIENT, SUBSCRIBED_AT, CANCELLED_AT).from(SUBSCRIPTIONS)
                .where(TENANT.eq(tenantId)).and(CAMPAIGN_KEY.eq(campaignKey))
                .and(RECIPIENT.eq(UuidBytes.toBytes(recipientId.uuid())))
                .forShare().fetchOptional(JooqSecondhandCampaignReminderRepository::mapSubscription);
    }

    @Override
    public void subscribe(long tenantId, String campaignKey, PublicId recipientId, Instant at) {
        var key = UuidBytes.toBytes(recipientId.uuid());
        dsl.insertInto(SUBSCRIPTIONS).set(TENANT, tenantId).set(CAMPAIGN_KEY, campaignKey)
                .set(RECIPIENT, key).set(SUBSCRIBED_AT, utc(at)).set(CANCELLED_AT, (LocalDateTime) null)
                .onDuplicateKeyUpdate().set(SUBSCRIBED_AT, utc(at)).set(CANCELLED_AT, (LocalDateTime) null).execute();
    }

    @Override
    public void cancel(long tenantId, String campaignKey, PublicId recipientId, Instant at) {
        dsl.update(SUBSCRIPTIONS).set(CANCELLED_AT, utc(at)).where(TENANT.eq(tenantId))
                .and(CAMPAIGN_KEY.eq(campaignKey)).and(RECIPIENT.eq(UuidBytes.toBytes(recipientId.uuid())))
                .and(CANCELLED_AT.isNull()).execute();
    }

    @Override
    public List<Occurrence> claimOccurrences(Instant now, Instant leaseUntil, int limit) {
        return dsl.transactionResult(configuration -> {
            DSLContext tx = org.jooq.impl.DSL.using(configuration);
            var rows = tx.select(ID, TENANT, CAMPAIGN_KEY, TITLE, STARTS_AT, ENDS_AT, REVISION)
                    .from(OUTBOX).where(STATE.eq("PENDING")).and(AVAILABLE_AT.le(utc(now)))
                    .and(LEASE_UNTIL.isNull().or(LEASE_UNTIL.le(utc(now))))
                    .orderBy(AVAILABLE_AT, ID).limit(limit).forUpdate().skipLocked()
                    .fetch(JooqSecondhandCampaignReminderRepository::mapOccurrence);
            for (var occurrence : rows) {
                tx.update(OUTBOX).set(LEASE_UNTIL, utc(leaseUntil)).where(ID.eq(bytes(occurrence.id()))).execute();
            }
            return rows;
        });
    }

    @Override
    public void expandOccurrence(Occurrence occurrence, Instant at) {
        unitOfWork.inTransaction(() -> {
            DSLContext tx = dsl;
            var subscriptionRecipient = field(name("secondhand_campaign_subscription", "recipient_id"), byte[].class);
            var subscriptionTenant = field(name("secondhand_campaign_subscription", "tenant_id"), Long.class);
            var subscriptionKey = field(name("secondhand_campaign_subscription", "campaign_key"), String.class);
            var subscriptionCancelled = field(name("secondhand_campaign_subscription", "cancelled_at"), LocalDateTime.class);
            var recipients = tx.select(subscriptionRecipient).from(SUBSCRIPTIONS)
                    .where(subscriptionTenant.eq(occurrence.tenantId()))
                    .and(subscriptionKey.eq(occurrence.campaignKey())).and(subscriptionCancelled.isNull())
                    .forShare().fetch(subscriptionRecipient);
            for (byte[] recipient : recipients) {
                tx.insertInto(DELIVERIES).set(ID, UuidBytes.toBytes(PublicId.random().uuid()))
                        .set(OCCURRENCE_ID, bytes(occurrence.id())).set(TENANT, occurrence.tenantId())
                        .set(CAMPAIGN_KEY, occurrence.campaignKey()).set(RECIPIENT, recipient)
                        .set(STATE, "PENDING").set(ATTEMPTS, 0).set(AVAILABLE_AT, utc(at))
                        .set(LEASE_UNTIL, (LocalDateTime) null).set(CREATED_AT, utc(at))
                        .onDuplicateKeyIgnore().execute();
            }
            tx.update(OUTBOX).set(STATE, "EXPANDED").set(LEASE_UNTIL, (LocalDateTime) null)
                    .where(ID.eq(bytes(occurrence.id()))).and(STATE.eq("PENDING")).execute();
            return null;
        });
    }

    @Override
    public void skipOccurrence(Occurrence occurrence) {
        dsl.update(OUTBOX).set(STATE, "SKIPPED").set(LEASE_UNTIL, (LocalDateTime) null)
                .where(ID.eq(bytes(occurrence.id()))).and(STATE.eq("PENDING")).execute();
    }

    @Override
    public Optional<Occurrence> findOccurrence(PublicId id) {
        return dsl.select(ID, TENANT, CAMPAIGN_KEY, TITLE, STARTS_AT, ENDS_AT, REVISION)
                .from(OUTBOX).where(ID.eq(bytes(id)))
                .fetchOptional(JooqSecondhandCampaignReminderRepository::mapOccurrence);
    }

    @Override
    public List<Delivery> claimDeliveries(Instant now, Instant leaseUntil, int limit) {
        return dsl.transactionResult(configuration -> {
            DSLContext tx = org.jooq.impl.DSL.using(configuration);
            var rows = tx.select(ID, OCCURRENCE_ID, TENANT, CAMPAIGN_KEY, RECIPIENT, ATTEMPTS)
                    .from(DELIVERIES).where(STATE.eq("PENDING")).and(AVAILABLE_AT.le(utc(now)))
                    .and(LEASE_UNTIL.isNull().or(LEASE_UNTIL.le(utc(now))))
                    .orderBy(AVAILABLE_AT, ID).limit(limit).forUpdate().skipLocked()
                    .fetch(JooqSecondhandCampaignReminderRepository::mapDelivery);
            for (var delivery : rows) {
                tx.update(DELIVERIES).set(LEASE_UNTIL, utc(leaseUntil)).where(ID.eq(bytes(delivery.id()))).execute();
            }
            return rows;
        });
    }

    @Override
    public void sent(Delivery delivery) { finish(delivery, "SENT"); }

    @Override
    public void skipped(Delivery delivery) { finish(delivery, "SKIPPED"); }

    private void finish(Delivery delivery, String state) {
        dsl.update(DELIVERIES).set(STATE, state).set(LEASE_UNTIL, (LocalDateTime) null)
                .where(ID.eq(bytes(delivery.id()))).and(STATE.eq("PENDING")).execute();
    }

    @Override
    public void retry(Delivery delivery, Instant availableAt) {
        dsl.update(DELIVERIES).set(ATTEMPTS, ATTEMPTS.add(1)).set(AVAILABLE_AT, utc(availableAt))
                .set(LEASE_UNTIL, (LocalDateTime) null).where(ID.eq(bytes(delivery.id())))
                .and(STATE.eq("PENDING")).execute();
    }

    private static Subscription mapSubscription(Record row) {
        return new Subscription(row.get(TENANT), row.get(CAMPAIGN_KEY),
                PublicId.of(UuidBytes.fromBytes(row.get(RECIPIENT))), instant(row.get(SUBSCRIBED_AT)),
                row.get(CANCELLED_AT) == null ? null : instant(row.get(CANCELLED_AT)));
    }

    private static Occurrence mapOccurrence(Record row) {
        return new Occurrence(PublicId.of(UuidBytes.fromBytes(row.get(ID))), row.get(TENANT),
                row.get(CAMPAIGN_KEY), row.get(TITLE), instant(row.get(STARTS_AT)), instant(row.get(ENDS_AT)),
                row.get(REVISION));
    }

    private static Delivery mapDelivery(Record row) {
        return new Delivery(PublicId.of(UuidBytes.fromBytes(row.get(ID))),
                PublicId.of(UuidBytes.fromBytes(row.get(OCCURRENCE_ID))), row.get(TENANT),
                row.get(CAMPAIGN_KEY), PublicId.of(UuidBytes.fromBytes(row.get(RECIPIENT))), row.get(ATTEMPTS));
    }

    private static byte[] bytes(PublicId id) { return UuidBytes.toBytes(id.uuid()); }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Instant instant(LocalDateTime value) {
        return value.toInstant(ZoneOffset.UTC);
    }
}
