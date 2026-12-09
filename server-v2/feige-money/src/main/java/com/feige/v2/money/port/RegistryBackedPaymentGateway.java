package com.feige.v2.money.port;

import java.time.LocalDate;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.money.config.RuntimeChannelRegistry;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.RefundOrder;

/**
 * 注册表背书的出站端口：每次调用解析"当前"网关（环境播种或后台保险柜换入），
 * 让渠道凭据的保存/启停无需重启即时生效。未注册渠道按缺配置 503——与启动期
 * 拒绝式桩同一语义，只是裁决点从装配期挪到了调用期。
 */
public final class RegistryBackedPaymentGateway implements PaymentGatewayPort {

    private final RuntimeChannelRegistry registry;

    public RegistryBackedPaymentGateway(RuntimeChannelRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    @Override
    public boolean supports(PaymentChannel channel) {
        return registry.gatewayOf(channel).map(gateway -> gateway.supports(channel)).orElse(false);
    }

    @Override
    public boolean verifySignature(ChannelCallback callback) {
        return registry.gatewayOf(callback.channel())
                .map(gateway -> gateway.verifySignature(callback))
                .orElse(false);
    }

    @Override
    public CheckoutTicket createPayment(PaymentOrder order) {
        return delegate(channelOf(order), "统一下单").createPayment(order);
    }

    @Override
    public PaymentStatus queryPayment(PaymentOrder order) {
        return delegate(channelOf(order), "支付查询").queryPayment(order);
    }

    @Override
    public RefundReceipt refund(RefundOrder refund) {
        return delegate(refund == null ? null : refund.channel(), "申请退款").refund(refund);
    }

    @Override
    public RefundReceipt queryRefund(String outRefundNo) {
        // 单号无法定位渠道：多渠道路由下与静态装配同一限制，要求走 queryRefund(RefundOrder)。
        throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of(
                "退款查询必须携带退款单聚合（queryRefund(RefundOrder)）：单号缺少渠道无法路由");
    }

    @Override
    public RefundReceipt refundLatePayment(PaymentOrder order) {
        return delegate(channelOf(order), "晚付退款").refundLatePayment(order);
    }

    @Override
    public StatementPage fetchStatement(PaymentChannel channel, String merchantId, LocalDate statementDate,
                                        String cursor) {
        return delegate(channel, "账单拉取").fetchStatement(channel, merchantId, statementDate, cursor);
    }

    @Override
    public boolean canImportStatements() {
        return registry.snapshot().values().stream().anyMatch(entry -> entry.gateway().canImportStatements());
    }

    @Override
    public boolean canImportStatements(PaymentChannel channel) {
        return registry.gatewayOf(channel).map(gateway -> gateway.canImportStatements(channel)).orElse(false);
    }

    /** 空单据在"未装配"部署下按缺配置拒绝（与旧拒绝式桩同语义），不给 NPE。 */
    private static PaymentChannel channelOf(PaymentOrder order) {
        return order == null ? null : order.channel();
    }

    private PaymentGatewayPort delegate(PaymentChannel channel, String action) {
        return registry.gatewayOf(channel).orElseThrow(() -> ErrorCode.CAPABILITY_NOT_CONFIGURED.of(
                "渠道 " + channel + " 未装配（" + action + "）：请保存凭据或在后台启用该渠道"));
    }

    /** 供装配测试断言"当前换入的是谁"；不参与资金判定。 */
    public Map<PaymentChannel, RuntimeChannelRegistry.RegisteredChannel> current() {
        return registry.snapshot();
    }
}
