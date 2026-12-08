package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireColumn;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireInstant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.sum;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot;
import com.feige.v2.commerce.domain.policy.SecondhandChannelFeeEstimate;
import com.feige.v2.commerce.domain.policy.SecondhandPaymentRoute;
import com.feige.v2.commerce.port.SecondhandFeeSnapshotRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.JSON;
import org.jooq.Record;
import org.jooq.Table;
import tools.jackson.databind.json.JsonMapper;

/** jOOQ adapter for immutable secondhand fee snapshots. */
public final class JooqSecondhandFeeSnapshotRepository implements SecondhandFeeSnapshotRepository {
    private static final Table<?> TABLE = table(name("secondhand_fee_snapshot"));
    private static final Field<Long> TENANT = field(name("secondhand_fee_snapshot", "tenant_id"), Long.class);
    private static final Field<byte[]> ORDER = field(name("secondhand_fee_snapshot", "order_id"), byte[].class);
    private static final Field<Long> ITEM = field(name("secondhand_fee_snapshot", "item_minor"), Long.class);
    private static final Field<Long> BUYER_FEE = field(name("secondhand_fee_snapshot", "buyer_fee_minor"), Long.class);
    private static final Field<Long> SELLER_FEE = field(name("secondhand_fee_snapshot", "seller_fee_minor"), Long.class);
    private static final Field<Long> BUYER_TOTAL = field(name("secondhand_fee_snapshot", "buyer_total_minor"), Long.class);
    private static final Field<Long> SELLER_NET = field(name("secondhand_fee_snapshot", "seller_net_minor"), Long.class);
    private static final Field<Long> PLATFORM = field(name("secondhand_fee_snapshot", "platform_revenue_minor"), Long.class);
    private static final Field<Long> ERRAND = field(name("secondhand_fee_snapshot", "errand_fee_minor"), Long.class);
    private static final Field<Long> SUBSIDY_DISCOUNT =
            field(name("secondhand_fee_snapshot", "subsidy_discount_minor"), Long.class);
    private static final Field<String> SUBSIDY_CAMPAIGN =
            field(name("secondhand_fee_snapshot", "subsidy_campaign_key"), String.class);
    private static final Field<Long> SUBSIDY_SETTINGS_REVISION =
            field(name("secondhand_fee_snapshot", "subsidy_settings_revision"), Long.class);
    private static final Field<Integer> ERRAND_PRICING_REVISION =
            field(name("secondhand_fee_snapshot", "errand_pricing_revision"), Integer.class);
    private static final Field<String> CHECKOUT_CHANNEL =
            field(name("secondhand_fee_snapshot", "checkout_channel"), String.class);
    private static final Field<String> CHECKOUT_MERCHANT_ID =
            field(name("secondhand_fee_snapshot", "checkout_merchant_id"), String.class);
    private static final Field<JSON> CHANNEL_FEE_ESTIMATE =
            field(name("secondhand_fee_snapshot", "channel_fee_estimate"), JSON.class);
    private static final JsonMapper JSON_MAPPER = new JsonMapper();
    private static final Field<String> CURRENCY = field(name("secondhand_fee_snapshot", "currency"), String.class);
    private static final Field<LocalDateTime> CREATED = field(name("secondhand_fee_snapshot", "created_at"), LocalDateTime.class);
    private static final int MAX_PAGE_SIZE = 100;
    private final DSLContext dsl;

    public JooqSecondhandFeeSnapshotRepository(DSLContext dsl) { this.dsl = Objects.requireNonNull(dsl, "dsl"); }

