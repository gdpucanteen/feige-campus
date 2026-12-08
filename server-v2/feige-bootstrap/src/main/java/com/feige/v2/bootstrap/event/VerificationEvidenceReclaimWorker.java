package com.feige.v2.bootstrap.event;

import com.feige.v2.identity.application.RequestContext;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public final class VerificationEvidenceReclaimWorker {
    private final StudentVerificationApplicationService verifications;

    public VerificationEvidenceReclaimWorker(StudentVerificationApplicationService verifications) {
        this.verifications = verifications;
    }

    @Scheduled(fixedDelayString = "${feige.v2.identity.evidence-reclaim.interval-ms:60000}",
            initialDelayString = "${feige.v2.identity.evidence-reclaim.initial-delay-ms:60000}")
    public void reclaim() {
        try {
            verifications.expireDueVerifications(RequestContext.of(java.util.UUID.randomUUID().toString()), 100);
        } finally {
            verifications.reclaimEvidence(100);
        }
    }
}
