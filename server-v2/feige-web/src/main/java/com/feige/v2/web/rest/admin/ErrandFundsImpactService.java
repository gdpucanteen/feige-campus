package com.feige.v2.web.rest.admin;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.ErrandFundsPreview.*;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.port.ErrandImpactReadPort;
import com.feige.v2.commerce.port.ErrandImpactReadPort.Command;
import com.feige.v2.commerce.port.ErrandImpactReadPort.Source;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.platform.operation.AdminAuditService.SensitiveAction;
import com.feige.v2.platform.operation.ApprovalApplicationService;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

import com.feige.v2.web.rest.admin.V2AdminErrandPreviewController.Preview;
import com.feige.v2.web.rest.admin.V2AdminErrandPreviewController.Impact;
import org.springframework.stereotype.Component;
@Component
final class ErrandFundsImpactService {
    private final ErrandApplicationService errands;
    private final ApprovalApplicationService approvals;
    ErrandFundsImpactService(ErrandApplicationService errands, ApprovalApplicationService approvals) {
        this.errands = errands;
        this.approvals = approvals;
    }
    Preview read(com.feige.v2.contracts.tenant.ActiveTenant actor, ErrandOrder order, Action action, Money amount, ErrandImpactReadPort facts) {
        return read(actor,order,action,amount,facts,false);
    }
    Preview readForExecution(com.feige.v2.contracts.tenant.ActiveTenant actor, ErrandOrder order, Action action, Money amount, ErrandImpactReadPort facts) {
        return read(actor,order,action,amount,facts,true);
    }
    private Preview read(com.feige.v2.contracts.tenant.ActiveTenant actor,ErrandOrder order,Action action,Money amount,ErrandImpactReadPort facts,boolean locking) {
        var orderId = order.orderId();
        Long amountMinor = amount == null ? null : amount.minor();
        SensitiveAction operation = action.disputeKind() != null ? SensitiveAction.ERRAND_DISPUTE_RESOLVE
                : SensitiveAction.valueOf(action.name());
        var digest = new Revision();
        digest.add("errand-impact-v1", actor.tenantId(), orderId.value(), action, amount, order.orderState());
        var impacts = new ArrayList<Impact>();
        String reason = null;
        String target = null;
        String noEffect = null;
        boolean gated = operation != SensitiveAction.ORDER_CLOSE;
        int reviewers = 0;
        try {
            gated = ErrandFundsGuard.permissionFor(operation,order) != null;
            reviewers = gated ? approvals.requiredReviewers(amountMinor) : 0;
            if (action.disputeKind() != null) {
                var dispute = facts.dispute(order.tenantId(),orderId,action.disputeKind());
                digest.add(dispute == null ? null : dispute.id(),dispute == null ? null : dispute.version(),
                        dispute == null ? null : dispute.status());
                if (dispute == null || !"OPEN".equals(dispute.status())) throw ErrorCode.CONFLICT.of("争议未打开");
            }
            var plan = locking ? errands.previewFundsForExecution(order,action,amount,actor)
                    : errands.previewFunds(order,action,amount,actor);
            target = plan.target().name();
            if (plan.legs().isEmpty()) {
                if (action.disputeKind() != null && action.name().endsWith("_REJECT")) {
                    noEffect = "DISPUTE_REJECTED_NO_NEW_REFUND";
                } else if (order.coveredBySource() || order.sellerAdvance()) {
                    noEffect = "EXTERNAL_FUNDING_NO_ORDER_REFUND_OR_COMPENSATION";
                } else {
                    noEffect = "NO_PENDING_REFUND_OR_RIDER_COMPENSATION";
                }
                digest.add(noEffect);
            }
            Source source = plan.legs().stream().anyMatch(l -> l.amount().isPositive())
                    ? facts.source(order.tenantId(),orderId,order.coveredBySource(),order.sellerAdvance()) : null;
            for (Leg leg : plan.legs()) {
                Impact impact = impact(order,leg,source,digest,facts);
                impacts.add(impact);
                if (impact.reason() != null) reason = impact.reason();
            }
        } catch (V2Exception blocked) {
            reason = blocked.errorCode().name();
        }
        digest.add(target,reason,gated,reviewers);
        return V2AdminErrandPreviewController.previewOf(orderId.value(),action.name(),order.version(),digest.finish(),reason == null,reason,target,gated,gated,
                reviewers,noEffect,List.copyOf(impacts));
    }

