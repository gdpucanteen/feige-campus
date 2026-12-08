package com.feige.v2.contracts.access;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SchoolActionDeniedTest {
    @Test
    void personalSanctionDenialExposesOnlyThePublicReceiptRecoveryRoute() {
        var action = BusinessAction.FORUM_POST_NORMAL;
        var denied = new SchoolActionDenied(new ActionDecision(action.key,
                ActionDecision.Outcome.USER_SANCTION_DENIED, action.verified, 9), VerificationStatus.VERIFIED,
                SchoolActionDenied.Recovery.SCHOOL_HELP);

        assertThat(denied.details())
                .containsEntry("reasonCode", "USER_SANCTION")
                .containsEntry("recovery", "SCHOOL_SANCTIONS")
                .containsEntry("recoveryPath", "/v2/pages/sanctions/index")
                .doesNotContainKeys("internalEvidence", "caseReference", "operatorId");
    }

    @Test
    void otherSchoolPolicyDenialsRetainTheirHelpRecovery() {
        var action = BusinessAction.FORUM_POST_NORMAL;
        var denied = new SchoolActionDenied(new ActionDecision(action.key,
                ActionDecision.Outcome.DENIED, action.verified, 9), VerificationStatus.VERIFIED,
                SchoolActionDenied.Recovery.SCHOOL_HELP);

        assertThat(denied.details())
                .containsEntry("reasonCode", "SCHOOL_POLICY")
                .containsEntry("recovery", "SCHOOL_HELP")
                .containsEntry("recoveryPath", "/api/v2/contact-support");
    }
}
