package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.sql.DataSource;

import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.ErrandApplicationService.ApproveRefund;
import com.feige.v2.commerce.application.ErrandApplicationService.CancelErrand;
import com.feige.v2.commerce.application.ErrandApplicationService.RefundReceipt;
import com.feige.v2.commerce.config.CommerceConfiguration;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.commerce.JooqCommerceNotifier;
import com.feige.v2.infrastructure.db.commerce.JooqErrandOrderRepository;
import com.feige.v2.infrastructure.db.commerce.JooqIdempotentCommandRepository;
import com.feige.v2.infrastructure.db.commerce.JooqOrderNumberAllocator;
import com.feige.v2.infrastructure.db.commerce.JooqPaymentQuery;
import com.feige.v2.infrastructure.db.commerce.JooqReservationRepository;
import com.feige.v2.infrastructure.db.commerce.JooqRiderDocumentRepository;
import com.feige.v2.infrastructure.db.commerce.JooqRiderEligibility;
import com.feige.v2.infrastructure.db.commerce.JooqRiderProfileRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandListingRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSecondhandOrderRepository;
import com.feige.v2.infrastructure.db.commerce.JooqSettlementCommandQueue;
import com.feige.v2.infrastructure.db.commerce.JooqStateMoveAudit;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.testutil.V2TestSchemas;

