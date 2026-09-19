package com.feige.v2.money.port;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.RefundOrder;

import java.time.LocalDate;

/**
 * {@link PaymentGatewayPort} 的<b>拒绝式</b>实现：部署环境没有配置任何支付渠道时，
 * 渠道调用每一条路径都显式失败（{@code CAPABILITY_NOT_CONFIGURED}，HTTP 503）。
 *
 * <p>为什么不是"先记本地单、等接了渠道再补扣款"：支付渠道出口只会被 durable command worker
 * 调用（端口契约），调用即意味着本地已有支付订单在等渠道受理。假装受理成功会让用户看到
 * "支付中"的假单，而渠道侧永远不会收到请求——这类假单只能人工清理，且无法向用户解释。
 * 宁可在 worker 第一次重放时就以 503 响铃，把故障压回发布窗口。
 *
 * <p>方法语义：
 * <ul>
 *   <li>{@link #supports} 返回 {@code false}——结构性事实：本实现不支持任何渠道，
 *       供按渠道分派的调用方做正确路由，而不是炸在探测性查询上；</li>
 *   <li>其余四个方法全部抛 {@code CAPABILITY_NOT_CONFIGURED}——它们是资金动作出口，
 *       必须区分"验签失败/渠道拒绝"与"能力未配置"，回执码不同（400 vs 503），
 *       供应商与 worker 的重试语义也不同（503 会重试，一旦配置补齐即自愈）。</li>
 * </ul>
 *
 * <p>放在 {@code port} 包而不是 infrastructure：feige-money 只依赖 kernel 与 contracts
 * （无 slf4j），本类因此不打印日志；装配处（feige-bootstrap 的 V2MoneyConfiguration）
 * 注册本 Bean 时必须打一条 WARN，避免"看起来已接入渠道"的错觉。
 * 配置 {@code feige.v2.payment.wechat.enabled=true} 后由真实网关
 * （{@code WechatPayGateway}）替换本实现。
 */
public final class UnconfiguredPaymentGateway implements PaymentGatewayPort {

    private static final String WHY = "当前环境未配置任何支付渠道（feige.v2.payment.wechat.enabled 未开启），"
            + "渠道下单/查询/退款/回调确认一律拒绝受理，而不是静默降级";

    @Override
    public boolean supports(PaymentChannel channel) {
        return false;
    }

    @Override
    public boolean verifySignature(ChannelCallback callback) {
        throw refuse("verifySignature");
    }

    @Override
    public CheckoutTicket createPayment(PaymentOrder order) {
        throw refuse("createPayment");
    }

    @Override
    public PaymentStatus queryPayment(PaymentOrder order) {
        throw refuse("queryPayment");
    }

    @Override
    public RefundReceipt refund(RefundOrder refund) {
        throw refuse("refund");
    }

    @Override
    public RefundReceipt queryRefund(String outRefundNo) {
        throw refuse("queryRefund");
    }

    @Override
    public RefundReceipt refundLatePayment(PaymentOrder order) {
        throw refuse("refundLatePayment");
    }

    @Override
    public StatementPage fetchStatement(PaymentChannel channel, String merchantId, LocalDate statementDate,
                                        String cursor) {
        throw refuse("fetchStatement");
    }

    private static V2Exception refuse(String operation) {
        return ErrorCode.CAPABILITY_NOT_CONFIGURED.of("支付渠道出口不可用（" + operation + "）：" + WHY);
    }
}
