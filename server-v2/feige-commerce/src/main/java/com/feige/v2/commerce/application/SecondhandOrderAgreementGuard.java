package com.feige.v2.commerce.application;

import com.feige.v2.commerce.port.SecondhandOrderTermsPort;
import com.feige.v2.kernel.error.ErrorCode;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class SecondhandOrderAgreementGuard {

    private SecondhandOrderAgreementGuard() { }

    static Set<String> validate(List<SecondhandOrderTermsPort.Term> currentTerms,
                                List<String> consentedRevisionIds) {
        Set<String> currentIds = currentTerms.stream()
                .map(SecondhandOrderTermsPort.Term::revisionId)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        Set<String> accepted = new HashSet<>(consentedRevisionIds);
        if (accepted.size() != consentedRevisionIds.size() || !currentIds.containsAll(accepted)) {
            throw ErrorCode.CONFLICT.of("适用规则已更新，请刷新规则并重新确认后下单");
        }
        Set<String> required = currentTerms.stream()
                .filter(SecondhandOrderTermsPort.Term::explicitConsentRequired)
                .map(SecondhandOrderTermsPort.Term::revisionId)
                .collect(java.util.stream.Collectors.toSet());
        if (!accepted.containsAll(required)) {
            throw ErrorCode.CONFLICT.of("请先阅读并明确同意当前适用规则");
        }
        return Set.copyOf(accepted);
    }
}
