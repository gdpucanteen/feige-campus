package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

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

import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.application.TradeApplicationService.ApproveRefund;
import com.feige.v2.commerce.application.TradeApplicationService.ConfirmReceipt;
import com.feige.v2.commerce.application.TradeApplicationService.ExecuteArbitration;
import com.feige.v2.commerce.application.TradeApplicationService.FileArbitration;
import com.feige.v2.commerce.application.TradeApplicationService.RefundReceipt;
import com.feige.v2.commerce.application.TradeApplicationService.ReleaseEscrow;
import com.feige.v2.commerce.application.TradeApplicationService.RequestRefund;
import com.feige.v2.commerce.application.TradeApplicationService.RuleArbitration;
import com.feige.v2.commerce.application.TradeApplicationService.ScanQuery;
import com.feige.v2.commerce.application.TradeApplicationService.TimeoutKind;
import com.feige.v2.commerce.application.TradeApplicationService.TimeoutTask;
import com.feige.v2.commerce.application.TradeApplicationService.SettlementReceipt;
import com.feige.v2.commerce.application.TradeApplicationService.ShipOrder;
import com.feige.v2.commerce.config.CommerceConfiguration;
import com.feige.v2.commerce.application.SettlementSubmission;
import com.feige.v2.commerce.domain.support.ArbitrationCase;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.support.SettlementState;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.testutil.V2TestSchemas;

