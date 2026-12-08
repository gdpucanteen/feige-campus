package com.feige.v2.platform.operation;

import java.util.List;

/** Cursor page of agreement summaries; document bodies are never included. */
public record AgreementDocumentPage(List<AgreementDocument.Summary> items, String nextCursor, boolean hasMore) {
    public AgreementDocumentPage {
        items = List.copyOf(items);
    }
}
