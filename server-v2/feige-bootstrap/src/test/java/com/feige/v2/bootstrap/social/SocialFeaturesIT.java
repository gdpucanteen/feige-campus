package com.feige.v2.bootstrap.social;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.infrastructure.db.social.JooqConversationRepository;
import com.feige.v2.infrastructure.db.social.JooqDirectMessageRepository;
import com.feige.v2.infrastructure.db.social.JooqReactionRepository;
import com.feige.v2.infrastructure.db.social.JooqReportRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.social.domain.Conversation;
import com.feige.v2.social.domain.DirectMessage;
import com.feige.v2.social.domain.DirectMessageStatus;
import com.feige.v2.social.domain.Reaction;
import com.feige.v2.social.domain.ReactionKind;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.domain.Report;
import com.feige.v2.testutil.V2TestSchemas;

@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("social 真库：反应并发计数 / 私信生命周期 / 举报折叠")
class SocialFeaturesIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long TENANT = 9501L;
    private static final byte[] CIPHER_KEY = "feige-social-it-aes-key-01234567".getBytes();

    private static JdbcTemplate jdbc;
    private static org.jooq.DSLContext dsl;
    private static JooqReactionRepository reactions;
    private static JooqConversationRepository conversations;
    private static JooqDirectMessageRepository messages;
    private static JooqReportRepository reports;
    private static TimeProvider time = TimeProvider.system();

    @BeforeAll
    static void wire() {
        DriverManagerDataSource flywaySource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(flywaySource)).as("Flyway must run").isPositive();
        jdbc = new JdbcTemplate(flywaySource);

        com.zaxxer.hikari.HikariConfig poolConfig = new com.zaxxer.hikari.HikariConfig();
        poolConfig.setJdbcUrl(MYSQL.getJdbcUrl());
        poolConfig.setUsername(MYSQL.getUsername());
        poolConfig.setPassword(MYSQL.getPassword());
        poolConfig.setTransactionIsolation("TRANSACTION_READ_COMMITTED");
        poolConfig.setMaximumPoolSize(8);
        javax.sql.DataSource dataSource = new com.zaxxer.hikari.HikariDataSource(poolConfig);
        org.jooq.impl.DefaultConfiguration jooqConfig = new org.jooq.impl.DefaultConfiguration();
        jooqConfig.setConnectionProvider(new org.jooq.impl.DataSourceConnectionProvider(dataSource));
        jooqConfig.setTransactionProvider(new org.jooq.impl.ThreadLocalTransactionProvider(
                jooqConfig.connectionProvider()));
        jooqConfig.set(SQLDialect.MYSQL);
        dsl = DSL.using(jooqConfig);

        var cipher = new AesGcmCipher(CIPHER_KEY);
        reactions = new JooqReactionRepository(dsl);
        conversations = new JooqConversationRepository(dsl);
        messages = new JooqDirectMessageRepository(dsl, cipher);
        reports = new JooqReportRepository(dsl);
    }

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM content_reaction");
        jdbc.update("DELETE FROM direct_message");
        jdbc.update("DELETE FROM conversation");
        jdbc.update("DELETE FROM content_report");
    }

    private ActiveTenant actor(PublicId id) {
        return new ActiveTenant(id, TENANT, TENANT, ActorRole.STUDENT, 1L, java.util.Set.of());
    }

    // -------------------------------------------------------------- 反应并发计数

    @Test
    @DisplayName("12 线程并发点赞同一内容：tally = 12，无重复事实")
    void concurrentReactionsProduceAccurateTally() throws Exception {
        var contentId = PublicId.random();
        int threadCount = 12;
        var startLatch = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(threadCount);
        var errors = new java.util.concurrent.CopyOnWriteArrayList<Exception>();

        for (int i = 0; i < threadCount; i++) {
            var actorId = PublicId.random();
            var scopedKey = "it-react-" + actorId.value().substring(0, 8) + "-" + i;
            pool.submit(() -> {
                try {
                    startLatch.await();
                    var reaction = Reaction.apply(PublicId.random(), contentId,
                            ReactionTargetType.CONTENT, actor(actorId), TENANT, actorId,
                            ReactionKind.LIKE, null, scopedKey, Instant.now());
                    reactions.insertIfNew(reaction);
                } catch (Exception e) {
                    errors.add(e);
                }
            });
        }
        startLatch.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
        assertThat(errors).as("并发插入不得有异常").isEmpty();

        assertThat(reactions.tally(contentId, ReactionTargetType.CONTENT, ReactionKind.LIKE))
                .as("12 个不同用户点赞 tally 必须准确").isEqualTo(12);

        Integer dbRows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM content_reaction WHERE target_id = UNHEX(REPLACE(?, '-', ''))",
                Integer.class, contentId.value());
        assertThat(dbRows).isEqualTo(12);
    }

    @Test
    @DisplayName("撤销反应：tally 递减且不产生负数")
    void revokeDecrementsTally() {
        var contentId = PublicId.random();
        var actorId = PublicId.random();
        var scopedKey = "it-revoke-test";

        var reaction = Reaction.apply(PublicId.random(), contentId,
                ReactionTargetType.CONTENT, actor(actorId), TENANT, actorId,
                ReactionKind.LIKE, null, scopedKey, Instant.now());
        reactions.insertIfNew(reaction);
        assertThat(reactions.tally(contentId, ReactionTargetType.CONTENT, ReactionKind.LIKE)).isEqualTo(1);

        var revokedVersion = reaction.revoked(Instant.now());
        reactions.revoke(contentId, ReactionTargetType.CONTENT, actorId, ReactionKind.LIKE, revokedVersion);
        assertThat(reactions.tally(contentId, ReactionTargetType.CONTENT, ReactionKind.LIKE)).isZero();
    }

    // -------------------------------------------------------------- 私信生命周期

    @Test
    @DisplayName("私信全生命周期：建会话→发送→弱网重试幂等→撤回→已读")
    void directMessageLifecycle() {
        var convId = PublicId.random();
        var sender = PublicId.random();
        var recipient = PublicId.random();
        var conv = Conversation.open(convId, TENANT, sender, recipient, Instant.now());
        conversations.insert(conv);

        var foundConv = conversations.findBetween(sender, recipient, TENANT);
        assertThat(foundConv).as("会话插入后必须可查").isPresent();

        String scope = "dm:" + sender.value() + ":" + convId.value();
        var msg = DirectMessage.send(PublicId.random(), convId, sender, recipient,
                TENANT, null, "你好", scope, Instant.now());
        var storedOpt = messages.insertIfNew(msg);
        assertThat(storedOpt).as("首次发送必须成功").isPresent();
        var stored = storedOpt.get();

        // 弱网重试：同 scopedKey 幂等
        var retryMsg = DirectMessage.send(PublicId.random(), convId, sender, recipient,
                TENANT, null, "你好", scope, Instant.now());
        var retryResult = messages.insertIfNew(retryMsg);
        assertThat(retryResult).as("同 scopedKey 重试必须被幂等吸收").isEmpty();

        // 撤回
        stored.revoke(sender, Instant.now(), Duration.ofMinutes(2));
        messages.update(stored, 1L);
        var recalled = messages.findById(stored.id()).orElseThrow();
        assertThat(recalled.status()).isEqualTo(DirectMessageStatus.REVOKED);

        // 已读
        jdbc.update("UPDATE direct_message SET read_at = NOW(6) WHERE conversation_id = "
                + "UNHEX(REPLACE(?, '-', ''))", convId.value());
        Integer readCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM direct_message WHERE conversation_id = "
                        + "UNHEX(REPLACE(?, '-', '')) AND read_at IS NOT NULL",
                Integer.class, convId.value());
        assertThat(readCount).as("已读后 read_at 必须有值").isEqualTo(1);
    }

    // -------------------------------------------------------------- 举报折叠

    @Test
    @DisplayName("举报阈值联动：3 个不同举报人 → distinctReporters = 3")
    void reportThresholdTriggersDistinctCount() {
        var targetId = PublicId.random();
        for (int i = 0; i < 3; i++) {
            var reporterId = PublicId.random();
            var report = Report.pending(PublicId.random(), targetId, ReactionTargetType.CONTENT,
                    TENANT, reporterId, Report.Reason.SPAM, "举报理由 " + i, Instant.now(), false);
            reports.insertIfNew(report);
        }

        long distinct = reports.distinctReporters(targetId, ReactionTargetType.CONTENT);
        assertThat(distinct).as("3 个不同举报人").isEqualTo(3);
    }
}
