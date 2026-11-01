package com.feige.v2.money;

import static com.feige.v2.money.support.MoneyWorld.TENANT;
import static com.feige.v2.money.support.MoneyWorld.cny;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.money.application.MoneyDurableJobWorker;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.money.domain.settlement.SettlementRecord;
import com.feige.v2.money.port.DurableJobPort;
import com.feige.v2.money.port.DurableJobPort.DurableJob;
import com.feige.v2.money.port.PayoutGateway;
import com.feige.v2.money.support.MoneyWorld;

/**
 * LED-02：出款终态对账收敛。渠道异步受理（ACCEPTED_ASYNC）不等于到账——受理点保持 PENDING
 * 并排一张 {@code RECONCILE_PAYOUT} durable job，worker 到期裁决：
 * <ul>
 *   <li>超时仍 PENDING → 判 FAILED + 解冻（releaseFailedPayout 同源收口，转人工核实）；</li>
 *   <li>未到超时窗（排期后窗口被调大）→ 不动，按剩余窗口重投；</li>
 *   <li>已是终态（同步落账/驳回/此前已判）→ 跳过，绝不二次解冻。</li>
 * </ul>
 * 超时窗来自 {@code money.payoutReconcileTimeoutMinutes}（热读，缺省 120）。
 */
@DisplayName("LED-02：出款终态对账收敛")
class WithdrawalPayoutReconcileTest {

    private static final Duration LEASE = Duration.ofSeconds(60);
    private static final String WORKER = "payout-reconcile-test";

    private final MoneyWorld world = new MoneyWorld();
    private final PublicId buyer = PublicId.random();
    private final PublicId operator = PublicId.random();
    private final MoneyDurableJobWorker worker = new MoneyDurableJobWorker(world.jobs, world.payments,
            world.refunds, world.statements, world.reconciliation, world.wallet, world.policy, world.time);

    /** 异步受理替身：计数外呼次数，一律回 ACCEPTED_ASYNC（微信商家转账的真实形态）。 */
    private AtomicInteger asyncGateway() {
        AtomicInteger payouts = new AtomicInteger();
        world.settlements.setPayoutGateway(new PayoutGateway() {
            @Override
            public boolean configured() {
                return true;
            }

            @Override
            public PayoutAck payout(PayoutRequest request) {
                payouts.incrementAndGet();
                return PayoutAck.acceptedAsync("batch-" + request.idempotencyKey());
            }
        });
        return payouts;
    }

    private DurableJob reconcileJobOf(PublicId withdrawalId) {
        return world.jobs.all().stream()
                .filter(job -> job.kind() == DurableJobPort.Kind.RECONCILE_PAYOUT
                        && withdrawalId.equals(job.subjectId()))
                .findFirst().orElseThrow();
    }

    @Test
    @DisplayName("受理即排期：PENDING 保持、冻结不动，RECONCILE_PAYOUT 按超时窗排期且同单只排一张")
    void acceptanceSchedulesReconcileJobAndKeepsFundsFrozen() {
        var wallet = world.userWallet(TENANT, buyer);
        world.paidTopUp(buyer, wallet.accountId(), 5_000);
        var withdrawal = world.wallet.requestWithdrawal(TENANT, wallet.accountId(), cny(1_000),
                world.nextKey("wd-reconcile-schedule"), operator, "t");
        asyncGateway();
        var result = world.wallet.completeWithdrawal(withdrawal.withdrawalId(), operator, "openid-1");

        assertThat(result.state()).isEqualTo(SettlementRecord.State.PENDING);
        assertThat(world.settlementStore.requireById(withdrawal.withdrawalId()).state())
                .isEqualTo(SettlementRecord.State.PENDING);
        assertThat(world.frozen(wallet.accountId())).as("受理≠到账：冻结额不得释放").isEqualTo(cny(1_000));
        assertThat(world.available(wallet.accountId())).isEqualTo(cny(4_000));

        DurableJob job = reconcileJobOf(withdrawal.withdrawalId());
        assertThat(job.dedupeKey())
                .isEqualTo(DurableJobPort.Kind.RECONCILE_PAYOUT + ":" + withdrawal.withdrawalId());
        assertThat(job.runAfter()).isEqualTo(world.time.now().plus(Duration.ofMinutes(120)));
        assertThat(job.tenantId()).isEqualTo(TENANT);

        // 重复放款（重试/手滑双击）不重复排：去重键挡住第二张。
        world.wallet.completeWithdrawal(withdrawal.withdrawalId(), operator, "openid-1");
        assertThat(world.jobs.countOf(DurableJobPort.Kind.RECONCILE_PAYOUT)).isEqualTo(1);
    }

