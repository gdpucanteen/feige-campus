package com.feige.v2.platform.operation;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface AgreementActionPolicyStore {
    Optional<AgreementActionPolicy> find(String actionKey);

    boolean replace(String actionKey, long expectedRevision, List<AgreementActionPolicy.Clause> clauses,
                    String updatedBy, Instant updatedAt);
}
