package com.feige.v2.identity.application;

import com.feige.v2.contracts.access.ActionDecisionPort;
import com.feige.v2.contracts.access.ActionRequest;
import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.port.SchoolUserSanctionRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import java.util.Objects;
import java.util.Set;

/** 校级个人处分决策。每个读请求用一个不可变有效动作快照，批量行不会逐对象查处分表。 */
public final class SchoolUserSanctionService implements ActionDecisionPort.Restriction {

    private final SchoolUserSanctionRepository repository;
    private final TimeProvider time;

    public SchoolUserSanctionService(SchoolUserSanctionRepository repository, TimeProvider time) {
        this.repository = Objects.requireNonNull(repository);
        this.time = Objects.requireNonNull(time);
    }

    @Override
    public boolean denied(ActionRequest request) {
        return forRequestScope(request.actor()).denied(request);
    }

    @Override
    public com.feige.v2.contracts.access.ActionDecision.Outcome denialOutcome(ActionRequest request) {
        return com.feige.v2.contracts.access.ActionDecision.Outcome.USER_SANCTION_DENIED;
    }

    @Override
    public ActionDecisionPort.Restriction forRequestScope(ActiveTenant actor) {
        PublicId subject = actor.actorId();
        if (subject == null) {
            return request -> false;
        }
        var now = time.now();
        Set<BusinessAction> effective = Set.copyOf(repository.effectiveActions(actor.tenantId(), subject, now));
        return new ActionDecisionPort.Restriction() {
            @Override
            public boolean denied(ActionRequest request) {
                return request.actor().tenantId() == actor.tenantId()
                        && subject.equals(request.actor().actorId())
                        && effective.contains(request.action());
            }

            @Override
            public com.feige.v2.contracts.access.ActionDecision.Outcome denialOutcome(ActionRequest request) {
                return SchoolUserSanctionService.this.denialOutcome(request);
            }
        };
    }
}
