package com.feige.v2.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.money.application.MoneyDurableJobWorker;
import com.feige.v2.money.application.RefundApplicationService;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.PaymentState;
import com.feige.v2.money.domain.payment.RefundState;
import com.feige.v2.money.port.DurableJobPort.DurableJob;
import com.feige.v2.money.port.DurableJobPort.Kind;
import com.feige.v2.money.port.PaymentGatewayPort;
import com.feige.v2.money.port.ReconciliationPort;
import com.feige.v2.money.support.MoneyWorld;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 资金任务执行器：领取→调用例→回填终态，这一段是"渠道调用只能发生在 worker 里"的另一半。
 *
 * <p>这里验的是<b>编排决策</b>（哪种返回值算结单、哪种要退避重投、没有出口的类型不许领）；
 * 租约与 SKIP LOCKED 的真语义在 jOOQ 适配器与真库 IT 里验，内存假件不重复证明数据库行为。
 */
@DisplayName("资金 durable job 执行器")
class MoneyDurableJobWorkerTest {

    private static final Duration LEASE = Duration.ofSeconds(60);
    private static final String WORKER = "money-job-test";

    private final MoneyWorld world = new MoneyWorld();
    private final MoneyDurableJobWorker worker = new MoneyDurableJobWorker(world.jobs, world.payments,
            world.refunds, world.statements, world.reconciliation, world.wallet, world.policy, world.time);

    @Test
    @DisplayName("每张新订单出生时就带关单任务：否则过期单永远停在 CREATED")
    void createOrderQueuesChannelCallAndClose() {
        PaymentOrder order = newTopUpOrder();

        assertThat(world.jobs.pending()).extracting(DurableJob::kind)
                .containsExactlyInAnyOrder(Kind.CHANNEL_CREATE_PAYMENT, Kind.CLOSE_EXPIRED_PAYMENT);
        // 关单排在过期之后，并留出一个 gatewayQueryDelay 的回调收敛窗口。
        DurableJob close = world.jobs.pending().stream()
                .filter(job -> job.kind() == Kind.CLOSE_EXPIRED_PAYMENT).findFirst().orElseThrow();
        assertThat(close.runAfter()).isEqualTo(order.expiresAt().plus(world.policy.gatewayQueryDelay()));
        assertThat(close.subjectId()).isEqualTo(order.orderId());
    }

    @Test
    @DisplayName("领取渠道下单任务：调用一次渠道、订单转 AUTHORIZED、任务结单且不会被再领")
    void drainsChannelCreatePayment() {
        PaymentOrder order = newTopUpOrder();

        MoneyDurableJobWorker.DrainOutcome outcome = worker.drain(Kind.CHANNEL_CREATE_PAYMENT, WORKER, 10, LEASE);

        assertThat(outcome.claimed()).isEqualTo(1);
        assertThat(outcome.succeeded()).isEqualTo(1);
        assertThat(world.gateway.createCalls()).isEqualTo(1);
        assertThat(world.payments.requireOrder(order.orderId()).state()).isEqualTo(PaymentState.AUTHORIZED);
        assertThat(worker.drain(Kind.CHANNEL_CREATE_PAYMENT, WORKER, 10, LEASE).claimed()).isZero();
    }

    @Test
    @DisplayName("渠道不可用：任务按线性退避排队重投，订单状态不动（渠道可能已成功，不能本地判失败）")
    void gatewayFailureRetriesWithBackoff() {
        PaymentOrder order = newTopUpOrder();
        world.gateway.failNextCreate(true, false);

        MoneyDurableJobWorker.DrainOutcome outcome = worker.drain(Kind.CHANNEL_CREATE_PAYMENT, WORKER, 10, LEASE);

        assertThat(outcome.succeeded()).isZero();
        assertThat(outcome.retried()).isEqualTo(1);
        assertThat(world.payments.requireOrder(order.orderId()).state()).isEqualTo(PaymentState.CREATED);
        DurableJob retry = world.jobs.pending().stream()
                .filter(job -> job.kind() == Kind.CHANNEL_CREATE_PAYMENT).findFirst().orElseThrow();
        assertThat(retry.attempt()).isEqualTo(1);
        assertThat(retry.runAfter()).isEqualTo(world.time.now().plus(world.policy.retryBackoff(1)));
        assertThat(retry.dedupeKey()).as("重投沿用同一去重键").isEqualTo(
                Kind.CHANNEL_CREATE_PAYMENT.name() + ":" + order.orderId());
    }

