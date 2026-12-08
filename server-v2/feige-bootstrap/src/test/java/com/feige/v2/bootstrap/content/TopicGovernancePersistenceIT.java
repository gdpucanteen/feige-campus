package com.feige.v2.bootstrap.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;

import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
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

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.infrastructure.db.content.JooqTopicQueryAdapter;
import com.feige.v2.infrastructure.db.social.JooqCommentRepository;
import com.feige.v2.infrastructure.db.social.JooqConversationRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.content.port.TopicQueryPort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.social.domain.Comment;
import com.feige.v2.social.domain.Conversation;
import com.feige.v2.social.port.CommentRepository;
import com.feige.v2.social.port.ConversationRepository;
import com.feige.v2.testutil.V2TestSchemas;

/**
 * 2026-10-24 话题治理 / 评论防注水 / 私信治理 三组新 SQL 的真库验证。
 *
 * <p>为什么必须有真库这一级（与 {@code ContentTitleIT} 同一理由）：这六段 SQL（renameActive /
 * archiveActive / adminPageOfContent / lastAuthoredAt / countAuthoredSince / adminPageOfParticipant）
 * 在内存替身里全部按"语句形状"断言，透不过真库——列宽、DATETIME(6) 精度、UNIQUE 键冲突的
 * 异常翻译、GROUP BY 与相关子查询在 MySQL 上的实际行为，只有把行真落进 InnoDB 再读回来才暴露。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("话题治理 / 评论防注水 / 私信治理：新 SQL 真库往返")
class TopicGovernancePersistenceIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long TENANT_A = 9601L;
    private static final long TENANT_B = 9602L;
    private static final byte[] CIPHER_KEY = "feige-topic-it-aes-key-012345678".getBytes();

    private static JdbcTemplate jdbc;
    private static JooqTopicQueryAdapter topics;
    private static CommentRepository comments;
    private static ConversationRepository conversations;
    private static Instant baseTime;

    @BeforeAll
    static void wire() {
        DriverManagerDataSource flywaySource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(flywaySource)).as("Flyway must run").isPositive();
        jdbc = new JdbcTemplate(flywaySource);
        var dsl = DSL.using(flywaySource, SQLDialect.MYSQL);
        topics = new JooqTopicQueryAdapter(dsl);
        comments = new JooqCommentRepository(dsl, new AesGcmCipher(CIPHER_KEY));
        conversations = new JooqConversationRepository(dsl);
        baseTime = Instant.parse("2026-10-24T08:00:00Z");
    }

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM content_comment");
        jdbc.update("DELETE FROM comment_media");
        jdbc.update("DELETE FROM content");
        jdbc.update("DELETE FROM conversation");
        jdbc.update("DELETE FROM direct_message");
        jdbc.update("DELETE FROM topic");
        jdbc.update("DELETE FROM content_topic");
    }

    // ------------------------------------------------------------------ 话题治理

    @Test
    @DisplayName("21 个启用话题跨页不漏项，游标取已返回末项并隔离学校和停用行")
    void activeTopicPaginationDoesNotSkipTheNextRow() {
        for (int index = 0; index < 21; index++) {
            topics.createIfActiveAbsent(TENANT_A, "校园话题-" + index);
        }
        topics.createIfActiveAbsent(TENANT_B, "另一校话题");
        topics.createIfActiveAbsent(TENANT_A, "已停用话题");
        PublicId archived = topics.findActiveByName(TENANT_A, "已停用话题").orElseThrow().id();
        topics.archiveActive(TENANT_A, archived);

        var first = topics.listActive(TENANT_A, null, 20);
        assertThat(first.items()).hasSize(20);
        assertThat(first.hasMore()).isTrue();
        assertThat(first.nextCursor()).isEqualTo(first.items().getLast().id().value());

        var second = topics.listActive(TENANT_A, first.nextCursor(), 20);
        assertThat(second.items()).hasSize(1);
        assertThat(second.hasMore()).isFalse();
        assertThat(second.nextCursor()).isNull();
        var all = new java.util.ArrayList<>(first.items());
        all.addAll(second.items());
        assertThat(all).extracting(TopicQueryPort.TopicSummary::id).doesNotHaveDuplicates();
        assertThat(all).extracting(TopicQueryPort.TopicSummary::name)
                .containsExactlyInAnyOrderElementsOf(java.util.stream.IntStream.range(0, 21)
                        .mapToObj(index -> "校园话题-" + index).toList());

        var exactPage = topics.listActive(TENANT_A, null, 21);
        assertThat(exactPage.items()).hasSize(21);
        assertThat(exactPage.hasMore()).isFalse();
        assertThat(exactPage.nextCursor()).isNull();
    }

    @Test
    @DisplayName("改名：成功改名可读回；撞同名 ACTIVE 唯一键翻成领域 CONFLICT；跨租户/不存在为 empty")
    void renameActiveRoundTrip() {
        topics.createIfActiveAbsent(TENANT_A, "占名");
        PublicId conflictTarget = topics.findActiveByName(TENANT_A, "占名").orElseThrow().id();
        PublicId freeTopic = topics.findActiveByName(TENANT_A, "自由名")
                .map(TopicQueryPort.TopicSummary::id)
                .orElseGet(() -> {
                    topics.createIfActiveAbsent(TENANT_A, "自由名");
                    return topics.findActiveByName(TENANT_A, "自由名").orElseThrow().id();
                });

        var renamed = topics.renameActive(TENANT_A, freeTopic, "新名");
        assertThat(renamed).as("同租户 ACTIVE 话题改名成功并读回新名")
                .map(TopicQueryPort.TopicSummary::name).contains("新名");

        // 改成已有 ACTIVE 同名 → 撞 uk_topic_tenant_name → 端口契约要求翻成领域 CONFLICT
        assertThatThrownBy(() -> topics.renameActive(TENANT_A, freeTopic, "占名"))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
        assertThat(topics.findActive(TENANT_A, conflictTarget)).as("被撞名的话题不受影响").isPresent();

        // 跨租户改名 = 无操作（empty，不是异常）
        assertThat(topics.renameActive(TENANT_B, freeTopic, "跨租户名")).isEmpty();
        assertThat(topics.renameActive(TENANT_A, PublicId.random(), "任意名")).isEmpty();
        assertThat(topics.findActive(TENANT_A, freeTopic))
                .map(TopicQueryPort.TopicSummary::name).as("失败改名不落库").contains("新名");
    }

    @Test
    @DisplayName("停用：ARCHIVED 后全部读路径立即不可见；同名被唯一键保留（重建返回 false）；重复停用幂等 false")
    void archiveHidesFromAllReadPaths() {
        topics.createIfActiveAbsent(TENANT_A, "要停用的话题");
        // 行 ID 由库生成：与控制器同口径，创建后按名读回拿 id
        PublicId topicId = topics.findActiveByName(TENANT_A, "要停用的话题").orElseThrow().id();

        assertThat(topics.archiveActive(TENANT_A, topicId)).isTrue();
        assertThat(topics.findActive(TENANT_A, topicId)).as("详情读路径立即不可见").isEmpty();
        assertThat(topics.findActiveByName(TENANT_A, "要停用的话题")).isEmpty();
        CursorPage<TopicQueryPort.TopicSummary> page = topics.listActive(TENANT_A, null, 50);
        assertThat(page.items()).as("广场读路径立即不可见")
                .noneMatch(summary -> summary.name().equals("要停用的话题"));
        // uk_topic_tenant_name 覆盖含 ARCHIVED 行：停用的名字被保留，同名"重建"走幂等 false
        //（不是 resurrect 也不是新行）——这是唯一键的安全侧语义，端口契约如实声明。
        assertThat(topics.createIfActiveAbsent(TENANT_A, "要停用的话题"))
                .as("停用行保留名字占用：同名创建是幂等 false").isFalse();
        // 重复停用：ACTIVE 谓词不命中 → 幂等 false
        assertThat(topics.archiveActive(TENANT_A, topicId)).as("重复停用是幂等空操作").isFalse();
    }

    // ------------------------------------------------------------------ 评论防注水与治理视角

    @Test
    @DisplayName("冷却与每日计数：含已删行；lastAuthoredAt 取最新时刻")
    void cadenceQueriesCountDeletedRows() {
        PublicId contentId = PublicId.random();
        PublicId author = PublicId.random();
        seedContent(contentId);
        Instant first = baseTime;
        Instant second = baseTime.plusSeconds(60);
        insertComment(PublicId.random(), contentId, author, "第一条", first);
        PublicId deletedId = PublicId.random();
        Comment deleted = insertComment(deletedId, contentId, author, "第二条", second);
        softDelete(deleted, author);

        assertThat(comments.lastAuthoredAt(TENANT_A, author))
                .as("lastAuthoredAt 含已删行（删评不重置冷却），取最新发言时刻")
                .contains(second);
        assertThat(comments.countAuthoredSince(TENANT_A, author, baseTime))
                .as("每日计数含已删行").isEqualTo(2);
        assertThat(comments.countAuthoredSince(TENANT_A, author, second.plusSeconds(1)))
                .as("since 之后的行不计入").isZero();
        assertThat(comments.lastAuthoredAt(TENANT_A, PublicId.random())).isEmpty();
        assertThat(comments.countAuthoredSince(TENANT_B, author, baseTime)).as("租户隔离").isZero();
    }

    @Test
    @DisplayName("治理视角评论分页：不过滤状态、正文给原文、游标分页可用")
    void adminPageOfContentReturnsAllStatuses() {
        PublicId contentId = PublicId.random();
        PublicId author = PublicId.random();
        seedContent(contentId);
        PublicId visibleId = PublicId.random();
        insertComment(visibleId, contentId, author, "可见楼层", baseTime);
        PublicId deletedId = PublicId.random();
        Comment deleted = insertComment(deletedId, contentId, author, "被删楼层原文", baseTime.plusSeconds(30));
        softDelete(deleted, author);

        CursorPage<Comment> page = comments.adminPageOfContent(TENANT_A, contentId, null, 20);
        assertThat(page.items()).as("治理视角全状态可见").hasSize(2);
        var deletedRow = page.items().stream()
                .filter((c) -> c.id().equals(deletedId)).findFirst().orElseThrow();
        assertThat(deletedRow.status()).isEqualTo(com.feige.v2.social.domain.CommentStatus.DELETED);
        assertThat(deletedRow.persistedBodyForStorage()).as("治理视角给原文").isEqualTo("被删楼层原文");

        // 游标翻页：cursor = 本页最后一条 id → 下一页不含已读行
        String cursor = page.items().get(0).id().value();
        CursorPage<Comment> next = comments.adminPageOfContent(TENANT_A, contentId, cursor, 20);
        assertThat(next.items()).hasSize(1);
        assertThat(next.items().get(0).id()).isEqualTo(page.items().get(1).id());
        assertThat(comments.adminPageOfContent(TENANT_B, contentId, null, 20).items())
                .as("租户谓词强制").isEmpty();
    }

    // ------------------------------------------------------------------ 私信治理视角

    @Test
    @DisplayName("会话治理分页：含被接收方隐藏的请求会话（C 端 INBOX 会漏掉的那类）")
    void adminPageOfParticipantIncludesHiddenRequests() {
        PublicId opener = PublicId.random();
        PublicId receiver = PublicId.random();
        // 先插入（version=1），再走 update 隐藏——聚合的 hideRequest 会推进版本，
        // 带着 version=2 去 insert 会被 requireFreshVersion 拒绝。
        Conversation hidden = Conversation.open(PublicId.random(), TENANT_A, opener, receiver,
                baseTime, true);
        conversations.insert(hidden);
        long expected = hidden.lockVersion();
        hidden.hideRequest(receiver, baseTime.plusSeconds(10));
        conversations.update(hidden, expected);
        Conversation normal = Conversation.open(PublicId.random(), TENANT_A, receiver, PublicId.random(),
                baseTime.plusSeconds(20), false);
        conversations.insert(normal);
        // uk_conversation_pair 是 (participant_a, participant_b) 全局唯一（不含 tenant_id）：
        // 跨租户行必须用不同的用户对，否则撞的是对唯一键而不是租户隔离。
        conversations.insert(Conversation.open(PublicId.random(), TENANT_B, PublicId.random(),
                PublicId.random(), baseTime, false));

        var page = conversations.adminPageOfParticipant(TENANT_A, receiver, null, 20);
        assertThat(page.items()).as("治理视角两条都要可见").hasSize(2);
        assertThat(page.items()).anyMatch((c) -> c.id().equals(hidden.id()) && c.requestHidden());
        // 游标翻页
        var next = conversations.adminPageOfParticipant(TENANT_A, receiver,
                page.items().get(0).id().value(), 20);
        assertThat(next.items()).hasSize(1);
    }

    // ------------------------------------------------------------------ fixtures

    private void seedContent(PublicId contentId) {
        jdbc.update("INSERT INTO content (id, tenant_id, author_id, kind, state, visibility,"
                        + " author_verification, policy_version, created_at, updated_at)"
                        + " VALUES (UNHEX(REPLACE(?, '-', '')), ?, UNHEX(REPLACE(?, '-', '')), 'POST', 'PUBLISHED',"
                        + " 'SCHOOL_ONLY', 'VERIFIED', 1, NOW(6), NOW(6))",
                contentId.value(), TENANT_A, PublicId.random().value());
    }

    private Comment insertComment(PublicId commentId, PublicId contentId, PublicId author,
                                  String body, Instant createdAt) {
        Comment comment = Comment.post(commentId, contentId, TENANT_A, author, false, null,
                VerificationStatus.VERIFIED, body, createdAt);
        comments.insert(comment);
        return comment;
    }

    private void softDelete(Comment comment, PublicId author) {
        long expected = comment.lockVersion();
        comment.softDelete(author, Instant.now());
        comments.update(comment, expected);
    }
}
