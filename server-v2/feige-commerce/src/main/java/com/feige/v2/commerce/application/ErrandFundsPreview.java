package com.feige.v2.commerce.application;

import com.feige.v2.commerce.domain.errand.ErrandCloseKind;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrder.RefundTicketRule;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import java.util.List;

/** 只把生产决策投影为资金腿，既不分配结算账户，也不实例化新退款票。 */
public final class ErrandFundsPreview {
    private ErrandFundsPreview() {}

    public enum Action {
        FORCE_REFUND, ORDER_CLOSE, ORDER_FORCE_CANCEL, ORDER_FORCE_COMPLETE, ESCROW_RELEASE, ERRAND_RIDER_DEFAULT,
        ERRAND_CONFIRM_DISPUTE_UPHOLD("AWAITING_CONFIRMATION", true),
        ERRAND_CONFIRM_DISPUTE_REJECT("AWAITING_CONFIRMATION", false),
        ERRAND_POSTSALE_DISPUTE_UPHOLD("POST_SALE", true),
        ERRAND_POSTSALE_DISPUTE_REJECT("POST_SALE", false);

        private final String disputeKind;
        private final boolean uphold;
        Action() { this(null, false); }
        Action(String disputeKind, boolean uphold) {
            this.disputeKind = disputeKind;
            this.uphold = uphold;
        }
        public String disputeKind() { return disputeKind; }
    }

    public enum Kind { WALLET_REFUND, RIDER_EARNING, RIDER_COMPENSATION, RIDER_DEBIT }
    public record Leg(Kind kind, Money amount, RefundTicketRule ticketRule, String eventId) {}
    public record Plan(ErrandOrderState target, List<Leg> legs) {
        public Plan { legs = List.copyOf(legs); }
    }

    static Plan decide(ErrandServiceSupport service, ErrandOrder order, Action action, Money requested,
                       Supervision actor, boolean locking) {
        if (action == Action.FORCE_REFUND) {
            order.checkRefundApproval(requested);
            RefundTicketRule rule = order.pendingRefundTicket() == null
                    ? RefundTicketRule.NEW_APPROVAL_ID : RefundTicketRule.ORIGINAL;
            return new Plan(order.orderState(), List.of(refund(order, requested, rule)));
        }
        if (action == Action.ORDER_FORCE_COMPLETE || action == Action.ESCROW_RELEASE) {
            ErrandOrder completed = order;
            if (!order.orderState().completed()) {
                if (action == Action.ESCROW_RELEASE) {
                    throw ErrorCode.CONTENT_STATE_TRANSITION_DENIED.of("订单未完成");
                }
                completed = order.completeByAdmin(actor, true, service.riderEarningOf(order), "preview",
                        order.orderState(), order.version());
            }
            service.revalidateRiderBeforeSettlement(completed,locking);
            return new Plan(completed.orderState(), List.of(new Leg(Kind.RIDER_EARNING,
                    completed.earningForSettlement(), RefundTicketRule.NONE, completed.riderEarningEventId())));
        }
        if (action.disputeKind() != null) {
            var result = "POST_SALE".equals(action.disputeKind())
                    ? order.postSaleDisputeOutcome(action.uphold, "preview", actor, order.orderState(), order.version())
                    : order.confirmationDisputeOutcome(action.uphold, "preview", actor, order.orderState(), order.version());
            RefundTicketRule rule = result.needsNewTicket() ? RefundTicketRule.NEW_ON_EXECUTION
                    : order.pendingRefundTicket() != null ? RefundTicketRule.ORIGINAL : RefundTicketRule.NONE;
            return new Plan(result.state(), remaining(order, rule));
        }
        var legs = new java.util.ArrayList<Leg>();
        var abort = order.refundOnAbort();
        legs.addAll(remaining(order, abort.rule()));
        if (action == Action.ERRAND_RIDER_DEFAULT) {
            Money penalty = service.riderPenaltyOf(order);
            order.checkRiderDefault(penalty, actor, order.orderState(), order.version());
            legs.add(new Leg(Kind.RIDER_DEBIT, penalty, RefundTicketRule.NONE, order.riderDebitEventId()));
        } else {
            order.checkCancellation(ErrandCloseKind.ADMIN_CANCEL, actor, order.orderState(), order.version());
            if (order.compensatesRiderOnCancel()) {
                legs.add(new Leg(Kind.RIDER_COMPENSATION, service.riderCompensationOf(order),
                        RefundTicketRule.NONE, order.riderCompensationEventId()));
            }
        }
        return new Plan(ErrandOrderState.CANCELLED, legs);
    }

    private static List<Leg> remaining(ErrandOrder order, RefundTicketRule rule) {
        return rule == RefundTicketRule.NONE || !order.refundable().isPositive() ? List.of()
                : List.of(refund(order, order.refundable(), rule));
    }

    private static Leg refund(ErrandOrder order, Money amount, RefundTicketRule rule) {
        PublicId original = order.pendingRefundTicket();
        return new Leg(Kind.WALLET_REFUND, amount, rule,
                rule == RefundTicketRule.ORIGINAL ? order.refundEventId(original) : null);
    }
}
