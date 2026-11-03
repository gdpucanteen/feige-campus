package com.feige.v2.money;

import static com.feige.v2.money.support.MoneyWorld.TENANT;
import static com.feige.v2.money.support.MoneyWorld.cny;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.money.application.MoneyDurableJobWorker;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.money.domain.reconciliation.CompensationKind;
import com.feige.v2.money.domain.settlement.SettlementRecord;
import com.feige.v2.money.port.DurableJobPort;
import com.feige.v2.money.port.DurableJobPort.DurableJob;
import com.feige.v2.money.port.PayoutGateway;
import com.feige.v2.money.support.MoneyWorld;

/**
 * P0-04 + LED-02：出款终态对账收敛。渠道异步受理（ACCEPTED_ASYNC）不等于到账——
 * 受理事实（PAYOUT_ACCEPTED + 渠道单号 + 受理时刻）先落库，冻结保持不动，并排一张
 * {@code RECONCILE_PAYOUT} durable job。worker 到期裁决：
 * <ul>
 *   <li>超时且渠道已受理 → 置 STUCK + 开 SETTLEMENT_STUCK 补偿工单，<b>绝不解冻</b>；</li>
 *   <li>未到超时窗（排期后窗口被调大）→ 不动，按剩余窗口重投；</li>
 *   <li>已是终态/已转 STUCK → 跳过，绝不二次解冻；</li>
 *   <li>渠道确认失败（人工核实）才允许解冻；确认成功落 SETTLED。</li>
 * </ul>
 * 超时窗来自 {@code money.payoutReconcileTimeoutMinutes}（热读，缺省 120）。
 */
