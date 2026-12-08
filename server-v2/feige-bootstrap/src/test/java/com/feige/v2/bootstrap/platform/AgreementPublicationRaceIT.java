package com.feige.v2.bootstrap.platform;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.infrastructure.db.platform.JooqAgreementDocumentRepository;
import com.feige.v2.platform.operation.AgreementDocument;
import com.feige.v2.testutil.V2TestSchemas;
import java.time.Instant;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Tag("integration")
@Testcontainers
class AgreementPublicationRaceIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static JdbcTemplate jdbc;
    private static JooqAgreementDocumentRepository agreements;

    @BeforeAll
    static void setup() {
        DriverManagerDataSource dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).isPositive();
        jdbc = new JdbcTemplate(dataSource);
        var dsl = DSL.using(dataSource, SQLDialect.MYSQL);
        agreements = new JooqAgreementDocumentRepository(dsl,
                new com.feige.v2.infrastructure.db.JooqUnitOfWork(dsl));
    }

    @Test
    void staleDraftUpdateCannotChangePublishedBody() {
        String key = AgreementDocument.KEY_USER_AGREEMENT;
        assertThat(agreements.findByKey(key).orElseThrow().status()).isEqualTo(AgreementDocument.Status.DRAFT);
        jdbc.update("UPDATE agreement_document SET status = 'PUBLISHED', content = ? WHERE doc_key = ?",
                "<p>已发布正文</p>", key);

        int changed = agreements.updateContent(key, AgreementDocument.Status.DRAFT, 0L,
                "过期标题", "<p>过期草稿</p>", "v2", "stale-admin", Instant.parse("2026-12-03T00:00:00Z"),
                com.feige.v2.platform.operation.AgreementDirectory.DEFAULT);

        assertThat(changed).isZero();
        AgreementDocument published = agreements.findByKey(key).orElseThrow();
        assertThat(published.status()).isEqualTo(AgreementDocument.Status.PUBLISHED);
        assertThat(published.content()).isEqualTo("<p>已发布正文</p>");
    }

    @Test
    void staleRevisionCannotPublishChangedDraft() {
        String key = AgreementDocument.KEY_RIDER_AGREEMENT;
        jdbc.update("UPDATE agreement_document SET status = 'DRAFT', edit_revision = 1, content = ? WHERE doc_key = ?",
                "<p>新草稿正文</p>", key);

        int changed = agreements.publishAndArchive(key, AgreementDocument.Status.DRAFT, 0L,
                "stale-admin", Instant.parse("2026-12-03T00:00:00Z"));

        assertThat(changed).isZero();
        AgreementDocument draft = agreements.findByKey(key).orElseThrow();
        assertThat(draft.status()).isEqualTo(AgreementDocument.Status.DRAFT);
        assertThat(draft.content()).isEqualTo("<p>新草稿正文</p>");
    }
}