    @Test
    @DisplayName("过期关单任务：先查渠道再关单，关掉后结单")
    void closesExpiredOrderAfterAskingChannel() {
        PaymentOrder order = newTopUpOrder();
        world.time.advance(world.ttl().plus(world.policy.gatewayQueryDelay()).plusSeconds(1));

        MoneyDurableJobWorker.DrainOutcome outcome = worker.drain(Kind.CLOSE_EXPIRED_PAYMENT, WORKER, 10, LEASE);

        assertThat(outcome.succeeded()).isEqualTo(1);
        assertThat(world.gateway.queryCalls()).as("关单前必须问一次渠道").isGreaterThan(0);
        assertThat(world.payments.requireOrder(order.orderId()).state()).isEqualTo(PaymentState.CLOSED);
    }

    @Test
    @DisplayName("退款停在 PROCESSING 时查询任务是唯一收敛手段：渠道终态前按查询延迟重排，不重发出金请求")
    void keepsQueryingRefundUntilFinal() {
        PaymentOrder order = world.paidTopUp(buyer, wallet(), 5_000L);
        RefundApplicationService.RefundResult refund = world.refunds.initiateRefund(
                new RefundApplicationService.InitiateRefundCommand(MoneyWorld.TENANT, order.orderId(), buyer,
                        null, MoneyWorld.cny(1_000), "用户申请退款", world.nextKey("refund"), null));
        // submitToChannel 已经把退款推进到 PROCESSING 并排了一张查询任务；把它领掉但渠道仍回 PROCESSING。
        worker.drain(Kind.CHANNEL_CREATE_REFUND, WORKER, 10, LEASE);
        int refundCallsBefore = world.gateway.refundCalls();

        MoneyDurableJobWorker.DrainOutcome outcome = worker.drain(Kind.CHANNEL_QUERY_REFUND, WORKER, 10, LEASE);

        assertThat(outcome.retried()).isEqualTo(1);
        assertThat(world.gateway.refundCalls()).as("查询路径绝不允许再次提交出金")
                .isEqualTo(refundCallsBefore);
        assertThat(world.gateway.queryRefundCalls()).isEqualTo(1);
        assertThat(world.refunds.requireRefund(refund.refundId()).state()).isEqualTo(RefundState.PROCESSING);

        // 渠道给出成功终态：退款推进到 SUCCEEDED 并结单。重投的查询任务带 gatewayQueryDelay 退避，先推进时间。
        world.gateway.queryRefundAnswersWith(PaymentGatewayPort.ChannelRefundOutcome.SUCCEEDED);
        world.time.advance(world.policy.gatewayQueryDelay());
        MoneyDurableJobWorker.DrainOutcome finalOutcome =
                worker.drain(Kind.CHANNEL_QUERY_REFUND, WORKER, 10, LEASE);
        assertThat(finalOutcome.succeeded()).isEqualTo(1);
        assertThat(world.refunds.requireRefund(refund.refundId()).state()).isEqualTo(RefundState.SUCCEEDED);
    }

