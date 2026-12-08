package com.feige.v2.infrastructure.db.content;

import static com.feige.v2.infrastructure.db.content.ContentValues.id;
import static com.feige.v2.infrastructure.db.content.ContentValues.requireColumn;
import static com.feige.v2.infrastructure.db.content.ContentValues.requireInstant;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.content.port.CommentThreadQueryPort;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.SelectOnConditionStep;
import org.jooq.Table;

/**
 * V1 {@code content_comment}（+ {@code account} 取展示名）的只读直连：内容侧只需要评论的
 * "展示素材"，评论事实与写入归 social 上下文，本类绝不回写。
 *
 * <p><b>口径（必须与 {@code ContentOutletService} 的脱敏假设对齐）</b>：
 * <ul>
 *   <li>返回<b>未脱敏</b>原始素材（正文密文在此解出、真实 authorId 照传）——脱敏统一由出口的
 *     {@code AccessDecision} 执行，因此匿名行的 {@code authorHandle} 刻意给 null：
 *     原始素材里也不留"真实昵称随手就漏"的口子（出口对匿名行只用占位 handle）；</li>
 *   <li>{@code state='HIDDEN'} 的行照返回并置 {@code reportedHidden=true}（举报联动折叠是
 *     出口的展示权重，不是删除）；{@code DELETED}/{@code deleted_at} 行不返回；</li>
 *   <li>正文密文 AAD 绑 {@code comment:&lt;id&gt;:body}，与写入方（social 上下文适配器）共用
 *     同一 AAD 常量形状，密文搬到别的评论行就解不开；</li>
 *   <li>顶层评论游标 = 最后一条的 commentId（BINARY(16) UUIDv7 大端，
 *     {@code ORDER BY id DESC} 即时间倒序），楼中楼同理按 {@code root_id} 收窄。</li>
 * </ul>
 */
public final class JooqCommentThreadQueryAdapter implements CommentThreadQueryPort {

    private static final Table<?> COMMENT = table(name("content_comment"));
    private static final Table<?> ACCOUNT = table(name("account"));

