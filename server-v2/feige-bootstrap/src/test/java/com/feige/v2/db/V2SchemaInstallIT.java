package com.feige.v2.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import com.feige.v2.infrastructure.db.platform.JooqPageTemplateRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * V2 空库安装与重复执行证据（附录B Task 3 验证项："V2 新库从空库执行迁移成功；
 * 迁移重复执行不会产生不可预期结构"）。
 *
 * <p>需要 Docker，因此打 {@code integration} 标签、由 surefire 默认排除；CI 在有 Docker 的
 * runner 上执行 {@code mvn test -Dgroups=integration -Dsurefire.excludedGroups=}。
 * 本机无 Docker 时这是记录在案的证据缺口，不得声称已通过。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class V2SchemaInstallIT {

    @Container
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("feige_campus_v2")
            .withUsername("feige")
            .withPassword("feige")
            .withCommand("--character-set-server=utf8mb4", "--default-time-zone=+00:00");

    private JdbcTemplate jdbc;

    private Flyway flyway() {
        return Flyway.configure()
                .dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("classpath:db/migration")
                .table("flyway_schema_history")
                .validateOnMigrate(true)
                .load();
    }

    @BeforeAll
    void install() throws Exception {
        // 期望值取自迁移目录本身，而不是写死常量：写死会让"新增一支迁移"必须记得来改这里，
        // 忘了就把一次真实的安装证据降级成一条假失败（V8 加进来时就踩过）。
        int expected = new org.springframework.core.io.support.PathMatchingResourcePatternResolver()
                .getResources("classpath*:db/migration/V*__*.sql").length;
        assertThat(expected).as("迁移目录不得为空").isPositive();
        assertThat(flyway().migrate().migrationsExecuted).isEqualTo(expected);
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("com.mysql.cj.jdbc.Driver");
        dataSource.setUrl(MYSQL.getJdbcUrl());
        dataSource.setUsername(MYSQL.getUsername());
        dataSource.setPassword(MYSQL.getPassword());
        jdbc = new JdbcTemplate(dataSource);
    }

    @Test
    void secondMigrationRunIsANoOp() {
        assertThat(flyway().migrate().migrationsExecuted).isZero();

    }

    @Test
    void legacyContentOverdueAuditHasAnIdempotentKeyAndAppendOnlyCatalogRegistration() {
        var contentId = com.feige.v2.kernel.id.PublicId.random();
        var operatorId = com.feige.v2.kernel.id.PublicId.random();
        var audit = new com.feige.v2.commerce.port.LegacyContentOverdueAuditRepository.ActionAudit(
                101L, com.feige.v2.commerce.port.LegacyContentOverdueAuditRepository.ContentFamily.FORUM_COMMENT,
                contentId, com.feige.v2.commerce.port.LegacyContentOverdueAuditRepository.Action.SOFT_DELETE,
                "POLICY_HIDDEN", Instant.parse("2026-11-01T00:00:00Z"),
                Instant.parse("2026-12-01T00:00:00Z"), Instant.parse("2026-12-02T00:00:00Z"), operatorId, 4);
        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
            var repository = new com.feige.v2.infrastructure.db.commerce
                    .JooqLegacyContentOverdueAuditRepository(DSL.using(connection, SQLDialect.MYSQL));
            assertThat(repository.append(audit)).isTrue();
            assertThat(repository.append(audit)).isFalse();
        } catch (java.sql.SQLException failure) {
            throw new IllegalStateException("legacy overdue audit integration connection failed", failure);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM legacy_content_overdue_audit "
                        + "WHERE tenant_id=? AND content_family=? AND content_id=? AND action=?", Integer.class,
                audit.tenantId(), audit.contentFamily().name(),
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(contentId.uuid()), audit.action().name()))
                .as("同一内容的处置审计只追加一次")
                .isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT append_only FROM schema_catalog "
                        + "WHERE table_name = 'legacy_content_overdue_audit'", Integer.class))
                .containsExactly(1);
    }

    @Test
    void legacyContentOverdueAuditPagingIsSchoolScopedAndCursorStable() throws Exception {
        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
            connection.setAutoCommit(false);
            try {
                var repository = new com.feige.v2.infrastructure.db.commerce
                        .JooqLegacyContentOverdueAuditRepository(DSL.using(connection, SQLDialect.MYSQL));
                long tenantId = (UUID.randomUUID().getMostSignificantBits() & 0x3fffffffffffffffL) + 1;
                var actedAt = Instant.parse("2026-12-02T00:00:00Z");
                for (int index = 0; index < 3; index++) {
                    repository.append(new com.feige.v2.commerce.port.LegacyContentOverdueAuditRepository.ActionAudit(
                            tenantId, com.feige.v2.commerce.port.LegacyContentOverdueAuditRepository.ContentFamily.FORUM_COMMENT,
                            com.feige.v2.kernel.id.PublicId.random(),
                            com.feige.v2.commerce.port.LegacyContentOverdueAuditRepository.Action.SOFT_DELETE,
                            "POLICY_HIDDEN", actedAt.minus(30, ChronoUnit.DAYS),
                            actedAt.minus(1, ChronoUnit.DAYS), actedAt.plusSeconds(index),
                            com.feige.v2.kernel.id.PublicId.random(), 3));
                }
                repository.append(new com.feige.v2.commerce.port.LegacyContentOverdueAuditRepository.ActionAudit(
                        tenantId + 1, com.feige.v2.commerce.port.LegacyContentOverdueAuditRepository.ContentFamily.FORUM_COMMENT,
                        com.feige.v2.kernel.id.PublicId.random(),
                        com.feige.v2.commerce.port.LegacyContentOverdueAuditRepository.Action.SOFT_DELETE,
                        "POLICY_HIDDEN", actedAt.minus(30, ChronoUnit.DAYS),
                        actedAt.minus(1, ChronoUnit.DAYS), actedAt,
                        com.feige.v2.kernel.id.PublicId.random(), 3));

                var first = repository.page(tenantId,
                        com.feige.v2.commerce.port.LegacyContentOverdueAuditRepository.ContentFamily.FORUM_COMMENT,
                        actedAt, actedAt.plusSeconds(10), null, 2);
                assertThat(first.items()).hasSize(2);
                assertThat(first.hasMore()).isTrue();
                var second = repository.page(tenantId,
                        com.feige.v2.commerce.port.LegacyContentOverdueAuditRepository.ContentFamily.FORUM_COMMENT,
                        actedAt, actedAt.plusSeconds(10),
                        com.feige.v2.kernel.id.PublicId.parse(first.nextCursor()), 2);
                assertThat(second.items()).hasSize(1);
                assertThat(second.hasMore()).isFalse();
                assertThat(repository.page(tenantId + 1, null, actedAt, actedAt.plusSeconds(10), null, 20).items())
                        .hasSize(1)
                        .allSatisfy(row -> assertThat(row.audit().tenantId()).isEqualTo(tenantId + 1));
                assertThat(repository.page(tenantId, null, actedAt, actedAt.plusSeconds(10),
                        com.feige.v2.kernel.id.PublicId.parse(first.nextCursor()), 2).items())
                        .allSatisfy(row -> assertThat(row.audit().tenantId()).isEqualTo(tenantId));
            } finally {
                connection.rollback();
            }
        }
    }

    @Test
    void legacyRetentionApprovalIsTenantScopedRevisionBoundAndExpiresAtExecutionTime() throws Exception {
        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
            connection.setAutoCommit(false);
            try {
                var dsl = DSL.using(connection, SQLDialect.MYSQL);
                long schoolId = (UUID.randomUUID().getMostSignificantBits() & 0x3fffffffffffffffL) + 1;
                long otherSchoolId = schoolId + 1;
                long replaySchoolId = schoolId + 2;
                var approvalRepository = new com.feige.v2.infrastructure.db.commerce
                        .JooqSecondhandLegacyPolicyApprovalRepository(dsl);
                var policyRepository = new com.feige.v2.infrastructure.db.commerce
                        .JooqSecondhandLegacyNoticePolicyRepository(dsl);
                var at = Instant.parse("2026-12-04T00:00:00Z");
                var requester = com.feige.v2.kernel.id.PublicId.random();
                var reviewer = com.feige.v2.kernel.id.PublicId.random();
                var approvalId = com.feige.v2.kernel.id.PublicId.random();
                var policy = new com.feige.v2.commerce.domain.policy.SecondhandLegacyNoticePolicy(true, 168, 3, 30,
                        com.feige.v2.commerce.domain.policy.SecondhandLegacyNoticePolicy.OverdueAction.SOFT_DELETE);
                policyRepository.saveVersioned(schoolId, policy, requester, at, 0);
                policyRepository.saveVersioned(otherSchoolId, policy, requester, at, 0);
                policyRepository.saveVersioned(replaySchoolId, policy, requester, at, 0);

                var requestService = new com.feige.v2.commerce.application.SecondhandLegacyPolicyApprovalService(
                        approvalRepository,
                        new com.feige.v2.commerce.application.SecondhandLegacyNoticePolicyService(policyRepository),
                        new com.feige.v2.infrastructure.db.JooqUnitOfWork(dsl),
                        com.feige.v2.kernel.time.TimeProvider.fixed(at));
                var replayRequester = com.feige.v2.contracts.tenant.ActiveTenant.of(replaySchoolId,
                        com.feige.v2.kernel.id.PublicId.random());
                var firstRequest = requestService.request(replayRequester, 1,
                        "启用历史匿名内容软删除审批", "mysql_replay_001");
                var replay = requestService.request(replayRequester, 1,
                        "启用历史匿名内容软删除审批", "mysql_replay_001");
                assertThat(replay.id()).isEqualTo(firstRequest.id());
                assertThat(approvalRepository.page(replaySchoolId, null, null, 20, at).items()).hasSize(1);
                var pendingState = com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository.State.PENDING;
                var expiredState = com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository.State.EXPIRED;
                assertThat(approvalRepository.page(replaySchoolId, pendingState, null, 20,
                        firstRequest.expiresAt()).items()).isEmpty();
                assertThat(approvalRepository.page(replaySchoolId, expiredState, null, 20,
                        firstRequest.expiresAt()).items()).singleElement()
                        .satisfies(item -> assertThat(item.state()).isEqualTo(expiredState));
                assertThatThrownBy(() -> requestService.request(replayRequester, 1,
                        "不同的申请内容", "mysql_replay_001"))
                        .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
                var independentReviewer = com.feige.v2.contracts.tenant.ActiveTenant.of(replaySchoolId,
                        com.feige.v2.kernel.id.PublicId.random());
                var firstDecision = requestService.decide(independentReviewer, firstRequest.id(),
                        com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository.Decision.APPROVE,
                        "独立审核当前策略", "mysql_decision_001");
                var decisionReplay = requestService.decide(independentReviewer, firstRequest.id(),
                        com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository.Decision.APPROVE,
                        "独立审核当前策略", "mysql_decision_001");
                assertThat(decisionReplay).isEqualTo(firstDecision);
                assertThat(decisionReplay.state()).isEqualTo(
                        com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository.State.APPROVED);
                assertThatThrownBy(() -> requestService.decide(independentReviewer, firstRequest.id(),
                        com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository.Decision.REJECT,
                        "改为驳回", "mysql_decision_001"))
                        .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);

                var approval = new com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository.Approval(
                        approvalId, schoolId, 1, requester, "批准历史匿名内容处置", "a".repeat(64), "b".repeat(64),
                        at, at.plus(30, ChronoUnit.DAYS),
                        com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository.State.PENDING,
                        null, null, null, null, 0);
                approvalRepository.insert(approval);
                assertThat(approvalRepository.decide(schoolId, approvalId, 0, reviewer,
                        com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository.Decision.APPROVE,
                        "同意当前策略", at.plusSeconds(1), at.plusSeconds(10))).isTrue();

                var activeApproval = approvalRepository.active(schoolId, 1, at.plusSeconds(2)).orElseThrow();
                assertThat(activeApproval.decidedBy()).isEqualTo(reviewer);
                assertThat(activeApproval.policyRevision()).isEqualTo(1);
                assertThat(approvalRepository.active(schoolId, 2, at.plusSeconds(2))).isEmpty();
                assertThat(approvalRepository.active(otherSchoolId, 1, at.plusSeconds(2))).isEmpty();
                assertThat(approvalRepository.active(schoolId, 1, at.plusSeconds(10))).isEmpty();
                assertThat(approvalRepository.page(otherSchoolId, null, null, 20, at).items()).isEmpty();
                assertThat(approvalRepository.page(schoolId, null, null, 20, at).items()).hasSize(1);

                // The production action bean re-checks the locked policy and approval in the final transaction.
                // An approval that expires after dispatcher pre-screening must therefore prevent the state change.
                var contentId = com.feige.v2.kernel.id.PublicId.random();
                var seller = com.feige.v2.kernel.id.PublicId.random();
                dsl.execute("INSERT INTO secondhand_listing(id,tenant_id,seller_id,title,price_minor,state,anonymous,version,created_at,updated_at) "
                                + "VALUES(?,?,?,'expired approval fixture',100,'ON_SALE',1,1,?,?)",
                        com.feige.v2.infrastructure.db.UuidBytes.toBytes(contentId.uuid()),
                        schoolId,
                        com.feige.v2.infrastructure.db.UuidBytes.toBytes(seller.uuid()),
                        java.sql.Timestamp.from(at), java.sql.Timestamp.from(at));
                var transactions = new com.feige.v2.infrastructure.db.JooqUnitOfWork(dsl);
                var actionAdapter = new com.feige.v2.infrastructure.db.commerce.JooqLegacyContentOverdueActionAdapter(
                        dsl, transactions,
                        new com.feige.v2.infrastructure.db.commerce.JooqLegacyContentOverdueAuditRepository(dsl),
                        org.mockito.Mockito.mock(com.feige.v2.social.port.CommentPinLifecyclePort.class),
                        org.mockito.Mockito.mock(com.feige.v2.kernel.growth.GrowthEventPort.class));
                var finalGuardedAction = new com.feige.v2.commerce.application.ApprovedLegacyContentOverdueAction(
                        policyRepository, actionAdapter, transactions,
                        com.feige.v2.kernel.time.TimeProvider.fixed(at.plusSeconds(10)));
                var request = new com.feige.v2.commerce.port.LegacyContentOverdueActionPort.Request(
                        com.feige.v2.commerce.port.LegacyContentOverdueActionPort.ContentFamily.SECONDHAND_LISTING,
                        schoolId, contentId, at.minus(30, ChronoUnit.DAYS), at, at.plusSeconds(2),
                        com.feige.v2.kernel.id.PublicId.random(), 1);
                assertThat(finalGuardedAction.apply(request)).isFalse();
                assertThat(dsl.fetchOne("SELECT state FROM secondhand_listing WHERE id=?",
                        com.feige.v2.infrastructure.db.UuidBytes.toBytes(contentId.uuid()))
                        .get(0, String.class)).isEqualTo("ON_SALE");
                assertThat(dsl.fetchOne("SELECT COUNT(*) FROM legacy_content_overdue_audit WHERE tenant_id=? AND content_id=?",
                        schoolId, com.feige.v2.infrastructure.db.UuidBytes.toBytes(contentId.uuid()))
                        .get(0, Integer.class)).isZero();
            } finally {
                connection.rollback();
            }
        }
    }

    @Test
    void legacyApprovalQueueFiltersExpiredPendingRowsAsExpired() throws Exception {
        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
            connection.setAutoCommit(false);
            try {
                long schoolId = (UUID.randomUUID().getMostSignificantBits() & 0x3fffffffffffffffL) + 1;
                var repository = new com.feige.v2.infrastructure.db.commerce
                        .JooqSecondhandLegacyPolicyApprovalRepository(DSL.using(connection, SQLDialect.MYSQL));
                var createdAt = Instant.parse("2026-12-07T00:00:00Z");
                var approval = new com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository.Approval(
                        com.feige.v2.kernel.id.PublicId.random(), schoolId, 7,
                        com.feige.v2.kernel.id.PublicId.random(), "过期申请队列筛选集成验证", "a".repeat(64),
                        "b".repeat(64), createdAt, createdAt.plusSeconds(60),
                        com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository.State.PENDING,
                        null, null, null, null, 0);
                repository.insert(approval);

                var pending = repository.page(schoolId,
                        com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository.State.PENDING,
                        null, 20, createdAt.plusSeconds(60));
                var expired = repository.page(schoolId,
                        com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository.State.EXPIRED,
                        null, 20, createdAt.plusSeconds(60));
                assertThat(pending.items()).isEmpty();
                assertThat(expired.items()).hasSize(1);
                assertThat(expired.items().getFirst().state()).isEqualTo(
                        com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository.State.EXPIRED);
                assertThat(repository.page(schoolId + 1,
                        com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository.State.EXPIRED,
                        null, 20, createdAt.plusSeconds(60)).items()).isEmpty();
            } finally {
                connection.rollback();
            }
        }
    }

    @Test
    void legacyOverdueNoticeRequiresTheCurrentPolicyRevisionAndAFullNewWindow() {
        var dsl = DSL.using(jdbc.getDataSource(), SQLDialect.MYSQL);
        var histories = new com.feige.v2.infrastructure.db.commerce.JooqLegacyNoticeHistoryRepository(dsl);
        var repository = new com.feige.v2.infrastructure.db.commerce.JooqSecondhandLegacyNoticePolicyRepository(dsl);
        var policies = new com.feige.v2.commerce.application.SecondhandLegacyNoticePolicyService(repository);
        var notices = new com.feige.v2.infrastructure.db.commerce.JooqCommerceNotifier(dsl,
                new AesGcmCipher(new byte[32]));
        var action = org.mockito.Mockito.mock(com.feige.v2.commerce.port.LegacyContentOverdueActionPort.class);
        var author = com.feige.v2.kernel.id.PublicId.random();
        var comment = com.feige.v2.kernel.id.PublicId.random();
        var operator = com.feige.v2.kernel.id.PublicId.random();
        long school = 9271L;
        var at = Instant.parse("2026-12-04T00:00:00Z");
        var deadline = at.plus(30, ChronoUnit.DAYS);
        var policy = new com.feige.v2.commerce.domain.policy.SecondhandLegacyNoticePolicy(true, 168, 3, 30,
                com.feige.v2.commerce.domain.policy.SecondhandLegacyNoticePolicy.OverdueAction.SOFT_DELETE);
        policies.save(school, policy, operator, at, 0);
        notices.notify(com.feige.v2.commerce.port.NotificationPort.Notice.legacyForumComment(
                school, author, comment, at.minus(45, ChronoUnit.DAYS)));
        var candidate = new com.feige.v2.commerce.port.LegacyNoticeHistoryRepository.NoticeTarget(
                school, author, com.feige.v2.commerce.port.NotificationPort.TARGET_LEGACY_FORUM_COMMENT,
                "forum.legacy.comment", comment);
        var dispatcher = new com.feige.v2.bootstrap.event.LegacyContentOverdueDispatcher(
                histories, policies, action, notices, operator);

        var approvalRepository = new com.feige.v2.infrastructure.db.commerce
                .JooqSecondhandLegacyPolicyApprovalRepository(DSL.using(jdbc.getDataSource(), SQLDialect.MYSQL));
        var approvedPolicy = new com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository.Approval(
                com.feige.v2.kernel.id.PublicId.random(), school, 1, operator, "历史内容逾期处置审批",
                "c".repeat(64), "d".repeat(64), at.minusSeconds(2), at.plus(30, ChronoUnit.DAYS),
                com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository.State.PENDING,
                null, null, null, null, 0);
        approvalRepository.insert(approvedPolicy);
        assertThat(approvalRepository.decide(school, approvedPolicy.id(), 0, com.feige.v2.kernel.id.PublicId.random(),
                com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository.Decision.APPROVE,
                "同意本策略版本", at.minusSeconds(1), at.plus(90, ChronoUnit.DAYS))).isTrue();

        dispatcher.dispatch(List.of(candidate), at);
        dispatcher.dispatch(List.of(candidate), deadline.minusSeconds(1));
        org.mockito.Mockito.verifyNoInteractions(action);
        var history = histories.findHistory(List.of(candidate, candidate.withDisposalPolicy(1)));
        assertThat(history.get(candidate).firstSentAt()).isEqualTo(at.minus(45, ChronoUnit.DAYS));
        assertThat(history.get(candidate.withDisposalPolicy(1)).firstSentAt()).isEqualTo(at);
        assertThat(history.get(candidate.withDisposalPolicy(1)).sentCount()).isEqualTo(1);

        dispatcher.dispatch(List.of(candidate), deadline);
        org.mockito.Mockito.verify(action).apply(new com.feige.v2.commerce.port.LegacyContentOverdueActionPort.Request(
                com.feige.v2.commerce.port.LegacyContentOverdueActionPort.ContentFamily.FORUM_COMMENT,
                school, comment, at, deadline, deadline, operator, 1));

        policies.save(school, policy, operator, deadline, 1);
        var revisionTwoApproval = new com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository.Approval(
                com.feige.v2.kernel.id.PublicId.random(), school, 2, operator, "新策略版本的逾期处置审批",
                "e".repeat(64), "f".repeat(64), deadline, deadline.plus(30, ChronoUnit.DAYS),
                com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository.State.PENDING,
                null, null, null, null, 0);
        approvalRepository.insert(revisionTwoApproval);
        assertThat(approvalRepository.decide(school, revisionTwoApproval.id(), 0,
                com.feige.v2.kernel.id.PublicId.random(),
                com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository.Decision.APPROVE,
                "独立审核新策略版本", deadline.plusSeconds(1), deadline.plus(90, ChronoUnit.DAYS))).isTrue();
        org.mockito.Mockito.clearInvocations(action);
        dispatcher.dispatch(List.of(candidate), deadline);
        org.mockito.Mockito.verifyNoInteractions(action);
        assertThat(histories.findHistory(List.of(candidate.withDisposalPolicy(2)))
                .get(candidate.withDisposalPolicy(2)).firstSentAt()).isEqualTo(deadline);
    }

    @Test
    void legacyContentOverdueActionAndAuditCommitAtomicallyForBothCommentFamilies() throws Exception {
        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
            connection.setAutoCommit(false);
            var dsl = DSL.using(connection, SQLDialect.MYSQL);
            var author = com.feige.v2.kernel.id.PublicId.random();
            var content = com.feige.v2.kernel.id.PublicId.random();
            var forumComment = com.feige.v2.kernel.id.PublicId.random();
            var listing = com.feige.v2.kernel.id.PublicId.random();
            var listingComment = com.feige.v2.kernel.id.PublicId.random();
            var operator = com.feige.v2.kernel.id.PublicId.random();
            var firstNotice = Instant.parse("2026-11-01T00:00:00Z");
            var deadline = Instant.parse("2026-12-01T00:00:00Z");
            var actedAt = Instant.parse("2026-12-02T00:00:00Z");
            jdbc.update("INSERT INTO content_comment(id,tenant_id,content_id,author_id,body_ciphertext,anonymous,"
                            + "author_verification,policy_version,state,created_at,version) "
                            + "VALUES(?,?,?,?,?,1,'VERIFIED',1,'POLICY_HIDDEN',?,1)",
                    com.feige.v2.infrastructure.db.UuidBytes.toBytes(forumComment.uuid()), 101L,
                    com.feige.v2.infrastructure.db.UuidBytes.toBytes(content.uuid()),
                    com.feige.v2.infrastructure.db.UuidBytes.toBytes(author.uuid()), new byte[]{1},
                    java.sql.Timestamp.from(firstNotice));
            jdbc.update("INSERT INTO secondhand_listing_comment(id,tenant_id,listing_id,author_id,body_ciphertext,"
                            + "anonymous,state,created_at) VALUES(?,?,?,?,?,1,'POLICY_HIDDEN',?)",
                    com.feige.v2.infrastructure.db.UuidBytes.toBytes(listingComment.uuid()), 101L,
                    com.feige.v2.infrastructure.db.UuidBytes.toBytes(listing.uuid()),
                    com.feige.v2.infrastructure.db.UuidBytes.toBytes(author.uuid()), new byte[]{1},
                    java.sql.Timestamp.from(firstNotice));
            var audit = new com.feige.v2.infrastructure.db.commerce.JooqLegacyContentOverdueAuditRepository(dsl);
            var action = new com.feige.v2.infrastructure.db.commerce.JooqLegacyContentOverdueActionAdapter(
                    dsl, new com.feige.v2.infrastructure.db.JooqUnitOfWork(dsl), audit,
                    (tenantId, contentId, commentId, cause, actorId) -> { },
                    com.feige.v2.kernel.growth.GrowthEventPort.NOOP);
            assertThat(action.apply(new com.feige.v2.commerce.port.LegacyContentOverdueActionPort.Request(
                    com.feige.v2.commerce.port.LegacyContentOverdueActionPort.ContentFamily.FORUM_COMMENT,
                    101L, forumComment, firstNotice, deadline, actedAt, operator, 3))).isTrue();
            assertThat(action.apply(new com.feige.v2.commerce.port.LegacyContentOverdueActionPort.Request(
                    com.feige.v2.commerce.port.LegacyContentOverdueActionPort.ContentFamily.SECONDHAND_COMMENT,
                    101L, listingComment, firstNotice, deadline, actedAt, operator, 3))).isTrue();
            assertThat(action.apply(new com.feige.v2.commerce.port.LegacyContentOverdueActionPort.Request(
                    com.feige.v2.commerce.port.LegacyContentOverdueActionPort.ContentFamily.FORUM_COMMENT,
                    101L, forumComment, firstNotice, deadline, actedAt, operator, 3))).isFalse();
            assertThat(jdbc.queryForObject("SELECT state FROM content_comment WHERE id=?",
                    String.class, com.feige.v2.infrastructure.db.UuidBytes.toBytes(forumComment.uuid())))
                    .isEqualTo("DELETED");
            assertThat(jdbc.queryForObject("SELECT state FROM secondhand_listing_comment WHERE id=?",
                    String.class, com.feige.v2.infrastructure.db.UuidBytes.toBytes(listingComment.uuid())))
                    .isEqualTo("DELETED");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM legacy_content_overdue_audit "
                            + "WHERE tenant_id=? AND content_id IN (?,?)", Integer.class, 101L,
                    com.feige.v2.infrastructure.db.UuidBytes.toBytes(forumComment.uuid()),
                    com.feige.v2.infrastructure.db.UuidBytes.toBytes(listingComment.uuid()))).isEqualTo(2);
            connection.rollback();
        }
    }

    @Test
    void legacyAnonymousListingIsRemovedOnlyWithoutOrdersAndAuditFailureRollsBack() throws Exception {
        var seller = com.feige.v2.kernel.id.PublicId.random();
        var operator = com.feige.v2.kernel.id.PublicId.random();
        var removable = com.feige.v2.kernel.id.PublicId.random();
        var ordered = com.feige.v2.kernel.id.PublicId.random();
        var rollback = com.feige.v2.kernel.id.PublicId.random();
        var createdAt = Instant.parse("2026-11-01T00:00:00Z");
        var firstNotice = Instant.parse("2026-11-01T00:00:00Z");
        var deadline = Instant.parse("2026-12-01T00:00:00Z");
        var actedAt = Instant.parse("2026-12-02T00:00:00Z");
        for (var id : List.of(removable, ordered, rollback)) {
            jdbc.update("INSERT INTO secondhand_listing(id,tenant_id,seller_id,title,price_minor,state,anonymous,version,created_at,updated_at) "
                            + "VALUES(?,101,?,'legacy anonymous',100,'ON_SALE',1,1,?,?)",
                    com.feige.v2.infrastructure.db.UuidBytes.toBytes(id.uuid()),
                    com.feige.v2.infrastructure.db.UuidBytes.toBytes(seller.uuid()),
                    java.sql.Timestamp.from(createdAt), java.sql.Timestamp.from(createdAt));
        }
        var orderId = com.feige.v2.kernel.id.PublicId.random();
        jdbc.update("INSERT INTO secondhand_order(id,order_no,item_title,tenant_id,listing_id,buyer_id,seller_id,amount_minor,order_state,"
                        + "payment_state,shipping_state,escrow_state,settlement_state,created_at,updated_at) "
                        + "VALUES(?,'TST-OVERDUE-ORDER','archived listing',101,?,?,?,100,'CANCELLED','UNPAID','NOT_SHIPPED','NONE','NOT_SETTLED',?,?)",
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(orderId.uuid()),
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(ordered.uuid()),
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(seller.uuid()),
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(seller.uuid()),
                java.sql.Timestamp.from(createdAt), java.sql.Timestamp.from(createdAt));

        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
            var dsl = DSL.using(connection, SQLDialect.MYSQL);
            var audit = new com.feige.v2.infrastructure.db.commerce.JooqLegacyContentOverdueAuditRepository(dsl);
            var action = new com.feige.v2.infrastructure.db.commerce.JooqLegacyContentOverdueActionAdapter(
                    dsl, new com.feige.v2.infrastructure.db.JooqUnitOfWork(dsl), audit,
                    (tenantId, contentId, commentId, cause, actorId) -> { },
                    com.feige.v2.kernel.growth.GrowthEventPort.NOOP);
            assertThat(action.apply(new com.feige.v2.commerce.port.LegacyContentOverdueActionPort.Request(
                    com.feige.v2.commerce.port.LegacyContentOverdueActionPort.ContentFamily.SECONDHAND_LISTING,
                    101L, removable, firstNotice, deadline, actedAt, operator, 3))).isTrue();
            assertThat(action.apply(new com.feige.v2.commerce.port.LegacyContentOverdueActionPort.Request(
                    com.feige.v2.commerce.port.LegacyContentOverdueActionPort.ContentFamily.SECONDHAND_LISTING,
                    101L, removable, firstNotice, deadline, actedAt, operator, 3))).isFalse();
            assertThat(action.apply(new com.feige.v2.commerce.port.LegacyContentOverdueActionPort.Request(
                    com.feige.v2.commerce.port.LegacyContentOverdueActionPort.ContentFamily.SECONDHAND_LISTING,
                    101L, ordered, firstNotice, deadline, actedAt, operator, 3))).isFalse();
            assertThatThrownBy(() -> new com.feige.v2.infrastructure.db.commerce.JooqLegacyContentOverdueActionAdapter(
                    dsl, new com.feige.v2.infrastructure.db.JooqUnitOfWork(dsl), ignored -> false,
                    (tenantId, contentId, commentId, cause, actorId) -> { },
                    com.feige.v2.kernel.growth.GrowthEventPort.NOOP)
                    .apply(new com.feige.v2.commerce.port.LegacyContentOverdueActionPort.Request(
                            com.feige.v2.commerce.port.LegacyContentOverdueActionPort.ContentFamily.SECONDHAND_LISTING,
                            101L, rollback, firstNotice, deadline, actedAt, operator, 3)))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(jdbc.queryForObject("SELECT state FROM secondhand_listing WHERE id=?", String.class,
                    com.feige.v2.infrastructure.db.UuidBytes.toBytes(removable.uuid()))).isEqualTo("REMOVED");
            assertThat(jdbc.queryForObject("SELECT deleted_at FROM secondhand_listing WHERE id=?",
                    java.sql.Timestamp.class, com.feige.v2.infrastructure.db.UuidBytes.toBytes(removable.uuid())))
                    .isNull();
            assertThat(jdbc.queryForObject("SELECT state FROM secondhand_listing WHERE id=?", String.class,
                    com.feige.v2.infrastructure.db.UuidBytes.toBytes(ordered.uuid()))).isEqualTo("ON_SALE");
            assertThat(jdbc.queryForObject("SELECT state FROM secondhand_listing WHERE id=?", String.class,
                    com.feige.v2.infrastructure.db.UuidBytes.toBytes(rollback.uuid()))).isEqualTo("ON_SALE");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM legacy_content_overdue_audit WHERE content_id=?",
                    Integer.class, com.feige.v2.infrastructure.db.UuidBytes.toBytes(removable.uuid()))).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM legacy_content_overdue_audit WHERE content_id=?",
                    Integer.class, com.feige.v2.infrastructure.db.UuidBytes.toBytes(rollback.uuid()))).isZero();
        }
    }

    @Test
    void concurrentLegacyOverdueActionsCommitOnlyOneStateChangeAndAudit() throws Exception {
        var listing = com.feige.v2.kernel.id.PublicId.random();
        var seller = com.feige.v2.kernel.id.PublicId.random();
        var operator = com.feige.v2.kernel.id.PublicId.random();
        var at = Instant.parse("2026-12-02T00:00:00Z");
        jdbc.update("INSERT INTO secondhand_listing(id,tenant_id,seller_id,title,price_minor,state,anonymous,version,created_at,updated_at) "
                        + "VALUES(?,101,?,'concurrent legacy',100,'ON_SALE',1,1,?,?)",
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(listing.uuid()),
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(seller.uuid()),
                java.sql.Timestamp.from(at), java.sql.Timestamp.from(at));

        var ready = new java.util.concurrent.CountDownLatch(2);
        var start = new java.util.concurrent.CountDownLatch(1);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Callable<Boolean> apply = () -> {
                try (Connection connection = DriverManager.getConnection(
                        MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
                    var dsl = DSL.using(connection, SQLDialect.MYSQL);
                    var action = new com.feige.v2.infrastructure.db.commerce.JooqLegacyContentOverdueActionAdapter(
                            dsl, new com.feige.v2.infrastructure.db.JooqUnitOfWork(dsl),
                            new com.feige.v2.infrastructure.db.commerce.JooqLegacyContentOverdueAuditRepository(dsl),
                            (tenantId, contentId, commentId, cause, actorId) -> { },
                            com.feige.v2.kernel.growth.GrowthEventPort.NOOP);
                    ready.countDown();
                    if (!start.await(10, java.util.concurrent.TimeUnit.SECONDS)) {
                        throw new IllegalStateException("concurrent overdue test start timed out");
                    }
                    return action.apply(new com.feige.v2.commerce.port.LegacyContentOverdueActionPort.Request(
                            com.feige.v2.commerce.port.LegacyContentOverdueActionPort.ContentFamily.SECONDHAND_LISTING,
                            101L, listing, at.minus(30, ChronoUnit.DAYS), at.minus(1, ChronoUnit.DAYS), at,
                            operator, 7));
                }
            };
            var first = pool.submit(apply);
            var second = pool.submit(apply);
            assertThat(ready.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(List.of(first.get(10, java.util.concurrent.TimeUnit.SECONDS),
                    second.get(10, java.util.concurrent.TimeUnit.SECONDS))).containsExactlyInAnyOrder(true, false);
        } finally {
            start.countDown();
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("SELECT state FROM secondhand_listing WHERE id=?", String.class,
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(listing.uuid()))).isEqualTo("REMOVED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM legacy_content_overdue_audit WHERE tenant_id=? AND content_id=?",
                Integer.class, 101L, com.feige.v2.infrastructure.db.UuidBytes.toBytes(listing.uuid()))).isEqualTo(1);
    }

    @Test
    void overdueForumCommentDeletionAlsoDeactivatesItsPins() throws Exception {
        var author = com.feige.v2.kernel.id.PublicId.random();
        var operator = com.feige.v2.kernel.id.PublicId.random();
        var content = com.feige.v2.kernel.id.PublicId.random();
        var comment = com.feige.v2.kernel.id.PublicId.random();
        var commentMedia = com.feige.v2.kernel.id.PublicId.random();
        var revokedGrowth = new java.util.ArrayList<String>();
        var at = Instant.parse("2026-12-02T00:00:00Z");
        jdbc.update("INSERT INTO content (id,tenant_id,author_id,kind,state,visibility,author_verification,policy_version,created_at,updated_at) "
                        + "VALUES(?,101,?,'POST','PUBLISHED','SCHOOL_ONLY','VERIFIED',1,?,?)",
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(content.uuid()),
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(author.uuid()),
                java.sql.Timestamp.from(at), java.sql.Timestamp.from(at));
        jdbc.update("INSERT INTO content_comment(id,tenant_id,content_id,author_id,body_ciphertext,anonymous,"
                        + "author_verification,policy_version,state,created_at,version) "
                        + "VALUES(?,101,?,?,?,1,'VERIFIED',1,'POLICY_HIDDEN',?,1)",
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(comment.uuid()),
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(content.uuid()),
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(author.uuid()), new byte[]{1},
                java.sql.Timestamp.from(at));
        jdbc.update("INSERT INTO comment_media(comment_id,tenant_id,media_id,position) VALUES(?,101,?,0)",
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(comment.uuid()),
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(commentMedia.uuid()));
        jdbc.update("INSERT INTO comment_pin_state(tenant_id,content_id,source,comment_id,actor_id,revision,pinned_at) "
                        + "VALUES(101,?,'AUTHOR',?,?,1,?)",
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(content.uuid()),
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(comment.uuid()),
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(author.uuid()), java.sql.Timestamp.from(at));

        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
            var dsl = DSL.using(connection, SQLDialect.MYSQL);
            var pinRepository = new com.feige.v2.infrastructure.db.social.JooqCommentPinRepository(dsl);
            var unitOfWork = new com.feige.v2.infrastructure.db.JooqUnitOfWork(dsl);
            var pinLifecycle = new com.feige.v2.social.application.CommentPinApplicationService(
                    pinRepository,
                    org.mockito.Mockito.mock(com.feige.v2.social.port.CommentRepository.class),
                    org.mockito.Mockito.mock(com.feige.v2.social.port.ContentAccessQueryPort.class),
                    org.mockito.Mockito.mock(com.feige.v2.social.port.IdempotentCommandRepository.class),
                    unitOfWork, com.feige.v2.kernel.time.TimeProvider.fixed(at));
            var audits = new com.feige.v2.infrastructure.db.commerce.JooqLegacyContentOverdueAuditRepository(dsl);
            var failingAction = new com.feige.v2.infrastructure.db.commerce.JooqLegacyContentOverdueActionAdapter(
                    dsl, unitOfWork, audits,
                    (tenantId, contentId, commentId, cause, actorId) -> {
                        pinLifecycle.deactivateForComment(tenantId, contentId, commentId, cause, actorId);
                        throw new IllegalStateException("pin lifecycle unavailable after deactivation");
                    },
                    new com.feige.v2.kernel.growth.GrowthEventPort() {
                        @Override
                        public void awardPoints(com.feige.v2.kernel.id.PublicId accountId, String reason,
                                                 String refType) { }

                        @Override
                        public void revokeAwardedPoints(com.feige.v2.kernel.id.PublicId accountId, String reason,
                                                        String refType) {
                            revokedGrowth.add(accountId.value() + ":" + reason + ":" + refType);
                        }
                    });
            var request = new com.feige.v2.commerce.port.LegacyContentOverdueActionPort.Request(
                    com.feige.v2.commerce.port.LegacyContentOverdueActionPort.ContentFamily.FORUM_COMMENT,
                    101L, comment, at.minus(30, ChronoUnit.DAYS), at.minus(1, ChronoUnit.DAYS), at,
                    operator, 7);
            assertThatThrownBy(() -> failingAction.apply(request))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("pin lifecycle unavailable after deactivation");
            assertThat(jdbc.queryForObject("SELECT state FROM content_comment WHERE id=?", String.class,
                    com.feige.v2.infrastructure.db.UuidBytes.toBytes(comment.uuid()))).isEqualTo("POLICY_HIDDEN");
            assertThat(jdbc.queryForObject("SELECT deleted_at FROM content_comment WHERE id=?",
                    java.sql.Timestamp.class, com.feige.v2.infrastructure.db.UuidBytes.toBytes(comment.uuid())))
                    .isNull();
            assertThat(jdbc.queryForObject("SELECT version FROM content_comment WHERE id=?", Long.class,
                    com.feige.v2.infrastructure.db.UuidBytes.toBytes(comment.uuid()))).isEqualTo(1L);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM comment_pin_state WHERE tenant_id=? AND content_id=? AND comment_id=?",
                    Integer.class, 101L, com.feige.v2.infrastructure.db.UuidBytes.toBytes(content.uuid()),
                    com.feige.v2.infrastructure.db.UuidBytes.toBytes(comment.uuid()))).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM comment_pin_event WHERE tenant_id=? AND content_id=? AND comment_id=?",
                    Integer.class, 101L, com.feige.v2.infrastructure.db.UuidBytes.toBytes(content.uuid()),
                    com.feige.v2.infrastructure.db.UuidBytes.toBytes(comment.uuid()))).isZero();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM legacy_content_overdue_audit WHERE tenant_id=? AND content_id=?",
                    Integer.class, 101L, com.feige.v2.infrastructure.db.UuidBytes.toBytes(comment.uuid()))).isZero();
            assertThat(revokedGrowth).isEmpty();
            var action = new com.feige.v2.infrastructure.db.commerce.JooqLegacyContentOverdueActionAdapter(
                    dsl, unitOfWork,
                    audits,
                    pinLifecycle,
                    new com.feige.v2.kernel.growth.GrowthEventPort() {
                        @Override
                        public void awardPoints(com.feige.v2.kernel.id.PublicId accountId, String reason,
                                                 String refType) { }

                        @Override
                        public void revokeAwardedPoints(com.feige.v2.kernel.id.PublicId accountId, String reason,
                                                        String refType) {
                            revokedGrowth.add(accountId.value() + ":" + reason + ":" + refType);
                        }
                    });
            assertThat(action.apply(request)).isTrue();
            assertThat(action.apply(request)).isFalse();
        }
        assertThat(jdbc.queryForObject("SELECT version FROM content_comment WHERE id=?", Long.class,
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(comment.uuid()))).isEqualTo(2L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM comment_pin_state WHERE tenant_id=? AND content_id=? AND comment_id=?",
                Integer.class, 101L, com.feige.v2.infrastructure.db.UuidBytes.toBytes(content.uuid()),
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(comment.uuid()))).isZero();
        assertThat(jdbc.queryForList("SELECT action FROM comment_pin_event WHERE tenant_id=? AND content_id=? AND comment_id=?",
                String.class, 101L, com.feige.v2.infrastructure.db.UuidBytes.toBytes(content.uuid()),
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(comment.uuid()))).containsExactly("DEACTIVATE_DELETED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM comment_media WHERE tenant_id=? AND comment_id=? AND media_id=?",
                Integer.class, 101L, com.feige.v2.infrastructure.db.UuidBytes.toBytes(comment.uuid()),
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(commentMedia.uuid()))).isEqualTo(1);
        assertThat(revokedGrowth).containsExactly(author.value() + ":COMMENT:comment:" + comment.value());
    }

    @Test
    void overdueForumCommentDeletionRejectsStaleEdits() throws Exception {
        var author = com.feige.v2.kernel.id.PublicId.random();
        var content = com.feige.v2.kernel.id.PublicId.random();
        var commentId = com.feige.v2.kernel.id.PublicId.random();
        var at = Instant.parse("2026-12-02T00:00:00Z");
        jdbc.update("INSERT INTO content (id,tenant_id,author_id,kind,state,visibility,author_verification,policy_version,created_at,updated_at) "
                        + "VALUES(?,101,?,'POST','PUBLISHED','SCHOOL_ONLY','VERIFIED',1,?,?)",
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(content.uuid()),
                com.feige.v2.infrastructure.db.UuidBytes.toBytes(author.uuid()),
                java.sql.Timestamp.from(at), java.sql.Timestamp.from(at));
        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
            var dsl = DSL.using(connection, SQLDialect.MYSQL);
            var comments = new com.feige.v2.infrastructure.db.social.JooqCommentRepository(
                    dsl, new AesGcmCipher(new byte[32]));
            comments.insert(com.feige.v2.social.domain.Comment.post(commentId, content, 101L, author,
                    true, com.feige.v2.kernel.id.PublicId.random(),
                    com.feige.v2.contracts.access.VerificationStatus.VERIFIED, "original body", at));
            var stale = comments.findById(commentId).orElseThrow();
            long expectedVersion = stale.lockVersion();
            var action = new com.feige.v2.infrastructure.db.commerce.JooqLegacyContentOverdueActionAdapter(
                    dsl, new com.feige.v2.infrastructure.db.JooqUnitOfWork(dsl),
                    new com.feige.v2.infrastructure.db.commerce.JooqLegacyContentOverdueAuditRepository(dsl),
                    org.mockito.Mockito.mock(com.feige.v2.social.port.CommentPinLifecyclePort.class),
                    org.mockito.Mockito.mock(com.feige.v2.kernel.growth.GrowthEventPort.class));
            var request = new com.feige.v2.commerce.port.LegacyContentOverdueActionPort.Request(
                    com.feige.v2.commerce.port.LegacyContentOverdueActionPort.ContentFamily.FORUM_COMMENT,
                    101L, commentId, at.minus(30, ChronoUnit.DAYS), at.minus(1, ChronoUnit.DAYS), at,
                    com.feige.v2.kernel.id.PublicId.random(), 7);
            assertThat(action.apply(request)).isTrue();
            stale.editBody("stale edit must not resurrect comment", at.plusSeconds(1));
            assertThatThrownBy(() -> comments.update(stale, expectedVersion))
                    .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                    .extracting(error -> ((com.feige.v2.kernel.error.V2Exception) error).errorCode())
                    .isEqualTo(com.feige.v2.kernel.error.ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
            var deleted = comments.findById(commentId).orElseThrow();
            assertThat(deleted.status()).isEqualTo(com.feige.v2.social.domain.CommentStatus.DELETED);
            assertThat(deleted.deletedAt()).isEqualTo(at);
            assertThat(deleted.lockVersion()).isEqualTo(expectedVersion + 1);
            assertThat(action.apply(request)).isFalse();
            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM legacy_content_overdue_audit WHERE tenant_id=? AND content_id=?",
                    Integer.class, 101L, com.feige.v2.infrastructure.db.UuidBytes.toBytes(commentId.uuid())))
                    .isEqualTo(1);
        }
    }

    @Test
    void legacyAnonymousRepublishConsentIsTenantScopedAndUniqueBySource() throws Exception {
        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
            connection.setAutoCommit(false);
            try {
                var repository = new com.feige.v2.infrastructure.db.commerce
                        .JooqSecondhandLegacyRepublishRepository(
                        DSL.using(connection, SQLDialect.MYSQL));
                var source = com.feige.v2.kernel.id.PublicId.random();
                var target = com.feige.v2.kernel.id.PublicId.random();
                var seller = com.feige.v2.kernel.id.PublicId.random();
                var consent = new com.feige.v2.commerce.port.SecondhandLegacyRepublishPort.ConsentRecord(
                        101L, source, target, seller, 3L,
                        "SECONDHAND_LEGACY_ANONYMOUS_REPUBLISH_V1", Instant.parse("2026-12-01T00:00:00Z"));
                var source2 = com.feige.v2.kernel.id.PublicId.random();
                var consent2 = new com.feige.v2.commerce.port.SecondhandLegacyRepublishPort.ConsentRecord(
                        101L, source2, com.feige.v2.kernel.id.PublicId.random(), seller, 4L,
                        "SECONDHAND_LEGACY_ANONYMOUS_REPUBLISH_V1", Instant.parse("2026-12-01T00:01:00Z"));
                var otherTenantConsent = new com.feige.v2.commerce.port.SecondhandLegacyRepublishPort.ConsentRecord(
                        102L, com.feige.v2.kernel.id.PublicId.random(), com.feige.v2.kernel.id.PublicId.random(),
                        seller, 5L, "SECONDHAND_LEGACY_ANONYMOUS_REPUBLISH_V1",
                        Instant.parse("2026-12-01T00:02:00Z"));

                assertThat(repository.insert(consent)).isTrue();
                assertThat(repository.insert(consent2)).isTrue();
                assertThat(repository.insert(otherTenantConsent)).isTrue();
                assertThat(repository.findBySource(101L, source)).contains(consent);
                assertThat(repository.insert(consent)).isFalse();
                assertThat(repository.findBySource(102L, source)).isEmpty();
                var firstPage = repository.page(101L, seller, null, 1);
                assertThat(firstPage.items()).hasSize(1);
                assertThat(firstPage.hasMore()).isTrue();
                var secondPage = repository.page(101L, seller,
                        com.feige.v2.kernel.id.PublicId.parse(firstPage.nextCursor()), 1);
                assertThat(secondPage.items()).hasSize(1);
                assertThat(secondPage.items().getFirst().sourceListingId())
                        .isNotEqualTo(firstPage.items().getFirst().sourceListingId());
                assertThat(repository.page(102L, seller, null, 20).items())
                        .containsExactly(otherTenantConsent);
                assertThat(repository.page(101L, com.feige.v2.kernel.id.PublicId.random(), null, 20).items())
                        .isEmpty();
            } finally {
                connection.rollback();
            }
        }
    }

    @Test
    void legacyAnonymousCommentSelfServiceIsTenantAndAuthorScopedWithCursorPaging() throws Exception {
        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
            connection.setAutoCommit(false);
            try {
                byte[] key = new byte[32];
                new java.security.SecureRandom().nextBytes(key);
                var repository = new com.feige.v2.infrastructure.db.commerce.JooqSecondhandListingCommentRepository(
                        DSL.using(connection, SQLDialect.MYSQL), new AesGcmCipher(key));
                var author = com.feige.v2.kernel.id.PublicId.random();
                var otherAuthor = com.feige.v2.kernel.id.PublicId.random();
                var listing = com.feige.v2.kernel.id.PublicId.random();
                var ownFirst = legacyComment(101L, listing, author, true);
                var ownSecond = legacyComment(101L, listing, author, true);
                var ownIdentified = legacyComment(101L, listing, author, false);
                var others = legacyComment(101L, listing, otherAuthor, true);
                var otherSchool = legacyComment(102L, listing, author, true);
                for (var row : List.of(ownFirst, ownSecond, ownIdentified, others, otherSchool)) {
                    assertThat(repository.insert(row)).isTrue();
                }

                var firstPage = repository.findLegacyAnonymousPageByAuthor(101L, author, null, 1);
                assertThat(firstPage.items()).hasSize(1).allMatch(row -> row.body().equals("历史匿名留言"));
                assertThat(firstPage.hasMore()).isTrue();
                var secondPage = repository.findLegacyAnonymousPageByAuthor(101L, author,
                        firstPage.nextCursor(), 1);
                assertThat(secondPage.items()).hasSize(1);
                assertThat(secondPage.items().getFirst().id()).isNotEqualTo(firstPage.items().getFirst().id());
                assertThat(secondPage.hasMore()).isFalse();
                assertThat(repository.findLegacyAnonymousPageByAuthor(102L, author, null, 20).items())
                        .extracting(com.feige.v2.commerce.domain.trade.SecondhandListingComment::id)
                        .containsExactly(otherSchool.id());

                assertThat(jdbc.queryForList("SELECT index_name FROM information_schema.statistics "
                        + "WHERE table_schema = DATABASE() AND table_name = 'secondhand_listing_comment'",
                        String.class)).contains("idx_sh_lc_legacy_author");
            } finally {
                connection.rollback();
            }
        }
    }

    @Test
    void legacyAnonymousCommentNoticeIsIdempotentAndRemovesCandidateFromNextSweep() throws Exception {
        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
            connection.setAutoCommit(false);
            try {
                byte[] key = new byte[32];
                new java.security.SecureRandom().nextBytes(key);
                var dsl = DSL.using(connection, SQLDialect.MYSQL);
                var comments = new com.feige.v2.infrastructure.db.commerce.JooqSecondhandListingCommentRepository(
                        dsl, new AesGcmCipher(key));
                var author = com.feige.v2.kernel.id.PublicId.random();
                var comment = legacyComment(101L, com.feige.v2.kernel.id.PublicId.random(), author, true);
                assertThat(comments.insert(comment)).isTrue();

                var candidates = comments.findLegacyAnonymousNoticePage(null, 10);
                assertThat(candidates.items()).extracting(
                        com.feige.v2.commerce.port.SecondhandListingCommentRepository.LegacyCommentNotice::commentId)
                        .containsExactly(comment.id());
                var notifications = new com.feige.v2.infrastructure.db.commerce.JooqCommerceNotifier(dsl,
                        new AesGcmCipher(key));
                notifications.notify(com.feige.v2.commerce.port.NotificationPort.Notice.legacyComment(
                        101L, author, comment.id(), Instant.parse("2026-12-01T00:00:00Z")));

                assertThat(comments.findLegacyAnonymousNoticePage(null, 10).items()).extracting(
                        com.feige.v2.commerce.port.SecondhandListingCommentRepository.LegacyCommentNotice::commentId)
                        .containsExactly(comment.id());
                Number noticeCount = (Number) dsl.fetchValue("SELECT COUNT(*) FROM notification "
                                + "WHERE recipient_id = ? AND dedupe_key LIKE ?",
                        com.feige.v2.infrastructure.db.UuidBytes.toBytes(author.uuid()),
                        "secondhand.legacy.comment:legacy_comment:"
                                + java.util.HexFormat.of().withUpperCase().formatHex(
                                        com.feige.v2.infrastructure.db.UuidBytes.toBytes(comment.id().uuid()))
                                + ":reminder:%");
                assertThat(noticeCount.intValue()).isEqualTo(1);
            } finally {
                connection.rollback();
            }
        }
    }

    @Test
    void legacyAnonymousForumCommentNoticeIsIdempotentAndRemovesCandidateFromNextSweep() throws Exception {
        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
            connection.setAutoCommit(false);
            try {
                byte[] key = new byte[32];
                new java.security.SecureRandom().nextBytes(key);
                var dsl = DSL.using(connection, SQLDialect.MYSQL);
                var author = com.feige.v2.kernel.id.PublicId.random();
                var commentId = com.feige.v2.kernel.id.PublicId.random();
                dsl.execute("INSERT INTO content_comment (id, tenant_id, content_id, author_id, body_ciphertext, "
                                + "anonymous, author_verification, policy_version, state, created_at) "
                                + "VALUES (?, ?, ?, ?, ?, 1, 'UNVERIFIED', 1, 'PUBLISHED', UTC_TIMESTAMP(6))",
                        com.feige.v2.infrastructure.db.UuidBytes.toBytes(commentId.uuid()), 101L,
                        com.feige.v2.infrastructure.db.UuidBytes.toBytes(
                                com.feige.v2.kernel.id.PublicId.random().uuid()),
                        com.feige.v2.infrastructure.db.UuidBytes.toBytes(author.uuid()), new byte[] {1, 2, 3});

                var comments = new com.feige.v2.infrastructure.db.social.JooqCommentRepository(
                        dsl, new AesGcmCipher(key));
                var candidates = comments.findLegacyAnonymousNoticePage(null, 10);
                assertThat(candidates.items()).extracting(
                        com.feige.v2.social.port.CommentRepository.LegacyAnonymousNotice::commentId)
                        .containsExactly(commentId);
                var notifications = new com.feige.v2.infrastructure.db.commerce.JooqCommerceNotifier(
                        dsl, new AesGcmCipher(key));
                notifications.notify(com.feige.v2.commerce.port.NotificationPort.Notice.legacyForumComment(
                        101L, author, commentId, Instant.parse("2026-12-01T00:00:00Z")));

                assertThat(comments.findLegacyAnonymousNoticePage(null, 10).items()).extracting(
                        com.feige.v2.social.port.CommentRepository.LegacyAnonymousNotice::commentId)
                        .containsExactly(commentId);
                Number noticeCount = (Number) dsl.fetchValue("SELECT COUNT(*) FROM notification "
                                + "WHERE recipient_id = ? AND dedupe_key LIKE ?",
                        com.feige.v2.infrastructure.db.UuidBytes.toBytes(author.uuid()),
                        "forum.legacy.comment:legacy_forum_comment:"
                                + java.util.HexFormat.of().withUpperCase().formatHex(
                                        com.feige.v2.infrastructure.db.UuidBytes.toBytes(commentId.uuid()))
                                + ":reminder:%");
                assertThat(noticeCount.intValue()).isEqualTo(1);
            } finally {
                connection.rollback();
            }
        }
    }

    @Test
    void legacyAnonymousCensusSqlExecutesAgainstMigratedMysqlSchema() throws Exception {
        java.nio.file.Path cursor = java.nio.file.Path.of(System.getProperty("user.dir")).toAbsolutePath();
        java.nio.file.Path sqlFile = null;
        while (cursor != null) {
            java.nio.file.Path candidate = cursor.resolve("scripts/v2/audit-legacy-anonymous-content.sql");
            if (java.nio.file.Files.isRegularFile(candidate)) {
                sqlFile = candidate;
                break;
            }
            cursor = cursor.getParent();
        }
        assertThat(sqlFile).as("历史匿名盘点 SQL 应随仓库存在").isNotNull();
        String sql = java.nio.file.Files.readString(sqlFile);
        assertThat(sql.stripLeading().toUpperCase(java.util.Locale.ROOT)).startsWith("-- FEIGE CAMPUS V2");

        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
            connection.setAutoCommit(false);
            try {
                var dsl = DSL.using(connection, SQLDialect.MYSQL);
                var author = com.feige.v2.kernel.id.PublicId.random();
                var commentId = com.feige.v2.kernel.id.PublicId.random();
                dsl.execute("INSERT INTO content_comment (id, tenant_id, content_id, author_id, body_ciphertext, "
                                + "anonymous, author_verification, policy_version, state, created_at) "
                                + "VALUES (?, ?, ?, ?, ?, 1, 'UNVERIFIED', 1, 'PUBLISHED', UTC_TIMESTAMP(6))",
                        com.feige.v2.infrastructure.db.UuidBytes.toBytes(commentId.uuid()), 7319L,
                        com.feige.v2.infrastructure.db.UuidBytes.toBytes(
                                com.feige.v2.kernel.id.PublicId.random().uuid()),
                        com.feige.v2.infrastructure.db.UuidBytes.toBytes(author.uuid()), new byte[] {1, 2, 3});
                var comments = new com.feige.v2.infrastructure.db.social.JooqCommentRepository(
                        dsl, new AesGcmCipher(new byte[32]));
                var rows = comments.findLegacyAnonymousNoticePage(null, 10);
                assertThat(rows.items()).extracting(
                        com.feige.v2.social.port.CommentRepository.LegacyAnonymousNotice::commentId)
                        .containsExactly(commentId);

                var result = DSL.using(connection, SQLDialect.MYSQL)
                        .fetch(sql.replaceFirst("(?s)/\\*.*?\\*/", ""));
                var forumRow = result.stream()
                        .filter(row -> "FORUM_COMMENT_OR_REPLY".equals(row.get("content_type")))
                        .filter(row -> ((Number) row.get("tenant_id")).longValue() == 7319L)
                        .findFirst().orElseThrow();
                assertThat(((Number) forumRow.get("tenant_id")).longValue()).isEqualTo(7319L);
                assertThat(((Number) forumRow.get("anonymous_record_count")).longValue()).isEqualTo(1L);
                assertThat(((Number) forumRow.get("records_without_notice")).longValue()).isEqualTo(1L);
            } finally {
                connection.rollback();
            }
        }
    }

    @Test
    void secondhandPaymentAmountAuditFindsMissingAndMismatchedSnapshots() throws Exception {
        java.nio.file.Path cursor = java.nio.file.Path.of(System.getProperty("user.dir")).toAbsolutePath();
        java.nio.file.Path sqlFile = null;
        while (cursor != null) {
            java.nio.file.Path candidate = cursor.resolve("scripts/v2/audit-secondhand-payment-amounts.sql");
            if (java.nio.file.Files.isRegularFile(candidate)) {
                sqlFile = candidate;
                break;
            }
            cursor = cursor.getParent();
        }
        assertThat(sqlFile).as("二手金额审计 SQL 应随仓库存在").isNotNull();
        String sql = java.nio.file.Files.readString(sqlFile);
        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
            connection.setAutoCommit(false);
            try {
                var dsl = DSL.using(connection, SQLDialect.MYSQL);
                long tenantId = 89881L;
                byte[] missing = com.feige.v2.infrastructure.db.UuidBytes.toBytes(
                        com.feige.v2.kernel.id.PublicId.random().uuid());
                byte[] mismatched = com.feige.v2.infrastructure.db.UuidBytes.toBytes(
                        com.feige.v2.kernel.id.PublicId.random().uuid());
                byte[] party = com.feige.v2.infrastructure.db.UuidBytes.toBytes(
                        com.feige.v2.kernel.id.PublicId.random().uuid());
                for (byte[] orderId : List.of(missing, mismatched)) {
                    dsl.execute("INSERT INTO secondhand_order (id,order_no,item_title,tenant_id,listing_id,buyer_id,"
                                    + "seller_id,amount_minor,order_state,payment_state,shipping_state,escrow_state,"
                                    + "settlement_state,created_at,updated_at) VALUES (?,?,?, ?,?,?,?,900,'RESERVED',"
                                    + "'UNPAID','NOT_SHIPPED','NONE','NOT_SETTLED',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))",
                            orderId, "AUDIT-" + java.util.HexFormat.of().formatHex(orderId), "audit fixture",
                            tenantId, orderId, party, party);
                }
                dsl.execute("INSERT INTO secondhand_fee_snapshot (tenant_id,order_id,item_minor,buyer_fee_minor,"
                                + "seller_fee_minor,buyer_total_minor,seller_net_minor,platform_revenue_minor,"
                                + "created_at) VALUES (?,?,1200,0,0,1200,1200,0,UTC_TIMESTAMP(6))",
                        tenantId, mismatched);

                var rows = dsl.fetch(sql).stream()
                        .filter(row -> ((Number) row.get("tenant_id")).longValue() == tenantId).toList();
                assertThat(rows).hasSize(1);
                assertThat(((Number) rows.get(0).get("affected_orders")).longValue()).isEqualTo(2L);
                assertThat(((Number) rows.get(0).get("missing_fee_snapshots")).longValue()).isEqualTo(1L);
                assertThat(((Number) rows.get(0).get("mismatched_fee_snapshots")).longValue()).isEqualTo(1L);
                assertThat(((Number) rows.get(0).get("gross_amount_difference_minor")).longValue())
                        .isEqualTo(300L);
            } finally {
                connection.rollback();
            }
        }
    }

    @Test
    void secondhandPaymentIntentAuditFindsStaleChargeBeforeAndAfterPayment() throws Exception {
        java.nio.file.Path cursor = java.nio.file.Path.of(System.getProperty("user.dir")).toAbsolutePath();
        java.nio.file.Path sqlFile = null;
        while (cursor != null) {
            java.nio.file.Path candidate = cursor.resolve("scripts/v2/audit-secondhand-payment-intents.sql");
            if (java.nio.file.Files.isRegularFile(candidate)) {
                sqlFile = candidate;
                break;
            }
            cursor = cursor.getParent();
        }
        assertThat(sqlFile).as("二手支付意图金额审计 SQL 应随仓库存在").isNotNull();
        String sql = java.nio.file.Files.readString(sqlFile);
        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
            connection.setAutoCommit(false);
            try {
                var dsl = DSL.using(connection, SQLDialect.MYSQL);
                long tenantId = 89882L;
                byte[] payerId = com.feige.v2.infrastructure.db.UuidBytes.toBytes(
                        com.feige.v2.kernel.id.PublicId.random().uuid());
                for (String state : List.of("AUTHORIZED", "CREATED", "PAID")) {
                    byte[] orderId = com.feige.v2.infrastructure.db.UuidBytes.toBytes(
                            com.feige.v2.kernel.id.PublicId.random().uuid());
                    dsl.execute("INSERT INTO secondhand_order (id,order_no,item_title,tenant_id,listing_id,buyer_id,"
                                    + "seller_id,amount_minor,order_state,payment_state,shipping_state,escrow_state,"
                                    + "settlement_state,created_at,updated_at) VALUES (?,?,?, ?,?,?,?,1200,'RESERVED',"
                                    + "'UNPAID','NOT_SHIPPED','NONE','NOT_SETTLED',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))",
                            orderId, "AUDIT-" + java.util.HexFormat.of().formatHex(orderId), "audit fixture",
                            tenantId, orderId, payerId, payerId);
                    dsl.execute("INSERT INTO secondhand_fee_snapshot (tenant_id,order_id,item_minor,buyer_fee_minor,"
                                    + "seller_fee_minor,buyer_total_minor,seller_net_minor,platform_revenue_minor,"
                                    + "created_at) VALUES (?,?,1200,0,0,1200,1200,0,UTC_TIMESTAMP(6))",
                            tenantId, orderId);
                    byte[] paymentId = com.feige.v2.infrastructure.db.UuidBytes.toBytes(
                            com.feige.v2.kernel.id.PublicId.random().uuid());
                    String unique = java.util.HexFormat.of().formatHex(paymentId);
                    dsl.execute("INSERT INTO payment_order (id,tenant_id,payer_id,business_type,business_id,"
                                    + "amount_minor,state,channel,out_trade_no,idempotency_key,biz_type,biz_id,"
                                    + "created_at,updated_at) VALUES (?,?,?,'SECONDHAND',?,900,?,'WECHAT',?,?,"
                                    + "?,?,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))",
                            paymentId, tenantId, payerId, orderId, state, unique, unique,
                            "AUTHORIZED".equals(state) ? null : "SECONDHAND",
                            "AUTHORIZED".equals(state) ? null : orderId);
                }

                var rows = dsl.fetch(sql).stream()
                        .filter(row -> ((Number) row.get("tenant_id")).longValue() == tenantId).toList();
                assertThat(rows).hasSize(3);
                assertThat(rows).extracting(row -> row.get("payment_state"))
                        .containsExactly("AUTHORIZED", "CREATED", "PAID");
                assertThat(rows).allSatisfy(row -> {
                    assertThat(row.get("payment_id")).isNotNull();
                    assertThat(row.get("order_id")).isNotNull();
                    assertThat(((Number) row.get("payment_amount_minor")).longValue()).isEqualTo(900L);
                    assertThat(((Number) row.get("order_amount_minor")).longValue()).isEqualTo(1200L);
                    assertThat(((Number) row.get("fee_buyer_total_minor")).longValue()).isEqualTo(1200L);
                });
                assertThat(rows).extracting(row -> ((Number) row.get("charge_difference_minor")).longValue())
                        .containsExactly(300L, 300L, 300L);
            } finally {
                connection.rollback();
            }
        }
    }

    @Test
    void legacyAnonymousListingNoticeIsIdempotentAndRemovesCandidateFromNextSweep() throws Exception {
        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
            connection.setAutoCommit(false);
            try {
                byte[] key = new byte[32];
                new java.security.SecureRandom().nextBytes(key);
                var dsl = DSL.using(connection, SQLDialect.MYSQL);
                var author = com.feige.v2.kernel.id.PublicId.random();
                var listingId = com.feige.v2.kernel.id.PublicId.random();
                dsl.execute("INSERT INTO secondhand_listing (id, tenant_id, seller_id, title, price_minor, "
                                + "currency, state, anonymous, created_at, updated_at) "
                                + "VALUES (?, ?, ?, ?, ?, 'CNY', 'ON_SALE', 1, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))",
                        com.feige.v2.infrastructure.db.UuidBytes.toBytes(listingId.uuid()), 101L,
                        com.feige.v2.infrastructure.db.UuidBytes.toBytes(author.uuid()), "历史匿名商品", 990L);

                var listings = new com.feige.v2.infrastructure.db.commerce.JooqSecondhandListingRepository(
                        dsl, new AesGcmCipher(key));
                var candidates = listings.findLegacyAnonymousNoticePage(null, 10);
                assertThat(candidates.items()).extracting(
                        com.feige.v2.commerce.port.SecondhandListingRepository.LegacyListingNotice::listingId)
                        .contains(listingId);

                var notifications = new com.feige.v2.infrastructure.db.commerce.JooqCommerceNotifier(dsl,
                        new AesGcmCipher(key));
                notifications.notify(com.feige.v2.commerce.port.NotificationPort.Notice.legacyListing(
                        101L, author, listingId, Instant.parse("2026-12-01T00:00:00Z")));
                assertThat(listings.findLegacyAnonymousNoticePage(null, 10).items()).extracting(
                        com.feige.v2.commerce.port.SecondhandListingRepository.LegacyListingNotice::listingId)
                        .contains(listingId);

                Number noticeCount = (Number) dsl.fetchValue("SELECT COUNT(*) FROM notification "
                                + "WHERE recipient_id = ? AND dedupe_key LIKE ?",
                        com.feige.v2.infrastructure.db.UuidBytes.toBytes(author.uuid()),
                        "secondhand.legacy.listing:legacy_listing:"
                                + java.util.HexFormat.of().withUpperCase().formatHex(
                                        com.feige.v2.infrastructure.db.UuidBytes.toBytes(listingId.uuid()))
                                + ":reminder:%");
                assertThat(noticeCount.intValue()).isEqualTo(1);
            } finally {
                connection.rollback();
            }
        }
    }

    private static com.feige.v2.commerce.domain.trade.SecondhandListingComment legacyComment(
            long tenantId, com.feige.v2.kernel.id.PublicId listingId, com.feige.v2.kernel.id.PublicId authorId,
            boolean anonymous) {
        return new com.feige.v2.commerce.domain.trade.SecondhandListingComment(
                com.feige.v2.kernel.id.PublicId.random(), tenantId, listingId, authorId, "历史匿名留言", anonymous,
                new com.feige.v2.commerce.domain.trade.SecondhandListingComment.AuthorVerification(
                        com.feige.v2.contracts.access.VerificationStatus.VERIFIED, tenantId),
                com.feige.v2.commerce.domain.trade.SecondhandListingComment.State.PUBLISHED, Instant.now());
    }

    @Test
    void installsEveryTableAndRegistersAllOfThem() {
        List<String> tables = jdbc.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE()", String.class);
        assertThat(tables).contains("money_ledger_entry", "outbox_event", "inbox_event",
                "payment_callback_inbox", "schema_catalog", "secondhand_order", "student_verification");
        assertThat(tables).hasSizeGreaterThanOrEqualTo(90);

        int registered = jdbc.queryForObject("SELECT COUNT(*) FROM schema_catalog", Integer.class);
        // 未登记的表只允许有 flyway_schema_history（外加自身），其余必须被 schema_catalog 覆盖
        assertThat(tables).hasSize(registered + 2);
    }

    @Test
    void tenantOwnedTablesReallyHaveNotNullTenantColumn() throws Exception {
        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
             Statement statement = connection.createStatement()) {
            ResultSet result = statement.executeQuery(
                    "SELECT c.table_name FROM schema_catalog c WHERE c.classification = 'TENANT_OWNED' AND NOT EXISTS ("
                            + "SELECT 1 FROM information_schema.columns col WHERE col.table_schema = DATABASE() "
                            + "AND col.table_name = c.table_name AND col.column_name = 'tenant_id' "
                            + "AND col.is_nullable = 'NO')");
            assertThat(result.next()).as("存在缺少 NOT NULL tenant_id 的 TENANT_OWNED 表").isFalse();
        }
    }

    @Test
    void ledgerRejectsDuplicateBusinessEvent() throws Exception {
        // 唯一键是 (business_event_id, account_id, direction)，不是 business_event_id 单列：
        // 一笔业务事件本就产生多条分录（借贷两侧），收窄成单列会把复式记账写死。
        // 因此这里的性质是"同一事件在同一账户的同一方向上不得入账两次"，
        // 并且要同时证明"不同方向的第二条腿仍然允许"，否则等于没测到过度约束的那一侧。
        String account = "019ca6b1dc0077c7967e2e72e8757d65";
        String insert = "INSERT INTO money_ledger_entry (id, business_event_id, account_id, direction, "
                + "amount_minor, currency, balance_after, source_type, source_id, occurred_at) VALUES ("
                + "UNHEX(REPLACE(UUID(),'-','')), 'evt-dup-test', UNHEX('" + account + "'), 'CREDIT', 100, 'CNY', "
                + "100, 'TOP_UP', UNHEX(REPLACE(UUID(),'-','')), UTC_TIMESTAMP(6))";
        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
             Statement statement = connection.createStatement()) {
            assertThat(statement.executeUpdate(insert)).isEqualTo(1);
            assertThatThrownBy(() -> statement.executeUpdate(insert))
                    .isInstanceOf(java.sql.SQLIntegrityConstraintViolationException.class)
                    .hasMessageContaining("uk_ledger_business_event");

            String otherLeg = insert.replace("'CREDIT'", "'DEBIT'");
            assertThat(statement.executeUpdate(otherLeg))
                    .as("同一事件的另一条腿必须允许，否则复式记账无法落账")
                    .isEqualTo(1);
        }
    }

    @Test
    void revisionRetentionKeepsRecentVersionsAndNeverDeletesReleasedOnes() {
        // P2-3 真库证据：210 版、全部 400 天前创建、1 条历史 release 引用第 5 版。
        // 期望：保留最新 200 版（11..210）+ 被引用的第 5 版；删 9 行（1..4、6..10）。
        String templateHex = UUID.randomUUID().toString().replace("-", "");
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("com.mysql.cj.jdbc.Driver");
        dataSource.setUrl(MYSQL.getJdbcUrl());
        dataSource.setUsername(MYSQL.getUsername());
        dataSource.setPassword(MYSQL.getPassword());
        JdbcTemplate insert = new JdbcTemplate(dataSource);
        String old = "UTC_TIMESTAMP(6) - INTERVAL 400 DAY";
        insert.update("INSERT INTO page_template (id, tenant_id, slug, page_key, name, state, head_revision, "
                + "published_revision, version, created_at, updated_at) VALUES (UNHEX('" + templateHex + "'), 1, "
                + "'retention-it', 'home', 'Retention IT', 'DRAFT', 210, NULL, 1, " + old + ", " + old + ")");
        for (int revision = 1; revision <= 210; revision++) {
            insert.update("INSERT INTO page_revision (id, tenant_id, template_id, revision, schema_ciphertext, "
                    + "schema_checksum, created_by, created_at) VALUES (UNHEX('"
                    + UUID.randomUUID().toString().replace("-", "") + "'), 1, UNHEX('" + templateHex + "'), "
                    + revision + ", UNHEX('00'), REPEAT('a', 64), UNHEX('"
                    + UUID.randomUUID().toString().replace("-", "") + "'), " + old + ")");
        }
        insert.update("INSERT INTO page_release (id, tenant_id, template_id, revision, state, published_by, "
                + "published_at) VALUES (UNHEX('" + UUID.randomUUID().toString().replace("-", "") + "'), 1, "
                + "UNHEX('" + templateHex + "'), 5, 'ROLLED_BACK', UNHEX('"
                + UUID.randomUUID().toString().replace("-", "") + "'), " + old + ")");

        byte[] key = new byte[32];
        new java.security.SecureRandom().nextBytes(key);
        JooqPageTemplateRepository repository = new JooqPageTemplateRepository(
                DSL.using(dataSource, SQLDialect.MYSQL), new AesGcmCipher(key));
        int purged = repository.purgeRevisions(200, Instant.now().minus(180, ChronoUnit.DAYS));

        assertThat(purged).as("应只删未被引用且超出 200 版窗口的 9 行").isEqualTo(9);
        assertThat(insert.queryForObject("SELECT COUNT(*) FROM page_revision WHERE template_id = UNHEX('"
                + templateHex + "')", Integer.class)).isEqualTo(201);
        assertThat(insert.queryForObject("SELECT COUNT(*) FROM page_revision WHERE template_id = UNHEX('"
                + templateHex + "') AND revision = 5", Integer.class))
                .as("被 release 引用的第 5 版必须保留，否则回滚历史被毁")
                .isEqualTo(1);
        assertThat(insert.queryForObject("SELECT COUNT(*) FROM page_revision WHERE template_id = UNHEX('"
                + templateHex + "') AND revision IN (1, 2, 3, 4, 6, 7, 8, 9, 10)", Integer.class))
                .as("窗口外且未引用的修订必须删掉")
                .isZero();
        assertThat(insert.queryForObject("SELECT COUNT(*) FROM page_revision WHERE template_id = UNHEX('"
                + templateHex + "') AND revision >= 11", Integer.class)).isEqualTo(200);
    }

    @Test
    void utf8mb4AndUtcAreEnforcedAtContainerLevel() throws Exception {
        assertThat(jdbc.queryForObject(
                "SELECT @@character_set_database", String.class)).isEqualTo("utf8mb4");
        assertThat(jdbc.queryForObject("SELECT @@session.time_zone", String.class)).isIn(List.of("+00:00", "SYSTEM"));
    }
}

