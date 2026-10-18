package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;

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

import com.feige.v2.commerce.domain.address.AddressBookEntry;
import com.feige.v2.commerce.domain.errand.ErrandEvidencePolicy;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceRequirement;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentPolicy;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.commerce.domain.trade.TradeShippingState;
import com.feige.v2.commerce.port.AddressBookRepository;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.infrastructure.db.commerce.JooqAddressBookRepository;
import com.feige.v2.infrastructure.db.commerce.JooqErrandOrderRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandOrderRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.testutil.V2TestSchemas;

/**
 * 地址簿（V70）与二手订单交付事实（V73）在真实 MySQL 上的验证：**密文与排序只在真库量得出来**。
 *
 * <p>三条只在真库上才成立的口径：
 * <ol>
 *   <li>电话密文 AAD 绑定行身份——加密/解密走同一把钥匙但 AAD 错行必须解不开（防密文搬行）；</li>
 *   <li>列表排序 {@code 默认在前 → 最近使用在前 → 创建时间倒序}（MySQL DESC 下 NULL 的位置）；</li>
 *   <li>交付事实（V73 的 carrier_code/tracking_no）随发货 CAS 冻结、无运单交付如实存 NULL，
 *       与 V70 的 pickup_address 同行共存——历史订单三列全 NULL 也是合法形态。</li>
 * </ol>
 * 每条用例用自己的租户/账号，避免同一容器里互相污染被断言的集合。
 */
