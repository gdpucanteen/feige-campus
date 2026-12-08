package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import com.feige.v2.bootstrap.e2e.V2EndToEndFixture;
import com.feige.v2.bootstrap.event.SecondhandCampaignSubsidyRestorationWorker;
import com.feige.v2.commerce.application.SecondhandCampaignSubsidyService;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSubsidyBudget.EntryType;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.application.LedgerApplicationService;
import com.feige.v2.money.domain.ledger.AccountNature;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerAccountType;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.ledger.LedgerDirection;
import com.feige.v2.money.domain.ledger.LedgerLeg;
import com.feige.v2.money.domain.ledger.LedgerSourceType;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;

/** Proves the production scheduled restoration worker against the real MySQL and ledger adapters. */
@Tag("integration")
class SecondhandCampaignSubsidyScheduledRestorationIT extends V2EndToEndFixture {
    private static final Money INITIAL_REVENUE = Money.ofCnyMinor(1_000);
    private static final Money REFUNDED_SUBSIDY = Money.ofCnyMinor(400);

    @Container
    static final MySQLContainer<?> MYSQL = com.feige.v2.testutil.V2TestSchemas.mysql();
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void middleware(DynamicPropertyRegistry props) {
        org.testcontainers.lifecycle.Startables.deepStart(MYSQL, REDIS).join();
        registerMiddleware(props, java.util.Map.of());
        props.add("spring.datasource.url", MYSQL::getJdbcUrl);
        props.add("spring.datasource.username", MYSQL::getUsername);
        props.add("spring.datasource.password", MYSQL::getPassword);
        props.add("spring.data.redis.host", REDIS::getHost);
        props.add("spring.data.redis.port", REDIS::getFirstMappedPort);
        props.add("spring.task.scheduling.pool.size", () -> "12");
        props.add("feige.v2.commerce.subsidy-restoration.interval-ms", () -> "100");
        props.add("feige.v2.commerce.subsidy-restoration.initial-delay-ms", () -> "100");
    }

    @Autowired private JdbcTemplate jdbc;
    @Autowired private SecondhandCampaignSubsidyService subsidies;
    @Autowired private LedgerApplicationService ledger;