/**
 * 二手订单「退款 → 仲裁 → 强制完成 → 放款」全链路真库用例（W2-5）。
 *
 * <p>这条链此前只在内存替身上跑过（{@code SecondhandStateMachineTest} 13 例用 {@code CommerceFakes}），
 * 而它恰好是最需要真库的一段：五个状态轴在同一条 CAS 上推进、仲裁案列表要过 AES 密文列、
 * 结算命令要落 {@code commerce_settlement_command} 的唯一键、每一步都要在 {@code trade_order_move}
 * 留下审计。任何一处列/绑定/约束与领域契约不一致，内存替身都不会响。
 *
 * <p><b>覆盖边界（P3-34 订正）</b>：本用例只装配<b>交易侧 + 资金边界（命令投递）</b>，
 * <b>刻意不装配 {@code CommerceSettlementWorker}</b>（既不装资金账本也不装命令消费者）——
 * 因此下面的用例断言命令停在 {@code PENDING} 是<b>本用例的装配边界</b>，不是"缺陷留档"。
 *
 * <p>原文（写于 worker 落地之前）称"{@code recordSettlementResult} 没有任何生产调用方、
 * 命令会永远停在 {@code PENDING}"——该判断在 {@code CommerceSettlementWorker} 落地后已失效：
 * 命令消费者现已存在并调用 {@code recordSettlementResult}，其消费与终态迁移由
 * {@code CommerceSettlementWorkerTest}（本模块 event 包）覆盖，命令的租约/状态断言另有
 * {@code JooqSettlementCommandQueueTest}。把 worker 装进本 IT 需连带引入整条 money 栈
 * （账本/账户/科目），与"真库验交易侧状态轴"的用例意图不同，故显式声明边界而不扩装配。
 * 取证与修法见 audit-evidence/w2/w2-5-settlement-loop.md。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("二手退款→仲裁→强制完成→放款（真库全链路）")
class SecondhandArbitrationSettlementIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long TENANT = 9501L;
    private static final byte[] CIPHER_KEY = "feige-secondhand-chain-aes-key-1".getBytes();  // 32 字节

    private static JdbcTemplate jdbc;
    private static TradeApplicationService trades;
    private static PublicId escrowAccount;

    @BeforeAll
    static void wireAgainstRealDatabase() {
        DataSource pooled = V2TestSchemas.pooledDataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(pooled)).as("Flyway 必须真的跑过").isPositive();
        jdbc = new JdbcTemplate(pooled);
        org.jooq.impl.DefaultConfiguration configuration = new org.jooq.impl.DefaultConfiguration();
        configuration.setConnectionProvider(new org.jooq.impl.DataSourceConnectionProvider(pooled));
        configuration.setTransactionProvider(new org.jooq.impl.ThreadLocalTransactionProvider(
                configuration.connectionProvider()));
        configuration.set(SQLDialect.MYSQL);
        var dsl = DSL.using(configuration);
        TimeProvider time = TimeProvider.system();
        var cipher = new AesGcmCipher(CIPHER_KEY);
        trades = CommerceConfiguration.productionDefaults(PublicId.random()).compose(
                V4CommercePortBundles.full(dsl, cipher, time, event -> {
                }),
                new JooqUnitOfWork(dsl)).trades();
        // 租户级担保持有账户：生产由资金侧开户（JooqPaymentQuery#escrowAccountOf 要求每租户恰好一行），
        // 这里直接种一行，订单的 holding_account_id 指向它——种成卖家钱包会让"钱在平台手上"这个事实失真。
        escrowAccount = seedAccount("PLATFORM_ESCROW", PublicId.random());
    }

    // ------------------------------------------------------------------ 用例

    @Test
    @DisplayName("已发货申请退款被拒→立案→裁决部分退款→执行：在途不得放款，回执落地后才按净额放款")
    void shippedOrderRefundsThroughArbitrationThenReleasesNetBalance() {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        PublicId order = seedPaidOrder(buyer, seller, 10_000L);
        trades.ship(new ShipOrder(TENANT, order, "SF", "SF-IT-001", null, null, "trace-ship"), party(seller));

        // 已发货之后"绕过担保直接退款"在领域层就无从表达：必须走仲裁。
        assertThatThrownBy(() -> trades.requestRefund(new RequestRefund(TENANT, order, PublicId.random(),
                Money.ofCnyMinor(10_000L), "不想要了", null, "trace-refund"), party(buyer)))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.TRADE_ALREADY_SHIPPED));
        assertThat(commandRows(order))
                .as("被拒的退款不得留下任何结算命令").isZero();

        PublicId caseId = trades.fileArbitration(new FileArbitration(TENANT, order, seller, "商品与描述不符",
                "trace-file"), party(buyer)).arbitrations().get(0).caseId();
        trades.ruleArbitration(new RuleArbitration(TENANT, order, caseId, ArbitrationCase.Ruling.REFUND_PARTIAL,
                Money.ofCnyMinor(3_000L), "APPROVAL-IT-1", "部分退款", "trace-rule"), admin());
        SettlementSubmission executed = trades.executeArbitration(new ExecuteArbitration(TENANT, order, caseId,
                "执行部分退款", "trace-execute"), admin()).orElseThrow();

        assertThat(executed.command().kind()).isEqualTo(com.feige.v2.contracts.money.SettlementCommand.SettlementKind.ESCROW_REFUND);
        assertThat(executed.command().businessEventId())
                .as("退款命令幂等键的命名空间是 <orderId>:ESCROW_REFUND:<ticketId>")
                .startsWith(order.value() + ":ESCROW_REFUND:");
        assertThat(commandRow(order))
                .extracting("kind", "amount_minor", "tenant_id")
                .containsExactly("ESCROW_REFUND", 3_000L, TENANT);

        // 重复执行裁决被拒（案号已封存），命令只有一条。
        assertThatThrownBy(() -> trades.executeArbitration(new ExecuteArbitration(TENANT, order, caseId,
                "再执行一次", "trace-execute-2"), admin()))
                .isInstanceOfSatisfying(V2Exception.class, ex -> assertThat(ex.errorCode())
                        .isEqualTo(ErrorCode.TRADE_STATE_TRANSITION_DENIED));
        assertThat(commandRows(order)).as("同一裁决重复执行不得投递第二条命令").isEqualTo(1);

        // 裁决的 3.00 还在途（refunded_minor 仍是 0）：买家确认收货把订单推进 RELEASE_READY，
        // 卖家此刻申请放款必须被拒——heldBalance() 只认已落账的退款，先放后退会让担保户两头出账。
        trades.confirmReceipt(new ConfirmReceipt(TENANT, order, null, "买家确认收货", "trace-receipt-inflight"),
                party(buyer));
        Long versionAfterReceipt = ((Number) orderRow(order).get("version")).longValue();
        assertThatThrownBy(() -> trades.releaseEscrow(new ReleaseEscrow(TENANT, order, null,
                "trace-release-inflight"), party(seller)))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.SETTLEMENT_NOT_ELIGIBLE));
        // escrow 已是 RELEASE_READY，那是上面那次 confirmReceipt 提交的事实；
        // 回滚的证据在结算轴与版本上：release() 全程在 unitOfWork 里，命令构建失败，
        // 它自己那次 requestEscrowRelease 的 CAS 推进必须一并抹掉，否则订单会停在"申请中"僵尸态。
        assertThat(orderRow(order)).as("回滚只抹掉失败这一笔，不牵连已提交的事实")
                .containsEntry("settlement_state", "NOT_SETTLED")
                .containsEntry("escrow_state", "RELEASE_READY")
                .containsEntry("version", versionAfterReceipt);
        assertThat(commandRows(order)).as("被拒的放款不留任何命令").isEqualTo(1);

        // 裁决退款走的是付款轴：命令回执（confirmRefund）落部分退款；
        // 结算轴对退款裁决**不动**（approveRuledRefund 原样透传 settlementState），
        // 所以这条链上不会出现 SETTLEMENT_REQUESTED——放款轴只属于 ESCROW_RELEASE。
        PublicId refundTicket = PublicId.parse(executed.command().businessEventId()
                .substring(executed.command().businessEventId().lastIndexOf(':') + 1));
        trades.confirmRefund(new RefundReceipt(TENANT, order, refundTicket, Money.ofCnyMinor(3_000L),
                "msg-arb-refund", "trace-refund-receipt"));
        SecondhandOrder settled = trades.findForActor(party(buyer), order);
        assertThat(settled.paymentState()).isEqualTo(PaymentState.REFUNDED_PARTIAL);
        assertThat(settled.settlementState()).isEqualTo(SettlementState.NOT_SETTLED);
        assertThat(orderRow(order)).containsEntry("refunded_minor", 3_000L)
                .containsEntry("settlement_state", "NOT_SETTLED");
        assertThat(moveActions(order)).as("每一步都要在状态迁移审计里留痕")
                .contains("secondhand.ship", "secondhand.arbitration-file", "secondhand.arbitration-rule",
                        "secondhand.arbitration-execute", "secondhand.refund-receipt");

        // 回执落地之后放款才成立，且基数是扣掉已退金额的净额：(10000 − 3000) × 98% = 6860 分。
        trades.releaseEscrow(new ReleaseEscrow(TENANT, order, null, "trace-release-after-refund"), party(seller));
        // 放款拆两条幂等命令：佣金腿（10000 − 6860 = 3140，担保户→平台收入）+ 放款腿。
        assertThat(commandRowsOf(order)).hasSize(3);
        assertThat(commandRowsOf(order)).filteredOn(row -> "SECONDHAND_PLATFORM_FEE".equals(row.get("kind")))
                .extracting("amount_minor", "state").as("佣金腿按回执落地后的持有余额扣净额：(10000 − 3000) − 6860 = 140")
                .containsExactly(tuple(140L, "PENDING"));
        assertThat(commandRowsOf(order)).filteredOn(row -> "ESCROW_RELEASE".equals(row.get("kind")))
                .extracting("amount_minor").as("放款按已落账退款之后的余额算，再扣 2% 佣金")
                .containsExactly(6_860L);
    }

    @Test
    @DisplayName("裁决放款＝强制完成：四根轴一次推进但不投递命令；命令要等卖家申请放款，金额是扣佣后净额")
    void ruledReleaseEscrowCompletesOrderAndQueuesOneCommand() {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        PublicId order = seedPaidOrder(buyer, seller, 8_800L);
        trades.ship(new ShipOrder(TENANT, order, "JD", "JD-IT-1", null, null, "trace-ship2"), party(seller));
        PublicId caseId = trades.fileArbitration(new FileArbitration(TENANT, order, buyer, "买家拒不收货",
                "trace-file2"), party(seller)).arbitrations().get(0).caseId();

        // 仲裁裁决与执行都是管理员动作：没有 administrative() 身份一律 ACCESS_DENIED。
        assertThatThrownBy(() -> trades.executeArbitration(new ExecuteArbitration(TENANT, order, caseId,
                "当事人自己执行", "trace-nope"), party(seller)))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));
        assertThat(orderRow(order)).as("被拒的执行不得改写订单").containsEntry("order_state", "SHIPPED");

        trades.ruleArbitration(new RuleArbitration(TENANT, order, caseId, ArbitrationCase.Ruling.RELEASE_ESCROW,
                null, "APPROVAL-IT-2", "裁决放款", "trace-rule2"), admin());
        trades.executeArbitration(new ExecuteArbitration(TENANT, order, caseId, "执行放款", "trace-execute2"),
                admin());

        Map<String, Object> row = orderRow(order);
        assertThat(row).containsEntry("order_state", "COMPLETED")
                .containsEntry("escrow_state", "RELEASE_READY")
                .containsEntry("settlement_state", "SETTLEMENT_REQUESTED");
        // 放款裁决只把订单推到"可放款"，投递命令是卖家申请放款（或 SETTLEMENT_SUBMIT 超时重投）的职责：
        // executeArbitration 对非退款裁决刻意不投命令，见 TradeApplicationService#executeArbitration。
        assertThat(commandRows(order)).as("裁决执行本身不投递放款命令").isZero();

        trades.releaseEscrow(new ReleaseEscrow(TENANT, order, null, "trace-release-after-ruling"), party(seller));
        // 8800 分 × (1 − 2% 佣金) = 8624 分：命令带的是净额，佣金留在担保户而不是凭空消失。
        // 放款拆两条幂等命令：佣金腿（8800 − 8624 = 176，担保户→平台收入）先入队，放款腿随后。
        assertThat(commandRowsOf(order)).extracting("kind", "amount_minor", "state")
                .as("本 IT 不装配 worker：命令停在投递即终态，是本用例的装配边界（消费后转终态见 CommerceSettlementWorkerTest）")
                .containsExactly(
                        tuple("SECONDHAND_PLATFORM_FEE", 176L, "PENDING"),
                        tuple("ESCROW_RELEASE", 8_624L, "PENDING"));
    }

    @Test
    @DisplayName("未发货申请退款→卖家审核通过→退款到账回执：订单落到全额退款，命令幂等键含 ticket")
    void preShipmentRefundClosesOnChannelReceipt() {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        PublicId order = seedPaidOrder(buyer, seller, 5_000L);
        PublicId ticket = PublicId.random();

        trades.requestRefund(new RequestRefund(TENANT, order, ticket, Money.ofCnyMinor(5_000L), "拍错", null,
                "trace-rr"), party(buyer));
        assertThat(orderRow(order)).containsEntry("order_state", "CANCELLED")
                .containsEntry("payment_state", "REFUND_REQUESTED");
        // 退款申请重复投递被拒：一次申请一次审核一次回执，任何一环重来都不能把资金事实推第二遍。
        assertThatThrownBy(() -> trades.requestRefund(new RequestRefund(TENANT, order, PublicId.random(),
                Money.ofCnyMinor(5_000L), "再来一次", null, "trace-rr2"), party(buyer)))
                .isInstanceOfSatisfying(V2Exception.class, ex -> assertThat(ex.errorCode())
                        .isEqualTo(ErrorCode.TRADE_STATE_TRANSITION_DENIED));

        SettlementSubmission approved = trades.approveRefund(new ApproveRefund(TENANT, order, ticket,
                Money.ofCnyMinor(5_000L), null, "同意退款", "trace-ar"), party(seller));
        assertThat(approved.command().businessEventId())
                .as("退款命令的幂等键带 ticket：同一订单的两笔退款申请互不覆盖")
                .isEqualTo(order.value() + ":ESCROW_REFUND:" + ticket.value());
        assertThat(commandRows(order)).isEqualTo(1);
        // 审核本身不改付款态——只有渠道回执才把订单落到"已退款"。
        assertThat(orderRow(order)).containsEntry("payment_state", "REFUND_REQUESTED");

        trades.confirmRefund(new RefundReceipt(TENANT, order, ticket, Money.ofCnyMinor(5_000L),
                "msg-refund-1", "trace-rcpt"));
        assertThat(orderRow(order)).containsEntry("payment_state", "REFUNDED_FULL")
                .containsEntry("refunded_minor", 5_000L);
        // 同一条消息重投必须只生效一次（幂等占有在库上兜底）。
        trades.confirmRefund(new RefundReceipt(TENANT, order, ticket, Money.ofCnyMinor(5_000L),
                "msg-refund-1", "trace-rcpt-2"));
        assertThat(orderRow(order)).containsEntry("refunded_minor", 5_000L);
    }

    @Test
    @DisplayName("真库：换个工单号重复审核不多出第二条退款命令——在途标记落在列里才拒得掉")
    void repeatApprovalUnderAnotherTicketQueuesNoSecondCommand() {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        PublicId order = seedPaidOrder(buyer, seller, 7_000L);
        PublicId ticket = PublicId.random();
        trades.requestRefund(new RequestRefund(TENANT, order, ticket, Money.ofCnyMinor(7_000L),
                "尺码不合", null, "trace-f-req"), party(buyer));
        trades.approveRefund(new ApproveRefund(TENANT, order, ticket, Money.ofCnyMinor(7_000L), null,
                "卖家同意", "trace-f-appr"), party(seller));
        assertThat(commandRows(order)).isEqualTo(1);

        // 每个命令都是独立事务、独立 load()：只有 pending_refund_ticket 真的落库并读得回来，
        // 第二次审核才拒得掉——内存态挡不住跨请求的重复出账（P0-A 那次的教训是同一条）。
        assertThatThrownBy(() -> trades.approveRefund(new ApproveRefund(TENANT, order, PublicId.random(),
                Money.ofCnyMinor(7_000L), null, "换个工单号再审一次", "trace-f-appr2"), party(seller)))
                .isInstanceOfSatisfying(V2Exception.class, ex -> assertThat(ex.errorCode())
                        .isEqualTo(ErrorCode.TRADE_STATE_TRANSITION_DENIED));
        assertThat(commandRows(order)).as("70.00 的担保资金不能被投两次：库里仍只有那一条退款命令")
                .isEqualTo(1);

        // 对不上号的回执也进不来；对上之后在途标记释放，回执才落得下来。
        assertThatThrownBy(() -> trades.confirmRefund(new RefundReceipt(TENANT, order, PublicId.random(),
                Money.ofCnyMinor(7_000L), "msg-f-wrong-ticket", "trace-f-rcpt-wrong")))
                .isInstanceOfSatisfying(V2Exception.class, ex -> assertThat(ex.errorCode())
                        .isEqualTo(ErrorCode.TRADE_STATE_TRANSITION_DENIED));
        trades.confirmRefund(new RefundReceipt(TENANT, order, ticket, Money.ofCnyMinor(7_000L),
                "msg-f-right-ticket", "trace-f-rcpt"));
        assertThat(orderRow(order)).containsEntry("payment_state", "REFUNDED_FULL")
                .containsEntry("refunded_minor", 7_000L);
    }

    @Test
    @DisplayName("买家确认收货→申请放款：命令一笔；管理员无审批引用的强制确认被拒")
    void buyerReceiptThenEscrowRelease() {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        PublicId order = seedPaidOrder(buyer, seller, 6_400L);
        trades.ship(new ShipOrder(TENANT, order, "YT", "YT-IT-1", null, null, "trace-ship3"), party(seller));

        assertThatThrownBy(() -> trades.confirmReceipt(new ConfirmReceipt(TENANT, order, null, "管理员代确认",
                "trace-force"), admin()))
                .as("强制确认收货必须留审批引用，否则与普通买家确认无从区分")
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL));
        // 当事人之外的学生也不能替别人确认收货。
        assertThatThrownBy(() -> trades.confirmReceipt(new ConfirmReceipt(TENANT, order, null, "路人确认",
                "trace-stranger"), party(PublicId.random())))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));

        trades.confirmReceipt(new ConfirmReceipt(TENANT, order, null, "收到货了", "trace-receipt-ok"), party(buyer));
        assertThat(orderRow(order)).containsEntry("order_state", "COMPLETED")
                .containsEntry("escrow_state", "RELEASE_READY");

        SettlementSubmission released = trades.releaseEscrow(new ReleaseEscrow(TENANT, order, null, "trace-release"),
                party(seller));
        // 放款拆两条幂等命令：佣金腿（6400 − 6272 = 128）+ 放款腿；断言钉在放款腿那一条上。
        assertThat(commandRowsOf(order)).hasSize(2);
        assertThat(commandRowsOf(order)).filteredOn(row -> "ESCROW_RELEASE".equals(row.get("kind")))
                .extracting("business_event_id", "state")
                .as("本 IT 不装配 worker：命令停在投递即终态，是本用例的装配边界（消费后转终态见 CommerceSettlementWorkerTest）")
                .containsExactly(tuple(released.command().businessEventId(), "PENDING"));
        assertThat(trades.findForActor(party(seller), order).settlementState())
                .isEqualTo(SettlementState.SETTLEMENT_REQUESTED);

        // 重复申请放款：命令唯一键挡住重投，订单不会被推进两次（两条命令各只有一行）。
        SettlementSubmission again = trades.releaseEscrow(new ReleaseEscrow(TENANT, order, null, "trace-release-2"),
                party(seller));
        assertThat(again.outcome()).isEqualTo(com.feige.v2.commerce.port.SettlementCommandPort.Outcome.DUPLICATE);
        assertThat(commandRows(order)).isEqualTo(2);

        // 佣金腿与放款腿各一条回执：佣金未到时订单按新口径只能停在 SETTLEMENT_REQUESTED。
        String feeEventId = trades.findForActor(party(seller), order).secondhandPlatformFeeEventId();
        trades.recordSettlementResult(new SettlementReceipt(TENANT, order, feeEventId,
                true, "佣金已结算", "trace-receipt-fee"));
        trades.recordSettlementResult(new SettlementReceipt(TENANT, order, released.command().businessEventId(),
                true, "已放款", "trace-receipt-2", released.command().amount(), PublicId.random()));
        assertThat(orderRow(order)).containsEntry("settlement_state", "SETTLED")
                .containsEntry("escrow_state", "RELEASED");
    }

    @Test
    @DisplayName("已取消订单不得被裁决放款复活：执行被拒且不留资金命令，主流程轴 CANCELLED→COMPLETED 本身就是非法迁移")
    void cancelledOrderCannotBeRevivedByReleaseRuling() {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        PublicId order = seedPaidOrder(buyer, seller, 2_000L);
        PublicId ticket = PublicId.random();
        // 申请退款只在"一个字都没发出去"时成立：先把订单推到 CANCELLED + REFUND_REQUESTED。
        trades.requestRefund(new RequestRefund(TENANT, order, ticket, Money.ofCnyMinor(2_000L), "不想要", null,
                "trace-cancel"), party(buyer));

        PublicId caseId = trades.fileArbitration(new FileArbitration(TENANT, order, buyer, "卖家坚称应发货",
                "trace-file3"), party(seller)).arbitrations().get(0).caseId();
        trades.ruleArbitration(new RuleArbitration(TENANT, order, caseId, ArbitrationCase.Ruling.RELEASE_ESCROW,
                null, "APPROVAL-IT-3", "裁决放款", "trace-rule3"), admin());

        assertThatThrownBy(() -> trades.executeArbitration(new ExecuteArbitration(TENANT, order, caseId,
                "执行放款", "trace-execute3"), admin()))
                .as("未发货的订单没有担保持有资金可放：裁决写得进案卷，执行进不了状态机")
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.SETTLEMENT_NOT_ELIGIBLE));
        assertThat(orderRow(order)).containsEntry("order_state", "CANCELLED")
                .containsEntry("settlement_state", "NOT_SETTLED");
        assertThat(commandRows(order)).as("被状态机挡住的执行不得留下资金命令").isZero();
        // 就算上面那道"未发货"守卫被放宽，主流程轴也不允许把已取消订单复活成完成态。
        assertThat(TradeOrderState.CANCELLED.canMoveTo(TradeOrderState.COMPLETED))
                .as("CANCELLED 是终态：复活必须显式改动状态机并推翻本断言").isFalse();
    }

    @Test
    @DisplayName("P0-G 真库：裁决放款遇到在途退款时放款超时对真表干净跳过，退款回执落地后按净额放款")
    void settlementSubmitTimeoutYieldsToInFlightRefundAgainstRealTable() {
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        PublicId order = seedPaidOrder(buyer, seller, 10_000L);
        trades.ship(new ShipOrder(TENANT, order, "SF", "SF-IT-7", null, null, "trace-ship7"), party(seller));

        PublicId refundCase = trades.fileArbitration(new FileArbitration(TENANT, order, seller, "商品与描述不符",
                "trace-file7"), party(buyer)).arbitrations().get(0).caseId();
        trades.ruleArbitration(new RuleArbitration(TENANT, order, refundCase, ArbitrationCase.Ruling.REFUND_PARTIAL,
                Money.ofCnyMinor(3_000L), "APPROVAL-IT-7", "部分退款", "trace-rule7"), admin());
        trades.executeArbitration(new ExecuteArbitration(TENANT, order, refundCase, "执行部分退款", "trace-exec7"),
                admin()).orElseThrow();
        assertThat(pendingTicketOf(order)).as("在途退款工单必须真的写进 V26 那一列")
                .containsExactly(bytes(refundCase));

        // 第二条裁决把钱判给卖家：订单一步进入"申请放款"，而那 30.00 还在退回买家的路上。
        PublicId releaseCase = trades.fileArbitration(new FileArbitration(TENANT, order, buyer, "卖家主张放款",
                "trace-file7b"), party(seller)).arbitrations().get(1).caseId();
        trades.ruleArbitration(new RuleArbitration(TENANT, order, releaseCase, ArbitrationCase.Ruling.RELEASE_ESCROW,
                null, "APPROVAL-IT-7B", "裁决放款", "trace-rule7b"), admin());
        trades.executeArbitration(new ExecuteArbitration(TENANT, order, releaseCase, "执行放款裁决", "trace-exec7b"),
                admin());
        assertThat(orderRow(order)).containsEntry("order_state", "COMPLETED")
                .containsEntry("payment_state", "REFUND_REQUESTED")
                .containsEntry("settlement_state", "SETTLEMENT_REQUESTED");
        assertThat(pendingTicketOf(order)).as("放款裁决那次 CAS 不得抹掉在途工单")
                .containsExactly(bytes(refundCase));

        // 把完成时间推到放款重投窗口之外，让真表扫描确实把这条单捞出来（否则下面的"跳过"是同义反复）。
        jdbc.update("UPDATE secondhand_order SET completed_at = ? WHERE id = ?",
                utc(Instant.now().minus(Duration.ofMinutes(30))), bytes(order));
        List<TimeoutTask> due = trades.dueTimeouts(TimeoutKind.SETTLEMENT_SUBMIT, new ScanQuery(null, 50)).items();
        List<TimeoutTask> mine = due.stream().filter(task -> task.orderId().equals(order)).toList();
        assertThat(mine).as("真库扫描确实捞到了这条待放款单").hasSize(1);
        for (TimeoutTask task : mine) {
            assertThat(trades.applyTimeout(task, "trace-timeout7"))
                    .as("退款在途时放款命令必然被领域层拒：调度器这一轮必须是干净跳过而不是抛异常")
                    .isEmpty();
        }
        assertThat(commandRowsOf(order)).as("被跳过的放款不留任何命令")
                .filteredOn(row -> "ESCROW_RELEASE".equals(row.get("kind"))).isEmpty();

        // 退款回执落地 ⇒ V26 那一列被清空 ⇒ 同一个超时任务把扣佣后的净额放给卖家。
        trades.confirmRefund(new RefundReceipt(TENANT, order, refundCase, Money.ofCnyMinor(3_000L),
                "msg-refund7", "trace-refund7"));
        assertThat(pendingTicketOf(order)).as("回执落地即在库中释放在途工单").isNull();
        assertThat(orderRow(order)).containsEntry("refunded_minor", 3_000L);
        List<TimeoutTask> dueAgain = trades.dueTimeouts(TimeoutKind.SETTLEMENT_SUBMIT, new ScanQuery(null, 50))
                .items();
        List<TimeoutTask> mineAgain = dueAgain.stream().filter(task -> task.orderId().equals(order)).toList();
        assertThat(mineAgain).as("跳过不等于丢失：这条单仍在待放款扫描里").hasSize(1);
        assertThat(trades.applyTimeout(mineAgain.get(0), "trace-timeout7b")).isPresent();

        assertThat(commandRowsOf(order)).hasSize(3);
        assertThat(commandRowsOf(order)).filteredOn(row -> "SECONDHAND_PLATFORM_FEE".equals(row.get("kind")))
                .extracting("amount_minor", "state").as("佣金腿按回执落地后的持有余额扣净额")
                .containsExactly(tuple(140L, "PENDING"));
        assertThat(commandRowsOf(order)).filteredOn(row -> "ESCROW_RELEASE".equals(row.get("kind")))
                .extracting("amount_minor")
                .as("放款按已落账退款之后的余额算：(100.00 − 30.00) × 98% = 68.60")
                .containsExactly(6_860L);
        assertThat(orderRow(order)).containsEntry("payment_state", "REFUNDED_PARTIAL")
                .containsEntry("settlement_state", "SETTLEMENT_REQUESTED");
    }

    // ------------------------------------------------------------------ 造数与读回

    private static ActiveTenant party(PublicId actorId) {
        return new ActiveTenant(actorId, TENANT, TENANT, ActorRole.STUDENT, 1L, Set.of());
    }

    private static ActiveTenant admin() {
        return new ActiveTenant(PublicId.random(), TENANT, TENANT, ActorRole.PLATFORM_ADMIN, 1L, Set.of());
    }

    /**
     * 种一张"已付款、未发货、资金在担保户"的订单行——链路的起点。
     *
     * <p>读路径不借写路径（本类测的就是写路径），但起点行必须满足聚合重构不变量：
     * {@code payment_state=PAID} 是"已捕获资金态"，必须带实付金额与付款/持有账户，
     * 否则 {@code SecondhandOrder} 的不变量会在 map() 里当场拒绝。
     */
    private static PublicId seedPaidOrder(PublicId buyer, PublicId seller, long cents) {
        PublicId id = PublicId.random();
        Instant now = Instant.now();
        // 双方的钱包科目行：付款账户 = 买家钱包；放款入口还要按 (kind, owner, currency) 解析卖家
        // 的唯一收款账户（JooqPaymentQuery#settlementAccountOf），少一行就报"无法复核支付事实"。
        PublicId buyerWallet = seedAccount("USER_WALLET", buyer);
        seedAccount("USER_WALLET", seller);
        jdbc.update("INSERT INTO secondhand_order (id, tenant_id, order_no, listing_id, buyer_id, seller_id,"
                + " item_title, amount_minor, currency, paid_minor, refunded_minor, payer_account_id,"
                + " holding_account_id, order_state, payment_state, shipping_state, escrow_state,"
                + " settlement_state, paid_at, version, created_at, updated_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, '全链路商品', ?, 'CNY', ?, 0, ?, ?, 'PAID', 'PAID', 'NOT_SHIPPED',"
                + " 'HELD', 'NOT_SETTLED', ?, 1, ?, ?)",
                bytes(id), TENANT, "it-" + id.value().substring(0, 12), bytes(PublicId.random()), bytes(buyer),
                bytes(seller), cents, cents, bytes(buyerWallet), bytes(escrowAccount),
                utc(now), utc(now), utc(now));
        // V50 起，结算按订单创建时冻结的费用快照放款（TradeApplicationService#settleEscrow）。
        // 裸 SQL 播种绕过了 place() 的 freezeFees——这里按生产同源费率（默认 2% 卖家佣金，
        // 与下方断言 8624/6860 一致）冻结快照：买家付 cents（零买家服务费），
        // 卖家净得 cents × 98%。
        var feePolicy = new com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings.FeePolicy(
                0, 200, 0, 0);
        var fees = com.feige.v2.commerce.domain.policy.SecondhandFeeCalculator.calculate(
                com.feige.v2.kernel.money.Money.ofCnyMinor(cents), false, feePolicy);
        jdbc.update("INSERT INTO secondhand_fee_snapshot (tenant_id, order_id, item_minor, buyer_fee_minor,"
                + " seller_fee_minor, buyer_total_minor, seller_net_minor, platform_revenue_minor,"
                + " currency, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'CNY', ?)",
                TENANT, bytes(id), cents,
                fees.buyerServiceFee().minor(), fees.sellerCommission().minor(),
                fees.buyerTotal().minor(), fees.sellerNet().minor(), fees.platformRevenue().minor(),
                utc(now));
        return id;
    }

    /**
     * 开一个资金科目行并返回账户 ID：{@code uk_ledger_account(kind, owner_id, currency)} 要求
     * 同一 (kind, owner, CNY) 在库里恰好一行，多一行会让 {@code JooqPaymentQuery} 直接拒绝复核。
     */
    private static PublicId seedAccount(String kind, PublicId owner) {
        PublicId accountId = PublicId.random();
        jdbc.update("INSERT INTO ledger_account (id, tenant_id, kind, owner_id, currency, balance_minor,"
                + " frozen_minor, version, frozen, account_nature, opened_at)"
                + " VALUES (?, ?, ?, ?, 'CNY', 0, 0, 1, 0, 'LIABILITY', ?)",
                bytes(accountId), TENANT, kind, bytes(owner), utc(Instant.now()));
        return accountId;
    }

    private Map<String, Object> orderRow(PublicId orderId) {
        return jdbc.queryForMap("SELECT order_state, payment_state, shipping_state, escrow_state,"
                + " settlement_state, refunded_minor, version FROM secondhand_order WHERE id = ?", bytes(orderId));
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

    /** V26 那一列的原始字节：放款裁决的 CAS 会不会抹掉在途工单，只能从真表读回才算数。 */
    private static byte[] pendingTicketOf(PublicId orderId) {
        return jdbc.queryForObject("SELECT pending_refund_ticket FROM secondhand_order WHERE id = ?",
                byte[].class, bytes(orderId));
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static byte[] bytes(PublicId id) {
        return com.feige.v2.infrastructure.db.UuidBytes.toBytes(id.uuid());
    }
}
