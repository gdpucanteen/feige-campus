package com.feige.v2.infrastructure.db.identity;

import static com.feige.v2.infrastructure.db.identity.IdentityValues.requireColumn;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.platform.PublishedAgreementSnapshot;
import com.feige.v2.identity.port.PublishedAgreementQueryPort;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code agreement_document}（V109，GLOBAL）只读适配器：实现 identity 侧的
 * {@link PublishedAgreementQueryPort}，供注册/再同意链路校验「提交版本 = 当前 PUBLISHED 版本」。
 *
 * <p>跨上下文先例 {@code JooqAuthorQueryAdapter}：适配器按<b>被服务的端口</b>归包
 * （identity 的端口 → {@code db.identity}），读的是 platform 的表——依赖方向仍是
 * infrastructure → 各上下文 port，identity 模块自身不出现 platform 类型（R3）。
 *
 * <p>只回 {@code status = 'PUBLISHED'} 行，与 C 端公开读同一可见性口径；不含正文
 * （校验只需要 doc_key + version，富文本不进本路径）。
 */
public final class JooqPublishedAgreementAdapter implements PublishedAgreementQueryPort {

    private static final Table<?> AGREEMENT = table(name("agreement_document"));
    private static final Field<String> A_DOC_KEY = field(name("doc_key"), String.class);
    private static final Field<String> A_VERSION = field(name("version"), String.class);
    private static final Field<String> A_STATUS = field(name("status"), String.class);

    /** 与 agreement_document 的 ck_agreement_document_status 对齐的发布态字面量。 */
    private static final String STATUS_PUBLISHED = "PUBLISHED";

    private final DSLContext dsl;

    public JooqPublishedAgreementAdapter(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<PublishedAgreementSnapshot> findPublished(String docKey) {
        Objects.requireNonNull(docKey, "docKey");
        return dsl.select(A_DOC_KEY, A_VERSION)
                .from(AGREEMENT)
                .where(A_DOC_KEY.eq(docKey))
                .and(A_STATUS.eq(STATUS_PUBLISHED))
                .limit(1)
                .fetch(this::mapRow)
                .stream()
                .findFirst();
    }

    @Override
    public List<PublishedAgreementSnapshot> findPublishedAll(List<String> docKeys) {
        Objects.requireNonNull(docKeys, "docKeys");
        if (docKeys.isEmpty()) {
            return List.of();
        }
        return dsl.select(A_DOC_KEY, A_VERSION)
                .from(AGREEMENT)
                .where(A_STATUS.eq(STATUS_PUBLISHED))
                .and(A_DOC_KEY.in(docKeys))
                .orderBy(A_DOC_KEY.asc())
                .fetch(this::mapRow);
    }

    private PublishedAgreementSnapshot mapRow(Record row) {
        return new PublishedAgreementSnapshot(
                requireColumn(row.get(A_DOC_KEY), "doc_key", "PublishedAgreementSnapshot", null),
                requireColumn(row.get(A_VERSION), "version", "PublishedAgreementSnapshot", null));
    }
}
