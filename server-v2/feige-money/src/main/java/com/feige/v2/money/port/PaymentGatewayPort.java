package com.feige.v2.money.port;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.RefundOrder;

/**
 * 支付渠道出口。
 *
 * <p>本端口的方法<b>只能由 durable command worker 调用</b>（见 {@link DurableJobPort}）：
 * 事务提交回调里发起 HTTP 是禁止的——进程在提交后、调用前崩溃就会留下"本地有单、渠道无单"，
 * 反过来则会重复扣款。实现方必须设置连接/读取超时、重试上限与熔断。
 */
public interface PaymentGatewayPort {

    boolean supports(PaymentChannel channel);

    /**
     * 验签。实现方持有渠道公钥/平台证书；领域层不接触任何密码学细节。
     *
     * @return 签名与报文一致才返回 {@code true}
     */
    boolean verifySignature(ChannelCallback callback);

    /** 向渠道下单，取得收银台/预支付参数。 */
    CheckoutTicket createPayment(PaymentOrder order);

    /** 主动查询渠道事实：用于回调丢失、超时关单前后的二次确认。 */
    PaymentStatus queryPayment(PaymentOrder order);

    /** 发起渠道退款。返回 PROCESSING/UNKNOWN 都不代表失败，必须继续查询而非重发。 */
    RefundReceipt refund(RefundOrder refund);

    /**
     * 查询渠道退款结果（{@code CHANNEL_QUERY_REFUND} 的出口）。
     *
     * @param outRefundNo 我方退款单号——与 {@code refund(...)} 提交时用的 {@code out_refund_no} 同源
     */
    RefundReceipt queryRefund(String outRefundNo);

    /**
     * 渠道感知的退款查询：退款单自带渠道事实，多渠道路由（{@code ChannelRoutingPaymentGateway}）
     * 靠它定位渠道网关。渠道网关实现方一般无需覆盖——默认退化到仅凭退款号的旧签名；
     * 只有路由组合器必须覆盖。
     */
    default RefundReceipt queryRefund(RefundOrder refund) {
        return queryRefund(refund.refundId().value());
    }

    /**
     * 关单后渠道仍收款的原路退回（{@code CHANNEL_REFUND_LATE_PAYMENT} 的出口，补偿路径）。
     *
     * <p>这条路径<b>没有本地退款单</b>：订单关单时资金从未入账，渠道退回的每一分钱都是
     * "从未在账本上出现过的钱"，落退款单反而会凭空多出一条待退科目分录。出款号由
     * 订单号确定性派生（实现方约定），同一订单重复执行在渠道侧天然去重。
     */
    RefundReceipt refundLatePayment(PaymentOrder order);

    /**
     * 拉取渠道账单行（{@code IMPORT_CHANNEL_STATEMENT} 的取数半区）。
     * 落库由 {@link ChannelStatementStore} 承担——对账只读本地表，绝不现场调渠道。
     *
     * @param cursor 翻页游标；首次传 {@code null}，实现方翻完时返回 {@code nextCursor=null}
     */
    StatementPage fetchStatement(PaymentChannel channel, String merchantId, LocalDate statementDate,
                                 String cursor);

    /** 是否具备账单拉取能力；调度层据此决定要不要排产 IMPORT_CHANNEL_STATEMENT。 */
    default boolean canImportStatements() {
        return false;
    }

    default boolean canImportStatements(PaymentChannel channel) {
        return supports(channel) && canImportStatements();
    }

    /**
     * 晚付原路退款的商户退款号约定：由订单号确定性派生。实现方提交、应用层审计与
     * 查询对齐共用这一个派生式——两侧各写一份迟早漂移。
     */
    static String latePaymentRefundNo(PublicId orderId) {
        return "latepay-" + orderId.value();
    }

    /**
     * 渠道回调的规范化事实（由 adapter 解析原始报文得到）。
     *
     * @param payloadDigest 规范化报文摘要，用于收件箱去重
     * @param rawPayload    原始报文，仅用于验签，不得进入日志
     */
    record ChannelCallback(
            long tenantId,
            PublicId paymentOrderId,
            PaymentChannel channel,
            String channelTransactionId,
            String merchantId,
            Money paidAmount,
            ChannelPayOutcome outcome,
            Instant channelNotifiedAt,
            String notifyId,
            String payloadDigest,
            String rawPayload,
            String signature) {

        public ChannelCallback {
            Objects.requireNonNull(channel, "channel");
            if (tenantId <= 0) {
                throw ErrorCode.TENANT_CONTEXT_MISSING.of("回调适配器必须解析出租户（商户号归属）");
            }
            if (channelTransactionId == null || channelTransactionId.isBlank()) {
                throw ErrorCode.PAYMENT_CALLBACK_SIGNATURE_INVALID.of("回调缺少渠道交易号");
            }
            Objects.requireNonNull(outcome, "outcome");
            if (payloadDigest == null || payloadDigest.isBlank()) {
                throw ErrorCode.VALIDATION_FAILED.of("回调缺少报文摘要，无法去重");
            }
        }
    }

    enum ChannelPayOutcome {
        /** 渠道确认收款。 */
        PAID,
        /** 渠道确认失败/用户取消。 */
        FAILED,
        /** 待支付中间态。 */
        PENDING
    }

    enum ChannelRefundOutcome {
        SUCCEEDED, PROCESSING, FAILED, UNKNOWN
    }

    record CheckoutTicket(String channelTransactionId, Instant expiresAt, Map<String, String> clientParams) {
        public CheckoutTicket {
            if (channelTransactionId == null || channelTransactionId.isBlank()) {
                throw new GatewayUnavailableException("渠道未返回交易号", null);
            }
            clientParams = Map.copyOf(clientParams == null ? Map.of() : clientParams);
        }
    }

    /** 查询结果：{@code UNKNOWN} 表示渠道不可达或报文无法判定，调用方只能重试，不得改状态。 */
    record PaymentStatus(ChannelPayOutcome outcome, String channelTransactionId, Money paidAmount, Instant paidAt) {

        public static PaymentStatus unknown() {
            return new PaymentStatus(null, null, null, null);
        }

        public boolean isPaid() {
            return outcome == ChannelPayOutcome.PAID;
        }
    }

    record RefundReceipt(String channelRefundId, ChannelRefundOutcome outcome, Money refundedAmount, String rawCode) {
        public RefundReceipt {
            Objects.requireNonNull(outcome, "outcome");
        }

        public static RefundReceipt unknown() {
            return new RefundReceipt(null, ChannelRefundOutcome.UNKNOWN, null, "UNKNOWN");
        }
    }

    /** 渠道账单的一页；行结构复用 {@link ReconciliationPort.ChannelStatementLine}（同一事实，两侧共享）。 */
    record StatementPage(List<ReconciliationPort.ChannelStatementLine> lines, String nextCursor) {

        public StatementPage {
            lines = lines == null ? List.of() : List.copyOf(lines);
        }

        public boolean hasMore() {
            return nextCursor != null && !nextCursor.isBlank();
        }
    }
}
