package com.feige.v2.money;

import static com.feige.v2.money.support.MoneyWorld.TENANT;
import static com.feige.v2.money.support.MoneyWorld.cny;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.settlement.SettlementRecord;
import com.feige.v2.money.port.PayoutGateway;
import com.feige.v2.money.port.UnconfiguredPayoutGateway;
import com.feige.v2.money.support.MoneyWorld;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 提现真实出款轨道（F）的 fail-closed 与可替换性断言。
 *
 * <p>钉住两件事：
 * <ul>
 *   <li>未接渠道时 {@link com.feige.v2.money.application.SettlementApplicationService#requestRealPayout}
 *       抛 {@code CAPABILITY_NOT_CONFIGURED}(503)，且<b>不</b>把结算单推进已出款终态（冻结资金不动）；</li>
 *   <li>{@code setPayoutGateway} 可换入真实适配器，方法体被委托，商户单号幂等键 = 结算单 businessEventId
 *       （渠道据此防重复打款）。</li>
 * </ul>
 */
class PayoutGatewaySkeletonTest {

    private static final PublicId OPERATOR = PublicId.random();
    private final MoneyWorld world = new MoneyWorld();

    @Test
    @DisplayName("缺省拒绝式实现：出款请求 503，configured()=false")
    void unconfiguredPayoutRejects503() {
        PayoutGateway gateway = new UnconfiguredPayoutGateway();
        assertThat(gateway.configured()).isFalse();
        assertThatThrownBy(() -> gateway.payout(new PayoutGateway.PayoutRequest(
                TENANT, PublicId.random(), PublicId.random(), cny(1000), "idem-sample", "openid-x")))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CAPABILITY_NOT_CONFIGURED);
    }

    @Test
    @DisplayName("默认未接渠道：requestRealPayout 抛 503 且结算单仍 PENDING（不冻结/不误记资金）")
    void requestRealPayoutDefaultsTo503AndLeavesRecordPending() {
        SettlementRecord record = pendingWithdrawal();

        assertThatThrownBy(() -> world.settlements.requestRealPayout(record))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CAPABILITY_NOT_CONFIGURED);

        // 503 后结算单仍 PENDING：冻结资金保持冻结，配置补齐后以同一 businessEventId 幂等重试。
        assertThat(world.settlementStore.requireById(record.settlementId()).state())
                .isEqualTo(SettlementRecord.State.PENDING);
    }

    @Test
    @DisplayName("换入真实适配器：方法体被委托，幂等键=businessEventId")
    void swappingInRealGatewayDelegatesToIt() {
        SettlementRecord record = pendingWithdrawal();

        RecordingPayoutGateway fake = new RecordingPayoutGateway();
        world.settlements.setPayoutGateway(fake);
        assertThat(world.settlements.payoutGateway().configured()).isTrue();

        PayoutGateway.PayoutAck ack = world.settlements.requestRealPayout(record);

        assertThat(fake.called).isTrue();
        // 商户单号幂等键必须等于结算单 businessEventId，渠道据此防重复打款。
        assertThat(fake.request.idempotencyKey()).isEqualTo(record.businessEventId());
        assertThat(ack.status()).isEqualTo(PayoutGateway.Status.ACCEPTED_ASYNC);
    }

    /** 充值到账 → 申请提现 → 取 PENDING 结算单。 */
    private SettlementRecord pendingWithdrawal() {
        PublicId owner = PublicId.random();
        LedgerAccount wallet = world.userWallet(TENANT, owner);
        world.paidTopUp(owner, wallet.accountId(), 10_000);
        WalletApplicationService.WithdrawalResult requested = world.wallet.requestWithdrawal(TENANT,
                wallet.accountId(), cny(1_000), world.nextKey("wd"), OPERATOR, "trace-wd");
        return world.settlementStore.requireById(requested.withdrawalId());
    }

    /** 记录入参的假出款渠道：证明 setPayoutGateway 换入后方法体真的被委托。 */
    private static final class RecordingPayoutGateway implements PayoutGateway {
        boolean called;
        PayoutRequest request;

        @Override
        public boolean configured() {
            return true;
        }

        @Override
        public PayoutAck payout(PayoutRequest request) {
            this.called = true;
            this.request = request;
            return PayoutAck.acceptedAsync("CHANNEL-REF-1");
        }
    }
}
