package com.feige.v2.infrastructure.db.platform;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.platform.operation.AgreementDocument;
import com.feige.v2.platform.operation.AgreementStore;

import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.impl.DSL;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * {@code agreement_document}（V109，GLOBAL）的 jOOQ 存储。
 *
 * <p>状态机迁移用 {@code WHERE status = :expectedFrom} 谓词：0 行受影响 = 行不存在
 * 或并发状态已变，由应用层回读最新态抛 CONFLICT（不把"被抢跑"谎报成业务错）。
 */
public final class JooqAgreementDocumentRepository implements AgreementStore {

    private static final Field<String> DOC_KEY = DSL.field(DSL.name("doc_key"), String.class);
    private static final Field<String> TITLE = DSL.field(DSL.name("title"), String.class);
    private static final Field<String> CONTENT = DSL.field(DSL.name("content"), String.class);
    private static final Field<String> VERSION = DSL.field(DSL.name("version"), String.class);
    private static final Field<String> STATUS = DSL.field(DSL.name("status"), String.class);
    private static final Field<String> UPDATED_BY = DSL.field(DSL.name("updated_by"), String.class);
    private static final Field<LocalDateTime> UPDATED_AT = DSL.field(DSL.name("updated_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> CREATED_AT = DSL.field(DSL.name("created_at"), LocalDateTime.class);

    private final DSLContext dsl;

    public JooqAgreementDocumentRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public List<AgreementDocument.Summary> listSummaries() {
        return dsl.select(DOC_KEY, TITLE, VERSION, STATUS, UPDATED_BY, UPDATED_AT)
                .from(DSL.table(DSL.name("agreement_document")))
                .orderBy(DOC_KEY.asc())
                .fetch()
                .map(row -> new AgreementDocument.Summary(
                        row.get(DOC_KEY),
                        row.get(TITLE),
                        row.get(VERSION),
                        AgreementDocument.Status.valueOf(row.get(STATUS)),
                        row.get(UPDATED_BY),
                        toInstant(row.get(UPDATED_AT))));
    }

    @Override
    public Optional<AgreementDocument> findByKey(String docKey) {
        var row = dsl.select(DOC_KEY, TITLE, CONTENT, VERSION, STATUS, UPDATED_BY, UPDATED_AT, CREATED_AT)
                .from(DSL.table(DSL.name("agreement_document")))
                .where(DOC_KEY.eq(docKey))
                .limit(1)
                .fetchOne();
        if (row == null) {
            return Optional.empty();
        }
        String content = row.get(CONTENT);
        if (content == null) {
            throw ErrorCode.INTERNAL_ERROR.of("agreement_document.content 为 NULL，违反 NOT NULL 约束");
        }
        return Optional.of(new AgreementDocument(
                row.get(DOC_KEY),
                row.get(TITLE),
                content,
                row.get(VERSION),
                AgreementDocument.Status.valueOf(row.get(STATUS)),
                row.get(UPDATED_BY),
                toInstant(row.get(UPDATED_AT)),
                toInstant(row.get(CREATED_AT))));
    }

    @Override
    public int updateContent(String docKey, String title, String content, String version,
                             String updatedBy, Instant at) {
        return dsl.update(DSL.table(DSL.name("agreement_document")))
                .set(TITLE, title)
                .set(CONTENT, content)
                .set(VERSION, version)
                .set(UPDATED_BY, updatedBy)
                .set(UPDATED_AT, LocalDateTime.ofInstant(at, ZoneOffset.UTC))
                .where(DOC_KEY.eq(docKey))
                .execute();
    }

    @Override
    public int transitionStatus(String docKey, AgreementDocument.Status expectedFrom,
                                AgreementDocument.Status target, String updatedBy, Instant at) {
        return dsl.update(DSL.table(DSL.name("agreement_document")))
                .set(STATUS, target.name())
                .set(UPDATED_BY, updatedBy)
                .set(UPDATED_AT, LocalDateTime.ofInstant(at, ZoneOffset.UTC))
                .where(DOC_KEY.eq(docKey))
                .and(STATUS.eq(expectedFrom.name()))
                .execute();
    }

    private static Instant toInstant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }
}
