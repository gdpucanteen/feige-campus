package com.feige.v2.money.port;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * 提现真实出款轨道端口（F）：把账本里"冻结→出账"的内部事实，兑换成商户/银行渠道把真钱打到
 * 收款人钱包/银行卡的外部动作。
 *
 * <p><b>这是一道尚未接通的外部依赖</b>：收单（微信支付/天阙）已落地，出款（微信商家转账到零钱 /
 * 企业付款到银行卡 / 银行代发）需要商户号开通相应产品、拿到对公凭证与回调地址。本端口只定义
 * 骨架、接入点与 fail-closed 语义，真实适配器方法体由接入方按渠道文档替换。
 *
 * <p>fail-closed 纪律（与 {@link UnconfiguredPaymentGateway} 同理由）：
 * <ul>
 *   <li>未接通渠道时 {@link UnconfiguredPayoutGateway} 对每一笔出款请求抛
 *       {@code CAPABILITY_NOT_CONFIGURED}（HTTP 503），<b>绝不假装已出款</b>——假装成功会让
 *       用户看到"已到账"而渠道侧从未打款，只能人工追款；</li>
 *   <li>拒绝发生在把结算单推进"已出款"终态<b>之前</b>：503 时冻结分录保持冻结、结算单保持 PENDING，
 *       不冻结新资金、不误记资金去向，配置补齐后重试同一条幂等键即可。</li>
 * </ul>
 *
 * <p>幂等：{@link PayoutRequest#idempotencyKey()} 即结算单的 businessEventId，渠道适配器必须用它做
 * 商户单号幂等——网络重试不得打两次款。渠道返回异步受理（{@link Status#ACCEPTED_ASYNC}）时，
 * 最终到账以渠道回调为准（接入侧需补 transfer-notify-url 的验签路由，与收单回调同一收件箱）。
 */
public interface PayoutGateway {

    /** 是否接了真实出款渠道（供管理端状态页如实展示，避免"已开通提现"的错觉）。 */
    boolean configured();

    /**
     * 请求一笔真实出款。
     *
     * @throws com.feige.v2.kernel.error.V2Exception {@code CAPABILITY_NOT_CONFIGURED}(503) 当未接渠道；
     *         其它渠道级失败（余额不足/收款人信息有误）由适配器按可重试/不可重试区分抛出
     */
    PayoutAck payout(PayoutRequest request);

    /** 出款请求（内部结算事实 → 渠道报文）。 */
    record PayoutRequest(
            long tenantId,
            PublicId withdrawalId,
            PublicId payeeAccountId,
            Money amount,
            /** 商户单号幂等键 = 结算单 businessEventId；渠道据此防重复打款。 */
            String idempotencyKey,
            /** 收款人外部标识：微信 openid 或银行卡号掩码（适配器解密/脱敏处理，本端口不判格式）。 */
            String payeeIdentifier) {
    }

    /** 渠道受理回执。 */
    record PayoutAck(String channelRef, Status status, String message) {

        public static PayoutAck acceptedSync(String channelRef) {
            return new PayoutAck(channelRef, Status.COMPLETED_SYNC, null);
        }

        public static PayoutAck acceptedAsync(String channelRef) {
            return new PayoutAck(channelRef, Status.ACCEPTED_ASYNC, "等待渠道回调确认到账");
        }
    }

    enum Status {
        /** 渠道同步确认已到账（少见；多数转账是异步）。 */
        COMPLETED_SYNC,
        /** 渠道已受理，最终到账以 transfer 回调为准。 */
        ACCEPTED_ASYNC
    }
}
