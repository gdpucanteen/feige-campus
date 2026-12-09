package com.feige.v2.money.port;

import java.time.LocalDate;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.RefundOrder;

/**
 * 多渠道网关的路由组合器：按订单/回调的渠道把出站调用与回调二次确认交给该渠道自己的网关。
 *
 * <p>与 {@link ChannelRoutingCallbackVerifier} 同一动机：每个渠道网关只支持自己的渠道
 * （{@code supports} 只是为了让"渠道不匹配"可被静态发现），"哪些渠道已接入"是装配期事实。
 * 未装配渠道的出站调用抛 {@code CAPABILITY_NOT_CONFIGURED}——durable job 重放会在
 * 配置补齐后自愈；回调二次确认对未装配渠道返回 {@code false}（资金判定必须保守，
 * 收件箱按验签失败落 REJECTED，绝不给未装配渠道放行）。
 */
public final class ChannelRoutingPaymentGateway implements PaymentGatewayPort {

    private final Map<PaymentChannel, PaymentGatewayPort> routes;

    /** @param routes 渠道 → 该渠道的网关；至少一条路由 */
    public ChannelRoutingPaymentGateway(Map<PaymentChannel, PaymentGatewayPort> routes) {
        Map<PaymentChannel, PaymentGatewayPort> copy = Map.copyOf(Objects.requireNonNull(routes, "routes"));
        if (copy.isEmpty()) {
            throw new IllegalArgumentException("支付网关路由至少要有一条渠道");
        }
        copy.forEach((channel, gateway) -> {
            Objects.requireNonNull(channel, "渠道键");
            Objects.requireNonNull(gateway, "渠道网关");
        });
        this.routes = copy;
    }

    @Override
    public boolean supports(PaymentChannel channel) {
        return routes.containsKey(channel);
    }

    @Override
    public boolean verifySignature(ChannelCallback callback) {
        Objects.requireNonNull(callback, "callback");
        PaymentGatewayPort gateway = routes.get(callback.channel());
        return gateway != null && gateway.verifySignature(callback);
    }

    @Override
    public CheckoutTicket createPayment(PaymentOrder order) {
        Objects.requireNonNull(order, "order");
        return routeFor(order.channel(), "下单").createPayment(order);
    }

    @Override
    public PaymentStatus queryPayment(PaymentOrder order) {
        Objects.requireNonNull(order, "order");
        return routeFor(order.channel(), "支付查询").queryPayment(order);
    }

    @Override
    public RefundReceipt refund(RefundOrder refund) {
        Objects.requireNonNull(refund, "refund");
        return routeFor(refund.channel(), "退款").refund(refund);
    }

    @Override
    public RefundReceipt queryRefund(String outRefundNo) {
        Objects.requireNonNull(outRefundNo, "outRefundNo");
        // 退款号本身不带渠道信息：只有单渠道路由时能确定性应答，多渠道必须走
        // {@link #queryRefund(RefundOrder)}（调用方手里有退款单，退款单知道自己的渠道）。
        if (routes.size() == 1) {
            return routes.values().iterator().next().queryRefund(outRefundNo);
        }
        throw ErrorCode.CAPABILITY_NOT_CONFIGURED
                .of("多渠道路由下退款查询必须携带退款单以定位渠道（queryRefund(RefundOrder)）");
    }

    @Override
    public RefundReceipt queryRefund(RefundOrder refund) {
        Objects.requireNonNull(refund, "refund");
        return routeFor(refund.channel(), "退款查询").queryRefund(refund.refundId().value());
    }

    @Override
    public RefundReceipt refundLatePayment(PaymentOrder order) {
        Objects.requireNonNull(order, "order");
        return routeFor(order.channel(), "晚付原路退款").refundLatePayment(order);
    }

    @Override
    public StatementPage fetchStatement(PaymentChannel channel, String merchantId, LocalDate statementDate,
                                        String cursor) {
        Objects.requireNonNull(channel, "channel");
        return routeFor(channel, "账单拉取").fetchStatement(channel, merchantId, statementDate, cursor);
    }

    @Override
    public boolean canImportStatements() {
        return routes.values().stream().anyMatch(PaymentGatewayPort::canImportStatements);
    }

    @Override
    public boolean canImportStatements(PaymentChannel channel) {
        return routes.containsKey(channel) && routes.get(channel).canImportStatements(channel);
    }

    private PaymentGatewayPort routeFor(PaymentChannel channel, String action) {
        PaymentGatewayPort gateway = routes.get(channel);
        if (gateway == null) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("渠道 " + channel + " 未装配网关，" + action + "拒绝执行");
        }
        return gateway;
    }
}
