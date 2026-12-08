package com.feige.v2.platform.operation;

import java.time.Instant;

/** 已发布规则的只追加原文；与当前可编辑文档行独立。 */
public record AgreementPublishedRevision(String revisionId, String docKey, String version,
                                         String title, String content, String publishedBy,
                                         Instant publishedAt, AgreementDirectory directory) {
    public AgreementPublishedRevision(String revisionId, String docKey, String version, String title,
                                      String content, String publishedBy, Instant publishedAt) {
        this(revisionId, docKey, version, title, content, publishedBy, publishedAt, AgreementDirectory.DEFAULT);
    }
}