    @Test
    @DisplayName("超时裁决：标 FAILED（理由注明对账超时转人工）+ 解冻回可用，任务结单")
    void timesOutToFailedAndUnfreezes() {
        var wallet = world.userWallet(TENANT, buyer);
        world.paidTopUp(buyer, wallet.accountId(), 5_000);
        var withdrawal = world.wallet.requestWithdrawal(TENANT, wallet.accountId(), cny(1_000),
                world.nextKey("wd-reconcile-timeout"), operator, "t");
        asyncGateway();
        world.wallet.completeWithdrawal(withdrawal.withdrawalId(), operator, "openid-1");

        world.time.advance(Duration.ofMinutes(121));
        MoneyDurableJobWorker.DrainOutcome outcome =
                worker.drain(DurableJobPort.Kind.RECONCILE_PAYOUT, WORKER, 10, LEASE);

        assertThat(outcome.claimed()).isEqualTo(1);
        assertThat(outcome.succeeded()).isEqualTo(1);
        SettlementRecord record = world.settlementStore.requireById(withdrawal.withdrawalId());
        assertThat(record.state()).isEqualTo(SettlementRecord.State.FAILED);
        assertThat(record.failureReason()).contains("对账超时").contains("withdrawal:");
        assertThat(world.frozen(wallet.accountId())).as("解冻必须落到读模型").isEqualTo(cny(0));
        assertThat(world.available(wallet.accountId())).as("冻结额回到可用").isEqualTo(cny(5_000));
        assertThat(world.auditTrail.contains("WITHDRAWAL_RECONCILE_TIMEOUT")).isTrue();
        assertThat(world.jobs.finishedAt(reconcileJobOf(withdrawal.withdrawalId()).jobId())).isNotNull();

        // 幂等：再 drain 一轮领不到（任务已结单），账本也没有第二笔解冻。
        assertThat(worker.drain(DurableJobPort.Kind.RECONCILE_PAYOUT, WORKER, 10, LEASE).claimed()).isZero();
        assertThat(world.available(wallet.accountId())).isEqualTo(cny(5_000));
    }

    @Test
    @DisplayName("未超时不动：排期后窗口被调大，任务早到只按剩余窗口重投，状态与冻结额不动")
    void notDueYetReschedulesWithoutTouchingFunds() {
        var wallet = world.userWallet(TENANT, buyer);
        world.paidTopUp(buyer, wallet.accountId(), 5_000);
        var withdrawal = world.wallet.requestWithdrawal(TENANT, wallet.accountId(), cny(1_000),
                world.nextKey("wd-reconcile-notdue"), operator, "t");
        asyncGateway();
        // 排期时窗口是 5 分钟 → runAfter = +5min；随后管理员把窗口调大到 120 分钟。
        world.wallet.setPayoutReconcileTimeoutMinutes(() -> 5);
        world.wallet.completeWithdrawal(withdrawal.withdrawalId(), operator, "openid-1");
        world.wallet.setPayoutReconcileTimeoutMinutes(() -> 120);

        world.time.advance(Duration.ofMinutes(6));
        MoneyDurableJobWorker.DrainOutcome outcome =
                worker.drain(DurableJobPort.Kind.RECONCILE_PAYOUT, WORKER, 10, LEASE);

        assertThat(outcome.succeeded()).as("未到超时窗不得判死").isZero();
        assertThat(outcome.retried()).isEqualTo(1);
        assertThat(world.settlementStore.requireById(withdrawal.withdrawalId()).state())
                .isEqualTo(SettlementRecord.State.PENDING);
        assertThat(world.frozen(wallet.accountId())).isEqualTo(cny(1_000));
        DurableJob retry = reconcileJobOf(withdrawal.withdrawalId());
        assertThat(retry.runAfter()).as("按当前窗口的剩余时长重投")
                .isEqualTo(world.time.now().plus(Duration.ofMinutes(114)));
        assertThat(world.auditTrail.contains("WITHDRAWAL_RECONCILE_TIMEOUT")).isFalse();

        // 到了（调大后的）窗口：正常收敛。
        world.time.advance(Duration.ofMinutes(115));
        assertThat(worker.drain(DurableJobPort.Kind.RECONCILE_PAYOUT, WORKER, 10, LEASE).succeeded()).isEqualTo(1);
        assertThat(world.settlementStore.requireById(withdrawal.withdrawalId()).state())
                .isEqualTo(SettlementRecord.State.FAILED);
        assertThat(world.available(wallet.accountId())).isEqualTo(cny(5_000));
    }

