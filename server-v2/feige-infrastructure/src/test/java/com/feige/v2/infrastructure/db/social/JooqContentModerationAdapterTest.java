package com.feige.v2.infrastructure.db.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.infrastructure.db.JooqAuditTrail;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * {@link JooqContentModerationAdapter}：举报链路校验 → 内容状态 CAS（version 自增）→
 * security_event 审计；重复请求/非 PUBLISHED 态一律 false。
 */
class JooqContentModerationAdapterTest {

    private static final Field<Long> REPORT_TENANT = field(name("tenant_id"), Long.class);

    private static final Instant NOW = Instant.parse("2026-09-19T02:00:00Z");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqContentModerationAdapter adapter = new JooqContentModerationAdapter(db.dsl(),
            new JooqAuditTrail(db.dsl(), new AesGcmCipher(new byte[32])), TimeProvider.fixed(NOW));

    /** 举报行查询（tenant）+ 举报链路 exists 的预置。 */
    private void enqueueReport(long tenantId, boolean linksTarget) {
        db.enqueueRows(new Field<?>[] {REPORT_TENANT}, new Object[] {tenantId});
        db.enqueueExists(linksTarget);
    }

    @Test
    @DisplayName("requestCollapse：PUBLISHED → HIDDEN，version 自增；随后落 security_event 审计")
    void collapseTransitionsStateWithVersionIncrement() {
        enqueueReport(100L, true);
        db.enqueueUpdateCount(1);
        PublicId contentId = PublicId.random();
        PublicId reportId = PublicId.random();

        assertThat(adapter.requestCollapse(contentId, reportId, PublicId.random(), "举报达到自动折叠阈值")).isTrue();

        assertThat(db.statementCount()).isEqualTo(4);
        RecordingDatabase.Executed update = db.executed().get(2);
        assertThat(update.normalised()).startsWith("update `content`");
        assertThat(update.normalised()).contains("`content`.`state` = ?")
                .contains("(`content`.`version` + ?)");
        Object[] bindings = update.bindings();
        assertThat(bindings[0]).as("SET state = HIDDEN").isEqualTo("HIDDEN");
        assertThat(bindings[1]).as("SET version 增量 1").isEqualTo(1L);
        assertThat(bindings[2]).isEqualTo(UuidBytes.toBytes(contentId.uuid()));
        assertThat(bindings[3]).isEqualTo(100L);
        assertThat(bindings[4]).as("CAS 谓词限定 PUBLISHED").isEqualTo("PUBLISHED");

        RecordingDatabase.Executed audit = db.executed().get(3);
        assertThat(audit.normalised()).startsWith("insert into `security_event`");
        assertThat(audit.bindings()[1]).isEqualTo(JooqContentModerationAdapter.AUDIT_KIND_COLLAPSE);
    }

    @Test
    @DisplayName("重复折叠（状态已 HIDDEN）：CAS 影响 0 行返回 false，且不落审计")
    void repeatedCollapseIsFalseWithoutAudit() {
        enqueueReport(100L, true);
        db.enqueueUpdateCount(0);

        assertThat(adapter.requestCollapse(PublicId.random(), PublicId.random(), PublicId.random(), "理由")).isFalse();
        assertThat(db.statementCount()).as("举报读 + exists + CAS，无审计写入").isEqualTo(3);
    }

    @Test
    @DisplayName("举报不存在或不指向该内容：不动内容状态，直接 false")
    void missingOrUnlinkedReportShortCircuits() {
        db.enqueueRows(new Field<?>[] {REPORT_TENANT}, new Object[] {100L});
        db.enqueueExists(false);
        assertThat(adapter.requestCollapse(PublicId.random(), PublicId.random(), PublicId.random(), "理由")).isFalse();

        db.enqueueRows(new Field<?>[] {REPORT_TENANT}, new Object[] {100L});
        db.enqueueExists(false);
        assertThat(adapter.requestExpand(PublicId.random(), PublicId.random(), PublicId.random(), "理由")).isFalse();

        assertThat(db.statementCount()).as("两次短路都只有 2 条查询，无 update").isEqualTo(4);
    }

    @Test
    @DisplayName("requestHide 与 collapse 共用 HIDDEN 态，审计 kind 区分")
    void hideUsesHiddenStateWithDistinctAuditKind() {
        enqueueReport(100L, true);
        db.enqueueUpdateCount(1);

        assertThat(adapter.requestHide(PublicId.random(), PublicId.random(), PublicId.random(), "治理隐藏")).isTrue();
        assertThat(db.executed().get(3).bindings()[1]).isEqualTo(JooqContentModerationAdapter.AUDIT_KIND_HIDE);
    }

    @Test
    @DisplayName("requestExpand：同链路举报在案时 HIDDEN → PUBLISHED，审计记录解除")
    void expandReturnsToPublishedWithinReportChain() {
        enqueueReport(100L, true);
        db.enqueueUpdateCount(1);

        assertThat(adapter.requestExpand(PublicId.random(), PublicId.random(), PublicId.random(), "举报驳回")).isTrue();
        assertThat(db.executed().get(2).bindings()[0]).isEqualTo("PUBLISHED");
        assertThat(db.executed().get(3).bindings()[1]).isEqualTo(JooqContentModerationAdapter.AUDIT_KIND_EXPAND);
    }
}
