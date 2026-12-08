package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.feige.v2.bootstrap.e2e.V2EndToEndFixture;
import com.feige.v2.commerce.application.SecondhandCampaignSubsidyService;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSubsidyBudget.ReservationState;
import com.feige.v2.commerce.port.SecondhandCampaignSubsidyAccountingPort;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandCampaignSubsidyRepository;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.testutil.V2TestSchemas;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;

class SecondhandCampaignSubsidyBudgetIT extends V2EndToEndFixture {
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
    }

    @Autowired
    private DSLContext dsl;

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    private SecondhandCampaignSubsidyService subsidies;

    @BeforeEach
    void setUpService() {
        SecondhandCampaignSubsidyAccountingPort accounting = new SecondhandCampaignSubsidyAccountingPort() {
            @Override
            public void allocate(long tenantId, String campaignKey, String businessEventKey, Money amount) { }

            @Override
            public void returnUncommitted(long tenantId, String campaignKey, String businessEventKey, Money amount) { }
        };
        subsidies = new SecondhandCampaignSubsidyService(new JooqSecondhandCampaignSubsidyRepository(dsl),
                accounting, new JooqUnitOfWork(dsl), TimeProvider.system());
    }

    @Test
    void concurrentOrdersCannotReserveMoreThanTheRemainingCampaignBudget() throws Exception {
        String campaign = campaignKey();
        subsidies.configure(SCHOOL_A, campaign, 1, 0, Money.ofCnyMinor(1_000), "budget-init:" + campaign);
        var barrier = new CyclicBarrier(12);
        var pool = Executors.newFixedThreadPool(12);
        try {
            List<Callable<Boolean>> attempts = new ArrayList<>();
            for (int i = 0; i < 12; i++) {
                int index = i;
                attempts.add(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    try {
                        subsidies.reserve(SCHOOL_A, campaign, 1, PublicId.random(), PublicId.random(),
                                Money.ofCnyMinor(100), Money.ofCnyMinor(1_000),
                                "reserve:" + campaign + ":" + index);
                        return true;
                    } catch (V2Exception expectedConflict) {
                        return false;
                    }
                });
            }
            long succeeded = pool.invokeAll(attempts).stream().filter(future -> {
                try { return future.get(); } catch (Exception failure) { throw new RuntimeException(failure); }
            }).count();

            assertThat(succeeded).isEqualTo(10);
            assertBudget(campaign, 1_000, 1_000, 0);
            assertThat(entryCount(campaign, "RESERVE")).isEqualTo(10);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentOrdersCannotExceedOneBuyersLimitAndSameOrderCannotReserveTwice() throws Exception {
        String campaign = campaignKey();
        subsidies.configure(SCHOOL_A, campaign, 1, 0, Money.ofCnyMinor(5_000), "budget-init:" + campaign);
        PublicId buyer = PublicId.random();
        var barrier = new CyclicBarrier(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            List<Callable<Boolean>> attempts = List.of(
                    reserveAtBarrier(barrier, campaign, buyer, PublicId.random(), 300, "buyer-a"),
                    reserveAtBarrier(barrier, campaign, buyer, PublicId.random(), 300, "buyer-b"));
            long succeeded = pool.invokeAll(attempts).stream().filter(future -> {
                try { return future.get(); } catch (Exception failure) { throw new RuntimeException(failure); }
            }).count();
            assertThat(succeeded).isEqualTo(1);

            PublicId requoteBuyer = PublicId.random();
            subsidies.reserve(SCHOOL_A, campaign, 1, PublicId.random(), requoteBuyer,
                    Money.ofCnyMinor(400), Money.ofCnyMinor(500), "quote-race-first");
            assertThatThrownBy(() -> subsidies.reserve(SCHOOL_A, campaign, 1, PublicId.random(), requoteBuyer,
                    Money.ofCnyMinor(200), Money.ofCnyMinor(500), "quote-race-overflow"))
                    .isInstanceOf(V2Exception.class)
                    .extracting(failure -> ((V2Exception) failure).errorCode())
                    .isEqualTo(com.feige.v2.kernel.error.ErrorCode.OPTIMISTIC_LOCK_CONFLICT);

            PublicId order = PublicId.random();
            subsidies.reserve(SCHOOL_A, campaign, 1, order, PublicId.random(), Money.ofCnyMinor(200),
                    Money.ofCnyMinor(1_000), "same-order-first");
            assertThatThrownBy(() -> subsidies.reserve(SCHOOL_A, campaign, 1, order, PublicId.random(),
                    Money.ofCnyMinor(200), Money.ofCnyMinor(1_000), "same-order-second"))
                    .isInstanceOf(V2Exception.class);
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM secondhand_campaign_subsidy_reservation WHERE tenant_id=? AND order_id=?
                    """, Integer.class, SCHOOL_A, UuidBytes.toBytes(order.uuid()))).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void reservationReplayRequiresSameBusinessPayloadAndRefundUsesCumulativeDelta() {
        String campaign = campaignKey();
        subsidies.configure(SCHOOL_A, campaign, 1, 0, Money.ofCnyMinor(5_000), "budget-init:" + campaign);
        PublicId order = PublicId.random();
        PublicId buyer = PublicId.random();
        var first = subsidies.reserve(SCHOOL_A, campaign, 1, order, buyer, Money.ofCnyMinor(1_000),
                Money.ofCnyMinor(2_000), "reserve-order");
        assertThat(subsidies.reserve(SCHOOL_A, campaign, 1, order, buyer, Money.ofCnyMinor(1_000),
                Money.ofCnyMinor(2_000), "reserve-order").id()).isEqualTo(first.id());
        assertThatThrownBy(() -> subsidies.reserve(SCHOOL_A, campaign, 1, order, buyer, Money.ofCnyMinor(900),
                Money.ofCnyMinor(2_000), "reserve-order")).isInstanceOf(V2Exception.class);

        subsidies.redeem(SCHOOL_A, first.id(), "redeem-order");
        subsidies.reverseRefund(SCHOOL_A, first.id(), Money.ofCnyMinor(200), "refund-1");
        subsidies.reverseRefund(SCHOOL_A, first.id(), Money.ofCnyMinor(500), "refund-2");
        var replayed = subsidies.reverseRefund(SCHOOL_A, first.id(), Money.ofCnyMinor(500), "refund-2");

        assertThat(replayed.reversedAmount()).isEqualTo(Money.ofCnyMinor(500));
        assertBudget(campaign, 5_000, 0, 500);
        assertThat(entryCount(campaign, "REFUND_PRE_SETTLEMENT")).isEqualTo(2);
    }

    @Test
    void releaseAndRedeemRaceHasExactlyOneTerminalTransition() throws Exception {
        String campaign = campaignKey();
        subsidies.configure(SCHOOL_A, campaign, 1, 0, Money.ofCnyMinor(5_000), "budget-init:" + campaign);
        var reservation = subsidies.reserve(SCHOOL_A, campaign, 1, PublicId.random(), PublicId.random(),
                Money.ofCnyMinor(1_000), Money.ofCnyMinor(2_000), "reserve-race");
        var barrier = new CyclicBarrier(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            List<Callable<ReservationState>> attempts = List.of(
                    () -> { barrier.await(10, TimeUnit.SECONDS); return transition(() -> subsidies.release(
                            SCHOOL_A, reservation.id(), "release-race").state()); },
                    () -> { barrier.await(10, TimeUnit.SECONDS); return transition(() -> subsidies.redeem(
                            SCHOOL_A, reservation.id(), "redeem-race").state()); });
            List<ReservationState> outcomes = pool.invokeAll(attempts).stream().map(future -> {
                try { return future.get(); } catch (Exception failure) { throw new RuntimeException(failure); }
            }).filter(Objects::nonNull).toList();

            assertThat(outcomes).hasSize(1);
            assertThat(outcomes.getFirst()).isIn(ReservationState.RELEASED, ReservationState.REDEEMED);
            int entryCount = countForOrder(reservation.orderId());
            assertThat(entryCount).isEqualTo(2); // reserve + exactly one terminal event
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void settingsBudgetCannotBeReducedBelowCommittedSubsidyAndDisableKeepsConfiguredBudget() {
        String campaign = campaignKey();
        subsidies.configure(SCHOOL_A, campaign, 1, 0, Money.ofCnyMinor(1_000), "budget-init:" + campaign);
        var reservation = subsidies.reserve(SCHOOL_A, campaign, 1, PublicId.random(), PublicId.random(),
                Money.ofCnyMinor(400), Money.ofCnyMinor(1_000), "reserve-settings:" + campaign);

        assertThatThrownBy(() -> subsidies.configureForSettings(SCHOOL_A, campaign, 2, Money.ZERO_CNY,
                "settings-disable:" + campaign)).isInstanceOf(V2Exception.class)
                .hasMessageContaining("已预占或核销补贴高于新预算");
        assertThat(subsidies.budgetSummary(SCHOOL_A, campaign).allocated()).isEqualTo(Money.ofCnyMinor(1_000));

        subsidies.configureForSettings(SCHOOL_A, campaign, 2, Money.ofCnyMinor(1_000),
                "settings-disable-preserve-budget:" + campaign);
        assertThat(subsidies.budgetSummary(SCHOOL_A, campaign).available()).isEqualTo(Money.ofCnyMinor(600));
        assertThat(subsidies.release(SCHOOL_A, reservation.id(), "release-settings:" + campaign).state())
                .isEqualTo(ReservationState.RELEASED);
    }

    private Callable<Boolean> reserveAtBarrier(CyclicBarrier barrier, String campaign, PublicId buyer,
            PublicId order, long amount, String key) {
        return () -> {
            barrier.await(10, TimeUnit.SECONDS);
            try {
                subsidies.reserve(SCHOOL_A, campaign, 1, order, buyer, Money.ofCnyMinor(amount),
                        Money.ofCnyMinor(500), key);
                return true;
            } catch (V2Exception expectedConflict) {
                return false;
            }
        };
    }

    private static <T> T transition(Callable<T> action) throws Exception {
        try { return action.call(); } catch (V2Exception expectedConflict) { return null; }
    }

    private void assertBudget(String campaign, long allocated, long reserved, long redeemed) {
        assertThat(jdbc.queryForObject("""
                SELECT allocated_minor FROM secondhand_campaign_subsidy_budget WHERE tenant_id=? AND campaign_key=?
                """, Long.class, SCHOOL_A, campaign)).isEqualTo(allocated);
        assertThat(jdbc.queryForObject("""
                SELECT reserved_minor FROM secondhand_campaign_subsidy_budget WHERE tenant_id=? AND campaign_key=?
                """, Long.class, SCHOOL_A, campaign)).isEqualTo(reserved);
        assertThat(jdbc.queryForObject("""
                SELECT redeemed_minor FROM secondhand_campaign_subsidy_budget WHERE tenant_id=? AND campaign_key=?
                """, Long.class, SCHOOL_A, campaign)).isEqualTo(redeemed);
    }

    private int entryCount(String campaign, String type) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM secondhand_campaign_subsidy_entry WHERE tenant_id=? AND campaign_key=? AND entry_type=?
                """, Integer.class, SCHOOL_A, campaign, type);
    }

    private int countForOrder(PublicId orderId) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM secondhand_campaign_subsidy_entry WHERE tenant_id=? AND order_id=?
                """, Integer.class, SCHOOL_A, UuidBytes.toBytes(orderId.uuid()));
    }

    private static String campaignKey() { return "s-" + UUID.randomUUID().toString().substring(0, 10); }
}
