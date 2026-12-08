package com.feige.v2.infrastructure.db.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import com.feige.v2.commerce.domain.policy.SecondhandFeeBreakdown;
import com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot;
import com.feige.v2.commerce.domain.policy.SecondhandPaymentRoute;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** SQL binding and read mapping for the secondhand delivery-pricing revision snapshot. */
class JooqSecondhandFeeSnapshotRepositoryTest {

    private static final long TENANT = 101L;
    private static final Instant CREATED_AT = Instant.parse("2026-11-29T09:00:00Z");
    private static final String CURRENCY = "CNY";
    private static final Field<?>[] ROW = {
            field(name("secondhand_fee_snapshot", "tenant_id"), Long.class),
            field(name("secondhand_fee_snapshot", "item_minor"), Long.class),
            field(name("secondhand_fee_snapshot", "buyer_fee_minor"), Long.class),
            field(name("secondhand_fee_snapshot", "seller_fee_minor"), Long.class),
            field(name("secondhand_fee_snapshot", "buyer_total_minor"), Long.class),
            field(name("secondhand_fee_snapshot", "seller_net_minor"), Long.class),
            field(name("secondhand_fee_snapshot", "platform_revenue_minor"), Long.class),
            field(name("secondhand_fee_snapshot", "errand_fee_minor"), Long.class),
            field(name("secondhand_fee_snapshot", "subsidy_discount_minor"), Long.class),
            field(name("secondhand_fee_snapshot", "subsidy_campaign_key"), String.class),
            field(name("secondhand_fee_snapshot", "subsidy_settings_revision"), Long.class),
            field(name("secondhand_fee_snapshot", "errand_pricing_revision"), Integer.class),
            field(name("secondhand_fee_snapshot", "checkout_channel"), String.class),
            field(name("secondhand_fee_snapshot", "checkout_merchant_id"), String.class),
            field(name("secondhand_fee_snapshot", "channel_fee_estimate"), org.jooq.JSON.class),
            field(name("secondhand_fee_snapshot", "currency"), String.class),
            field(name("secondhand_fee_snapshot", "created_at"), LocalDateTime.class)};

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqSecondhandFeeSnapshotRepository repository =
            new JooqSecondhandFeeSnapshotRepository(db.dsl());

    @Test
    @DisplayName("写入合票费用快照时同一行冻结价目 revision")
    void insertBindsErrandPricingRevision() {
        PublicId orderId = PublicId.random();
        SecondhandFeeSnapshot snapshot = snapshot(orderId, 7);

        assertThat(repository.insert(snapshot)).isTrue();

        assertThat(db.lastSql().toLowerCase()).contains("`errand_pricing_revision`");
        assertThat(db.lastBindings()).contains(7);
    }

    @Test
    void insertKeepsCheckoutRouteInTheOrderFeeSnapshot() {
        var configured = new SecondhandPaymentRoute("TIANQUE", "merchant-quote");
        assertThat(repository.insert(snapshot(PublicId.random(), 7, configured))).isTrue();
        assertThat(db.lastSql().toLowerCase()).contains("`checkout_channel`", "`checkout_merchant_id`");
        assertThat(db.lastBindings()).contains(configured.channel(), configured.merchantId());
    }

    @Test
    @DisplayName("读取合票费用快照时还原价目 revision")
    void findMapsErrandPricingRevision() {
        PublicId orderId = PublicId.random();
        db.enqueueRows(ROW, new Object[] {TENANT, 30_000L, 0L, 3_000L, 30_500L, 27_000L, 3_000L, 500L,
                0L, null, 0L, 7,
                null, null, null, CURRENCY, LocalDateTime.ofInstant(CREATED_AT, ZoneOffset.UTC)});

        SecondhandFeeSnapshot snapshot = repository.find(TENANT, orderId).orElseThrow();

        assertThat(snapshot.errandPricingRevision()).isEqualTo(7);
        assertThat(snapshot.errandFee()).isEqualTo(Money.ofCnyMinor(500));
        assertThat(snapshot.paymentRoute()).isNull();
    }

    private static SecondhandFeeSnapshot snapshot(PublicId orderId, int revision) {
        return snapshot(orderId, revision, null);
    }

    private static SecondhandFeeSnapshot snapshot(PublicId orderId, int revision, SecondhandPaymentRoute route) {
        SecondhandFeeBreakdown breakdown = new SecondhandFeeBreakdown(
                Money.ofCnyMinor(30_000), Money.ZERO_CNY, Money.ofCnyMinor(3_000),
                Money.ofCnyMinor(30_500), Money.ofCnyMinor(27_000), Money.ofCnyMinor(3_000),
                Money.ofCnyMinor(500));
        return SecondhandFeeSnapshot.of(TENANT, orderId, breakdown, CREATED_AT, revision, route);
    }
}
