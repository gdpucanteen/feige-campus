package com.feige.v2.infrastructure.db.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link JooqSecondhandListingCommentRepository} 的 SQL 形状断言。
 *
 * <p>留言正文是按行 AAD 加密的密文，因此"先按主键取行、再在内存里判租户"这条默认路径的代价
 * 不是多读一行，而是<b>把他人留言解成明文并构造出完整聚合</b>之后才丢弃——越权的读取已经在
 * 进程里发生，filter 抹不掉它。本文件锁死：面向请求方的按 ID 读取必须带 {@code tenant_id} 谓词。
 */
class JooqSecondhandListingCommentRepositoryTest {

    private static final byte[] KEY_32 = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final long TENANT = 1001L;

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqSecondhandListingCommentRepository repository =
            new JooqSecondhandListingCommentRepository(db.dsl(), new AesGcmCipher(KEY_32));

    @Test
    @DisplayName("findByIdInTenant：租户谓词进 WHERE，跨租户行根本不会被取出")
    void tenantScopedLookupFiltersInSql() {
        PublicId commentId = PublicId.random();

        assertThat(repository.findByIdInTenant(commentId, TENANT)).as("台架未预置行 → 空结果").isEmpty();

        String where = db.last().wherePart();
        assertThat(where).as("按主键读必须同时锁租户").contains("`tenant_id`");
        assertThat(where).contains("`id`");
        // 末位 1L 是 limit 的绑定值（MySQL 方言下 jOOQ 把 LIMIT 也当参数绑定），不是多出来的谓词
        assertThat(db.lastBindings()).containsExactly(UuidBytes.toBytes(commentId.uuid()), TENANT, 1L);
    }

    @Test
    @DisplayName("正对照：列表读路径本就带租户谓词（证明上一条断言看得见 tenant_id，不是恒真）")
    void listQueryCarriesTenantPredicateToo() {
        repository.findPageByListing(TENANT, PublicId.random(), null, 20);

        assertThat(db.last().wherePart()).contains("`tenant_id`").contains("`listing_id`")
                .contains("`state`");
    }

    @Test
    @DisplayName("公开留言在 SQL 分页前过滤历史匿名行，治理查询保留原始记录")
    void publicListExcludesLegacyAnonymousInSql() {
        PublicId listingId = PublicId.random();
        repository.findPublicPageByListing(TENANT, listingId, null, 20);
        assertThat(db.last().wherePart()).contains("`tenant_id`").contains("`listing_id`")
                .contains("`state`").contains("`anonymous` = false");
        assertThat(db.lastBindings()).containsExactly(TENANT, UuidBytes.toBytes(listingId.uuid()),
                "PUBLISHED", 21L);

        repository.findPageByListing(TENANT, listingId, null, 20);
        assertThat(db.last().wherePart()).doesNotContain("`anonymous`");
    }

    @Test
    @DisplayName("作者匿名历史留言查询继续包含策略隐藏状态并排除已删除状态")
    void legacyAnonymousHistoryIsScopedBeforeDecryptingRows() {
        PublicId authorId = PublicId.random();
        PublicId cursor = PublicId.random();

        repository.findLegacyAnonymousPageByAuthor(TENANT, authorId, cursor.value(), 10);

        assertThat(db.last().wherePart()).contains("`tenant_id`").contains("`author_id`")
                .contains("`anonymous` = true").contains("`state` in (?, ?)").contains("`id` > ?");
        assertThat(db.last().normalised()).contains("order by `secondhand_listing_comment`.`id`")
                .contains("limit ?");
        assertThat(db.lastBindings()).containsExactly(TENANT, UuidBytes.toBytes(authorId.uuid()), "PUBLISHED",
                "POLICY_HIDDEN", UuidBytes.toBytes(cursor.uuid()), 11L);
    }

    @Test
    @DisplayName("历史匿名留言提醒按 ID 游标扫描发布和策略隐藏匿名行，提醒历史由策略分发器计算")
    void legacyNoticeScanIsBoundedAndIdempotent() {
        PublicId cursor = PublicId.random();

        repository.findLegacyAnonymousNoticePage(cursor.value(), 25);

        String sql = db.last().normalised();
        assertThat(sql).contains("from `secondhand_listing_comment`")
                .contains("`anonymous` = true").contains("`state` in (?, ?)")
                .contains("order by `secondhand_listing_comment`.`id`").contains("limit ?");
        assertThat(db.lastBindings()).containsExactly("PUBLISHED", "POLICY_HIDDEN",
                UuidBytes.toBytes(cursor.uuid()), 26L);
    }

    @Test
    @DisplayName("作者频控先幂等建锁行，再以 tenant+author 的 FOR UPDATE 当前读锁定后才执行动作")
    void authorCadenceLockUsesDatabaseRowLock() {
        PublicId authorId = PublicId.random();
        org.jooq.Field<?>[] fields = {
                org.jooq.impl.DSL.field(org.jooq.impl.DSL.name(
                        "secondhand_listing_comment_author_lock", "tenant_id"), Long.class)
        };
        db.enqueueUpdateCount(1);
        db.enqueueRows(fields, new Object[]{TENANT});
        java.util.concurrent.atomic.AtomicInteger actions = new java.util.concurrent.atomic.AtomicInteger();

        String result = repository.withAuthorCadenceLock(TENANT, authorId, () -> {
            actions.incrementAndGet();
            return "locked";
        });

        assertThat(result).isEqualTo("locked");
        assertThat(actions).hasValue(1);
        assertThat(db.executed()).hasSize(2);
        String insert = db.executed().get(0).normalised();
        assertThat(insert).startsWith("insert into `secondhand_listing_comment_author_lock`")
                .contains("on duplicate key update");
        assertThat(db.executed().get(0).bindings()).containsExactly(TENANT, UuidBytes.toBytes(authorId.uuid()));
        String select = db.executed().get(1).normalised();
        assertThat(select).contains("from `secondhand_listing_comment_author_lock`")
                .contains("`tenant_id` = ?").contains("`author_id` = ?").contains("for update");
        assertThat(db.executed().get(1).bindings()).containsExactly(TENANT, UuidBytes.toBytes(authorId.uuid()));
    }

    @Test
    @DisplayName("锁行读不到时 fail-closed，不得退回无锁频控")
    void missingAuthorLockRejectsAction() {
        PublicId authorId = PublicId.random();
        java.util.concurrent.atomic.AtomicInteger actions = new java.util.concurrent.atomic.AtomicInteger();

        // assertThatThrownBy 自身就是断言对象，再套一层 assertThat 只会断言"这个对象本身"，永远失败
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                        repository.withAuthorCadenceLock(TENANT, authorId, () -> {
                            actions.incrementAndGet();
                            return "unlocked";
                        }))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        ex -> assertThat(ex.errorCode())
                                .isEqualTo(com.feige.v2.kernel.error.ErrorCode.INTERNAL_ERROR));
        assertThat(actions).hasValue(0);
    }

    @Test
    @DisplayName("内部读 findById 不带租户谓词：仅为兼容内部审计保留，请求路径必须使用 findByIdInTenant")
    void rawFindByIdStaysTenantAgnostic() {
        repository.findById(PublicId.random());

        List<String> where = List.of(db.last().wherePart());
        assertThat(where.get(0)).as("findById 只按主键，是本文件第一条断言的负对照").doesNotContain("`tenant_id`");
    }
}
