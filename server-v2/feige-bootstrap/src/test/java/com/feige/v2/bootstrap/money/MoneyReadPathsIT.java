package com.feige.v2.bootstrap.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.ByteBuffer;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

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

import com.feige.v2.infrastructure.db.money.JooqPaymentOrderRepository;
import com.feige.v2.infrastructure.db.money.JooqSettlementRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorCodec;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.settlement.SettlementRecord;
import com.feige.v2.testutil.V2TestSchemas;

/**
 * 资金侧<b>只读路径</b>在真实 MySQL 上的验证（列表谓词、游标方向、跨租户不可见）。
 *
 * <p>为什么必须跑真库而不是内存替身：这一层的全部风险都在 SQL 里——{@code tenant_id} 少带一个条件
 * 就是跨校泄漏；{@code ORDER BY id DESC} 与游标 {@code id < ?} 方向不一致就会翻出"看着正常"的错集。
 * 这两种错在只断言语句形状的单测里都照不出来（本项目已经因为 {@code INSERT IGNORE} 的语义差，
 * 让外键失败被伪装成"凭据已存在"、406 例全绿过一次）。
 *
 * <p>行由本用例直接 INSERT：读路径的用例不借写路径，否则写路径的 bug 会把"插进去"和"读出来"
 * 一起判成绿。每个用例用自己那一份身份（用户/钱包/tag）——同一个容器里前一个用例种的行会让
 * 后一个用例"完整结果集"的断言随机翻红，被断言的集合不能共享。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("资金只读路径（真库）：支付列表 / 提现列表 / 租户隔离 / 游标")
class MoneyReadPathsIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long TENANT = 9701L;
    private static final long OTHER_TENANT = 9702L;
    private static final byte[] CURSOR_SECRET = "money-read-it-cursor-secret-012345".getBytes();

    private static JdbcTemplate jdbc;
    private static JooqPaymentOrderRepository payments;
    private static JooqSettlementRepository settlements;

    @BeforeAll
    static void wire() {
        DriverManagerDataSource dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("Flyway 必须真的跑过").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        var dsl = DSL.using(dataSource, org.jooq.SQLDialect.MYSQL);
        TimeProvider time = TimeProvider.system();
        CursorCodec codec = new CursorCodec(CURSOR_SECRET, Duration.ofMinutes(30));
        payments = new JooqPaymentOrderRepository(dsl, codec, time);
        settlements = new JooqSettlementRepository(dsl, codec, time);
    }

    @Test
    @DisplayName("支付列表：只回本校本人的单，按 ID 倒序翻页不重不漏；分页尺寸为 0 直接 400")
    void paymentListIsTenantAndOwnerScoped() {
        PublicId user = PublicId.random();
        PublicId otherUser = PublicId.random();
        PublicId mine1 = insertPayment(TENANT, user, "it-pay-a1");
        PublicId mine2 = insertPayment(TENANT, user, "it-pay-a2");
        PublicId mine3 = insertPayment(TENANT, user, "it-pay-a3");
        insertPayment(OTHER_TENANT, user, "it-pay-cross-tenant");
        PublicId notMine = insertPayment(TENANT, otherUser, "it-pay-other-user");

        CursorPage<PaymentOrder> first = payments.findByUser(TENANT, user, null, 2);
        assertThat(first.items()).extracting(order -> order.orderId().value())
                .containsExactly(mine3.value(), mine2.value());
        assertThat(first.hasMore()).as("还有下一页时不能声称到底").isTrue();

        CursorPage<PaymentOrder> second = payments.findByUser(TENANT, user, first.nextCursor(), 2);
        assertThat(second.items()).extracting(order -> order.orderId().value()).containsExactly(mine1.value());
        assertThat(second.hasMore()).isFalse();

        CursorPage<PaymentOrder> everything = payments.findByUser(TENANT, user, null, 10);
        assertThat(everything.items()).extracting(order -> order.orderId().value())
                .containsExactlyInAnyOrder(mine1.value(), mine2.value(), mine3.value());
        assertThat(payments.findByUser(TENANT, otherUser, null, 10).items())
                .extracting(order -> order.orderId().value()).containsExactly(notMine.value());
        assertThat(payments.findByUser(OTHER_TENANT, user, null, 10).items())
                .as("他校视角只该看到他校那一单").hasSize(1);

        assertThatThrownBy(() -> payments.findByUser(TENANT, user, null, 0))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    @Test
    @DisplayName("游标带签名：自己拼一个更小的 ID 也越不过去，篡改即拒")
    void forgedCursorIsRejected() {
        PublicId user = PublicId.random();
        insertPayment(TENANT, user, "it-pay-c1");
        PublicId foreign = insertPayment(OTHER_TENANT, PublicId.random(), "it-pay-c2");

        String forged = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
                (foreign.value() + ".garbage").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThatThrownBy(() -> payments.findByUser(TENANT, user, forged, 5))
                .isInstanceOf(V2Exception.class);
    }

    @Test
    @DisplayName("提现列表：只认 WITHDRAWAL 且只认本人钱包，同账户其它结算种类不混进来")
    void withdrawalListFiltersKindAndAccount() {
        PublicId wallet = PublicId.random();
        PublicId first = insertSettlement(TENANT, wallet, "WITHDRAWAL", "it-wd-1");
        PublicId second = insertSettlement(TENANT, wallet, "WITHDRAWAL", "it-wd-2");
        insertSettlement(TENANT, wallet, "ESCROW_RELEASE", "it-wd-3");
        insertSettlement(OTHER_TENANT, wallet, "WITHDRAWAL", "it-wd-4");

        CursorPage<SettlementRecord> page = settlements.findWithdrawalsByPayerAccount(TENANT, wallet, null, 10);
        assertThat(page.items()).extracting(record -> record.settlementId().value())
                .containsExactly(second.value(), first.value());

        assertThat(settlements.findWithdrawalsByPayerAccount(OTHER_TENANT, wallet, null, 10).items())
                .as("同一钱包账号在他校租户视角下只剩那一单，跨校不可见")
                .hasSize(1);
    }

    // ------------------------------------------------------------------ 直接建行（不借写路径）

    /**
     * V15 给 {@code payment_order} 补的 {@code wallet_account_id}/{@code payee_account_id}/
     * {@code expires_at}（以及建表时就 NOT NULL 的 {@code merchant_id}）在聚合侧都是 requireColumn 非空。
     *
     * <p>裸 INSERT 少给任何一个都会被同一道校验挡住——这就是"V15 只补列没回填历史行"的形状：
     * 现存历史行读不回来会直接 500。回填属于 Task 14 的一次性 ETL，已登记（本用例是它的复现脚本）。
     */
    private static PublicId insertPayment(long tenantId, PublicId payer, String tag) {
        PublicId id = PublicId.random();
        jdbc.update("INSERT INTO payment_order (id, tenant_id, payer_id, business_type, business_id, amount_minor,"
                + " currency, state, channel, out_trade_no, idempotency_key, merchant_id, wallet_account_id,"
                + " payee_account_id, expires_at, created_at, updated_at)"
                + " VALUES (?, ?, ?, 'TOP_UP', ?, 1000, 'CNY', 'CREATED', 'WECHAT', ?, ?, 'MCH-IT', ?, ?, ?, ?, ?)",
                bytes(id), tenantId, bytes(payer), bytes(PublicId.random()), tag, tag,
                bytes(PublicId.random()), bytes(PublicId.random()),
                utc(Instant.now().plusSeconds(900)), utc(Instant.now()), utc(Instant.now()));
        return id;
    }

    private static PublicId insertSettlement(long tenantId, PublicId payerAccount, String kind, String tag) {
        PublicId id = PublicId.random();
        // 结算单状态机的入口态是 PENDING（不是 payment_order 的 CREATED）：
        // 写错这里会在 map 阶段抛 "No enum constant"，真库跑一遍才看得见。
        jdbc.update("INSERT INTO settlement_record (id, tenant_id, business_event_id, kind, aggregate_type,"
                + " aggregate_id, payer_account_id, amount_minor, currency, state, requested_at)"
                + " VALUES (?, ?, ?, ?, 'withdrawal', ?, ?, 500, 'CNY', 'PENDING', ?)",
                bytes(id), tenantId, tag, kind, bytes(PublicId.random()), bytes(payerAccount),
                utc(Instant.now()));
        return id;
    }

    /**
     * DATETIME(6) 列存 UTC 挂钟时间，与 money 适配器的 utc 换算同一口径。
     * 用 java.sql.Timestamp 会被驱动按 JVM 默认时区再换算一次，种下的行与谓词差 8 小时——
     * 本机绿、UTC 机器红（或反之）的那类假象就来自这里。
     */
    private static java.time.LocalDateTime utc(Instant instant) {
        return java.time.LocalDateTime.ofInstant(instant, java.time.ZoneOffset.UTC);
    }

    /** 与 {@code UuidBytes.toBytes} 同为大端 MSB→LSB：断言用的字节序就是生产写进去的字节序。 */
    private static byte[] bytes(PublicId id) {
        UUID uuid = id.uuid();
        ByteBuffer buffer = ByteBuffer.allocate(16);
        buffer.putLong(uuid.getMostSignificantBits());
        buffer.putLong(uuid.getLeastSignificantBits());
        return buffer.array();
    }
}
