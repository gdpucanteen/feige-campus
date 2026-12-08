package com.feige.v2.infrastructure.db.content;

import static com.feige.v2.infrastructure.db.content.ContentRejections.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.content.port.CommentThreadQueryPort.RawComment;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * {@link JooqCommentThreadQueryAdapter} 的断言：顶层/楼中楼谓词、HIDDEN→reportedHidden、
 * 匿名行不带真实昵称、正文密文 AAD 绑评论行、楼中楼计数一次 GROUP BY。
 */
class JooqCommentThreadQueryAdapterTest {

    private static final byte[] KEY_32 = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final Instant T0 = Instant.parse("2026-09-18T08:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);
    private static final String BODY = "评论正文：我也想去。";

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final AesGcmCipher cipher = new AesGcmCipher(KEY_32);
    private final JooqCommentThreadQueryAdapter adapter = new JooqCommentThreadQueryAdapter(db.dsl(), cipher);

    private static final Field<?>[] COMMENT_ROW = {
            DSL.field(DSL.name("content_comment", "id"), byte[].class),
            DSL.field(DSL.name("content_comment", "content_id"), byte[].class),
            DSL.field(DSL.name("content_comment", "author_id"), byte[].class),
            DSL.field(DSL.name("account", "display_name"), String.class),
            DSL.field(DSL.name("content_comment", "anonymous"), Boolean.class),
            DSL.field(DSL.name("content_comment", "author_pseudonym_id"), byte[].class),
            DSL.field(DSL.name("content_comment", "anon_alias"), String.class),
            DSL.field(DSL.name("content_comment", "anon_avatar_key"), String.class),
            DSL.field(DSL.name("content_comment", "parent_id"), byte[].class),
            DSL.field(DSL.name("content_comment", "body_ciphertext"), byte[].class),
            DSL.field(DSL.name("content_comment", "state"), String.class),
            DSL.field(DSL.name("content_comment", "created_at"), LocalDateTime.class),
            DSL.field(DSL.name("content_comment", "author_verification"), String.class),
    };

    private PublicId contentId;
    private PublicId commentId;
    private PublicId authorId;
    private PublicId pseudonymId;

    private Object[] row(String state, boolean anonymous, byte[] parentId) {
        contentId = PublicId.random();
        commentId = PublicId.random();
        authorId = PublicId.random();
        pseudonymId = anonymous ? PublicId.random() : null;
        return new Object[] {
                UuidBytes.toBytes(commentId.uuid()),
                UuidBytes.toBytes(contentId.uuid()),
                UuidBytes.toBytes(authorId.uuid()),
                "张三真实名字",
                anonymous,
                pseudonymId == null ? null : UuidBytes.toBytes(pseudonymId.uuid()),
                anonymous ? "秋天的木" : null,
                anonymous ? "fox" : null,
                parentId,
                cipher.encrypt(BODY, JooqCommentThreadQueryAdapter.bodyAad(commentId)),
                state,
                UTC_T0,
                "VERIFIED",
        };
    }

    @Test
    @DisplayName("顶层评论：谓词 content_id + parent_id IS NULL，正文按 AAD 解出，limit+1 探测")
    void topLevelPredicateAndBodyRoundTrip() {
        db.enqueueRows(COMMENT_ROW, row("PUBLISHED", false, null));

        CursorPage<RawComment> page = adapter.topLevelOf(contentId, null, 5);

        assertThat(db.wherePartAt(0)).contains("`content_id` = ?").contains("`parent_id` is null");
        assertThat(db.wherePartAt(0)).contains("`anonymous` = false");
        assertThat(ContentRows.bindingsContainId(db.bindingsAt(0), contentId)).isTrue();
        assertThat(db.sqlAt(0)).containsIgnoringCase("order by").containsIgnoringCase("limit");
        assertThat(page.items()).hasSize(1);
        RawComment comment = page.items().get(0);
        assertThat(comment.body()).isEqualTo(BODY);
        assertThat(comment.authorId()).isEqualTo(authorId);
        assertThat(comment.authorHandle()).isEqualTo("张三真实名字");
        assertThat(comment.reportedHidden()).isFalse();
        assertThat(comment.createdAt()).isEqualTo(T0);
        assertThat(comment.exposedAuthorId()).isEqualTo(authorId);
    }

    @Test
    @DisplayName("HIDDEN 行照返回且 reportedHidden=true（折叠是展示权重，不是删除）；匿名行不带真实昵称")
    void hiddenStateMapsToReportedHiddenAndAnonymousHidesHandle() {
        db.enqueueRows(COMMENT_ROW, row("HIDDEN", true, null));

        RawComment comment = adapter.topLevelOf(contentId, null, 5).items().get(0);

        assertThat(comment.reportedHidden()).isTrue();
        assertThat(comment.body()).isEqualTo(com.feige.v2.social.domain.Comment.FOLDED_PLACEHOLDER);
        assertThat(comment.anonymous()).isTrue();
        assertThat(comment.authorHandle()).as("匿名行原始素材里也不留真实昵称").isNull();
        assertThat(comment.pseudonymId()).isEqualTo(pseudonymId);
        assertThat(comment.exposedAuthorId()).isEqualTo(pseudonymId);
    }

    @Test
    @DisplayName("楼中楼：谓词 root_id = ? + parent_id IS NOT NULL，顶层行不算自己的回复")
    void repliesOfPredicates() {
        PublicId rootId = PublicId.random();
        db.enqueueRows(COMMENT_ROW, row("PUBLISHED", false, UuidBytes.toBytes(rootId.uuid())));

        CursorPage<RawComment> page = adapter.repliesOf(rootId, null, 5);

        assertThat(db.sqlAt(0)).contains("`root_id` = ?").contains("`parent_id` is not null")
                .contains("`root_comment`.`anonymous` = false");
        assertThat(ContentRows.bindingsContainId(db.bindingsAt(0), rootId)).isTrue();
        assertThat(page.items()).hasSize(1);
        assertThat(page.items().get(0).parent()).contains(rootId);
    }

    @Test
    @DisplayName("楼中楼计数：一次 GROUP BY root_id（复用 V42 索引，B2）+ parent_id IS NOT NULL 排除顶层自身")
    void replyCountComesFromSingleGroupBy() {
        db.enqueueRows(COMMENT_ROW, row("PUBLISHED", false, null));
        Field<byte[]> root = DSL.field(DSL.name("content_comment", "root_id"), byte[].class);
        Field<Integer> replyCount = DSL.field(DSL.name("reply_count"), Integer.class);
        db.enqueueRows(new Field<?>[] {root, replyCount},
                new Object[] {UuidBytes.toBytes(commentId.uuid()), 4});

        RawComment comment = adapter.topLevelOf(contentId, null, 5).items().get(0);

        assertThat(comment.replyCount()).isEqualTo(4);
        assertThat(db.executed().get(1).sql()).containsIgnoringCase("group by");
        assertThat(db.executed().get(1).sql()).as("按 root_id 汇聚走 idx_comment_root，不再按 parent_id 全表扫")
                .contains("`root_id` in")
                .contains("`parent_id` is not null");
        assertThat(db.statementCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("countOf：谓词 content_id + 排除删除，返回计数")
    void countOfPredicate() {
        contentId = PublicId.random();
        Field<Long> count = DSL.field(DSL.name("count"), Long.class);
        db.enqueueRows(new Field<?>[] {count}, new Object[] {9L});

        assertThat(adapter.countOf(contentId)).isEqualTo(9L);

        assertThat(db.sqlAt(0)).contains("`content_id` = ?").contains("`state` <> ?");
        assertThat(db.sqlAt(0)).contains("`anonymous` = false")
                .contains("`public_root`.`anonymous` = false");
        assertThat(db.lastBindings()).contains("DELETED");
        assertThat(ContentRows.bindingsContainId(db.lastBindings(), contentId)).isTrue();
    }

    @Test
    @DisplayName("游标：commentId 键集续页（id < ?），伪造游标直接拒绝")
    void cursorKeysetAndRejection() {
        contentId = PublicId.random();
        String forged = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("junk".getBytes(StandardCharsets.US_ASCII));

        assertRejected(ErrorCode.VALIDATION_FAILED, "游标", () -> adapter.topLevelOf(contentId, forged, 5));

        assertThat(db.statementCount()).as("拒绝发生在进 SQL 之前").isZero();
    }
}
