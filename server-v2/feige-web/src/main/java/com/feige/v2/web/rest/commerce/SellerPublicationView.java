package com.feige.v2.web.rest.commerce;

import com.feige.v2.commerce.port.SecondhandOrderTermsPort.Term;
import com.feige.v2.commerce.port.SecondhandSellerTermsPort.Publication;
import com.feige.v2.web.rest.AgreementArchiveRendering;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record SellerPublicationView(boolean recorded, Long listingVersion, Long policyRevision,
        Instant recordedAt, List<SellerTerm> terms) {
    public static SellerPublicationView of(Optional<Publication> publication, AgreementArchiveRendering rendering) {
        return publication.map(value -> new SellerPublicationView(true, value.listingVersion(), value.policyRevision(),
                value.publishedAt(), value.terms().stream().map(term -> SellerTerm.of(term.term(), term.content(),
                        term.consentedAt(), rendering)).toList()))
                .orElseGet(() -> new SellerPublicationView(false, null, null, null, List.of()));
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SellerTerm(String revisionId, String docKey, String title, String version, String content,
            String contentSha256, Instant publishedAt, boolean explicitConsentRequired, Instant sellerConsentedAt,
            String previewContent) {
        static SellerTerm of(Term term, String content, Instant sellerConsentedAt, AgreementArchiveRendering rendering) {
            String preview = rendering == null ? content : rendering.render(term.revisionId(), content);
            return new SellerTerm(term.revisionId(), term.docKey(), term.title(), term.version(), content,
                    term.contentSha256(), term.publishedAt(), term.explicitConsentRequired(), sellerConsentedAt,
                    content.equals(preview) ? null : preview);
        }
    }
}
