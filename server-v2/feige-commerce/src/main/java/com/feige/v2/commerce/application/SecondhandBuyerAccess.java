package com.feige.v2.commerce.application;

import com.feige.v2.contracts.access.ActionDecisionPort;
import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.contracts.tenant.ActiveTenant;
import java.util.Objects;

/** 将已配置的学校动作作为二手买家准入真源，未接入环境保留原认证闸。 */
final class SecondhandBuyerAccess {
    private SecondhandBuyerAccess() {
    }

    static void requireAllowed(ActiveTenant actor, ActionDecisionPort actions, BusinessAction action,
                               Runnable legacyCertification) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(legacyCertification, "legacyCertification");
        if (actions == null) {
            legacyCertification.run();
            return;
        }
        actions.require(actor, null, null, action);
    }
}
