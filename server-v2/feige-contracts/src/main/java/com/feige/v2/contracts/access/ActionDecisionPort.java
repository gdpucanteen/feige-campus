package com.feige.v2.contracts.access;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.id.PublicId;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;

public interface ActionDecisionPort {
    ActionDecision decide(ActionRequest request);

    record Target(PublicId objectId, PublicId peerId, BusinessAction action) {}

    interface Reader {
        void require(PublicId objectId, PublicId peerId, BusinessAction... actions);
    }

    /** 仅在一个同步读请求内使用，读者由服务端解析。 */
    default Reader forReadPage(ActiveTenant actor) {
        return (objectId, peerId, actions) -> require(actor, objectId, peerId, actions);
    }

    /** 同一读者的一页对象可共享学校与认证快照，仍逐一判断对象和对方。 */
    default Map<PublicId, SchoolActionDenied> deniedTargets(ActiveTenant actor, List<Target> targets) {
        var denied = new LinkedHashMap<PublicId, SchoolActionDenied>();
        for (var target : targets) {
            try {
                require(actor, target.objectId(), target.peerId(), target.action());
            } catch (SchoolActionDenied failure) {
                denied.put(target.objectId(), failure);
            }
        }
        return Map.copyOf(denied);
    }

    default void require(ActiveTenant actor, PublicId objectId, PublicId peerId, BusinessAction... actions) {
        require(actor, objectId, peerId, List.of(actions));
    }

    default void require(ActiveTenant actor, PublicId objectId, PublicId peerId, Collection<BusinessAction> actions) {
        for (var action : actions) {
            var decision = decide(new ActionRequest(actor, action, objectId, peerId));
            if (decision.outcome() != ActionDecision.Outcome.CONTINUE) {
                throw new SchoolActionDenied(decision, VerificationStatus.UNVERIFIED, SchoolActionDenied.Recovery.SCHOOL_HELP);
            }
        }
    }

    /** 校级个人处分只在本校非保护动作上叠加，具体案件与证据留在管理端。 */
    interface Restriction {
        boolean denied(ActionRequest request);

        default ActionDecision.Outcome denialOutcome(ActionRequest request) {
            return ActionDecision.Outcome.DENIED;
        }

        /** 在同一请求中预取可信读者的限制快照，默认实现供无批量数据源的既有规则使用。 */
        default Restriction forRequestScope(ActiveTenant actor) {
            return this;
        }
    }
}