    @Test
    @DisplayName("终态跳过：已 SETTLED（同步到账）的单被残留任务扫到时不再动账")
    void terminalSettledRecordsAreSkipped() {
        var wallet = world.userWallet(TENANT, buyer);
        world.paidTopUp(buyer, wallet.accountId(), 5_000);
        var withdrawal = world.wallet.requestWithdrawal(TENANT, wallet.accountId(), cny(1_000),
                world.nextKey("wd-reconcile-settled"), operator, "t");
        world.settlements.setPayoutGateway(new PayoutGateway() {
            @Override
            public boolean configured() {
                return true;
            }

            @Override
            public PayoutAck payout(PayoutRequest request) {
                return PayoutAck.acceptedSync("ch-" + request.idempotencyKey());
            }
        });
        assertThat(world.wallet.completeWithdrawal(withdrawal.withdrawalId(), operator, "openid-1").state())
                .isEqualTo(SettlementRecord.State.SETTLED);
        // 模拟一张排期后渠道立刻同步确认、任务尚未结单的残留：补排一张同键任务并到期。
        world.jobs.schedule(new DurableJob(PublicId.random(), DurableJobPort.Kind.RECONCILE_PAYOUT,
                DurableJobPort.Kind.RECONCILE_PAYOUT + ":" + withdrawal.withdrawalId(),
                TENANT, withdrawal.withdrawalId(), world.time.now(), 0, null));

        MoneyDurableJobWorker.DrainOutcome outcome =
                worker.drain(DurableJobPort.Kind.RECONCILE_PAYOUT, WORKER, 10, LEASE);

        assertThat(outcome.succeeded()).isEqualTo(1);
        assertThat(world.settlementStore.requireById(withdrawal.withdrawalId()).state())
                .isEqualTo(SettlementRecord.State.SETTLED);
        assertThat(world.available(wallet.accountId())).as("终态单不得被二次解冻").isEqualTo(cny(4_000));
        assertThat(world.auditTrail.contains("WITHDRAWAL_RECONCILE_TIMEOUT")).isFalse();
    }

    @Test
    @DisplayName("驳回优先：异步受理后管理员驳回解冻，对账任务到期只跳过，不形成第二笔解冻")
    void adminRejectWinsOverLaterReconcile() {
        var wallet = world.userWallet(TENANT, buyer);
        world.paidTopUp(buyer, wallet.accountId(), 5_000);
        var withdrawal = world.wallet.requestWithdrawal(TENANT, wallet.accountId(), cny(1_000),
                world.nextKey("wd-reconcile-reject"), operator, "t");
        asyncGateway();
        world.wallet.completeWithdrawal(withdrawal.withdrawalId(), operator, "openid-1");

        world.wallet.rejectWithdrawal(withdrawal.withdrawalId(), "收款账户异常，驳回", operator);
        assertThat(world.settlementStore.requireById(withdrawal.withdrawalId()).state())
                .isEqualTo(SettlementRecord.State.FAILED);
        assertThat(world.available(wallet.accountId())).isEqualTo(cny(5_000));

        world.time.advance(Duration.ofMinutes(121));
        MoneyDurableJobWorker.DrainOutcome outcome =
                worker.drain(DurableJobPort.Kind.RECONCILE_PAYOUT, WORKER, 10, LEASE);

        assertThat(outcome.succeeded()).as("已终态：任务结单但不再动账").isEqualTo(1);
        assertThat(world.auditTrail.countOf("WITHDRAWAL_RECONCILE_TIMEOUT")).isZero();
        assertThat(world.available(wallet.accountId())).isEqualTo(cny(5_000));
    }

    @Test
    @DisplayName("直调用例：超时返回 RELEASED_ON_TIMEOUT，未超时返回 NOT_DUE_YET 并带剩余窗口")
    void directUseCaseReportsDecision() {
        var wallet = world.userWallet(TENANT, buyer);
        world.paidTopUp(buyer, wallet.accountId(), 5_000);
        var withdrawal = world.wallet.requestWithdrawal(TENANT, wallet.accountId(), cny(1_000),
                world.nextKey("wd-reconcile-direct"), operator, "t");
        asyncGateway();
        world.wallet.completeWithdrawal(withdrawal.withdrawalId(), operator, "openid-1");

        var notDue = world.wallet.reconcileAcceptedPayout(withdrawal.withdrawalId(), null);
        assertThat(notDue.status()).isEqualTo(WalletApplicationService.PayoutReconcileStatus.NOT_DUE_YET);
        assertThat(notDue.recheckAfter()).isEqualTo(Duration.ofMinutes(120));
        assertThat(world.settlementStore.requireById(withdrawal.withdrawalId()).state())
                .isEqualTo(SettlementRecord.State.PENDING);

        world.time.advance(Duration.ofMinutes(120));
        var released = world.wallet.reconcileAcceptedPayout(withdrawal.withdrawalId(), null);
        assertThat(released.status())
                .isEqualTo(WalletApplicationService.PayoutReconcileStatus.RELEASED_ON_TIMEOUT);
        // 终态后再问：ALREADY_TERMINAL。
        assertThat(world.wallet.reconcileAcceptedPayout(withdrawal.withdrawalId(), null).status())
                .isEqualTo(WalletApplicationService.PayoutReconcileStatus.ALREADY_TERMINAL);
    }
}
