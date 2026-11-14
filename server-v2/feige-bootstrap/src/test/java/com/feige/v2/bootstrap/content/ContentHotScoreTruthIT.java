package com.feige.v2.bootstrap.content;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.feige.v2.content.domain.Content;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.db.content.JooqContentEngagementQuery;
import com.feige.v2.infrastructure.db.content.JooqContentRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.testutil.V2TestSchemas;

/**
 * 热门流的浏览计数口径（真库）。
 *
 * <p>为什么必须有真库这一级：热度分是相关子查询拼出来的 SQL，行数口径的对错只体现在
 * "把行真插进去再让 SQL 自己算"的结果上——内存替身按语句形状断言照不见"少写一个
 * {@code counted = 1}"这类条件，也照不见"同一个人留了五行 VIEW 事实被算成五个人"。
 *
 * <p>这里钉住两条：浏览按 <b>actor 去重</b>（自己刷自己不能推高热度），且
 * <b>counted = 0</b> 的被拒读取不参与任何计数（事实表专门留痕这一类）。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("热门流浏览计数（真库）：按人去重 + 被拒读取不计")
class ContentHotScoreTruthIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final byte[] CIPHER_KEY = new byte[32];
    private static final long TENANT = 8101L;
    private static final String BODY = "正文：今晚八点东门集合。";

    static {
        Arrays.fill(CIPHER_KEY, (byte) 0x37);
    }

    private static JdbcTemplate jdbc;
    private static JooqContentRepository contents;
    private static JooqContentEngagementQuery engagement;

    @BeforeAll
    static void wire() {
        DriverManagerDataSource dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("Flyway 必须真的跑过").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        contents = new JooqContentRepository(DSL.using(dataSource, SQLDialect.MYSQL),
                new AesGcmCipher(CIPHER_KEY));
        engagement = new JooqContentEngagementQuery(DSL.using(dataSource, SQLDialect.MYSQL));
    }

    private static Content publishedPost() {
        PublicId contentId = PublicId.random();
        PublicId authorId = PublicId.random();
        ContentVisibilitySnapshot visibility = new ContentVisibilitySnapshot(contentId, TENANT, authorId,
                VerificationStatus.VERIFIED, TENANT, false, PublicId.random(),
                ContentVisibilitySnapshot.Visibility.SCHOOL_ONLY, 1L);
        Instant now = Instant.now();
        TimeProvider clock = TimeProvider.fixed(now);
        Content draft = Content.create(new Content.NewContent(contentId, TENANT, authorId, ContentType.POST,
                PublicId.random(), "热榜计数用帖", Set.of(), List.of(), BODY, null, null, null, null, List.of()),
                visibility, clock);
        // POST 必须先过审才可发布（聚合内硬规则）；真库 IT 走完整状态机，不用 SQL 直改状态绕过它。
        // published_at 必须是"近 14 天内"才进 HOT 候选窗口，所以用真实当前时间送审+过审。
        // POST 建出来就在 UNDER_REVIEW（create 已自动送审），这里只回草稿，过审在用例里分两步做：
        // 先按 version=1 入库，再 approve 拿到 version=2 的 PUBLISHED 行做 CAS 更新（insert 只收 version=1）。
        return draft;
    }

    /** 直接插事实行：同一个人多次浏览各有幂等键（含秒级时间戳），所以物理上确实是多行。 */
    private static void insertView(PublicId contentId, PublicId actorId, boolean counted) {
        jdbc.update("INSERT INTO content_fact (fact_id, tenant_id, content_id, actor_id, kind,"
                + " scoped_idempotency_key, counted, occurred_at) VALUES (?, ?, ?, ?, 'VIEW', ?, ?, ?)",
                rowKey(PublicId.random()), TENANT, rowKey(contentId), rowKey(actorId),
                "VIEW:" + contentId.value() + ":" + actorId.value() + ":" + PublicId.random().value(),
                counted ? 1 : 0,
                java.time.LocalDateTime.now(ZoneOffset.UTC));
    }

    private static byte[] rowKey(PublicId id) {
        return UuidBytes.toBytes(id.value());
    }

    @Test
    @DisplayName("同一个人刷 4 次只算 1 个浏览，被拒读取（counted=0）完全不进热度分")
    void hotScoreCountsDistinctViewersAndIgnoresDeniedReads() {
        Content draft = publishedPost();
        contents.insert(draft.toRecord());
        Content post = draft.approve(com.feige.v2.content.domain.ReviewRecord.approved(
                PublicId.random(), Instant.now(), "测试过审",
                com.feige.v2.content.domain.ReviewRecord.EvidenceType.MANUAL, 1L),
                TimeProvider.fixed(Instant.now()));
        contents.update(post, 1L);

        PublicId fan = PublicId.random();
        PublicId passerby = PublicId.random();
        PublicId blocked = PublicId.random();
        insertView(post.id(), fan, true);
        insertView(post.id(), fan, true);
        insertView(post.id(), fan, true);
        insertView(post.id(), fan, true);
        insertView(post.id(), passerby, true);
        insertView(post.id(), blocked, false);

        List<com.feige.v2.content.port.ContentRepository.ScoredContent> rows =
                contents.hotList(new com.feige.v2.content.domain.ContentListQuery(
                        com.feige.v2.content.domain.ContentListQuery.Scope.HOT, TENANT, null, null,
                        null, null, 20, false)).items();

        long scoreOfPost = rows.stream()
                .filter(row -> row.content().id().equals(post.id()))
                .mapToLong(com.feige.v2.content.port.ContentRepository.ScoredContent::hotScore)
                .findFirst()
                .orElseThrow(() -> new AssertionError("刚发布的帖子必须出现在 HOT 候选里（14 天窗口）"));

        assertThat(scoreOfPost).as("4 次同人浏览 + 1 次他人浏览 = 2 个 UV；被拒的 1 次不计")
                .isEqualTo(2L);

        assertThat(engagement.scoreOf(post.id())).as("详情页热度分的三计数与热榜同一公式，也必须按人去重")
                .isEqualTo(2L);
    }
}
