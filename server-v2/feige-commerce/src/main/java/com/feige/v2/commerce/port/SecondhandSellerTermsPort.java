package com.feige.v2.commerce.port;

import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.port.SecondhandOrderTermsPort.Term;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.id.PublicId;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public interface SecondhandSellerTermsPort {
    Policy current(boolean lock);

    String content(Term term);

    void record(ActiveTenant seller, SecondhandListing listing, Action action, Policy policy,
                Set<String> consentedIds, Instant at);

    Optional<Publication> find(long school, PublicId listing, PublicId seller, long listingVersion);

    enum Action { PUBLISH, RELIST, LEGACY_REPUBLISH }

    record Policy(long revision, List<Term> terms) {
        public Policy { terms = List.copyOf(terms); }
    }

    record Confirmation(long policyRevision, List<String> reviewedRevisionIds, List<String> consentedRevisionIds) {
        public Confirmation {
            reviewedRevisionIds = List.copyOf(reviewedRevisionIds);
            consentedRevisionIds = List.copyOf(consentedRevisionIds);
        }
    }

    record Evidence(Term term, String content, Instant consentedAt) { }

    record Publication(long listingVersion, long policyRevision, Instant publishedAt, List<Evidence> terms) {
        public Publication { terms = List.copyOf(terms); }
    }
}
