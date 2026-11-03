package com.feige.v2.money;

import static com.feige.v2.money.support.MoneyWorld.MERCHANT;
import static com.feige.v2.money.support.MoneyWorld.TENANT;
import static com.feige.v2.money.support.MoneyWorld.cny;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.money.application.LedgerApplicationService;
import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.application.ReconciliationApplicationService;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.ledger.LedgerSourceType;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.PaymentState;
import com.feige.v2.money.domain.reconciliation.CompensationCase;
import com.feige.v2.money.domain.reconciliation.CompensationKind;
import com.feige.v2.money.domain.reconciliation.ReconciliationDifference;
import com.feige.v2.money.port.ReconciliationPort;
import com.feige.v2.money.support.MoneyWorld;

/**
 * 四方对账测试：订单 / 账本 / 钱包投影 / 渠道账单的差异只进补偿工单，绝不自动抹平余额。
 */
@DisplayName("四方对账与补偿")
class ReconciliationTest {

    private static final LocalDate STATEMENT_DATE = MoneyWorld.START.atZone(java.time.ZoneOffset.UTC).toLocalDate();

    private final MoneyWorld world = new MoneyWorld();
    private final PublicId buyer = PublicId.random();

    @Test
    @DisplayName("四方一致的订单不产生差异，也不开工单")
    void consistentOrderReconcilesClean() {
        PublicId wallet = world.userWallet(TENANT, buyer).accountId();
        PaymentOrder order = world.paidTopUp(buyer, wallet, 5_000);
        addStatementLine(order, order.channelTransactionId(), cny(5_000), true);

        ReconciliationApplicationService.ReconciliationReport report =
                world.reconciliation.reconcilePaymentOrder(order.orderId(), STATEMENT_DATE, true);

        assertThat(report.clean()).isTrue();
        assertThat(world.caseStore.all()).isEmpty();
        assertThat(world.events.of(EventKind.LEDGER_COMPENSATION_REQUIRED)).isEmpty();
        assertThat(world.auditTrail.contains("RECONCILIATION_RUN")).isTrue();
    }

