package com.feige.v2.bootstrap.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.feige.v2.contracts.access.ActionRequest;
import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.SchoolUserSanctionService;
import com.feige.v2.identity.domain.SchoolUserSanction;
import com.feige.v2.identity.port.SchoolUserSanctionNoticeRepository;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.identity.JooqSchoolUserSanctionNoticeRepository;
import com.feige.v2.infrastructure.db.identity.JooqSchoolUserSanctionRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.testutil.V2TestSchemas;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@org.junit.jupiter.api.Tag("integration")
@Testcontainers
class SchoolUserSanctionPersistenceIT {

    @Container static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();
    private static final Instant NOW = Instant.parse("2026-11-30T06:00:00Z");
    private static final byte[] KEY = new byte[32];

    @Test
    void migrationSupportsOverlapTargetedCasAppealEncryptedEvidenceAndDurableNotice() throws Exception {
        var source = V2TestSchemas.dataSource(MYSQL);
        Flyway.configure().dataSource(source).locations("classpath:db/migration").target("204").load().migrate();
        V2TestSchemas.migrate(source);
        var db = V2TestSchemas.transactionalDsl(source);
        var jdbc = new JdbcTemplate(source);
        var cipher = new AesGcmCipher(KEY);
        var store = new JooqSchoolUserSanctionRepository(db, cipher);
        var notices = new JooqSchoolUserSanctionNoticeRepository(db, cipher);
        var subject = PublicId.random();
        var operator = PublicId.random();
        jdbc.update("INSERT INTO school(id,aggregate_id,code,name,status,student_verification_enabled,access_policy_mode,policy_version,created_at,updated_at)"
                + " VALUES (991,UNHEX(REPLACE(?,'-','')),'sanction-it-991','Sanction IT','ACTIVE',1,'OFF',1,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))",
                PublicId.random().value());
        jdbc.update("INSERT INTO school(id,aggregate_id,code,name,status,student_verification_enabled,access_policy_mode,policy_version,created_at,updated_at)"
                + " VALUES (992,UNHEX(REPLACE(?,'-','')),'sanction-it-992','Sanction IT Other School','ACTIVE',1,'OFF',1,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))",
                PublicId.random().value());
        jdbc.update("INSERT INTO account(id,home_school_id,status,display_name,tenant_version,created_at,updated_at)"
                + " VALUES (UUID_TO_BIN(?),991,'ACTIVE','Sanction Subject',1,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))", subject.value());
        jdbc.update("INSERT INTO tenant_membership(id,tenant_id,account_id,role,granted_at,version,tenant_version,status,platform_wide)"
                + " VALUES (UUID_TO_BIN(?),991,UUID_TO_BIN(?),'STUDENT',UTC_TIMESTAMP(6),1,1,'ACTIVE',0)",
                PublicId.random().value(), subject.value());
        jdbc.update("INSERT INTO tenant_membership(id,tenant_id,account_id,role,granted_at,version,tenant_version,status,platform_wide)"
                + " VALUES (UUID_TO_BIN(?),992,UUID_TO_BIN(?),'STUDENT',UTC_TIMESTAMP(6),1,1,'ACTIVE',0)",
                PublicId.random().value(), subject.value());
        jdbc.update("INSERT INTO account(id,home_school_id,status,display_name,tenant_version,created_at,updated_at)"
                + " VALUES (UUID_TO_BIN(?),991,'ACTIVE','Sanction Operator',1,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))", operator.value());
        jdbc.update("INSERT INTO tenant_membership(id,tenant_id,account_id,role,granted_at,version,tenant_version,status,platform_wide)"
                + " VALUES (UUID_TO_BIN(?),991,UUID_TO_BIN(?),'SCHOOL_ADMIN',UTC_TIMESTAMP(6),1,1,'ACTIVE',0)",
                PublicId.random().value(), operator.value());

        var one = sanction(subject, operator, "校级处分证据一", NOW.plusSeconds(60),
                Set.of(BusinessAction.FORUM_POST_NORMAL));
        var two = sanction(subject, operator, "校级处分证据二", NOW.plusSeconds(600),
                Set.of(BusinessAction.FORUM_POST_NORMAL, BusinessAction.DM_MESSAGE_SEND));
        var three = sanction(subject, operator, "校级处分证据三", NOW.plusSeconds(1200),
                Set.of(BusinessAction.DM_MESSAGE_SEND));
        var tx = new JooqUnitOfWork(db);
        tx.inTransaction(() -> {
            store.lockDirectorySubject(991, subject, "ADMIN_USER_DIRECTORY", subject.value(), "SUBJECT");
            store.create(one, "create-it-001", "digest-create-001", "ADMIN_USER_DIRECTORY", subject.value(), "SUBJECT");
            store.create(two, "create-it-002", "digest-create-002", "ADMIN_USER_DIRECTORY", subject.value(), "SUBJECT");
            return null;
        });

        assertThat(store.effectiveActions(991, subject, NOW)).containsExactlyInAnyOrder(
                BusinessAction.FORUM_POST_NORMAL, BusinessAction.DM_MESSAGE_SEND);
        assertThat(store.effectiveActions(992, subject, NOW)).as("处分按学校隔离，同一账号切到 992 不继承 991 限制").isEmpty();
        var requestActor = ActiveTenant.of(991, subject);
        var restriction = new SchoolUserSanctionService(store, () -> NOW).forRequestScope(requestActor);
        assertThat(restriction.denied(new ActionRequest(requestActor, BusinessAction.OWNER_SECURITY, null, null)))
                .as("校级个人处分期间本人账户安全服务仍可用").isFalse();
        assertThat(store.page(991, subject, null, 1, null)).singleElement().satisfies(row -> {
            assertThat(row.id()).isEqualTo(two.id());
            assertThat(row.actions()).isEqualTo(two.actions());
        });
        assertThat(store.page(991, subject, two.id(), 1, NOW)).extracting(SchoolUserSanction::id).containsExactly(one.id());
        assertThat(store.page(991, subject, one.id(), 1, NOW)).isEmpty();
        assertThat(store.page(991, subject, null, 1, NOW.minusSeconds(2))).isEmpty();
        assertThatThrownBy(() -> store.page(991, operator, two.id(), 1, NOW)).hasMessageContaining("cursor");
        assertThatThrownBy(() -> store.page(992, subject, two.id(), 1, NOW)).hasMessageContaining("cursor");
        assertThat(store.countOverlaps(991, subject, NOW, null))
                .containsEntry(BusinessAction.FORUM_POST_NORMAL, 2)
                .containsEntry(BusinessAction.DM_MESSAGE_SEND, 1);
        assertThat(store.countOverlaps(991, subject, two.endsAt(), null)).isEmpty();
        assertThat(store.find(991, one.id()).orElseThrow().internalEvidence()).isEqualTo("校级处分证据一");
        byte[] raw = jdbc.queryForObject("SELECT internal_evidence_ciphertext FROM school_user_sanction WHERE id=UUID_TO_BIN(?)",
                byte[].class, one.id().value());
        assertThat(new String(raw, java.nio.charset.StandardCharsets.UTF_8)).doesNotContain("校级处分证据一");
        assertThat(notices.pending(10)).hasSize(2);

        tx.inTransaction(() -> {
            store.revoke(991, one.id(), operator, 1, NOW, "解除理由", "解除证据", "case-revoke-1",
                    "revoke-it-001", "digest-revoke-001", "ADMIN_USER_DIRECTORY", subject.value(), "SUBJECT");
            store.createAppeal(991, subject, two.id(), "本人申诉内容", NOW, "appeal-it-001", "digest-appeal-001");
            store.create(three, "create-it-003", "digest-create-003", "ADMIN_USER_DIRECTORY", subject.value(), "SUBJECT");
            store.createAppeal(991, subject, three.id(), "本人申诉另一项处分", NOW, "appeal-it-002", "digest-appeal-002");
            return null;
        });
        var appeal = store.appeals(991, "OPEN", null, 10).stream()
                .filter(row -> row.sanctionId().equals(two.id())).findFirst().orElseThrow();
        store.decideAppeal(991, appeal.appealId(), operator, appeal.appealVersion(),
                appeal.sanctionVersion(), false, "申诉未通过，处分继续生效", NOW.plusSeconds(1),
                "appeal-decision-it-001", "digest-appeal-decision-001");
        var appealNotice = notices.pending(10).stream()
                .filter(notice -> notice.operation().equals("APPEAL_REJECTED"))
                .findFirst().orElseThrow();
        assertThat(appealNotice.appealStatus()).isEqualTo("REJECTED");
        assertThat(appealNotice.reviewReason()).isEqualTo("申诉未通过，处分继续生效");
        assertThat(appealNotice.publicReason()).isEqualTo("禁止发布普通帖");
        assertThat(appealNotice.actionKeys()).containsExactly("dm.message.send", "forum.post.normal");
        byte[] appealPayloadCiphertext = jdbc.queryForObject(
                "SELECT payload_ciphertext FROM school_user_sanction_notice_outbox WHERE id=UUID_TO_BIN(?)",
                byte[].class, appealNotice.id().value());
        assertThat(new String(appealPayloadCiphertext, java.nio.charset.StandardCharsets.UTF_8))
                .doesNotContain("申诉未通过，处分继续生效");
        var upholdAppeal = store.appeals(991, "OPEN", null, 10).stream()
                .filter(row -> row.sanctionId().equals(three.id())).findFirst().orElseThrow();
        store.decideAppeal(991, upholdAppeal.appealId(), operator, upholdAppeal.appealVersion(),
                upholdAppeal.sanctionVersion(), true, "核实后采纳申诉并解除该处分", NOW.plusSeconds(2),
                "appeal-decision-it-002", "digest-appeal-decision-002");
        var upheldNotice = notices.pending(10).stream()
                .filter(notice -> notice.operation().equals("APPEAL_UPHELD"))
                .findFirst().orElseThrow();
        assertThat(upheldNotice.appealStatus()).isEqualTo("UPHELD");
        assertThat(upheldNotice.reviewReason()).isEqualTo("核实后采纳申诉并解除该处分");
        assertThat(store.find(991, three.id()).orElseThrow().revokedAt()).isEqualTo(NOW.plusSeconds(2));
        assertThat(store.find(991, two.id()).orElseThrow().revokedAt()).isNull();
        assertThat(store.effectiveActions(991, subject, NOW)).containsExactlyInAnyOrder(
                BusinessAction.FORUM_POST_NORMAL, BusinessAction.DM_MESSAGE_SEND);
        assertThat(store.countOverlaps(991, subject, NOW, null)).containsEntry(BusinessAction.FORUM_POST_NORMAL, 1);
        assertThat(store.find(991, one.id()).orElseThrow().version()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM school_user_sanction_appeal WHERE tenant_id=991", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM school_user_sanction_decision WHERE tenant_id=991", Integer.class)).isEqualTo(6);
        tx.inTransaction(() -> {
            store.createAppeal(991, subject, one.id(), "经办人有权查看的申诉", NOW.plusSeconds(3),
                    "appeal-it-003", "digest-appeal-003");
            return null;
        });
        var operatorAppeals = store.appeals(991, "OPEN", null, 1,
                Set.of(BusinessAction.FORUM_POST_NORMAL.key));
        assertThat(operatorAppeals).hasSize(1);
        assertThat(operatorAppeals.getFirst().sanctionId()).isEqualTo(one.id());
        var overdue = new SchoolUserSanction(PublicId.random(), 991, subject, Set.of(BusinessAction.FORUM_POST_NORMAL),
                NOW.minusSeconds(3600), NOW.minusSeconds(1800), "到期公开理由", "到期证据",
                "case-expiry", operator, 1, NOW.minusSeconds(3600), null);
        tx.inTransaction(() -> {
            store.create(overdue, "create-expiry", "digest-expiry", "ADMIN_USER_DIRECTORY", subject.value(), "SUBJECT");
            return null;
        });
        assertThat(notices.pending(10)).filteredOn(notice -> notice.sanctionId().equals(overdue.id()))
                .extracting(SchoolUserSanctionNoticeRepository.Notice::operation).containsExactly("CREATED");
        assertThat(notices.materializeExpired(NOW, 10)).isEqualTo(1);
        assertThat(notices.materializeExpired(NOW.plusSeconds(1), 10)).isZero();
        assertThat(notices.pending(10)).filteredOn(notice -> notice.sanctionId().equals(overdue.id()))
                .extracting(SchoolUserSanctionNoticeRepository.Notice::operation).containsExactly("CREATED", "EXPIRED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM school_user_sanction_notice_outbox WHERE tenant_id=991", Integer.class)).isEqualTo(8);

        PublicId overdueNotice = notices.pending(20).stream()
                .filter(notice -> notice.sanctionId().equals(overdue.id()))
                .filter(notice -> notice.operation().equals("CREATED"))
                .findFirst().orElseThrow().id();
        jdbc.update("UPDATE school_user_sanction_notice_outbox SET payload_ciphertext=? WHERE id=UUID_TO_BIN(?)",
                new byte[] {1, 2, 3}, overdueNotice.value());
        var decodedAfterCorruption = notices.pending(20);
        assertThat(decodedAfterCorruption).hasSize(8);
        assertThat(decodedAfterCorruption.stream().filter(notice -> notice.id().equals(overdueNotice))
                .findFirst().orElseThrow().operation()).isEqualTo("CORRUPT_PAYLOAD");
        notices.failed(overdueNotice, "CORRUPT_PAYLOAD", NOW);
        assertThat(jdbc.queryForObject("SELECT last_error FROM school_user_sanction_notice_outbox "
                + "WHERE id=UUID_TO_BIN(?)", String.class, overdueNotice.value())).isEqualTo("CORRUPT_PAYLOAD");
        assertThat(jdbc.queryForObject("SELECT attempts FROM school_user_sanction_notice_outbox "
                + "WHERE id=UUID_TO_BIN(?)", Integer.class, overdueNotice.value())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT retry_at>created_at FROM school_user_sanction_notice_outbox "
                + "WHERE id=UUID_TO_BIN(?)", Boolean.class, overdueNotice.value())).isTrue();
        assertThatThrownBy(() -> store.revoke(991, two.id(), operator, 9, NOW, "过时解除", "证据", "case-2",
                "revoke-it-002", "digest-revoke-002", "ADMIN_USER_DIRECTORY", subject.value(), "SUBJECT"))
                .hasMessageContaining("版本已变化");
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var left = pool.submit(() -> raceRevoke(source, two.id(), operator, subject, "race-revoke-1", start));
            var right = pool.submit(() -> raceRevoke(source, two.id(), operator, subject, "race-revoke-2", start));
            start.countDown();
            var outcomes = java.util.List.of(left.get(), right.get());
            assertThat(outcomes.stream().filter(Boolean::booleanValue)).hasSize(1);
            assertThat(outcomes.stream().filter(value -> !value)).hasSize(1);
        } catch (Exception failure) {
            throw new AssertionError("并发解除应恰好一个CAS获胜", failure);
        }
        runMigrationScript(source, "db/migration/rollback/U209__school_sanction_expiry_notice.sql");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() "
                + "AND table_name='school_user_sanction' AND column_name='expiry_notice_at'", Integer.class)).isZero();
        runMigrationScript(source, "db/migration/V209__school_sanction_expiry_notice.sql");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() "
                + "AND table_name='school_user_sanction' AND column_name='expiry_notice_at'", Integer.class)).isOne();
        runMigrationScript(source, "db/migration/rollback/U203__school_user_sanctions.sql");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM schema_catalog WHERE created_by_migration='V203__school_user_sanctions.sql'", Integer.class))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name LIKE 'school_user_sanction%'", Integer.class))
                .isZero();
        runMigrationScript(source, "db/migration/V203__school_user_sanctions.sql");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM schema_catalog WHERE created_by_migration='V203__school_user_sanctions.sql'", Integer.class))
                .isEqualTo(6);
    }

    private static SchoolUserSanction sanction(PublicId subject, PublicId operator, String evidence, Instant endsAt,
            Set<BusinessAction> actions) {
        return new SchoolUserSanction(PublicId.random(), 991, subject,
                actions, NOW.minusSeconds(1), endsAt,
                "禁止发布普通帖", evidence, "case-11d-991", operator, 1, NOW, null);
    }

    private static void runMigrationScript(javax.sql.DataSource source, String resource) {
        try (var connection = source.getConnection();
             var input = SchoolUserSanctionPersistenceIT.class.getClassLoader().getResourceAsStream(resource)) {
            if (input == null) throw new IllegalStateException("Missing migration script " + resource);
            org.springframework.jdbc.datasource.init.ScriptUtils.executeSqlScript(connection,
                    new org.springframework.core.io.ByteArrayResource(input.readAllBytes()));
        } catch (java.io.IOException | java.sql.SQLException failure) {
            throw new IllegalStateException("Could not run migration script " + resource, failure);
        }
    }

    private static boolean raceRevoke(javax.sql.DataSource source, PublicId sanctionId, PublicId operator,
            PublicId subject, String key, CountDownLatch start) throws InterruptedException {
        start.await();
        var repository = new JooqSchoolUserSanctionRepository(V2TestSchemas.transactionalDsl(source), new AesGcmCipher(KEY));
        try {
            repository.revoke(991, sanctionId, operator, 1, NOW.plusSeconds(1), "并发解除理由", "并发解除证据",
                    "case-race", key, "digest-" + key, "ADMIN_USER_DIRECTORY", subject.value(), "SUBJECT");
            return true;
        } catch (RuntimeException conflict) {
            return false;
        }
    }
}
