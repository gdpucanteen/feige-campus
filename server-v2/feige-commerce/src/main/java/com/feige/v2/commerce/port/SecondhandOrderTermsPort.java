package com.feige.v2.commerce.port;

import com.feige.v2.kernel.id.PublicId;
import java.time.Instant;
import java.util.List;

/** Current public rules and immutable order-boundary evidence for secondhand transactions. */
public interface SecondhandOrderTermsPort {

    List<Term> currentOrderTerms();

    List<Term> lockCurrentOrderTerms();

    String currentTermsContent(Term term);

    void bindToOrder(long tenantId, PublicId orderId, PublicId buyerId, List<Term> terms,
                     List<String> consentedRevisionIds, Instant boundAt);

    List<Evidence> findForOrder(long tenantId, PublicId orderId);

    record Evidence(Term term, String content, Instant boundAt, Instant buyerConsentedAt) { }

    record Term(String revisionId, String docKey, String version, String title,
                String contentSha256, Instant publishedAt, boolean explicitConsentRequired) {
    }
}
