package com.feige.v2.commerce.domain.errand;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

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
 * 跑腿订单聚合。
 *
 * <p>骑手收益一律通过 {@link SettlementCommand} 投递给资金上下文入账，本聚合从不表达"骑手余额增加了"
 * 这类事实；能留下的只有结算意图（{@code settlementState}）与幂等键。这样"重复完成""补偿重放"
 * "管理员重复操作"最多产生同一条命令，不会产生第二笔钱。
 *
 * <p>与二手一致：所有迁移都要求 {@code expectedState + expectVersion}（条件 + version CAS），
 * 状态轴合法性只在 {@link #with} 一处收敛。
 */
public record ErrandOrder(
        PublicId orderId,
        long tenantId,
        String orderNo,
        PublicId publisherId,
        PublicId riderId,
        PublicId campusId,
        int requiredRiderTier,
        int distanceMeters,
        Instant serviceWindowStart,
        Instant serviceWindowEnd,
        String pickUpPoint,
        String deliverToPoint,
        Funds funds,
        Status status,
        Timeline timeline,
        long version,
        PublicId pendingRefundTicket) implements StateAxes {

    public static final String AGGREGATE_TYPE = "errand_order";

    public ErrandOrder {
        orderId = Objects.requireNonNull(orderId, "orderId");
        orderNo = Invariant.requireText(orderNo, ErrorCode.VALIDATION_FAILED, "订单号不能为空");
        publisherId = Objects.requireNonNull(publisherId, "publisherId");
        campusId = Objects.requireNonNull(campusId, "campusId");
        pickUpPoint = Invariant.requireText(pickUpPoint, ErrorCode.VALIDATION_FAILED, "取货点不能为空");
        deliverToPoint = Invariant.requireText(deliverToPoint, ErrorCode.VALIDATION_FAILED, "送达点不能为空");
        funds = Objects.requireNonNull(funds, "funds");
        status = Objects.requireNonNull(status, "status");
        timeline = Objects.requireNonNull(timeline, "timeline");
        serviceWindowStart = Objects.requireNonNull(serviceWindowStart, "serviceWindowStart");
        serviceWindowEnd = Objects.requireNonNull(serviceWindowEnd, "serviceWindowEnd");
        checkInvariants(tenantId, riderId, requiredRiderTier, distanceMeters, serviceWindowStart, serviceWindowEnd,
                funds, status, timeline, version, pendingRefundTicket);
    }

    /** 金额与账户事实：{@code riderEarning}/{@code riderDebitAmount} 一旦写下即为结算事实，不随政策变化。 */
    public record Funds(Money fee, Money paidAmount, Money refundedAmount, Money riderEarning,
                        Money riderDebitAmount, PublicId payerAccountId, PublicId holdingAccountId) {

        public Funds {
            fee = Objects.requireNonNull(fee, "fee");
            paidAmount = Objects.requireNonNull(paidAmount, "paidAmount");
            refundedAmount = Objects.requireNonNull(refundedAmount, "refundedAmount");
        }

        Funds withAmounts(Money nextPaid, Money nextRefunded, PublicId payer, PublicId holding) {
            return new Funds(fee, nextPaid, nextRefunded, riderEarning, riderDebitAmount, payer, holding);
        }

        Funds withEarning(Money earning) {
            return new Funds(fee, paidAmount, refundedAmount, earning, riderDebitAmount, payerAccountId,
                    holdingAccountId);
        }

        Funds withDebit(Money debit) {
            return new Funds(fee, paidAmount, refundedAmount, riderEarning, debit, payerAccountId, holdingAccountId);
        }
    }

    public record Status(ErrandOrderState orderState, PaymentState paymentState, SettlementState settlementState) {

        public Status {
            orderState = Objects.requireNonNull(orderState, "orderState");
            paymentState = Objects.requireNonNull(paymentState, "paymentState");
            settlementState = Objects.requireNonNull(settlementState, "settlementState");
        }
    }

    public record Timeline(Instant createdAt, Instant paidAt, Instant acceptedAt, Instant pickedUpAt,
                           Instant deliveredAt, Instant completedAt, Instant cancelledAt) {
    }

    public record NewErrandOrder(
            PublicId orderId,
            long tenantId,
            String orderNo,
            PublicId publisherId,
            PublicId campusId,
            int requiredRiderTier,
            int distanceMeters,
            Instant serviceWindowStart,
            Instant serviceWindowEnd,
            String pickUpPoint,
            String deliverToPoint,
            Money fee,
            Instant createdAt) {
    }

    public record PaymentConfirmation(PublicId paymentId, Money paidAmount, PublicId payerAccountId,
                                      PublicId holdingAccountId, Instant at) {

        public PaymentConfirmation {
            paymentId = Objects.requireNonNull(paymentId, "paymentId");
            paidAmount = Objects.requireNonNull(paidAmount, "paidAmount");
            payerAccountId = Objects.requireNonNull(payerAccountId, "payerAccountId");
            holdingAccountId = Objects.requireNonNull(holdingAccountId, "holdingAccountId");
            at = Objects.requireNonNull(at, "at");
        }
    }

    public record RiderAcceptance(PublicId riderId, Instant at) {

        public RiderAcceptance {
            riderId = Objects.requireNonNull(riderId, "riderId");
            at = Objects.requireNonNull(at, "at");
        }
    }

    /** 取货/送达凭证：照片等证据留在媒体上下文，这里只保存引用，防止凭证被当事件顺带删除。 */
    public record DeliveryProof(String evidenceReference, String note, Instant at) {

        public DeliveryProof {
            evidenceReference = Invariant.requireText(evidenceReference, ErrorCode.VALIDATION_FAILED,
                    "取货/送达必须登记凭证引用");
            at = Objects.requireNonNull(at, "at");
        }
    }

    public record RefundTicket(PublicId ticketId, Money amount, String reason) {

        public RefundTicket {
            ticketId = Objects.requireNonNull(ticketId, "ticketId");
            amount = Objects.requireNonNull(amount, "amount");
            reason = Invariant.requireText(reason, ErrorCode.VALIDATION_FAILED, "退款必须写明原因");
        }
    }

    // ------------------------------------------------------------------ 工厂与查询

    public static ErrandOrder open(NewErrandOrder spec) {
        Invariant.check(spec.tenantId() > 0, ErrorCode.TENANT_CONTEXT_MISSING, "开单缺少服务端签发的租户");
        Invariant.check(Money.CNY.equals(spec.fee().currency()), ErrorCode.VALIDATION_FAILED,
                "V2 跑腿费当前只支持 CNY，收到币种 " + spec.fee().currency());
        Invariant.check(spec.fee().isPositive(), ErrorCode.VALIDATION_FAILED, "跑腿费必须为正，0 元跑腿不在担保交易范围内");
        Invariant.check(spec.distanceMeters() >= 0, ErrorCode.VALIDATION_FAILED,
                "配送距离非法: " + spec.distanceMeters());
        Invariant.check(spec.requiredRiderTier() >= 1, ErrorCode.VALIDATION_FAILED,
                "骑手资质等级下限非法: " + spec.requiredRiderTier());
        Invariant.check(!spec.serviceWindowEnd().isBefore(spec.serviceWindowStart()), ErrorCode.VALIDATION_FAILED,
                "服务时段结束早于开始");
        return new ErrandOrder(spec.orderId(), spec.tenantId(), spec.orderNo(), spec.publisherId(), null,
                spec.campusId(), spec.requiredRiderTier(), spec.distanceMeters(), spec.serviceWindowStart(),
                spec.serviceWindowEnd(), spec.pickUpPoint(), spec.deliverToPoint(),
                new Funds(spec.fee(), Money.ZERO_CNY, Money.ZERO_CNY, null, null, null, null),
                new Status(ErrandOrderState.CREATED, PaymentState.UNPAID, SettlementState.NOT_SETTLED),
                new Timeline(spec.createdAt(), null, null, null, null, null, null), 1L, null);
    }

    public ErrandOrderState orderState() {
        return status.orderState();
    }

    public PaymentState paymentState() {
        return status.paymentState();
    }

    public SettlementState settlementState() {
        return status.settlementState();
    }

    public Money fee() {
        return funds.fee();
    }

    public Money paidAmount() {
        return funds.paidAmount();
    }

    public Money refundedAmount() {
        return funds.refundedAmount();
    }

    public Money riderEarning() {
        return funds.riderEarning();
    }

    public Money riderDebitAmount() {
        return funds.riderDebitAmount();
    }

    public Instant createdAt() {
        return timeline.createdAt();
    }

    public Instant paidAt() {
        return timeline.paidAt();
    }

    public Instant acceptedAt() {
        return timeline.acceptedAt();
    }

    public Instant completedAt() {
        return timeline.completedAt();
    }

    public Instant pickedUpAt() {
        return timeline.pickedUpAt();
    }

    public Instant deliveredAt() {
        return timeline.deliveredAt();
    }

    public Instant cancelledAt() {
        return timeline.cancelledAt();
    }

    public boolean terminal() {
        return orderState().terminal();
    }

    public Money refundable() {
        return funds.paidAmount().subtract(funds.refundedAmount());
    }

    /** 骑手收益幂等键：同一订单同一类型只允许成功一次，格式在主文档里固定为 {@code <orderId>:RIDER_EARNING}。 */
    public String riderEarningEventId() {
        return orderId.value() + ":" + SettlementCommand.SettlementKind.RIDER_EARNING.idempotencySuffix();
    }

    public String riderDebitEventId() {
        return orderId.value() + ":" + SettlementCommand.SettlementKind.RIDER_DEBIT.idempotencySuffix();
    }

    public String refundEventId(PublicId ticketId) {
        return orderId.value() + ":" + SettlementCommand.SettlementKind.ESCROW_REFUND.idempotencySuffix()
                + ":" + ticketId.value();
    }

    public Instant acceptanceDeadline(OrderTimeoutPolicy timeouts) {
        return timeline.paidAt() == null ? null : timeouts.acceptanceDeadline(timeline.paidAt());
    }

    /**
     * 骑手收益命令。金额与幂等键都取自订单上已固化的事实，因此进程在投递前后崩溃都可原样重放，
     * 资金上下文以 {@code businessEventId} 唯一索引保证只有一笔入账。
     */
    public SettlementCommand earningCommand(PublicId riderAccountId, Instant at, String traceId) {
        Invariant.check(settlementState() != SettlementState.NOT_SETTLED, ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                "订单尚未进入结算流程");
        Money earning = Invariant.requireNonNull(funds.riderEarning(), ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                "订单未固化骑手收益金额");
        return new SettlementCommand(riderEarningEventId(), SettlementCommand.SettlementKind.RIDER_EARNING,
                orderId, AGGREGATE_TYPE, tenantId, null,
                Invariant.requireNonNull(riderAccountId, ErrorCode.RESOURCE_NOT_FOUND, "骑手结算账户不存在"),
                earning, at, traceId);
    }

    public SettlementCommand debitCommand(PublicId riderAccountId, Instant at, String traceId) {
        Money penalty = Invariant.requireNonNull(funds.riderDebitAmount(), ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                "订单未登记骑手违约扣款");
        return new SettlementCommand(riderDebitEventId(), SettlementCommand.SettlementKind.RIDER_DEBIT,
                orderId, AGGREGATE_TYPE, tenantId,
                Invariant.requireNonNull(riderAccountId, ErrorCode.RESOURCE_NOT_FOUND, "骑手结算账户不存在"),
                funds.holdingAccountId(), penalty, at, traceId);
    }

    public SettlementCommand refundCommand(PublicId ticketId, Money approvedAmount, Instant at, String traceId) {
        // 出账咽喉（与二手 SecondhandOrder#escrowRefundCommand 同一条规则）：命令只认聚合登记的那张工单。
        Invariant.check(ticketId != null && ticketId.equals(pendingRefundTicket),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "退款命令 " + ticketId + " 与本单登记在途的退款 " + pendingRefundTicket + " 不是同一笔");
        Invariant.check(approvedAmount != null && approvedAmount.isPositive(), ErrorCode.VALIDATION_FAILED,
                "退款命令金额非法: " + approvedAmount);
        Invariant.check(!approvedAmount.isGreaterThan(refundable()), ErrorCode.REFUND_EXCEEDS_PAID,
                "退款命令金额 " + approvedAmount + " 超过可退余额 " + refundable());
        return new SettlementCommand(refundEventId(ticketId),
                SettlementCommand.SettlementKind.ESCROW_REFUND, orderId, AGGREGATE_TYPE, tenantId,
                Invariant.requireNonNull(funds.holdingAccountId(), ErrorCode.SETTLEMENT_NOT_ELIGIBLE, "订单无担保持有账户"),
                Invariant.requireNonNull(funds.payerAccountId(), ErrorCode.SETTLEMENT_NOT_ELIGIBLE, "订单无原付款账户"),
                approvedAmount, at, traceId);
    }

    // ------------------------------------------------------------------ 状态迁移

    public ErrandOrder confirmPayment(ErrandOrder.PaymentConfirmation confirmation, Supervision channel,
                                      ErrandOrderState expectedState, long expectVersion) {
        Objects.requireNonNull(channel, "channel");
        requireConditional(expectedState, expectVersion, ErrandOrderState.PAID, "支付到账");
        Invariant.check(!paymentState().capturesFunds(), ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "重复支付回执：资金已确认到账");
        Invariant.check(confirmation.paidAmount().equals(funds.fee()), ErrorCode.PAYMENT_CALLBACK_AMOUNT_MISMATCH,
                "渠道实付 " + confirmation.paidAmount() + " 与订单应付 " + funds.fee() + " 不一致");
        return with(ErrandOrderState.PAID, PaymentState.PAID, settlementState(),
                funds.withAmounts(confirmation.paidAmount(), refundedAmount(), confirmation.payerAccountId(),
                        confirmation.holdingAccountId()),
                riderId, confirmation.at());
    }

    /**
     * 抢单：只有"尚无人接单"且版本未变才能成功，并发下由条件更新保证唯一胜出者。
     * 资质凭证（校园/时段/距离/等级/账号可用性）在此复核，不接受调用方口头声明。
     */
    public ErrandOrder accept(RiderAcceptance acceptance, RiderEligibility eligibility, Supervision actor,
                              ErrandOrderState expectedState, long expectVersion) {
        Objects.requireNonNull(acceptance, "acceptance");
        Invariant.check(eligibility != null, ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE, "缺少骑手资质核验结果");
        if (riderId != null || orderState() != ErrandOrderState.PAID) {
            throw ErrorCode.ERRAND_ALREADY_TAKEN.of("订单已派给骑手或被其他骑手抢先接单");
        }
        requireConditional(expectedState, expectVersion, ErrandOrderState.ACCEPTED, "骑手接单");
        Invariant.check(paymentState() == PaymentState.PAID, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "未支付订单不可接单");
        authorizeRiderEligibility(acceptance.riderId(), eligibility, acceptance.at(), actor);
        return with(ErrandOrderState.ACCEPTED, paymentState(), settlementState(), funds, acceptance.riderId(),
                acceptance.at());
    }

    public ErrandOrder markPickedUp(DeliveryProof proof, Supervision actor, ErrandOrderState expectedState,
                                    long expectVersion) {
        Objects.requireNonNull(proof, "proof");
        requireConditional(expectedState, expectVersion, ErrandOrderState.PICKED_UP, "取货");
        authorizeRider(actor, "取货");
        return with(ErrandOrderState.PICKED_UP, paymentState(), settlementState(), funds, riderId, proof.at());
    }

    public ErrandOrder markDelivered(DeliveryProof proof, Supervision actor, ErrandOrderState expectedState,
                                     long expectVersion) {
        Objects.requireNonNull(proof, "proof");
        requireConditional(expectedState, expectVersion, ErrandOrderState.DELIVERED, "送达");
        authorizeRider(actor, "送达");
        return with(ErrandOrderState.DELIVERED, paymentState(), settlementState(), funds, riderId, proof.at());
    }

    /**
     * 用户确认完成（或管理员/系统到期强制完成）：固化骑手收益金额并进入待结算。
     * 收益金额在此刻成为订单事实，之后重放或补偿都不会因政策变化算出第二笔不同的钱。
     */
    public ErrandOrder complete(Money netEarning, Supervision actor, ErrandOrderState expectedState,
                               long expectVersion) {
        requireConditional(expectedState, expectVersion, ErrandOrderState.COMPLETED, "完成订单");
        Invariant.check(orderState() != ErrandOrderState.COMPLETED, ErrorCode.TRADE_ALREADY_COMPLETED,
                "重复完成被拒绝：结算命令已生成");
        authorizePublisherOrAdmin(actor, "完成订单");
        Invariant.check(paymentState() == PaymentState.PAID, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "未支付订单不能完成");
        Invariant.check(riderId != null, ErrorCode.TRADE_STATE_TRANSITION_DENIED, "无骑手履约，不能结算收益");
        Invariant.check(netEarning != null && netEarning.isPositive(), ErrorCode.VALIDATION_FAILED,
                "骑手收益金额非法: " + netEarning);
        Invariant.check(!netEarning.isGreaterThan(funds.fee()), ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                "骑手收益 " + netEarning + " 超过订单金额 " + funds.fee());
        Invariant.check(settlementState().canMoveTo(SettlementState.SETTLEMENT_REQUESTED),
                ErrorCode.SETTLEMENT_ALREADY_DONE, "结算态 " + settlementState() + " 不可再次发起");
        return with(ErrandOrderState.COMPLETED, paymentState(), SettlementState.SETTLEMENT_REQUESTED,
                funds.withEarning(netEarning), riderId, actor.at());
    }

    /** 放款/入账回执：同一幂等键只允许一次成功。 */
    public ErrandOrder confirmSettlement(String businessEventId, Supervision channel, ErrandOrderState expectedState,
                                         long expectVersion) {
        requireConditional(expectedState, expectVersion, orderState(), "结算回执");
        requireMatchingEventId(businessEventId);
        Invariant.check(!settlementState().alreadyDone(), ErrorCode.SETTLEMENT_ALREADY_DONE,
                "骑手收益已入账，回执为重放");
        Invariant.check(settlementState() == SettlementState.SETTLEMENT_REQUESTED, ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                "结算态 " + settlementState() + " 不可标记为已入账");
        return with(orderState(), paymentState(), SettlementState.SETTLED, funds, riderId, channel.at());
    }

    public ErrandOrder failSettlement(String businessEventId, Supervision channel, ErrandOrderState expectedState,
                                      long expectVersion) {
        requireConditional(expectedState, expectVersion, orderState(), "结算失败回执");
        requireMatchingEventId(businessEventId);
        Invariant.check(!settlementState().alreadyDone(), ErrorCode.SETTLEMENT_ALREADY_DONE,
                "骑手收益已入账，失败回执为重放");
        return with(orderState(), paymentState(), SettlementState.SETTLEMENT_FAILED, funds, riderId, channel.at());
    }

    /** 结算失败后重试：幂等键与金额均来自订单事实，可安全重放。 */
    public ErrandOrder retrySettlement(Supervision actor, ErrandOrderState expectedState, long expectVersion) {
        requireConditional(expectedState, expectVersion, orderState(), "重试结算");
        Invariant.check(!settlementState().alreadyDone(), ErrorCode.SETTLEMENT_ALREADY_DONE,
                "骑手收益已入账，无需重试");
        Invariant.check(settlementState() == SettlementState.SETTLEMENT_FAILED, ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                "结算态 " + settlementState() + " 不可重试");
        return with(orderState(), paymentState(), SettlementState.SETTLEMENT_REQUESTED, funds, riderId, actor.at());
    }

    /** 中止会不会把订单推进"待退款"：调用方据此决定要不要为这笔退款登记工单。 */
    public boolean abortsIntoRefund() {
        return paymentState().refundable();
    }

    /**
     * 中止派生退款时的工单归属：只有"这次中止本身把付款态推进到待退款"才需要新工单；
     * 本来就在途的单沿用原工单（同一笔退款不该有两个身份，见 §30 P0-F）。
     */
    private PublicId ticketForAbort(PublicId refundTicketId) {
        boolean bornHere = nextPaymentOnAbort() == PaymentState.REFUND_REQUESTED
                && paymentState() != PaymentState.REFUND_REQUESTED;
        Invariant.check(!bornHere || refundTicketId != null, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "中止派生的在途退款必须登记工单号（命令要按它取，回执要按它对）");
        return bornHere ? refundTicketId : pendingRefundTicket;
    }

    /** 用户/管理员取消：骑手已接单后必须由管理员执行，普通用户改走违约回退流程。 */
    public ErrandOrder cancel(PublicId refundTicketId, Supervision actor, ErrandOrderState expectedState,
                              long expectVersion) {
        requireConditional(expectedState, expectVersion, ErrandOrderState.CANCELLED, "取消订单");
        authorizePublisherOrAdmin(actor, "取消订单");
        Invariant.check(!terminal(), ErrorCode.TRADE_STATE_TRANSITION_DENIED, "订单已在终态 " + orderState());
        Invariant.check(!orderState().accepted() || actor.executedByAdmin(), ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "骑手已接单，取消需要管理员审核或走违约回退入口");
        return with(ErrandOrderState.CANCELLED, nextPaymentOnAbort(), settlementState(), funds, riderId, actor.at(),
                ticketForAbort(refundTicketId));
    }

    /**
     * 骑手违约回退：订单过期、用户全额退款、并对骑手记一笔扣回。
     * 扣回金额同样是订单事实，重复声明违约会被拒绝。
     */
    public ErrandOrder declareRiderDefault(Money penalty, PublicId refundTicketId, Supervision actor,
                                           ErrandOrderState expectedState, long expectVersion) {
        Invariant.check(penalty != null && penalty.isPositive(), ErrorCode.VALIDATION_FAILED,
                "违约扣款必须为正: " + penalty);
        Invariant.check(!penalty.isGreaterThan(funds.fee()), ErrorCode.VALIDATION_FAILED,
                "违约扣款不得超过订单金额");
        requireConditional(expectedState, expectVersion, ErrandOrderState.EXPIRED, "骑手违约回退");
        Invariant.check(orderState().inFulfilment(), ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "违约回退只能作用于进行中的订单（当前 " + orderState() + "）");
        Invariant.check(riderId != null, ErrorCode.TRADE_STATE_TRANSITION_DENIED, "无骑手接单，不存在违约方");
        authorizeAdminOrSystem(actor, "骑手违约回退");
        return with(ErrandOrderState.EXPIRED, nextPaymentOnAbort(), settlementState(), funds.withDebit(penalty),
                riderId, actor.at(), ticketForAbort(refundTicketId));
    }

    /** 无人接单超时：资金必须退回，订单不得停留在 PAID。 */
    public ErrandOrder expire(PublicId refundTicketId, Supervision actor, ErrandOrderState expectedState,
                              long expectVersion) {
        requireConditional(expectedState, expectVersion, ErrandOrderState.EXPIRED, "订单过期");
        Invariant.check(!terminal(), ErrorCode.TRADE_STATE_TRANSITION_DENIED, "订单已在终态 " + orderState());
        authorizeAdminOrSystem(actor, "订单过期");
        return with(ErrandOrderState.EXPIRED, nextPaymentOnAbort(), settlementState(), funds, riderId, actor.at(),
                ticketForAbort(refundTicketId));
    }

    /**
     * 退款审核通过：只推进"审核"事实，付款态保持在待退款。
     * 与二手一致——退款真正完成由 {@link #confirmRefund} 消费资金上下文回执来落地。
     */
    public ErrandOrder approveRefund(RefundTicket ticket, Supervision actor, ErrandOrderState expectedState,
                                     long expectVersion) {
        Objects.requireNonNull(ticket, "ticket");
        requireConditional(expectedState, expectVersion, orderState(), "退款审核");
        authorizeAdminOrSystem(actor, "退款审核");
        Invariant.check(paymentState() == PaymentState.REFUND_REQUESTED, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "没有待审核的退款申请（当前 " + paymentState() + "）");
        Invariant.check(pendingRefundTicket == null || pendingRefundTicket.equals(ticket.ticketId()),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "本单已有一条在途退款命令（工单 " + pendingRefundTicket + "），换工单号审核就是第二次出账");
        requireRefundable(ticket.amount());
        return with(orderState(), PaymentState.REFUND_REQUESTED, settlementState(), funds, riderId, actor.at(),
                ticket.ticketId());
    }

    /** 退款到账回执：此刻订单才落到部分/全额退款。 */
    public ErrandOrder confirmRefund(RefundTicket ticket, Supervision channel, ErrandOrderState expectedState,
                                     long expectVersion) {
        Objects.requireNonNull(ticket, "ticket");
        requireConditional(expectedState, expectVersion, orderState(), "退款回执");
        Invariant.check(paymentState() == PaymentState.REFUND_REQUESTED, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "没有等待回执的退款（当前 " + paymentState() + "）");
        Invariant.check(pendingRefundTicket == null || pendingRefundTicket.equals(ticket.ticketId()),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "退款回执行号 " + ticket.ticketId() + " 与本单在途退款 " + pendingRefundTicket + " 不匹配");
        requireRefundable(ticket.amount());
        Money refunded = refundedAmount().add(ticket.amount());
        PaymentState nextPayment = refunded.equals(paidAmount()) ? PaymentState.REFUNDED_FULL
                : PaymentState.REFUNDED_PARTIAL;
        // 回执落地 ⇒ 在途命令被消费，工单号随之释放：这条单才有资格退下一笔或走结算。
        return with(orderState(), nextPayment, settlementState(),
                funds.withAmounts(paidAmount(), refunded, funds.payerAccountId(), funds.holdingAccountId()),
                riderId, channel.at(), null);
    }

    private void requireRefundable(Money amount) {
        // 与二手同一处：金额是调用方给的，币种必须先在领域里对齐，不能让 Money 的比较抛
        // IllegalArgumentException（那是 500，不是 400）。见 §55。
        Invariant.checkSameCurrency(refundable(), amount, "退款金额币种与订单不一致");
        Invariant.check(amount != null && amount.isPositive(), ErrorCode.REFUND_EXCEEDS_PAID, "退款金额必须为正");
        Invariant.check(!amount.isGreaterThan(refundable()), ErrorCode.REFUND_EXCEEDS_PAID,
                "退款金额 " + amount + " 超过可退余额 " + refundable());
        Money prospective = refundedAmount().add(amount);
        Invariant.check(!prospective.isGreaterThan(paidAmount()), ErrorCode.REFUND_EXCEEDS_PAID,
                "累计退款 " + prospective + " 超过实付 " + paidAmount());
    }

    // ------------------------------------------------------------------ 内部

    private PaymentState nextPaymentOnAbort() {
        return paymentState().refundable() ? PaymentState.REFUND_REQUESTED : paymentState();
    }

    private void authorizeRiderEligibility(PublicId candidate, RiderEligibility eligibility, Instant at,
                                           Supervision actor) {
        Invariant.check(actor.operatorId().equals(candidate), ErrorCode.ACCESS_DENIED, "骑手只能以本人身份接单");
        Invariant.check(eligibility.riderId().equals(candidate), ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE,
                "资质核验凭证与被核验骑手不一致");
        Invariant.check(eligibility.orderId().equals(orderId), ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE,
                "资质核验凭证属于其他订单");
        Invariant.check(eligibility.tenantId() == tenantId, ErrorCode.TENANT_MISMATCH,
                "资质核验凭证与订单不属于同一学校");
        Invariant.check(eligibility.campusId().equals(campusId), ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE,
                "骑手资质校园与订单校园不一致");
        Invariant.check(eligibility.riderTier() >= requiredRiderTier, ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE,
                "骑手等级 " + eligibility.riderTier() + " 低于订单要求 " + requiredRiderTier);
        Invariant.check(eligibility.distanceMeters() <= eligibility.maxDistanceMeters(),
                ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE, "配送距离超出骑手可承接范围");
        Invariant.check(!eligibility.evaluatedAt().isBefore(timeline.paidAt())
                        && !eligibility.evaluatedAt().isAfter(at),
                ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE, "资质核验凭证时间窗不合法，拒绝陈旧或未生效的凭证");
        Invariant.check(eligibility.eligible(), ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE, eligibility.describe());
    }

    private void authorizeRider(Supervision actor, String action) {
        Objects.requireNonNull(actor, "actor");
        Invariant.check(riderId != null, ErrorCode.TRADE_STATE_TRANSITION_DENIED, action + " 前必须已有骑手接单");
        Invariant.check(actor.operatorId().equals(riderId) || actor.executedByAdmin(), ErrorCode.ACCESS_DENIED,
                action + " 只能由接单骑手或管理员执行");
    }

    private void authorizePublisherOrAdmin(Supervision actor, String action) {
        Objects.requireNonNull(actor, "actor");
        Invariant.check(actor.operatorId().equals(publisherId) || actor.executedByAdmin(), ErrorCode.ACCESS_DENIED,
                action + " 只能由下单用户或管理员执行");
    }

    /** 违约回退、过期、退款审核都不允许由当事人（用户/骑手）自己触发。 */
    private void authorizeAdminOrSystem(Supervision actor, String action) {
        Objects.requireNonNull(actor, "actor");
        Invariant.check(actor.executedByAdmin(), ErrorCode.ACCESS_DENIED, action + " 只能由管理员或系统执行");
    }

    private void requireMatchingEventId(String businessEventId) {
        Invariant.check(riderEarningEventId().equals(businessEventId), ErrorCode.VALIDATION_FAILED,
                "结算回执幂等键与订单不匹配: " + businessEventId);
    }

    private void requireConditional(ErrandOrderState expectedState, long expectVersion, ErrandOrderState target,
                                    String action) {
        if (version != expectVersion) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of(
                    action + " 版本不匹配：期望 " + expectVersion + "，实际 " + version);
        }
        if (orderState() != expectedState) {
            throw ErrorCode.TRADE_STATE_TRANSITION_DENIED.of(
                    action + " 要求当前主流程态 " + expectedState + "，实际 " + orderState());
        }
        if (target != orderState()) {
            orderState().requireCanMoveTo(target, action);
        }
    }

    private ErrandOrder with(ErrandOrderState nextOrder, PaymentState nextPayment, SettlementState nextSettlement,
                             Funds nextFunds, PublicId nextRider, Instant at) {
        return with(nextOrder, nextPayment, nextSettlement, nextFunds, nextRider, at, pendingRefundTicket);
    }

    /** 工单也是收敛点的一部分：退款在途标记由谁登记、由谁清除，只有这条出口能保证与付款态同步。 */
    private ErrandOrder with(ErrandOrderState nextOrder, PaymentState nextPayment, SettlementState nextSettlement,
                             Funds nextFunds, PublicId nextRider, Instant at,
                             PublicId nextPendingRefundTicket) {
        Invariant.check(nextOrder == orderState() || orderState().canMoveTo(nextOrder),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                "主流程态迁移非法: " + orderState() + " → " + nextOrder);
        Invariant.check(nextPayment == paymentState() || paymentState().canMoveTo(nextPayment),
                ErrorCode.TRADE_STATE_TRANSITION_DENIED, "付款态迁移非法: " + paymentState() + " → " + nextPayment);
        Invariant.check(nextSettlement == settlementState() || settlementState().canMoveTo(nextSettlement),
                ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                "结算态迁移非法: " + settlementState() + " → " + nextSettlement);
        return new ErrandOrder(orderId, tenantId, orderNo, publisherId, nextRider, campusId, requiredRiderTier,
                distanceMeters, serviceWindowStart, serviceWindowEnd, pickUpPoint, deliverToPoint, nextFunds,
                new Status(nextOrder, nextPayment, nextSettlement),
                new Timeline(timeline.createdAt(),
                        timeline.paidAt() != null ? timeline.paidAt()
                                : (nextPayment == PaymentState.PAID ? at : null),
                        timeline.acceptedAt() != null ? timeline.acceptedAt()
                                : (nextOrder == ErrandOrderState.ACCEPTED ? at : null),
                        timeline.pickedUpAt() != null ? timeline.pickedUpAt()
                                : (nextOrder == ErrandOrderState.PICKED_UP ? at : null),
                        timeline.deliveredAt() != null ? timeline.deliveredAt()
                                : (nextOrder == ErrandOrderState.DELIVERED ? at : null),
                        timeline.completedAt() != null ? timeline.completedAt()
                                : (nextOrder == ErrandOrderState.COMPLETED ? at : null),
                        timeline.cancelledAt() != null ? timeline.cancelledAt()
                                : (nextOrder == ErrandOrderState.CANCELLED || nextOrder == ErrandOrderState.EXPIRED
                                ? at : null)),
                version + 1, nextPendingRefundTicket);
    }

    /**
     * 状态组合不变量：只能在构造参数上跑——记录的紧凑构造器执行完才给字段赋值，
     * 若在构造器内调用实例方法读字段，拿到的永远是 0/null。
     */
    private static void checkInvariants(long tenantId, PublicId riderId, int requiredRiderTier, int distanceMeters,
                                        Instant serviceWindowStart, Instant serviceWindowEnd, Funds funds,
                                        Status status, Timeline timeline, long version,
                                        PublicId pendingRefundTicket) {
        ErrandOrderState orderState = status.orderState();
        PaymentState paymentState = status.paymentState();
        SettlementState settlementState = status.settlementState();
        Invariant.check(tenantId > 0, ErrorCode.TENANT_CONTEXT_MISSING, "订单缺少租户归属");
        Invariant.check(version >= 1, ErrorCode.VALIDATION_FAILED, "订单版本必须从 1 起: " + version);
        Invariant.check(requiredRiderTier >= 1, ErrorCode.VALIDATION_FAILED, "骑手资质等级下限非法");
        Invariant.check(distanceMeters >= 0, ErrorCode.VALIDATION_FAILED, "配送距离不得为负");
        Invariant.check(!serviceWindowEnd.isBefore(serviceWindowStart), ErrorCode.VALIDATION_FAILED,
                "服务时段结束早于开始");
        for (Money money : List.of(funds.fee(), funds.paidAmount(), funds.refundedAmount())) {
            Invariant.check(Money.CNY.equals(money.currency()), ErrorCode.VALIDATION_FAILED,
                    "跑腿金额币种必须为 CNY: " + money);
        }
        Invariant.check(funds.fee().isPositive(), ErrorCode.VALIDATION_FAILED, "跑腿费必须为正");
        Invariant.check(!funds.refundedAmount().isGreaterThan(funds.paidAmount()), ErrorCode.REFUND_EXCEEDS_PAID,
                "累计退款 " + funds.refundedAmount() + " 超过实付 " + funds.paidAmount());
        Invariant.check(!funds.paidAmount().isGreaterThan(funds.fee()), ErrorCode.PAYMENT_CALLBACK_AMOUNT_MISMATCH,
                "实付 " + funds.paidAmount() + " 超过应付 " + funds.fee());
        if (paymentState == PaymentState.UNPAID) {
            Invariant.check(funds.paidAmount().isZero() && funds.payerAccountId() == null,
                    ErrorCode.TRADE_STATE_TRANSITION_DENIED, "未付款态不得携带实付金额或付款账户");
        }
        if (pendingRefundTicket != null) {
            // 与二手同一条事实（见 §30 P0-F）：退款命令已投递、回执未落时，"是哪一张工单在途"必须
            // 记在聚合里。没有它，换工单号再审一次就是对同一笔在途资金投出第二条 ESCROW_REFUND。
            Invariant.check(paymentState == PaymentState.REFUND_REQUESTED,
                    ErrorCode.TRADE_STATE_TRANSITION_DENIED, "在途退款工单必须伴随退款在途付款态");
        }
        if (paymentState.capturesFunds()) {
            Invariant.check(funds.paidAmount().isPositive() && funds.payerAccountId() != null
                            && funds.holdingAccountId() != null,
                    ErrorCode.TRADE_STATE_TRANSITION_DENIED, "已捕获资金态必须携带实付金额与双方账户");
        }
        if (orderState.accepted()) {
            Invariant.check(riderId != null && timeline.acceptedAt() != null, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                    "接单态必须已有骑手与接单时间");
        }
        if (orderState == ErrandOrderState.PICKED_UP || orderState == ErrandOrderState.DELIVERED
                || orderState == ErrandOrderState.COMPLETED) {
            Invariant.check(timeline.pickedUpAt() != null, ErrorCode.TRADE_STATE_TRANSITION_DENIED, "取货态缺少取货时间");
        }
        if (orderState == ErrandOrderState.DELIVERED || orderState == ErrandOrderState.COMPLETED) {
            Invariant.check(timeline.deliveredAt() != null, ErrorCode.TRADE_STATE_TRANSITION_DENIED, "送达态缺少送达时间");
        }
        if (orderState == ErrandOrderState.COMPLETED) {
            Invariant.check(timeline.completedAt() != null, ErrorCode.TRADE_STATE_TRANSITION_DENIED, "完成态缺少完成时间");
            Invariant.check(funds.riderEarning() != null && funds.riderEarning().isPositive(),
                    ErrorCode.SETTLEMENT_NOT_ELIGIBLE, "完成态必须已固化正的骑手收益");
            Invariant.check(settlementState != SettlementState.NOT_SETTLED, ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                    "完成态必须已进入结算流程");
        }
        if (settlementState == SettlementState.SETTLED) {
            Invariant.check(orderState == ErrandOrderState.COMPLETED, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                    "骑手收益已入账但订单未完成");
        }
        if (funds.riderEarning() != null && orderState != ErrandOrderState.COMPLETED) {
            throw ErrorCode.TRADE_STATE_TRANSITION_DENIED.of("只有完成订单可以固化骑手收益");
        }
        if (funds.riderDebitAmount() != null
                && orderState != ErrandOrderState.CANCELLED && orderState != ErrandOrderState.EXPIRED) {
            throw ErrorCode.TRADE_STATE_TRANSITION_DENIED.of("违约扣款只能出现在中止订单上");
        }
        if (orderState == ErrandOrderState.CANCELLED || orderState == ErrandOrderState.EXPIRED) {
            Invariant.check(timeline.cancelledAt() != null, ErrorCode.TRADE_STATE_TRANSITION_DENIED,
                    "中止态缺少取消/过期时间");
            if (funds.paidAmount().isPositive()) {
                Invariant.check(paymentState == PaymentState.REFUND_REQUESTED || paymentState.refunded(),
                        ErrorCode.TRADE_ESCROW_NOT_RELEASED, "已付款的中止订单必须进入退款流程，资金不得悬空");
            }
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
        return Map.of(StateAxes.AXIS_ORDER, orderState().name(),
                StateAxes.AXIS_PAYMENT, paymentState().name(),
                StateAxes.AXIS_SETTLEMENT, settlementState().name());
    }
}
