package com.feige.v2.infrastructure.db.social;

import static com.feige.v2.infrastructure.db.social.V2Rejections.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.jooq.exception.DataAccessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.Comment;
import com.feige.v2.social.domain.CommentStatus;

/**
 * {@link JooqCommentRepository} 的 SQL 与映射断言：内容快照继承、正文 AAD、
 * CAS 谓词、1062 显式分类、顶层/楼中楼 keyset 分页（limit+1 探测）。
 */
class JooqCommentRepositoryTest {

    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> CONTENT_ID = field(name("content_id"), byte[].class);
    private static final Field<byte[]> PARENT_ID = field(name("parent_id"), byte[].class);
    private static final Field<byte[]> ROOT_ID = field(name("root_id"), byte[].class);
    private static final Field<byte[]> AUTHOR_ID = field(name("author_id"), byte[].class);
    private static final Field<byte[]> BODY = field(name("body_ciphertext"), byte[].class);
    private static final Field<Boolean> ANONYMOUS = field(name("anonymous"), Boolean.class);
    private static final Field<byte[]> PSEUDONYM = field(name("author_pseudonym_id"), byte[].class);
    private static final Field<String> ANON_ALIAS = field(name("anon_alias"), String.class);
    private static final Field<String> ANON_AVATAR_KEY = field(name("anon_avatar_key"), String.class);
    private static final Field<String> VERIFICATION = field(name("author_verification"), String.class);
    private static final Field<String> STATE = field(name("state"), String.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> DELETED_AT = field(name("deleted_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);
    /** 适配器给楼中楼计数子查询起了别名 reply_count：Record 按名字匹配。 */
    private static final Field<Integer> REPLY_COUNT = field(name("reply_count"), Integer.class);
    private static final Field<Long> CONTENT_POLICY_VERSION = field(name("policy_version"), Long.class);
    private static final Field<Long> CONTENT_VERIFICATION_SCHOOL =
            field(name("author_verification_school_id"), Long.class);

    // 与 JooqCommentRepository.COLUMNS 同序：P0-3 的 reply_to_account_id 插在 AUTHOR_ID 后。
    private static final Field<?>[] ROW = {ID, TENANT_ID, CONTENT_ID, PARENT_ID, ROOT_ID, AUTHOR_ID,
            field(name("reply_to_account_id"), byte[].class), field(name("reply_to_comment_id"), byte[].class), BODY, ANONYMOUS,
            PSEUDONYM, ANON_ALIAS, ANON_AVATAR_KEY, VERIFICATION, STATE, CREATED_AT, DELETED_AT, VERSION, REPLY_COUNT};

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);
    private static final AesGcmCipher CIPHER = new AesGcmCipher(new byte[32]);

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqCommentRepository repository = new JooqCommentRepository(db.dsl(), CIPHER);

    private Comment comment() {
        return Comment.post(PublicId.random(), PublicId.random(), 7301L, PublicId.random(), false, null,
                VerificationStatus.VERIFIED, "评论正文", T0);
    }

    @Test
    @DisplayName("作者历史匿名评论查询保留策略隐藏记录并限定租户、作者、匿名事实和未删除状态")
    void legacyAnonymousByAuthorIsStrictlyScoped() {
        PublicId author = PublicId.random();
        PublicId cursor = PublicId.random();

        repository.legacyAnonymousByAuthor(7301L, author, cursor.value(), 20);

        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).contains("from `content_comment`").contains("`tenant_id` = ?")
                .contains("`author_id` = ?").contains("`anonymous` = true")
                .contains("`state` <> ?").contains("`deleted_at` is null")
                .contains("`id` < ?").contains("order by `content_comment`.`id` desc")
                .contains("limit ?");
        assertThat(db.lastBindings()).containsExactly(7301L, UuidBytes.toBytes(author.uuid()), "DELETED",
                UuidBytes.toBytes(cursor.uuid()), 21L);
    }

    @Test
    @DisplayName("论坛历史匿名提醒扫描包含策略隐藏评论、排除删除评论并按 ID 有界分页")
    void legacyAnonymousNoticePageIsBoundedAndDeduplicated() {
        PublicId cursor = PublicId.random();
        db.enqueueEmptySelect();

        repository.findLegacyAnonymousNoticePage(cursor.value(), 20);

        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).contains("from `content_comment`").contains("`anonymous` = true")
                .contains("`state` <> ?").contains("`deleted_at` is null")
                .contains("`id` > ?").contains("order by `content_comment`.`id`").contains("limit ?");
        assertThat(db.lastBindings()).contains("DELETED").doesNotContain("POLICY_HIDDEN");
        assertThat(db.lastBindings()).contains(
                UuidBytes.toBytes(cursor.uuid()), 21L);
    }

