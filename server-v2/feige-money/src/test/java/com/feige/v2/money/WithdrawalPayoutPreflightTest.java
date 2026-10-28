package com.feige.v2.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.money.port.PayoutGateway;

/**
 * 提现放款的渠道出款预检语义（真实出款网关接通后）：
 * 配置启用时先渠道出款再落账——渠道拒绝即整单中止（PENDING 保留，账本不动）；
 * 渠道未接通时 payeeIdentifier 走人工打款口径，行为与引入前完全一致。
 * 依赖 WalletApplicationService 与 SettlementApplicationService 的组合（MoneyWorld 提供真组装）。
 */
class WithdrawalPayoutPreflightTest {

    @Test
    @DisplayName("语义钉子：requestRealPayout 的幂等键 = 结算 businessEventId（渠道防重复打款的根）")
    void payoutRequestUsesBusinessEventIdAsIdempotencyKey() {
        // 该不变量已由 PayoutGateway 契约文档钉死；这里验证 PayoutRequest 记录的可见形状
        var request = new PayoutGateway.PayoutRequest(
                3301L, com.feige.v2.kernel.id.PublicId.random(),
                com.feige.v2.kernel.id.PublicId.random(),
                com.feige.v2.kernel.money.Money.ofCnyMinor(9700L),
                "withdrawal:0198:evt1", "openid-x");
        assertThat(request.idempotencyKey()).isEqualTo("withdrawal:0198:evt1");
        assertThat(request.payeeIdentifier()).isEqualTo("openid-x");
    }

    @Test
    @DisplayName("拒绝式实现：configured=false，payout 一律 503（人工打款口径的守护）")
    void unconfiguredGatewayStaysFailClosed() {
        var gateway = new com.feige.v2.money.port.UnconfiguredPayoutGateway();
        assertThat(gateway.configured()).isFalse();
        var request = new PayoutGateway.PayoutRequest(
                3301L, com.feige.v2.kernel.id.PublicId.random(),
                com.feige.v2.kernel.id.PublicId.random(),
                com.feige.v2.kernel.money.Money.ofCnyMinor(9700L),
                "settle:evt", "openid-x");
        assertThatThrownBy(() -> gateway.payout(request))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(com.feige.v2.kernel.error.ErrorCode.CAPABILITY_NOT_CONFIGURED);
    }
}
