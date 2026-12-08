package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import com.feige.v2.bootstrap.e2e.V2EndToEndFixture;
import com.feige.v2.commerce.application.SecondhandCampaignSubsidyService;
import com.feige.v2.commerce.port.SecondhandCampaignSubsidyAccountingPort;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandCampaignSubsidyRepository;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.testutil.V2TestSchemas;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.jooq.DSLContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;

class SecondhandCampaignSubsidyRestorationIT extends V2EndToEndFixture {
    @Container
    static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void middleware(DynamicPropertyRegistry props) {
        org.testcontainers.lifecycle.Startables.deepStart(MYSQL, REDIS).join();
        registerMiddleware(props, Map.of());
        props.add("spring.datasource.url", MYSQL::getJdbcUrl);
        props.add("spring.datasource.username", MYSQL::getUsername);
        props.add("spring.datasource.password", MYSQL::getPassword);
        props.add("spring.data.redis.host", REDIS::getHost);
        props.add("spring.data.redis.port", REDIS::getFirstMappedPort);
        props.add("feige.v2.commerce.subsidy-restoration.interval-ms", () -> "3600000");
        props.add("feige.v2.commerce.subsidy-restoration.initial-delay-ms", () -> "3600000");
    }

    @Autowired private DSLContext dsl;
    @Autowired private JdbcTemplate jdbc;

    private AtomicBoolean revenueInsufficient;
    private SecondhandCampaignSubsidyService subsidies;

    @BeforeEach
    void setUpService() {
        revenueInsufficient = new AtomicBoolean(false);
        SecondhandCampaignSubsidyAccountingPort accounting = new SecondhandCampaignSubsidyAccountingPort() {
            @Override public void allocate(long tenantId, String campaignKey, String businessEventKey, Money amount) { }
            @Override public void returnUncommitted(long tenantId, String campaignKey, String businessEventKey, Money amount) { }
            @Override public void disburseToSeller(long tenantId, String campaignKey, PublicId orderId,
                    PublicId sellerWalletId, String businessEventKey, Money amount) { }
            @Override public void restoreFromPlatformRevenue(long tenantId, String campaignKey,
                    String businessEventKey, Money amount) {
                if (revenueInsufficient.get()) throw new IllegalStateException("confirmed platform revenue insufficient");
            }
        };
        subsidies = new SecondhandCampaignSubsidyService(new JooqSecondhandCampaignSubsidyRepository(dsl),
                accounting, new JooqUnitOfWork(dsl), TimeProvider.system());
    }