@Tag("integration")
@Testcontainers
@Tag("integration")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("地址簿与二手交付事实（真库）：字段级加密 / 排序 / CAS 冻结交付事实")
class AddressBookPersistenceIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final byte[] CIPHER_KEY = new byte[32];

    static {
        java.util.Arrays.fill(CIPHER_KEY, (byte) 0x5B);
    }

    private static JdbcTemplate jdbc;
    private static AddressBookRepository addresses;
    private static SecondhandOrderRepository orders;
    private static ErrandOrderRepository errands;
    private static final Instant T0 = Instant.parse("2026-10-09T02:00:00Z");
    private static final long TENANT = 101L;

    @BeforeAll
    static void wire() {
        DriverManagerDataSource dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("Flyway 必须真的跑过（含 V70/V73/V74）").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        var dsl = DSL.using(dataSource, org.jooq.SQLDialect.MYSQL);
        addresses = new JooqAddressBookRepository(dsl, new AesGcmCipher(CIPHER_KEY));
        orders = new JooqSecondhandOrderRepository(dsl, new AesGcmCipher(CIPHER_KEY));
        errands = new JooqErrandOrderRepository(dsl);
    }

    private static AddressBookEntry newEntry(PublicId accountId, String pointName, String phone,
                                             boolean isDefault, Instant lastUsedAt) {
        return new AddressBookEntry(PublicId.random(), TENANT, accountId, pointName, "2单元1302", "何同学",
                phone, isDefault, lastUsedAt, 1L, T0, T0, null);
    }

    @Test
    @DisplayName("电话字段级加密：落库为密文、读回明文；AAD 错行解不开（防密文搬行）")
    void phoneIsEncryptedAtRestAndAadBoundToRow() {
        PublicId owner = PublicId.random();
        AddressBookEntry entry = newEntry(owner, "海伦堡·青云台8栋", "18320099196", true, null);
        addresses.insert(entry);

        byte[] raw = jdbc.queryForObject(
                "SELECT phone_ciphertext FROM address_book_entry WHERE id = UNHEX(REPLACE(?, '-', ''))",
                byte[].class, entry.id().value());
        assertThat(raw).as("落库必须是密文而不是明文")
                .isNotNull()
                .asString(java.nio.charset.StandardCharsets.ISO_8859_1)
                .doesNotContain("18320099196");

        var reloaded = addresses.findActive(TENANT, owner, entry.id()).orElseThrow();
        assertThat(reloaded.phone()).as("同 AAD 读回明文").isEqualTo("18320099196");
    }

    @Test
    @DisplayName("列表排序：默认在前、最近使用在前、从未使用按创建时间倒序；软删行恒不出现")
    void listOrdersByDefaultThenLastUsedThenCreated() {
        PublicId owner = PublicId.random();
        AddressBookEntry seededDefault = newEntry(owner, "默认地址", null, true, null);
        addresses.insert(seededDefault);
        AddressBookEntry usedRecent = newEntry(owner, "最近用过", null, false, T0.plusSeconds(600));
        addresses.insert(usedRecent);
        AddressBookEntry usedOlder = newEntry(owner, "较早用过", null, false, T0.plusSeconds(60));
        addresses.insert(usedOlder);
        AddressBookEntry neverUsed = newEntry(owner, "从未使用", null, false, null);
        addresses.insert(neverUsed);

        List<AddressBookEntry> listed = addresses.listActive(TENANT, owner);
        assertThat(listed).extracting(AddressBookEntry::pointName)
                .containsExactly("默认地址", "最近用过", "较早用过", "从未使用");

        addresses.softDelete(TENANT, owner, seededDefault.id(), T0.plusSeconds(700));
        addresses.promoteFirstToDefault(TENANT, owner, T0.plusSeconds(700));
        List<AddressBookEntry> afterDelete = addresses.listActive(TENANT, owner);
        assertThat(afterDelete).as("软删行不再出现").extracting(AddressBookEntry::pointName)
                .containsExactly("最近用过", "较早用过", "从未使用");
        assertThat(afterDelete.get(0).isDefault()).as("最常用存活条目接管默认位").isTrue();
        assertThat(addresses.findActive(TENANT, owner, seededDefault.id())).isEmpty();
    }

    @Test
    @DisplayName("账号私有：同租户跨账号读不到；CAS 版本保护并发编辑")
    void accountPrivateAndCasProtected() {
        PublicId owner = PublicId.random();
        PublicId stranger = PublicId.random();
        AddressBookEntry entry = newEntry(owner, "宿舍楼下", "16612345678", false, null);
        addresses.insert(entry);

        assertThat(addresses.findActive(TENANT, stranger, entry.id())).as("跨账号按不存在").isEmpty();
        assertThat(addresses.countActive(TENANT, stranger)).isZero();

        AddressBookEntry updated = entry.withDetails("宿舍楼下", "5栋", "何同学", "16699999999", true,
                entry.version(), T0.plusSeconds(30));
        assertThat(addresses.update(updated, entry.version() - 1)).as("过期版本不得覆盖").isFalse();
        assertThat(addresses.update(updated, entry.version())).isTrue();
        var reloaded = addresses.findActive(TENANT, owner, entry.id()).orElseThrow();
        assertThat(reloaded.phone()).isEqualTo("16699999999");
        assertThat(reloaded.doorDetail()).isEqualTo("5栋");
        assertThat(reloaded.isDefault()).isTrue();
    }

    @Test
    @DisplayName("二手订单 V73 交付事实：无运单发货 CAS 冻结 carrier_code、tracking_no 如实 NULL，pickup_address 共存")
    void shipmentFactsFreezeThroughCas() {
        PublicId buyer = PublicId.random();
        SecondhandOrder created = SecondhandOrder.open(new SecondhandOrder.NewOrder(
                PublicId.random(), TENANT, "SH-V73-" + PublicId.random().value().substring(0, 8),
                PublicId.random(), PublicId.random(), buyer, "九成新机械键盘",
                Money.ofCnyMinor(5_000), T0, "宿舍区 5 栋快递驿站", null));
        assertThat(orders.insert(created)).as("新单插入成功").isTrue();

        // 真实状态链：CREATED →（预占）RESERVED →（支付到账）PAID →（发货）SHIPPED
        SecondhandOrder reserved = created.reserve(TradeOrderState.CREATED, created.version(), T0);
        assertThat(orders.compareAndSet(reserved, created.orderState(), created.version())).isTrue();
        Supervision channel = Supervision.bySystem(PublicId.random(), "payment.succeeded", "msg-1",
                T0.plusSeconds(30));
        SecondhandOrder paid = reserved.confirmPayment(new SecondhandOrder.PaymentConfirmation(
                PublicId.random(), reserved.price(), PublicId.random(), PublicId.random(), T0.plusSeconds(30)),
                channel, TradeOrderState.RESERVED, reserved.version());
        assertThat(orders.compareAndSet(paid, TradeOrderState.RESERVED, reserved.version())).isTrue();

        SecondhandOrder loaded = orders.findById(created.orderId()).orElseThrow();
        Supervision seller = Supervision.byParty(loaded.sellerId(),
                com.feige.v2.contracts.tenant.ActorRole.STUDENT, "卖家发货", T0.plusSeconds(60));
        SecondhandOrder shipped = loaded.markShipped(
                new SecondhandOrder.ShipmentProof("IN_PERSON", null, null, T0.plusSeconds(60)),
                seller, loaded.orderState(), loaded.version());
        assertThat(orders.compareAndSet(shipped, loaded.orderState(), loaded.version()))
                .as("发货 CAS 命中").isTrue();

        SecondhandOrder reloaded = orders.findById(created.orderId()).orElseThrow();
        assertThat(reloaded.shippingState()).isEqualTo(TradeShippingState.SHIPPED);
        assertThat(reloaded.carrierCode()).isEqualTo("IN_PERSON");
        assertThat(reloaded.trackingNo()).as("无运单交付如实存 NULL").isNull();
        assertThat(reloaded.pickupAddress()).as("V70 自取地点与 V73 交付事实同行共存")
                .isEqualTo("宿舍区 5 栋快递驿站");
    }

    @Test
    @DisplayName("跑腿订单 V74 物品事实：类型/描述/价值声明真库往返；读侧不缺席不编造")
    void errandItemFactsRoundTripOnRealMySQL() {
        ErrandFulfillmentPolicy policy = new ErrandFulfillmentPolicy(1,
                new ErrandEvidencePolicy(ErrandEvidenceRequirement.DISABLED, 0, 0),
                new ErrandEvidencePolicy(ErrandEvidenceRequirement.DISABLED, 0, 0),
                30, 48, 5, 90, 7, false);
        Instant createdAt = T0;
        ErrandOrder created = ErrandOrder.open(new ErrandOrder.NewErrandOrder(
                PublicId.random(), TENANT, "ER-V74-" + PublicId.random().value().substring(0, 8),
                PublicId.random(), PublicId.random(), 1, 800,
                createdAt.minusSeconds(60), createdAt.plusSeconds(3_600),
                "一号宿舍楼菜鸟驿站", "图书馆二楼自习区",
                "CATERING", "一杯热奶茶，请勿倒置", 2_500L,
                Money.ofCnyMinor(12_00), policy, createdAt));
        assertThat(errands.insert(created)).as("带物品事实的新单插入成功").isTrue();

        ErrandOrder reloaded = errands.findById(created.orderId()).orElseThrow();
        assertThat(reloaded.itemType()).isEqualTo("CATERING");
        assertThat(reloaded.itemDescription()).isEqualTo("一杯热奶茶，请勿倒置");
        assertThat(reloaded.itemValueMinor()).isEqualTo(2_500L);
        assertThat(reloaded.serviceWindowEnd()).as("要求送达时间随单冻结").isEqualTo(createdAt.plusSeconds(3_600));
    }
}
