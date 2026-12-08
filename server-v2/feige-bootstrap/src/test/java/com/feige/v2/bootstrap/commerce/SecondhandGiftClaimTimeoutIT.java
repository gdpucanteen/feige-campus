package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import com.feige.v2.commerce.domain.policy.SecondhandTradeNodeSettings;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandOrderRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandTradeNodeSettingsRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.testutil.V2TestSchemas;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** 学校级赠送领取期限在 MySQL 扫描 SQL 中生效的集成证据。 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("二手赠送领取期限 MySQL 集成")
class SecondhandGiftClaimTimeoutIT {

    private static final long FAST_TENANT = 99011L;
    private static final long SLOW_TENANT = 99012L;
    private static final long DEFAULT_TENANT = 99013L;
    private static final Instant CREATED = Instant.parse("2026-11-20T10:00:00Z");
    private static final byte[] CIPHER_KEY = new byte[32];

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private DSLContext dsl;
    private SecondhandOrderRepository orders;
    private JooqSecondhandTradeNodeSettingsRepository settings;

    @BeforeAll
    void migrateAndWire() {
        DriverManagerDataSource source = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(source)).as("Flyway 必须执行新增的 V224").isPositive();
        dsl = V2TestSchemas.transactionalDsl(V2TestSchemas.pooledDataSource(MYSQL));
        orders = new JooqSecondhandOrderRepository(dsl, new AesGcmCipher(CIPHER_KEY));
        settings = new JooqSecondhandTradeNodeSettingsRepository(dsl);
        settings.saveVersioned(FAST_TENANT, SecondhandTradeNodeSettings.of(7, 48, 1), PublicId.random(), CREATED, 0);
        settings.saveVersioned(SLOW_TENANT, SecondhandTradeNodeSettings.of(7, 48, 2), PublicId.random(), CREATED, 0);
        seedGift(FAST_TENANT, 1);
        seedGift(SLOW_TENANT, 2);
        seedGift(DEFAULT_TENANT, 48);
    }

    @Test
    @DisplayName("到期 SQL 尊重每校小时数、系统默认并精确返回截止时刻")
    void dueGiftClaimsUseTenantSpecificDeadlines() {
        // 已创建订单必须保留创建时的用户承诺；后台调整仅影响之后创建的赠送订单。
        settings.saveVersioned(FAST_TENANT, SecondhandTradeNodeSettings.of(7, 48, 3), PublicId.random(),
                CREATED.plusSeconds(1), 1);
        settings.saveVersioned(SLOW_TENANT, SecondhandTradeNodeSettings.of(7, 48, 1), PublicId.random(),
                CREATED.plusSeconds(1), 1);

        Instant ninetyMinutesAfterCreation = CREATED.plusSeconds(90 * 60L);
        var firstPage = orders.findDueFreeGiftClaims(ninetyMinutesAfterCreation, null, 20);
        assertThat(firstPage.items()).extracting(candidate -> candidate.order().tenantId())
                .containsExactly(FAST_TENANT);
        assertThat(firstPage.items().getFirst().deadline()).isEqualTo(CREATED.plusSeconds(60 * 60L));

        Instant twoDaysAfterCreation = CREATED.plusSeconds(48 * 60 * 60L);
        var overdue = orders.findDueFreeGiftClaims(twoDaysAfterCreation, null, 20);
        assertThat(overdue.items()).extracting(candidate -> candidate.order().tenantId())
                .containsExactlyInAnyOrder(FAST_TENANT, SLOW_TENANT, DEFAULT_TENANT);
        assertThat(overdue.items()).filteredOn(candidate -> candidate.order().tenantId() == FAST_TENANT)
                .extracting(SecondhandOrderRepository.FreeGiftClaimCandidate::deadline)
                .containsExactly(CREATED.plusSeconds(60 * 60L));
        assertThat(overdue.items()).filteredOn(candidate -> candidate.order().tenantId() == SLOW_TENANT)
                .extracting(SecondhandOrderRepository.FreeGiftClaimCandidate::deadline)
                .containsExactly(CREATED.plusSeconds(2 * 60 * 60L));
        assertThat(overdue.items()).filteredOn(candidate -> candidate.order().tenantId() == DEFAULT_TENANT)
                .extracting(SecondhandOrderRepository.FreeGiftClaimCandidate::deadline)
                .containsExactly(CREATED.plusSeconds(48 * 60 * 60L));
    }

    private void seedGift(long tenantId, int claimHours) {
        SecondhandOrder order = SecondhandOrder.open(new SecondhandOrder.NewOrder(PublicId.random(), tenantId,
                "GIFT-" + tenantId, PublicId.random(), PublicId.random(), PublicId.random(), "免费赠送商品",
                Money.ZERO_CNY, CREATED, null, null, CREATED.plusSeconds(claimHours * 60L * 60L)));
        assertThat(orders.insert(order)).isTrue();
    }
}
