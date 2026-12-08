package com.feige.v2.platform.operation;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** Operator-selected public agreement revisions that apply to a business action. */
public record AgreementActionPolicy(String actionKey, long editRevision, List<Clause> clauses,
                                    String updatedBy, Instant updatedAt) {

    public static final String SECONDHAND_ORDER_CREATE = "SECONDHAND_ORDER_CREATE";
    public static final String SECONDHAND_LISTING_PUBLISH = "SECONDHAND_LISTING_PUBLISH";

    public AgreementActionPolicy {
        Objects.requireNonNull(actionKey, "actionKey");
        clauses = List.copyOf(Objects.requireNonNull(clauses, "clauses"));
        if (editRevision < 0) throw new IllegalArgumentException("editRevision must be non-negative");
    }

    public record Clause(String docKey, boolean explicitConsentRequired) {
        public Clause {
            Objects.requireNonNull(docKey, "docKey");
        }
    }
}
