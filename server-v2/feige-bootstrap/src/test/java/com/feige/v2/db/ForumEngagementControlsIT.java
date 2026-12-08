package com.feige.v2.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.List;
import com.feige.v2.infrastructure.db.social.JooqCommentPinRepository;
import com.feige.v2.infrastructure.db.social.JooqReactionDisplayAdjustmentRepository;
import com.feige.v2.social.domain.CommentPin;
import com.feige.v2.social.domain.ReactionDisplayAdjustment;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.kernel.id.PublicId;
import org.flywaydb.core.Flyway;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Tag("integration")
@Testcontainers
class ForumEngagementControlsIT {
    @Container static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("forum_engagement").withUsername("feige").withPassword("feige");

    @BeforeAll static void migrate() {
        Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("classpath:db/migration").load().migrate();
    }

    @Test void signedAdjustmentIsIsolatedByTenantAndCasRejectsStaleWrite() throws Exception {
        try (var connection = DriverManager.getConnection(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
            var dsl = DSL.using(connection, SQLDialect.MYSQL);
            var repository = new JooqReactionDisplayAdjustmentRepository(dsl);
            var target = PublicId.random();
            var actor = PublicId.random();
            repository.save(new ReactionDisplayAdjustment(7, ReactionTargetType.COMMENT, target, -5, 1, actor, Instant.now()), 0);
            assertThat(repository.find(7, ReactionTargetType.COMMENT, target).orElseThrow().displayCount(3)).isZero();
            assertThat(repository.find(8, ReactionTargetType.COMMENT, target)).isEmpty();
            repository.save(new ReactionDisplayAdjustment(7, ReactionTargetType.COMMENT, target, 8, 2, actor, Instant.now()), 1);
            assertThatThrownBy(() -> repository.save(new ReactionDisplayAdjustment(7, ReactionTargetType.COMMENT,
                    target, 99, 2, actor, Instant.now()), 1)).hasMessageContaining("刷新");
            assertThat(repository.find(7, ReactionTargetType.COMMENT, target).orElseThrow().adjustment()).isEqualTo(8);
        }
    }

    @Test void concurrentCreationOfSameSourceHasExactlyOneWinner() throws Exception {
        var post = PublicId.random();
        Callable<Boolean> create = () -> {
            try (var connection = DriverManager.getConnection(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
                var repository = new JooqCommentPinRepository(DSL.using(connection, SQLDialect.MYSQL));
                try {
                    repository.save(new CommentPin(7, post, PublicId.random(), CommentPin.Source.AUTHOR,
                            PublicId.random(), 1, Instant.now()), 0);
                    return true;
                } catch (com.feige.v2.kernel.error.V2Exception ex) {
                    assertThat(ex.errorCode()).isEqualTo(com.feige.v2.kernel.error.ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
                    return false;
                }
            }
        };
        try (var workers = Executors.newFixedThreadPool(2)) {
            List<Future<Boolean>> results = workers.invokeAll(List.of(create, create));
            assertThat(List.of(results.get(0).get(), results.get(1).get())).containsExactlyInAnyOrder(true, false);
        }
    }

    @Test void stateAndEventRollbackTogether() throws Exception {
        try (var connection = DriverManager.getConnection(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
            var repository = new JooqCommentPinRepository(DSL.using(connection, SQLDialect.MYSQL));
            var post = PublicId.random();
            var comment = PublicId.random();
            var actor = PublicId.random();
            connection.setAutoCommit(false);
            repository.save(new CommentPin(7, post, comment, CommentPin.Source.ADMIN, actor, 1, Instant.now()), 0);
            repository.append(new com.feige.v2.social.port.CommentPinRepository.PinEvent(PublicId.random(), 7,
                    post, comment, CommentPin.Source.ADMIN, "PIN", actor, Instant.now()));
            connection.rollback();
            connection.setAutoCommit(true);
            assertThat(repository.findByContent(7, post)).isEmpty();
            assertThat(DSL.using(connection).fetchCount(DSL.table("comment_pin_event"),
                    DSL.field("content_id").eq(com.feige.v2.infrastructure.db.UuidBytes.toBytes(post.uuid())))).isZero();
        }
    }
}
