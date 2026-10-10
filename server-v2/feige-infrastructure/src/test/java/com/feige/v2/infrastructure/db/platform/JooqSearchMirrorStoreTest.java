package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.port.PolicyFilter;
import com.feige.v2.platform.port.SearchMirrorStore.HotWord;
import com.feige.v2.platform.port.SearchMirrorStore.PolicyFilteredQuery;
import com.feige.v2.platform.port.SearchMirrorStore.ContentGate;
import com.feige.v2.platform.search.SearchDocument;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqSearchMirrorStore} 的语句形状断言：镜像 upsert 是 ON DUPLICATE KEY UPDATE
 * （不是 INSERT IGNORE）、策略条件必须逐项下推进 WHERE、降级关键词做 LIKE 转义、
 * 全量重建游标按 content_id 键集推进。
 */
class JooqSearchMirrorStoreTest {

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);

    private static final Field<byte[]> CONTENT_ID = field(name("content_id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> AUTHOR_ID = field(name("author_id"), byte[].class);
    private static final Field<String> AUTHOR_VERIFICATION = field(name("author_verification"), String.class);
    private static final Field<Long> AUTHOR_SCHOOL_ID = field(name("author_school_id"), Long.class);
    private static final Field<Long> POLICY_VERSION = field(name("policy_version"), Long.class);
    private static final Field<Boolean> ANONYMOUS = field(name("anonymous"), Boolean.class);
    private static final Field<String> SEARCHABLE_TEXT = field(name("searchable_text"), String.class);
    private static final Field<String> EXCERPT_IF_DENIED = field(name("excerpt_if_denied"), String.class);
    private static final Field<byte[]> BOARD_ID = field(name("board_id"), byte[].class);
    private static final Field<String> TOPIC_IDS = field(name("topic_ids"), String.class);
    private static final Field<String> STATE = field(name("state"), String.class);
    private static final Field<Long> ENGAGEMENT_SCORE = field(name("engagement_score"), Long.class);
    private static final Field<LocalDateTime> PUBLISHED_AT = field(name("published_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> INDEXED_AT = field(name("indexed_at"), LocalDateTime.class);
    private static final Field<String> VISIBILITY = field(name("visibility"), String.class);

    private static final Field<?>[] ROW = {CONTENT_ID, TENANT_ID, AUTHOR_ID, AUTHOR_VERIFICATION,
            AUTHOR_SCHOOL_ID, POLICY_VERSION, ANONYMOUS, SEARCHABLE_TEXT, EXCERPT_IF_DENIED, BOARD_ID,
            TOPIC_IDS, STATE, ENGAGEMENT_SCORE, PUBLISHED_AT, INDEXED_AT, VISIBILITY};

    private static final Function<PublicId, byte[]> BYTES = id ->
            com.feige.v2.infrastructure.db.UuidBytes.toBytes(id.uuid());

    private RecordingDatabase db;
    private JooqSearchMirrorStore store;
    private PublicId contentId;
    private PublicId authorId;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        store = new JooqSearchMirrorStore(db.dsl(), Clock.fixed(T0, ZoneOffset.UTC));
        contentId = PublicId.random();
        authorId = PublicId.random();
    }

    private SearchDocument document() {
        return new SearchDocument(contentId, 1L, authorId, VerificationStatus.VERIFIED, 77L, 3L, false,
                "失物招领 蓝色书包", "内容需认证后查看", null, List.of("topic-a", "topic-b"),
                "PUBLISHED", 12L, T0, T0, "PUBLIC");
    }

    private Object[] row() {
        return new Object[] {BYTES.apply(contentId), 1L, BYTES.apply(authorId), "VERIFIED", 77L, 3L,
                false, "失物招领 蓝色书包", "内容需认证后查看", null, "topic-a,topic-b", "PUBLISHED", 12L,
                UTC_T0, UTC_T0, "PUBLIC"};
    }

    @Test
    @DisplayName("upsert：镜像契约是 ON DUPLICATE KEY UPDATE（以最新派生为准），绝不 INSERT IGNORE")
    void upsertIsDuplicateKeyUpdate() {
        store.upsert(document());

        assertThat(db.lastSql()).startsWithIgnoringCase("insert into `search_document_content`");
        assertThat(db.lastSql()).containsIgnoringCase("on duplicate key update");
        assertThat(db.lastSql()).doesNotContainIgnoringCase("insert ignore");
        assertThat(db.lastBindings()).contains("VERIFIED", "失物招领 蓝色书包", "topic-a,topic-b");

        store.upsertBatch(List.of(document()));
        assertThat(db.lastSql()).containsIgnoringCase("on duplicate key update");
    }

    @Test
    @DisplayName("find：镜像行整行还原，topic_ids 拆列、indexed_at 非空")
    void findRoundTrip() {
        db.enqueueRows(ROW, row());

        SearchDocument loaded = store.find(contentId).orElseThrow();

        assertThat(loaded.contentId()).isEqualTo(contentId);
        assertThat(loaded.topicIds()).containsExactly("topic-a", "topic-b");
        assertThat(loaded.verifiedAuthor()).isTrue();
        assertThat(loaded.indexable()).isTrue();
        assertThat(loaded.indexedAt()).isEqualTo(T0);
    }

    @Test
    @DisplayName("query：策略条件逐项下推（租户/状态黑名单/学校范围/认证门槛），关键词 LIKE 转义")
    void queryPushesPolicyConditionsDown() {
        PolicyFilter filter = new PolicyFilter(1L, 3L, Set.of(77L, 78L), true, true, false, null,
                null, Set.of("DELETED", "HIDDEN"));

        List<SearchDocument> hits = store.query(new PolicyFilteredQuery(filter, "书包_100%", 20));

        String where = db.wherePart();
        assertThat(where).contains("`tenant_id` = ?");
        assertThat(where).contains("`state` not in (?, ?)");
        assertThat(where).contains("`author_verification` = ?");
        assertThat(where).contains("`author_school_id` is null").contains("`author_school_id` in (?, ?)");
        assertThat(where).contains("`searchable_text` like ?");
        assertThat(db.lastBindings()).contains("VERIFIED", "DELETED", "HIDDEN", "%书包\\_100\\%%");
        assertThat(hits).isEmpty();
    }

    @Test
    @DisplayName("query：学校范围空集 = 只命中无学校范围的公开文档（收窄不放宽）")
    void queryEmptySchoolScopeNarrows() {
        PolicyFilter filter = new PolicyFilter(1L, 3L, Set.of(), false, false, false, null,
                null, Set.of());

        store.query(new PolicyFilteredQuery(filter, "x", 5));

        String where = db.wherePart();
        assertThat(where).contains("`author_school_id` is null");
        assertThat(where).as("空范围不得再渲染 IN").doesNotContain(" in (");
    }

    @Test
    @DisplayName("query：sameSchoolOnly 下推为作者认证校 = 读者认证校")
    void querySameSchoolOnly() {
        PolicyFilter filter = new PolicyFilter(1L, 3L, Set.of(77L), true, true, true, 77L,
                null, Set.of());

        store.query(new PolicyFilteredQuery(filter, null, 5));

        assertThat(db.wherePart()).contains("`author_school_id` = ?");
        assertThat(db.lastBindings()).contains(77L);
    }

    @Test
    void contentQueryKeepsPublicResultsWhileExcludingGatedForUnverifiedReaders() {
        PolicyFilter filter = new PolicyFilter(1L, 3L, Set.of(), false, false, false, null,
                null, Set.of("HIDDEN"));
        store.query(new PolicyFilteredQuery(filter, "x", null, null, 5, new ContentGate(true, null, 3L)));

        assertThat(db.wherePart()).contains("`tenant_id` = ?", "`policy_version` = ?",
                "`author_school_id` is null", "`state` not in (?)");
        assertThat(db.wherePart()).doesNotContain("`author_verification` = ?");
        assertThat(db.lastBindings()).contains(1L, 3L);
        // excludeGated 的自家注释写的是"被闸文档（含帖级 VERIFIED_ONLY/PRIVATE/FRIENDS_ONLY）对他一律不存在"，
        // 但这一支此前用的是 `visibility` not in ('PRIVATE','FRIENDS_ONLY') —— VERIFIED_ONLY 照样进召回，
        // 而占位摘要本身就是存在性探针。这里必须钉成公开面白名单（NULL + PUBLIC + SCHOOL_ONLY）。
        assertThat(db.wherePart()).contains("`visibility` is null", "`visibility` in (?, ?)");
        assertThat(db.wherePart()).doesNotContain("`visibility` not in");
        assertThat(db.lastBindings()).contains("PUBLIC", "SCHOOL_ONLY");
    }

    @Test
    void modeOffUnverifiedReaderExcludesVerifiedOnlyDocs() {
        // V75 修复：策略 OFF 时此前不加任何闸条件，VERIFIED_ONLY 文档带占位摘要进召回（存在性探针）。
        // 未认证读者：被闸文档一律不可召回，VERIFIED_ONLY 也不例外。
        PolicyFilter filter = new PolicyFilter(1L, 3L, Set.of(), false, false, false, null,
                null, Set.of());
        store.query(new PolicyFilteredQuery(filter, "x", null, null, 5,
                new ContentGate(false, null, 3L, false)));

        assertThat(db.wherePart()).contains("`author_school_id` is null",
                "`visibility` is null", "`visibility` in (?, ?)");
        // 公开面白名单：PRIVATE/FRIENDS_ONLY（及 VERIFIED_ONLY）对未认证读者连占位摘要都不出现
        assertThat(db.lastBindings()).contains("PUBLIC", "SCHOOL_ONLY");
        assertThat(db.wherePart()).doesNotContain("`visibility` <> ?");
    }

    @Test
    void modeOffVerifiedReaderSeesVerifiedOnlyDocsButNeverPrivateFamily() {
        // 已认证读者：VERIFIED_ONLY 精确放行；PRIVATE/FRIENDS_ONLY（visibility 其余取值）仍被排除。
        PolicyFilter filter = new PolicyFilter(1L, 3L, Set.of(), false, false, false, null,
                null, Set.of());
        store.query(new PolicyFilteredQuery(filter, "x", null, null, 5,
                new ContentGate(false, null, 3L, true)));

        assertThat(db.wherePart()).contains("`author_school_id` is null", "`visibility` in (?, ?, ?)");
        assertThat(db.lastBindings()).contains("PUBLIC", "SCHOOL_ONLY", "VERIFIED_ONLY");
        assertThat(db.wherePart()).doesNotContain("`visibility` <> ?");
    }

    @Test
    void contentQueryIncludesPublicAndSameSchoolGatedWithoutWideningTenant() {
        PolicyFilter filter = new PolicyFilter(1L, 3L, Set.of(), false, true, false, null,
                null, Set.of());
        store.query(new PolicyFilteredQuery(filter, "x", null, null, 5, new ContentGate(false, 77L, 3L)));

        assertThat(db.wherePart()).contains("`tenant_id` = ?", "`author_school_id` is null",
                "`author_school_id` = ?", "`visibility` not in (?, ?)");
        assertThat(db.lastBindings()).contains(1L, 77L, "PRIVATE", "FRIENDS_ONLY");
    }

    @Test
    void contentQueryAllowsVerifiedOnlyAcrossSchoolsAndAppliesBoardAndKeyset() {
        PolicyFilter filter = new PolicyFilter(1L, 3L, Set.of(), false, true, false, null,
                null, Set.of());
        PublicId board = PublicId.random();
        PublicId cursor = PublicId.random();
        // V75 语义修正：策略 OFF 不再"无闸全放"（那会把 PRIVATE/FRIENDS_ONLY/VERIFIED_ONLY
        // 连占位摘要一起召回）。已认证读者：非闸文档 + 帖级 VERIFIED_ONLY 可召回。
        store.query(new PolicyFilteredQuery(filter, "x", board, "12:" + cursor.value(), 5,
                new ContentGate(false, null, 3L, true)));

        assertThat(db.wherePart()).contains("`tenant_id` = ?", "`policy_version` = ?", "`board_id` = ?",
                "`engagement_score` < ?", "`content_id` < ?",
                "`author_school_id` is null", "`visibility` in (?, ?, ?)");
        assertThat(db.wherePart()).doesNotContain("`author_verification` = ?");
        assertThat(db.lastBindings()).contains(BYTES.apply(board), BYTES.apply(cursor), "VERIFIED_ONLY");
        assertThat(db.lastSql()).contains("order by `engagement_score` desc, `content_id` desc");
    }

    @Test
    @DisplayName("query 无条件对象在类型层面就不存在（PolicyFilteredQuery 强制携带 filter）")
    void queryRequiresFilter() {
        assertThatThrownBy(() -> new PolicyFilteredQuery(null, "x", 5))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("禁止无条件全量读取");
    }

    @Test
    @DisplayName("scan：全量重建游标按 content_id 升序键集推进，禁用 offset")
    void scanByKeyset() {
        PublicId after = PublicId.random();
        db.enqueueRows(ROW, row());

        CursorPage<SearchDocument> page = store.scan(after, 1);

        assertThat(db.wherePart()).contains("`content_id` > ?");
        assertThat(db.lastBindings()).contains(BYTES.apply(after));
        assertThat(db.lastSql()).containsIgnoringCase("order by").containsIgnoringCase("limit ?");
        assertThat(page.hasMore()).isFalse();
        assertThat(page.items()).hasSize(1);
    }

    @Test
    @DisplayName("delete/countAll：镜像删除按主键，计数 NULL 按 0")
    void deleteAndCount() {
        store.delete(contentId);
        assertThat(db.wherePart()).contains("`content_id` = ?");

        assertThat(store.countAll()).isZero();
    }

    @Test
    @DisplayName("热词：记录走 (tenant, word, bucket_date) 累加的 ON DUPLICATE KEY UPDATE，屏蔽按词全量更新")
    void hotWordUpsertAndBlock() {
        store.recordHotWord(1L, "书包", T0, 2L);

        assertThat(db.lastSql()).startsWithIgnoringCase("insert into `search_hot_word`");
        assertThat(db.lastSql()).containsIgnoringCase("on duplicate key update");
        // 冲突分支里的"当前行"必须带表名限定：jOOQ 把插入值渲染成 `as excluded` 行别名后，
        // 不限定的 `hits` 在 MySQL 8 上是歧义列（ERROR 1052），空表首条 insert 也会报。
        assertThat(db.lastSql()).contains("`hits` = (`search_hot_word`.`hits` + ?)");
        assertThat(db.lastBindings()).contains("书包", 2L);

        store.blockHotWord(1L, "书包");
        assertThat(db.setPart()).contains("`blocked` = ?");
        assertThat(db.wherePart()).contains("`tenant_id` = ?").contains("`word` = ?");
    }

    @Test
    @DisplayName("hotWords：按词聚合求和、屏蔽位随行返回、按命中降序")
    void hotWordsAggregate() {
        db.enqueueRows(new Field<?>[] {field(name("word"), String.class), field(name("hits"),
                        java.math.BigDecimal.class), field(name("blocked"), Boolean.class)},
                new Object[] {"书包", new java.math.BigDecimal(9), false});

        List<HotWord> words = store.hotWords(1L, T0, 10);

        assertThat(db.wherePart()).contains("`tenant_id` = ?").contains("`bucket_date` >= ?");
        assertThat(db.lastSql()).containsIgnoringCase("group by");
        assertThat(words).containsExactly(new HotWord("书包", 9L, false));
    }
}
