package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;

import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.money.JooqLedgerRepository;
import com.feige.v2.infrastructure.db.money.JooqWalletRepository;
import com.feige.v2.infrastructure.db.commerce.LedgerSecondhandCampaignSubsidyAccounting;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorCodec;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.application.LedgerApplicationService;
import com.feige.v2.money.application.MoneyIdGenerator;
import com.feige.v2.money.config.MoneyPolicy;
import com.feige.v2.money.domain.ledger.AccountNature;
import com.feige.v2.money.domain.ledger.AccountSlot;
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
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Internal subsidy transfers use the real ledger and MySQL account checkpoints. */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("专题补贴账务适配（真实 MySQL 账本）")
class LedgerSecondhandCampaignSubsidyAccountingIT {

    private static final long TENANT = 927_331L;
    private static final String CAMPAIGN = "welcome-week";
    private static final PublicId CASH_ID = PublicId.parse("01988880-8888-7000-8000-000000092731");
    private static final PublicId REVENUE_ID = PublicId.parse("01988880-8888-7000-8000-000000092732");
    private static final PublicId SUBSIDY_ID = PublicId.parse("01988880-8888-7000-8000-000000092733");

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private LedgerApplicationService ledgerApp;
    private LedgerSecondhandCampaignSubsidyAccounting accounting;
    private JooqLedgerRepository ledger;
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    @BeforeAll
    void wireAgainstRealDatabase() {
        DriverManagerDataSource flywaySource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(flywaySource)).as("Flyway（含 V273）必须真的跑过").isPositive();
        jdbc = new org.springframework.jdbc.core.JdbcTemplate(flywaySource);
        javax.sql.DataSource dataSource = V2TestSchemas.pooledDataSource(MYSQL);
        var configuration = new org.jooq.impl.DefaultConfiguration();
        configuration.setConnectionProvider(new org.jooq.impl.DataSourceConnectionProvider(dataSource));
        configuration.setTransactionProvider(new org.jooq.impl.ThreadLocalTransactionProvider(
                configuration.connectionProvider()));
        configuration.set(SQLDialect.MYSQL);
        var dsl = DSL.using(configuration);
        TimeProvider time = TimeProvider.system();
        ledger = new JooqLedgerRepository(dsl,
                new CursorCodec("subsidy-accounting-it-cursor-secret".getBytes(), Duration.ofMinutes(30)), time);
        ledgerApp = new LedgerApplicationService(ledger, new JooqWalletRepository(dsl, time),
                new MoneyIdGenerator(time, new java.security.SecureRandom()), time, MoneyPolicy.defaults(),
                new JooqUnitOfWork(dsl));
        ledger.openAccount(LedgerAccount.openPlatformAccount(CASH_ID, TENANT,
                LedgerAccountType.USER_WALLET, AccountNature.ASSET, Money.CNY));
        ledger.openAccount(LedgerAccount.openPlatformAccount(REVENUE_ID, TENANT,
                LedgerAccountType.PLATFORM_REVENUE, AccountNature.REVENUE, Money.CNY));
        ledger.openAccount(LedgerAccount.openPlatformAccount(SUBSIDY_ID, TENANT,
                LedgerAccountType.PLATFORM_SUBSIDY, AccountNature.LIABILITY, Money.CNY));
        accounting = new LedgerSecondhandCampaignSubsidyAccounting(ledgerApp);
    }

    @Test
    @DisplayName("收入拨款幂等、负债池返还反向入账，收入余额不足时整笔拒绝")
    void transfersOnlyConfirmedRevenueAndReturnsUnusedBudget() {
        seedConfirmedRevenue(Money.ofCnyMinor(2_000));

        accounting.allocate(TENANT, CAMPAIGN, "settings:20:allocate", Money.ofCnyMinor(800));
        accounting.allocate(TENANT, CAMPAIGN, "settings:20:allocate", Money.ofCnyMinor(800));

        assertThat(balance(REVENUE_ID)).isEqualTo(Money.ofCnyMinor(1_200));
        assertThat(balance(SUBSIDY_ID)).isEqualTo(Money.ofCnyMinor(800));
        assertThat(entryCount()).as("拨款重放不重复追加分录").isEqualTo(4);

        assertThatThrownBy(() -> accounting.allocate(TENANT, CAMPAIGN, "settings:21:allocate",
                Money.ofCnyMinor(1_201)))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.LEDGER_INSUFFICIENT_BALANCE);
        assertThat(balance(REVENUE_ID)).isEqualTo(Money.ofCnyMinor(1_200));
        assertThat(balance(SUBSIDY_ID)).isEqualTo(Money.ofCnyMinor(800));
        assertThat(entryCount()).as("透支拒绝不得留下部分分录").isEqualTo(4);

        accounting.returnUncommitted(TENANT, CAMPAIGN, "settings:22:return", Money.ofCnyMinor(300));
        assertThat(balance(REVENUE_ID)).isEqualTo(Money.ofCnyMinor(1_500));
        assertThat(balance(SUBSIDY_ID)).isEqualTo(Money.ofCnyMinor(500));
        assertThat(entryCount()).isEqualTo(6);
        assertThat(ledgerApp.deriveBalances(REVENUE_ID).chainBroken()).isFalse();
        assertThat(ledgerApp.deriveBalances(SUBSIDY_ID).chainBroken()).isFalse();
    }

    @Test
    @DisplayName("补贴拨款给卖家钱包按订单幂等，透支与跨租户钱包均拒绝")
    void disbursesOnlyToTheOrderSchoolSellerWalletWithinTheSubsidyBalance() {
        long tenant = TENANT + 100;
        PublicId cashId = PublicId.parse("01988880-8888-7000-8000-000000092831");
        PublicId revenueId = PublicId.parse("01988880-8888-7000-8000-000000092832");
        PublicId subsidyId = PublicId.parse("01988880-8888-7000-8000-000000092833");
        PublicId sellerWalletId = PublicId.random();
        PublicId otherTenantWalletId = PublicId.random();
        PublicId sellerId = PublicId.random();
        PublicId otherSellerId = PublicId.random();
        PublicId orderId = PublicId.random();
        ledger.openAccount(LedgerAccount.openPlatformAccount(cashId, tenant,
                LedgerAccountType.USER_WALLET, AccountNature.ASSET, Money.CNY));
        ledger.openAccount(LedgerAccount.openPlatformAccount(revenueId, tenant,
                LedgerAccountType.PLATFORM_REVENUE, AccountNature.REVENUE, Money.CNY));
        ledger.openAccount(LedgerAccount.openPlatformAccount(subsidyId, tenant,
                LedgerAccountType.PLATFORM_SUBSIDY, AccountNature.LIABILITY, Money.CNY));
        ledger.openAccount(LedgerAccount.open(sellerWalletId, tenant, LedgerAccountType.USER_WALLET,
                sellerId, Money.CNY));
        long otherTenant = tenant + 1;
        ledger.openAccount(LedgerAccount.openPlatformAccount(PublicId.random(), otherTenant,
                LedgerAccountType.PLATFORM_SUBSIDY, AccountNature.LIABILITY, Money.CNY));
        ledger.openAccount(LedgerAccount.open(otherTenantWalletId, otherTenant, LedgerAccountType.USER_WALLET,
                otherSellerId, Money.CNY));

        ledgerApp.post("it:confirmed-platform-revenue:" + tenant, tenant, List.of(
                leg(cashId, LedgerDirection.DEBIT, Money.ofCnyMinor(1_000), LedgerSourceType.PAYMENT_CAPTURE),
                leg(revenueId, LedgerDirection.CREDIT, Money.ofCnyMinor(1_000), LedgerSourceType.PAYMENT_CAPTURE)), null);
        accounting.allocate(tenant, CAMPAIGN, "it:subsidy:allocate:" + tenant, Money.ofCnyMinor(300));

        accounting.disburseToSeller(tenant, CAMPAIGN, orderId, sellerWalletId,
                "it:subsidy:order:" + orderId, Money.ofCnyMinor(200));
        accounting.disburseToSeller(tenant, CAMPAIGN, orderId, sellerWalletId,
                "it:subsidy:order:" + orderId, Money.ofCnyMinor(200));
        assertThatThrownBy(() -> accounting.disburseToSeller(tenant, CAMPAIGN, orderId, sellerWalletId,
                "it:subsidy:order:" + orderId, Money.ofCnyMinor(199)))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.LEDGER_ENTRY_DUPLICATE);
        accounting.disburseToSeller(tenant, CAMPAIGN, PublicId.random(), sellerWalletId,
                "it:subsidy:consume-remainder:" + tenant, Money.ofCnyMinor(100));
        accounting.disburseToSeller(tenant, CAMPAIGN, orderId, sellerWalletId,
                "it:subsidy:order:" + orderId, Money.ofCnyMinor(200));

        assertThat(balance(subsidyId)).isEqualTo(Money.ofCnyMinor(0));
        assertThat(balance(sellerWalletId)).isEqualTo(Money.ofCnyMinor(300));
        Integer sourceFacts = jdbc.queryForObject("SELECT COUNT(*) FROM money_ledger_entry"
                + " WHERE tenant_id = ? AND source_id = ? AND source_type = 'SETTLEMENT'",
                Integer.class, tenant, com.feige.v2.infrastructure.db.UuidBytes.toBytes(orderId.uuid()));
        assertThat(sourceFacts).as("卖家收款两条账本腿必须关联原二手订单").isEqualTo(2);
        int entriesAfterReplay = entryCountForTenant(tenant);
        assertThatThrownBy(() -> accounting.disburseToSeller(tenant, CAMPAIGN, PublicId.random(), sellerWalletId,
                "it:subsidy:order:overdraw", Money.ofCnyMinor(101)))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.LEDGER_INSUFFICIENT_BALANCE);
        assertThat(entryCountForTenant(tenant)).as("超额卖家拨款不留下任何一条分录").isEqualTo(entriesAfterReplay);
        assertThatThrownBy(() -> accounting.disburseToSeller(tenant, CAMPAIGN, orderId, otherTenantWalletId,
                "it:subsidy:cross-tenant:" + orderId, Money.ofCnyMinor(1)))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.TENANT_MISMATCH);
        assertThat(entryCountForTenant(tenant)).isEqualTo(entriesAfterReplay);
    }

    private void seedConfirmedRevenue(Money amount) {
        ledgerApp.post("it:confirmed-platform-revenue:" + TENANT, TENANT, List.of(
                leg(CASH_ID, LedgerDirection.DEBIT, amount, LedgerSourceType.PAYMENT_CAPTURE),
                leg(REVENUE_ID, LedgerDirection.CREDIT, amount, LedgerSourceType.PAYMENT_CAPTURE)), null);
    }

    private static LedgerLeg leg(PublicId accountId, LedgerDirection direction, Money amount,
            LedgerSourceType sourceType) {
        return new LedgerLeg(accountId, direction, LedgerBalanceSlot.AVAILABLE, amount, sourceType, CASH_ID, null);
    }

    private Money balance(PublicId accountId) {
        AccountSlot slot = new AccountSlot(accountId, LedgerBalanceSlot.AVAILABLE);
        return ledger.balancesOf(List.of(slot)).get(slot).balance();
    }

    private int entryCount() {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM money_ledger_entry WHERE tenant_id = ?",
                Integer.class, TENANT);
        return count == null ? 0 : count;
    }

    private int entryCountForTenant(long tenantId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM money_ledger_entry WHERE tenant_id = ?",
                Integer.class, tenantId);
        return count == null ? 0 : count;
    }
}
