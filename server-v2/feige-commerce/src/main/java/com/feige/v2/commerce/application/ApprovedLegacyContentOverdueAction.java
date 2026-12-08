package com.feige.v2.commerce.application;

import com.feige.v2.commerce.domain.policy.SecondhandLegacyNoticePolicy.OverdueAction;
import com.feige.v2.commerce.port.LegacyContentOverdueActionPort;
import com.feige.v2.commerce.port.SecondhandLegacyNoticePolicyRepository;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/** Authorizes each candidate against the locked policy at execution time. */
public final class ApprovedLegacyContentOverdueAction implements LegacyContentOverdueActionPort {
    private final SecondhandLegacyNoticePolicyRepository policies;
    private final LegacyContentOverdueActionPort actions;
    private final UnitOfWork transactions;
    private final TimeProvider time;

    public ApprovedLegacyContentOverdueAction(SecondhandLegacyNoticePolicyRepository policies,
            LegacyContentOverdueActionPort actions, UnitOfWork transactions, TimeProvider time) {
        this.policies = policies;
        this.actions = actions;
        this.transactions = transactions;
        this.time = time;
    }

    @Override
    public boolean apply(Request request) {
        return transactions.inTransaction(() -> policies.lockForOverdueAction(request.tenantId())
                .filter(snapshot -> snapshot.revision() == request.policyRevision() && snapshot.policy().enabled())
                .filter(snapshot -> snapshot.policy().overdueAction() == OverdueAction.SOFT_DELETE)
                .filter(snapshot -> snapshot.policy().responseDeadline(request.firstNoticeAt())
                        .filter(request.responseDeadline()::equals).isPresent())
                .map(snapshot -> {
                    var now = time.now();
                    if (now.isBefore(request.responseDeadline()) || !policies.hasActiveSoftDeleteApproval(
                            request.tenantId(), snapshot.revision(), now)) return false;
                    return actions.apply(new Request(request.contentFamily(), request.tenantId(), request.contentId(),
                            request.firstNoticeAt(), request.responseDeadline(), now, request.operatorId(),
                            request.policyRevision()));
                }).orElse(false));
    }
}
