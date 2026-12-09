package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import com.feige.v2.commerce.application.SecondhandCampaignSubsidyService;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSubsidyBudget.EntryType;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandCampaignSubsidyRepository;
import com.feige.v2.infrastructure.db.commerce.LedgerSecondhandCampaignSubsidyAccounting;
import com.feige.v2.infrastructure.db.money.JooqLedgerRepository;
import com.feige.v2.infrastructure.db.money.JooqWalletRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorCodec;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.application.LedgerApplicationService;
import com.feige.v2.money.application.MoneyIdGenerator;
import com.feige.v2.money.config.MoneyPolicy;
import com.feige.v2.money.domain.ledger.AccountNature;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerAccountType;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.ledger.LedgerDirection;
import com.feige.v2.money.domain.ledger.LedgerLeg;
import com.feige.v2.money.domain.ledger.LedgerSourceType;
import com.feige.v2.testutil.V2TestSchemas;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Real-ledger proof that post-settlement subsidy refunds wait for newly confirmed platform revenue. */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("专题补贴结算后退款恢复（真实 MySQL 与复式账本）")
class SecondhandCampaignSubsidyRevenueRestorationLedgerIT {

    private static final long TENANT = 927_441L;
    private static final String CAMPAIGN = "revenue-restore-it";
    private static final Money ORIGINAL_REVENUE = Money.ofCnyMinor(1_000);
    private static final Money SUBSIDY = Money.ofCnyMinor(1_000);
    private static final Money REFUNDED_SUBSIDY = Money.ofCnyMinor(400);

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private JdbcTemplate jdbc;
    private JooqLedgerRepository ledgerStore;
    private LedgerApplicationService ledger;
    private SecondhandCampaignSubsidyService subsidies;
    private LedgerAccount cash;
    private LedgerAccount revenue;
    private LedgerAccount subsidyPool;
    private LedgerAccount sellerWallet;

    @BeforeAll
    void wireAgainstRealDatabase() {
        DriverManagerDataSource migrationSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(migrationSource)).as("Flyway must apply through V275").isPositive();
        jdbc = new JdbcTemplate(migrationSource);

        javax.sql.DataSource pooledSource = V2TestSchemas.pooledDataSource(MYSQL);
        var configuration = new org.jooq.impl.DefaultConfiguration();
        configuration.setConnectionProvider(new org.jooq.impl.DataSourceConnectionProvider(pooledSource));
        configuration.setTransactionProvider(new org.jooq.impl.ThreadLocalTransactionProvider(
                configuration.connectionProvider()));
        configuration.set(SQLDialect.MYSQL);
        var dsl = DSL.using(configuration);
        var time = TimeProvider.system();
        var unitOfWork = new JooqUnitOfWork(dsl);

        ledgerStore = new JooqLedgerRepository(dsl,
                new CursorCodec("subsidy-restoration-ledger-it-cursor-secret".getBytes(), Duration.ofMinutes(30)),
                time);
        ledger = new LedgerApplicationService(ledgerStore, new JooqWalletRepository(dsl, time),
                new MoneyIdGenerator(time, new java.security.SecureRandom()), time, MoneyPolicy.defaults(),
                unitOfWork);
        cash = openPlatformAccount(LedgerAccountType.USER_WALLET, AccountNature.ASSET);
        revenue = openPlatformAccount(LedgerAccountType.PLATFORM_REVENUE, AccountNature.REVENUE);
        subsidyPool = openPlatformAccount(LedgerAccountType.PLATFORM_SUBSIDY, AccountNature.LIABILITY);
        sellerWallet = ledgerStore.openAccount(LedgerAccount.open(PublicId.random(), TENANT,
                LedgerAccountType.USER_WALLET, PublicId.random(), Money.CNY));