    @Test
    @DisplayName("实名重发来源查询绑定学校、作者、来源 ID，唯一映射不依赖幂等记录 TTL")
    void legacyRepublishTargetIsScopedByTrustedOwnerAndSource() {
        PublicId author = PublicId.random();
        PublicId source = PublicId.random();
        PublicId target = PublicId.random();
        db.enqueueRows(new Field<?>[] {ID}, new Object[] {UuidBytes.toBytes(target.uuid())});

        assertThat(repository.legacyRepublishTarget(7301L, author, source)).contains(target);

        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).contains("from `content_comment`").contains("`tenant_id` = ?")
                .contains("`author_id` = ?").contains("`legacy_source_comment_id` = ?");
        assertThat(db.lastBindings()).containsExactly(7301L, UuidBytes.toBytes(author.uuid()),
                UuidBytes.toBytes(source.uuid()), 1L);
    }

    @Test
    @DisplayName("实名重发来源行使用排它锁，串行化不同幂等键的竞争请求")
    void legacyRepublishLocksSourceComment() {
        db.enqueueEmptySelect();

        assertThat(repository.findForLegacyRepublish(PublicId.random())).isEmpty();

        assertThat(db.lastSql().toLowerCase(Locale.ROOT)).contains("for update");
    }

    private void enqueueContentSnapshot(long policyVersion) {
        db.enqueueRows(new Field<?>[] {CONTENT_POLICY_VERSION, CONTENT_VERIFICATION_SCHOOL},
                new Object[] {policyVersion, 7301L});
    }
    @Test
    @DisplayName("adminPageByAuthor：本校+作者谓词、不过滤状态、ID 倒序、游标排它（时间线扩类）")
    void adminPageByAuthorScopesToTenantAndAuthor() {
        PublicId author = PublicId.random();
        db.enqueueEmptySelect();
        assertThat(repository.adminPageByAuthor(7301L, author, null, 5).items()).isEmpty();
        String sql = db.last().normalised();
        assertThat(sql).contains("`tenant_id` = ?").contains("`author_id` = ?")
                .contains("`id` desc").contains("limit ?");
        assertThat(db.lastBindings()).contains(7301L, UuidBytes.toBytes(author.uuid()));

        PublicId cursor = PublicId.random();
        db.enqueueEmptySelect();
        repository.adminPageByAuthor(7301L, author, cursor.value(), 5);
        assertThat(db.last().normalised()).contains("`id` < ?");
    }

    @Test
    @DisplayName("插入：先读内容行继承快照（policy_version/校验学校），再全列绑定写评论且正文为密文")
    void insertInheritsSnapshotFromContent() {
        Comment comment = comment();
        enqueueContentSnapshot(9L);

        repository.insert(comment);

        assertThat(db.statementCount()).isEqualTo(2);
        assertThat(db.executed().get(0).sql()).containsIgnoringCase("from `content`");
        assertThat(db.lastSql().toLowerCase(Locale.ROOT)).startsWith("insert into `content_comment`");
        Object[] bindings = db.lastBindings();
        assertThat(bindings[0]).isEqualTo(UuidBytes.toBytes(comment.id().uuid()));
        // P0-3：reply_to_account_id 插在 AUTHOR_ID 之后（下标 6），正文密文随之后移到 7
        assertThat(bindings[6]).as("reply_to_account_id（顶层回复为 NULL）").isNull();
        assertThat(bindings[9]).isEqualTo(false);
        assertThat(bindings[11]).isEqualTo("VERIFIED");
        assertThat(bindings[12]).isEqualTo("PUBLISHED");
        assertThat(bindings[13]).isEqualTo(UTC_T0);
        assertThat(bindings[15]).isEqualTo(1L);
        assertThat(bindings[16]).as("非匿名评论 persona 两列为 NULL").isNull();
        assertThat(bindings[17]).as("非匿名评论 persona 两列为 NULL").isNull();
        assertThat(bindings[18]).as("继承内容行的 policy_version").isEqualTo(9L);
        assertThat(bindings[19]).as("继承内容行的认证学校").isEqualTo(7301L);
        assertThat((byte[]) bindings[8]).as("正文必须以密文落库")
                .isNotEqualTo(comment.persistedBodyForStorage().getBytes(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("内容不存在：插入前的快照读取落空，按 RESOURCE_NOT_FOUND 拒绝而不是编快照")
    void insertRejectsWhenContentMissing() {
        assertThatExceptionOfType(V2Exception.class)
                .isThrownBy(() -> repository.insert(comment()))
                .satisfies(error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
    }

    @Test
    @DisplayName("插入撞唯一键：只有数据库判定的 1062 才转 CONFLICT，其它失败原样上抛")
    void insertDuplicateKeyIsClassifiedExplicitly() {
        enqueueContentSnapshot(9L);
        db.enqueueDuplicateKey("PRIMARY");
        assertRejected(ErrorCode.CONFLICT, "已存在", () -> repository.insert(comment()));

        Comment comment = comment();
        enqueueContentSnapshot(9L);
        db.enqueueFailure(new DataAccessException("connection dead"));
        assertThatExceptionOfType(DataAccessException.class)
                .isThrownBy(() -> repository.insert(comment));
    }

    @Test
    @DisplayName("楼中楼回复：parent/root 绑定与父评论一致，匿名评论写别名")
    void replyBindsParentAndRoot() {
        Comment parent = comment();
        enqueueContentSnapshot(9L);
        repository.insert(parent);
        enqueueContentSnapshot(9L);

        Comment reply = Comment.reply(parent, PublicId.random(), PublicId.random(), true, PublicId.random(),
                VerificationStatus.VERIFIED, "回复", T0);
        repository.insert(reply);

        Object[] bindings = db.lastBindings();
        assertThat(bindings[3]).isEqualTo(UuidBytes.toBytes(parent.id().uuid()));
        assertThat(bindings[4]).isEqualTo(UuidBytes.toBytes(parent.id().uuid()));
        assertThat(bindings[6]).as("回复顶层楼层：reply_to_account_id 为 NULL").isNull();
        assertThat(bindings[9]).isEqualTo(true);
        assertThat(bindings[10]).isEqualTo(UuidBytes.toBytes(reply.pseudonymId().uuid()));
    }

    @Test
    @DisplayName("更新走 CAS：WHERE id = ? AND version = ?，0 行即乐观锁冲突，版本不连续提前拒绝")
    void updateIsCasOnVersion() {
        Comment comment = comment();
        assertRejected(ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "乐观锁版本不连续",
                () -> repository.update(comment, 5L));

        db.enqueueUpdateCount(0);
        assertRejected(ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "乐观锁冲突",
                () -> repository.update(comment, 0L));

        db.enqueueUpdateCount(1);
        Comment edited = comment.editBody("编辑后", T0.plusSeconds(1));
        repository.update(edited, 1L);
        assertThat(db.wherePart()).contains("`version` = ?");
        assertThat(db.setPart()).contains("`state` = ?").contains("`version` = ?");
        Object[] bindings = db.lastBindings();
        assertThat(bindings[3]).as("SET version = expected + 1").isEqualTo(2L);
        assertThat(bindings[5]).as("CAS 谓词绑定期望版本").isEqualTo(1L);
    }

    @Test
    @DisplayName("读取映射：状态列还原、正文 AAD 解密、楼中楼计数来自子查询列")
    void findByIdMapsRow() {
        PublicId commentId = PublicId.random();
        byte[] body = CIPHER.encrypt("映射正文", JooqCommentRepository.bodyAad(commentId));
        db.enqueueRows(ROW, new Object[] {UuidBytes.toBytes(commentId.uuid()), 7301L,
                UuidBytes.toBytes(PublicId.random().uuid()), null, UuidBytes.toBytes(commentId.uuid()),
                UuidBytes.toBytes(PublicId.random().uuid()), null, null, body, false, null, null, null, "VERIFIED", "HIDDEN",
                UTC_T0, null, 4L, 7});

        Comment restored = repository.findById(commentId).orElseThrow();

        assertThat(restored.status()).isEqualTo(CommentStatus.HIDDEN_BY_REPORT);
        assertThat(restored.replyCount()).isEqualTo(7);
        assertThat(restored.lockVersion()).isEqualTo(4L);
        assertThat(restored.persistedBodyForStorage()).isEqualTo("映射正文");
        assertThat(restored.createdAt()).isEqualTo(T0);
    }

    @Test
    @DisplayName("未知状态列必须显式报错，而不是静默映射成 VISIBLE")
    void unknownStateFailsLoudly() {
        PublicId commentId = PublicId.random();
        byte[] body = CIPHER.encrypt("正文", JooqCommentRepository.bodyAad(commentId));
        db.enqueueRows(ROW, new Object[] {UuidBytes.toBytes(commentId.uuid()), 1L,
                UuidBytes.toBytes(PublicId.random().uuid()), null, UuidBytes.toBytes(commentId.uuid()),
                UuidBytes.toBytes(PublicId.random().uuid()), null, null, body, false, null, null, null, "VERIFIED", "MYSTERY",
                UTC_T0, null, 1L, 0});

        assertThatExceptionOfType(V2Exception.class)
                .isThrownBy(() -> repository.findById(commentId).orElseThrow())
                .satisfies(error -> assertThat(error.detail()).contains("MYSTERY"));
    }

    @Test
    @DisplayName("顶层列表：parent_id IS NULL + keyset 游标 + limit+1 探测")
    void topLevelPageUsesKeyset() {
        Comment first = comment();
        enqueueContentSnapshot(1L);
        repository.insert(first);

        db.enqueueEmptySelect();
        String cursor = first.id().value();
        assertThat(repository.topLevelOf(PublicId.random(), cursor, 20, false).items()).isEmpty();
        RecordingDatabase.Executed executed = db.last();
        assertThat(executed.normalised()).contains("`parent_id` is null");
        assertThat(executed.normalised()).contains("`anonymous` = false");
        assertThat(executed.normalised()).contains("`content_comment`.`id` < ?");
        Object[] bindings = executed.bindings();
        assertThat(bindings[1]).isEqualTo(UuidBytes.toBytes(first.id().uuid()));
        assertThat(bindings[2]).isEqualTo(21L);
    }

    @Test
    @DisplayName("topLevelOf hottest：按实时回复数降序、id 降序收尾（论坛审查 Phase 2）")
    void topLevelOfHottestOrdersByReplyCount() {
        db.enqueueEmptySelect();
        assertThat(repository.topLevelOf(PublicId.random(), null, 20, true).items()).isEmpty();
        String sql = db.last().normalised();
        int orderBy = sql.indexOf(" order by ");
        assertThat(orderBy).as("热度序的排序键落在 ORDER BY 里").isPositive();
        String ordering = sql.substring(orderBy);
        assertThat(ordering).as("首选排序键 = reply_count 别名（jOOQ 对带别名字段渲染别名，MySQL 语义等价）")
                .contains("`reply_count` desc, `content_comment`.`id` desc");
        assertThat(sql.substring(0, orderBy)).as("SELECT 列携带 root_id 实时子查询（原生 SQL 段不带反引号）")
                .contains("reply.root_id = `content_comment`.`id`")
                .contains("as `reply_count`");
    }

    @Test
    @DisplayName("楼中楼计数口径三出口统一（B2）：已删除和策略隐藏的回复不计入热度序与计数")
    void replyCountExcludesDeletedReplies() {
        db.enqueueEmptySelect();
        repository.topLevelOf(PublicId.random(), null, 20, true);
        String sql = db.last().normalised();
        assertThat(sql).as("SELECT 计数子查询与 WHERE 复合谓词共用同一表达式，口径必须同步")
                .contains("reply.deleted_at is null")
                .contains("reply.state not in ('deleted', 'policy_hidden')");
    }

    @Test
    @DisplayName("楼中楼列表：root_id 过滤且父评论自身（parent_id IS NULL）不会混入")
    void repliesPageExcludesRoot() {
        db.enqueueEmptySelect();
        repository.repliesOf(PublicId.random(), null, 10);
        assertThat(db.last().normalised()).contains("`root_id` = ?");
        assertThat(db.last().normalised()).contains("`parent_id` is not null");
        assertThat(db.last().normalised()).contains("`anonymous` = false");
        assertThat(db.lastBindings()[1]).isEqualTo(11L);
    }

    @Test
    @DisplayName("计数与最近列表：recent 有 LIMIT 硬上界，无游标")
    void countAndRecentAreBounded() {
        db.enqueueEmptySelect();
        assertThat(repository.recentOf(PublicId.random(), 5)).isEmpty();
        assertThat(db.last().normalised()).contains("limit ?");
        assertThat(db.lastBindings()[1]).isEqualTo(5L);
    }

    @Test
    @DisplayName("countOf：content_id 谓词 + 排除已删（与楼中楼计数、详情出口同口径 B2，不再含已删行）")
    void countOfExcludesDeleted() {
        db.enqueueEmptySelect();
        repository.countOf(PublicId.random());
        String sql = db.last().normalised();
        assertThat(sql).contains("content_id` = ?");
        assertThat(sql).as("已删行不计入——与内容侧 JooqCommentThreadQueryAdapter.countOf 同名同义")
                .contains("deleted_at` is null")
                .contains("state` <> ?")
                .contains("`anonymous` = false")
                .contains("`public_root`.`anonymous` = false");
        assertThat(db.lastBindings()[1]).as("state 谓词绑定 DELETED").isEqualTo("DELETED");
    }

    // ==================== B1.3：HOTTEST 复合 keyset 与楼层显式排序 ====================

    private Object[] topLevelRow(PublicId commentId, int replyCount) {
        byte[] body = CIPHER.encrypt("正文", JooqCommentRepository.bodyAad(commentId));
        return new Object[] {UuidBytes.toBytes(commentId.uuid()), 7301L,
                UuidBytes.toBytes(PublicId.random().uuid()), null, UuidBytes.toBytes(commentId.uuid()),
                UuidBytes.toBytes(PublicId.random().uuid()), null, null, body, false, null, null, null, "VERIFIED", "PUBLISHED",
                UTC_T0, null, 1L, replyCount};
    }

    @Test
    @DisplayName("HOTTEST 带游标：复合 keyset (reply_count,id)——只按 id 跳页会整段丢评论（B1.3）")
    void topLevelOfHottestUsesCompositeKeyset() {
        PublicId contentId = PublicId.random();
        PublicId tail = PublicId.random();
        db.enqueueEmptySelect();

        repository.topLevelOf(contentId, "5:" + tail.value(), 20, true);

        String sql = db.last().normalised();
        Object[] bindings = db.lastBindings();
        // WHERE 里不能引用 SELECT 别名：复合谓词必须渲染无别名的同一子查询表达式；
        // 表达式出现两次（< 与 =），热度值随之绑定两次。
        assertThat(sql).as("复合谓词第一键：reply_count < ?").contains(" < ? or (");
        assertThat(sql).as("复合谓词第二键：reply_count = ? and id < ?").contains("= ? and `content_comment`.`id` < ?");
        assertThat(sql).as("排序仍是热度降序、id 收尾").contains("`reply_count` desc, `content_comment`.`id` desc");
        assertThat(bindings[0]).isEqualTo(UuidBytes.toBytes(contentId.uuid()));
        assertThat(bindings[1]).as("复合游标热度值（< 分支）").isEqualTo(5);
        assertThat(bindings[2]).as("复合游标热度值（= 分支）").isEqualTo(5);
        assertThat(bindings[3]).as("复合游标末位评论 id").isEqualTo(UuidBytes.toBytes(tail.uuid()));
        assertThat(bindings[4]).as("limit+1 探测").isEqualTo(21L);
    }

    @Test
    @DisplayName("HOTTEST 翻页游标是复合值 replyCount:id——纯 id 游标会把低热度高 id 评论整段丢失（B1.3）")
    void topLevelOfHottestNextCursorIsComposite() {
        PublicId first = PublicId.random();
        PublicId second = PublicId.random();
        db.enqueueRows(ROW,
                topLevelRow(first, 9),
                topLevelRow(second, 7),
                topLevelRow(PublicId.random(), 1));

        com.feige.v2.kernel.pagination.CursorPage<Comment> page =
                repository.topLevelOf(PublicId.random(), null, 2, true);

        assertThat(page.items()).hasSize(2);
        assertThat(page.hasMore()).isTrue();
        assertThat(page.nextCursor()).as("游标必须携带末行热度值").isEqualTo("7:" + second.value());
    }

    @Test
    @DisplayName("楼中楼列表必须有显式 ORDER BY id desc：无序 LIMIT 会重复/漏读（B1.3）")
    void repliesPageOrdersByIdDesc() {
        db.enqueueEmptySelect();
        repository.repliesOf(PublicId.random(), null, 10);
        assertThat(db.last().normalised()).contains("order by `content_comment`.`id` desc");
    }

    @Test
    @DisplayName("byAuthor 列表必须有显式 ORDER BY id desc（B1.3）")
    void byAuthorOrdersByIdDesc() {
        db.enqueueEmptySelect();
        repository.byAuthor(PublicId.random(), 7301L, null, 10);
        assertThat(db.last().normalised()).contains("order by `content_comment`.`id` desc");
    }
}
