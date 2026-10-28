package com.feige.v2.money;

import static com.feige.v2.money.support.MoneyWorld.TENANT;
import static com.feige.v2.money.support.MoneyWorld.cny;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.money.domain.settlement.SettlementRecord;
import com.feige.v2.money.port.PayoutGateway;
import com.feige.v2.money.support.MoneyWorld;

/**
 * 真实出款接通后的 fail-closed 语义：没有收款人渠道标识时不得跳过渠道预检直接记账。
 *
 * <p>旧实现的跳过条件是 {@code payeeIdentifier != null && configured}：一旦上游解析失败
 * （例如把钱包账户 id 当身份账户 id 查 openid），网关已接通也会静默走"人工打款"口径，
 * 结算单被推进 SETTLED 而渠道侧从未打款。这里把"已接通 + 无标识"钉成 503 且状态不动。
 */
@DisplayName("提现真实出款：缺收款人标识必须 fail-closed")
class WithdrawalPayoutFailClosedTest {

    private final MoneyWorld world = new MoneyWorld();
    private final PublicId buyer = PublicId.random();
    private final PublicId operator = PublicId.random();

    @Test
    @DisplayName("configured=true 且 payeeIdentifier=null：拒付、保持 PENDING、冻结不释放")
    void configuredGatewayWithoutPayeeIdentifierRefusesToSettle() {
        var wallet = world.userWallet(TENANT, buyer);
        world.paidTopUp(buyer, wallet.accountId(), 5_000);
        var withdrawal = world.wallet.requestWithdrawal(TENANT, wallet.accountId(), cny(1_000),
                world.nextKey("wd-fail-closed"), operator, "t");

        AtomicInteger payouts = new AtomicInteger();
        world.settlements.setPayoutGateway(new PayoutGateway() {
            @Override
            public boolean configured() {
                return true;
            }

            @Override
            public PayoutAck payout(PayoutRequest request) {
                payouts.incrementAndGet();
                return PayoutAck.acceptedSync("ch-" + request.idempotencyKey());
            }
        });

        Throwable thrown = catchThrowable(() -> world.wallet.completeWithdrawal(
                withdrawal.withdrawalId(), operator, null));
        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).isEqualTo(ErrorCode.CAPABILITY_NOT_CONFIGURED);

        SettlementRecord record = world.settlementStore.requireById(withdrawal.withdrawalId());
        assertThat(record.state()).as("未打款不得推进为已出款").isEqualTo(SettlementRecord.State.PENDING);
        assertThat(world.frozen(wallet.accountId())).as("冻结额保持原样").isEqualTo(cny(1_000));
        assertThat(payouts).as("渠道一次都没被调用").hasValue(0);

        // 补齐标识后同一条 PENDING 可以正常放款：预检通过且只调用一次渠道。
        var settled = world.wallet.completeWithdrawal(withdrawal.withdrawalId(), operator, "openid-1");
        assertThat(settled.state()).isEqualTo(SettlementRecord.State.SETTLED);
        assertThat(payouts).hasValue(1);
    }
}
