package com.feige.v2.bootstrap.social;

import static org.assertj.core.api.Assertions.assertThat;
import java.sql.Connection;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.platform.JooqFeedbackTicketRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.db.social.JooqDirectMessageFeedbackEvidenceRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.operation.FeedbackTicket;
import com.feige.v2.testutil.V2TestSchemas;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** MySQL constraints keep ticket evidence associations tenant scoped and immutable. */
@Tag("integration")
@Testcontainers
class DirectMessageFeedbackEvidenceLinkIT {
    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();
    private static JdbcTemplate jdbc;
    private static DataSource dataSource;
    private static DSLContext dsl;
    private static UnitOfWork unitOfWork;

    @BeforeAll
    static void connect() {
        dataSource = V2TestSchemas.dataSource(MYSQL);
        jdbc = new JdbcTemplate(dataSource);
        assertThat(V2TestSchemas.migrate(dataSource)).as("Flyway must apply the actual V223 migration").isPositive();
        dsl = V2TestSchemas.transactionalDsl(dataSource);
        unitOfWork = new JooqUnitOfWork(dsl);
        V2TestSchemas.assertUnitOfWorkBoundaryIsLive(dataSource, dsl, unitOfWork,
                "feedback_dm_link_tx_probe");
    }

    @BeforeEach
    void createTable() {
        jdbc.update("delete from feedback_ticket_dm_report_link");
        assertThat(jdbc.queryForObject("select count(*) from schema_catalog where table_name=? "
                + "and classification='TENANT_OWNED' and tenant_column='tenant_id' and append_only=1",
                Integer.class, "feedback_ticket_dm_report_link")).isEqualTo(1);
    }

    @Test
    void ticketLinkCannotBeRepointedAndSameTicketIdInAnotherTenantIsIsolated() throws Exception {
        PublicId ticketId = PublicId.random();
        PublicId firstReportId = PublicId.random();
        PublicId replacementReportId = PublicId.random();
        PublicId operator = PublicId.random();
        try (Connection connection = dataSource.getConnection()) {
            var repository = new JooqDirectMessageFeedbackEvidenceRepository(DSL.using(connection, SQLDialect.MYSQL));

            assertThat(repository.insert(101L, ticketId, firstReportId, operator,
                    java.time.Instant.parse("2026-12-01T00:00:00Z"))).isTrue();
            assertThat(repository.insert(101L, ticketId, replacementReportId, operator,
                    java.time.Instant.parse("2026-12-01T00:01:00Z"))).isFalse();
            assertThat(repository.findReportId(101L, ticketId)).contains(firstReportId);
            assertThat(repository.findReportId(202L, ticketId)).isEmpty();

            assertThat(repository.insert(202L, ticketId, firstReportId, operator,
                    java.time.Instant.parse("2026-12-01T00:02:00Z"))).isTrue();
            assertThat(jdbc.queryForObject("select count(*) from feedback_ticket_dm_report_link", Integer.class))
                    .isEqualTo(2);
        }
    }

    @Test
    void linkRowLockSerializesConcurrentTicketClosureBeforeAssociationCommit() throws Exception {
        long tenantId = 101L;
        PublicId ticketId = PublicId.random();
        PublicId submitterId = PublicId.random();
        PublicId operatorId = PublicId.random();
        PublicId reportId = PublicId.random();
        Instant now = Instant.parse("2026-12-04T00:00:00Z");
        byte[] encryptionKey = new byte[32];
        new SecureRandom().nextBytes(encryptionKey);
        var cipher = new AesGcmCipher(encryptionKey);
        FeedbackTicket handling = FeedbackTicket.open(ticketId, tenantId, submitterId, "BUG", "详情", null, now)
                .startHandling(operatorId, now);
        var closeTicket = handling.close(operatorId, now.plusSeconds(1), null,
                FeedbackTicket.OUTCOME_RESOLVED);
        var ticketRepository = new JooqFeedbackTicketRepository(dsl, cipher);
        var evidenceRepository = new JooqDirectMessageFeedbackEvidenceRepository(dsl);
        unitOfWork.inTransaction(() -> {
            assertThat(ticketRepository.insert(handling)).isTrue();
            return null;
        });

        CountDownLatch linkHasLockedTicket = new CountDownLatch(1);
        CountDownLatch closeUpdateStarting = new CountDownLatch(1);
        CountDownLatch allowLinkToContinue = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> linkAttempt = executor.submit(() -> unitOfWork.inTransaction(() -> {
                FeedbackTicket locked = ticketRepository.findByIdForUpdate(tenantId, ticketId).orElseThrow();
                assertThat(locked.state()).isEqualTo(FeedbackTicket.HANDLING);
                linkHasLockedTicket.countDown();
                awaitUnchecked(allowLinkToContinue);
                return evidenceRepository.insert(tenantId, ticketId, reportId, operatorId, now);
            }));
            assertThat(linkHasLockedTicket.await(5, TimeUnit.SECONDS)).isTrue();

            Future<Integer> blockedCloseAttempt = executor.submit(() -> unitOfWork.inTransaction(() -> {
                dsl.execute("set session innodb_lock_wait_timeout = 1");
                closeUpdateStarting.countDown();
                try {
                    ticketRepository.update(closeTicket, handling.version());
                    return 0;
                } catch (RuntimeException failure) {
                    return mysqlErrorCode(failure);
                } finally {
                    dsl.execute("set session innodb_lock_wait_timeout = default");
                }
            }));
            assertThat(closeUpdateStarting.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(blockedCloseAttempt.get(5, TimeUnit.SECONDS))
                    .as("结案 CAS 必须由 MySQL 明确返回锁等待超时错误 1205")
                    .isEqualTo(1205);

            allowLinkToContinue.countDown();
            assertThat(linkAttempt.get(5, TimeUnit.SECONDS)).isTrue();
            assertThat(unitOfWork.inTransaction(() -> ticketRepository.update(closeTicket, handling.version())))
                    .as("关联事务提交释放工单锁后，结案 CAS 重试应成功")
                    .isTrue();
            assertThat(jdbc.queryForObject("select state from feedback_ticket where id=?", String.class,
                    UuidBytes.toBytes(ticketId.value()))).isEqualTo(FeedbackTicket.CLOSED);
            assertThat(jdbc.queryForObject("select count(*) from feedback_ticket_dm_report_link "
                    + "where tenant_id=? and feedback_ticket_id=?", Integer.class, tenantId,
                    UuidBytes.toBytes(ticketId.value()))).isEqualTo(1);
        } finally {
            allowLinkToContinue.countDown();
            executor.shutdown();
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
            assertThat(executor.awaitTermination(5, TimeUnit.SECONDS))
                    .as("测试线程必须退出后才能删除 MySQL fixture")
                    .isTrue();
            jdbc.update("delete from feedback_ticket_dm_report_link where feedback_ticket_id=?",
                    UuidBytes.toBytes(ticketId.value()));
            jdbc.update("delete from feedback_ticket where id=?", UuidBytes.toBytes(ticketId.value()));
        }
    }

    private static void awaitUnchecked(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("关联测试屏障等待超时");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("关联测试线程被中断", ex);
        }
    }

    private static int mysqlErrorCode(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof java.sql.SQLException sqlException) {
                for (java.sql.SQLException sql = sqlException; sql != null; sql = sql.getNextException()) {
                    if (sql.getErrorCode() == 1205) {
                        return 1205;
                    }
                }
            }
        }
        throw new AssertionError("Expected MySQL lock-wait timeout error 1205", failure);
    }
}