    private Impact impact(ErrandOrder order, Leg leg, Source source, Revision revision, ErrandImpactReadPort facts) {
        Kind kind = leg.kind();
        boolean refund = kind == Kind.WALLET_REFUND;
        boolean debit = kind == Kind.RIDER_DEBIT;
        String path = order.coveredBySource() ? "SOURCE_TICKET" : order.sellerAdvance() ? "SELLER_ADVANCE" : "DIRECT";
        String payer = id(order.funds().holdingAccountId());
        String payee = id(order.funds().payerAccountId());
        String riderAccount = null;
        if (!refund && leg.amount().isPositive()) {
            riderAccount = facts.riderAccount(order.tenantId(),order.riderId(),leg.amount().currency());
            payee = debit ? payer : riderAccount;
            payer = debit ? riderAccount : null;
        }
        String from = debit ? "RIDER_SETTLEMENT_ACCOUNT" : "ESCROW";
        String to = refund ? "ORIGINAL_PAYER" : debit ? "ESCROW" : "RIDER_SETTLEMENT_ACCOUNT";
        String status = !leg.amount().isPositive() ? "NO_NEW_EFFECT" : "FIRST_SUBMISSION";
        String reason = null;
        if (leg.amount().isPositive() && !verified(order,source)) reason = "FUNDING_UNCONFIRMED";
        if (refund && (payer == null || payee == null)) reason = "REFUND_ACCOUNT_UNCONFIRMED";
        Command command = leg.eventId() == null ? null : facts.command(order.tenantId(),order.orderId(),leg.eventId());
        var observed = leg.eventId() == null ? null
                : facts.observed(order.tenantId(),order.orderId(),leg.eventId(),leg.amount().currency());
        if (command != null) {
            String commandKind = refund ? "ESCROW_REFUND" : debit ? "RIDER_DEBIT" : "RIDER_EARNING";
            if (!commandKind.equals(command.kind()) || !leg.amount().equals(command.amount())
                    || !Objects.equals(payer,command.payer()) || !Objects.equals(payee,command.payee())) {
                reason = "ORIGINAL_COMMAND_MISMATCH";
            }
            status = switch(command.state()) {
                case "APPLIED", "PENDING" -> "REGISTERED_NO_NEW";
                case "REJECTED" -> "RETRY_ORIGINAL_KEY";
                default -> "UNCONFIRMED";
            };
        } else if (leg.ticketRule() == ErrandOrder.RefundTicketRule.ORIGINAL) {
            status = "RETRY_ORIGINAL_KEY";
            // 缺原命令就无法证明之前批准的精确金额。
            reason = "ORIGINAL_COMMAND_UNCONFIRMED";
        }
        if (reason != null) status = "UNCONFIRMED";
        revision.add(kind,leg.amount(),leg.ticketRule(),leg.eventId(),path,payer,payee,
                refund ? null : id(order.riderId()),source == null ? null : source.id(),
                source == null ? null : source.feeShare(),source == null ? null : source.paymentId(),
                source == null ? null : source.payment(),source == null ? null : source.payerId(),
                command == null ? null : command.state(),command == null ? null : command.amount(),
                command == null ? null : command.kind(),command == null ? null : command.payer(),
                command == null ? null : command.payee(),status);
        return new Impact(kind,reason == null ? V2AdminErrandFinanceController.Amount.of(leg.amount()) : null,path,from,to,
                leg.ticketRule() == ErrandOrder.RefundTicketRule.ORIGINAL ? "ORIGINAL_TICKET" : "ORDER",
                leg.ticketRule().name(), leg.eventId(), refund ? source == null ? null : source.payerId() : id(order.riderId()),
                status,command == null ? null : command.state(),refund || !leg.amount().isPositive() ? "NOT_APPLICABLE"
                : riderAccount == null ? "OPEN_ON_EXECUTION" : "EXISTING",
                observed == null ? null : observed.settlement(),observed == null ? null : V2AdminErrandFinanceController.Amount.of(observed.posted()),
                observed != null && observed.domainReceipt(),reason);
    }

    private static boolean verified(ErrandOrder order, Source source) {
        if (source == null) return false;
        if (order.sellerAdvance()) return order.fee().equals(source.feeShare());
        if (source.paymentId() == null || source.payment() == null
                || !order.fee().currency().equals(source.payment().currency())) return false;
        return order.coveredBySource() ? order.fee().equals(source.feeShare())
                && !order.fee().isGreaterThan(source.payment()) : order.paidAmount().equals(source.payment());
    }

    private static String id(PublicId id) { return id == null ? null : id.value(); }

    private static final class Revision {
        private final MessageDigest hash;
        private Revision() {
            try { hash = MessageDigest.getInstance("SHA-256"); }
            catch (NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
        }
        private void add(Object... fields) {
            for (Object field : fields) {
                byte[] bytes = field == null ? null : field.toString().getBytes(StandardCharsets.UTF_8);
                hash.update(ByteBuffer.allocate(4).putInt(bytes == null ? -1 : bytes.length).array());
                if (bytes != null) hash.update(bytes);
            }
        }
        private String finish() { return HexFormat.of().formatHex(hash.digest()); }
    }
}
