package com.feige.v2.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.money.application.MoneyDurableJobWorker;
import com.feige.v2.money.application.RefundApplicationService;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.PaymentState;
import com.feige.v2.money.domain.payment.RefundState;
import com.feige.v2.money.port.DurableJobPort.DurableJob;
import com.feige.v2.money.port.DurableJobPort.Kind;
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
            world.refunds, world.policy, world.time);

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
    @DisplayName("没有领域出口的类型拒绝领取，队列里的行原样留着（不领、不结、不洗成成功）")
    void refusesToClaimKindsWithoutExit() {
        world.jobs.schedule(DurableJob.immediate(PublicId.random(), Kind.IMPORT_CHANNEL_STATEMENT,
                MoneyWorld.TENANT, PublicId.random(), world.time.now(), null));

        assertThatThrownBy(() -> worker.drain(Kind.IMPORT_CHANNEL_STATEMENT, WORKER, 10, LEASE))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CAPABILITY_NOT_CONFIGURED);

        assertThat(world.jobs.pending()).extracting(DurableJob::kind).containsExactly(Kind.IMPORT_CHANNEL_STATEMENT);
        assertThat(world.jobs.leaseOwner(world.jobs.pending().get(0).jobId())).isNull();
    }

    @Test
    @DisplayName("有出口与没出口的类型互补且互斥：新类型不会因为没人登记而被静默跳过")
    void ownedAndUnownedPartitionEveryKind() {
        assertThat(worker.ownedKinds()).containsExactlyInAnyOrder(Kind.CHANNEL_CREATE_PAYMENT,
                Kind.CHANNEL_QUERY_PAYMENT, Kind.CLOSE_EXPIRED_PAYMENT, Kind.CHANNEL_CREATE_REFUND);
        assertThat(worker.unownedKinds()).containsExactlyInAnyOrder(Kind.CHANNEL_QUERY_REFUND,
                Kind.CHANNEL_REFUND_LATE_PAYMENT, Kind.IMPORT_CHANNEL_STATEMENT, Kind.RECONCILE_PAYMENT_ORDER);
        Set<Kind> union = new java.util.HashSet<>(worker.ownedKinds());
        union.addAll(worker.unownedKinds());
        assertThat(union).containsExactlyInAnyOrder(Kind.values());
        assertThat(union).hasSize(Kind.values().length);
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
