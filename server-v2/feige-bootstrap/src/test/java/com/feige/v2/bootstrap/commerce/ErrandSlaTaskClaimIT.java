package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.commerce.application.ErrandSlaTaskService.Handling;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import com.feige.v2.commerce.domain.errand.ErrandSlaLayer;
import com.feige.v2.commerce.domain.errand.ErrandSlaTaskKind;
import com.feige.v2.commerce.port.ErrandSlaTaskRepository.SlaTaskRow;
import com.feige.v2.commerce.port.ErrandSlaTaskRepository.SlaTaskStatus;
import com.feige.v2.infrastructure.db.commerce.JooqErrandSlaTaskRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.testutil.V2TestSchemas;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Tag("integration")
@Testcontainers
class ErrandSlaTaskClaimIT {
    @Container
    static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    @Test
    void concurrentReopenKeepsClosedHistoryAndMigrationRollsBackWithoutDataLoss() throws Exception {
        var source = (com.zaxxer.hikari.HikariDataSource) V2TestSchemas.pooledDataSource(MYSQL);
        try (source) {
            V2TestSchemas.migrate(source);
            var dsl = V2TestSchemas.transactionalDsl(source);
            var repository = new JooqErrandSlaTaskRepository(dsl);
            var service = new com.feige.v2.commerce.application.ErrandSlaTaskService(repository,
                    new com.feige.v2.infrastructure.db.commerce.JooqErrandRiskAppealRepository(dsl),
                    com.feige.v2.kernel.time.TimeProvider.system(),
                    new com.feige.v2.infrastructure.db.JooqUnitOfWork(dsl));
            var order = PublicId.random();
            var admin = PublicId.random();
            var deadline = Instant.parse("2026-10-01T00:00:00.123456Z");
            var first = service.openTask(9142, order, ErrandSlaTaskKind.CUSTOM, ErrandSlaLayer.WARN,
                    deadline, admin, admin).task();
            var closed = service.close(9142, first.id(), "contacted rider", admin);
            var start = new java.util.concurrent.CyclicBarrier(2);
            java.util.concurrent.Callable<com.feige.v2.commerce.application.ErrandSlaTaskService.Opened> reopen = () -> {
                start.await(10, java.util.concurrent.TimeUnit.SECONDS);
                return service.openTask(9142, order, ErrandSlaTaskKind.CUSTOM, ErrandSlaLayer.WARN,
                        deadline, null, admin);
            };
            try (var workers = java.util.concurrent.Executors.newFixedThreadPool(2)) {
                var left = workers.submit(reopen);
                var right = workers.submit(reopen);
                var a = left.get(20, java.util.concurrent.TimeUnit.SECONDS);
                var b = right.get(20, java.util.concurrent.TimeUnit.SECONDS);
                assertThat(a.task().id()).isEqualTo(b.task().id()).isNotEqualTo(first.id());
                assertThat(a.deduped()).isNotEqualTo(b.deduped());
                var taskId = a.task().id();
                var other = PublicId.random();
                java.util.function.Function<PublicId, java.util.concurrent.Callable<Boolean>> claim = actor -> () -> {
                    start.await(10, java.util.concurrent.TimeUnit.SECONDS);
                    try {
                        service.handle(9142, taskId, actor, 1, Handling.CLAIM, "accepting", null, null);
                        return true;
                    } catch (com.feige.v2.kernel.error.V2Exception conflict) {
                        assertThat(conflict.errorCode()).isEqualTo(com.feige.v2.kernel.error.ErrorCode.CONFLICT);
                        return false;
                    }
                };
                var firstClaim = workers.submit(claim.apply(admin));
                var secondClaim = workers.submit(claim.apply(other));
                assertThat(firstClaim.get(20, java.util.concurrent.TimeUnit.SECONDS))
                        .isNotEqualTo(secondClaim.get(20, java.util.concurrent.TimeUnit.SECONDS));
                var claimed = repository.find(9142, taskId).orElseThrow();
                var target = claimed.owner().equals(admin) ? other : admin;
                assertThat(claimed.firstRespondedAt()).isNotNull();
                assertThat(claimed.rowVersion()).isEqualTo(2);
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.handle(9142, taskId, claimed.owner(),
                        1, Handling.TRANSFER, "handover", target, null)).isInstanceOfSatisfying(
                        com.feige.v2.kernel.error.V2Exception.class, failure -> assertThat(failure.errorCode())
                                .isEqualTo(com.feige.v2.kernel.error.ErrorCode.CONFLICT));
                service.handle(9142, taskId, claimed.owner(), 2, Handling.TRANSFER, "handover", target, null);
                var nextCheck = Instant.parse("2036-01-01T00:00:00Z");
                service.handle(9142, taskId, target, 3, Handling.FOLLOW_UP, "call back", null, nextCheck);
                var followed = repository.find(9142, taskId).orElseThrow();
                assertThat(followed.firstRespondedAt()).isEqualTo(claimed.firstRespondedAt());
                assertThat(followed.owner()).isEqualTo(target);
                assertThat(followed.nextFollowUpAt()).isEqualTo(nextCheck);
                assertThat(followed.dueAt()).isEqualTo(deadline);
            }
            var history = repository.find(9142, first.id()).orElseThrow();
            var latest = repository.history(history, null, 1);
            assertThat(latest.hasMore()).isTrue();
            assertThat(repository.history(history, PublicId.parse(latest.nextCursor()), 1).items()).containsExactly(history);
            assertThat(history.result()).isEqualTo(closed.result());
            assertThat(history.owner()).isEqualTo(admin);
            assertThat(history.rowVersion()).isEqualTo(closed.rowVersion());
            assertThat(history.dueAt()).isEqualTo(deadline);
            var jdbc = new org.springframework.jdbc.core.JdbcTemplate(source);
            String rollback = resourceSql("rollback/U200__errand_sla_task_rounds.sql");
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> executeDdl(jdbc, rollback))
                    .isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM errand_sla_task WHERE tenant_id=9142", Integer.class))
                    .isEqualTo(2);
            jdbc.execute("CREATE TABLE sla_single_round LIKE errand_sla_task");
            String columns = "id,tenant_id,order_id,kind,layer,owner,due_at,status,result,created_by,created_at,updated_at,row_version,first_responded_at,next_follow_up_at";
            jdbc.execute("INSERT INTO sla_single_round (" + columns + ") SELECT " + columns
                    + " FROM errand_sla_task WHERE tenant_id=9142 AND status='OPEN'");
            var before = jdbc.queryForMap("SELECT * FROM sla_single_round");
            var indexes = jdbc.queryForList("SHOW INDEX FROM sla_single_round");
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> executeDdl(jdbc,
                    rollback.replace("errand_sla_task", "sla_single_round")))
                    .isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThat(jdbc.queryForMap("SELECT * FROM sla_single_round")).usingRecursiveComparison().isEqualTo(before);
            assertThat(jdbc.queryForList("SHOW INDEX FROM sla_single_round")).isEqualTo(indexes);
            jdbc.execute("CREATE TABLE sla_legacy_round LIKE errand_sla_task");
            jdbc.execute("INSERT INTO sla_legacy_round (" + columns + ") SELECT " + columns
                    + " FROM errand_sla_task WHERE tenant_id=9142 AND status='DONE'");
            var legacy = jdbc.queryForMap("SELECT * FROM sla_legacy_round");
            executeDdl(jdbc, rollback.replace("errand_sla_task", "sla_legacy_round"));
            executeDdl(jdbc, resourceSql("V200__errand_sla_task_rounds.sql").replace("errand_sla_task", "sla_legacy_round"));
            assertThat(jdbc.queryForMap("SELECT * FROM sla_legacy_round")).usingRecursiveComparison().isEqualTo(legacy);
            assertThat(repository.find(9142, first.id())).contains(history);
        }
    }

    private static void executeDdl(org.springframework.jdbc.core.JdbcTemplate jdbc, String ddl) {
        for (String statement : ddl.split(";")) if (!statement.isBlank()) jdbc.execute(statement);
    }

    private static String resourceSql(String filename) throws Exception {
        try (var stream = ErrandSlaTaskClaimIT.class.getResourceAsStream("/db/migration/" + filename)) {
            return new String(java.util.Objects.requireNonNull(stream).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    @Test
    void pageAndRescueSummaryEachUseOneStatementAtTwentyAndOneHundred() {
        var source = V2TestSchemas.dataSource(MYSQL);
        V2TestSchemas.migrate(source);
        var dsl = DSL.using(source, SQLDialect.MYSQL);
        var count = new java.util.concurrent.atomic.AtomicInteger();
        dsl.configuration().set(new org.jooq.impl.DefaultExecuteListenerProvider(new org.jooq.impl.DefaultExecuteListener() {
            @Override public void executeStart(org.jooq.ExecuteContext context) { count.incrementAndGet(); }
        }));
        var repository = new JooqErrandSlaTaskRepository(dsl);
        var now = Instant.parse("2026-10-01T00:00:00Z");
        var owner = PublicId.random();
        for (int index = 0; index < 101; index++) {
            assertThat(repository.insert(new SlaTaskRow(PublicId.random(), 9166, PublicId.random(), ErrandSlaTaskKind.CUSTOM,
                    ErrandSlaLayer.WARN, owner, now, SlaTaskStatus.OPEN, null, owner, now, now, 1))).isTrue();
        }
        for (int size : List.of(20, 100)) {
            count.set(0);
            var page = repository.page(9166, null, null, null, null, size);
            assertThat(page.items()).hasSize(size);
            assertThat(count.get()).isOne();
            var rows = repository.openForOrders(9166, page.items().stream().map(SlaTaskRow::orderId).toList());
            assertThat(rows).hasSize(size);
            assertThat(count.get()).isEqualTo(2);
        }
    }

    @Test
    void httpTransferRejectsOtherSchoolStudentAndUnknownAccountWithoutChangingOwner() throws Exception {
        var source = V2TestSchemas.dataSource(MYSQL);
        V2TestSchemas.migrate(source);
        var jdbc = new org.springframework.jdbc.core.JdbcTemplate(source);
        var dsl = V2TestSchemas.transactionalDsl(source);
        var repo = new JooqErrandSlaTaskRepository(dsl);
        var clock = com.feige.v2.kernel.time.TimeProvider.system();
        var work = new com.feige.v2.infrastructure.db.JooqUnitOfWork(dsl);
        var tasks = new com.feige.v2.commerce.application.ErrandSlaTaskService(repo,
                new com.feige.v2.infrastructure.db.commerce.JooqErrandRiskAppealRepository(dsl), clock, work);
        var accounts = new com.feige.v2.infrastructure.db.identity.JooqAccountRepository(dsl,
                org.mockito.Mockito.mock(com.feige.v2.infrastructure.security.AesGcmCipher.class));
        var memberships = new com.feige.v2.infrastructure.db.identity.JooqTenantMembershipRepository(dsl);
        var actor = PublicId.random();
        var order = PublicId.random();
        var foreign = PublicId.random();
        var student = PublicId.random();
        var now = clock.now();
        for (var id : List.of(foreign, student)) {
            long school = id.equals(foreign) ? 9134L : 9133L;
            var credential = PublicId.random();
            accounts.insert(com.feige.v2.identity.domain.Account.register(id, credential, school, "target", now));
            jdbc.update("INSERT INTO credential(account_id,id,kind,digest,rotated_at,identifier_ciphertext,identifier_hmac) "
                    + "VALUES(?,?,'PASSWORD',X'01',UTC_TIMESTAMP(6),X'01',?)",
                    com.feige.v2.infrastructure.db.UuidBytes.toBytes(id.uuid()),
                    com.feige.v2.infrastructure.db.UuidBytes.toBytes(credential.uuid()), id.value());
            memberships.insert(com.feige.v2.identity.domain.TenantMembership.grant(PublicId.random(), id, school,
                    id.equals(foreign) ? com.feige.v2.contracts.tenant.ActorRole.SCHOOL_ADMIN :
                            com.feige.v2.contracts.tenant.ActorRole.STUDENT, actor, now));
        }
        var task = tasks.openTask(9133L, order, ErrandSlaTaskKind.CUSTOM, ErrandSlaLayer.WARN, null, actor, actor).task();
        var audit = new com.feige.v2.platform.operation.AdminAuditService(
                new com.feige.v2.infrastructure.db.platform.JooqOperationAuditGateway(dsl,
                        new com.feige.v2.infrastructure.security.AesGcmCipher(new byte[32])), clock);
        var trail = org.mockito.Mockito.mock(com.feige.v2.identity.port.AuditTrailPort.class);
        var permissions = new com.feige.v2.identity.application.AdminPermissionService(
                new com.feige.v2.infrastructure.db.identity.JooqAdminRoleRepository(dsl), accounts, trail, clock, work);
        var controller = new com.feige.v2.web.rest.admin.V2AdminErrandRiskController(
                org.mockito.Mockito.mock(com.feige.v2.commerce.application.ErrandApplicationService.class), tasks, audit,
                org.mockito.Mockito.mock(com.feige.v2.web.rest.admin.ErrandFundsGuard.class), permissions, work);
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller)
                .addInterceptors(new com.feige.v2.web.security.AdminPermissionInterceptor(permissions, trail, clock))
                .setControllerAdvice(new com.feige.v2.web.error.RestErrorHandler())
                .setMessageConverters(new org.springframework.http.converter.json.JacksonJsonHttpMessageConverter(
                        tools.jackson.databind.json.JsonMapper.builder().addModule(new com.feige.v2.web.config.V2ValueJsonModule()).build()))
                .build();
        var security = org.springframework.security.core.context.SecurityContextHolder.getContext();
        security.setAuthentication(new com.feige.v2.web.security.V2Principal(new com.feige.v2.contracts.tenant.ActiveTenant(
                actor, 9133L, 9133L, com.feige.v2.contracts.tenant.ActorRole.SCHOOL_ADMIN, 1L, java.util.Set.of()),
                org.mockito.Mockito.mock(com.feige.v2.identity.domain.TokenClaims.class)));
        try {
            for (var target : List.of(student, foreign, PublicId.random())) {
                mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                                "/api/v2/admin/errand/sla-tasks/{id}/transfer", task.id().value())
                        .contentType("application/json").header("Idempotency-Key", "transfer-denied")
                        .content("{\"expectedVersion\":1,\"reason\":\"handover\",\"targetOwner\":\"" + target.value() + "\"}"))
                        .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
            }
            assertThat(repo.find(9133L, task.id()).orElseThrow().rowVersion()).isOne();
            var free = tasks.openTask(9133L, PublicId.random(), ErrandSlaTaskKind.CUSTOM, ErrandSlaLayer.WARN, null, null, actor).task();
            jdbc.execute("ALTER TABLE operation_audit ADD CONSTRAINT fail_sla_audit CHECK (action <> 'SLA_TASK_CLAIM')");
            try {
                mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                                "/api/v2/admin/errand/sla-tasks/{id}/claim", free.id().value())
                        .contentType("application/json").header("Idempotency-Key", "audit-fault")
                        .content("{\"expectedVersion\":1,\"reason\":\"accepting\"}"))
                        .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().is5xxServerError());
                var rolledBack = repo.find(9133L, free.id()).orElseThrow();
                assertThat(rolledBack.owner()).isNull();
                assertThat(rolledBack.firstRespondedAt()).isNull();
                assertThat(rolledBack.rowVersion()).isEqualTo(1);
            } finally { jdbc.execute("ALTER TABLE operation_audit DROP CHECK fail_sla_audit"); }
            var role = PublicId.random().value();
            jdbc.update("INSERT INTO admin_role(id,tenant_id,name,created_by,created_at,updated_at) VALUES(UUID_TO_BIN(?),9133,'dispatch',UUID_TO_BIN(?),NOW(),NOW())", role, actor.value());
            jdbc.update("INSERT INTO admin_role_permission VALUES(UUID_TO_BIN(?),'errand.orders')", role);
            jdbc.update("INSERT INTO admin_account_role VALUES(UUID_TO_BIN(?),9133,UUID_TO_BIN(?),UUID_TO_BIN(?),UUID_TO_BIN(?),NOW())", PublicId.random().value(), student.value(), role, actor.value());
            
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                            "/api/v2/admin/errand/sla-tasks/{id}/transfer", task.id().value())
                    .contentType("application/json").header("Idempotency-Key", "custom-transfer")
                    .content("{\"expectedVersion\":1,\"reason\":\"handover\",\"targetOwner\":\"" + student.value() + "\"}"))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
            assertThat(repo.find(9133L, task.id()).orElseThrow().owner()).isEqualTo(student);
            for (int index = 0; index < 101; index++) {
                var member = PublicId.random();
                accounts.insert(com.feige.v2.identity.domain.Account.register(member, PublicId.random(), 9133L, "dispatch" + index, now));
                memberships.insert(com.feige.v2.identity.domain.TenantMembership.grant(PublicId.random(), member, 9133L,
                        com.feige.v2.contracts.tenant.ActorRole.SCHOOL_ADMIN, actor, now));
            }
            var count = new java.util.concurrent.atomic.AtomicInteger();
            dsl.configuration().set(new org.jooq.impl.DefaultExecuteListenerProvider(new org.jooq.impl.DefaultExecuteListener() {
                @Override public void executeStart(org.jooq.ExecuteContext context) { count.incrementAndGet(); }
            }));
            for (int size : List.of(20, 100)) {
                count.set(0);
                var candidates = permissions.eligibleDispatchers(9133L, "dispatch", null, null, size);
                assertThat(candidates).hasSize(size);
                assertThat(count.get()).isOne();
            }
            var candidateUrl = "/api/v2/admin/errand/sla-owner-candidates";
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(candidateUrl).param("q", "target"))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.items[0].id").value(student.value()))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.items.length()").value(1));
            jdbc.update("UPDATE account SET status='DISABLED' WHERE id=UUID_TO_BIN(?)", student.value());
            assertThat(permissions.eligibleDispatchers(9133L, "", null, student, 1)).isEmpty();
            jdbc.update("UPDATE account SET status='ACTIVE' WHERE id=UUID_TO_BIN(?)", student.value());
            memberships.insert(com.feige.v2.identity.domain.TenantMembership.grant(PublicId.random(), student, 9133L,
                    com.feige.v2.contracts.tenant.ActorRole.SCHOOL_ADMIN, actor, now));
            jdbc.update("DELETE FROM admin_role_permission WHERE role_id=UUID_TO_BIN(?)", role);
            assertThat(permissions.eligibleDispatchers(9133L, "", null, student, 1)).isEmpty();
            jdbc.update("DELETE FROM admin_account_role WHERE role_id=UUID_TO_BIN(?)", role);
            assertThat(permissions.eligibleDispatchers(9133L, "", null, student, 1)).isEmpty();
        } finally { org.springframework.security.core.context.SecurityContextHolder.clearContext(); }
    }

    @Test
    void pagesMicrosecondTiesThenLowerIdNullRows() {
        var source = V2TestSchemas.dataSource(MYSQL);
        V2TestSchemas.migrate(source);
        var repository = new JooqErrandSlaTaskRepository(DSL.using(source, SQLDialect.MYSQL));
        var deadline = Instant.parse("2026-10-01T00:00:00.000357Z");
        List<PublicId> ids = new ArrayList<>();
        for (int index = 0; index < 5; index++) {
            var id = PublicId.parse("018f0000-0000-7000-8000-00000000000" + index);
            ids.add(id);
            assertThat(repository.insert(new SlaTaskRow(id, 9123L, PublicId.random(), ErrandSlaTaskKind.CUSTOM,
                    ErrandSlaLayer.WARN, null, index < 2 ? null : index == 4 ? deadline.plusNanos(1000) : deadline,
                    SlaTaskStatus.OPEN, null, id, deadline, deadline, 1L))).isTrue();
        }
        String cursor = null;
        for (int index : List.of(2, 3, 4, 0, 1)) {
            var page = repository.page(9123L, null, null, null, cursor, 1);
            assertThat(page.items()).extracting(SlaTaskRow::id).containsExactly(ids.get(index));
            cursor = page.nextCursor();
            if (index != 1) assertThat(cursor).isNotNull();
        }
        assertThat(cursor).isNull();
    }
}
