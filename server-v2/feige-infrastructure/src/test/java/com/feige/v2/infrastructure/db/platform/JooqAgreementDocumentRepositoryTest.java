package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.feige.v2.platform.operation.AgreementDocument;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.jooq.tools.jdbc.MockConnection;
import org.jooq.tools.jdbc.MockResult;
import org.junit.jupiter.api.Test;

class JooqAgreementDocumentRepositoryTest {

    @Test
    void plainStatusTransitionCannotBypassPublicationArchive() {
        var dsl = DSL.using(new MockConnection(context -> new MockResult[] {new MockResult(0)}), SQLDialect.MYSQL);
        var repository = new JooqAgreementDocumentRepository(dsl,
                new com.feige.v2.infrastructure.db.JooqUnitOfWork(dsl));

        assertThatThrownBy(() -> repository.transitionStatus(AgreementDocument.KEY_USER_AGREEMENT,
                AgreementDocument.Status.DRAFT, 0L, AgreementDocument.Status.PUBLISHED,
                "admin-1", Instant.parse("2026-12-03T00:00:00Z")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void contentUpdateRequiresExpectedStatusInSameStatement() {
        AtomicReference<String> sql = new AtomicReference<>();
        AtomicReference<List<Object>> bindings = new AtomicReference<>();
        var dsl = DSL.using(new MockConnection(context -> {
            sql.set(context.sql());
            bindings.set(List.of(context.bindings()));
            return new MockResult[] {new MockResult(0)};
        }), SQLDialect.MYSQL);

        int updated = new JooqAgreementDocumentRepository(dsl,
                new com.feige.v2.infrastructure.db.JooqUnitOfWork(dsl)).updateContent(
                AgreementDocument.KEY_USER_AGREEMENT, AgreementDocument.Status.DRAFT, 0L,
                "新标题", "<p>正文</p>", "v2", "admin-1", Instant.parse("2026-12-03T00:00:00Z"),
                com.feige.v2.platform.operation.AgreementDirectory.DEFAULT);

        assertThat(updated).isZero();
        assertThat(sql.get()).containsIgnoringCase("where").containsIgnoringCase("doc_key")
                .containsIgnoringCase("status");
        assertThat(bindings.get()).contains(AgreementDocument.KEY_USER_AGREEMENT, "DRAFT", 0L);
    }
}
