package com.feige.v2.commerce.domain.trade;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.support.ArbitrationCase;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.support.OrderTimeoutPolicy;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.support.SettlementState;
import com.feige.v2.commerce.domain.support.StateAxes;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * 二手担保交易聚合（主执行文档 §1.3-1、附录 A「订单/支付/发货/担保/放款分开建模」）。
 *
 * <p>V1 用一个 {@code status} 字符串同时表达"付了款、发了货、放了款、退了款"，任何新组合都要造新常量，
 * 白名单一旦漏配就出现"发货后直接退款""重复放款"。本聚合把这五件事拆成独立状态轴：
 * {@link TradeOrderState 主流程} / {@link PaymentState 付款} / {@link TradeShippingState 物流} /
 * {@link TradeEscrowState 担保资金位置} / {@link SettlementState 放款进度}。
 *
 * <p>不变量分三层强制执行，任何一层都不可绕过：
 * <ol>
 *   <li>{@link #checkInvariants} 在构造期校验状态组合是否自洽——适配器即使写出错误的还原 SQL，
 *       也得不到一个"已发货却已全额退款"的对象；</li>
 *   <li>{@link #with} 是唯一能产出新状态的地方，五根轴的迁移合法性全部在此收敛，
 *       因此不存在"另开一个方法直改状态"的旁路；</li>
 *   <li>每个迁移方法要求 {@code expectedState + expectVersion}（条件 + version CAS），
 *       适配器据此拼 {@code WHERE order_state = ? AND version = ?}，影响行数为 0 即并发失败。</li>
 * </ol>
 *
 * <p>对象不可变：迁移产出新实例、{@code version} 递增，因此不存在"读到半个状态"的中间态。
 */
public record SecondhandOrder(
        PublicId orderId,
        long tenantId,
        String orderNo,
        PublicId listingId,
        PublicId sellerId,
        PublicId buyerId,
        String itemTitle,
        Money price,
        Money paidAmount,
        Money refundedAmount,
        PublicId payerAccountId,
        PublicId holdingAccountId,
        TradeOrderState orderState,
        PaymentState paymentState,
        TradeShippingState shippingState,
        TradeEscrowState escrowState,
        SettlementState settlementState,
        Instant createdAt,
        Instant paidAt,
        Instant shippedAt,
        Instant receivedAt,
        Instant completedAt,
        Instant cancelledAt,
        Instant closedAt,
        long version,
        List<ArbitrationCase> arbitrations,
        PublicId pendingRefundTicket,
        /**
         * 买家申请退款时主张的金额（requestRefund 冻结）。卖家未响应时超时自动审批按此额退，
         * 而不是按毛额全退。NULL = 当前没有待审批的买家退款申请（已审批/已回执/未申请）。
         */
        Money pendingRefundAmount,
        String pickupAddress,
        String remark,
        String carrierCode,
        String trackingNo,
        String shipNote,
        /**
         * 卖家拒绝退款申请的时刻与理由（V127）。非空表示最近一次退款申请被卖家否决，
         * 订单已回到"已付款待发货"；买家据此看到否决原因并决定重新申请或走仲裁。
         * NULL = 从未被拒绝/已发起新的退款申请（新申请清除旧否决事实）。
         */
        Instant refundRejectedAt,
        String refundRejectReason,
        /** 商品本身是否为免费赠送，必须与订单买家实付分开冻结。 */
        boolean freeGift,
        /** 免费赠送单在创建时冻结的领取截止时刻；运营后续调参不追溯改变在途订单承诺。 */
        Instant giftClaimDeadlineAt) implements StateAxes {

    public static final String AGGREGATE_TYPE = "secondhand_order";

    public SecondhandOrder {
        orderId = Objects.requireNonNull(orderId, "orderId");
        orderNo = Invariant.requireText(orderNo, ErrorCode.VALIDATION_FAILED, "订单号不能为空");
        listingId = Objects.requireNonNull(listingId, "listingId");
        sellerId = Objects.requireNonNull(sellerId, "sellerId");
        buyerId = Objects.requireNonNull(buyerId, "buyerId");
        itemTitle = Invariant.requireText(itemTitle, ErrorCode.VALIDATION_FAILED, "商品标题不能为空");
        price = Objects.requireNonNull(price, "price");
        paidAmount = Objects.requireNonNull(paidAmount, "paidAmount");
        refundedAmount = Objects.requireNonNull(refundedAmount, "refundedAmount");
        orderState = Objects.requireNonNull(orderState, "orderState");
        paymentState = Objects.requireNonNull(paymentState, "paymentState");
        shippingState = Objects.requireNonNull(shippingState, "shippingState");
        escrowState = Objects.requireNonNull(escrowState, "escrowState");
        settlementState = Objects.requireNonNull(settlementState, "settlementState");
        createdAt = Objects.requireNonNull(createdAt, "createdAt");
        arbitrations = List.copyOf(Objects.requireNonNull(arbitrations, "arbitrations"));
        // 交接留言是选填文本快照：空白折叠成 null（空串与"没填"必须是同一种状态，见 trimmedOrNull）。
        remark = trimmedOrNull(remark);
        shipNote = trimmedOrNull(shipNote);
        refundRejectReason = trimmedOrNull(refundRejectReason);
        Invariant.check(freeGift == (giftClaimDeadlineAt != null), ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "免费赠送订单必须且只能携带领取截止时刻");
        Invariant.check(refundRejectReason == null || refundRejectedAt != null, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "退款否决理由必须伴随否决时刻");
        checkInvariants(orderId, tenantId, price, freeGift, paidAmount, refundedAmount, payerAccountId, holdingAccountId,
                orderState, paymentState, shippingState, escrowState, settlementState, paidAt, shippedAt, receivedAt,
                completedAt, cancelledAt, closedAt, version, arbitrations, pendingRefundTicket, pendingRefundAmount);
    }

    /** 保留原完整构造形态；历史调用按既有领取截止快照恢复免费赠送语义。 */
    public SecondhandOrder(PublicId orderId, long tenantId, String orderNo, PublicId listingId, PublicId sellerId,
            PublicId buyerId, String itemTitle, Money price, Money paidAmount, Money refundedAmount,
            PublicId payerAccountId, PublicId holdingAccountId, TradeOrderState orderState, PaymentState paymentState,
            TradeShippingState shippingState, TradeEscrowState escrowState, SettlementState settlementState,
            Instant createdAt, Instant paidAt, Instant shippedAt, Instant receivedAt, Instant completedAt,
            Instant cancelledAt, Instant closedAt, long version, List<ArbitrationCase> arbitrations,
            PublicId pendingRefundTicket, Money pendingRefundAmount, String pickupAddress, String remark,
            String carrierCode, String trackingNo, String shipNote, Instant refundRejectedAt,
            String refundRejectReason, Instant giftClaimDeadlineAt) {
        this(orderId, tenantId, orderNo, listingId, sellerId, buyerId, itemTitle, price, paidAmount, refundedAmount,
                payerAccountId, holdingAccountId, orderState, paymentState, shippingState, escrowState, settlementState,
                createdAt, paidAt, shippedAt, receivedAt, completedAt, cancelledAt, closedAt, version, arbitrations,
                pendingRefundTicket, pendingRefundAmount, pickupAddress, remark, carrierCode, trackingNo, shipNote,
                refundRejectedAt, refundRejectReason, giftClaimDeadlineAt != null, giftClaimDeadlineAt);
    }

    /** 兼容既有直接构造调用；新下单路径必须显式传入学校当前策略生成的截止时刻。 */
    public SecondhandOrder(PublicId orderId, long tenantId, String orderNo, PublicId listingId, PublicId sellerId,
            PublicId buyerId, String itemTitle, Money price, Money paidAmount, Money refundedAmount,
            PublicId payerAccountId, PublicId holdingAccountId, TradeOrderState orderState, PaymentState paymentState,
            TradeShippingState shippingState, TradeEscrowState escrowState, SettlementState settlementState,
            Instant createdAt, Instant paidAt, Instant shippedAt, Instant receivedAt, Instant completedAt,
            Instant cancelledAt, Instant closedAt, long version, List<ArbitrationCase> arbitrations,
            PublicId pendingRefundTicket, Money pendingRefundAmount, String pickupAddress, String remark,
            String carrierCode, String trackingNo, String shipNote, Instant refundRejectedAt,
            String refundRejectReason) {
        this(orderId, tenantId, orderNo, listingId, sellerId, buyerId, itemTitle, price, paidAmount, refundedAmount,
                payerAccountId, holdingAccountId, orderState, paymentState, shippingState, escrowState, settlementState,
                createdAt, paidAt, shippedAt, receivedAt, completedAt, cancelledAt, closedAt, version, arbitrations,
                pendingRefundTicket, pendingRefundAmount, pickupAddress, remark, carrierCode, trackingNo, shipNote,
                refundRejectedAt, refundRejectReason, price.isZero(), defaultGiftDeadline(price, createdAt));
    }

    private static Instant defaultGiftDeadline(Money price, Instant createdAt) {
        return price != null && price.isZero()
                ? createdAt.plus(com.feige.v2.commerce.domain.policy.SecondhandTradeNodeSettings.DEFAULTS
                        .giftClaimWindow())
                : null;
    }

    /**
     * 状态组合不变量。必须在构造期完成，所以只能读参数：记录的紧凑构造器执行完才给字段赋值，
     * 若在构造器里调用实例方法读字段，看到的永远是 0/null。
     */
    private static void checkInvariants(PublicId orderId, long tenantId, Money price, boolean freeGift,
                                        Money paidAmount,
                                        Money refundedAmount, PublicId payerAccountId, PublicId holdingAccountId,
                                        TradeOrderState orderState, PaymentState paymentState,
                                        TradeShippingState shippingState, TradeEscrowState escrowState,
                                        SettlementState settlementState, Instant paidAt, Instant shippedAt,
                                        Instant receivedAt, Instant completedAt, Instant cancelledAt, Instant closedAt,
                                        long version, List<ArbitrationCase> arbitrations,
                                        PublicId pendingRefundTicket, Money pendingRefundAmount) {
        boolean needsPayment = price.isPositive();
        Invariant.check(tenantId > 0, ErrorCode.TENANT_CONTEXT_MISSING, "订单缺少租户归属");
        Invariant.check(version >= 1, ErrorCode.VALIDATION_FAILED, "订单版本必须从 1 起: " + version);
        Invariant.check(!price.isNegative(), ErrorCode.VALIDATION_FAILED, "订单金额不得为负");
        Invariant.check(!refundedAmount.isNegative(), ErrorCode.VALIDATION_FAILED, "累计退款不得为负");
        Invariant.check(!refundedAmount.isGreaterThan(paidAmount), ErrorCode.REFUND_EXCEEDS_PAID,
                "累计退款 " + refundedAmount + " 超过实付 " + paidAmount);
        Invariant.check(!paidAmount.isGreaterThan(price), ErrorCode.PAYMENT_CALLBACK_AMOUNT_MISMATCH,
                "实付 " + paidAmount + " 超过应付 " + price);
        for (Money money : List.of(price, paidAmount, refundedAmount)) {
            Invariant.check(Money.CNY.equals(money.currency()), ErrorCode.VALIDATION_FAILED,
                    "交易域金额币种必须为 CNY: " + money);
        }
        if (!needsPayment) {
            Invariant.check(paymentState == PaymentState.UNPAID, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                    "0 元订单不存在付款进度");
            Invariant.check(escrowState == TradeEscrowState.NONE, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                    "0 元订单不存在担保持有资金");
            boolean internalSubsidySettlement = !freeGift && orderState == TradeOrderState.COMPLETED
                    && escrowState == TradeEscrowState.NONE;
            Invariant.check(settlementState == SettlementState.NOT_SETTLED || internalSubsidySettlement,
                    ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                    "零实付订单只允许已完成交付的非赠送补贴单记录内部结算");
        }
        if (paymentState == PaymentState.UNPAID) {
            Invariant.check(paidAmount.isZero() && payerAccountId == null,
                    ErrorCode.TRADE_STATE_TRANSITION_DENIED, "未付款态不得携带实付金额或付款账户");
        }
        if (paymentState.capturesFunds()) {
            Invariant.check(paidAmount.isPositive() && payerAccountId != null && holdingAccountId != null,
                    ErrorCode.TRADE_STATE_TRANSITION_DENIED, "已捕获资金态必须携带实付金额与双方账户");
        }
        if (pendingRefundTicket != null) {
            // 退款命令已投递、渠道回执未落：这个工单号是"在途"这件事在聚合里的唯一事实。
            // 没有它，同一笔在途退款可以被审核第二次（工单号是调用方给的，服务端没有登记处），
            // 而 refundable() 只看已落账的退款 ⇒ 两条命令都对着毛额通过。见 P0-F。
            Invariant.check(paymentState == PaymentState.REFUND_REQUESTED,
                    ErrorCode.TRADE_STATE_TRANSITION_DENIED, "在途退款工单必须伴随退款在途付款态");
        }
        if (pendingRefundAmount != null) {
            // 买家主张的退款额只在"已申请、尚未审批/回执"期间成立：必须伴随 REFUND_REQUESTED，
            // 且不超过当前可退余额（部分申请）。审批/回执落地后清空（applyRefund / requestRefund 收敛）。
            Invariant.check(paymentState == PaymentState.REFUND_REQUESTED,
                    ErrorCode.TRADE_STATE_TRANSITION_DENIED, "待审批退款金额必须伴随退款在途付款态");
            Invariant.checkSameCurrency(paidAmount, pendingRefundAmount, "待审批退款金额币种与订单不一致");
            Invariant.check(pendingRefundAmount.isPositive(), ErrorCode.REFUND_EXCEEDS_PAID,
                    "待审批退款金额必须为正");
            Invariant.check(!pendingRefundAmount.isGreaterThan(paidAmount.subtract(refundedAmount)),
                    ErrorCode.REFUND_EXCEEDS_PAID,
                    "待审批退款金额 " + pendingRefundAmount + " 超过可退余额 "
                            + paidAmount.subtract(refundedAmount));
        }
        if (paymentState == PaymentState.AUTHORIZED) {
            Invariant.check(escrowState == TradeEscrowState.NONE, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                    "预授权未捕获资金，担保态必须为 NONE");
        }
        if (orderState.inFulfilment() || orderState == TradeOrderState.COMPLETED) {
            // REFUND_REQUESTED 同样是"买家已实付、钱还在平台手上"：它只能从 PAID 迁入。
            // 仲裁裁决部分退款时订单留在履约态，只认 PAID/refunded() 会让 REFUND_PARTIAL
            // 这条分支在领域层就落不进聚合（W2-5 真库 IT 第一次跑到才暴露）。
            Invariant.check(paymentState == PaymentState.PAID
                            || paymentState == PaymentState.REFUND_REQUESTED || paymentState.refunded()
                            || !needsPayment,
                    ErrorCode.TRADE_STATE_TRANSITION_DENIED, "履约/完成态必须已完成付款");
        }
        if (orderState == TradeOrderState.SHIPPED || orderState == TradeOrderState.COMPLETED) {
            Invariant.check(shippingState.shippedOrLater(), ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                    "主流程已 " + orderState + " 但物流态仍为 NOT_SHIPPED");
            Invariant.check(shippedAt != null, ErrorCode.TRADE_STATE_TRANSITION_DENIED, "发货态缺少发货时间事实");
        }
        if (shippingState == TradeShippingState.RECEIVED) {
            Invariant.check(receivedAt != null, ErrorCode.TRADE_STATE_TRANSITION_DENIED, "签收态缺少签收时间");
            if (needsPayment) {
                Invariant.check(escrowState != TradeEscrowState.NONE, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                        "已签收的有款订单必须处于担保持有");
            }
        }
        if (orderState == TradeOrderState.COMPLETED) {
            Invariant.check(completedAt != null, ErrorCode.TRADE_STATE_TRANSITION_DENIED, "完成态缺少完成时间");
            // 已放款的单在售后窗口内仍可登记退货（裁决全额退款的前置事实是"货已退回"）：
            // 完成事实不变（货款已结），物流事实从 RECEIVED 推进到 RETURNED（V176）。
            Invariant.check(shippingState == TradeShippingState.RECEIVED
                            || (settlementState == SettlementState.SETTLED
                                    && shippingState == TradeShippingState.RETURNED),
                    ErrorCode.TRADE_STATE_TRANSITION_DENIED, "完成态必须是已签收");
        }
        if (orderState == TradeOrderState.CANCELLED) {
            Invariant.check(cancelledAt != null, ErrorCode.TRADE_STATE_TRANSITION_DENIED, "取消态缺少取消时间");
        }
        if (orderState == TradeOrderState.CLOSED) {
            Invariant.check(closedAt != null, ErrorCode.TRADE_STATE_TRANSITION_DENIED, "关闭态缺少关闭时间");
            Invariant.check(!paymentState.capturesFunds(), ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                    "已实付订单不能以关闭收尾");
        }
        if (escrowState == TradeEscrowState.RELEASED) {
            Invariant.check(settlementState == SettlementState.SETTLED, ErrorCode.TRADE_ESCROW_NOT_RELEASED,
                    "担保态 RELEASED 必须与结算态 SETTLED 一致");
            Invariant.check(orderState == TradeOrderState.COMPLETED, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                    "放款后订单必须是完成态");
        }
        if (settlementState == SettlementState.SETTLED) {
            boolean subsidyOnlySettlement = !price.isPositive() && !freeGift
                    && orderState == TradeOrderState.COMPLETED && escrowState == TradeEscrowState.NONE;
            Invariant.check(escrowState == TradeEscrowState.RELEASED || subsidyOnlySettlement,
                    ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                    "已结算订单必须已释放担保资金，或属于已完成的零实付补贴订单");
        }
        if (escrowState == TradeEscrowState.REFUNDED) {
            Invariant.check(paymentState == PaymentState.REFUNDED_FULL, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                    "担保态 REFUNDED 必须对应全额退款");
        }
        if (escrowState == TradeEscrowState.RELEASE_READY) {
            Invariant.check(shippingState.received() || hasExecutedReleaseRuling(arbitrations),
                    ErrorCode.SETTLEMENT_NOT_ELIGIBLE, "未签收且无放款裁决不得进入可放款状态");
        }
    }

    private static boolean hasExecutedReleaseRuling(List<ArbitrationCase> arbitrations) {
        return arbitrations.stream().anyMatch(c -> c.executed() && c.releaseRuled());
    }

    // ------------------------------------------------------------------ 开单

    /** 新开单：只建立主流程与"无资金、无物流"的事实，其余状态轴由后续迁移推进。 */
    public static SecondhandOrder open(NewOrder spec) {
        Invariant.check(!spec.sellerId().equals(spec.buyerId()), ErrorCode.VALIDATION_FAILED, "不能购买自己发布的商品");
        Invariant.check(Money.CNY.equals(spec.price().currency()), ErrorCode.VALIDATION_FAILED,
                "V2 交易域当前只支持 CNY 结算，收到币种 " + spec.price().currency());
        Invariant.check(!spec.price().isNegative(), ErrorCode.VALIDATION_FAILED, "订单金额不得为负: " + spec.price());
        return new SecondhandOrder(spec.orderId(), spec.tenantId(), spec.orderNo(), spec.listingId(),
                spec.sellerId(), spec.buyerId(), spec.itemTitle(), spec.price(),
                Money.ZERO_CNY, Money.ZERO_CNY, null, null,
                TradeOrderState.CREATED, PaymentState.UNPAID, TradeShippingState.NOT_SHIPPED,
                TradeEscrowState.NONE, SettlementState.NOT_SETTLED,
                spec.createdAt(), null, null, null, null, null, null, 1L, List.of(), null, null,
                trimmedOrNull(spec.pickupAddress()), spec.remark(), null, null, null, null, null,
                spec.freeGift(), spec.giftClaimDeadlineAt());
    }

    public record NewOrder(
            PublicId orderId,
            long tenantId,
            String orderNo,
            PublicId listingId,
            PublicId sellerId,
            PublicId buyerId,
            String itemTitle,
            Money price,
            Instant createdAt,
            String pickupAddress,
            String remark,
            boolean freeGift,
            Instant giftClaimDeadlineAt) {

        public NewOrder(PublicId orderId, long tenantId, String orderNo, PublicId listingId, PublicId sellerId,
                PublicId buyerId, String itemTitle, Money price, Instant createdAt, String pickupAddress,
                String remark, Instant giftClaimDeadlineAt) {
            this(orderId, tenantId, orderNo, listingId, sellerId, buyerId, itemTitle, price, createdAt,
                    pickupAddress, remark, price != null && price.isZero(), giftClaimDeadlineAt);
        }

        public NewOrder(PublicId orderId, long tenantId, String orderNo, PublicId listingId, PublicId sellerId,
                PublicId buyerId, String itemTitle, Money price, Instant createdAt, String pickupAddress,
                String remark) {
            this(orderId, tenantId, orderNo, listingId, sellerId, buyerId, itemTitle, price, createdAt, pickupAddress,
                    remark, price != null && price.isZero(), defaultGiftDeadline(price, createdAt));
        }
    }

    /** 自取地点快照：空白折叠成 {@code null}（选填事实，空串与"没填"必须是同一种状态）。 */
    private static String trimmedOrNull(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** 渠道到账事实：由支付上下文核对签名与金额后投递，交易域独立复核金额是否与订单一致。 */
    public record PaymentConfirmation(
            PublicId paymentId,
            Money paidAmount,
            PublicId payerAccountId,
            PublicId holdingAccountId,
            Instant at) {

        public PaymentConfirmation {
            paymentId = Objects.requireNonNull(paymentId, "paymentId");
            paidAmount = Objects.requireNonNull(paidAmount, "paidAmount");
            payerAccountId = Objects.requireNonNull(payerAccountId, "payerAccountId");
            holdingAccountId = Objects.requireNonNull(holdingAccountId, "holdingAccountId");
            at = Objects.requireNonNull(at, "at");
        }
    }

    /**
     * 发货凭证：{@code carrierCode} 是交付方式（EXPRESS/CAMPUS_PICKUP/IN_PERSON，与契约
     * {@code deliveryMode} 同一事实）；{@code trackingNo} 只对快递有意义——无运单交付
     * （当面交付/校内自取）允许缺省（trim 后为空即 {@code null}），"该不该有单号"的
     * 模式判定在应用服务（EXPRESS 缺单号 400），领域不认识模式词表。
     */
    public record ShipmentProof(String carrierCode, String trackingNo, String note, Instant at) {

        public ShipmentProof {
            carrierCode = Invariant.requireText(carrierCode, ErrorCode.VALIDATION_FAILED, "发货缺少承运商编码");
            trackingNo = trackingNo == null || trackingNo.isBlank() ? null : trackingNo.trim();
            note = trimmedOrNull(note);
            at = Objects.requireNonNull(at, "at");
        }
    }

    /** 退款工单：{@code ticketId} 决定退款幂等键粒度，使同一订单的多次部分退款可分别追溯。 */
    public record RefundTicket(PublicId ticketId, Money amount, String reason) {

        public RefundTicket {
            ticketId = Objects.requireNonNull(ticketId, "ticketId");
            amount = Objects.requireNonNull(amount, "amount");
            reason = Invariant.requireText(reason, ErrorCode.VALIDATION_FAILED, "退款必须写明原因");
        }
    }

    public record ArbitrationFiling(PublicId caseId, PublicId applicantId, PublicId respondentId, String claim,
                                    Instant filedAt) {
    }

    // ------------------------------------------------------------------ 查询

    public boolean paymentRequired() {
        return price.isPositive();
    }

    /** 商品原本就是免费赠送；买家应付经补贴归零不会改变此事实。 */
    public boolean freeGift() {
        return freeGift;
    }

    public boolean terminal() {
        return orderState.terminal();
    }

    /** 平台当前为该订单持有、可动用的资金。 */
    public Money heldBalance() {
        return paidAmount.subtract(refundedAmount);
    }

    public Money refundable() {
        return heldBalance();
    }

    public String escrowReleaseEventId() {
        return orderId.value() + ":" + SettlementCommand.SettlementKind.ESCROW_RELEASE.idempotencySuffix();
    }

    public String escrowRefundEventId(PublicId ticketId) {
        return orderId.value() + ":" + SettlementCommand.SettlementKind.ESCROW_REFUND.idempotencySuffix()
                + ":" + ticketId.value();
    }

    public Optional<ArbitrationCase> arbitration(PublicId caseId) {
        return arbitrations.stream().filter(c -> c.caseId().equals(caseId)).findFirst();
    }

    /**
     * 最近一件争议案的 ID：举证与裁决都按它寻址（契约 {@code arbitrationCaseId}）。
     *
     * <p>取 {@code arbitrations} 的**末项**——值列表按立案顺序追加，末项即最近一件。无争议时为
     * {@code null}（{@code non_null} 序列化下整键缺席，客户端据此判断"无可举证"）。
     *
     * <p>单一事实源：客户侧订单视图与管理端 360 档案都从这里取，不各写一份"取最后一个"——
     * 两处口径一旦漂移，"后台看到的案号"与"当事人举证的案号"就会指向不同案子。
     */
    public PublicId latestArbitrationCaseId() {
        return arbitrations.isEmpty() ? null : arbitrations.getLast().caseId();
    }

    public boolean hasOpenArbitration() {
        return arbitrations.stream().anyMatch(c -> c.state() == ArbitrationCase.State.FILED);
    }

    /**
     * 有仲裁案还没执行完毕（举证中、已裁决待执行都算）：钱的去向由将来的裁决决定，
     * 放款必须让它先收敛——否则裁决退款会与已放款两头出账（fullaudit-20261006 D-FA-011）。
     * 与 {@link #refundClaimUnderArbitration()} 的分工：那条管审核通道让路（要求退款在途），
     * 这条管放款闸（只看案子本身，FILED 与已裁决未执行都拦）。
     */
    public boolean hasUnexecutedArbitration() {
        return arbitrations.stream().anyMatch(c -> !c.executed());
    }

    /**
     * 有一笔退款正由仲裁通道负责：案子还没执行（举证中或已裁决待执行），钱的去向由裁决决定。
     *
     * <p>审核通道（卖家审核 / 管理员强制退款 / 卖家未响应超时自动审核）必须对它让路。
     * 否则管理员随后执行裁决会再投一条命令——
     * 实测：案件还在举证中超时自动审核先投 100.00，管理员再裁决 30.00 就是第二条。
     *
     * <p>"裁决已执行、退款命令在途"那一半不在这里判，由 {@code pendingRefundTicket} 那条事实承担：
     * 它精确到工单，回执落地即释放，不会把裁决之后的合法退款申请永久挡在审核通道外。
     */
    public boolean refundClaimUnderArbitration() {
        return refundInFlight() && arbitrations.stream().anyMatch(c -> !c.executed());
    }

    /**
     * 审核通道现在能不能对这笔钱动一次：付款态在途、没有未结的仲裁案、也还没有已投递未回执的退款命令。
     *
     * <p>超时自动审核按这条判据决定"跳过还是通过"（{@code TradeApplicationService#applyTimeout}），
     * 与 {@link #approveRefund} 里的两道分开的守卫同源于同一组事实——分开写是为了给人看的错误信息更准。
     */
    public boolean refundApprovable() {
        return refundInFlight() && pendingRefundTicket == null && !refundClaimUnderArbitration();
    }

    public Instant paymentDeadline(OrderTimeoutPolicy timeouts) {
        return timeouts.paymentDeadline(createdAt);
    }

    public Instant autoConfirmDeadline(OrderTimeoutPolicy timeouts) {
        return shippedAt == null ? null : timeouts.autoConfirmDeadline(shippedAt);
    }

    /**
     * 生成放款命令。金额上限由聚合把门：调用方（佣金算错、重放脚本）都无法让放款超过在途资金。
     *
     * <p>退款在途（{@code REFUND_REQUESTED}，含仲裁裁决部分退款）时一律拒绝：
     * {@link #heldBalance()} 只减**已落账**的退款（{@code refundedAmount} 由渠道回执推进），
     * 此刻按它算出的净额放款，等于同一笔担保资金两头出账——买家拿回裁决的那部分，
     * 卖家拿走全额扣佣。放款要等退款回执落地，让 {@code heldBalance} 先反映事实。
     */
    public SettlementCommand escrowReleaseCommand(PublicId sellerAccountId, Money payout, Instant at, String traceId) {
        Invariant.check(settlementState == SettlementState.SETTLEMENT_REQUESTED, ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                "订单未进入申请放款态，不生成放款命令");
        Invariant.check(!refundInFlight(), ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                "退款在途不得生成放款命令：在途金额未进 refundedAmount，先放后退会两头出账");
        // 出账咽喉的第二道闸（D-FA-011）：与 requestEscrowRelease/retrySettlement 的入口守卫同源，
        // 防未来新增调用方绕过入口直接生成命令。
        Invariant.check(!hasUnexecutedArbitration(), ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                "本单有未执行完毕的仲裁案，资金去向未定，不得生成放款命令");
        Invariant.check(payout != null && !payout.isNegative(), ErrorCode.VALIDATION_FAILED, "放款金额非法: " + payout);
        Invariant.check(!payout.isGreaterThan(heldBalance()), ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                "放款金额 " + payout + " 超过在途担保资金 " + heldBalance());
        return new SettlementCommand(escrowReleaseEventId(), SettlementCommand.SettlementKind.ESCROW_RELEASE,
                orderId, AGGREGATE_TYPE, tenantId,
                Invariant.requireNonNull(holdingAccountId, ErrorCode.SETTLEMENT_NOT_ELIGIBLE, "订单无担保持有账户"),
                Invariant.requireNonNull(sellerAccountId, ErrorCode.RESOURCE_NOT_FOUND, "卖家结算账户不存在"),
                payout, at, traceId);
    }

    /** 退款命令：原路退回付款账户，幂等键精确到工单（未发货退款用 ticketId，裁决退款用仲裁案号）。 */
    public SettlementCommand escrowRefundCommand(PublicId ticketId, Money approvedAmount, Instant at,
                                                 String traceId) {
        // 担保户退款的唯一合法前提是"这单还没放款"。已放款的单担保户已清零，只能走
        // refundCommandFrom(卖家钱包)：否则队列里的命令永远余额不足，订单卡在待退款、买家拿不到钱。
        Invariant.check(settlementState != SettlementState.SETTLED, ErrorCode.SETTLEMENT_ALREADY_DONE,
                "已放款订单的退款必须指定卖家钱包出款，不得从担保户退");
        return refundCommandFrom(holdingAccountId, ticketId, approvedAmount, at, traceId);
    }

    /**
     * 指定出款账户的退款命令（V176）：钱从哪儿来，由应用层按"这单放没放过款"决定。
     *
     * <p>放款之后本单的担保持有额已经清零（{@code escrowReleaseCommand} 把整笔转给卖家），再从担保户退
     * 必然撞 {@code LEDGER_INSUFFICIENT_BALANCE}；此时唯一真实的资金来源是卖家钱包。这个重载让聚合
     * 只负责"退多少、退给谁、幂等键是什么"，"从哪个账户退"交给应用层判断，聚合不做账户推断。
     *
     * <p>幂等键仍然是 {@code orderId:ESCROW_REFUND:ticketId}：同一笔退款只可能有一条资金事实，
     * 换账户不允许换键。
     */
    public SettlementCommand refundCommandFrom(PublicId fundingAccountId, PublicId ticketId, Money approvedAmount,
                                               Instant at, String traceId) {
        Invariant.check(settlementState != SettlementState.SETTLEMENT_REQUESTED
                        && settlementState != SettlementState.SETTLEMENT_FAILED,
                ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                "放款结算计划尚未收敛，退款必须等待两腿回执，禁止同时支出同一担保余额");
        // 出账咽喉：命令必须对应聚合里那笔已登记的在途退款（approveRefund / 裁决执行 登记的案号）。
        // 不这样要求的话，换一个工单号再审一次就能对同一笔担保资金投出第二条命令（P0-F）。
        Invariant.check(ticketId != null && ticketId.equals(pendingRefundTicket),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "退款命令 " + ticketId + " 与本单登记在途的退款 " + pendingRefundTicket + " 不是同一笔");
        Invariant.check(approvedAmount != null && approvedAmount.isPositive(), ErrorCode.VALIDATION_FAILED,
                "退款命令金额非法: " + approvedAmount);
        Invariant.checkSameCurrency(refundable(), approvedAmount, "退款命令币种与订单不一致");
        Invariant.check(!approvedAmount.isGreaterThan(refundable()), ErrorCode.REFUND_EXCEEDS_PAID,
                "退款命令金额 " + approvedAmount + " 超过可退余额 " + refundable());
        return new SettlementCommand(escrowRefundEventId(ticketId),
                SettlementCommand.SettlementKind.ESCROW_REFUND, orderId, AGGREGATE_TYPE, tenantId,
                Invariant.requireNonNull(fundingAccountId, ErrorCode.SETTLEMENT_NOT_ELIGIBLE, "订单无担保持有账户"),
                Invariant.requireNonNull(payerAccountId, ErrorCode.SETTLEMENT_NOT_ELIGIBLE, "订单无原付款账户"),
                approvedAmount, at, traceId);
    }

    /** 平台佣金事件幂等键：同一订单只确认一次收入。 */
    public String secondhandPlatformFeeEventId() {
        return orderId.value() + ":" + SettlementCommand.SettlementKind.SECONDHAND_PLATFORM_FEE.idempotencySuffix();
    }

    /**
     * 平台佣金确认收入命令：担保户 → 平台收入（买家服务费 + 卖家佣金）。
     *
     * <p>金额必须由应用层按"担保持有余额 − 卖家应得"算出：放款按未退款比例切 sellerNet，
     * 差额就是平台该确认的收入（含买家服务费，按比例随未退金额缩放）。资金侧单边命令，
     * 对手方是 PLATFORM_REVENUE，见 {@code SettlementLegPlanner}。
     */
    public SettlementCommand secondhandPlatformFeeCommand(Money fee, Instant at, String traceId) {
        Invariant.check(settlementState == SettlementState.SETTLEMENT_REQUESTED, ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                "订单未进入申请放款态，不生成佣金确认命令");
        Invariant.check(!refundInFlight(), ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                "退款在途不得生成佣金确认命令：在途金额未进 refundedAmount，先确认收入会少计佣金");
        Invariant.check(!hasUnexecutedArbitration(), ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                "本单有未执行完毕的仲裁案，资金去向未定，不得生成佣金确认命令");
        Invariant.check(fee != null && fee.isPositive(), ErrorCode.VALIDATION_FAILED, "佣金金额非法: " + fee);
        Invariant.check(!fee.isGreaterThan(heldBalance()), ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                "佣金 " + fee + " 超过在途担保资金 " + heldBalance());
        return new SettlementCommand(secondhandPlatformFeeEventId(),
                SettlementCommand.SettlementKind.SECONDHAND_PLATFORM_FEE, orderId, AGGREGATE_TYPE, tenantId,
                Invariant.requireNonNull(holdingAccountId, ErrorCode.SETTLEMENT_NOT_ELIGIBLE, "订单无担保持有账户"),
                null, fee, at, traceId);
    }

    // ------------------------------------------------------------------ 状态迁移

    /** 库存锁定成功后进入待付款：CREATED → RESERVED。 */
    public SecondhandOrder reserve(TradeOrderState expectedState, long expectVersion, Instant at) {
        requireConditional(expectedState, expectVersion, TradeOrderState.RESERVED, "锁定库存");
        return with(TradeOrderState.RESERVED, paymentState, shippingState, escrowState, settlementState,
                paidAmount, refundedAmount, payerAccountId, holdingAccountId, at, arbitrations);
    }

    /** 担保预授权（额度冻结）：不捕获资金，因此担保态仍为 NONE。 */
    public SecondhandOrder authorize(PaymentConfirmation confirmation, TradeOrderState expectedState,
                                     long expectVersion) {
        Invariant.check(paymentRequired(), ErrorCode.TRADE_STATE_TRANSITION_DENIED, "0 元订单不存在支付授权");
        requireConditional(expectedState, expectVersion, orderState, "支付授权");
        Invariant.check(paymentState == PaymentState.UNPAID, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "支付授权重复或已在流程中：" + paymentState);
        Invariant.check(confirmation.paidAmount().equals(price), ErrorCode.PAYMENT_CALLBACK_AMOUNT_MISMATCH,
                "授权金额 " + confirmation.paidAmount() + " 与订单金额 " + price + " 不一致");
        return with(orderState, PaymentState.AUTHORIZED, shippingState, TradeEscrowState.NONE, settlementState,
                Money.ZERO_CNY, refundedAmount, confirmation.payerAccountId(), null, confirmation.at(), arbitrations);
    }

    /** 支付到账（{@code payment.succeeded} 语义）：资金进入平台担保持有。 */
    public SecondhandOrder confirmPayment(PaymentConfirmation confirmation, Supervision channel,
                                          TradeOrderState expectedState, long expectVersion) {
        Objects.requireNonNull(channel, "channel");
        Invariant.check(paymentRequired(), ErrorCode.TRADE_STATE_TRANSITION_DENIED, "0 元订单不接受支付到账回执");
        requireConditional(expectedState, expectVersion, TradeOrderState.PAID, "支付到账");
        Invariant.check(!paymentState.fundsArrived(), ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "重复支付回执：资金已确认到账（或正在退回途中）");
        Invariant.check(confirmation.paidAmount().equals(price), ErrorCode.PAYMENT_CALLBACK_AMOUNT_MISMATCH,
                "渠道实付 " + confirmation.paidAmount() + " 与订单应付 " + price + " 不一致");
        return with(TradeOrderState.PAID, PaymentState.PAID, TradeShippingState.NOT_SHIPPED, TradeEscrowState.HELD,
                SettlementState.NOT_SETTLED, confirmation.paidAmount(), refundedAmount,
                confirmation.payerAccountId(), confirmation.holdingAccountId(), confirmation.at(), arbitrations);
    }

    /** 卖家发货：未达成付款义务一律拒绝；交付凭证（方式 + 可选运单号）随 CAS 冻结进聚合。 */
    public SecondhandOrder markShipped(ShipmentProof proof, Supervision actor, TradeOrderState expectedState,
                                       long expectVersion) {
        Objects.requireNonNull(proof, "proof");
        requireConditional(expectedState, expectVersion, TradeOrderState.SHIPPED, "发货");
        authorizePartyOrAdmin(actor, sellerId, "发货");
        Invariant.check(paymentState == PaymentState.PAID || !paymentRequired(),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED, "未完成付款义务不得发货（当前 " + paymentState + "）");
        Invariant.check(shippingState == TradeShippingState.NOT_SHIPPED, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "重复发货被拒绝");
        return with(TradeOrderState.SHIPPED, paymentState, TradeShippingState.SHIPPED, escrowState, settlementState,
                paidAmount, refundedAmount, payerAccountId, holdingAccountId, proof.at(), arbitrations,
                price, pendingRefundTicket, pendingRefundAmount, proof.carrierCode(), proof.trackingNo(),
                proof.note(), refundRejectedAt, refundRejectReason, CancelledAtPolicy.KEEP);
    }

    /**
     * 确认收货：买家主动确认、系统到期自动确认、管理员强制确认都只能走本方法，
     * 差别只在 {@link Supervision} 的执行者与依据，因此三条路径共享同一套不变量与审计。
     */
    public SecondhandOrder confirmReceipt(Supervision actor, TradeOrderState expectedState, long expectVersion) {
        requireConditional(expectedState, expectVersion, TradeOrderState.COMPLETED, "确认收货");
        authorizeReceipt(actor);
        Invariant.check(shippingState == TradeShippingState.SHIPPED, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "当前物流态 " + shippingState + " 不可确认收货");
        TradeEscrowState nextEscrow = escrowState == TradeEscrowState.HELD
                ? TradeEscrowState.RELEASE_READY : escrowState;
        return with(TradeOrderState.COMPLETED, paymentState, TradeShippingState.RECEIVED, nextEscrow,
                settlementState, paidAmount, refundedAmount, payerAccountId, holdingAccountId, actor.at(),
                arbitrations);
    }

    /** 退货登记：裁决全额退款的物理前提（货必须回到卖家手里，拒收退回也算）。 */
    public SecondhandOrder markReturned(Supervision actor, TradeOrderState expectedState, long expectVersion) {
        requireConditional(expectedState, expectVersion, orderState, "退货登记");
        authorizePartyOrAdmin(actor, sellerId, "退货登记");
        Invariant.check(shippingState == TradeShippingState.SHIPPED || shippingState == TradeShippingState.RECEIVED,
                ErrorCode.TRADE_STATE_TRANSITION_DENIED, "只有已发出的订单可以登记退货（当前 " + shippingState + "）");
        return with(orderState, paymentState, TradeShippingState.RETURNED, escrowState, settlementState,
                paidAmount, refundedAmount, payerAccountId, holdingAccountId, actor.at(), arbitrations);
    }

    /** 申请退款（严格口径）：一个物流事实都没发生才能直接退。 */
    public SecondhandOrder requestRefund(RefundTicket ticket, Supervision actor, TradeOrderState expectedState,
                                         long expectVersion) {
        return requestRefund(ticket, actor, expectedState, expectVersion, false);
    }

    /**
     * 申请退款：唯一无需裁决的退款入口。
     *
     * <p>常规前提是一个字都没发出去；但如果这单是<b>叫跑腿送的、货还在卖家手上没被骑手取走</b>，
     * 买家反悔也走这里（owner 2026-11-10：*"没收到货之前还是能够反悔的、还能取消订单的"*）。
     * 一旦骑手取货（{@code goodsNotYetHandedOver=false} 且已发货），固定抛
     * {@link ErrorCode#TRADE_ALREADY_SHIPPED}，只能等跑腿单结案或走仲裁。
     *
     * @param goodsNotYetHandedOver 跑腿已叫、骑手还没取货——只由应用服务按来源跑腿单状态给出，
     *                              快递发货永远传 false
     */
    public SecondhandOrder requestRefund(RefundTicket ticket, Supervision actor, TradeOrderState expectedState,
                                         long expectVersion, boolean goodsNotYetHandedOver) {
        Objects.requireNonNull(ticket, "ticket");
        requireConditional(expectedState, expectVersion, TradeOrderState.CANCELLED, "申请退款");
        authorizePartyOrAdmin(actor, buyerId, "申请退款");
        Invariant.check(shippingState == TradeShippingState.NOT_SHIPPED || goodsNotYetHandedOver,
                ErrorCode.TRADE_ALREADY_SHIPPED,
                "已发货（" + shippingState + "）且货已交付骑手，不得绕过担保直接退款，请走仲裁/退货退款路径");
        Invariant.check(paymentState != PaymentState.REFUND_REQUESTED, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "已有待处理的退款申请，不得重复发起");
        requireRefundable(ticket.amount());
        // 冻结买家主张的金额：卖家未响应时超时自动审批按此额退，而不是按毛额全退。
        // 新申请同时清掉上一次的否决事实——买家看到的是"这一次申请在等卖家答复"。
        return with(TradeOrderState.CANCELLED, PaymentState.REFUND_REQUESTED, shippingState, escrowState,
                settlementState, paidAmount, refundedAmount, payerAccountId, holdingAccountId, actor.at(),
                arbitrations, price, null, ticket.amount(), carrierCode, trackingNo, shipNote, null, null,
                // 每次新申请都按申请时刻重置取消锚：同单部分退款后再申请时，卖家协商窗口重新起算，
                // 不得沿用上一轮的取消时刻（否则窗口早已过期，超时自动审批秒级放行）。
                CancelledAtPolicy.RESET);
    }

    /**
     * 退款审核通过（未发货路径）：卖家同意或系统按策略自动同意。
     *
     * <p>本方法只推进"审核"这一事实，不把付款态改成已退款——退款是否真的完成由资金上下文的回执
     * （{@link #confirmRefund}）决定。V1 在同一个方法里既改订单又"当作已退款"，于是渠道失败时
     * 订单显示已退、用户没收到钱。
     */
    public SecondhandOrder approveRefund(RefundTicket ticket, Supervision actor, TradeOrderState expectedState,
                                         long expectVersion) {
        return approveRefund(ticket, actor, expectedState, expectVersion, false);
    }

    /**
     * 退款审核通过：与 {@link #requestRefund} 共用同一个"货没被取走"的口子——
     * 申请能过的场景审核也必须能过，否则卖家一点同意就撞 TRADE_ALREADY_SHIPPED。
     */
    public SecondhandOrder approveRefund(RefundTicket ticket, Supervision actor, TradeOrderState expectedState,
                                         long expectVersion, boolean goodsNotYetHandedOver) {
        Objects.requireNonNull(ticket, "ticket");
        requireConditional(expectedState, expectVersion, orderState, "退款审核");
        authorizePartyOrAdmin(actor, sellerId, "退款审核");
        Invariant.check(!shippingState.shippedOrLater() || goodsNotYetHandedOver,
                ErrorCode.TRADE_ALREADY_SHIPPED,
                "已发货后的退款只能由仲裁裁决驱动（见 executeArbitration）");
        Invariant.check(paymentState == PaymentState.REFUND_REQUESTED, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "没有待审核的退款申请（当前 " + paymentState + "）");
        // 这笔退款已由仲裁通道接管：案子还没结，钱的去向由裁决决定，不由审核决定。
        Invariant.check(!refundClaimUnderArbitration(), ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "退款在途由仲裁案件推进，审核通道不得重复出账");
        // 已经有一条退款命令在等回执了：**换一个工单号**再审核一次就是第二次出账（P0-F）。
        // 同一张工单重放放行——命令幂等键按工单号算，队列天然去重；审核"提交后投递前崩溃"的
        // 人工补偿正是靠这条重放把命令补投出去，不能一并堵死。
        Invariant.check(pendingRefundTicket == null || pendingRefundTicket.equals(ticket.ticketId()),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "本单已有一条在途退款命令（工单 " + pendingRefundTicket + "），换工单号审核就是第二次出账");
        requireRefundable(ticket.amount());
        return with(orderState, PaymentState.REFUND_REQUESTED, shippingState, escrowState, settlementState,
                paidAmount, refundedAmount, payerAccountId, holdingAccountId, actor.at(), arbitrations,
                price, ticket.ticketId(), pendingRefundAmount, carrierCode, trackingNo, shipNote,
                refundRejectedAt, refundRejectReason, CancelledAtPolicy.KEEP);
    }

    /**
     * 卖家拒绝退款申请（未发货路径）：订单回到"已付款待发货"，否决理由留给买家看。
     *
     * <p>前置与审批通道同源：无在途退款命令、无未结仲裁。拒绝不是"再投一条反向命令"，
     * 而是撤销一条仍在审批中的资金主张——钱从未离开担保户，回到 PAID 是安全的；
     * 买家可以改金额重新申请，或对拒绝本身发起仲裁（{@link #openArbitration} 对 PAID 开放）。
     */
    public SecondhandOrder rejectRefund(String reason, Supervision actor, TradeOrderState expectedState,
                                        long expectVersion) {
        requireConditional(expectedState, expectVersion, TradeOrderState.PAID, "拒绝退款申请");
        authorizePartyOrAdmin(actor, sellerId, "拒绝退款申请");
        String rejection = Invariant.requireText(reason, ErrorCode.VALIDATION_FAILED, "拒绝退款必须说明理由");
        return denyRefundRequest(rejection, actor, true);
    }

    /** 买家撤销退款申请：与卖家拒绝共用同一条回到 PAID 的迁移，授权与留痕不同。 */
    public SecondhandOrder withdrawRefund(String reason, Supervision actor, TradeOrderState expectedState,
                                          long expectVersion) {
        requireConditional(expectedState, expectVersion, TradeOrderState.PAID, "撤销退款申请");
        authorizePartyOrAdmin(actor, buyerId, "撤销退款申请");
        String withdrawal = reason == null || reason.isBlank() ? "买家撤销退款申请" : reason;
        return denyRefundRequest(withdrawal, actor, false);
    }

    /**
     * 否定一条待审批退款申请的唯一收敛点。资金事实只有一处变化：付款轴从"退款在途"退回"已付款"。
     * 已投出的退款命令（{@code pendingRefundTicket} 非空）与仲裁接管的申请都不得在这里被撤回——
     * 前者钱已经在路上，后者归属由裁决决定。
     */
    private SecondhandOrder denyRefundRequest(String reason, Supervision actor, boolean rejectedBySeller) {
        Invariant.check(!shippingState.shippedOrLater(), ErrorCode.TRADE_ALREADY_SHIPPED,
                "已发货后的退款只能由仲裁裁决驱动（见 executeArbitration）");
        Invariant.check(paymentState == PaymentState.REFUND_REQUESTED, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "没有待处理的退款申请（当前 " + paymentState + "）");
        Invariant.check(pendingRefundTicket == null, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "退款命令已投出（工单 " + pendingRefundTicket + "），拒绝或撤销改变不了已发出的资金动作");
        Invariant.check(!refundClaimUnderArbitration(), ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "退款申请正由仲裁案件推进，单方拒绝/撤销无效");
        return with(TradeOrderState.PAID, PaymentState.PAID, shippingState, escrowState, settlementState,
                paidAmount, refundedAmount, payerAccountId, holdingAccountId, actor.at(), arbitrations,
                price, null, null, carrierCode, trackingNo, shipNote,
                rejectedBySeller ? actor.at() : refundRejectedAt,
                rejectedBySeller ? reason : refundRejectReason,
                // 申请被否决 = 订单不再处于"已取消"：清掉取消时刻，下一次退款申请重新起算倒计时。
                // 历史取消事实仍在 trade_order_move 审计里，不靠这一格保留。
                CancelledAtPolicy.CLEAR);
    }

    /** 退款回执：资金上下文实际退出款项后，订单才落到部分/全额退款。金额以回执为准但仍受实付上限约束。 */
    public SecondhandOrder confirmRefund(RefundTicket ticket, Supervision channel, TradeOrderState expectedState,
                                         long expectVersion) {
        Objects.requireNonNull(ticket, "ticket");
        requireConditional(expectedState, expectVersion, orderState, "退款回执");
        Invariant.check(paymentState == PaymentState.REFUND_REQUESTED, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "没有等待回执的退款（当前 " + paymentState + "）");
        // 回执必须对上那条在途命令，否则等于凭空多出一笔退款（渠道重投/人工补单都走这里）。
        Invariant.check(pendingRefundTicket == null || pendingRefundTicket.equals(ticket.ticketId()),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "退款回执行号 " + ticket.ticketId() + " 与本单在途退款 " + pendingRefundTicket + " 不匹配");
        Money prospective = refundedAmount.add(ticket.amount());
        // 全额退款意味着交易不再履行，主流程落到取消；部分退款继续原流程。
        // 已放款的单是"完成后的售后回冲"，主流程保持 COMPLETED（取消会与"放款后必须完成态"的轴检冲突）。
        TradeOrderState target = prospective.equals(paidAmount)
                && settlementState != SettlementState.SETTLED ? TradeOrderState.CANCELLED : orderState;
        return applyRefund(ticket.amount(), channel.at(), arbitrations, target);
    }

    /** 取消会不会把订单推进"待退款"：调用方据此决定要不要为这笔退款生成工单。 */
    public boolean cancelsIntoRefund() {
        return paymentState.refundable();
    }

    /**
     * 这笔担保资金上是否已经压着一条退款的在途事实（含仲裁裁决退款、审核后待回执、超时自动通过）。
     *
     * <p>放款侧与调度侧共用这一条判据：{@link #heldBalance()} 只减**已落账**的退款，
     * 所以退款在途时算出的放款额是毛额（P0-C）。放款命令按它拒绝，超时任务按它**干净跳过**——
     * 只留命令侧的拒绝，调度器会每个周期对同一条单抛一次异常（见 §30 P0-G）。
     */
    public boolean refundInFlight() {
        return paymentState == PaymentState.REFUND_REQUESTED;
    }

    /**
     * 取消订单：未付款直接终态；已付款同时把资金推进到待退款，绝不留悬空资金。
     *
     * @param refundTicketId 派生这笔退款时登记的工单号——**只在确实产生在途退款时才有意义**，
     *                       之后由 {@link #escrowRefundCommand} 按它取命令。传 null 表示"只标记待退款、
     *                       暂不投命令"（未付款单即如此）。
     */
    public SecondhandOrder cancel(PublicId refundTicketId, Supervision actor, TradeOrderState expectedState,
                                  long expectVersion) {
        requireConditional(expectedState, expectVersion, TradeOrderState.CANCELLED, "取消订单");
        Invariant.check(!terminal(), ErrorCode.TRADE_STATE_TRANSITION_DENIED, "订单已在终态 " + orderState);
        authorizePartyOrAdmin(actor, buyerId, "取消订单");
        Invariant.check(shippingState == TradeShippingState.NOT_SHIPPED, ErrorCode.TRADE_ALREADY_SHIPPED,
                "已发货订单不能直接取消，请走仲裁路径");
        PaymentState nextPayment = paymentState.refundable() ? PaymentState.REFUND_REQUESTED : paymentState;
        boolean refundBornHere = nextPayment == PaymentState.REFUND_REQUESTED
                && paymentState != PaymentState.REFUND_REQUESTED;
        Invariant.check(!refundBornHere || refundTicketId != null, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "取消派生的在途退款必须登记工单号（命令要按它取，回执要按它对）");
        return with(TradeOrderState.CANCELLED, nextPayment, shippingState, escrowState, settlementState,
                paidAmount, refundedAmount, payerAccountId, holdingAccountId, actor.at(), arbitrations, price,
                refundBornHere ? refundTicketId : pendingRefundTicket, null, carrierCode, trackingNo, shipNote,
                refundRejectedAt, refundRejectReason, CancelledAtPolicy.KEEP);
    }

    /** 未成交关闭：只在没有捕获资金时可用，有在途资金必须走退款。 */
    public SecondhandOrder close(Supervision actor, TradeOrderState expectedState, long expectVersion) {
        requireConditional(expectedState, expectVersion, TradeOrderState.CLOSED, "关闭订单");
        Invariant.check(!terminal(), ErrorCode.TRADE_STATE_TRANSITION_DENIED, "订单已在终态 " + orderState);
        authorizePartyOrAdmin(actor, buyerId, "关闭订单");
        Invariant.check(!paymentState.capturesFunds(), ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "已有实付资金（" + paymentState + "），必须走退款而不是关闭");
        return with(TradeOrderState.CLOSED, paymentState, shippingState, escrowState, settlementState,
                paidAmount, refundedAmount, payerAccountId, holdingAccountId, actor.at(), arbitrations);
    }

    /** 卖家降价：只允许在捕获资金之前下调价格。 */
    public SecondhandOrder reprice(Money newPrice, Supervision actor, TradeOrderState expectedState,
                                   long expectVersion) {
        Objects.requireNonNull(newPrice, "newPrice");
        requireConditional(expectedState, expectVersion, orderState, "改价");
        authorizePartyOrAdmin(actor, sellerId, "改价");
        Invariant.check(orderState.awaitingPayment(), ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "订单已进入 " + orderState + "，不得改价");
        Invariant.check(paymentState == PaymentState.UNPAID, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "已有支付进度（" + paymentState + "），不得改价");
        Invariant.check(!newPrice.isNegative(), ErrorCode.VALIDATION_FAILED, "改价结果不得为负");
        Invariant.check(Money.CNY.equals(newPrice.currency()), ErrorCode.VALIDATION_FAILED, "改价币种必须是 CNY");
        Invariant.check(newPrice.isLessThan(price), ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "改价只允许下调: " + price + " → " + newPrice);
        return with(orderState, paymentState, shippingState, escrowState, settlementState, paidAmount,
                refundedAmount, payerAccountId, holdingAccountId, actor.at(), arbitrations, newPrice);
    }

    // ------------------------------------------------------------------ 仲裁

    /**
     * 立案仲裁：已发货后唯一的退款/放款通道，案号将作为审批引用被状态机核对。
     *
     * <p>完成态（{@code COMPLETED}）同样可以立案（owner 2026-11-10：*"买家已经确认收款的话，他要退的话，
     * 走仲裁"*）：确认收货之后货款已经放给卖家，买家要退只能靠仲裁裁定。受理时限（售后窗口）
     * 由应用层按租户配置的冻结天数把门——聚合只认"这笔订单仍有售后争议事实"。
     */
    public SecondhandOrder openArbitration(ArbitrationFiling filing, Supervision actor, OrderTimeoutPolicy timeouts,
                                           TradeOrderState expectedState, long expectVersion) {
        Objects.requireNonNull(filing, "filing");
        Objects.requireNonNull(timeouts, "timeouts");
        requireConditional(expectedState, expectVersion, orderState, "立案仲裁");
        Invariant.check(actor.operatorId().equals(buyerId) || actor.operatorId().equals(sellerId)
                        || actor.executedByAdmin(),
                ErrorCode.ACCESS_DENIED, "立案仲裁只能由交易双方或管理员发起");
        Invariant.check(filing.applicantId().equals(buyerId) || filing.applicantId().equals(sellerId),
                ErrorCode.ACCESS_DENIED, "只有交易双方可以发起仲裁");
        Invariant.check(orderState.inFulfilment() || orderState == TradeOrderState.SHIPPED
                        || orderState == TradeOrderState.CANCELLED
                        || orderState == TradeOrderState.COMPLETED,
                ErrorCode.TRADE_STATE_TRANSITION_DENIED, "订单当前 " + orderState + " 无可争议事实");
        Invariant.check(!hasOpenArbitration(), ErrorCode.TRADE_STATE_TRANSITION_DENIED, "已有进行中的仲裁案");
        ArbitrationCase created = ArbitrationCase.file(filing.caseId(), filing.applicantId(), filing.respondentId(),
                filing.claim(), filing.filedAt(), timeouts);
        List<ArbitrationCase> appended = new ArrayList<>(arbitrations);
        appended.add(created);
        return with(orderState, paymentState, shippingState, escrowState, settlementState, paidAmount,
                refundedAmount, payerAccountId, holdingAccountId, filing.filedAt(), appended);
    }

    public SecondhandOrder submitArbitrationEvidence(PublicId caseId, ArbitrationCase.Evidence evidence,
                                                     Supervision actor, TradeOrderState expectedState,
                                                     long expectVersion) {
        requireConditional(expectedState, expectVersion, orderState, "提交仲裁证据");
        ArbitrationCase updated = requireCase(caseId).submitEvidence(evidence, actor);
        return with(orderState, paymentState, shippingState, escrowState, settlementState, paidAmount,
                refundedAmount, payerAccountId, holdingAccountId, evidence.at(), replaceCase(updated));
    }

    public SecondhandOrder ruleArbitration(PublicId caseId, ArbitrationCase.Ruling ruling, Money refundAmount,
                                           Supervision arbitrator, TradeOrderState expectedState, long expectVersion) {
        requireConditional(expectedState, expectVersion, orderState, "仲裁裁决");
        ArbitrationCase updated = requireCase(caseId).rule(ruling, refundAmount, arbitrator);
        return with(orderState, paymentState, shippingState, escrowState, settlementState, paidAmount,
                refundedAmount, payerAccountId, holdingAccountId, arbitrator.at(), replaceCase(updated));
    }

    /**
     * 执行仲裁裁决：继续履行、裁决退款、裁决放款三条路径共用同一个强制迁移入口，
     * 必须携带以案号为审批引用的 {@link Supervision}，且执行一次即封存。
     */
    public SecondhandOrder executeArbitration(PublicId caseId, RefundTicket ticket, Supervision executor,
                                              TradeOrderState expectedState, long expectVersion) {
        return executeArbitration(caseId, ticket, executor, expectedState, expectVersion, false);
    }

    /**
     * 执行仲裁裁决（可指定退款资金源）。
     *
     * @param refundFundedBySellerWallet 这笔裁决退款是否已确定由<b>卖家钱包</b>出款。放款之后
     *        （{@code settlementState=SETTLED}/{@code escrow=RELEASED}）唯一的合法取值是 {@code true}：
     *        担保持有额已经清零，再从共享担保池退等于拿别的订单的钱替这一单赔。
     */
    public SecondhandOrder executeArbitration(PublicId caseId, RefundTicket ticket, Supervision executor,
                                              TradeOrderState expectedState, long expectVersion,
                                              boolean refundFundedBySellerWallet) {
        Objects.requireNonNull(ticket, "ticket");
        requireConditional(expectedState, expectVersion, orderState, "执行仲裁裁决");
        Invariant.check(executor.executedByAdmin(), ErrorCode.ACCESS_DENIED, "执行仲裁裁决需要管理员身份");
        ArbitrationCase target = requireCase(caseId);
        Invariant.check(target.ruled(), ErrorCode.TRADE_STATE_TRANSITION_DENIED, "案件尚未裁决，无裁决可执行");
        Invariant.check(!target.executed(), ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "重复执行仲裁裁决被拒绝（案号 " + caseId + "）");
        Invariant.check(executor.hasApproval(caseId.value()), ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL,
                "执行仲裁必须以案号 " + caseId.value() + " 作为审批引用");
        List<ArbitrationCase> nextCases = replaceCase(target.markExecuted());
        return switch (target.ruling()) {
            case CONTINUE_PERFORMANCE, DISMISS_CLAIM, MEDIATED -> {
                // 驳回/继续履行要撤掉的是"钱正在退回买家"这个标记。命令已经投出去了，
                // 撤回标记只会让回执落地时无人认领——真撤回得先由资金侧冲正那条命令（本轮不做，见 §30 P0-G）。
                Invariant.check(!refundInFlight() || pendingRefundTicket == null,
                        ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                        "本单有一条在途退款命令（工单 " + pendingRefundTicket + "），"
                                + target.ruling() + " 裁决不得撤回已投出的退款：请等该工单的回执落地后再执行");
                yield with(orderState,
                        paymentState == PaymentState.REFUND_REQUESTED ? PaymentState.PAID : paymentState,
                        shippingState, escrowState, settlementState, paidAmount, refundedAmount, payerAccountId,
                        holdingAccountId, executor.at(), nextCases);
            }
            case REFUND_FULL -> {
                Invariant.check(shippingState == TradeShippingState.RETURNED, ErrorCode.TRADE_ALREADY_SHIPPED,
                        "裁决全额退款需先完成退货登记（当前 " + shippingState + "）");
                yield approveRuledRefund(target, TradeOrderState.CANCELLED, executor, nextCases,
                        refundFundedBySellerWallet);
            }
            case REFUND_PARTIAL -> {
                Invariant.check(ticket.amount().equals(target.refundAmount()), ErrorCode.VALIDATION_FAILED,
                        "执行退款金额与裁决金额 " + target.refundAmount() + " 不一致");
                yield approveRuledRefund(target, orderState, executor, nextCases, refundFundedBySellerWallet);
            }
            case RELEASE_ESCROW -> {
                Invariant.check(paymentRequired(), ErrorCode.SETTLEMENT_NOT_ELIGIBLE, "0 元订单无担保资金可放款");
                Invariant.check(shippingState.shippedOrLater(), ErrorCode.SETTLEMENT_NOT_ELIGIBLE, "未发货不得裁决放款");
                Invariant.check(!settlementState.alreadyDone(), ErrorCode.SETTLEMENT_ALREADY_DONE,
                        "担保资金已放款，裁决不得二次放款");
                yield with(TradeOrderState.COMPLETED, paymentState, TradeShippingState.RECEIVED,
                        TradeEscrowState.RELEASE_READY, SettlementState.SETTLEMENT_REQUESTED, paidAmount,
                        refundedAmount, payerAccountId, holdingAccountId, executor.at(), nextCases);
            }
        };
    }

    // ------------------------------------------------------------------ 放款

    /** 申请放款：必须已确认收货（含到期自动确认）且担保资金处于 RELEASE_READY。 */
    public SecondhandOrder requestEscrowRelease(Supervision actor, TradeOrderState expectedState, long expectVersion) {
        requireConditional(expectedState, expectVersion, orderState, "申请放款");
        Invariant.check(paymentRequired(), ErrorCode.SETTLEMENT_NOT_ELIGIBLE, "0 元订单没有担保资金可放款");
        Invariant.check(!settlementState.alreadyDone(), ErrorCode.SETTLEMENT_ALREADY_DONE, "担保资金已放款，不得重复");
        Invariant.check(!hasUnexecutedArbitration(), ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                "本单有未执行完毕的仲裁案，资金去向未定：先让裁决执行收敛再放款（D-FA-011）");
        Invariant.check(shippingState.received(), ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                "未确认收货不得放款（当前 " + shippingState + "）");
        Invariant.check(escrowState == TradeEscrowState.RELEASE_READY, ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                "担保资金未进入可放款状态（当前 " + escrowState + "）");
        return with(orderState, paymentState, shippingState, TradeEscrowState.RELEASE_READY,
                SettlementState.SETTLEMENT_REQUESTED, paidAmount, refundedAmount, payerAccountId, holdingAccountId,
                actor.at(), arbitrations);
    }

    /** 放款回执：一笔担保资金只能成功放款一次。 */
    public SecondhandOrder confirmSettlement(String businessEventId, Supervision channel,
                                             TradeOrderState expectedState, long expectVersion) {
        requireConditional(expectedState, expectVersion, orderState, "放款回执");
        requireMatchingEventId(businessEventId);
        Invariant.check(!settlementState.alreadyDone(), ErrorCode.SETTLEMENT_ALREADY_DONE, "担保资金已放款，回执为重放");
        return with(orderState, paymentState, shippingState, TradeEscrowState.RELEASED, SettlementState.SETTLED,
                paidAmount, refundedAmount, payerAccountId, holdingAccountId, channel.at(), arbitrations);
    }

    /** 零实付的全额补贴订单完成交付后，以内部补贴拨付事实结算，不构造虚假的渠道担保回执。 */
    public SecondhandOrder confirmSubsidySettlement(String businessEventId, Supervision accounting,
            TradeOrderState expectedState, long expectVersion) {
        requireConditional(expectedState, expectVersion, TradeOrderState.COMPLETED, "内部补贴结算");
        Invariant.check((orderId.value() + ":SECONDHAND_SUBSIDY_PAYOUT").equals(businessEventId),
                ErrorCode.VALIDATION_FAILED, "内部补贴结算幂等键与订单不匹配: " + businessEventId);
        Invariant.check(!freeGift && !paymentRequired() && escrowState == TradeEscrowState.NONE,
                ErrorCode.SETTLEMENT_NOT_ELIGIBLE, "内部补贴结算只适用于非赠送零实付订单");
        Invariant.check(settlementState == SettlementState.NOT_SETTLED
                        || settlementState == SettlementState.SETTLEMENT_FAILED,
                ErrorCode.SETTLEMENT_ALREADY_DONE, "内部补贴订单已结算或结算仍在处理中");
        Invariant.check(shippingState.received(), ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                "内部补贴结算前必须完成商品交付");
        return new SecondhandOrder(orderId, tenantId, orderNo, listingId, sellerId, buyerId, itemTitle, price,
                paidAmount, refundedAmount, payerAccountId, holdingAccountId, orderState, paymentState,
                shippingState, escrowState, SettlementState.SETTLED, createdAt, paidAt, shippedAt, receivedAt,
                completedAt, cancelledAt, closedAt, version + 1, arbitrations, pendingRefundTicket,
                pendingRefundAmount, pickupAddress, remark, carrierCode, trackingNo, shipNote, refundRejectedAt,
                refundRejectReason, freeGift, giftClaimDeadlineAt);
    }

    public SecondhandOrder failSettlement(String businessEventId, Supervision channel, TradeOrderState expectedState,
                                          long expectVersion) {
        requireConditional(expectedState, expectVersion, orderState, "放款失败回执");
        // 失败回执可能来自放款腿，也可能来自佣金腿：两者都表示“这次放款流程没有完成”，
        // 必须退回可重试态，下一轮 release() 按同一对幂等键重投。成功回执仍只认放款腿
        // （见 confirmSettlement），否则佣金到账会把订单提前标成已结算。
        Invariant.check(escrowReleaseEventId().equals(businessEventId)
                        || secondhandPlatformFeeEventId().equals(businessEventId),
                ErrorCode.VALIDATION_FAILED, "放款/佣金回执幂等键与订单不匹配: " + businessEventId);
        Invariant.check(!settlementState.alreadyDone(), ErrorCode.SETTLEMENT_ALREADY_DONE, "担保资金已放款，失败回执过期");
        return with(orderState, paymentState, shippingState, escrowState, SettlementState.SETTLEMENT_FAILED,
                paidAmount, refundedAmount, payerAccountId, holdingAccountId, channel.at(), arbitrations);
    }

    /** 放款失败后重试：幂等键不变，由资金上下文唯一索引保证只成功一次。 */
    public SecondhandOrder retrySettlement(Supervision actor, TradeOrderState expectedState, long expectVersion) {
        requireConditional(expectedState, expectVersion, orderState, "重试放款");
        Invariant.check(!settlementState.alreadyDone(), ErrorCode.SETTLEMENT_ALREADY_DONE, "担保资金已放款，无需重试");
        Invariant.check(!hasUnexecutedArbitration(), ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                "本单有未执行完毕的仲裁案，资金去向未定：先让裁决执行收敛再放款（D-FA-011）");
        Invariant.check(escrowState.holdsFunds(), ErrorCode.TRADE_ESCROW_NOT_RELEASED,
                "担保资金已离开平台（" + escrowState + "），不得重试放款");
        return with(orderState, paymentState, shippingState, TradeEscrowState.RELEASE_READY,
                SettlementState.SETTLEMENT_REQUESTED, paidAmount, refundedAmount, payerAccountId, holdingAccountId,
                actor.at(), arbitrations);
    }

    // ------------------------------------------------------------------ 内部

    /**
     * 裁决退款即为审批：把付款态推进到"退款已申请"并封存裁决案，真正的资金流出由
     * {@code SettlementCommand(ESCROW_REFUND)} 与后续 {@link #confirmRefund} 回执完成。
     */
    private SecondhandOrder approveRuledRefund(ArbitrationCase ruled, TradeOrderState targetOrder,
                                               Supervision executor, List<ArbitrationCase> cases,
                                               boolean refundFundedBySellerWallet) {
        Money amount = Invariant.requireNonNull(ruled.refundAmount(), ErrorCode.VALIDATION_FAILED,
                "裁决退款金额为空，案号 " + ruled.caseId());
        Invariant.check(!settlementState.inFlight(), ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                "放款命令仍在途，担保余额不得同时用于退款：请等待放款回执后再处理售后");
        // 担保轴守卫（fullaudit-20261006 D-FA-011）：担保资金已放款（RELEASED/SETTLED）时，卖家已拿走净额，
        // 再从共享担保池退裁决金额就是"同一笔担保资金两头出账、差额由别的订单垫付"。
        // V176 起放款后的裁决退款可以执行，但**资金源必须是卖家钱包**（{@code refundFundedBySellerWallet}）：
        // 钱从卖家自己的账户回冲，滴水不进担保池，D-FA-011 的顾虑（垫付/池内串账）随之消失。
        Invariant.check(!settlementState.alreadyDone() && escrowState != TradeEscrowState.RELEASED
                        || refundFundedBySellerWallet,
                ErrorCode.SETTLEMENT_ALREADY_DONE,
                "担保资金已放款（escrow=" + escrowState + " settlement=" + settlementState
                        + "），裁决退款不得从担保池执行；放款后的退款须由卖家钱包出款");
        Invariant.check(!refundFundedBySellerWallet || settlementState == SettlementState.SETTLED,
                ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                "卖家钱包出款的裁决退款只适用于已放款订单（settlement=" + settlementState + "）");
        Invariant.check(paymentState == PaymentState.PAID || paymentState == PaymentState.REFUNDED_PARTIAL
                        || paymentState == PaymentState.REFUND_REQUESTED,
                ErrorCode.TRADE_STATE_TRANSITION_DENIED, "当前付款态 " + paymentState + " 不可执行裁决退款");
        Invariant.checkSameCurrency(refundable(), amount, "裁决退款金额币种与订单不一致");
        Invariant.check(amount.isPositive(), ErrorCode.REFUND_EXCEEDS_PAID, "裁决退款金额必须为正");
        Invariant.check(!amount.isGreaterThan(refundable()), ErrorCode.REFUND_EXCEEDS_PAID,
                "裁决退款金额 " + amount + " 超过可退余额 " + refundable());
        // 裁决执行也是"投一条退款命令"，与审核通道共用同一条在途事实：本单已有未回执的退款命令时，
        // 谁来执行裁决都不能再投第二条（工单号用案号，回执也按案号对）。
        Invariant.check(pendingRefundTicket == null, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "本单已有一条在途退款命令（工单 " + pendingRefundTicket + "），裁决执行不得再投一条");
        // 已放款的单全额退款也只改付款事实：主流程仍是"已完成"（货款已结、担保已释放），
        // 退款是一条售后回冲，不把订单改写成取消、也不把担保态改成 REFUNDED（那会撞
        // "RELEASED 必须配 SETTLED"的不变量，且事实本就不成立）。
        TradeOrderState nextOrder = settlementState == SettlementState.SETTLED ? orderState : targetOrder;
        return with(nextOrder, PaymentState.REFUND_REQUESTED, shippingState, escrowState, settlementState,
                paidAmount, refundedAmount, payerAccountId, holdingAccountId, executor.at(), cases,
                price, ruled.caseId(), null, carrierCode, trackingNo, shipNote,
                refundRejectedAt, refundRejectReason, CancelledAtPolicy.KEEP);
    }

    private SecondhandOrder applyRefund(Money amount, Instant at, List<ArbitrationCase> cases,
                                        TradeOrderState targetOrder) {
        requireRefundable(amount);
        Money refunded = refundedAmount.add(amount);
        Invariant.check(!refunded.isGreaterThan(paidAmount), ErrorCode.REFUND_EXCEEDS_PAID,
                "累计退款 " + refunded + " 超过实付 " + paidAmount);
        PaymentState nextPayment = refunded.equals(paidAmount) ? PaymentState.REFUNDED_FULL
                : PaymentState.REFUNDED_PARTIAL;
        // 已放款的单（结算 SETTLED/担保 RELEASED）没有"担保态退回"这回事：货款早已出账，
        // 售后回冲只改付款事实，担保轴保持 RELEASED（否则撞"RELEASED 必须配 SETTLED"不变量）。
        TradeEscrowState nextEscrow = nextPayment == PaymentState.REFUNDED_FULL
                && settlementState != SettlementState.SETTLED
                ? TradeEscrowState.REFUNDED : escrowState;
        // 回执落地 ⇒ 在途命令被消费，工单号随之释放：下一笔退款可以重新申请、重新审核。
        // 买家主张额同时清空（该笔退款已落账），避免下一笔申请沿用旧额。
        return with(targetOrder, nextPayment, shippingState, nextEscrow, settlementState, paidAmount, refunded,
                payerAccountId, holdingAccountId, at, cases, price, null, null, carrierCode, trackingNo, shipNote,
                refundRejectedAt, refundRejectReason, CancelledAtPolicy.KEEP);
    }

    private void requireRefundable(Money amount) {
        Invariant.check(paymentState.refundable(), ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "当前付款态 " + paymentState + " 不可退款");
        // 币种先对齐再比大小：Money 的比较要求同币种并抛 IllegalArgumentException，
        // 而金额是调用方给的（后台"强制退款"直接拿请求体的 currency 造 Money）⇒
        // 一个写错的币种会变成 500，而不是"这个请求不合法"。见 §55。
        Invariant.checkSameCurrency(refundable(), amount, "退款金额币种与订单不一致");
        Invariant.check(amount.isPositive(), ErrorCode.REFUND_EXCEEDS_PAID,
                freeGift() ? "免费送订单不存在可退资金" : "退款金额必须为正");
        Invariant.check(!amount.isGreaterThan(refundable()), ErrorCode.REFUND_EXCEEDS_PAID,
                "退款金额 " + amount + " 超过可退余额 " + refundable());
    }

    private void requireMatchingEventId(String businessEventId) {
        Invariant.check(escrowReleaseEventId().equals(businessEventId), ErrorCode.VALIDATION_FAILED,
                "放款回执幂等键与订单不匹配: " + businessEventId);
    }

    private ArbitrationCase requireCase(PublicId caseId) {
        return arbitration(caseId).orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND
                .of("订单 " + orderId + " 不存在仲裁案 " + caseId));
    }

    private List<ArbitrationCase> replaceCase(ArbitrationCase updated) {
        List<ArbitrationCase> next = new ArrayList<>(arbitrations.size());
        for (ArbitrationCase existing : arbitrations) {
            next.add(existing.caseId().equals(updated.caseId()) ? updated : existing);
        }
        return List.copyOf(next);
    }

    private void authorizePartyOrAdmin(Supervision actor, PublicId party, String action) {
        Objects.requireNonNull(actor, "actor");
        Invariant.check(actor.operatorId().equals(party) || actor.executedByAdmin(), ErrorCode.ACCESS_DENIED,
                action + " 只能由对应当事人或管理员执行");
    }

    /** 确认收货的授权规则：买家本人；管理员或系统则必须带超时依据/审批引用。 */
    private void authorizeReceipt(Supervision actor) {
        Objects.requireNonNull(actor, "actor");
        if (actor.operatorId().equals(buyerId)) {
            return;
        }
        Invariant.check(actor.role().administrative(), ErrorCode.ACCESS_DENIED,
                "确认收货只能由买家本人、管理员或系统到期执行");
        Invariant.check(actor.approvalRef() != null, ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL,
                "强制/自动确认收货必须携带超时依据或审批引用");
    }

    private void requireConditional(TradeOrderState expectedState, long expectVersion, TradeOrderState target,
                                    String action) {
        if (version != expectVersion) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of(
                    action + " 版本不匹配：期望 " + expectVersion + "，实际 " + version);
        }
        if (orderState != expectedState) {
            throw ErrorCode.TRADE_STATE_TRANSITION_DENIED.of(
                    action + " 要求当前主流程态 " + expectedState + "，实际 " + orderState);
        }
        if (target != orderState) {
            orderState.requireCanMoveTo(target, action);
        }
    }

    private SecondhandOrder with(TradeOrderState nextOrder, PaymentState nextPayment,
                                 TradeShippingState nextShipping, TradeEscrowState nextEscrow,
                                 SettlementState nextSettlement, Money nextPaid, Money nextRefunded,
                                 PublicId nextPayer, PublicId nextHolding, Instant at, List<ArbitrationCase> cases) {
        return with(nextOrder, nextPayment, nextShipping, nextEscrow, nextSettlement, nextPaid, nextRefunded,
                nextPayer, nextHolding, at, cases, price, pendingRefundTicket, pendingRefundAmount,
                carrierCode, trackingNo, shipNote, refundRejectedAt, refundRejectReason, CancelledAtPolicy.KEEP);
    }

    /** 只换价格的收敛点：在途退款工单与待审批退款额原样带过去。 */
    private SecondhandOrder with(TradeOrderState nextOrder, PaymentState nextPayment,
                                 TradeShippingState nextShipping, TradeEscrowState nextEscrow,
                                 SettlementState nextSettlement, Money nextPaid, Money nextRefunded,
                                 PublicId nextPayer, PublicId nextHolding, Instant at, List<ArbitrationCase> cases,
                                 Money nextPrice) {
        return with(nextOrder, nextPayment, nextShipping, nextEscrow, nextSettlement, nextPaid, nextRefunded,
                nextPayer, nextHolding, at, cases, nextPrice, pendingRefundTicket, pendingRefundAmount,
                carrierCode, trackingNo, shipNote, refundRejectedAt, refundRejectReason, CancelledAtPolicy.KEEP);
    }

    /**
     * 五根轴的唯一收敛点：任何轴的非法迁移都在这里被拒，时间戳只在对应状态首次达成时写入且不再覆盖，
     * 因此"完成时间"这类事实不会被后续仲裁回滚冲掉（V1 双向出账的根因）。
     * 快照列（自取地点）原样透传；交付事实（方式/运单号）只在发货迁移随凭证写入一次。
     */
    /**
     * 取消时刻（cancelledAt）在迁移收敛点的处置策略：
     * <ul>
     *   <li>{@code KEEP}——首写即粘（时间戳只在对应状态首次达成时写入且不再覆盖）；</li>
     *   <li>{@code CLEAR}——申请被否决（拒绝/撤销）后订单回到 PAID，不再处于"已取消"，
     *       下一次退款申请重新起算倒计时；</li>
     *   <li>{@code RESET}——同一订单部分退款后的<b>再次申请</b>：取消时刻按本次申请重置，
     *       卖家协商窗口重新起算。否则沿用第一次申请的时刻 ⇒ 窗口早已过期，扫描器会秒级
     *       自动通过，卖家对第二笔退款没有任何响应窗口（2026-11-15 修复）。</li>
     * </ul>
     */
    private enum CancelledAtPolicy { KEEP, CLEAR, RESET }

    private SecondhandOrder with(TradeOrderState nextOrder, PaymentState nextPayment,
                                 TradeShippingState nextShipping, TradeEscrowState nextEscrow,
                                 SettlementState nextSettlement, Money nextPaid, Money nextRefunded,
                                 PublicId nextPayer, PublicId nextHolding, Instant at, List<ArbitrationCase> cases,
                                 Money nextPrice, PublicId nextPendingRefundTicket, Money nextPendingRefundAmount,
                                 String nextCarrierCode, String nextTrackingNo, String nextShipNote,
                                 Instant nextRefundRejectedAt, String nextRefundRejectReason,
                                 CancelledAtPolicy cancelledAtPolicy) {
        requireAxis(nextOrder == orderState || orderState.canMoveTo(nextOrder), "主流程", orderState, nextOrder);
        requireAxis(nextPayment == paymentState || paymentState.canMoveTo(nextPayment), "付款", paymentState,
                nextPayment);
        requireAxis(nextShipping == shippingState || shippingState.canMoveTo(nextShipping), "物流", shippingState,
                nextShipping);
        requireAxis(nextEscrow == escrowState || escrowState.canMoveTo(nextEscrow), "担保", escrowState, nextEscrow);
        requireAxis(nextSettlement == settlementState || settlementState.canMoveTo(nextSettlement), "结算",
                settlementState, nextSettlement);
        return new SecondhandOrder(orderId, tenantId, orderNo, listingId, sellerId, buyerId, itemTitle,
                nextPrice, nextPaid, nextRefunded, nextPayer, nextHolding,
                nextOrder, nextPayment, nextShipping, nextEscrow, nextSettlement,
                createdAt,
                paidAt != null ? paidAt : (nextPayment == PaymentState.PAID ? at : null),
                shippedAt != null ? shippedAt : (nextShipping == TradeShippingState.SHIPPED ? at : null),
                receivedAt != null ? receivedAt : (nextShipping == TradeShippingState.RECEIVED ? at : null),
                completedAt != null ? completedAt : (nextOrder == TradeOrderState.COMPLETED ? at : null),
                // clearCancelledAt：退款申请被否决后订单回到 PAID，旧取消时刻不再有意义；
                // 若不清空，下一次退款申请会沿用旧取消时刻 ⇒ 倒计时/超时自动审批立即到期（真实缺陷）。
                // RESET：同单部分退款后的再次申请按本次申请时刻重置，卖家协商窗口重新起算。
                cancelledAtPolicy == CancelledAtPolicy.CLEAR ? null
                        : cancelledAtPolicy == CancelledAtPolicy.RESET ? at
                        : cancelledAt != null ? cancelledAt : (nextOrder == TradeOrderState.CANCELLED ? at : null),
                closedAt != null ? closedAt : (nextOrder == TradeOrderState.CLOSED ? at : null),
                version + 1, cases, nextPendingRefundTicket, nextPendingRefundAmount, pickupAddress, remark,
                nextCarrierCode, nextTrackingNo, nextShipNote, nextRefundRejectedAt, nextRefundRejectReason,
                freeGift, giftClaimDeadlineAt);
    }

    private static void requireAxis(boolean legal, String axisName, Object from, Object to) {
        if (!legal) {
            throw ErrorCode.TRADE_STATE_TRANSITION_DENIED.of(axisName + "态迁移非法: " + from + " → " + to);
        }
    }

    @Override
    public String aggregateType() {
        return AGGREGATE_TYPE;
    }

    @Override
    public PublicId aggregateId() {
        return orderId;
    }

    @Override
    public Map<String, String> axes() {
        return Map.of(StateAxes.AXIS_ORDER, orderState.name(),
                StateAxes.AXIS_PAYMENT, paymentState.name(),
                StateAxes.AXIS_SHIPPING, shippingState.name(),
                StateAxes.AXIS_ESCROW, escrowState.name(),
                StateAxes.AXIS_SETTLEMENT, settlementState.name());
    }
}