    @Test
    @DisplayName("关单后渠道仍收款：原路退回执行且本地不动任何资金事实（补偿工单已在排队前开出）")
    void refundsLatePaymentAfterClose() {
        PaymentOrder order = newTopUpOrder();
        worker.drain(Kind.CHANNEL_CREATE_PAYMENT, WORKER, 10, LEASE);
        world.time.advance(world.ttl().plus(world.policy.gatewayQueryDelay()).plusSeconds(1));
        // 渠道仍回 PENDING：关单任务查一次渠道（结果未知）后把订单关掉。
        assertThat(worker.drain(Kind.CLOSE_EXPIRED_PAYMENT, WORKER, 10, LEASE).succeeded()).isEqualTo(1);
        assertThat(world.payments.requireOrder(order.orderId()).state()).isEqualTo(PaymentState.CLOSED);
        // 关单之后渠道才确认收款：状态机进不去 → 走补偿路径开工单并排队晚付退款任务。
        world.payments.handleCallback(world.callback(world.payments.requireOrder(order.orderId()),
                world.channelTxOf(world.payments.requireOrder(order.orderId())),
                PaymentGatewayPort.ChannelPayOutcome.PAID, order.amount(), MoneyWorld.MERCHANT, true));
        assertThat(world.payments.requireOrder(order.orderId()).state()).as("晚付回调不改本地状态")
                .isEqualTo(PaymentState.CLOSED);

        assertThat(world.jobs.pending()).extracting(DurableJob::kind)
                .contains(Kind.CHANNEL_REFUND_LATE_PAYMENT);
        MoneyDurableJobWorker.DrainOutcome outcome =
                worker.drain(Kind.CHANNEL_REFUND_LATE_PAYMENT, WORKER, 10, LEASE);

        assertThat(outcome.succeeded()).isEqualTo(1);
        assertThat(world.gateway.lateRefundCalls()).isEqualTo(1);
        assertThat(world.payments.requireOrder(order.orderId()).state()).isEqualTo(PaymentState.CLOSED);
        // 晚付退款不落任何本地分录：关单订单的资金从未入账，账本上也没有任何东西可退。
        assertThat(world.ledgerBalance(world.cash(MoneyWorld.TENANT).accountId(), LedgerBalanceSlot.AVAILABLE))
                .isEqualTo(Money.ofMinor(0L, "CNY"));
        assertThat(world.refunds.refundsOfOrder(order.orderId())).as("没有退款单").isEmpty();
    }

    @Test
    @DisplayName("账单导入任务：拉取+落库+为涉事订单排对账任务，重复导入不再重排")
    void importsStatementAndSchedulesReconciles() {
        PaymentOrder order = world.paidTopUp(buyer, wallet(), 5_000L);
        LocalDate billDate = LocalDate.of(2026, 3, 1);
        world.gateway.statementContains(List.of(new ReconciliationPort.ChannelStatementLine(
                PaymentChannel.WECHAT, MoneyWorld.MERCHANT, billDate, order.orderId(), "CH-TX-BILL-1",
                MoneyWorld.cny(5_000), true, null)));

        String params = "channel=WECHAT|merchant=" + MoneyWorld.MERCHANT + "|date=" + billDate;
        world.jobs.schedule(DurableJob.parameterized(PublicId.random(), Kind.IMPORT_CHANNEL_STATEMENT,
                Kind.IMPORT_CHANNEL_STATEMENT + ":WECHAT:" + MoneyWorld.MERCHANT + ":" + billDate,
                MoneyWorld.TENANT, params, world.time.now(), null));
        MoneyDurableJobWorker.DrainOutcome outcome =
                worker.drain(Kind.IMPORT_CHANNEL_STATEMENT, WORKER, 10, LEASE);

        assertThat(outcome.succeeded()).isEqualTo(1);
        assertThat(world.gateway.statementFetchCalls()).isEqualTo(1);
        assertThat(world.statementsStore.rows()).hasSize(1);
        assertThat(world.jobs.pending()).extracting(DurableJob::kind)
                .contains(Kind.RECONCILE_PAYMENT_ORDER);

        // 重复导入（换任务的键、同一份账单）：账单行在落库侧幂等，RECONCILE 去重键挡住第二张对账任务。
        world.jobs.schedule(DurableJob.parameterized(PublicId.random(), Kind.IMPORT_CHANNEL_STATEMENT,
                Kind.IMPORT_CHANNEL_STATEMENT + ":WECHAT:" + MoneyWorld.MERCHANT + ":" + billDate + ":again",
                MoneyWorld.TENANT, params, world.time.now(), null));
        worker.drain(Kind.IMPORT_CHANNEL_STATEMENT, WORKER, 10, LEASE);
        assertThat(world.gateway.statementFetchCalls()).isEqualTo(2);
        assertThat(world.statementsStore.rows()).as("账单行幂等").hasSize(1);
        long reconcileJobs = world.jobs.pending().stream()
                .filter(job -> job.kind() == Kind.RECONCILE_PAYMENT_ORDER).count();
        assertThat(reconcileJobs).as("对账任务按 (订单,账单日) 去重").isEqualTo(1);
    }

