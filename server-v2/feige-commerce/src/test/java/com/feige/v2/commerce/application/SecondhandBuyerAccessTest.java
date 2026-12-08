package com.feige.v2.commerce.application;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.feige.v2.contracts.access.ActionDecision;
import com.feige.v2.contracts.access.ActionDecisionPort;
import com.feige.v2.contracts.access.ActionRequest;
import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.Test;

class SecondhandBuyerAccessTest {
    private static final ActiveTenant BUYER = ActiveTenant.of(1001L,
            PublicId.parse("01991306-7c39-7000-8000-000000000001"));

    @Test
    void schoolActionControlsBuyerAdmissionWhenTheProductionConsumerIsWired() {
        ActionDecisionPort actions = mock(ActionDecisionPort.class);
        when(actions.decide(org.mockito.ArgumentMatchers.any(ActionRequest.class)))
                .thenReturn(new ActionDecision("secondhand.order.place", ActionDecision.Outcome.CONTINUE,
                        BusinessAction.Baseline.CONDITIONAL, 7));

        assertDoesNotThrow(() -> SecondhandBuyerAccess.requireAllowed(BUYER, actions,
                BusinessAction.SECONDHAND_ORDER_PLACE, () -> {
                    throw new AssertionError("配置化动作判定后不得再运行旧认证硬闸");
                }));
    }

    @Test
    void legacyCertificationGuardRemainsWhenNoActionConsumerIsConfigured() {
        assertThrows(IllegalStateException.class, () -> SecondhandBuyerAccess.requireAllowed(BUYER, null,
                BusinessAction.SECONDHAND_ORDER_PLACE, () -> {
                    throw new IllegalStateException("买家未认证");
                }));
    }
}
