package com.feige.v2.money;

import static com.feige.v2.money.support.MoneyWorld.TENANT;
import static com.feige.v2.money.support.MoneyWorld.cny;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.money.domain.settlement.SettlementRecord;
import com.feige.v2.money.port.DurableJobPort;
import com.feige.v2.money.port.PayoutGateway;
import com.feige.v2.money.support.MoneyWorld;

/**
 * V-05 剩余项回归：出款商户单号（= PayoutRequest.idempotencyKey = 结算单 businessEventId）
 * 的<b>逐字稳定性</b>——同一提现单在任何重试路径下两次到达渠道，商户单号必须完全相同。
 *
 * <p>键的唯一生成点是 {@code WalletApplicationService#withdrawalCommand}
 * （{@code "withdrawal:" + withdrawalId + ":payout"}），此后所有路径（放款重试、异步受理后的
 * 重复放款、驳回/解冻）都从结算单持久字段读回，绝不重拼。渠道侧凭同一商户单号幂等，
 * 这道防线一旦出现"重试=新键"就是双花漏洞。
 */
@DisplayName("V-05：出款商户单号逐字稳定（重试=同键）")
class WithdrawalMerchantOrderStabilityTest {

    private final MoneyWorld world = new MoneyWorld();
    private final PublicId buyer = PublicId.random();
    private final PublicId operator = PublicId.random();

    /** 记录每次到达渠道的商户单号；{@code failFirst} 时在记录后抛"渠道超时"（请求可能已送达）。 */
    private PayoutGateway recordingGateway(List<String> merchantOrderNos, AtomicBoolean failFirst) {
        return new PayoutGateway() {
            @Override
            public boolean configured() {
                return true;
            }

            @Override
            public PayoutAck payout(PayoutRequest request) {
                merchantOrderNos.add(request.idempotencyKey());
                if (failFirst != null && failFirst.compareAndSet(true, false)) {
                    // 超时形态：HTTP 已发出但本地未收到受理回执——渠道可能已受理，也可能没有。
                    throw ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE.of("渠道出款请求超时");
                }
                return PayoutAck.acceptedSync("ch-" + request.idempotencyKey());
            }
        };
    }

    @Test
    @DisplayName("渠道疑似在途失败后重试：两次外呼商户单号逐字相同，且 = withdrawal:<id>:payout")
    void retryAfterSuspectedInFlightFailureReusesSameMerchantOrderNo() {
        var wallet = world.userWallet(TENANT, buyer);
        world.paidTopUp(buyer, wallet.accountId(), 5_000);
        var withdrawal = world.wallet.requestWithdrawal(TENANT, wallet.accountId(), cny(1_000),
                world.nextKey("wd-key-stability"), operator, "t");

        List<String> merchantOrderNos = new ArrayList<>();
        AtomicBoolean failFirst = new AtomicBoolean(true);
        world.settlements.setPayoutGateway(recordingGateway(merchantOrderNos, failFirst));

        // 第一次放款：渠道超时（可能已在途）→ 整单保持 PENDING，账本不动，可重试。
        Throwable thrown = catchThrowable(() -> world.wallet.completeWithdrawal(
                withdrawal.withdrawalId(), operator, "openid-1"));
        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).isEqualTo(ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE);
        assertThat(world.settlementStore.requireById(withdrawal.withdrawalId()).state())
                .isEqualTo(SettlementRecord.State.PENDING);
        assertThat(world.frozen(wallet.accountId())).as("失败重试窗口内冻结额不动").isEqualTo(cny(1_000));

        // 第二次放款：同一条 PENDING 重试成功。
        var settled = world.wallet.completeWithdrawal(withdrawal.withdrawalId(), operator, "openid-1");
        assertThat(settled.state()).isEqualTo(SettlementRecord.State.SETTLED);

        assertThat(merchantOrderNos).hasSize(2);
        assertThat(merchantOrderNos.get(0))
                .as("重试的商户单号必须与首次逐字相同（渠道据此防重复打款）")
                .isEqualTo(merchantOrderNos.get(1))
                .isEqualTo("withdrawal:" + withdrawal.withdrawalId() + ":payout");
    }

    @Test
    @DisplayName("异步受理后的重复放款：不再二次外呼（商户单号已固化），只补排一张对账任务")
    void repeatApprovalAfterAsyncAcceptanceNeverCallsGatewayAgain() {
        var wallet = world.userWallet(TENANT, buyer);
        world.paidTopUp(buyer, wallet.accountId(), 5_000);
        var withdrawal = world.wallet.requestWithdrawal(TENANT, wallet.accountId(), cny(1_000),
                world.nextKey("wd-key-async"), operator, "t");

        List<String> merchantOrderNos = new ArrayList<>();
        world.settlements.setPayoutGateway(new PayoutGateway() {
            @Override
            public boolean configured() {
                return true;
            }

            @Override
            public PayoutAck payout(PayoutRequest request) {
                merchantOrderNos.add(request.idempotencyKey());
                return PayoutAck.acceptedAsync("batch-" + request.idempotencyKey());
            }
        });

        // 异步受理：状态推进为 PAYOUT_ACCEPTED（受理≠到账，P0-04），等待对账收敛。
        var first = world.wallet.completeWithdrawal(withdrawal.withdrawalId(), operator, "openid-1");
        assertThat(first.state()).isEqualTo(SettlementRecord.State.PAYOUT_ACCEPTED);
        // 管理员/重试器再次放款：渠道单号已随受理事实固化，重呼没有收益；只补排对账任务。
        var second = world.wallet.completeWithdrawal(withdrawal.withdrawalId(), operator, "openid-1");
        assertThat(second.state()).isEqualTo(SettlementRecord.State.PAYOUT_ACCEPTED);

        assertThat(merchantOrderNos).hasSize(1);
        assertThat(merchantOrderNos.get(0))
                .isEqualTo("withdrawal:" + withdrawal.withdrawalId() + ":payout");
        assertThat(world.settlementStore.requireById(withdrawal.withdrawalId()).channelRef())
                .isEqualTo("batch-withdrawal:" + withdrawal.withdrawalId() + ":payout");
        assertThat(world.jobs.all().stream()
                .filter(job -> job.kind() == DurableJobPort.Kind.RECONCILE_PAYOUT).count())
                .as("同一提现单的去重键下只排一张对账任务").isEqualTo(1);
    }
}