    private static final Field<byte[]> COMMENT_ID = field(name("content_comment", "id"), byte[].class);
    private static final Field<byte[]> CONTENT_ID =
            field(name("content_comment", "content_id"), byte[].class);
    private static final Field<byte[]> PARENT_ID =
            field(name("content_comment", "parent_id"), byte[].class);
    private static final Field<byte[]> ROOT_ID = field(name("content_comment", "root_id"), byte[].class);
    private static final Field<byte[]> AUTHOR_ID =
            field(name("content_comment", "author_id"), byte[].class);
    private static final Field<byte[]> BODY_CIPHERTEXT =
            field(name("content_comment", "body_ciphertext"), byte[].class);
    private static final Field<Boolean> ANONYMOUS =
            field(name("content_comment", "anonymous"), Boolean.class);
    private static final Field<byte[]> PSEUDONYM_ID =
            field(name("content_comment", "author_pseudonym_id"), byte[].class);
    /** 匿名 persona 两列（V138）：读侧存量行 NULL 时按 pseudonymId 派生兜底（D10），匿名行恒可得。 */
    private static final Field<String> ANON_ALIAS =
            field(name("content_comment", "anon_alias"), String.class);
    private static final Field<String> ANON_AVATAR_KEY =
            field(name("content_comment", "anon_avatar_key"), String.class);
    private static final Field<String> STATE = field(name("content_comment", "state"), String.class);
    private static final Field<LocalDateTime> CREATED_AT =
            field(name("content_comment", "created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> DELETED_AT =
            field(name("content_comment", "deleted_at"), LocalDateTime.class);
    private static final Field<String> AUTHOR_HANDLE = field(name("account", "display_name"), String.class);
    private static final Field<byte[]> ACCOUNT_KEY = field(name("account", "id"), byte[].class);
    private static final Field<String> AUTHOR_VERIFICATION =
            field(name("content_comment", "author_verification"), String.class);

    /** 可见素材 = 未删除 且 状态是 PUBLISHED 或 HIDDEN（HIDDEN 以 reportedHidden=true 出场）。 */
    private static final String STATE_PUBLISHED = "PUBLISHED";
    private static final String STATE_HIDDEN = "HIDDEN";
    private static final String STATE_DELETED = "DELETED";

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqCommentThreadQueryAdapter(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    @Override
    public CursorPage<RawComment> topLevelOf(PublicId contentId, String cursor, int limit) {
        Objects.requireNonNull(contentId, "contentId");
        String streamKey = topLevelStreamKey(contentId);
        List<Condition> conditions = new ArrayList<>();
        conditions.add(CONTENT_ID.eq(idBytes(contentId)));
        conditions.add(PARENT_ID.isNull());
        conditions.add(visible());
        if (cursor != null) {
            // 游标绑"顶层评论流 + 具体内容"：A 内容的游标翻到 B 内容上是语法合法、语义任意的错窗口
            conditions.add(COMMENT_ID.lt(idBytes(ContentValues.decodeStreamed(cursor, streamKey))));
        }
        List<RawComment> fetched = fetchPage(conditions, limit);
        return ContentValues.pageOf(fetched, limit,
                comment -> ContentValues.encodeStreamed(streamKey, comment.commentId()));
    }

    @Override
    public CursorPage<RawComment> repliesOf(PublicId rootCommentId, String cursor, int limit) {
        Objects.requireNonNull(rootCommentId, "rootCommentId");
        String streamKey = repliesStreamKey(rootCommentId);
        List<Condition> conditions = new ArrayList<>();
        // root_id 收窄 + parent_id 非空：顶层评论自己不算自己的楼中楼。
        conditions.add(ROOT_ID.eq(idBytes(rootCommentId)));
        conditions.add(PARENT_ID.isNotNull());
        conditions.add(visible());
        var rootComment = table(name("content_comment")).as("root_comment");
        conditions.add(org.jooq.impl.DSL.exists(dsl.selectOne().from(rootComment)
                .where(field(name("root_comment", "id"), byte[].class).eq(idBytes(rootCommentId)))
                .and(field(name("root_comment", "anonymous"), Boolean.class).isFalse())));
        if (cursor != null) {
            // 同上：楼中楼游标只在本根评论的回复流里有效，且不可与顶层流互用
            conditions.add(COMMENT_ID.lt(idBytes(ContentValues.decodeStreamed(cursor, streamKey))));
        }
        List<RawComment> fetched = fetchPage(conditions, limit);
        return ContentValues.pageOf(fetched, limit,
                comment -> ContentValues.encodeStreamed(streamKey, comment.commentId()));
    }

    private static String topLevelStreamKey(PublicId contentId) {
        return "COMMENT_TOP:" + contentId.value();
    }

    private static String repliesStreamKey(PublicId rootCommentId) {
        return "COMMENT_REPLIES:" + rootCommentId.value();
    }

    @Override
    public long countOf(PublicId contentId) {
        Objects.requireNonNull(contentId, "contentId");
        Long count = dsl.selectCount()
                .from(COMMENT)
                .where(CONTENT_ID.eq(idBytes(contentId)))
                .and(DELETED_AT.isNull())
                .and(STATE.ne(STATE_DELETED))
                .and(ANONYMOUS.isFalse())
                .and(PARENT_ID.isNull().or(publicRoot()))
                .fetchOptional(0, Long.class)
                .orElse(0L);
        return count;
    }

    private List<RawComment> fetchPage(List<Condition> conditions, int limit) {
        List<Record> rows = dsl.select(new Field<?>[]{COMMENT_ID, CONTENT_ID, AUTHOR_ID, AUTHOR_HANDLE,
                        ANONYMOUS, PSEUDONYM_ID, ANON_ALIAS, ANON_AVATAR_KEY, PARENT_ID, BODY_CIPHERTEXT, STATE,
                        CREATED_AT,
                        field(name("content_comment", "author_verification"), String.class)})
                .from(COMMENT)
                .leftJoin(ACCOUNT).on(ACCOUNT_KEY.eq(AUTHOR_ID))
                .where(conditions).orderBy(COMMENT_ID.desc()).limit(limit + 1L).fetch();
        Map<String, Integer> replyCounts = replyCountsOf(rows);
        List<RawComment> comments = new ArrayList<>(rows.size());
        for (Record row : rows) {
            comments.add(mapComment(row, replyCounts.getOrDefault(id(row.get(COMMENT_ID)).value(), 0)));
        }
        return comments;
    }

    /**
     * 楼中楼计数 = root_id 指向本条的回复行数（一次 GROUP BY，不做 N+1）。
     * 按条目自身的 root_id 汇聚（B2）：两层模型下回复行的 root_id == parent_id 恒成立，
     * 改按 root_id 复用 V42 的 idx_comment_root——此前按 parent_id 汇聚无前导索引，详情 GET 全表扫；
     * {@code parent_id IS NOT NULL} 排除顶层行自身（顶层行 root_id 指向自己）。
     */
    private Map<String, Integer> replyCountsOf(List<Record> rows) {
        if (rows.isEmpty()) {
            return Map.of();
        }
        List<byte[]> ids = rows.stream().map(row -> row.get(COMMENT_ID)).toList();
        Field<byte[]> root = field(name("content_comment", "root_id"), byte[].class);
        Field<Integer> replyCountField = org.jooq.impl.DSL.count().as("reply_count");
        Map<String, Integer> counts = new HashMap<>();
        dsl.select(root, replyCountField)
                .from(COMMENT)
                .where(root.in(ids))
                .and(PARENT_ID.isNotNull())
                .and(DELETED_AT.isNull())
                .and(STATE.ne(STATE_DELETED))
                .and(ANONYMOUS.isFalse())
                .groupBy(root)
                .fetch()
                .forEach(row -> counts.put(id(row.get(root)).value(), row.get(replyCountField)));
        return counts;
    }

    private RawComment mapComment(Record row, int replyCount) {
        PublicId commentId = requireColumn(id(row.get(COMMENT_ID)), "id", "评论", null);
        boolean anonymous = Boolean.TRUE.equals(row.get(ANONYMOUS));
        byte[] pseudonymBytes = row.get(PSEUDONYM_ID);
        PublicId pseudonymId = id(pseudonymBytes);
        if (anonymous && pseudonymId == null) {
            throw ErrorCode.INTERNAL_ERROR.of("评论 " + commentId
                    + " 标记为匿名但 author_pseudonym_id 列为 NULL，无法满足聚合不变量");
        }
        // 匿名行的 handle 刻意不给真实昵称：这里产出的是"未脱敏素材"，但素材里也不该躺着
        // 一旦出口误用就泄漏身份的字段（出口对匿名行只用占位 handle）。
        String handle = anonymous ? null : row.get(AUTHOR_HANDLE);
        // 匿名 persona（V138，D10 存量兜底）：固化列可用直读；列 NULL/残缺但 pseudonymId 在 →
        // 以存量别名为种子按 kernel 同一算法现算（读侧不落库、幂等，同一行恒同一身份）。
        // 因此 RawComment 的 anonAlias/anonAvatarKey 对匿名行恒非 null——出口（ContentOutletService）
        // 无需再持有派生逻辑。派生走 kernel 静态工具，本适配器不需要生成器实例（构造器不变）。
        String anonAlias = null;
        String anonAvatarKey = null;
        if (anonymous) {
            String alias = row.get(ANON_ALIAS);
            String avatarKey = row.get(ANON_AVATAR_KEY);
            if (alias != null && !alias.isBlank()
                    && com.feige.v2.kernel.anon.AnonymousPersonaCatalog.isKnownAvatar(avatarKey)) {
                anonAlias = alias;
                anonAvatarKey = avatarKey;
            } else {
                com.feige.v2.kernel.anon.AnonymousPersona legacy =
                        com.feige.v2.kernel.anon.AnonymousPersonaGenerator.legacyDerive(pseudonymBytes);
                anonAlias = legacy.alias();
                anonAvatarKey = legacy.avatarKey();
            }
        }
        return new RawComment(commentId,
                requireColumn(id(row.get(CONTENT_ID)), "content_id", "评论", commentId),
                requireColumn(id(row.get(AUTHOR_ID)), "author_id", "评论", commentId),
                handle,
                anonymous,
                pseudonymId,
                id(row.get(PARENT_ID)),
                STATE_HIDDEN.equals(row.get(STATE)) ? com.feige.v2.social.domain.Comment.FOLDED_PLACEHOLDER
                        : openBody(commentId, requireColumn(row.get(BODY_CIPHERTEXT), "body_ciphertext", "评论", commentId)),
                replyCount,
                requireInstant(row.get(CREATED_AT), "created_at", "评论", commentId),
                STATE_HIDDEN.equals(row.get(STATE)),
                row.get(AUTHOR_VERIFICATION) == null ? null
                        : com.feige.v2.contracts.access.VerificationStatus.valueOf(
                                String.valueOf(row.get(AUTHOR_VERIFICATION))),
                anonAlias,
                anonAvatarKey);
    }

    private org.jooq.Condition visible() {
        return DELETED_AT.isNull()
                .and(STATE.in(STATE_PUBLISHED, STATE_HIDDEN))
                .and(ANONYMOUS.isFalse());
    }

    private org.jooq.Condition publicRoot() {
        var root = table(name("content_comment")).as("public_root");
        return org.jooq.impl.DSL.exists(dsl.selectOne().from(root)
                .where(field(name("public_root", "id"), byte[].class).eq(ROOT_ID))
                .and(field(name("public_root", "anonymous"), Boolean.class).isFalse()));
    }

    private byte[] idBytes(PublicId value) {
        return com.feige.v2.infrastructure.db.UuidBytes.toBytes(value.uuid());
    }

    /**
     * W8-E2E-P0-4：本适配器不产密文，只读唯一写入方（social 的 {@code JooqCommentRepository}）
     * 落下的列——AAD 必须委托同一个出口，两套字面量就是"详情页带评论必 500"。
     */
    static String bodyAad(PublicId commentId) {
        return com.feige.v2.infrastructure.db.social.JooqCommentRepository.bodyAad(commentId);
    }

    String openBody(PublicId commentId, byte[] ciphertext) {
        return cipher.decryptToText(ciphertext, bodyAad(commentId));
    }
}