        subsidies = new SecondhandCampaignSubsidyService(new JooqSecondhandCampaignSubsidyRepository(dsl),
                new LedgerSecondhandCampaignSubsidyAccounting(ledger), unitOfWork, time);
        postConfirmedRevenue("initial", ORIGINAL_REVENUE);
    }

    @Test
    @DisplayName("待恢复不计入可用额；新增确认收入后复式转入并幂等完成恢复")
    void restorationWaitsForConfirmedRevenueThenPostsOnce() {
        subsidies.configure(TENANT, CAMPAIGN, 1, 0, SUBSIDY, "settings:initial:" + CAMPAIGN);
        PublicId buyer = PublicId.random();
        PublicId order = PublicId.random();
        var reservation = subsidies.reserve(TENANT, CAMPAIGN, 1, order, buyer, SUBSIDY, SUBSIDY,
                "reserve:" + CAMPAIGN);
        assertThat(subsidies.orderSummary(TENANT + 1, order)).isEmpty();
        assertThat(subsidies.orderSummary(TENANT, PublicId.random())).isEmpty();
        assertThat(subsidies.orderSummary(TENANT, order).orElseThrow().netConsumed()).isEqualTo(Money.ZERO_CNY);
        subsidies.redeem(TENANT, reservation.id(), "redeem:" + CAMPAIGN);
        subsidies.disburseToSeller(TENANT, reservation.id(), sellerWallet.accountId(), SUBSIDY,
                "settlement:" + CAMPAIGN);

        assertLedgerBalances(ORIGINAL_REVENUE, Money.ZERO_CNY, Money.ZERO_CNY, SUBSIDY);
        assertThat(subsidies.budgetSummary(TENANT, CAMPAIGN).available()).isEqualTo(Money.ZERO_CNY);
        int ledgerEntriesBeforeRefund = ledgerEntryCount();

        subsidies.reverseRefund(TENANT, reservation.id(), REFUNDED_SUBSIDY, "refund-receipt:" + CAMPAIGN);
        var waiting = subsidies.orderSummary(TENANT, order).orElseThrow();
        assertThat(waiting.netConsumed()).isEqualTo(SUBSIDY.subtract(REFUNDED_SUBSIDY));
        assertThat(waiting.sellerDisbursed()).isEqualTo(SUBSIDY);
        assertThat(waiting.refundReversed()).isEqualTo(REFUNDED_SUBSIDY);
        assertThat(waiting.pendingRestoration()).isEqualTo(REFUNDED_SUBSIDY);
        assertThat(waiting.restored()).isEqualTo(Money.ZERO_CNY);

        assertThat(subsidies.budgetSummary(TENANT, CAMPAIGN).pendingRestoration())
                .isEqualTo(REFUNDED_SUBSIDY);
        assertThat(subsidies.budgetSummary(TENANT, CAMPAIGN).available()).isEqualTo(Money.ZERO_CNY);
        assertThat(subsidies.quoteBudget(TENANT, CAMPAIGN, buyer).budget().available()).isEqualTo(Money.ZERO_CNY);
        assertThat(subsidies.reservationForOrder(TENANT, order).pendingRestoration()).isEqualTo(REFUNDED_SUBSIDY);
        assertLedgerBalances(ORIGINAL_REVENUE, Money.ZERO_CNY, Money.ZERO_CNY, SUBSIDY);
        assertThat(ledgerEntryCount()).as("退款回执只登记待恢复，不伪造渠道资金或平台收入分录")
                .isEqualTo(ledgerEntriesBeforeRefund);

        var failedAttempt = subsidies.drainRestorations("revenue-restoration-it", 10, Duration.ofSeconds(30));
        assertThat(failedAttempt.claimed()).isEqualTo(1);
        assertThat(failedAttempt.completed()).isZero();
        assertThat(failedAttempt.retried()).isEqualTo(1);
        assertThat(subsidies.budgetSummary(TENANT, CAMPAIGN).available()).isEqualTo(Money.ZERO_CNY);
        assertThat(subsidies.budgetSummary(TENANT, CAMPAIGN).pendingRestoration())
                .isEqualTo(REFUNDED_SUBSIDY);
        assertLedgerBalances(ORIGINAL_REVENUE, Money.ZERO_CNY, Money.ZERO_CNY, SUBSIDY);

        postConfirmedRevenue("refund-funds-confirmed", REFUNDED_SUBSIDY);
        jdbc.update("""
                UPDATE secondhand_campaign_subsidy_restoration_job
                SET run_after=? WHERE tenant_id=? AND campaign_key=? AND state='PENDING'
                """, LocalDateTime.ofInstant(Instant.now().minusSeconds(1), ZoneOffset.UTC), TENANT, CAMPAIGN);

        int ledgerEntriesBeforeRestore = ledgerEntryCount();
        var successfulAttempt = subsidies.drainRestorations("revenue-restoration-it", 10, Duration.ofSeconds(30));
        assertThat(successfulAttempt.claimed()).isEqualTo(1);
        assertThat(successfulAttempt.completed()).isEqualTo(1);
        assertThat(successfulAttempt.retried()).isZero();
        var restored = subsidies.orderSummary(TENANT, order).orElseThrow();
        assertThat(restored.sellerDisbursed()).isEqualTo(SUBSIDY);
        assertThat(restored.pendingRestoration()).isEqualTo(Money.ZERO_CNY);
        assertThat(restored.restored()).isEqualTo(REFUNDED_SUBSIDY);
        assertThat(subsidies.budgetSummary(TENANT, CAMPAIGN).available()).isEqualTo(REFUNDED_SUBSIDY);
        assertThat(subsidies.budgetSummary(TENANT, CAMPAIGN).pendingRestoration()).isEqualTo(Money.ZERO_CNY);
        assertThat(subsidies.quoteBudget(TENANT, CAMPAIGN, buyer).budget().available())
                .isEqualTo(REFUNDED_SUBSIDY);
        assertThat(subsidies.reservationForOrder(TENANT, order).pendingRestoration()).isEqualTo(Money.ZERO_CNY);
        assertLedgerBalances(ORIGINAL_REVENUE.add(REFUNDED_SUBSIDY), Money.ZERO_CNY, REFUNDED_SUBSIDY, SUBSIDY);
        assertThat(ledgerEntryCount()).as("恢复只追加一组平衡的复式分录")
                .isEqualTo(ledgerEntriesBeforeRestore + 2);
        assertThat(entryCount(EntryType.RESTORE_PENDING)).isEqualTo(1);

        var replay = subsidies.drainRestorations("revenue-restoration-it", 10, Duration.ofSeconds(30));
        assertThat(replay.claimed()).isZero();
        assertThat(subsidies.budgetSummary(TENANT, CAMPAIGN).available()).isEqualTo(REFUNDED_SUBSIDY);
        assertLedgerBalances(ORIGINAL_REVENUE.add(REFUNDED_SUBSIDY), Money.ZERO_CNY, REFUNDED_SUBSIDY, SUBSIDY);
        assertThat(ledgerEntryCount()).isEqualTo(ledgerEntriesBeforeRestore + 2);
        assertThat(ledger.deriveBalances(revenue.accountId()).chainBroken()).isFalse();
        assertThat(ledger.deriveBalances(subsidyPool.accountId()).chainBroken()).isFalse();
    }

    private LedgerAccount openPlatformAccount(LedgerAccountType type, AccountNature nature) {
        return ledgerStore.openAccount(LedgerAccount.openPlatformAccount(PublicId.random(), TENANT, type, nature,
                Money.CNY));
    }

    private void postConfirmedRevenue(String eventSuffix, Money amount) {
        ledger.post("it:confirmed-platform-revenue:" + eventSuffix, TENANT, List.of(
                leg(cash.accountId(), LedgerDirection.DEBIT, amount),
                leg(revenue.accountId(), LedgerDirection.CREDIT, amount)), null);
    }

    private LedgerLeg leg(PublicId accountId, LedgerDirection direction, Money amount) {
        return new LedgerLeg(accountId, direction, LedgerBalanceSlot.AVAILABLE, amount,
                LedgerSourceType.PAYMENT_CAPTURE, cash.accountId(), null);
    }

    private void assertLedgerBalances(Money expectedCash, Money expectedRevenue, Money expectedSubsidy,
            Money expectedSeller) {
        assertThat(balance(cash.accountId())).as("confirmed cash").isEqualTo(expectedCash);
        assertThat(balance(revenue.accountId())).as("confirmed platform revenue").isEqualTo(expectedRevenue);
        assertThat(balance(subsidyPool.accountId())).as("platform subsidy liability").isEqualTo(expectedSubsidy);
        assertThat(balance(sellerWallet.accountId())).as("seller wallet").isEqualTo(expectedSeller);
    }

    private Money balance(PublicId accountId) {
        return ledger.balanceOf(accountId, LedgerBalanceSlot.AVAILABLE).balance();
    }

    private int ledgerEntryCount() {
        return jdbc.queryForObject("SELECT count(*) FROM money_ledger_entry WHERE tenant_id=?", Integer.class, TENANT);
    }

    private int entryCount(EntryType type) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM secondhand_campaign_subsidy_entry
                WHERE tenant_id=? AND campaign_key=? AND entry_type=?
                """, Integer.class, TENANT, CAMPAIGN, type.name());
    }
}