    @Test
    @DisplayName("逐单对账任务：账单已导入时渠道侧规则参与，干净订单结单不产生工单")
    void reconcilesOrderFromQueue() {
        PaymentOrder order = world.paidTopUp(buyer, wallet(), 5_000L);
        LocalDate billDate = LocalDate.of(2026, 3, 1);
        // 渠道账单与本地事实完全一致（含渠道交易号）：对账应当干净。
        world.books.add(new ReconciliationPort.ChannelStatementLine(PaymentChannel.WECHAT, MoneyWorld.MERCHANT,
                billDate, order.orderId(), world.channelTxOf(order), MoneyWorld.cny(5_000), true, null));

        MoneyDurableJobWorker.DrainOutcome outcome = worker.drain(Kind.RECONCILE_PAYMENT_ORDER, WORKER, 10, LEASE);

        // 没有排过 RECONCILE 任务：领不到任何行——这本身就是"对账任务必须先被排产"的编排证明。
        assertThat(outcome.claimed()).isZero();
        world.jobs.schedule(new DurableJob(PublicId.random(), Kind.RECONCILE_PAYMENT_ORDER,
                Kind.RECONCILE_PAYMENT_ORDER + ":" + order.orderId() + ":" + billDate,
                MoneyWorld.TENANT, order.orderId(), world.time.now(), 0, null, "date=" + billDate));
        MoneyDurableJobWorker.DrainOutcome second =
                worker.drain(Kind.RECONCILE_PAYMENT_ORDER, WORKER, 10, LEASE);
        assertThat(second.succeeded()).isEqualTo(1);
        assertThat(world.caseStore.all()).as("四方一致时不开补偿工单").isEmpty();
    }

    @Test
    @DisplayName("八类任务全部有领域出口：ownedKinds 覆盖 Kind 全集，新增类型漏登记即红")
    void ownsEveryKind() {
        assertThat(worker.ownedKinds()).containsExactlyInAnyOrder(Kind.values());
        Set<Kind> declarationOrderCheck = new java.util.HashSet<>(worker.ownedKinds());
        assertThat(declarationOrderCheck).hasSize(Kind.values().length);
    }

    @Test
    @DisplayName("退款提交任务只调一次用例：后续查询由用例自己排队，任务层不重复出金")
    void submitsRefundOnce() {
        PaymentOrder order = world.paidTopUp(buyer, wallet(), 5_000L);
        RefundApplicationService.RefundResult refund = world.refunds.initiateRefund(
                new RefundApplicationService.InitiateRefundCommand(MoneyWorld.TENANT, order.orderId(), buyer,
                        null, MoneyWorld.cny(1_000), "用户申请退款", world.nextKey("refund"), null));
        int refundCallsBefore = world.gateway.refundCalls();

        MoneyDurableJobWorker.DrainOutcome outcome = worker.drain(Kind.CHANNEL_CREATE_REFUND, WORKER, 10, LEASE);

        assertThat(outcome.succeeded()).isEqualTo(1);
        assertThat(world.gateway.refundCalls()).isEqualTo(refundCallsBefore + 1);
        // 渠道回 PROCESSING：退款单离开 REQUESTED，但绝不因为"任务结单"就被判成成功。
        assertThat(world.refunds.requireRefund(refund.refundId()).state()).isEqualTo(RefundState.PROCESSING);
    }

