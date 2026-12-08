package com.feige.v2.infrastructure.db.content;

import static com.feige.v2.infrastructure.db.content.ContentRejections.assertRejected;
import static com.feige.v2.infrastructure.db.content.ContentRows.BODY;
import static com.feige.v2.infrastructure.db.content.ContentRows.REPOST_NOTE;
import static com.feige.v2.infrastructure.db.content.ContentRows.REVIEW_REASON;
import static com.feige.v2.infrastructure.db.content.ContentRows.ROW;
import static com.feige.v2.infrastructure.db.content.ContentRows.TENANT;
import static com.feige.v2.infrastructure.db.content.ContentRows.T1;
import static com.feige.v2.infrastructure.db.content.ContentRows.TITLE;
import static com.feige.v2.infrastructure.db.content.ContentRows.fresh;
import static com.feige.v2.infrastructure.db.content.ContentRows.published;
import static com.feige.v2.infrastructure.db.content.ContentRows.publishedRow;
import static com.feige.v2.infrastructure.db.content.ContentRows.repost;
import static org.assertj.core.api.Assertions.assertThat;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.content.domain.Content;
import com.feige.v2.content.domain.ContentListQuery;
import com.feige.v2.content.domain.ContentRecord;
import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.content.domain.MediaRef;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.infrastructure.db.UuidBytes;

/**
 * {@link JooqContentRepository} 的 SQL 与映射断言。23 字段可变聚合最容易被写坏的三处：
 * CAS 谓词带期望版本、join 表随写重读、正文/附言/失物招领密文 AAD 绑内容 ID。
 */
class JooqContentRepositoryTest {

    private final ContentRows.World world = new ContentRows.World();
    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqContentRepository repository = new JooqContentRepository(db.dsl(), world.cipher);

    @Test
    @DisplayName("insert 绑定全部事实列：正文密文可按行 AAD 解回原文、join 表两语句落话题与媒体")
    void insertBindsFullRowAndJoins() {
        ContentRecord record = published(world, 1L, 1L);

        repository.insert(record);

        // 语句序：主行 insert → join 表整体重写（先清后插：delete topic/media/poll_option → insert topic/media；
        // 非投票帖的 poll_option 只删不插，故 6 条）。
        assertThat(db.statementCount()).isEqualTo(6);
        RecordingDatabase.Executed insert = db.executed().get(0);
        assertThat(insert.sql()).containsIgnoringCase("insert into `content`");
        assertThat(insert.sql()).doesNotContainIgnoringCase("on duplicate key");
        Object[] bindings = insert.bindings();
        // 枚举/默认值绑定齐：类型、状态、审核列、reply_policy 默认、CAS 初版。
        assertThat(bindings).contains("POST", "PUBLISHED", "LOST", "APPROVED", "ADMIN_CONFIRMED",
                "ANYONE", "SCHOOL_ONLY", 1L, 1L, 3L);
        // 标题走明文列（V1 基线即 VARCHAR(200) NULL），正文/附言/失物招领才走密文。
        assertThat(bindings).contains(TITLE);
        // 正文密文按 AAD 解回原文；明文绝不出现在任何绑定里。
        assertThat(openBinding(bindings, JooqContentRepository.bodyAad(world.contentId))).isEqualTo(BODY);
        assertThat(openBinding(bindings, JooqContentRepository.repostNoteAad(world.contentId)))
                .isEqualTo(REPOST_NOTE);
        assertThat(String.valueOf(Arrays.deepToString(bindings))).doesNotContain(BODY);
        // join 表：先清空旧行再落新行（V57 起含投票选项表），话题 1 行 + 媒体 1 行（带 position 与 MediaRef 规格）。
        assertThat(db.executed().get(1).sql()).containsIgnoringCase("delete from `content_topic`");
        assertThat(db.executed().get(2).sql()).containsIgnoringCase("delete from `content_media`");
        assertThat(db.executed().get(3).sql()).containsIgnoringCase("delete from `content_poll_option`");
        assertThat(db.executed().get(4).sql()).containsIgnoringCase("insert into `content_topic`");
        assertThat(ContentRows.bindingsContainId(db.executed().get(4).bindings(), world.topicId)).isTrue();
        assertThat(db.executed().get(5).sql()).containsIgnoringCase("insert into `content_media`");
        assertThat(db.executed().get(5).bindings()).contains("IMAGE", 2048L, 0);
        // 非投票帖：语句序里 poll_option 只删除不插入（空列表零插行）
        assertThat(db.statementCount()).isEqualTo(6);
    }