    @Test
    @DisplayName("订单已收款但账本无分录：开工单，余额一分不动")
    void missingLedgerEntryOpensCaseWithoutTouchingBalances() {
        PublicId wallet = world.userWallet(TENANT, buyer).accountId();
        // 直接推进订单状态（模拟进程在"状态写成功"与"账本落账"之间崩溃）：故意绕开正常落账路径。
        PaymentOrder created = world.createOrder(buyer, wallet, wallet, 700);
        PaymentOrder authorized = world.orderStore.save(created.authorized("CH-TX-CRASH", world.time.now()),
                created.expectedVersion());
        world.orderStore.save(authorized.paid("CH-TX-CRASH", world.time.now()), authorized.expectedVersion());
        addStatementLine(world.orderStore.requireById(created.orderId()), "CH-TX-CRASH", cny(700), true);

        Money walletBefore = world.available(wallet);
        int entriesBefore = world.ledgerStore.entryCount();
        ReconciliationApplicationService.ReconciliationReport report =
                world.reconciliation.reconcilePaymentOrder(created.orderId(), STATEMENT_DATE, true);

        assertThat(report.differences()).extracting(ReconciliationDifference::kind)
                .contains(ReconciliationDifference.Kind.LEDGER_ENTRY_MISSING,
                        ReconciliationDifference.Kind.LEDGER_AMOUNT_MISMATCH);
        assertThat(world.available(wallet)).isEqualTo(walletBefore);
        assertThat(world.ledgerStore.entryCount()).isEqualTo(entriesBefore);
        // 同一差异主体的多条差异共用一张工单：重复开单会淹没人工队列。
        assertThat(world.caseStore.all()).hasSize(1);
        assertThat(world.caseStore.all()).allMatch(CompensationCase::isOpen);
        assertThat(world.events.of(EventKind.LEDGER_COMPENSATION_REQUIRED)).hasSize(1);
        assertThatThrownBy(() -> world.reconciliation.requireClean(report))
                .as("差异未清零前，发布门禁必须把这次对账判为不通过")
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.RECONCILIATION_DIFFERENCE);
    }

    @Test
    @DisplayName("钱包投影漂移被识别为差异，且对账不会反向覆盖余额")
    void walletDriftIsReportedNotSilentlyFixed() {
        PublicId wallet = world.userWallet(TENANT, buyer).accountId();
        PaymentOrder order = world.paidTopUp(buyer, wallet, 1_000);
        addStatementLine(order, order.channelTransactionId(), cny(1_000), true);
        // 人为改坏读模型（真实事故形态：有人直接 UPDATE 了余额表）
        var tampered = world.walletStore.require(wallet)
                .applyProjection(cny(300), Money.ofMinor(0L, "CNY"), "tampered-by-operator", world.time.now(),
                        ErrorCode.LEDGER_INSUFFICIENT_BALANCE);
        world.walletStore.save(tampered, world.walletStore.require(wallet).version());

        ReconciliationApplicationService.ReconciliationReport report =
                world.reconciliation.reconcilePaymentOrder(order.orderId(), STATEMENT_DATE, true);

        assertThat(report.differences()).extracting(ReconciliationDifference::kind)
                .containsExactly(ReconciliationDifference.Kind.WALLET_PROJECTION_DRIFT);
        // 关键断言：对账只报告，不改账——漂移金额仍在，等人工裁决。
        assertThat(world.available(wallet)).isEqualTo(cny(1_300));
        assertThat(world.derived(wallet).available()).isEqualTo(cny(1_000));
        assertThat(world.ledgerStore.entries())
                .filteredOn(entry -> entry.sourceType() != LedgerSourceType.OPENING).hasSize(2);
        assertThat(world.caseStore.findByDedupeKey(CompensationKind.LEDGER_BALANCE_DRIFT, order.orderId()))
                .isPresent();
    }

    @Test
    @DisplayName("渠道账单显示收款但本地已过期关单：判为差异并开补偿工单")
    void channelPaidButLocalClosedIsDifference() {
        PublicId wallet = world.userWallet(TENANT, buyer).accountId();
        PaymentOrder order = world.createOrder(buyer, wallet, wallet, 2_000);
        world.payments.invokeChannelCreate(order.orderId());
        world.time.advance(Duration.ofMinutes(31));
        world.payments.closeExpiredPayment(order.orderId());
        // 渠道账单里这笔钱确实收到了（回调没送到本地）
        addStatementLine(order, "CH-TX-LATE", cny(2_000), true);

        ReconciliationApplicationService.ReconciliationReport report =
                world.reconciliation.reconcilePaymentOrder(order.orderId(), STATEMENT_DATE, true);

        assertThat(report.differences()).extracting(ReconciliationDifference::kind)
                .contains(ReconciliationDifference.Kind.CHANNEL_PAID_LOCAL_NOT_PAID);
        assertThat(world.caseStore.findByDedupeKey(CompensationKind.LATE_CALLBACK_AFTER_CLOSE, order.orderId()))
                .isPresent();
        assertThat(world.available(wallet)).isEqualTo(cny(0));
        assertThat(world.payments.requireOrder(order.orderId()).state()).isEqualTo(PaymentState.CLOSED);
    }

    @Test
    @DisplayName("账单未导入时不据渠道侧下结论")
    void missingStatementDoesNotCreateChannelDifferences() {
        PublicId wallet = world.userWallet(TENANT, buyer).accountId();
        PaymentOrder order = world.paidTopUp(buyer, wallet, 400);

        ReconciliationApplicationService.ReconciliationReport report =
                world.reconciliation.reconcilePaymentOrder(order.orderId(), STATEMENT_DATE, false);

        assertThat(report.differences()).isEmpty();
        assertThat(report.statementConsidered()).isFalse();
    }

    @Test
    @DisplayName("人工修正只能走红冲分录；结单本身不动余额")
    void correctionGoesThroughReversalOnly() {
        PublicId wallet = world.userWallet(TENANT, buyer).accountId();
        PaymentOrder order = world.paidTopUp(buyer, wallet, 900);
        CompensationCase opening = CompensationCase.open(world.ids.next(), TENANT,
                CompensationKind.RECONCILIATION_DIFFERENCE, "payment_order", order.orderId(), cny(900),
                "人工确认重复收款，需红冲", buyer, order.traceId(), world.time.now());
        PublicId caseId = world.caseStore.openIfAbsent(opening).caseId();
        PublicId reviewer = PublicId.random();

        // 结单只是结论：余额一分不动
        CompensationCase resolved = world.reconciliation.resolveCase(caseId, reviewer, true, "确认红冲", 0L);
        assertThat(resolved.state()).isEqualTo(CompensationCase.State.RESOLVED);
        assertThat(world.available(wallet)).isEqualTo(cny(900));
        // 已终结的工单不能再作为修正依据
        assertThatThrownBy(() -> world.reconciliation.reverseAsCompensation(order.captureBusinessEventId(),
                order.captureBusinessEventId() + ":manual-reversal", caseId, reviewer, "红冲"))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.CONFLICT);

        CompensationCase second = CompensationCase.open(world.ids.next(), TENANT,
                CompensationKind.LEDGER_DUPLICATE_CAPTURE, "payment_order", order.orderId(), cny(900),
                "另一笔需红冲", buyer, order.traceId(), world.time.now());
        PublicId freshCaseId = world.caseStore.openIfAbsent(second).caseId();
        LedgerApplicationService.PostResult reversed = world.reconciliation.reverseAsCompensation(
                order.captureBusinessEventId(), order.captureBusinessEventId() + ":manual-reversal", freshCaseId,
                reviewer, "红冲重复收款");

        assertThat(reversed.appliedNow()).isTrue();
        assertThat(world.available(wallet)).isEqualTo(cny(0));
        assertThat(world.ledgerBalance(world.cash(TENANT).accountId(), LedgerBalanceSlot.AVAILABLE)).isEqualTo(cny(0));
        // 原分录仍在账本里，只是多了反向分录
        assertThat(world.ledgerStore.findByBusinessEvent(order.captureBusinessEventId())).hasSize(2);
        assertThat(world.ledgerStore.entries()).hasSize(4);
        assertThat(world.derived(wallet).chainBroken()).isFalse();
        assertThat(world.caseStore.all()).hasSize(2);
        assertThat(world.auditTrail.contains("COMPENSATION_REVERSAL_POSTED")).isTrue();
        // P0-05：红冲成功即关闭工单，同一工单不能再次作为修正依据
        assertThat(world.caseStore.requireById(freshCaseId).state()).isEqualTo(CompensationCase.State.RESOLVED);
        assertThatThrownBy(() -> world.reconciliation.reverseAsCompensation(
                order.captureBusinessEventId(), order.captureBusinessEventId() + ":manual-reversal-2", freshCaseId,
                reviewer, "重复使用同一工单"))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("P0-05：跨校红冲被拒——原分录租户必须等于工单租户")
    void crossTenantReversalIsRejected() {
        PublicId wallet = world.userWallet(TENANT, buyer).accountId();
        PaymentOrder order = world.paidTopUp(buyer, wallet, 900);
        long otherTenant = TENANT + 1;
        CompensationCase foreign = CompensationCase.open(world.ids.next(), otherTenant,
                CompensationKind.RECONCILIATION_DIFFERENCE, "payment_order", order.orderId(), cny(900),
                "他校工单不得冲本校账", buyer, order.traceId(), world.time.now());
        PublicId foreignCaseId = world.caseStore.openIfAbsent(foreign).caseId();

        assertThatThrownBy(() -> world.reconciliation.reverseAsCompensation(
                order.captureBusinessEventId(), order.captureBusinessEventId() + ":cross-tenant-reversal",
                foreignCaseId, PublicId.random(), "跨校红冲"))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.TENANT_MISMATCH);

        // 账本没有新增红冲分录，工单仍在 OPEN
        assertThat(world.ledgerStore.findByBusinessEvent(order.captureBusinessEventId())).hasSize(2);
        assertThat(world.caseStore.requireById(foreignCaseId).state()).isEqualTo(CompensationCase.State.OPEN);
    }

    @Test
    @DisplayName("P0-05：原事件不属于工单差异主体时拒绝——拿到别的 businessEventId 也冲不了")
    void reversalWithUnrelatedBusinessEventIsRejected() {
        PublicId wallet = world.userWallet(TENANT, buyer).accountId();
        PaymentOrder order = world.paidTopUp(buyer, wallet, 900);
        CompensationCase unrelated = CompensationCase.open(world.ids.next(), TENANT,
                CompensationKind.RECONCILIATION_DIFFERENCE, "payment_order", world.ids.next(), cny(900),
                "工单主体不是这笔订单", buyer, order.traceId(), world.time.now());
        PublicId caseId = world.caseStore.openIfAbsent(unrelated).caseId();

        assertThatThrownBy(() -> world.reconciliation.reverseAsCompensation(
                order.captureBusinessEventId(), order.captureBusinessEventId() + ":unrelated-reversal",
                caseId, PublicId.random(), "无关事件红冲"))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.CONFLICT);

        assertThat(world.ledgerStore.findByBusinessEvent(order.captureBusinessEventId())).hasSize(2);
        assertThat(world.caseStore.requireById(caseId).state()).isEqualTo(CompensationCase.State.OPEN);
    }

    @Test
    @DisplayName("差异未清零时门禁不通过，但数据保持原样")
    void requireCleanBlocksReleaseGate() {
        PublicId wallet = world.userWallet(TENANT, buyer).accountId();
        PaymentOrder created = world.createOrder(buyer, wallet, wallet, 300);
        PaymentOrder authorized = world.orderStore.save(created.authorized("CH-TX-GATE", world.time.now()),
                created.expectedVersion());
        world.orderStore.save(authorized.paid("CH-TX-GATE", world.time.now()), authorized.expectedVersion());
        ReconciliationApplicationService.ReconciliationReport report =
                world.reconciliation.reconcilePaymentOrder(created.orderId(), STATEMENT_DATE, false);

        assertThat(report.clean()).isFalse();
        assertThatThrownBy(() -> world.reconciliation.requireClean(report))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.RECONCILIATION_DIFFERENCE);
        assertThat(world.available(wallet)).isEqualTo(cny(0));
        assertThat(world.ledgerStore.entryCount()).isZero();
    }

    @Test
    @DisplayName("收款 + 担保放款的四方口径一致：对账通过，两侧余额都来自分录")
    void settlementAcrossFourSidesStaysClean() {
        PublicId buyerWallet = world.userWallet(TENANT, buyer).accountId();
        PublicId seller = PublicId.random();
        PublicId sellerWallet = world.userWallet(TENANT, seller).accountId();
        PaymentOrder order = world.escrowOrder(buyer, buyerWallet, 1_000);
        world.payments.invokeChannelCreate(order.orderId());
        world.confirmPaid(order);
        PublicId tradeOrder = world.ids.next();
        world.settlements.settle(world.settlement(com.feige.v2.contracts.money.SettlementCommand.SettlementKind
                        .ESCROW_RELEASE, tradeOrder, world.escrow(TENANT).accountId(), sellerWallet, cny(1_000),
                tradeOrder + ":ESCROW_RELEASE"), PublicId.random());
        PaymentOrder paid = world.payments.requireOrder(order.orderId());
        addStatementLine(paid, paid.channelTransactionId(), cny(1_000), true);

        ReconciliationApplicationService.ReconciliationReport report =
                world.reconciliation.reconcilePaymentOrder(order.orderId(), STATEMENT_DATE, true);

        assertThat(report.differences()).isEmpty();
        assertThat(world.available(sellerWallet)).isEqualTo(cny(1_000));
        assertThat(world.derived(sellerWallet).available()).isEqualTo(cny(1_000));
        assertThat(world.ledgerBalance(world.escrow(TENANT).accountId(), LedgerBalanceSlot.AVAILABLE)).isEqualTo(cny(0));
    }

    @Test
    @DisplayName("P0-05：红冲候选只取工单差异主体在本校账本里的真实事件；跨校工单 404")
    void originalEventsAreScopedToCaseSubjectAndTenant() {
        PublicId wallet = world.userWallet(TENANT, buyer).accountId();
        PaymentOrder order = world.paidTopUp(buyer, wallet, 900);
        CompensationCase subjectCase = CompensationCase.open(world.ids.next(), TENANT,
                CompensationKind.RECONCILIATION_DIFFERENCE, "payment_order", order.orderId(), cny(900),
                "候选事件", buyer, order.traceId(), world.time.now());
        PublicId caseId = world.caseStore.openIfAbsent(subjectCase).caseId();

        assertThat(world.reconciliation.originalEventsOfCase(TENANT, caseId))
                .extracting(entry -> entry.businessEventId())
                .containsOnly(order.captureBusinessEventId());
        assertThatThrownBy(() -> world.reconciliation.originalEventsOfCase(TENANT + 1, caseId))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);

        // 已终态工单不再提供候选（不能再被红冲）
        world.reconciliation.resolveCase(caseId, PublicId.random(), true, "结单", 0L);
        assertThatThrownBy(() -> world.reconciliation.originalEventsOfCase(TENANT, caseId))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }

    private void addStatementLine(PaymentOrder order, String channelTransactionId, Money amount, boolean paid) {
        world.books.add(new ReconciliationPort.ChannelStatementLine(PaymentChannel.WECHAT, MERCHANT, STATEMENT_DATE,
                order.orderId(), channelTransactionId, amount, paid, world.time.now()));
    }
}
