package com.feige.v2.money.port;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;

/**
 * {@link PayoutGateway} 的<b>拒绝式</b>实现：未接通真实出款渠道时，每一笔提现出款请求都显式失败
 * （{@code CAPABILITY_NOT_CONFIGURED}，HTTP 503）。
 *
 * <p>为什么不"先记已打款、接了渠道再补"：出款直接动真钱。假装成功会把 PENDING 提现标成"已到账"，
 * 而商户/银行侧从未打款——这类假账只能人工追款，且无法向学生解释。503 由调用方/重试器重放，
 * 配置补齐后同一条幂等键自动自愈。
 *
 * <p>放在 {@code port} 包（与 {@link UnconfiguredPaymentGateway} 同）：feige-money 不引 slf4j，
 * 注册本 Bean 的装配处必须打 WARN。真实接入微信商家转账/银行代发后，用真实适配器 {@code @Primary}
 * 替换本 Bean，方法体替换指引见 {@code docs/operations/V2-PAYOUT-INTEGRATION.md}。
 */
public final class UnconfiguredPayoutGateway implements PayoutGateway {

    private static final String WHY = "当前环境未配置真实出款渠道（微信商家转账到零钱 / 银行代发），"
            + "提现出款请求一律 503 拒绝而不是假装已打款；冻结资金保持冻结，配置补齐后幂等重试";

    @Override
    public boolean configured() {
        return false;
    }

    @Override
    public PayoutAck payout(PayoutRequest request) {
        throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of(
                "提现出款渠道未配置（withdrawalId=" + request.withdrawalId() + "）：" + WHY);
    }
}