    @Test
    @DisplayName("insert 唯一键冲突：1062 翻译成 CONFLICT 并带索引明细，且不再写 join 表")
    void insertDuplicateBecomesConflict() {
        db.enqueueDuplicateKey("content.PRIMARY");

        assertRejected(ErrorCode.CONFLICT, "content.PRIMARY", () -> repository.insert(published(world, 1L, 1L)));

        assertThat(db.statementCount()).as("主行冲突后不得继续写 join 表").isEqualTo(1);
    }

    @Test
    @DisplayName("update 的 CAS 谓词带期望版本，SET 不含 immutable 可见性快照列")
    void updateCarriesCasPredicate() {
        Content content = Content.restore(published(world, 6L, 2L));

        repository.update(content, 5L);

        RecordingDatabase.Executed update = lastUpdate();
        assertThat(update.wherePart()).contains("`version` = ?");
        Object[] bindings = update.bindings();
        assertThat(bindings[bindings.length - 1]).as("末位绑定是 CAS 期望版本").isEqualTo(5L);
        // 可见性快照 immutable：SET 里不得出现列名恰好为 policy_version/visibility 的赋值
        // （review_policy_version 是审核事实列，允许出现，因此按"`列名` ="精确匹配而不是子串）。
        assertThat(update.setPart()).doesNotContain("`policy_version` =")
                .doesNotContain("`visibility` =")
                .doesNotContain("`anonymous` =")
                .doesNotContain("`author_verification` =")
                .doesNotContain("`author_id` =")
                .doesNotContain("`created_at` =")
                .as("可见性快照 immutable，不在 UPDATE SET 里");
    }