    @Test
    void postSettlementRefundWaitsForRevenueAndRestorationIsIdempotent() {
        String campaign = "restore-" + UUID.randomUUID().toString().substring(0, 8);
        PublicId buyer = PublicId.random();
        subsidies.configure(SCHOOL_A, campaign, 1, 0, Money.ofCnyMinor(10_000), "budget:" + campaign);
        var reservation = subsidies.reserve(SCHOOL_A, campaign, 1, PublicId.random(), buyer,
                Money.ofCnyMinor(1_000), Money.ofCnyMinor(2_000), "reserve:" + campaign);
        subsidies.redeem(SCHOOL_A, reservation.id(), "redeem:" + campaign);
        subsidies.disburseToSeller(SCHOOL_A, reservation.id(), PublicId.random(), Money.ofCnyMinor(1_000),
                "settle:" + campaign);
        subsidies.reverseRefund(SCHOOL_A, reservation.id(), Money.ofCnyMinor(400), "refund:" + campaign);

        assertThat(jdbc.queryForObject("""
                SELECT pending_restoration_minor FROM secondhand_campaign_subsidy_budget
                WHERE tenant_id=? AND campaign_key=?
                """, Long.class, SCHOOL_A, campaign)).isEqualTo(400);
        assertThat(subsidies.quoteBudget(SCHOOL_A, campaign, buyer).budget().available())
                .isEqualTo(Money.ofCnyMinor(9_000));

        revenueInsufficient.set(true);
        var failedAttempt = subsidies.drainRestorations("restoration-it", 10, Duration.ofSeconds(30));
        assertThat(failedAttempt.claimed()).isEqualTo(1);
        assertThat(failedAttempt.completed()).isZero();
        assertThat(failedAttempt.retried()).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT pending_restoration_minor FROM secondhand_campaign_subsidy_budget
                WHERE tenant_id=? AND campaign_key=?
                """, Long.class, SCHOOL_A, campaign)).isEqualTo(400);
        assertThat(subsidies.quoteBudget(SCHOOL_A, campaign, buyer).budget().available())
                .isEqualTo(Money.ofCnyMinor(9_000));

        revenueInsufficient.set(false);
        jdbc.update("""
                UPDATE secondhand_campaign_subsidy_restoration_job
                SET run_after=? WHERE tenant_id=? AND campaign_key=? AND state='PENDING'
                """, LocalDateTime.ofInstant(Instant.now().minusSeconds(1), ZoneOffset.UTC), SCHOOL_A, campaign);
        var successfulAttempt = subsidies.drainRestorations("restoration-it", 10, Duration.ofSeconds(30));
        assertThat(successfulAttempt.claimed()).isEqualTo(1);
        assertThat(successfulAttempt.completed()).isEqualTo(1);
        assertThat(successfulAttempt.retried()).isZero();
        assertThat(subsidies.quoteBudget(SCHOOL_A, campaign, buyer).budget().available())
                .isEqualTo(Money.ofCnyMinor(9_400));
        assertThat(jdbc.queryForObject("""
                SELECT pending_restoration_minor FROM secondhand_campaign_subsidy_budget
                WHERE tenant_id=? AND campaign_key=?
                """, Long.class, SCHOOL_A, campaign)).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM secondhand_campaign_subsidy_entry
                WHERE tenant_id=? AND campaign_key=? AND entry_type='RESTORE_PENDING'
                """, Integer.class, SCHOOL_A, campaign)).isEqualTo(1);
        assertThat(subsidies.drainRestorations("restoration-it", 10, Duration.ofSeconds(30)).claimed()).isZero();
    }

    @Test
    void cumulativePostSettlementPartialRefundsRestoreOnlyTheirTotalDelta() {
        String campaign = "restore-" + UUID.randomUUID().toString().substring(0, 8);
        PublicId buyer = PublicId.random();
        subsidies.configure(SCHOOL_A, campaign, 1, 0, Money.ofCnyMinor(10_000), "budget:" + campaign);
        PublicId reservationId = subsidies.reserve(SCHOOL_A, campaign, 1, PublicId.random(), buyer,
                Money.ofCnyMinor(1_000), Money.ofCnyMinor(2_000), "reserve:" + campaign).id();
        subsidies.redeem(SCHOOL_A, reservationId, "redeem:" + campaign);
        subsidies.disburseToSeller(SCHOOL_A, reservationId, PublicId.random(), Money.ofCnyMinor(1_000),
                "settle:" + campaign);

        subsidies.reverseRefund(SCHOOL_A, reservationId, Money.ofCnyMinor(200), "refund-first:" + campaign);
        subsidies.reverseRefund(SCHOOL_A, reservationId, Money.ofCnyMinor(500), "refund-second:" + campaign);
        var replayed = subsidies.reverseRefund(SCHOOL_A, reservationId, Money.ofCnyMinor(500),
                "refund-second:" + campaign);

        assertThat(replayed.reversedAmount()).isEqualTo(Money.ofCnyMinor(500));
        assertThat(jdbc.queryForObject("""
                SELECT pending_restoration_minor FROM secondhand_campaign_subsidy_budget
                WHERE tenant_id=? AND campaign_key=?
                """, Long.class, SCHOOL_A, campaign)).isEqualTo(500);
        assertThat(entryAmount(campaign, "REFUND_POST_SETTLEMENT")).isEqualTo(500);
        assertThat(entryCount(campaign, "REFUND_POST_SETTLEMENT")).isEqualTo(2);
        assertThat(subsidies.quoteBudget(SCHOOL_A, campaign, buyer).budget().available())
                .isEqualTo(Money.ofCnyMinor(9_000));

        jdbc.update("""
                UPDATE secondhand_campaign_subsidy_restoration_job
                SET run_after=? WHERE tenant_id=? AND campaign_key=? AND state='PENDING'
                """, LocalDateTime.ofInstant(Instant.now().minusSeconds(1), ZoneOffset.UTC), SCHOOL_A, campaign);
        var restored = subsidies.drainRestorations("restoration-partial-it", 10, Duration.ofSeconds(30));

        assertThat(restored.claimed()).isEqualTo(2);
        assertThat(restored.completed()).isEqualTo(2);
        assertThat(restored.retried()).isZero();
        assertThat(subsidies.quoteBudget(SCHOOL_A, campaign, buyer).budget().available())
                .isEqualTo(Money.ofCnyMinor(9_500));
        assertThat(jdbc.queryForObject("""
                SELECT pending_restoration_minor FROM secondhand_campaign_subsidy_budget
                WHERE tenant_id=? AND campaign_key=?
                """, Long.class, SCHOOL_A, campaign)).isZero();
        assertThat(entryAmount(campaign, "RESTORE_PENDING")).isEqualTo(500);
        assertThat(entryCount(campaign, "RESTORE_PENDING")).isEqualTo(2);
        assertThat(subsidies.reverseRefund(SCHOOL_A, reservationId, Money.ofCnyMinor(500),
                "refund-second:" + campaign).reversedAmount()).isEqualTo(Money.ofCnyMinor(500));
        assertThat(subsidies.drainRestorations("restoration-partial-it", 10, Duration.ofSeconds(30)).claimed())
                .isZero();
        assertThat(subsidies.quoteBudget(SCHOOL_A, campaign, buyer).budget().available())
                .isEqualTo(Money.ofCnyMinor(9_500));
    }

    @Test
    void sameCampaignKeyHasIndependentBudgetsAndReservationsAcrossSchools() {
        String campaign = "same-campus-campaign";
        subsidies.configure(SCHOOL_A, campaign, 1, 0, Money.ofCnyMinor(10_000), "budget-a:" + campaign);
        subsidies.configure(SCHOOL_B, campaign, 1, 0, Money.ofCnyMinor(20_000), "budget-b:" + campaign);
        PublicId buyerA = PublicId.random();
        var reservationA = subsidies.reserve(SCHOOL_A, campaign, 1, PublicId.random(), buyerA,
                Money.ofCnyMinor(1_000), Money.ofCnyMinor(2_000), "reserve-a:" + campaign);

        assertThat(subsidies.quoteBudget(SCHOOL_A, campaign, buyerA).budget().available())
                .isEqualTo(Money.ofCnyMinor(9_000));
        assertThat(subsidies.quoteBudget(SCHOOL_B, campaign, PublicId.random()).budget().available())
                .isEqualTo(Money.ofCnyMinor(20_000));
        assertThatThrownBy(() -> subsidies.release(SCHOOL_B, reservationA.id(), "release-from-b:" + campaign))
                .isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> subsidies.reservationForOrder(SCHOOL_B, reservationA.orderId()))
                .isInstanceOf(V2Exception.class);

        assertThat(subsidies.quoteBudget(SCHOOL_A, campaign, buyerA).budget().reserved())
                .isEqualTo(Money.ofCnyMinor(1_000));
        assertThat(subsidies.quoteBudget(SCHOOL_B, campaign, PublicId.random()).budget().reserved())
                .isEqualTo(Money.ZERO_CNY);
        assertThat(entryCount(SCHOOL_A, campaign)).isEqualTo(2);
        assertThat(entryCount(SCHOOL_B, campaign)).isEqualTo(1);
    }

    private long entryAmount(String campaign, String type) {
        return jdbc.queryForObject("""
                SELECT COALESCE(SUM(amount_minor), 0) FROM secondhand_campaign_subsidy_entry
                WHERE tenant_id=? AND campaign_key=? AND entry_type=?
                """, Long.class, SCHOOL_A, campaign, type);
    }

    private int entryCount(String campaign, String type) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM secondhand_campaign_subsidy_entry
                WHERE tenant_id=? AND campaign_key=? AND entry_type=?
                """, Integer.class, SCHOOL_A, campaign, type);
    }

    private int entryCount(long tenantId, String campaign) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM secondhand_campaign_subsidy_entry
                WHERE tenant_id=? AND campaign_key=?
                """, Integer.class, tenantId, campaign);
    }
}