    @Test
    void scheduledWorkerRetriesWithoutRevenueAndAutomaticallyRestoresAfterRevenueArrives() {
        seedSchool(SCHOOL_A, "补贴恢复自动调度测试学校");
        String campaign = "sched-" + UUID.randomUUID().toString().substring(0, 8);
        LedgerAccount revenue = ledger.findPlatformAccount(SCHOOL_A, LedgerAccountType.PLATFORM_REVENUE,
                AccountNature.REVENUE, Money.CNY).orElseThrow();
        LedgerAccount subsidyPool = ledger.findPlatformAccount(SCHOOL_A, LedgerAccountType.PLATFORM_SUBSIDY,
                AccountNature.LIABILITY, Money.CNY).orElseThrow();
        LedgerAccount cash = ledger.openAccount(LedgerAccount.openPlatformAccount(PublicId.random(), SCHOOL_A,
                LedgerAccountType.USER_WALLET, AccountNature.ASSET, Money.CNY));
        LedgerAccount seller = ledger.openAccount(LedgerAccount.open(PublicId.random(), SCHOOL_A,
                LedgerAccountType.USER_WALLET, PublicId.random(), Money.CNY));
        postConfirmedRevenue("initial:" + campaign, cash.accountId(), revenue.accountId(), INITIAL_REVENUE);

        subsidies.configure(SCHOOL_A, campaign, 1, 0, INITIAL_REVENUE, "budget:" + campaign);
        PublicId buyer = PublicId.random();
        PublicId order = PublicId.random();
        var reservation = subsidies.reserve(SCHOOL_A, campaign, 1, order, buyer, INITIAL_REVENUE,
                INITIAL_REVENUE, "reserve:" + campaign);
        subsidies.redeem(SCHOOL_A, reservation.id(), "redeem:" + campaign);
        subsidies.disburseToSeller(SCHOOL_A, reservation.id(), seller.accountId(), INITIAL_REVENUE,
                "settle:" + campaign);
        subsidies.reverseRefund(SCHOOL_A, reservation.id(), REFUNDED_SUBSIDY, "refund:" + campaign);
        await().atMost(15, TimeUnit.SECONDS).untilAsserted(() -> {
            assertThat(restorationAttempts(campaign)).isGreaterThanOrEqualTo(1);
            assertThat(jdbc.queryForObject("""
                    SELECT state FROM secondhand_campaign_subsidy_restoration_job
                    WHERE tenant_id=? AND campaign_key=?
                    """, String.class, SCHOOL_A, campaign)).isEqualTo("PENDING");
            assertThat(subsidies.budgetSummary(SCHOOL_A, campaign).pendingRestoration())
                    .isEqualTo(REFUNDED_SUBSIDY);
            assertThat(subsidies.budgetSummary(SCHOOL_A, campaign).available()).isEqualTo(Money.ZERO_CNY);
            assertThat(ledger.balanceOf(revenue.accountId(), LedgerBalanceSlot.AVAILABLE).balance())
                    .isEqualTo(Money.ZERO_CNY);
        });

        postConfirmedRevenue("restoration-funds:" + campaign, cash.accountId(), revenue.accountId(),
                REFUNDED_SUBSIDY);
        int ledgerEntriesBeforeRestore = ledgerEntryCount();

        await().atMost(15, TimeUnit.SECONDS).untilAsserted(() -> {
            assertThat(subsidies.budgetSummary(SCHOOL_A, campaign).available()).isEqualTo(REFUNDED_SUBSIDY);
            assertThat(subsidies.budgetSummary(SCHOOL_A, campaign).pendingRestoration()).isEqualTo(Money.ZERO_CNY);
            assertThat(jdbc.queryForObject("""
                    SELECT state FROM secondhand_campaign_subsidy_restoration_job
                    WHERE tenant_id=? AND campaign_key=?
                    """, String.class, SCHOOL_A, campaign)).isEqualTo("COMPLETED");
            assertThat(entryCount(campaign, EntryType.RESTORE_PENDING)).isEqualTo(1);
            assertThat(ledger.balanceOf(revenue.accountId(), LedgerBalanceSlot.AVAILABLE).balance())
                    .isEqualTo(Money.ZERO_CNY);
            assertThat(ledger.balanceOf(subsidyPool.accountId(), LedgerBalanceSlot.AVAILABLE).balance())
                    .isEqualTo(REFUNDED_SUBSIDY);
        });

        int completedLedgerEntries = ledgerEntryCount();
        assertThat(completedLedgerEntries).isEqualTo(ledgerEntriesBeforeRestore + 2);
        await().during(Duration.ofMillis(500)).atMost(3, TimeUnit.SECONDS).untilAsserted(() -> {
            assertThat(ledgerEntryCount()).isEqualTo(completedLedgerEntries);
            assertThat(entryCount(campaign, EntryType.RESTORE_PENDING)).isEqualTo(1);
        });
        assertThat(ledger.deriveBalances(revenue.accountId()).chainBroken()).isFalse();
        assertThat(ledger.deriveBalances(subsidyPool.accountId()).chainBroken()).isFalse();
    }

    private void postConfirmedRevenue(String eventId, PublicId cashAccountId, PublicId revenueAccountId,
            Money amount) {
        ledger.post(eventId, SCHOOL_A, List.of(
                leg(cashAccountId, LedgerDirection.DEBIT, amount),
                leg(revenueAccountId, LedgerDirection.CREDIT, amount)), null);
    }

    private LedgerLeg leg(PublicId accountId, LedgerDirection direction, Money amount) {
        return new LedgerLeg(accountId, direction, LedgerBalanceSlot.AVAILABLE, amount,
                LedgerSourceType.PAYMENT_CAPTURE, accountId, null);
    }

    private int restorationAttempts(String campaign) {
        return jdbc.queryForObject("""
                SELECT attempts FROM secondhand_campaign_subsidy_restoration_job
                WHERE tenant_id=? AND campaign_key=?
                """, Integer.class, SCHOOL_A, campaign);
    }

    private int entryCount(String campaign, EntryType type) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM secondhand_campaign_subsidy_entry
                WHERE tenant_id=? AND campaign_key=? AND entry_type=?
                """, Integer.class, SCHOOL_A, campaign, type.name());
    }

    private int ledgerEntryCount() {
        return jdbc.queryForObject("SELECT count(*) FROM money_ledger_entry WHERE tenant_id=?", Integer.class,
                SCHOOL_A);
    }
}
