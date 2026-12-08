package com.feige.v2.platform.operation;

import java.util.List;

public record AgreementRevisionPage(List<AgreementPublishedRevision> items, String nextCursor,
                                    boolean hasMore) {
    public AgreementRevisionPage {
        items = List.copyOf(items);
    }
}