    @Test
    @DisplayName("查询渠道结果的任务：中间态按 gatewayQueryDelay 再查，不结单也不本地判失败")
    void keepsQueryingUnknownChannelResult() {
        PaymentOrder order = newTopUpOrder();
        worker.drain(Kind.CHANNEL_CREATE_PAYMENT, WORKER, 10, LEASE);
        // 替身默认回 PENDING：confirmPaymentFromQuery 只会给出 IGNORED。
        world.jobs.schedule(DurableJob.immediate(PublicId.random(), Kind.CHANNEL_QUERY_PAYMENT, MoneyWorld.TENANT,
                order.orderId(), world.time.now(), null));

        MoneyDurableJobWorker.DrainOutcome outcome = worker.drain(Kind.CHANNEL_QUERY_PAYMENT, WORKER, 10, LEASE);

        assertThat(outcome.succeeded()).isZero();
        assertThat(outcome.retried()).isEqualTo(1);
        assertThat(world.payments.requireOrder(order.orderId()).state()).isNotEqualTo(PaymentState.PAID);
        List<DurableJob> pending = world.jobs.pending();
        assertThat(pending).extracting(DurableJob::kind).contains(Kind.CHANNEL_QUERY_PAYMENT);
    }

    @Test
    @DisplayName("渠道适配器抛出非领域异常：预算照样前进，同批其余任务照常跑完，订单状态不动")
    void rawChannelExceptionStillAdvancesBudgetAndKeepsBatchMoving() {
        PaymentOrder poison = newTopUpOrder();
        PaymentOrder sibling = newTopUpOrder();
        // 真实形状：WechatPayV3Crypto.verifyCallback 在平台证书公钥未配置时抛 ISE，
        // 而它发生在 HTTP 已经发出、响应已经到手之后——不是 V2Exception，也不带"渠道可能已受理"的标记。
        world.gateway.failNextCreateWith(new IllegalStateException("未配置微信支付平台证书公钥，无法验签"));

        MoneyDurableJobWorker.DrainOutcome outcome = worker.drain(Kind.CHANNEL_CREATE_PAYMENT, WORKER, 10, LEASE);

        assertThat(outcome.claimed()).isEqualTo(2);
        assertThat(outcome.retried()).as("坏行必须记一次失败：否则 attempts 永远不加，尽头不出现").isEqualTo(1);
        assertThat(outcome.succeeded()).as("同批另一张单不许被它带着一起停在 RUNNING").isEqualTo(1);
        assertThat(world.gateway.createCalls()).as("两张单都真的走到渠道").isEqualTo(2);
        assertThat(world.payments.requireOrder(poison.orderId()).state())
                .as("非领域异常不等于渠道拒付，本地状态一律不动").isEqualTo(PaymentState.CREATED);
        assertThat(world.payments.requireOrder(sibling.orderId()).state()).isEqualTo(PaymentState.AUTHORIZED);

        DurableJob retry = world.jobs.pending().stream()
                .filter(job -> job.kind() == Kind.CHANNEL_CREATE_PAYMENT).findFirst().orElseThrow();
        assertThat(retry.subjectId()).isEqualTo(poison.orderId());
        assertThat(retry.attempt()).isEqualTo(1);
        assertThat(world.jobs.failureReason(retry.jobId()))
                .as("last_error 要能指出是哪一类异常，人工才判得出性质")
                .contains("IllegalStateException").contains("未配置微信支付平台证书公钥");
    }

    @Test
    @DisplayName("用例入口的商户号解析：登记的租户出商户号，没登记的 503")
    void resolvesMerchantThroughTheUseCase() {
        assertThat(world.payments.merchantIdOf(MoneyWorld.TENANT, PaymentChannel.WECHAT))
                .isEqualTo(MoneyWorld.MERCHANT);
        assertThatThrownBy(() -> world.payments.merchantIdOf(MoneyWorld.OTHER_TENANT, PaymentChannel.WECHAT))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CAPABILITY_NOT_CONFIGURED);
    }

    private final PublicId buyer = PublicId.random();

    private PublicId wallet() {
        return world.userWallet(MoneyWorld.TENANT, buyer).accountId();
    }

    private PaymentOrder newTopUpOrder() {
        return world.topUpOrder(buyer, wallet(), 5_000L);
    }
}
