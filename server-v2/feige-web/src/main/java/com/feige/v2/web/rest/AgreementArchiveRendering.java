package com.feige.v2.web.rest;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.media.MediaApplicationService;
import com.feige.v2.platform.operation.AgreementImageReferences;
import com.feige.v2.platform.operation.AgreementStore;
import org.springframework.stereotype.Component;

/** Resolves archived image links after the calling endpoint authorizes the revision. */
@Component
public final class AgreementArchiveRendering {
    private final MediaApplicationService media;
    private final AgreementStore agreements;

    public AgreementArchiveRendering(MediaApplicationService media, AgreementStore agreements) {
        this.media = media;
        this.agreements = agreements;
    }

    public String render(String revisionId, String html) {
        var revision = PublicId.parse(revisionId);
        return AgreementImageReferences.render(html, id -> media.signArchivedAgreementImage(revision, id, agreements));
    }
}
