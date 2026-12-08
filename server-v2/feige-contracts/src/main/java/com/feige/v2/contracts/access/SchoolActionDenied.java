package com.feige.v2.contracts.access;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import java.util.Map;

/** 只用于向当事人解释自己的准入结果。对方拒收时返回不携身份信息的 CONTACT_UNAVAILABLE。 */
public final class SchoolActionDenied extends V2Exception {
    public enum Recovery { VERIFY, VERIFICATION_PROGRESS, SCHOOL_HELP, SCHOOL_SANCTIONS }
    private final Map<String, Object> details;

    public SchoolActionDenied(ActionDecision decision, VerificationStatus status, Recovery recovery) {
        super(ErrorCode.SCHOOL_ACTION_DENIED, ErrorCode.SCHOOL_ACTION_DENIED.message());
        boolean sanction = decision.outcome() == ActionDecision.Outcome.USER_SANCTION_DENIED;
        this.details = Map.of("action", decision.action(), "reasonCode", sanction ? "USER_SANCTION" : "SCHOOL_POLICY",
                "policyVersion", decision.policyVersion(), "verificationStatus", status.name(),
                "recovery", sanction ? Recovery.SCHOOL_SANCTIONS.name() : recovery.name(),
                "recoveryPath", sanction ? "/v2/pages/sanctions/index" : recovery == Recovery.VERIFY
                        ? "/v2/pages/verification/index" : recovery == Recovery.VERIFICATION_PROGRESS
                                ? "/v2/pages/verification/index" : "/api/v2/contact-support");
    }

    public Map<String, Object> details() {
        return details;
    }
}
