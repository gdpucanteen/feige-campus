package com.feige.v2.web.rest.admin;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.ErrandFundsPreview.*;
import com.feige.v2.commerce.port.ErrandImpactReadPort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.platform.operation.AdminAuditService.SensitiveAction;
import com.feige.v2.platform.operation.ApprovalApplicationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.Set;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v2/admin/errand/orders/{id}/action-preview")
public class V2AdminErrandPreviewController {
    private final ErrandFundsGuard guard;
    private final ErrandApplicationService errands;
    private final ErrandImpactReadPort facts;
    private final ApprovalApplicationService approvals;
    private final UnitOfWork transactions;
    private final ErrandFundsImpactService impacts;

    public V2AdminErrandPreviewController(ErrandFundsGuard guard, ErrandApplicationService errands,
                                          ErrandImpactReadPort facts, ApprovalApplicationService approvals, UnitOfWork transactions, ErrandFundsImpactService impacts) {
        this.guard = guard;
        this.errands = errands;
        this.facts = facts;
        this.approvals = approvals;
        this.transactions = transactions;
        this.impacts = impacts;
    }

    public record Impact(Kind kind, V2AdminErrandFinanceController.Amount amount, String fundingPath, String from, String to, String scope,
                         String ticketRule, String eventId, String subjectId, String disposition, String originalCommandState, String accountStatus, String settlement,
                         V2AdminErrandFinanceController.Amount posted, boolean domainReceipt, String reason) {}
    public record Preview(String orderId, String action, long orderVersion, String impactRevision, boolean feasible,
                          String reason, String expectedState, boolean mfaRequired, boolean approvalRequired,
                          int requiredReviewers, String noEffectReason, List<Impact> impacts) {}

    static Preview previewOf(String orderId,String action,long orderVersion,String impactRevision,
                             boolean feasible,String reason,String target,boolean approval,boolean mfa,
                             int reviewers,String noEffect,List<Impact> impacts) {
        return new Preview(orderId,AdminStateVocabulary.requireEmitted("AdminErrandActionPreview.action",action),
                orderVersion,impactRevision,feasible,reason,target,approval,mfa,reviewers,noEffect,impacts);
    }

    @GetMapping
    public Preview preview(@PathVariable String id, @RequestParam Action action,
                           @RequestParam(required=false) Long amountMinor, @RequestParam(required=false) String currency,
                           HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        var actor = V2AdminRequests.administrator(request);
        if (request.getParameterMap().entrySet().stream().anyMatch(p -> p.getValue().length != 1
                || !Set.of("action","amountMinor","currency").contains(p.getKey()))) {
            throw ErrorCode.VALIDATION_FAILED.of("预览参数重复或不适用于此动作");
        }
        Money amount = null;
        PublicId orderId;
        try {
            orderId = PublicId.parse(id);
            if (action == Action.FORCE_REFUND) {
                if (amountMinor == null || currency == null) throw new IllegalArgumentException();
                amount = Money.ofMinor(amountMinor,currency);
            } else if (amountMinor != null || currency != null) throw new IllegalArgumentException();
        } catch (IllegalArgumentException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("订单标识或退款金额参数无效");
        }
        Money requestedAmount = amount;
        return transactions.inTransaction(() -> read(actor, orderId, action, requestedAmount));
    }

    Preview read(com.feige.v2.contracts.tenant.ActiveTenant actor, PublicId orderId, Action action, Money amount) {
        SensitiveAction operation = action.disputeKind() != null ? SensitiveAction.ERRAND_DISPUTE_RESOLVE
                : SensitiveAction.valueOf(action.name());
        var order = guard.previewOrder(actor, orderId, operation, facts);
        return impacts.read(actor, order, action, amount, facts);
    }
}
