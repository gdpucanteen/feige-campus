package com.feige.v2.infrastructure.db.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import com.feige.v2.contracts.platform.PublishedAgreementSnapshot;
import org.jooq.Field;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@code agreement_document} 只读适配器（identity 侧 {@code PublishedAgreementQueryPort}）SQL 形状：
 * 只回 PUBLISHED 行；跨上下文先例 {@code JooqAuthorQueryAdapter}（identity 的端口、读 platform 的表）。
 */
@DisplayName("协议已发布版本查询适配器 SQL 形状（V-20）")
class JooqPublishedAgreementAdapterTest {

    private final RecordingDatabase db = new RecordingDatabase(org.jooq.SQLDialect.MYSQL);
    private final JooqPublishedAgreementAdapter adapter = new JooqPublishedAgreementAdapter(db.dsl());

    @Test
    @DisplayName("findPublished：docKey 等值 + status='PUBLISHED' 谓词，只取 doc_key/version 两列")
    void findPublishedFiltersByStatus() {
        adapter.findPublished("USER_AGREEMENT");

        String sql = db.last().normalised();
        assertThat(sql).startsWith("select").contains("from `agreement_document`");
        assertThat(db.wherePart()).contains("`doc_key` = ?").contains("`status` = ?");
        assertThat(db.lastBindings()).contains("USER_AGREEMENT", "PUBLISHED");
    }

    @Test
    @DisplayName("findPublishedAll：IN (键集) + status 谓词 + docKey 排序；空键集不打 SQL")
    void findPublishedAllBatchesAndSorts() {
        adapter.findPublishedAll(List.of("PRIVACY_POLICY", "USER_AGREEMENT"));

        assertThat(db.wherePart()).contains("`doc_key` in (").contains("`status` = ?");
        assertThat(db.last().normalised()).contains("order by `doc_key` asc");

        int statements = db.statementCount();
        assertThat(adapter.findPublishedAll(List.of())).as("空键集不查库").isEmpty();
        assertThat(db.statementCount()).as("空键集不打 SQL").isEqualTo(statements);
    }

    @Test
    @DisplayName("行映射：DRAFT/OFFLINE 行不出现在结果里（SQL 谓词已滤），映射出 snapshot")
    void mapsRowsToSnapshots() {
        db.enqueueRows(new Field<?>[]{
                        DSL.field(DSL.name("doc_key"), String.class),
                        DSL.field(DSL.name("version"), String.class)},
                new Object[]{"USER_AGREEMENT", "v2.1"});

        List<PublishedAgreementSnapshot> rows = adapter.findPublishedAll(List.of("USER_AGREEMENT"));

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).docKey()).isEqualTo("USER_AGREEMENT");
        assertThat(rows.get(0).version()).isEqualTo("v2.1");
    }
}