@DisplayName("P0-04 + LED-02：出款受理与终态对账收敛")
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

    private SettlementRecord recordOf(PublicId withdrawalId) {
        return world.settlementStore.requireById(withdrawalId);
    }

    @Test
    @DisplayName("受理即落库：PAYOUT_ACCEPTED + 渠道单号 + 受理时刻，冻结不动，同单只排一张对账任务")
    void acceptancePersistsChannelFactsAndKeepsFundsFrozen() {
        var wallet = world.userWallet(TENANT, buyer);
        world.paidTopUp(buyer, wallet.accountId(), 5_000);
        var withdrawal = world.wallet.requestWithdrawal(TENANT, wallet.accountId(), cny(1_000),
                world.nextKey("wd-reconcile-schedule"), operator, "t");
        AtomicInteger payouts = asyncGateway();
        var result = world.wallet.completeWithdrawal(withdrawal.withdrawalId(), operator, "openid-1");

        assertThat(result.state()).isEqualTo(SettlementRecord.State.PAYOUT_ACCEPTED);
        SettlementRecord accepted = recordOf(withdrawal.withdrawalId());
        assertThat(accepted.state()).isEqualTo(SettlementRecord.State.PAYOUT_ACCEPTED);
        assertThat(accepted.channelAccepted()).isTrue();
        assertThat(accepted.channelAcceptedAt()).isEqualTo(world.time.now());
        assertThat(accepted.channelRef()).isEqualTo("batch-withdrawal:" + withdrawal.withdrawalId() + ":payout");
        assertThat(world.frozen(wallet.accountId())).as("受理≠到账：冻结额不得释放").isEqualTo(cny(1_000));
        assertThat(world.available(wallet.accountId())).isEqualTo(cny(4_000));

        DurableJob job = reconcileJobOf(withdrawal.withdrawalId());
        assertThat(job.dedupeKey())
                .isEqualTo(DurableJobPort.Kind.RECONCILE_PAYOUT + ":" + withdrawal.withdrawalId());
        assertThat(job.runAfter()).isEqualTo(world.time.now().plus(Duration.ofMinutes(120)));
        assertThat(job.tenantId()).isEqualTo(TENANT);

        // 已受理后再点放款：不再外呼、不再改状态，只补排（同键去重仍只有一张）对账任务。
        var repeated = world.wallet.completeWithdrawal(withdrawal.withdrawalId(), operator, "openid-1");
        assertThat(repeated.state()).isEqualTo(SettlementRecord.State.PAYOUT_ACCEPTED);
        assertThat(payouts).as("受理后禁止第二次外呼（渠道单号已固化，重呼没有收益）").hasValue(1);
        assertThat(world.jobs.countOf(DurableJobPort.Kind.RECONCILE_PAYOUT)).isEqualTo(1);
    }

    @Test
    @DisplayName("超时且渠道已受理：置 STUCK + 补偿工单，冻结不动，绝不自动解冻")
    void timesOutToStuckWithoutUnfreezing() {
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
        SettlementRecord record = recordOf(withdrawal.withdrawalId());
        assertThat(record.state()).isEqualTo(SettlementRecord.State.STUCK);
        assertThat(record.failureReason()).contains("对账超时").contains("withdrawal:");
        assertThat(record.channelAccepted()).isTrue();
        assertThat(world.frozen(wallet.accountId())).as("渠道已受理：冻结额必须保持").isEqualTo(cny(1_000));
        assertThat(world.available(wallet.accountId())).as("绝不允许自动解冻（P0-04）").isEqualTo(cny(4_000));
        assertThat(world.auditTrail.contains("WITHDRAWAL_RECONCILE_TIMEOUT")).isTrue();
        assertThat(world.caseStore.findByDedupeKey(CompensationKind.SETTLEMENT_STUCK,
                withdrawal.withdrawalId())).as("人工核实必须有补偿工单出口").isPresent();
        assertThat(world.jobs.finishedAt(reconcileJobOf(withdrawal.withdrawalId()).jobId())).isNotNull();

        // 幂等：再 drain 一轮领不到（任务已结单），账本也没有第二笔解冻/第二张工单。
        assertThat(worker.drain(DurableJobPort.Kind.RECONCILE_PAYOUT, WORKER, 10, LEASE).claimed()).isZero();
        assertThat(world.available(wallet.accountId())).isEqualTo(cny(4_000));
        assertThat(world.caseStore.all()).hasSize(1);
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
        assertThat(recordOf(withdrawal.withdrawalId()).state())
                .isEqualTo(SettlementRecord.State.PAYOUT_ACCEPTED);
        assertThat(world.frozen(wallet.accountId())).isEqualTo(cny(1_000));
        DurableJob retry = reconcileJobOf(withdrawal.withdrawalId());
        assertThat(retry.runAfter()).as("按当前窗口的剩余时长重投")
                .isEqualTo(world.time.now().plus(Duration.ofMinutes(114)));
        assertThat(world.auditTrail.contains("WITHDRAWAL_RECONCILE_TIMEOUT")).isFalse();

        // 到了调大后的窗口：转 STUCK，冻结仍不动。
        world.time.advance(Duration.ofMinutes(115));
        assertThat(worker.drain(DurableJobPort.Kind.RECONCILE_PAYOUT, WORKER, 10, LEASE).succeeded()).isEqualTo(1);
        assertThat(recordOf(withdrawal.withdrawalId()).state()).isEqualTo(SettlementRecord.State.STUCK);
        assertThat(world.available(wallet.accountId())).isEqualTo(cny(4_000));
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
        assertThat(recordOf(withdrawal.withdrawalId()).channelRef())
                .as("同步成功同样先落渠道受理事实").isNotNull();
        // 模拟一张排期后渠道立刻同步确认、任务尚未结单的残留：补排一张同键任务并到期。
        world.jobs.schedule(new DurableJob(PublicId.random(), DurableJobPort.Kind.RECONCILE_PAYOUT,
                DurableJobPort.Kind.RECONCILE_PAYOUT + ":" + withdrawal.withdrawalId(),
                TENANT, withdrawal.withdrawalId(), world.time.now(), 0, null));

        MoneyDurableJobWorker.DrainOutcome outcome =
                worker.drain(DurableJobPort.Kind.RECONCILE_PAYOUT, WORKER, 10, LEASE);

        assertThat(outcome.succeeded()).isEqualTo(1);
        assertThat(recordOf(withdrawal.withdrawalId()).state()).isEqualTo(SettlementRecord.State.SETTLED);
        assertThat(world.available(wallet.accountId())).as("终态单不得被二次解冻").isEqualTo(cny(4_000));
        assertThat(world.auditTrail.contains("WITHDRAWAL_RECONCILE_TIMEOUT")).isFalse();
    }

    @Test
    @DisplayName("P0-04：异步受理后管理员驳回被拒（错误码），状态/冻结不动")
    void rejectAfterAcceptanceIsDenied() {
        var wallet = world.userWallet(TENANT, buyer);
        world.paidTopUp(buyer, wallet.accountId(), 5_000);
        var withdrawal = world.wallet.requestWithdrawal(TENANT, wallet.accountId(), cny(1_000),
                world.nextKey("wd-reconcile-reject"), operator, "t");
        asyncGateway();
        world.wallet.completeWithdrawal(withdrawal.withdrawalId(), operator, "openid-1");

        assertThatThrownBy(() -> world.wallet.rejectWithdrawal(withdrawal.withdrawalId(),
                "收款账户异常，驳回", operator))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.SETTLEMENT_NOT_ELIGIBLE);
        assertThat(recordOf(withdrawal.withdrawalId()).state())
                .isEqualTo(SettlementRecord.State.PAYOUT_ACCEPTED);
        assertThat(world.available(wallet.accountId())).isEqualTo(cny(4_000));
        assertThat(world.frozen(wallet.accountId())).isEqualTo(cny(1_000));

        world.time.advance(Duration.ofMinutes(121));
        MoneyDurableJobWorker.DrainOutcome outcome =
                worker.drain(DurableJobPort.Kind.RECONCILE_PAYOUT, WORKER, 10, LEASE);

        assertThat(outcome.succeeded()).isEqualTo(1);
        assertThat(recordOf(withdrawal.withdrawalId()).state()).isEqualTo(SettlementRecord.State.STUCK);
        assertThat(world.available(wallet.accountId())).as("绝不解冻").isEqualTo(cny(4_000));
    }

    @Test
    @DisplayName("直调用例：未超时 NOT_DUE_YET；超时已受理 → MARKED_STUCK；再问 ALREADY_TERMINAL")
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
        assertThat(recordOf(withdrawal.withdrawalId()).state())
                .isEqualTo(SettlementRecord.State.PAYOUT_ACCEPTED);

        world.time.advance(Duration.ofMinutes(120));
        var stuck = world.wallet.reconcileAcceptedPayout(withdrawal.withdrawalId(), null);
        assertThat(stuck.status()).isEqualTo(WalletApplicationService.PayoutReconcileStatus.MARKED_STUCK);
        // 终态后再问：ALREADY_TERMINAL。
        assertThat(world.wallet.reconcileAcceptedPayout(withdrawal.withdrawalId(), null).status())
                .isEqualTo(WalletApplicationService.PayoutReconcileStatus.ALREADY_TERMINAL);
    }

    @Test
    @DisplayName("渠道确认失败（唯一解冻出口）：解冻一次、置 FAILED，二次确认被拒且不二次解冻")
    void confirmPayoutFailedReleasesExactlyOnce() {
        var wallet = world.userWallet(TENANT, buyer);
        world.paidTopUp(buyer, wallet.accountId(), 5_000);
        var withdrawal = world.wallet.requestWithdrawal(TENANT, wallet.accountId(), cny(1_000),
                world.nextKey("wd-confirm-failed"), operator, "t");
        asyncGateway();
        world.wallet.completeWithdrawal(withdrawal.withdrawalId(), operator, "openid-1");

        var failed = world.wallet.confirmPayoutFailed(withdrawal.withdrawalId(), "渠道回执：转账失败", operator);
        assertThat(failed.state()).isEqualTo(SettlementRecord.State.FAILED);
        assertThat(world.available(wallet.accountId())).isEqualTo(cny(5_000));
        assertThat(world.frozen(wallet.accountId())).isEqualTo(cny(0));
        assertThat(world.auditTrail.contains("WITHDRAWAL_PAYOUT_CONFIRMED_FAILED")).isTrue();

        assertThatThrownBy(() -> world.wallet.confirmPayoutFailed(withdrawal.withdrawalId(),
                "重复确认", operator))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.SETTLEMENT_NOT_ELIGIBLE);
        assertThat(world.available(wallet.accountId())).isEqualTo(cny(5_000));
    }

    @Test
    @DisplayName("渠道确认成功：消费冻结槽位落 SETTLED（不再外呼），余额与账本一致")
    void confirmPayoutSucceededSettlesFromFrozen() {
        var wallet = world.userWallet(TENANT, buyer);
        world.paidTopUp(buyer, wallet.accountId(), 5_000);
        var withdrawal = world.wallet.requestWithdrawal(TENANT, wallet.accountId(), cny(1_000),
                world.nextKey("wd-confirm-succeeded"), operator, "t");
        AtomicInteger payouts = asyncGateway();
        world.wallet.completeWithdrawal(withdrawal.withdrawalId(), operator, "openid-1");

        var settled = world.wallet.confirmPayoutSucceeded(withdrawal.withdrawalId(), operator);
        assertThat(settled.state()).isEqualTo(SettlementRecord.State.SETTLED);
        assertThat(payouts).as("确认到账只落账，不再调用渠道").hasValue(1);
        assertThat(world.available(wallet.accountId())).isEqualTo(cny(4_000));
        assertThat(world.frozen(wallet.accountId())).isEqualTo(cny(0));
        assertThat(recordOf(withdrawal.withdrawalId()).channelAccepted()).isTrue();
    }

    @Test
    @DisplayName("P0-04：同步成功但账本失败——不自动解冻，转 STUCK + 补偿工单")
    void syncSuccessWithLedgerFailureKeepsFundsFrozen() {
        var wallet = world.userWallet(TENANT, buyer);
        world.paidTopUp(buyer, wallet.accountId(), 5_000);
        var withdrawal = world.wallet.requestWithdrawal(TENANT, wallet.accountId(), cny(1_000),
                world.nextKey("wd-ledger-failure"), operator, "t");
        world.settlements.setPayoutGateway(new PayoutGateway() {
            @Override
            public boolean configured() {
                return true;
            }

            @Override
            public PayoutAck payout(PayoutRequest request) {
                // 模拟账本侧不可写（风控冻结账户会让后续 post 拒绝），渠道仍返回同步成功。
                world.wallet.riskFreezeAccount(wallet.accountId(), operator, "测试：账本失败", "t");
                return PayoutAck.acceptedSync("ch-" + request.idempotencyKey());
            }
        });

        assertThatThrownBy(() -> world.wallet.completeWithdrawal(
                withdrawal.withdrawalId(), operator, "openid-1"))
                .isInstanceOf(V2Exception.class);

        SettlementRecord record = recordOf(withdrawal.withdrawalId());
        assertThat(record.state()).as("渠道已打款而账本失败：转人工核实").isEqualTo(SettlementRecord.State.STUCK);
        assertThat(record.channelAccepted()).isTrue();
        assertThat(world.frozen(wallet.accountId())).as("绝不解冻（钱已出去）").isEqualTo(cny(1_000));
        assertThat(world.available(wallet.accountId())).isEqualTo(cny(4_000));
        assertThat(world.caseStore.findByDedupeKey(CompensationKind.SETTLEMENT_STUCK,
                withdrawal.withdrawalId())).isPresent();
        assertThat(world.auditTrail.contains("WITHDRAWAL_PAYOUT_FAILED_FROZEN")).isTrue();
    }
}
