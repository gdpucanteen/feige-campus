package com.feige.v2.bootstrap.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.feige.v2.contracts.access.ActionDecision;
import com.feige.v2.contracts.access.ActionDecisionPort;
import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.PublicProfileApplicationService;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.identity.domain.Account;
import com.feige.v2.infrastructure.db.JooqIdempotentRequestLog;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.identity.JooqAccountRepository;
import com.feige.v2.infrastructure.db.social.JooqSocialActorQuery;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.identity.domain.TokenClaims;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.testutil.V2TestSchemas;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("本人公开昵称：MySQL事务、幂等、CAS与公开快照回读")
class PublicProfileEditIT {
    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql().withLabel("codex.owner", "task-11c");
    private static final long SCHOOL = 9601L;
    private static final Instant NOW = Instant.parse("2026-11-29T12:00:00Z");
    private static JdbcTemplate jdbc;
    private static org.jooq.DSLContext dsl;
    private static JooqAccountRepository accounts;
    private static JooqIdempotentRequestLog idempotency;
    private static TimeProvider time;

    @BeforeAll
    void wire() {
        var migrationSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(migrationSource)).isPositive();
        jdbc = new JdbcTemplate(migrationSource);
        var pool = V2TestSchemas.pooledDataSource(MYSQL);
        var configuration = new org.jooq.impl.DefaultConfiguration();
        configuration.setConnectionProvider(new org.jooq.impl.DataSourceConnectionProvider(pool));
        configuration.setTransactionProvider(new org.jooq.impl.ThreadLocalTransactionProvider(
                configuration.connectionProvider()));
        configuration.set(SQLDialect.MYSQL);
        dsl = DSL.using(configuration);
        var cipher = new AesGcmCipher(new byte[32]);
        accounts = new JooqAccountRepository(dsl, cipher);
        idempotency = new JooqIdempotentRequestLog(dsl, cipher, Duration.ofDays(30));
        time = TimeProvider.fixed(NOW);
    }

    @Test
    @DisplayName("编辑后同键同参回放且名片查询立即读到新display_name；CAS冲突释放失败请求占位")
    void editsReplaysAndPubliclyReadsThePersistedName() throws Exception {
        PublicId accountId = PublicId.random();
        PublicId credentialId = PublicId.random();
        Account inserted = Account.register(accountId, credentialId, SCHOOL, "旧昵称", NOW);
        accounts.insert(inserted);
        jdbc.update("INSERT INTO credential(account_id, id, identifier_ciphertext, identifier_hmac, kind, digest, rotated_at)"
                        + " VALUES (UNHEX(REPLACE(?, '-', '')), UNHEX(REPLACE(?, '-', '')), ?, ?, 'PASSWORD', ?, ?)",
                accountId.value(), credentialId.value(), new byte[] {4, 5, 6},
                accountId.value().replace("-", ""),
                new byte[] {1, 2, 3}, java.sql.Timestamp.from(NOW));

        var edit = service();
        var actor = ActiveTenant.of(SCHOOL, accountId);
        var key = IdempotencyKey.of("profile-it-edit-0001");
        var changed = edit.update(actor, new PublicProfileApplicationService.Update("新公开昵称", 1L, key));
        var replayed = edit.update(actor, new PublicProfileApplicationService.Update("新公开昵称", 1L, key));
        var publicSnapshot = new JooqSocialActorQuery(dsl, time).findActor(accountId).orElseThrow();

        assertThat(changed.displayName()).isEqualTo("新公开昵称");
        assertThat(replayed).isEqualTo(changed);
        assertThat(publicSnapshot.handle()).isEqualTo("新公开昵称");
        assertThat(accounts.findById(accountId).orElseThrow().version()).isEqualTo(2L);
        assertThatThrownBy(() -> edit.update(actor, new PublicProfileApplicationService.Update(
                "旧版本尝试", 1L, IdempotencyKey.of("profile-it-edit-0002"))))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        assertThatThrownBy(() -> edit.current(ActiveTenant.of(SCHOOL + 1, accountId)))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.TENANT_MISMATCH);
        exerciseHttpReadAndWrite(accountId, edit);

        assertCompetingUpdatesReleaseTheLoserReservation(edit, accountId);
    }

    private static void exerciseHttpReadAndWrite(PublicId accountId, PublicProfileApplicationService service)
            throws Exception {
        var actor = ActiveTenant.of(SCHOOL, accountId);
        TenantApplicationService tenants = mock(TenantApplicationService.class);
        when(tenants.authenticate("profile-it-token")).thenReturn(new TenantApplicationService.AuthenticatedRequest(
                actor, new TokenClaims("profile-it-token-id", accountId, PublicId.random(), SCHOOL, 1L, SCHOOL,
                ActorRole.STUDENT, NOW, NOW.plusSeconds(900))));
        ActionDecisionPort allow = request -> new ActionDecision(request.action().key,
                ActionDecision.Outcome.CONTINUE, BusinessAction.Baseline.CONDITIONAL, 1L);
        var actors = new JooqSocialActorQuery(dsl, time);
        var directory = new com.feige.v2.web.rest.social.V2UserDirectoryController(actors,
                mock(com.feige.v2.social.application.ReportApplicationService.class),
                mock(StudentVerificationApplicationService.class), allow,
                mock(com.feige.v2.social.application.UserBlockApplicationService.class));
        var viewMapper = tools.jackson.databind.json.JsonMapper.builder()
                .addModule(new com.feige.v2.web.config.V2ValueJsonModule())
                .enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build();
        var authentication = new com.feige.v2.web.security.V2AuthenticationFilter(tenants,
                new tools.jackson.databind.json.JsonMapper(),
                new com.feige.v2.web.config.V2GatewayProperties(null, false, null, null, null).publicPaths());
        MockMvc mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders
                .standaloneSetup(new com.feige.v2.web.rest.social.V2MyPublicProfileController(service), directory)
                .setControllerAdvice(new com.feige.v2.web.error.RestErrorHandler())
                .setMessageConverters(new org.springframework.http.converter.json.JacksonJsonHttpMessageConverter(viewMapper))
                .addFilters(new com.feige.v2.web.error.TraceIdFilter(), authentication)
                .build();

        mvc.perform(put("/api/v2/users/me/public-profile")
                        .header("Authorization", "Bearer profile-it-token")
                        .header("Idempotency-Key", "profile-it-http-0001")
                        .contentType("application/json")
                        .content("{\"displayName\":\"HTTP公开新昵称\",\"expectedVersion\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.displayName").value("HTTP公开新昵称"));
        mvc.perform(get("/api/v2/users/me/public-profile")
                        .header("Authorization", "Bearer profile-it-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.displayName").value("HTTP公开新昵称"));
        mvc.perform(get("/api/v2/users/{id}/profile", accountId.value())
                        .header("Authorization", "Bearer profile-it-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handle").value("HTTP公开新昵称"));
    }

    private static void assertCompetingUpdatesReleaseTheLoserReservation(PublicProfileApplicationService service,
                                                                          PublicId accountId) throws Exception {
        ActiveTenant actor = ActiveTenant.of(SCHOOL, accountId);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        AtomicReference<Throwable> firstFailure = new AtomicReference<>();
        AtomicReference<Throwable> secondFailure = new AtomicReference<>();
        try (var pool = Executors.newFixedThreadPool(2)) {
            pool.submit(() -> compete(service, actor, "并发昵称甲", "profile-it-race-0001", ready, start, firstFailure));
            pool.submit(() -> compete(service, actor, "并发昵称乙", "profile-it-race-0002", ready, start, secondFailure));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            pool.shutdown();
            assertThat(pool.awaitTermination(15, TimeUnit.SECONDS)).isTrue();
        }
        var failures = java.util.stream.Stream.of(firstFailure.get(), secondFailure.get())
                .filter(java.util.Objects::nonNull).toList();
        assertThat(failures).hasSize(1);
        assertThat(failures.getFirst()).isInstanceOf(V2Exception.class);
        V2Exception conflict = (V2Exception) failures.getFirst();
        assertThat(conflict.errorCode()).isIn(ErrorCode.CONFLICT, ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        long completedRequests = java.util.stream.Stream.of("profile-it-race-0001", "profile-it-race-0002")
                .map(key -> idempotency.find(IdempotencyKey.of(key)
                        .scopedTo(accountId, BusinessAction.PROFILE_PUBLIC_EDIT.key)))
                .filter(java.util.Optional::isPresent)
                .count();
        assertThat(completedRequests).isEqualTo(1L);
    }

    private static void compete(PublicProfileApplicationService service, ActiveTenant actor, String name, String key,
                                CountDownLatch ready, CountDownLatch start, AtomicReference<Throwable> failure) {
        ready.countDown();
        try {
            start.await();
            service.update(actor, new PublicProfileApplicationService.Update(name, 3L, IdempotencyKey.of(key)));
        } catch (Throwable problem) {
            failure.set(problem);
        }
    }

    private static PublicProfileApplicationService service() {
        ActionDecisionPort allow = request -> new ActionDecision(request.action().key,
                ActionDecision.Outcome.CONTINUE, BusinessAction.Baseline.CONDITIONAL, 1L);
        return new PublicProfileApplicationService(accounts, idempotency, allow, time, new JooqUnitOfWork(dsl));
    }
}