/**
 * 跑腿订单「中止派生退款 → 后台重复审核 → 渠道回执」真库用例（P0-F 的跑腿侧，V27）。
 *
 * <p>这条链在跑本轮之前<b>一条真库用例都没有</b>：领域用例全在 {@code CommerceFakes} 内存替身上，
 * 而 {@code pending_refund_ticket} 恰好是要靠 CAS 整列重写才能成立的事实——内存替身里"写进去"
 * 与"读回来"是同一份对象，压根不会暴露漏绑列、漏投影、被上一版覆盖这三类错。
 * 所以本类的重心不是退款语义（单位用例已经钉死），而是<b>这一列真的进了库、真的随每次 CAS 走</b>。
 *
 * <p>与二手同一口径：{@code commerce_settlement_command} 目前只有写入方没有消费方，
 * 命令停在 {@code PENDING} 是缺陷现场留档，不是设计意图（见 {@code SecondhandArbitrationSettlementIT}
 * 类注释与 §15.1）。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("跑腿中止退款在途工单（真库 V27 往返）")
class ErrandRefundTicketIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long TENANT = 9502L;
    private static final byte[] CIPHER_KEY = "feige-errand-refund-aes-key-0001".getBytes();  // 32 字节
    private static final Money FEE = Money.ofCnyMinor(1_200L);

    private static JdbcTemplate jdbc;
    private static ErrandApplicationService errands;
    private static PublicId escrowAccount;

    @BeforeAll
    static void wireAgainstRealDatabase() {
        DataSource pooled = V2TestSchemas.pooledDataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(pooled)).as("Flyway 必须真的跑过（含 V27）").isPositive();
        jdbc = new JdbcTemplate(pooled);
        org.jooq.impl.DefaultConfiguration configuration = new org.jooq.impl.DefaultConfiguration();
        configuration.setConnectionProvider(new org.jooq.impl.DataSourceConnectionProvider(pooled));
        configuration.setTransactionProvider(new org.jooq.impl.ThreadLocalTransactionProvider(
                configuration.connectionProvider()));
        configuration.set(SQLDialect.MYSQL);
        var dsl = DSL.using(configuration);
        TimeProvider time = TimeProvider.system();
        var cipher = new AesGcmCipher(CIPHER_KEY);
        errands = CommerceConfiguration.productionDefaults(PublicId.random()).compose(
                new CommerceConfiguration.PortBundle(new JooqSecondhandOrderRepository(dsl, cipher),
                        new JooqSecondhandListingRepository(dsl, cipher), new JooqErrandOrderRepository(dsl),
                        new JooqReservationRepository(dsl, time, Duration.ofMinutes(15)),
                        new JooqSettlementCommandQueue(dsl, time), new JooqPaymentQuery(dsl),
                        new JooqRiderEligibility(dsl, time, 10_000, 5), new JooqRiderProfileRepository(dsl),
                        new JooqRiderDocumentRepository(dsl), new JooqCommerceNotifier(dsl, cipher),
                        new JooqIdempotentCommandRepository(dsl), event -> {
                        }, new JooqStateMoveAudit(dsl), new JooqOrderNumberAllocator(dsl, time), time),
                new JooqUnitOfWork(dsl)).errands();
        escrowAccount = seedAccount("PLATFORM_ESCROW", PublicId.random());
    }

    @Test
    @DisplayName("取消派生的退款在途工单必须真的落库；后台换个工单号再审一次只多出一条被拒的调用")
    void abortRegistersTicketInRealTableAndRepeatApprovalQueuesNoSecondCommand() {
        PublicId publisher = PublicId.random();
        PublicId payer = seedAccount("USER_WALLET", publisher);
        PublicId order = seedPaidErrand(publisher, payer);

        ErrandOrder cancelled = errands.cancel(new CancelErrand(TENANT, order, null, "临时不寄了", "trace-cancel"),
                party(publisher));
        PublicId ticket = cancelled.pendingRefundTicket();
        assertThat(cancelled.paymentState()).isEqualTo(PaymentState.REFUND_REQUESTED);
        assertThat(ticket).as("退款在取消这一步出生，必须带回一张登记过的工单").isNotNull();
        assertThat(pendingTicketOf(order)).as("取消那一次 CAS 必须把工单写进 V27 那一列")
                .containsExactly(bytes(ticket));
        assertThat(commandRow(order)).extracting("kind", "amount_minor", "state")
                .containsExactly("ESCROW_REFUND", 1_200L, "PENDING");

        // 后台"强制退款"再点一次，审批引用与工单号都是新的：这就是本轮之前的第二次出账路径。
        assertThatThrownBy(() -> errands.approveRefund(new ApproveRefund(TENANT, order, PublicId.random(),
                FEE, "APPROVAL-AGAIN", "管理员再退一次", "trace-approve-2"), admin()))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.TRADE_STATE_TRANSITION_DENIED));
        assertThat(commandRows(order)).as("被拒的审核不得在真表里留下第二条命令").isEqualTo(1);
        assertThat(pendingTicketOf(order)).as("被拒的审核不得改写已登记的工单").containsExactly(bytes(ticket));

        // 同工单号重放＝崩溃窗口的人工补投：幂等键相同 ⇒ 队列判重，不新增命令行。
        errands.approveRefund(new ApproveRefund(TENANT, order, ticket, FEE, "APPROVAL-REPLAY", "补投同一条",
                "trace-approve-replay"), admin());
        assertThat(commandRows(order)).isEqualTo(1);

        // 对不上号的回执进不来；对上才落地并清空那一列。
        assertThatThrownBy(() -> errands.confirmRefund(new RefundReceipt(TENANT, order, PublicId.random(),
                FEE, "msg-wrong", "trace-receipt-wrong")))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.TRADE_STATE_TRANSITION_DENIED));
        ErrandOrder refunded = errands.confirmRefund(new RefundReceipt(TENANT, order, ticket, FEE,
                "msg-right", "trace-receipt"));
        assertThat(refunded.paymentState()).isEqualTo(PaymentState.REFUNDED_FULL);
        assertThat(pendingTicketOf(order)).as("回执落地即在真表里释放在途工单").isNull();
        assertThat(orderRow(order)).containsEntry("refunded_minor", 1_200L)
                .containsEntry("payment_state", "REFUNDED_FULL");
        assertThat(commandRows(order)).as("回执不新增命令行，只消费在途那一条").isEqualTo(1);
        assertThat(moveActions(order)).contains("errand.cancel", "errand.refund-receipt");
    }

    // ------------------------------------------------------------------ 造数与读回

    private static ActiveTenant party(PublicId actorId) {
        return new ActiveTenant(actorId, TENANT, TENANT,
                ActorRole.STUDENT, 1L, Set.of());
    }

    private static ActiveTenant admin() {
        return new ActiveTenant(PublicId.random(), TENANT, TENANT,
                ActorRole.PLATFORM_ADMIN, 1L, Set.of());
    }

    /** 种一张"已付款、无人接单、资金在担保户"的跑腿单——中止退款的起点。 */
    private static PublicId seedPaidErrand(PublicId publisher, PublicId payer) {
        PublicId id = PublicId.random();
        Instant now = Instant.now();
        jdbc.update("INSERT INTO errand_order (id, tenant_id, order_no, requester_id, rider_id, campus_id,"
                + " required_rider_tier, distance_meters, service_window_start, service_window_end,"
                + " service_type, fee_minor, paid_minor, refunded_minor, payer_account_id, holding_account_id,"
                + " currency, rider_income_minor, pickup_point, deliver_to_point,"
                + " order_state, payment_state, settlement_state, paid_at, version, created_at, updated_at)"
                + " VALUES (?, ?, ?, ?, NULL, ?, 1, 800, ?, ?, 'DELIVERY', ?, ?, 0, ?, ?, 'CNY', NULL,"
                + " '东门菜鸟驿站', '17 号楼 502', 'PAID', 'PAID', 'NOT_SETTLED', ?, 1, ?, ?)",
                bytes(id), TENANT, "it-" + id.value().substring(0, 12), bytes(publisher),
                bytes(PublicId.random()), utc(now.plusSeconds(60)), utc(now.plusSeconds(3600)),
                FEE.minor(), FEE.minor(), bytes(payer), bytes(escrowAccount), utc(now), utc(now), utc(now));
        return id;
    }

    private static PublicId seedAccount(String kind, PublicId owner) {
        PublicId accountId = PublicId.random();
        jdbc.update("INSERT INTO ledger_account (id, tenant_id, kind, owner_id, currency, balance_minor,"
                + " frozen_minor, version, frozen, account_nature, opened_at)"
                + " VALUES (?, ?, ?, ?, 'CNY', 0, 0, 1, 0, 'LIABILITY', ?)",
                bytes(accountId), TENANT, kind, bytes(owner), utc(Instant.now()));
        return accountId;
    }

    private Map<String, Object> orderRow(PublicId orderId) {
        return jdbc.queryForMap("SELECT order_state, payment_state, settlement_state, refunded_minor, version"
                + " FROM errand_order WHERE id = ?", bytes(orderId));
    }

    /** 工单列单独读：byte[] 进 {@code containsEntry} 会按引用相等判，永远不命中。 */
    private static byte[] pendingTicketOf(PublicId orderId) {
        return jdbc.queryForObject("SELECT pending_refund_ticket FROM errand_order WHERE id = ?",
                byte[].class, bytes(orderId));
    }

    private List<Map<String, Object>> commandRowsOf(PublicId orderId) {
        return jdbc.queryForList("SELECT business_event_id, kind, amount_minor, state, tenant_id"
                + " FROM commerce_settlement_command WHERE aggregate_id = ? ORDER BY requested_at",
                bytes(orderId));
    }

    private Map<String, Object> commandRow(PublicId orderId) {
        List<Map<String, Object>> rows = commandRowsOf(orderId);
        assertThat(rows).as("至少投递了一条结算命令").isNotEmpty();
        return rows.get(0);
    }

    private int commandRows(PublicId orderId) {
        return commandRowsOf(orderId).size();
    }

    private List<String> moveActions(PublicId orderId) {
        return jdbc.queryForList("SELECT action FROM trade_order_move WHERE aggregate_id = ? ORDER BY id",
                String.class, bytes(orderId));
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static byte[] bytes(PublicId id) {
        return com.feige.v2.infrastructure.db.UuidBytes.toBytes(id.uuid());
    }
}
