package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.feige.v2.commerce.port.SecondhandOrderTermsPort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class SecondhandOrderAgreementGuardTest {

    private static final Instant PUBLISHED_AT = Instant.parse("2026-12-01T00:00:00Z");
    private static final SecondhandOrderTermsPort.Term TRADE_RULE = new SecondhandOrderTermsPort.Term(
            "018d359e-7825-7000-8000-000000000001", "TRADING_RULES", "v1.0", "二手交易规则",
            "a".repeat(64), PUBLISHED_AT, true);
    private static final SecondhandOrderTermsPort.Term DISPUTE_RULE = new SecondhandOrderTermsPort.Term(
            "018d359e-7825-7000-8000-000000000002", "DISPUTE_RULES", "v1.0", "纠纷处理规则",
            "b".repeat(64), PUBLISHED_AT, false);

    @Test
    void explicitConsentMustMatchTheCurrentlyPublishedRequiredRevision() {
        assertThat(SecondhandOrderAgreementGuard.validate(List.of(TRADE_RULE, DISPUTE_RULE),
                List.of(TRADE_RULE.revisionId(), DISPUTE_RULE.revisionId())))
                .containsExactlyInAnyOrder(TRADE_RULE.revisionId(), DISPUTE_RULE.revisionId());
    }

    @Test
    void missingExplicitConsentIsRejectedBeforeCreatingTheOrder() {
        assertThatThrownBy(() -> SecondhandOrderAgreementGuard.validate(List.of(TRADE_RULE), List.of()))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    void staleOrUnrelatedRevisionCannotStandInForCurrentTerms() {
        assertThatThrownBy(() -> SecondhandOrderAgreementGuard.validate(List.of(TRADE_RULE),
                List.of("018d359e-7825-7000-8000-000000000003")))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }
}
