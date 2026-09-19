package com.feige.v2.money.port;

import com.feige.v2.kernel.error.ErrorCode;

/**
 * {@link CallbackSignatureVerifier} 的<b>拒绝式</b>实现：未配置微信支付的环境里，
 * 供应商回调在验签入口就显式失败（{@code CAPABILITY_NOT_CONFIGURED}，HTTP 503），
 * 供应商按非 2xx 自动重试——配置补齐后重试自然恢复，不需要人工干预。
 *
 * <p>为什么不是返回 {@code Translation.reject(...)}：reject 会被交付层映射成
 * {@code PAYMENT_CALLBACK_SIGNATURE_INVALID}（400），把"能力未配置"伪装成
 * "报文签名非法"——运维排障与供应商侧告警都会被误导。两者必须是不同的错误。
 * 也不允许"跳过验签放行"：未验签报文的商户号与金额都不可信，放进收件箱就是
 * 给伪造报文开了资金通道。
 *
 * <p>与 {@link UnconfiguredPaymentGateway} 同款约束：feige-money 无日志依赖，
 * 本类不打印日志；装配处（V2MoneyConfiguration）注册本 Bean 时负责打 WARN。
 * {@code feige.v2.payment.wechat.enabled=true} 时由
 * {@code WechatPayV3CallbackVerifier}（V2InfrastructureConfiguration 注册）替换本实现。
 */
public final class UnconfiguredCallbackSignatureVerifier implements CallbackSignatureVerifier {

    private static final String WHY = "当前环境未配置微信支付验签材料（feige.v2.payment.wechat.enabled 未开启），"
            + "回调验签拒绝执行，报文不进收件箱也不产生任何资金事实";

    @Override
    public Translation verify(RawCallback callback) {
        throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of(WHY);
    }
}
