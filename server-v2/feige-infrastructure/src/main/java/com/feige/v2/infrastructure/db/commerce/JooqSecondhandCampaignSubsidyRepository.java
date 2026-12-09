package com.feige.v2.infrastructure.db.commerce;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;
import static org.jooq.impl.DSL.val;

import java.time.Instant;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.Optional;
import java.util.List;
import java.util.ArrayList;

import com.feige.v2.commerce.domain.policy.SecondhandCampaignSubsidyBudget;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSubsidyBudget.BuyerUsage;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSubsidyBudget.EntryType;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSubsidyBudget.LedgerEntry;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSubsidyBudget.Reservation;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSubsidyBudget.ReservationState;
import com.feige.v2.commerce.port.SecondhandCampaignSubsidyRepository;
import com.feige.v2.commerce.port.SecondhandCampaignSubsidyRepository.RestorationJob;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/** MySQL row-locked campaign subsidy projections, reservations and immutable business-event entries. */
public final class JooqSecondhandCampaignSubsidyRepository implements SecondhandCampaignSubsidyRepository {
    private static final Table<?> BUDGET = table(name("secondhand_campaign_subsidy_budget"));
    private static final Table<?> BUYER_USAGE = table(name("secondhand_campaign_subsidy_buyer_usage"));
    private static final Table<?> RESERVATION = table(name("secondhand_campaign_subsidy_reservation"));
    private static final Table<?> ENTRY = table(name("secondhand_campaign_subsidy_entry"));
    private static final Table<?> RESTORATION_JOB = table(name("secondhand_campaign_subsidy_restoration_job"));

    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT = field(name("tenant_id"), Long.class);
    private static final Field<String> CAMPAIGN = field(name("campaign_key"), String.class);
    private static final Field<Long> SETTINGS_REVISION = field(name("settings_revision"), Long.class);
    private static final Field<Long> ALLOCATED = field(name("allocated_minor"), Long.class);
    private static final Field<Long> RESERVED = field(name("reserved_minor"), Long.class);
    private static final Field<Long> REDEEMED = field(name("redeemed_minor"), Long.class);
    private static final Field<Long> DISBURSED = field(name("disbursed_minor"), Long.class);
    private static final Field<Long> PENDING_RESTORATION = field(name("pending_restoration_minor"), Long.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);
    private static final Field<LocalDateTime> UPDATED_AT = field(name("updated_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> RUN_AFTER = field(name("run_after"), LocalDateTime.class);
    private static final Field<String> LEASE_OWNER = field(name("lease_owner"), String.class);
    private static final Field<LocalDateTime> LEASE_UNTIL = field(name("lease_until"), LocalDateTime.class);
    private static final Field<String> LAST_ERROR_CODE = field(name("last_error_code"), String.class);
    private static final Field<Integer> ATTEMPTS = field(name("attempts"), Integer.class);
    private static final Field<byte[]> BUYER = field(name("buyer_id"), byte[].class);
    private static final Field<byte[]> ORDER = field(name("order_id"), byte[].class);
    private static final Field<Long> AMOUNT = field(name("amount_minor"), Long.class);
    private static final Field<Long> REVERSED = field(name("reversed_minor"), Long.class);
    private static final Field<Long> RESERVATION_PENDING_RESTORATION = field(name("pending_restoration_minor"), Long.class);
    private static final Field<String> STATE = field(name("state"), String.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<String> EVENT_TYPE = field(name("entry_type"), String.class);
    private static final Field<String> EVENT_KEY = field(name("business_event_key"), String.class);
    private static final Field<String> FINGERPRINT = field(name("request_fingerprint"), String.class);
    private static final Field<byte[]> RESERVATION_ID = field(name("reservation_id"), byte[].class);
    private static final Field<Long> ALLOCATED_AFTER = field(name("allocated_after_minor"), Long.class);
    private static final Field<Long> RESERVED_AFTER = field(name("reserved_after_minor"), Long.class);
    private static final Field<Long> REDEEMED_AFTER = field(name("redeemed_after_minor"), Long.class);
    private static final Field<Long> DISBURSED_AFTER = field(name("disbursed_after_minor"), Long.class);
    private static final Field<Long> PENDING_RESTORATION_AFTER = field(name("pending_restoration_after_minor"), Long.class);
    private static final Field<Long> BUYER_RESERVED_AFTER = field(name("buyer_reserved_after_minor"), Long.class);
    private static final Field<Long> BUYER_REDEEMED_AFTER = field(name("buyer_redeemed_after_minor"), Long.class);
    private static final Field<Long> BUYER_DISBURSED_AFTER = field(name("buyer_disbursed_after_minor"), Long.class);
    private static final Field<LocalDateTime> OCCURRED_AT = field(name("occurred_at"), LocalDateTime.class);
    private static final Field<String> OCCURRED_AT_TEXT = field(
            "date_format({0}, '%Y-%m-%d %H:%i:%s.%f')", String.class, OCCURRED_AT);
    private static final DateTimeFormatter UTC_DATETIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSSSSS");
    private static final String CURRENCY = Money.CNY;

    private final DSLContext dsl;

    public JooqSecondhandCampaignSubsidyRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl);
    }

    @Override
    public Optional<SecondhandCampaignSubsidyBudget> findBudgetForUpdate(long tenantId, String campaignKey) {
        return dsl.select(TENANT, CAMPAIGN, SETTINGS_REVISION, ALLOCATED, RESERVED, REDEEMED, DISBURSED,
                        PENDING_RESTORATION, VERSION)
                .from(BUDGET).where(TENANT.eq(tenantId)).and(CAMPAIGN.eq(campaignKey))
                .forUpdate().fetchOptional(JooqSecondhandCampaignSubsidyRepository::mapBudget);
    }

    @Override
    public boolean insertBudget(SecondhandCampaignSubsidyBudget initial, Instant at) {
        return dsl.insertInto(BUDGET).set(TENANT, initial.tenantId()).set(CAMPAIGN, initial.campaignKey())
                .set(SETTINGS_REVISION, initial.settingsRevision()).set(ALLOCATED, initial.allocated().minor())
                .set(RESERVED, initial.reserved().minor()).set(REDEEMED, initial.redeemed().minor())
                .set(DISBURSED, initial.disbursed().minor()).set(PENDING_RESTORATION, initial.pendingRestoration().minor())
                .set(VERSION, initial.version()).set(UPDATED_AT, datetime(at)).onDuplicateKeyIgnore().execute() == 1;
    }

    @Override
    public boolean saveBudget(SecondhandCampaignSubsidyBudget next, Long expectedVersion, Instant at) {
        return dsl.update(BUDGET).set(SETTINGS_REVISION, next.settingsRevision())
                .set(ALLOCATED, next.allocated().minor()).set(RESERVED, next.reserved().minor())
                .set(REDEEMED, next.redeemed().minor()).set(DISBURSED, next.disbursed().minor())
                .set(PENDING_RESTORATION, next.pendingRestoration().minor())
                .set(VERSION, next.version()).set(UPDATED_AT, datetime(at))
                .where(TENANT.eq(next.tenantId())).and(CAMPAIGN.eq(next.campaignKey()))
                .and(VERSION.eq(expectedVersion)).execute() == 1;
    }

    @Override
    public BuyerUsage findBuyerUsageForUpdate(long tenantId, String campaignKey, PublicId buyerId, Instant at) {
        byte[] buyerBytes = bytes(buyerId);
        dsl.insertInto(BUYER_USAGE).set(TENANT, tenantId).set(CAMPAIGN, campaignKey).set(BUYER, buyerBytes)
                .set(RESERVED, 0L).set(REDEEMED, 0L).set(DISBURSED, 0L)
                .set(VERSION, 0L).set(UPDATED_AT, datetime(at))
                .onDuplicateKeyIgnore().execute();
        return dsl.select(TENANT, CAMPAIGN, BUYER, RESERVED, REDEEMED, DISBURSED, VERSION).from(BUYER_USAGE)
                .where(TENANT.eq(tenantId)).and(CAMPAIGN.eq(campaignKey)).and(BUYER.eq(buyerBytes))
                .forUpdate().fetchOptional(JooqSecondhandCampaignSubsidyRepository::mapBuyerUsage)
                .orElseThrow(() -> new IllegalStateException("buyer subsidy usage row was not inserted"));
    }

    @Override
    public Optional<BuyerUsage> findBuyerUsage(long tenantId, String campaignKey, PublicId buyerId) {
        return dsl.select(TENANT, CAMPAIGN, BUYER, RESERVED, REDEEMED, DISBURSED, VERSION).from(BUYER_USAGE)
                .where(TENANT.eq(tenantId)).and(CAMPAIGN.eq(campaignKey)).and(BUYER.eq(bytes(buyerId)))
                .fetchOptional(JooqSecondhandCampaignSubsidyRepository::mapBuyerUsage);
    }

    @Override
    public boolean saveBuyerUsage(BuyerUsage next, long expectedVersion, Instant at) {
        return dsl.update(BUYER_USAGE).set(RESERVED, next.reserved().minor()).set(REDEEMED, next.redeemed().minor())
                .set(DISBURSED, next.disbursed().minor())
                .set(VERSION, next.version()).set(UPDATED_AT, datetime(at)).where(TENANT.eq(next.tenantId()))
                .and(CAMPAIGN.eq(next.campaignKey())).and(BUYER.eq(bytes(next.buyerId())))
                .and(VERSION.eq(expectedVersion)).execute() == 1;
    }

    @Override
    public Optional<Reservation> findReservationByOrderForUpdate(long tenantId, PublicId orderId) {
        return dsl.select(ID, TENANT, CAMPAIGN, ORDER, BUYER, SETTINGS_REVISION, AMOUNT, REVERSED,
                        RESERVATION_PENDING_RESTORATION, STATE, VERSION)
                .from(RESERVATION).where(TENANT.eq(tenantId)).and(ORDER.eq(bytes(orderId)))
                .forUpdate().fetchOptional(JooqSecondhandCampaignSubsidyRepository::mapReservation);
    }

    @Override
    public Optional<Reservation> findReservation(long tenantId, PublicId reservationId) {
        return dsl.select(ID, TENANT, CAMPAIGN, ORDER, BUYER, SETTINGS_REVISION, AMOUNT, REVERSED,
                        RESERVATION_PENDING_RESTORATION, STATE, VERSION)
                .from(RESERVATION).where(TENANT.eq(tenantId)).and(ID.eq(bytes(reservationId)))
                .fetchOptional(JooqSecondhandCampaignSubsidyRepository::mapReservation);
    }

    @Override
    public Optional<Reservation> findReservationByOrder(long tenantId, PublicId orderId) {
        return dsl.select(ID, TENANT, CAMPAIGN, ORDER, BUYER, SETTINGS_REVISION, AMOUNT, REVERSED,
                        RESERVATION_PENDING_RESTORATION, STATE, VERSION)
                .from(RESERVATION).where(TENANT.eq(tenantId)).and(ORDER.eq(bytes(orderId)))
                .fetchOptional(JooqSecondhandCampaignSubsidyRepository::mapReservation);
    }

    @Override
    public Optional<Reservation> findReservationForUpdate(long tenantId, PublicId reservationId) {
        return dsl.select(ID, TENANT, CAMPAIGN, ORDER, BUYER, SETTINGS_REVISION, AMOUNT, REVERSED,
                        RESERVATION_PENDING_RESTORATION, STATE, VERSION)
                .from(RESERVATION).where(TENANT.eq(tenantId)).and(ID.eq(bytes(reservationId)))
                .forUpdate().fetchOptional(JooqSecondhandCampaignSubsidyRepository::mapReservation);
    }

    @Override
    public void insertReservation(Reservation reservation, String businessEventKey, String requestFingerprint,
            Instant at) {
        dsl.insertInto(RESERVATION).set(ID, bytes(reservation.id())).set(TENANT, reservation.tenantId())
                .set(CAMPAIGN, reservation.campaignKey()).set(ORDER, bytes(reservation.orderId()))
                .set(BUYER, bytes(reservation.buyerId())).set(SETTINGS_REVISION, reservation.settingsRevision())
                .set(AMOUNT, reservation.amount().minor()).set(REVERSED, reservation.reversedAmount().minor())
                .set(RESERVATION_PENDING_RESTORATION, reservation.pendingRestoration().minor())
                .set(STATE, reservation.state().name()).set(VERSION, reservation.version())
                .set(CREATED_AT, datetime(at)).set(UPDATED_AT, datetime(at)).execute();
    }

    @Override
    public boolean updateReservation(Reservation next, long expectedVersion, String businessEventKey,
            String requestFingerprint, Instant at) {
        return dsl.update(RESERVATION).set(REVERSED, next.reversedAmount().minor())
                .set(RESERVATION_PENDING_RESTORATION, next.pendingRestoration().minor()).set(STATE, next.state().name())
                .set(VERSION, next.version()).set(UPDATED_AT, datetime(at)).where(TENANT.eq(next.tenantId()))
                .and(ID.eq(bytes(next.id()))).and(VERSION.eq(expectedVersion)).execute() == 1;
    }

    @Override
    public Optional<LedgerEntry> findEntryByBusinessEvent(long tenantId, String businessEventKey) {
        return dsl.select(ID, TENANT, CAMPAIGN, RESERVATION_ID, ORDER, BUYER, EVENT_TYPE, AMOUNT, EVENT_KEY,
                FINGERPRINT, SETTINGS_REVISION, ALLOCATED_AFTER, RESERVED_AFTER, REDEEMED_AFTER, DISBURSED_AFTER,
                PENDING_RESTORATION_AFTER, BUYER_RESERVED_AFTER, BUYER_REDEEMED_AFTER, BUYER_DISBURSED_AFTER,
                OCCURRED_AT_TEXT)
                .from(ENTRY).where(TENANT.eq(tenantId)).and(EVENT_KEY.eq(businessEventKey))
                .fetchOptional(JooqSecondhandCampaignSubsidyRepository::mapEntry);
    }

    @Override
    public void appendEntry(LedgerEntry entry) {
        dsl.insertInto(ENTRY).set(ID, bytes(entry.entryId())).set(TENANT, entry.tenantId())
                .set(CAMPAIGN, entry.campaignKey())
                .set(RESERVATION_ID, entry.reservationId() == null ? null : bytes(entry.reservationId()))
                .set(ORDER, entry.orderId() == null ? null : bytes(entry.orderId()))
                .set(BUYER, entry.buyerId() == null ? null : bytes(entry.buyerId()))
                .set(EVENT_TYPE, entry.type().name()).set(AMOUNT, entry.amount() == null ? 0L : entry.amount().minor())
                .set(EVENT_KEY, entry.businessEventKey()).set(FINGERPRINT, entry.requestFingerprint())
                .set(SETTINGS_REVISION, entry.settingsRevision()).set(ALLOCATED_AFTER, entry.allocatedAfter().minor())
                .set(RESERVED_AFTER, entry.reservedAfter().minor()).set(REDEEMED_AFTER, entry.redeemedAfter().minor())
                .set(DISBURSED_AFTER, entry.disbursedAfter().minor())
                .set(PENDING_RESTORATION_AFTER, entry.pendingRestorationAfter().minor())
                .set(BUYER_RESERVED_AFTER, entry.buyerReservedAfter() == null ? null : entry.buyerReservedAfter().minor())
                .set(BUYER_REDEEMED_AFTER, entry.buyerRedeemedAfter() == null ? null : entry.buyerRedeemedAfter().minor())
                .set(BUYER_DISBURSED_AFTER, entry.buyerDisbursedAfter() == null ? null : entry.buyerDisbursedAfter().minor())
                .set(OCCURRED_AT, datetime(entry.occurredAt())).execute();
    }

    @Override
    public void enqueueRestoration(long tenantId, String campaignKey, PublicId reservationId, Money amount,
            String businessEventKey, Instant now) {
        dsl.insertInto(RESTORATION_JOB).set(ID, bytes(PublicId.random())).set(TENANT, tenantId)
                .set(CAMPAIGN, campaignKey).set(RESERVATION_ID, bytes(reservationId))
                .set(AMOUNT, amount.minor()).set(EVENT_KEY, businessEventKey).set(STATE, "PENDING")
                .set(ATTEMPTS, 0).set(RUN_AFTER, datetime(now)).set(CREATED_AT, datetime(now))
                .set(UPDATED_AT, datetime(now)).onDuplicateKeyIgnore().execute();
    }

    @Override
    public List<RestorationJob> claimDueRestorations(String workerId, int limit, Duration lease, Instant now) {
        if (workerId == null || workerId.isBlank() || workerId.length() > 96 || limit < 1 || limit > 100
                || lease == null || lease.isZero() || lease.isNegative()) {
            throw new IllegalArgumentException("invalid restoration claim parameters");
        }
        LocalDateTime nowValue = datetime(now);
        LocalDateTime until = datetime(now.plus(lease));
        var rows = dsl.select(ID, TENANT, CAMPAIGN, RESERVATION_ID, AMOUNT, EVENT_KEY, ATTEMPTS)
                .from(RESTORATION_JOB).where(STATE.eq("PENDING")).and(RUN_AFTER.le(nowValue))
                .and(LEASE_UNTIL.isNull().or(LEASE_UNTIL.le(nowValue))).orderBy(CREATED_AT.asc())
                .limit(limit).forUpdate().skipLocked().fetch();
        List<RestorationJob> claimed = new ArrayList<>(rows.size());
        for (Record row : rows) {
            int updated = dsl.update(RESTORATION_JOB).set(LEASE_OWNER, workerId).set(LEASE_UNTIL, until)
                    .set(UPDATED_AT, nowValue).where(ID.eq(row.get(ID))).and(STATE.eq("PENDING"))
                    .and(LEASE_UNTIL.isNull().or(LEASE_UNTIL.le(nowValue))).execute();
            if (updated == 1) {
                claimed.add(new RestorationJob(id(row.get(ID)), row.get(TENANT), row.get(CAMPAIGN),
                        id(row.get(RESERVATION_ID)), Money.ofCnyMinor(row.get(AMOUNT)), row.get(EVENT_KEY),
                        row.get(ATTEMPTS), workerId));
            }
        }
        return List.copyOf(claimed);
    }

    @Override
    public boolean retryRestoration(PublicId jobId, String workerId, Instant runAfter, String errorCode, Instant now) {
        return dsl.update(RESTORATION_JOB).set(ATTEMPTS, ATTEMPTS.add(1)).set(RUN_AFTER, datetime(runAfter))
                .set(LEASE_OWNER, (String) null).set(LEASE_UNTIL, (LocalDateTime) null)
                .set(LAST_ERROR_CODE, errorCode == null ? "UNKNOWN" : errorCode.substring(0, Math.min(96, errorCode.length())))
                .set(UPDATED_AT, datetime(now)).where(ID.eq(bytes(jobId))).and(STATE.eq("PENDING"))
                .and(LEASE_OWNER.eq(workerId)).and(LEASE_UNTIL.gt(datetime(now))).execute() == 1;
    }

    @Override
    public boolean completeRestoration(PublicId jobId, String workerId, Instant now) {
        return dsl.update(RESTORATION_JOB).set(STATE, "COMPLETED").set(LEASE_OWNER, (String) null)
                .set(LEASE_UNTIL, (LocalDateTime) null).set(field(name("finished_at"), LocalDateTime.class), datetime(now))
                .set(UPDATED_AT, datetime(now)).where(ID.eq(bytes(jobId))).and(STATE.eq("PENDING"))
                .and(LEASE_OWNER.eq(workerId)).and(LEASE_UNTIL.gt(datetime(now))).execute() == 1;
    }

    @Override
    public Optional<OrderSummary> orderSummary(long tenantId, PublicId orderId) {
        // One statement sees a single committed snapshot, including a concurrent refund or restoration.
        return dsl.fetchOptional("""
                SELECT campaign_key,
                       SUM(CASE WHEN entry_type = 'REDEEM' THEN amount_minor ELSE 0 END) AS redeemed,
                       SUM(CASE WHEN entry_type = 'SETTLE' THEN amount_minor ELSE 0 END) AS disbursed,
                       SUM(CASE WHEN entry_type IN ('REFUND_REVERSAL', 'REFUND_PRE_SETTLEMENT', 'REFUND_POST_SETTLEMENT')
                                THEN amount_minor ELSE 0 END) AS reversed,
                       SUM(CASE WHEN entry_type = 'REFUND_POST_SETTLEMENT' THEN amount_minor ELSE 0 END) AS post_refund,
                       SUM(CASE WHEN entry_type = 'RESTORE_PENDING' THEN amount_minor ELSE 0 END) AS restored
                FROM secondhand_campaign_subsidy_entry
                WHERE tenant_id = ? AND order_id = ?
                GROUP BY campaign_key
                """, tenantId, bytes(orderId)).map(row -> {
                    Money reversed = Money.ofCnyMinor(row.get("reversed", Long.class));
                    Money restored = Money.ofCnyMinor(row.get("restored", Long.class));
                    return new OrderSummary(row.get("campaign_key", String.class),
                            Money.ofCnyMinor(row.get("redeemed", Long.class)).subtract(reversed),
                            Money.ofCnyMinor(row.get("disbursed", Long.class)), reversed,
                            Money.ofCnyMinor(row.get("post_refund", Long.class)).subtract(restored), restored);
                });
    }

    @Override
    public Optional<BudgetSummary> summary(long tenantId, String campaignKey) {
        return dsl.select(TENANT, CAMPAIGN, SETTINGS_REVISION, ALLOCATED, RESERVED, REDEEMED, DISBURSED,
                PENDING_RESTORATION, VERSION).from(BUDGET)
                .where(TENANT.eq(tenantId)).and(CAMPAIGN.eq(campaignKey))
                .fetchOptional(row -> new BudgetSummary(row.get(TENANT), row.get(CAMPAIGN),
                        row.get(SETTINGS_REVISION), Money.ofCnyMinor(row.get(ALLOCATED)),
                        Money.ofCnyMinor(row.get(RESERVED)), Money.ofCnyMinor(row.get(REDEEMED)),
                        Money.ofCnyMinor(row.get(DISBURSED)), Money.ofCnyMinor(row.get(PENDING_RESTORATION)),
                        row.get(VERSION)));
    }

    @Override
    public Optional<QuoteBudget> quoteBudget(long tenantId, String campaignKey, PublicId buyerId) {
        return summary(tenantId, campaignKey).map(budget -> {
            BuyerUsage usage = findBuyerUsage(tenantId, campaignKey, buyerId).orElseGet(() ->
                    new BuyerUsage(tenantId, campaignKey, buyerId, Money.ZERO_CNY, Money.ZERO_CNY,
                            Money.ZERO_CNY, 0));
            return new QuoteBudget(budget, usage.reserved(), usage.redeemed(), usage.disbursed(), usage.version());
        });
    }

    private static SecondhandCampaignSubsidyBudget mapBudget(Record row) {
        return new SecondhandCampaignSubsidyBudget(row.get(TENANT), row.get(CAMPAIGN), row.get(SETTINGS_REVISION),
                Money.ofCnyMinor(row.get(ALLOCATED)), Money.ofCnyMinor(row.get(RESERVED)),
                Money.ofCnyMinor(row.get(REDEEMED)), Money.ofCnyMinor(row.get(DISBURSED)),
                Money.ofCnyMinor(row.get(PENDING_RESTORATION)), row.get(VERSION));
    }

    private static BuyerUsage mapBuyerUsage(Record row) {
        return new BuyerUsage(row.get(TENANT), row.get(CAMPAIGN), id(row.get(BUYER)),
                Money.ofCnyMinor(row.get(RESERVED)), Money.ofCnyMinor(row.get(REDEEMED)),
                Money.ofCnyMinor(row.get(DISBURSED)), row.get(VERSION));
    }

    private static Reservation mapReservation(Record row) {
        return new Reservation(id(row.get(ID)), row.get(TENANT), row.get(CAMPAIGN), id(row.get(ORDER)),
                id(row.get(BUYER)), row.get(SETTINGS_REVISION), Money.ofCnyMinor(row.get(AMOUNT)),
                Money.ofCnyMinor(row.get(REVERSED)), Money.ofCnyMinor(row.get(RESERVATION_PENDING_RESTORATION)),
                ReservationState.valueOf(row.get(STATE)), row.get(VERSION));
    }

    private static LedgerEntry mapEntry(Record row) {
        return new LedgerEntry(id(row.get(ID)), row.get(TENANT), row.get(CAMPAIGN),
                row.get(RESERVATION_ID) == null ? null : id(row.get(RESERVATION_ID)),
                row.get(ORDER) == null ? null : id(row.get(ORDER)),
                row.get(BUYER) == null ? null : id(row.get(BUYER)), EntryType.valueOf(row.get(EVENT_TYPE)),
                Money.ofCnyMinor(row.get(AMOUNT)), row.get(EVENT_KEY), row.get(FINGERPRINT),
                row.get(SETTINGS_REVISION), Money.ofCnyMinor(row.get(ALLOCATED_AFTER)),
                Money.ofCnyMinor(row.get(RESERVED_AFTER)), Money.ofCnyMinor(row.get(REDEEMED_AFTER)),
                Money.ofCnyMinor(row.get(DISBURSED_AFTER)), Money.ofCnyMinor(row.get(PENDING_RESTORATION_AFTER)),
                row.get(BUYER_RESERVED_AFTER) == null ? null : Money.ofCnyMinor(row.get(BUYER_RESERVED_AFTER)),
                row.get(BUYER_REDEEMED_AFTER) == null ? null : Money.ofCnyMinor(row.get(BUYER_REDEEMED_AFTER)),
                row.get(BUYER_DISBURSED_AFTER) == null ? null : Money.ofCnyMinor(row.get(BUYER_DISBURSED_AFTER)),
                instant(row.get(OCCURRED_AT_TEXT)));
    }

    private static byte[] bytes(PublicId id) { return UuidBytes.toBytes(id.uuid()); }
    private static PublicId id(byte[] bytes) { return PublicId.of(UuidBytes.fromBytes(bytes)); }

    private static LocalDateTime datetime(Instant instant) {
        String utcText = UTC_DATETIME.format(LocalDateTime.ofInstant(
                instant.truncatedTo(java.time.temporal.ChronoUnit.MICROS), ZoneOffset.UTC));
        return LocalDateTime.parse(utcText, UTC_DATETIME);
    }

    private static Instant instant(String utcText) {
        return LocalDateTime.parse(utcText, UTC_DATETIME).toInstant(ZoneOffset.UTC);
    }
}
