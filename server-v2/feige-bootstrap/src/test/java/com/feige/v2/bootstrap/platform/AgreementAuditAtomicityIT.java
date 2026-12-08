package com.feige.v2.bootstrap.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.domain.TokenClaims;
import com.feige.v2.identity.port.IdempotentRequestLog;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.platform.JooqAgreementDocumentRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.operation.AgreementDocument;
import com.feige.v2.platform.operation.AgreementService;
import com.feige.v2.platform.port.OperationAuditGateway;
import com.feige.v2.testutil.V2TestSchemas;
import com.feige.v2.web.rest.admin.V2AdminAgreementController;
import com.feige.v2.web.security.V2Principal;
import java.time.Instant;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Tag("integration")
@Testcontainers
class AgreementAuditAtomicityIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    @Test
    void auditFailureRollsBackAgreementWrites() {
        var dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).isPositive();
        var jdbc = new JdbcTemplate(dataSource);
        var dsl = V2TestSchemas.transactionalDsl(dataSource);
        var unitOfWork = new JooqUnitOfWork(dsl);
        var agreements = new AgreementService(new JooqAgreementDocumentRepository(dsl, unitOfWork),
                TimeProvider.fixed(Instant.parse("2026-12-03T00:00:00Z")));
        var auditGateway = mock(OperationAuditGateway.class);
        doThrow(new IllegalStateException("audit unavailable")).when(auditGateway).append(any());
        var adminAudit = new AdminAuditService(auditGateway, TimeProvider.fixed(Instant.parse("2026-12-03T00:00:00Z")));
        V2TestSchemas.assertUnitOfWorkBoundaryIsLive(dataSource, dsl, unitOfWork,
                "agreement_audit_tx_probe");
        var idempotency = mock(IdempotentRequestLog.class);
        when(idempotency.tryReserve(any(), any(), any())).thenReturn(true);
        var controller = new V2AdminAgreementController(agreements, adminAudit, unitOfWork, idempotency);
        var actorId = PublicId.random();
        var actor = new ActiveTenant(actorId, 101L, 101L, ActorRole.PLATFORM_ADMIN, 1L, null);
        var claims = new TokenClaims("agreement-atomicity", actorId, PublicId.random(), 101L, 1L, 101L,
                ActorRole.PLATFORM_ADMIN, Instant.parse("2026-12-03T00:00:00Z"),
                Instant.parse("2026-12-03T01:00:00Z"));
        SecurityContextHolder.getContext().setAuthentication(new V2Principal(actor, claims));
        try {
            int articleCountBefore = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM agreement_document WHERE doc_key LIKE 'ARTICLE_%'", Integer.class);
            assertThatThrownBy(() -> controller.create(
                    new V2AdminAgreementController.AgreementCreateRequest("新增规则", "<p>正文</p>",
                            "v1.0", "新增平台规则"), articleCreateRequest()))
                    .hasMessageContaining("audit unavailable");
            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM agreement_document WHERE doc_key LIKE 'ARTICLE_%'", Integer.class))
                    .isEqualTo(articleCountBefore);

            assertThatThrownBy(() -> controller.publish(AgreementDocument.KEY_USER_AGREEMENT,
                    new V2AdminAgreementController.AgreementStateChangeRequest(0L, "审核通过"),
                    new MockHttpServletRequest())).hasMessageContaining("audit unavailable");
            assertThat(jdbc.queryForObject("SELECT status FROM agreement_document WHERE doc_key = ?", String.class,
                    AgreementDocument.KEY_USER_AGREEMENT)).isEqualTo("DRAFT");
            assertThat(jdbc.queryForObject("SELECT edit_revision FROM agreement_document WHERE doc_key = ?",
                    Long.class, AgreementDocument.KEY_USER_AGREEMENT)).isZero();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM agreement_revision WHERE doc_key = ?",
                    Integer.class, AgreementDocument.KEY_USER_AGREEMENT)).isZero();

            var originalContent = jdbc.queryForObject("SELECT content FROM agreement_document WHERE doc_key = ?",
                    String.class, AgreementDocument.KEY_USER_AGREEMENT);
            assertThatThrownBy(() -> controller.update(AgreementDocument.KEY_USER_AGREEMENT,
                    new V2AdminAgreementController.AgreementUpdateRequest("修改后的标题", "<p>修改后的正文</p>",
                            "v2", 0L, "修订规则"), new MockHttpServletRequest()))
                    .hasMessageContaining("audit unavailable");
            assertThat(jdbc.queryForObject("SELECT content FROM agreement_document WHERE doc_key = ?",
                    String.class, AgreementDocument.KEY_USER_AGREEMENT)).isEqualTo(originalContent);
            assertThat(jdbc.queryForObject("SELECT edit_revision FROM agreement_document WHERE doc_key = ?",
                    Long.class, AgreementDocument.KEY_USER_AGREEMENT)).isZero();

            jdbc.update("UPDATE agreement_document SET status = 'PUBLISHED' WHERE doc_key = ?",
                    AgreementDocument.KEY_PRIVACY_POLICY);
            assertThatThrownBy(() -> controller.offline(AgreementDocument.KEY_PRIVACY_POLICY,
                    new V2AdminAgreementController.AgreementOfflineRequest(0L, "合规下线", null),
                    new MockHttpServletRequest())).hasMessageContaining("audit unavailable");
            assertThat(jdbc.queryForObject("SELECT status FROM agreement_document WHERE doc_key = ?", String.class,
                    AgreementDocument.KEY_PRIVACY_POLICY)).isEqualTo("PUBLISHED");
            assertThat(jdbc.queryForObject("SELECT edit_revision FROM agreement_document WHERE doc_key = ?",
                    Long.class, AgreementDocument.KEY_PRIVACY_POLICY)).isZero();

            AgreementDocument replacementDraft = agreements.createArticle("替代政策", "<p>替代正文</p>", "v1", actorId.value());
            AgreementDocument replacement = agreements.publish(replacementDraft.docKey(), replacementDraft.editRevision(),
                    actorId.value());
            assertThatThrownBy(() -> controller.offline(AgreementDocument.KEY_PRIVACY_POLICY,
                    new V2AdminAgreementController.AgreementOfflineRequest(0L, "替换下线", replacement.docKey()),
                    new MockHttpServletRequest())).hasMessageContaining("audit unavailable");
            assertThat(jdbc.queryForObject("SELECT status FROM agreement_document WHERE doc_key = ?", String.class,
                    AgreementDocument.KEY_PRIVACY_POLICY)).isEqualTo("PUBLISHED");
            assertThat(jdbc.queryForObject("SELECT replacement_doc_key FROM agreement_document WHERE doc_key = ?",
                    String.class, AgreementDocument.KEY_PRIVACY_POLICY)).isNull();

            String onlineContent = jdbc.queryForObject("SELECT content FROM agreement_document WHERE doc_key = ?",
                    String.class, AgreementDocument.KEY_PRIVACY_POLICY);
            assertThatThrownBy(() -> controller.update(AgreementDocument.KEY_PRIVACY_POLICY,
                    new V2AdminAgreementController.AgreementUpdateRequest("下一版隐私政策", "<p>下一版</p>",
                            "v2", 0L, "修订隐私政策"), new MockHttpServletRequest()))
                    .hasMessageContaining("audit unavailable");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM agreement_online_draft WHERE doc_key = ?",
                    Integer.class, AgreementDocument.KEY_PRIVACY_POLICY)).isZero();
            assertThat(jdbc.queryForObject("SELECT content FROM agreement_document WHERE doc_key = ?",
                    String.class, AgreementDocument.KEY_PRIVACY_POLICY)).isEqualTo(onlineContent);

            AgreementDocument staged = agreements.update(AgreementDocument.KEY_PRIVACY_POLICY,
                    "下一版隐私政策", "<p>下一版</p>", "v2", 0L, actorId.value());
            assertThatThrownBy(() -> controller.publish(AgreementDocument.KEY_PRIVACY_POLICY,
                    new V2AdminAgreementController.AgreementStateChangeRequest(
                            staged.editRevision(), "审核通过"), new MockHttpServletRequest()))
                    .hasMessageContaining("audit unavailable");
            assertThat(jdbc.queryForObject("SELECT content FROM agreement_document WHERE doc_key = ?",
                    String.class, AgreementDocument.KEY_PRIVACY_POLICY)).isEqualTo(onlineContent);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM agreement_online_draft WHERE doc_key = ?",
                    Integer.class, AgreementDocument.KEY_PRIVACY_POLICY)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM agreement_revision WHERE doc_key = ?",
                    Integer.class, AgreementDocument.KEY_PRIVACY_POLICY)).isZero();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static MockHttpServletRequest articleCreateRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Idempotency-Key", "agreement-article-create-001");
        return request;
    }
}
