package com.feige.v2.bootstrap.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.db.social.JooqDirectMessageReportAccess;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.testutil.V2TestSchemas;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The report eligibility read must hold message state stable through the report insert transaction. */
@Tag("integration")
@Testcontainers
@DisplayName("私信举报资格检查：锁住消息生命周期状态")
class DirectMessageReportLockIT {
    private static final long TENANT = 741L;
    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static JdbcTemplate jdbc;
    private static javax.sql.DataSource dataSource;

    @BeforeAll
    static void connect() {
        dataSource = V2TestSchemas.dataSource(MYSQL);
        jdbc = new JdbcTemplate(dataSource);
    }

    @BeforeEach
    void createTables() {
        jdbc.execute("drop table if exists direct_message");
        jdbc.execute("drop table if exists conversation");
        jdbc.execute("create table conversation (id binary(16) primary key, tenant_id bigint not null, "
                + "participant_a binary(16) not null, participant_b binary(16) not null) engine=InnoDB");
        jdbc.execute("create table direct_message (id binary(16) primary key, conversation_id binary(16) not null, "
                + "tenant_id bigint not null, sender_id binary(16) not null, recalled_at datetime(6) null, "
                + "destroyed_at datetime(6) null, index ix_dm_conversation (conversation_id)) engine=InnoDB");
    }

    @Test
    void concurrentRecallWaitsUntilTheReportTransactionCompletes() throws Exception {
        PublicId reporter = PublicId.random();
        PublicId sender = PublicId.random();
        PublicId conversation = PublicId.random();
        PublicId message = PublicId.random();
        jdbc.update("insert into conversation(id,tenant_id,participant_a,participant_b) values(?,?,?,?)",
                UuidBytes.toBytes(conversation.uuid()), TENANT, UuidBytes.toBytes(reporter.uuid()),
                UuidBytes.toBytes(sender.uuid()));
        jdbc.update("insert into direct_message(id,conversation_id,tenant_id,sender_id) values(?,?,?,?)",
                UuidBytes.toBytes(message.uuid()), UuidBytes.toBytes(conversation.uuid()), TENANT,
                UuidBytes.toBytes(sender.uuid()));

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try (Connection reportConnection = dataSource.getConnection()) {
            reportConnection.setAutoCommit(false);
            var access = new JooqDirectMessageReportAccess(DSL.using(reportConnection, SQLDialect.MYSQL));
            assertThat(access.reportableBy(TENANT, reporter, message)).isTrue();
            assertThat(reportConnection.getAutoCommit()).as("report eligibility runs in an open transaction").isFalse();

            CountDownLatch updateStarted = new CountDownLatch(1);
            var recall = executor.submit(() -> {
                updateStarted.countDown();
                return jdbc.update("update direct_message set recalled_at=current_timestamp(6) where id=?",
                        UuidBytes.toBytes(message.uuid()));
            });
            assertThat(updateStarted.await(2, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> recall.get(300, TimeUnit.MILLISECONDS))
                    .isInstanceOf(TimeoutException.class)
                    .as("report eligibility FOR UPDATE must block a concurrent recall until commit");

            reportConnection.commit();
            assertThat(recall.get(5, TimeUnit.SECONDS)).isEqualTo(1);
        } finally {
            executor.shutdownNow();
            assertThat(executor.awaitTermination(Duration.ofSeconds(5).toMillis(), TimeUnit.MILLISECONDS)).isTrue();
        }
    }

    @Test
    void mysqlForUpdateBaselineBlocksConcurrentRecallUntilCommit() throws Exception {
        PublicId reporter = PublicId.random();
        PublicId sender = PublicId.random();
        PublicId conversation = PublicId.random();
        PublicId message = PublicId.random();
        jdbc.update("insert into conversation(id,tenant_id,participant_a,participant_b) values(?,?,?,?)",
                UuidBytes.toBytes(conversation.uuid()), TENANT, UuidBytes.toBytes(reporter.uuid()),
                UuidBytes.toBytes(sender.uuid()));
        jdbc.update("insert into direct_message(id,conversation_id,tenant_id,sender_id) values(?,?,?,?)",
                UuidBytes.toBytes(message.uuid()), UuidBytes.toBytes(conversation.uuid()), TENANT,
                UuidBytes.toBytes(sender.uuid()));

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try (Connection lockConnection = dataSource.getConnection()) {
            lockConnection.setAutoCommit(false);
            try (var statement = lockConnection.prepareStatement("SELECT id FROM direct_message WHERE id=? FOR UPDATE")) {
                statement.setBytes(1, UuidBytes.toBytes(message.uuid()));
                try (var result = statement.executeQuery()) {
                    assertThat(result.next()).isTrue();
                }
            }

            CountDownLatch updateStarted = new CountDownLatch(1);
            var recall = executor.submit(() -> {
                updateStarted.countDown();
                return jdbc.update("update direct_message set recalled_at=current_timestamp(6) where id=?",
                        UuidBytes.toBytes(message.uuid()));
            });
            assertThat(updateStarted.await(2, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> recall.get(300, TimeUnit.MILLISECONDS))
                    .isInstanceOf(TimeoutException.class)
                    .as("control: native MySQL SELECT FOR UPDATE blocks the competing update");
            lockConnection.commit();
            assertThat(recall.get(5, TimeUnit.SECONDS)).isEqualTo(1);
        } finally {
            executor.shutdownNow();
            assertThat(executor.awaitTermination(Duration.ofSeconds(5).toMillis(), TimeUnit.MILLISECONDS)).isTrue();
        }
    }
}