    @Override
    public boolean insert(SecondhandFeeSnapshot s) {
        try {
            var route = s.paymentRoute();
            var estimate = s.channelFeeEstimate();
            dsl.insertInto(TABLE).set(TENANT, s.tenantId()).set(ORDER, UuidBytes.toBytes(s.orderId().uuid()))
                    .set(ITEM, s.itemAmount().minor()).set(BUYER_FEE, s.buyerServiceFee().minor())
                    .set(SELLER_FEE, s.sellerCommission().minor()).set(BUYER_TOTAL, s.buyerTotal().minor())
                    .set(SELLER_NET, s.sellerNet().minor()).set(PLATFORM, s.platformRevenue().minor())
                    .set(ERRAND, s.errandFee().minor())
                    .set(SUBSIDY_DISCOUNT, s.subsidyDiscount().minor())
                    .set(SUBSIDY_CAMPAIGN, s.subsidyCampaignKey())
                    .set(SUBSIDY_SETTINGS_REVISION, s.subsidySettingsRevision())
                    .set(ERRAND_PRICING_REVISION, s.errandPricingRevision())
                    .set(CHECKOUT_CHANNEL, route == null ? null : route.channel())
                    .set(CHECKOUT_MERCHANT_ID, route == null ? null : route.merchantId())
                    .set(CHANNEL_FEE_ESTIMATE, estimate == null ? null : encodeEstimate(estimate))
                    .set(CURRENCY, s.itemAmount().currency()).set(CREATED, utc(s.createdAt())).execute();
            return true;
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) throw ex;
            return false;
        }
    }

    @Override
    public Optional<SecondhandFeeSnapshot> find(long tenantId, PublicId orderId) {
        Objects.requireNonNull(orderId, "orderId");
        return dsl.select(TENANT, ITEM, BUYER_FEE, SELLER_FEE, BUYER_TOTAL, SELLER_NET, PLATFORM, ERRAND,
                        SUBSIDY_DISCOUNT, SUBSIDY_CAMPAIGN, SUBSIDY_SETTINGS_REVISION,
                        ERRAND_PRICING_REVISION, CHECKOUT_CHANNEL, CHECKOUT_MERCHANT_ID, CHANNEL_FEE_ESTIMATE,
                        CURRENCY, CREATED)
                .from(TABLE).where(TENANT.eq(tenantId)).and(ORDER.eq(UuidBytes.toBytes(orderId.uuid())))
                .limit(1).fetchOptional(r -> map(orderId, r));
    }

    @Override
    public boolean update(SecondhandFeeSnapshot s) {
        Objects.requireNonNull(s, "s");
        int affected = dsl.update(TABLE)
                .set(ITEM, s.itemAmount().minor())
                .set(BUYER_FEE, s.buyerServiceFee().minor())
                .set(SELLER_FEE, s.sellerCommission().minor())
                .set(BUYER_TOTAL, s.buyerTotal().minor())
                .set(SELLER_NET, s.sellerNet().minor())
                .set(PLATFORM, s.platformRevenue().minor())
                .set(ERRAND, s.errandFee().minor())
                .set(SUBSIDY_DISCOUNT, s.subsidyDiscount().minor())
                .set(SUBSIDY_CAMPAIGN, s.subsidyCampaignKey())
                .set(SUBSIDY_SETTINGS_REVISION, s.subsidySettingsRevision())
                .set(ERRAND_PRICING_REVISION, s.errandPricingRevision())
                .set(CURRENCY, s.itemAmount().currency())
                .set(CREATED, utc(s.createdAt()))
                .where(TENANT.eq(s.tenantId()))
                .and(ORDER.eq(UuidBytes.toBytes(s.orderId().uuid())))
                .and(CHANNEL_FEE_ESTIMATE.isNull())
                .and(SUBSIDY_DISCOUNT.eq(0L))
                .execute();
        return affected > 0;
    }

    @Override
    public CursorPage<SecondhandFeeSnapshot> listForAdmin(long tenantId, PublicId cursor, int limit) {
        int pageSize = Math.max(1, Math.min(limit, MAX_PAGE_SIZE));
        Condition predicate = TENANT.eq(tenantId);
        Condition condition = cursor == null ? predicate
                : predicate.and(ORDER.lt(UuidBytes.toBytes(cursor.uuid())));
        List<SecondhandFeeSnapshot> fetched = dsl.select(TENANT, ORDER, ITEM, BUYER_FEE, SELLER_FEE,
                        BUYER_TOTAL, SELLER_NET, PLATFORM, ERRAND, SUBSIDY_DISCOUNT, SUBSIDY_CAMPAIGN,
                        SUBSIDY_SETTINGS_REVISION, ERRAND_PRICING_REVISION,
                        CHECKOUT_CHANNEL, CHECKOUT_MERCHANT_ID, CHANNEL_FEE_ESTIMATE, CURRENCY, CREATED)
                .from(TABLE)
                .where(condition)
                .orderBy(ORDER.desc())
                .limit(pageSize + 1)
                .fetch(r -> map(requireOrderId(r), r));
        if (fetched.size() > pageSize) {
            List<SecondhandFeeSnapshot> page = fetched.subList(0, pageSize);
            PublicId next = page.get(page.size() - 1).orderId();
            return new CursorPage<>(List.copyOf(page), next.value(), true);
        }
        return new CursorPage<>(List.copyOf(fetched), null, false);
    }

    @Override
    public long sumPlatformRevenueMinor(long tenantId) {
        Long sum = dsl.select(sum(PLATFORM))
                .from(TABLE)
                .where(TENANT.eq(tenantId))
                .fetchOne(0, Long.class);
        return sum == null ? 0L : sum;
    }

    private static PublicId requireOrderId(Record r) {
        byte[] raw = r.get(ORDER);
        if (raw == null) {
            throw new IllegalStateException("secondhand_fee_snapshot.order_id is null");
        }
        return PublicId.of(UuidBytes.fromBytes(raw));
    }

    private SecondhandFeeSnapshot map(PublicId orderId, Record r) {
        String currency = requireColumn(r.get(CURRENCY), "currency", "费用快照", orderId);
        String channel = r.get(CHECKOUT_CHANNEL);
        String merchantId = r.get(CHECKOUT_MERCHANT_ID);
        var route = channel == null && merchantId == null ? null : new SecondhandPaymentRoute(channel, merchantId);
        JSON estimate = r.get(CHANNEL_FEE_ESTIMATE);
        return new SecondhandFeeSnapshot(
                requireColumn(r.get(TENANT), "tenant_id", "费用快照", orderId), orderId,
                Money.ofMinor(requireColumn(r.get(ITEM), "item_minor", "费用快照", orderId), currency),
                Money.ofMinor(requireColumn(r.get(BUYER_FEE), "buyer_fee_minor", "费用快照", orderId), currency),
                Money.ofMinor(requireColumn(r.get(SELLER_FEE), "seller_fee_minor", "费用快照", orderId), currency),
                Money.ofMinor(requireColumn(r.get(BUYER_TOTAL), "buyer_total_minor", "费用快照", orderId), currency),
                Money.ofMinor(requireColumn(r.get(SELLER_NET), "seller_net_minor", "费用快照", orderId), currency),
                Money.ofMinor(requireColumn(r.get(PLATFORM), "platform_revenue_minor", "费用快照", orderId), currency),
                Money.ofMinor(requireColumn(r.get(ERRAND), "errand_fee_minor", "费用快照", orderId), currency),
                requireInstant(r.get(CREATED), "created_at", "费用快照", orderId),
                r.get(ERRAND_PRICING_REVISION), route,
                estimate == null ? null : decodeEstimate(estimate, currency),
                Money.ofMinor(requireColumn(r.get(SUBSIDY_DISCOUNT), "subsidy_discount_minor", "费用快照", orderId),
                        currency), r.get(SUBSIDY_CAMPAIGN),
                requireColumn(r.get(SUBSIDY_SETTINGS_REVISION), "subsidy_settings_revision", "费用快照", orderId));
    }

    private static JSON encodeEstimate(SecondhandChannelFeeEstimate estimate) {
        var amounts = estimate.amounts();
        return JSON.valueOf(JSON_MAPPER.writeValueAsString(new StoredEstimate(estimate.settingsVersion(), estimate.rule(),
                amounts.channelCost().minor(), amounts.shares().buyer().minor(), amounts.shares().seller().minor(),
                amounts.shares().platform().minor(), amounts.buyerCharge().minor(),
                amounts.sellerReceives().minor(), amounts.platformMargin().minor())));
    }

    private static SecondhandChannelFeeEstimate decodeEstimate(JSON json, String currency) {
        var stored = JSON_MAPPER.readValue(json.data(), StoredEstimate.class);
        var shares = new com.feige.v2.commerce.domain.policy.SecondhandChannelFeeCalculator.Shares(
                Money.ofMinor(stored.buyerShare(), currency), Money.ofMinor(stored.sellerShare(), currency),
                Money.ofMinor(stored.platformShare(), currency));
        var amounts = new com.feige.v2.commerce.domain.policy.SecondhandChannelFeeCalculator.Quote(
                Money.ofMinor(stored.cost(), currency), shares, Money.ofMinor(stored.buyerCharge(), currency),
                Money.ofMinor(stored.sellerReceives(), currency), Money.ofMinor(stored.platformMargin(), currency));
        return new SecondhandChannelFeeEstimate(stored.settingsVersion(), stored.rule(), amounts);
    }

    private record StoredEstimate(long settingsVersion,
            com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings.ChannelFeeRule rule,
            long cost, long buyerShare, long sellerShare, long platformShare,
            long buyerCharge, long sellerReceives, long platformMargin) {
    }
}
