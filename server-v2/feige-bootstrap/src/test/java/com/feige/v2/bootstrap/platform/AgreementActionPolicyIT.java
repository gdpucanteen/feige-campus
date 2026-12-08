package com.feige.v2.bootstrap.platform;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.platform.JooqAgreementActionPolicyRepository;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.operation.AgreementActionPolicy;
import com.feige.v2.platform.operation.AgreementActionPolicyService;
import com.feige.v2.testutil.V2TestSchemas;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Tag("integration")
@Testcontainers
class AgreementActionPolicyIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    @Test
    void actionPolicyUsesCasAndAtomicallyReplacesOrderedClauses() {
        var dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).isNotNegative();
        var jdbc = new JdbcTemplate(dataSource);
        var dsl = V2TestSchemas.transactionalDsl(dataSource);
        var unitOfWork = new JooqUnitOfWork(dsl);
        var repository = new JooqAgreementActionPolicyRepository(dsl);
        var service = new AgreementActionPolicyService(repository,
                new com.feige.v2.platform.operation.AgreementService(
                        new com.feige.v2.infrastructure.db.platform.JooqAgreementDocumentRepository(dsl, unitOfWork),
                        TimeProvider.fixed(Instant.parse("2026-12-04T00:00:00Z"))),
                TimeProvider.fixed(Instant.parse("2026-12-04T00:00:00Z")));

        var baseline = service.get(AgreementActionPolicy.SECONDHAND_ORDER_CREATE);
        assertThat(baseline.editRevision()).isEqualTo(1);
        assertThat(baseline.clauses()).containsExactly(
                new AgreementActionPolicy.Clause("TRADING_RULES", false));

        unitOfWork.inTransaction(() -> service.replace(AgreementActionPolicy.SECONDHAND_ORDER_CREATE, 1,
                List.of(new AgreementActionPolicy.Clause("TRADING_RULES", true),
                        new AgreementActionPolicy.Clause("DISPUTE_RULES", false)), "admin-1"));

        var updated = service.get(AgreementActionPolicy.SECONDHAND_ORDER_CREATE);
        assertThat(updated.editRevision()).isEqualTo(2);
        assertThat(updated.clauses()).containsExactly(
                new AgreementActionPolicy.Clause("TRADING_RULES", true),
                new AgreementActionPolicy.Clause("DISPUTE_RULES", false));
        assertThat(updated.updatedBy()).isEqualTo("admin-1");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM agreement_action_policy_clause WHERE action_key = ?",
                Integer.class, AgreementActionPolicy.SECONDHAND_ORDER_CREATE)).isEqualTo(2);
    }

    @Test
    void sellerPublicationPolicyStartsDisabledAndAllowsExplicitClearWithCas() {
        var dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).isNotNegative();
        var dsl = V2TestSchemas.transactionalDsl(dataSource);
        var unitOfWork = new JooqUnitOfWork(dsl);
        var repository = new JooqAgreementActionPolicyRepository(dsl);
        var service = new AgreementActionPolicyService(repository,
                new com.feige.v2.platform.operation.AgreementService(
                        new com.feige.v2.infrastructure.db.platform.JooqAgreementDocumentRepository(dsl, unitOfWork),
                        TimeProvider.fixed(Instant.parse("2026-12-04T00:00:00Z"))),
                TimeProvider.fixed(Instant.parse("2026-12-04T00:00:00Z")));
        var baseline = service.get(AgreementActionPolicy.SECONDHAND_LISTING_PUBLISH);
        assertThat(baseline.editRevision()).isZero();
        assertThat(baseline.clauses()).isEmpty();
        var agreement = new com.feige.v2.platform.operation.AgreementService(
                new com.feige.v2.infrastructure.db.platform.JooqAgreementDocumentRepository(dsl, unitOfWork),
                TimeProvider.fixed(Instant.parse("2026-12-04T00:00:00Z")));
        var draft = agreement.createArticle("卖家发布条款", "<p>条款</p>", "v1", "admin");
        var published = agreement.publish(draft.docKey(), draft.editRevision(), "admin");
        var enabled = unitOfWork.inTransaction(() -> service.replace(AgreementActionPolicy.SECONDHAND_LISTING_PUBLISH,
                0, List.of(new AgreementActionPolicy.Clause(draft.docKey(), true)), "admin"));
        assertThat(enabled.editRevision()).isEqualTo(1);
        assertThat(unitOfWork.inTransaction(() -> service.replace(AgreementActionPolicy.SECONDHAND_LISTING_PUBLISH,
                1, List.of(), "admin")).clauses()).isEmpty();
        assertThat(service.get(AgreementActionPolicy.SECONDHAND_LISTING_PUBLISH).editRevision()).isEqualTo(2);
    }
}