    @Test
    @DisplayName("CAS 0 行 + 行还在：OPTIMISTIC_LOCK_CONFLICT，并报出库内版本；不重写 join 表")
    void updateCasConflictReportsDbVersion() {
        Content content = Content.restore(published(world, 6L, 2L));
        db.enqueueUpdateCount(0);
        Field<Long> version = field(name("content", "version"), Long.class);
        db.enqueueRows(new Field<?>[] {version}, new Object[] {9L});

        assertRejected(ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "version=5", () -> repository.update(content, 5L));

        assertThat(db.statementCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("CAS 0 行 + 行没了：RESOURCE_NOT_FOUND 而不是笼统的乐观锁")
    void updateMissingRowReportsNotFound() {
        Content content = Content.restore(published(world, 6L, 2L));
        db.enqueueUpdateCount(0);
        db.enqueueEmptySelect();

        assertRejected(ErrorCode.RESOURCE_NOT_FOUND, "内容不存在", () -> repository.update(content, 5L));
    }

    @Test
    @DisplayName("版本不连续直接拒绝：不产生任何 SQL")
    void updateRejectsVersionGap() {
        Content content = Content.restore(published(world, 6L, 2L));

        assertRejected(ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "版本不连续", () -> repository.update(content, 4L));

        assertThat(db.statementCount()).isZero();
    }

    @Test
    @DisplayName("findById 全列往返：正文/附言/失物招领/审核结论/媒体规格/话题/版本全部还原")
    void findByIdRoundTripsEveryFieldGroup() {
        db.enqueueRows(ROW, publishedRow(world, 7L, 3L));
        // join 表行必须带仓储投影的全部列（行内按列名取值，缺列在 jOOQ 里直接炸）。
        Field<byte[]> topicContent = field(name("content_topic", "content_id"), byte[].class);
        Field<byte[]> topicField = field(name("content_topic", "topic_id"), byte[].class);
        db.enqueueRows(new Field<?>[] {topicContent, topicField},
                new Object[] {UuidBytes.toBytes(world.contentId.uuid()), UuidBytes.toBytes(world.topicId.uuid())});
        Field<byte[]> mediaContent = field(name("content_media", "content_id"), byte[].class);
        Field<byte[]> mediaId = field(name("content_media", "media_id"), byte[].class);
        Field<String> mediaKind = field(name("content_media", "media_kind"), String.class);
        Field<Long> mediaSize = field(name("content_media", "size_bytes"), Long.class);
        Field<Integer> mediaDuration = field(name("content_media", "duration_seconds"), Integer.class);
        Field<Integer> mediaPosition = field(name("content_media", "position"), Integer.class);
        db.enqueueRows(new Field<?>[] {mediaContent, mediaId, mediaKind, mediaSize, mediaDuration, mediaPosition},
                new Object[] {UuidBytes.toBytes(world.contentId.uuid()), UuidBytes.toBytes(world.mediaId.uuid()),
                        "IMAGE", 2048L, null, 0});

        Optional<ContentRecord> loaded = repository.findRecordById(world.contentId);

        assertThat(loaded).isPresent();
        ContentRecord record = loaded.get();
        assertThat(record.body()).isEqualTo(BODY);
        assertThat(record.repostNote()).isEqualTo(REPOST_NOTE);
        assertThat(record.lostAndFound()).isNotNull();
        assertThat(record.lostAndFound().itemCategory()).isEqualTo("钥匙");
        assertThat(record.lostAndFound().orientation())
                .isEqualTo(com.feige.v2.content.domain.LostAndFoundInfo.Orientation.LOST);
        assertThat(record.lostAndFound().resolved()).isTrue();
        assertThat(record.lostAndFound().resolvedBy()).isEqualTo(world.authorId);
        assertThat(record.review()).isNotNull();
        assertThat(record.review().reason()).isEqualTo(REVIEW_REASON);
        assertThat(record.review().policyVersion()).isEqualTo(3L);
        assertThat(record.revision()).isEqualTo(3L);
        assertThat(record.lockVersion()).isEqualTo(7L);
        assertThat(record.collapsed()).isTrue();
        assertThat(record.pinned()).isTrue();
        assertThat(record.topicIds()).containsExactly(world.topicId);
        assertThat(record.media()).hasSize(1);
        assertThat(record.media().get(0).kind()).isEqualTo(MediaRef.Kind.IMAGE);
        assertThat(record.media().get(0).sizeBytes()).isEqualTo(2048L);
        assertThat(record.visibility().authorPseudonymId()).isEqualTo(world.pseudonymId);
        assertThat(record.visibility().policyVersion()).isEqualTo(5L);
        assertThat(record.deletedAt()).isNull();

        Content restored = Content.restore(record);
        assertThat(restored.status()).isEqualTo(ContentStatus.PUBLISHED);
        assertThat(restored.updatedAt()).isEqualTo(T1);
    }

    @Test
    @DisplayName("审核队列：谓词收窄 state=UNDER_REVIEW + tenant，排序 id DESC，limit+1 探测出游标")
    void reviewQueueAddsStatePredicateAndProbes() {
        db.enqueueRows(ROW, publishedRow(world, 7L, 3L), publishedRow(world, 8L, 4L));

        CursorPage<Content> page = repository.list(ContentListQuery.reviewQueue(TENANT, null, 1));

        assertThat(db.wherePartAt(0)).contains("`tenant_id` = ?").contains("`state` = ?");
        assertThat(db.bindingsAt(0)).contains("UNDER_REVIEW", TENANT);
        assertThat(db.sqlAt(0)).containsIgnoringCase("order by").containsIgnoringCase("limit");
        assertThat(db.sqlAt(0)).doesNotContainIgnoringCase("offset");
        assertThat(page.items()).hasSize(1);
        assertThat(page.hasMore()).isTrue();
        assertThat(ContentValues.decodeCursor(page.nextCursor(), TENANT,
                ContentListQuery.Scope.REVIEW_QUEUE))
                .as("游标 = 本页最后一条的 ID，可被仓储自解码").isEqualTo(page.items().get(0).id());
        assertThat(db.executed().get(1).sql()).containsIgnoringCase("content_topic");
    }

    @Test
    @DisplayName("话题列表：EXISTS 子查询落在 content_topic，不 join")
    void topicScopeUsesExistsSubquery() {
        db.enqueueRows(ROW, publishedRow(world, 7L, 3L));

        repository.list(new ContentListQuery(ContentListQuery.Scope.TOPIC, TENANT, null, null,
                world.topicId, null, 10, true));

        assertThat(db.sqlAt(0)).containsIgnoringCase("exists");
        assertThat(db.sqlAt(0)).containsIgnoringCase("content_topic");
        assertThat(db.wherePartAt(0)).contains("`topic_id` = ?");
        assertThat(ContentRows.bindingsContainId(db.bindingsAt(0), world.topicId)).isTrue();
    }

    @Test
    @DisplayName("FOLLOWING scope：按租户、关注者、有效关注关系筛选，并保持 keyset 游标")
    void followingScopeUsesTenantScopedActiveFollowExists() {
        db.enqueueRows(ROW, publishedRow(world, 7L, 3L), publishedRow(world, 8L, 4L));
        PublicId viewerId = PublicId.random();
        String cursor = ContentValues.encodePinnedCursor(TENANT, ContentListQuery.Scope.FOLLOWING,
                true, false, PublicId.random());

        CursorPage<Content> page = repository.list(ContentListQuery.following(TENANT, viewerId, cursor, 1));

        assertThat(db.sqlAt(0)).containsIgnoringCase("exists")
                .containsIgnoringCase("follow_fact")
                .containsIgnoringCase("order by")
                .doesNotContainIgnoringCase("offset");
        assertThat(db.wherePartAt(0)).contains("`tenant_id` = ?")
                .contains("`follower_id` = ?")
                .contains("`followee_id` = `content`.`author_id`")
                .contains("`revoked_at` is null")
                .contains("`pinned`")
                .contains("`id` < ?");
        assertThat(db.bindingsAt(0)).contains(TENANT);
        assertThat(ContentRows.bindingsContainId(db.bindingsAt(0), viewerId)).isTrue();
        assertThat(page.items()).hasSize(1);
        assertThat(page.hasMore()).isTrue();
    }

    @Test
    @DisplayName("作者主页/作者中心：AUTHOR_HOME 在 SQL 排除 DELETED，避免软删行挤掉整页")
    void authorHomeExcludesDeletedInSql() {
        db.enqueueRows(ROW, publishedRow(world, 7L, 3L));

        repository.listRecords(ContentListQuery.authorHome(TENANT, PublicId.random(), null, 10));

        assertThat(db.wherePartAt(0)).contains("`state` <> ?");
        assertThat(db.bindingsAt(0)).contains(TENANT, "DELETED");
    }

    @Test
    @DisplayName("游标续页：公共流复合 keyset (pinned, id) 谓词；伪造游标在解码处直接拒绝，进不了 SQL")
    void cursorKeysetAndRejection() {
        db.enqueueRows(ROW, publishedRow(world, 7L, 3L));
        PublicId cursorId = PublicId.random();
        String cursor = ContentValues.encodePinnedCursor(TENANT, ContentListQuery.Scope.FEED,
                true, false, cursorId);

        repository.list(ContentListQuery.feed(TENANT, cursor, 10));

        // 公共流 ORDER BY pinned DESC, id DESC：游标 pinned=true 时 keyset = (pinned=false OR (pinned=true AND id<cursor))
        assertThat(db.wherePartAt(0)).contains("`pinned`").contains("`id` < ?");
        assertThat(ContentRows.bindingsContainId(db.bindingsAt(0), cursorId)).isTrue();

        String forged = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("not-a-uuid".getBytes(StandardCharsets.US_ASCII));
        assertRejected(ErrorCode.VALIDATION_FAILED, "游标",
                () -> repository.list(ContentListQuery.feed(TENANT, forged, 10)));
    }

    @Test
    @DisplayName("F1 跨流复用拒绝：关注流游标翻推荐流、他租户游标翻本租户，都在解码处 400")
    void cursorIsBoundToTenantAndScope() {
        PublicId cursorId = PublicId.random();
        String feedCursor = ContentValues.encodeCursor(TENANT, ContentListQuery.Scope.FEED, cursorId);

        // 同流同租户：放行（上面的续页用例已覆盖，这里只验拒绝面）
        assertRejected(ErrorCode.VALIDATION_FAILED, "游标与当前查询不匹配",
                () -> repository.list(ContentListQuery.following(TENANT, PublicId.random(), feedCursor, 10)));
        assertRejected(ErrorCode.VALIDATION_FAILED, "游标与当前查询不匹配",
                () -> repository.list(ContentListQuery.feed(TENANT + 1, feedCursor, 10)));
        // 作者主页与话题流同样互不通用
        assertRejected(ErrorCode.VALIDATION_FAILED, "游标与当前查询不匹配",
                () -> repository.list(ContentListQuery.authorHome(TENANT, PublicId.random(), feedCursor, 10)));
        // 拒绝发生在解码处：一条 SQL 都没发出去
        assertThat(db.executed()).as("跨流游标进不了 SQL").isEmpty();
    }

    @Test
    @DisplayName("热门流：PUBLISHED 收窄 + 近 14 天窗口，热度分三子查询（浏览/表态/回复）进 SELECT 与 ORDER BY")
    void hotListOrdersByLiveScore() {
        db.enqueueRows(hotRow(42L), hotTuple(publishedRow(world, 7L, 3L), 42L));

        CursorPage<com.feige.v2.content.port.ContentRepository.ScoredContent> page =
                repository.hotList(ContentListQuery.hot(TENANT, null, 10));

        String sql = db.at(0).normalised();
        assertThat(sql).contains("from `content`");
        // 与公共信息流同口径：只收 PUBLISHED；窗口由库内 UTC 表达式给出（无绑定参数）。
        assertThat(db.bindingsAt(0)).contains(TENANT, "PUBLISHED");
        assertThat(sql).contains("content_fact").contains("content_reaction").contains("content_comment");
        assertThat(sql).contains("order by").contains("`published_at`");
        assertThat(page.items()).hasSize(1);
        // 第 43 列实时分随行带回出口，不再二次查库。
        assertThat(page.items().get(0).hotScore()).isEqualTo(42L);
    }

    @Test
    @DisplayName("热门流复合 keyset (score, id) 谓词；时间线游标翻热门流在解码处拒绝")
    void hotCursorKeysetAndCrossStreamRejection() {
        db.enqueueRows(hotRow(42L), hotTuple(publishedRow(world, 7L, 3L), 42L));
        PublicId cursorId = PublicId.random();
        String cursor = ContentValues.encodeHotCursor(TENANT, ContentListQuery.Scope.HOT, 42L, false, cursorId);

        repository.hotList(ContentListQuery.hot(TENANT, cursor, 10));

        // keyset = score < 42 OR (score = 42 AND id < cursor)：分数谓词与 id 决胜同时进 WHERE。
        assertThat(db.bindingsAt(0)).contains(42L);
        assertThat(ContentRows.bindingsContainId(db.bindingsAt(0), cursorId)).isTrue();

        // 时间线（pinned/id）游标翻热门流：流键不同，解码即拒，进不了 SQL。
        String feedCursor = ContentValues.encodePinnedCursor(TENANT, ContentListQuery.Scope.FEED, true, false,
                cursorId);
        assertRejected(ErrorCode.VALIDATION_FAILED, "游标与当前查询不匹配",
                () -> repository.hotList(ContentListQuery.hot(TENANT, feedCursor, 10)));
    }

    /** 热门流返回列 = ROW + 实时分列（生产 SELECT 比公共列表多一列，录制行必须同形，否则 MockResultSet 下标越界）。 */
    private static Field<?>[] hotRow(long score) {
        Field<?>[] fields = Arrays.copyOf(ROW, ROW.length + 1);
        fields[ROW.length] = field(name("hot_score"), Long.class);
        return fields;
    }

    private static Object[] hotTuple(Object[] row, long score) {
        Object[] tuple = Arrays.copyOf(row, row.length + 1);
        tuple[row.length] = score;
        return tuple;
    }

    @Test
    @DisplayName("内容类型筛选：在租户谓词旁追加 kind，并保留 keyset 游标")
    void kindFilterUsesTenantScopedPredicate() {
        db.enqueueRows(ROW, publishedRow(world, 7L, 3L));

        repository.list(ContentListQuery.feed(TENANT, null, 10, ContentType.QUESTION));

        assertThat(db.wherePartAt(0)).contains("`tenant_id` = ?").contains("`kind` = ?");
        assertThat(db.bindingsAt(0)).contains(TENANT, "QUESTION");
    }

    @Test
    @DisplayName("stale 策略重算分页：脏集合收敛在镜像侧（镜像版本落后才入选），按 id 倒序游标化")
    void stalePolicyVersionPredicate() {
        db.enqueueRows(ROW, publishedRow(world, 7L, 3L));

        CursorPage<Content> page = repository.listStalePolicyVersion(TENANT, 6L, null, 5);

        // 论坛 P1-N3：content.policy_version 是不回写的可见性快照，不能当脏谓词（脏集合永不缩小）；
        // 镜像行重算即改写自身版本，按"镜像版本落后"挑选才能收敛。
        // 主语句在 at(0)——hydrate 的媒体补查会追加后续语句，last() 不是它
        String sql = db.at(0).normalised();
        assertThat(sql).contains("from `content`");
        assertThat(sql).contains("search_document_content");
        assertThat(sql).contains("`m`.`policy_version` < ?");
        assertThat(sql).contains("`content`.`tenant_id` = ?");
        assertThat(db.bindingsAt(0)).contains(TENANT, 6L);
        assertThat(page.items()).hasSize(1);
        assertThat(page.hasMore()).isFalse();
        assertThat(page.nextCursor()).isNull();
    }

    @Test
    @DisplayName("转发聚合不变式：repostOf 与附言绑定转发类型，附言密文 AAD 与正文独立")
    void repostAggregateInvariants() {
        ContentRecord record = repost(world);

        assertThat(record.type()).isEqualTo(com.feige.v2.content.domain.ContentType.REPOST);
        assertThat(record.repostOf()).isEqualTo(world.repostOfId);
        assertThat(record.repostNote()).isEqualTo(REPOST_NOTE);
        assertThat(fresh(world).repostNote()).as("非转发不得携带附言").isNull();
        byte[] sealedNote = world.cipher.encrypt(REPOST_NOTE,
                JooqContentRepository.repostNoteAad(world.contentId));
        assertThat(world.cipher.decryptToText(sealedNote, JooqContentRepository.repostNoteAad(world.contentId)))
                .isEqualTo(REPOST_NOTE);
        org.assertj.core.api.Assertions.assertThatExceptionOfType(IllegalStateException.class)
                .as("附言密文不可以用正文 AAD 解开（AAD 混用即解密失败）")
                .isThrownBy(() -> world.cipher.decryptToText(sealedNote,
                        JooqContentRepository.bodyAad(world.contentId)));
    }

    /** 从绑定里找出能用给定 AAD 解开的密文并解密：AES-GCM 随机 IV，不能按位置或字节比对。 */
    private String openBinding(Object[] bindings, String aad) {
        for (Object binding : bindings) {
            if (binding instanceof byte[] candidate) {
                try {
                    return world.cipher.decryptToText(candidate, aad);
                } catch (RuntimeException ignored) {
                    // 不是这个 AAD 的密文，继续找。
                }
            }
        }
        throw new AssertionError("绑定里找不到能用 AAD " + aad + " 解开的密文");
    }

    private RecordingDatabase.Executed lastUpdate() {
        List<RecordingDatabase.Executed> updates = db.executed().stream()
                .filter(executed -> executed.sql().toLowerCase(java.util.Locale.ROOT).startsWith("update"))
                .toList();
        assertThat(updates).isNotEmpty();
        return updates.get(updates.size() - 1);
    }
}
