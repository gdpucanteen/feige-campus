package com.feige.v2.infrastructure.db.social;

import static com.feige.v2.infrastructure.db.social.SocialValues.bytes;
import static com.feige.v2.infrastructure.db.social.SocialValues.duplicateKeyDetail;
import static com.feige.v2.infrastructure.db.social.SocialValues.id;
import static com.feige.v2.infrastructure.db.social.SocialValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.social.SocialValues.requireColumn;
import static com.feige.v2.infrastructure.db.social.SocialValues.requireFreshVersion;
import static com.feige.v2.infrastructure.db.social.SocialValues.requireInstant;
import static com.feige.v2.infrastructure.db.social.SocialValues.requireNextVersion;
import static com.feige.v2.infrastructure.db.social.SocialValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.domain.Comment;
import com.feige.v2.social.domain.CommentStatus;
import com.feige.v2.social.port.CommentRepository;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code content_comment}（V1）的 jOOQ 仓储。
 *
 * <p>表与聚合的四处错位及其处理（其余列一一对应）：
 * <ul>
 *   <li><b>policy_version / author_verification_school_id 无聚合字段</b>：V1 表注释即
 *       "评论继承内容的访问快照"，因此 insert 时从 {@code content} 行读出这两列原样落库
 *       （对 content 只读，不写；口径与内容侧同一份快照）。</li>
 *   <li><b>reply_count 无列</b>：楼中楼计数由子查询实时推导（见 {@link #REPLY_COUNT}）——按
 *       {@code root_id} 数回复行、<b>排除作者已删</b>（{@code deleted_at} 非空或 {@code state=DELETED}），
 *       与详情出口 {@code JooqCommentThreadQueryAdapter} 及用户直觉"删了就不算"统一（B2 口径）。</li>
 *   <li><b>updated_at 无列</b>：读取时以 {@code created_at} 还原 updatedAt（编辑时刻不留痕，
 *       已登记进端口/表不匹配清单）。</li>
 *   <li>reply_to_comment_id 保存实际被回复行。明确选择的提及存入带版本的 mention_ciphertext，
 *       不根据旧评论的正文推导收件人。</li>
 * </ul>
 *
 * <p>正文按 AES-256-GCM 加密（{@code body_ciphertext} 已登记 PII），AAD 绑
 * {@code social:comment:<id>:body}，密文搬到别的行解不开。分页全部按 BINARY(16) 主键 keyset
 * （UUIDv7 字典序即时间序），最新在前；楼中楼与顶层列表共用
 * {@code idx_comment_content (content_id, parent_id, id)}。
 */
public final class JooqCommentRepository implements CommentRepository {

    private static final Table<?> COMMENT = table(name("content_comment"));
    private static final Table<?> CONTENT = table(name("content"));
    private static final Table<?> COMMENT_MEDIA = table(name("comment_media"));
    private static final Table<?> NOTIFICATION = table(name("notification"));
    private static final Field<byte[]> NOTIFICATION_RECIPIENT =
            field(name("notification", "recipient_id"), byte[].class);
    private static final Field<String> NOTIFICATION_DEDUPE =
            field(name("notification", "dedupe_key"), String.class);

    private static final Field<byte[]> CM_COMMENT_ID = field(name("comment_media", "comment_id"), byte[].class);
    private static final Field<Long> CM_TENANT_ID = field(name("comment_media", "tenant_id"), Long.class);
    private static final Field<byte[]> CM_MEDIA_ID = field(name("comment_media", "media_id"), byte[].class);
    private static final Field<Integer> CM_POSITION = field(name("comment_media", "position"), Integer.class);

    private static final Field<byte[]> ID = field(name("content_comment", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("content_comment", "tenant_id"), Long.class);
    private static final Field<byte[]> CONTENT_ID = field(name("content_comment", "content_id"), byte[].class);
    private static final Field<byte[]> PARENT_ID = field(name("content_comment", "parent_id"), byte[].class);
    private static final Field<byte[]> ROOT_ID = field(name("content_comment", "root_id"), byte[].class);
    private static final Field<byte[]> AUTHOR_ID = field(name("content_comment", "author_id"), byte[].class);
    private static final Field<byte[]> LEGACY_SOURCE_COMMENT_ID =
            field(name("content_comment", "legacy_source_comment_id"), byte[].class);
    private static final Field<byte[]> BODY_CIPHERTEXT =
            field(name("content_comment", "body_ciphertext"), byte[].class);
    private static final Field<Boolean> ANONYMOUS = field(name("content_comment", "anonymous"), Boolean.class);
    private static final Field<byte[]> PSEUDONYM_ID =
            field(name("content_comment", "author_pseudonym_id"), byte[].class);
    /** 匿名 persona 两列（V138）：NULL = 未分配，读侧按 pseudonymId 派生兜底（D10），不回填。 */
    private static final Field<String> ANON_ALIAS = field(name("content_comment", "anon_alias"), String.class);
    private static final Field<String> ANON_AVATAR_KEY =
            field(name("content_comment", "anon_avatar_key"), String.class);
    private static final Field<String> AUTHOR_VERIFICATION =
            field(name("content_comment", "author_verification"), String.class);
    private static final Field<String> STATE = field(name("content_comment", "state"), String.class);
    private static final Field<LocalDateTime> CREATED_AT =
            field(name("content_comment", "created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> DELETED_AT =
            field(name("content_comment", "deleted_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("content_comment", "version"), Long.class);

    /**
     * 楼中楼计数实时推导（B2 口径统一）：按 root_id 数回复行、排除作者已删——与详情出口
     * （JooqCommentThreadQueryAdapter）和用户直觉"删了就不算"一致；HIDDEN（举报折叠）照算，
     * 折叠是展示权重不是删除。SELECT 别名形态（ORDER BY/SELECT 用）与 WHERE 复合谓词的
     * 无别名形态必须保持同一 WHERE 语义——排序、游标、计数三出口同值。
     */
    private static final String REPLY_COUNT_WHERE =
            "where reply.root_id = {0} and reply.parent_id is not null "
                    + "and reply.deleted_at is null and reply.state not in ('DELETED', 'POLICY_HIDDEN') "
                    + "and reply.anonymous = false";
    private static final Field<Integer> REPLY_COUNT = field(
            "(select count(*) from content_comment reply " + REPLY_COUNT_WHERE + ")", Integer.class, ID)
            .as("reply_count");
    /** 同一子查询的无别名形态：WHERE 不能引用 SELECT 别名（HOTTEST 复合 keyset 用）。 */
    private static final Field<Integer> REPLY_COUNT_EXPR = field(
            "(select count(*) from content_comment reply " + REPLY_COUNT_WHERE + ")", Integer.class, ID);

    /** insert 时从内容行继承的访问快照两列（对 content 只读）。 */
    private static final Field<Long> CONTENT_POLICY_VERSION =
            field(name("content", "policy_version"), Long.class);
    private static final Field<Long> CONTENT_VERIFICATION_SCHOOL_ID =
            field(name("content", "author_verification_school_id"), Long.class);

    static final String STATE_PUBLISHED = "PUBLISHED";
    static final String STATE_HIDDEN = "HIDDEN";
    static final String STATE_POLICY_HIDDEN = "POLICY_HIDDEN";
    static final String STATE_DELETED = "DELETED";

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, CONTENT_ID, PARENT_ID, ROOT_ID, AUTHOR_ID,
            // P0-3：被@回复作者列进投影（读侧按列名还原，对派生表投影也稳健）。
            field(name("reply_to_account_id"), byte[].class), field(name("reply_to_comment_id"), byte[].class),
            BODY_CIPHERTEXT, ANONYMOUS, PSEUDONYM_ID, ANON_ALIAS, ANON_AVATAR_KEY, AUTHOR_VERIFICATION, STATE,
            CREATED_AT, DELETED_AT, VERSION, REPLY_COUNT};

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqCommentRepository(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    private static final Field<byte[]> MENTIONS = field(name("mention_ciphertext"), byte[].class);
    private static final tools.jackson.databind.json.JsonMapper MAPPER = tools.jackson.databind.json.JsonMapper.builder().build();
    private static final byte[] MENTION_FORMAT = { 'F', 'G', 'M', 1 };

    private record StoredMention(String userId, int start, int end) { }

    @Override
    public void storeMentions(PublicId id, List<com.feige.v2.social.domain.CommentMention> mentions) {
        var tokens = mentions.stream().map(m -> new StoredMention(m.userId().value(), m.start(), m.end())).toList();
        byte[] encrypted = cipher.encrypt(MAPPER.writeValueAsString(tokens), "comment:" + id.value() + ":mentions:v1");
        byte[] container = java.nio.ByteBuffer.allocate(MENTION_FORMAT.length + encrypted.length)
                .put(MENTION_FORMAT).put(encrypted).array();
        if (dsl.update(COMMENT).set(MENTIONS, container).where(ID.eq(bytes(id)).and(MENTIONS.isNull())).execute() != 1) {
            throw ErrorCode.CONFLICT.of("评论提及已写入或评论不存在");
        }
    }

    @Override
    public List<com.feige.v2.social.domain.CommentMention> readMentions(PublicId id) {
        byte[] stored = dsl.select(MENTIONS).from(COMMENT).where(ID.eq(bytes(id))).fetchOne(MENTIONS);
        if (stored == null || stored.length <= MENTION_FORMAT.length
                || !java.util.Arrays.equals(stored, 0, MENTION_FORMAT.length, MENTION_FORMAT, 0, MENTION_FORMAT.length)) {
            return List.of();
        }
        String json = cipher.decryptToText(java.util.Arrays.copyOfRange(stored, MENTION_FORMAT.length, stored.length),
                "comment:" + id.value() + ":mentions:v1");
        return java.util.Arrays.stream(MAPPER.readValue(json, StoredMention[].class))
                .map(m -> new com.feige.v2.social.domain.CommentMention(PublicId.parse(m.userId()), m.start(), m.end())).toList();
    }

    @Override
    public void insert(Comment comment) {
        Objects.requireNonNull(comment, "comment");
        requireFreshVersion(comment.lockVersion(), "评论", comment.id());
        ContentSnapshot snapshot = contentSnapshot(comment.contentId());
        try {
            dsl.insertInto(COMMENT)
                    .set(ID, bytes(comment.id()))
                    .set(TENANT_ID, comment.tenantId())
                    .set(CONTENT_ID, bytes(comment.contentId()))
                    .set(PARENT_ID, bytes(comment.parentId()))
                    .set(ROOT_ID, bytes(comment.rootId()))
                    .set(AUTHOR_ID, bytes(comment.authorId()))
                    // P0-3：被@回复作者（回复一条回复时）；直接回复顶层楼层写 NULL。
                    .set(field(name("reply_to_account_id"), byte[].class),
                            comment.replyToAccountId() == null ? null : bytes(comment.replyToAccountId()))
                    .set(field(name("reply_to_comment_id"), byte[].class), bytes(comment.replyToCommentId()))
                    .set(BODY_CIPHERTEXT, sealBody(comment))
                    .set(ANONYMOUS, comment.anonymous())
                    .set(PSEUDONYM_ID, bytes(comment.pseudonymId()))
                    .set(AUTHOR_VERIFICATION, comment.authorVerification().name())
                    .set(STATE, stateOf(comment.status()))
                    .set(CREATED_AT, utc(comment.createdAt()))
                    .set(DELETED_AT, utc(comment.deletedAt()))
                    .set(VERSION, comment.lockVersion())
                    // 匿名 persona 两列（V138）：聚合不变式保证同空同非空；NULL = 未分配，不编造。
                    .set(ANON_ALIAS, comment.anonAlias())
                    .set(ANON_AVATAR_KEY, comment.anonAvatarKey())
                    // 两条无聚合字段的快照列：继承自内容行（V1 表注释"评论继承内容的访问快照"）。
                    .set(field(name("policy_version"), Long.class), snapshot.policyVersion)
                    .set(field(name("author_verification_school_id"), Long.class), snapshot.verificationSchoolId)
                    .execute();
        } catch (RuntimeException ex) {
            // INSERT IGNORE 会把列宽溢出、非空违规一起降级成"已存在"；只有库判定的 1062 才走分类。
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            throw ErrorCode.CONFLICT.of("评论 " + comment.id() + " 已存在：" + duplicateKeyDetail(ex));
        }
        insertMedia(comment);
    }

    /** 配图引用按入参顺序落 comment_media（V64）：与主行同事务（调用方 unitOfWork 包裹）。 */
    private void insertMedia(Comment comment) {
        List<PublicId> mediaIds = comment.mediaIds();
        if (mediaIds.isEmpty()) {
            return;
        }
        var insert = dsl.insertInto(COMMENT_MEDIA, CM_COMMENT_ID, CM_TENANT_ID, CM_MEDIA_ID, CM_POSITION);
        for (int index = 0; index < mediaIds.size(); index += 1) {
            insert = insert.values(bytes(comment.id()), comment.tenantId(), bytes(mediaIds.get(index)), index);
        }
        insert.execute();
    }

    /**
     * 批量取评论配图（一次 IN 查询，杜绝页内 N+1）：按 position 升序还原入参顺序。
     * 查不到配图的评论不出现在 Map 里，映射侧用 {@code media.getOrDefault(id, List.of())}。
     */
    private Map<PublicId, List<PublicId>> loadMedia(List<PublicId> commentIds) {
        if (commentIds.isEmpty()) {
            return Map.of();
        }
        Map<PublicId, List<PublicId>> media = new LinkedHashMap<>();
        dsl.select(CM_COMMENT_ID, CM_MEDIA_ID).from(COMMENT_MEDIA)
                .where(CM_COMMENT_ID.in(commentIds.stream().map(PublicId::value).map(this::mediaKey).toList()))
                .orderBy(CM_COMMENT_ID, CM_POSITION)
                .fetch(row -> {
                    media.computeIfAbsent(id(row.get(CM_COMMENT_ID)), ignored -> new ArrayList<>())
                            .add(id(row.get(CM_MEDIA_ID)));
                    return null;
                });
        return media;
    }

    /** PublicId → BINARY(16) 键（insert 侧 bytes(PublicId) 的同语义读侧版本）。 */
    private byte[] mediaKey(String value) {
        return UuidBytes.toBytes(PublicId.parse(value).uuid());
    }

    @Override
    public void update(Comment comment, long expectedLockVersion) {
        Objects.requireNonNull(comment, "comment");
        requireNextVersion(comment.lockVersion(), expectedLockVersion + 1, "评论", comment.id());
        int affected = dsl.update(COMMENT)
                .set(BODY_CIPHERTEXT, sealBody(comment))
                .set(STATE, stateOf(comment.status()))
                .set(DELETED_AT, utc(comment.deletedAt()))
                .set(VERSION, expectedLockVersion + 1)
                .where(ID.eq(bytes(comment.id())))
                .and(VERSION.eq(expectedLockVersion))
                .execute();
        if (affected == 0) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("评论 " + comment.id()
                    + " 乐观锁冲突：期望 version=" + expectedLockVersion);
        }
    }

    @Override
    public Optional<Comment> findById(PublicId commentId) {
        Objects.requireNonNull(commentId, "commentId");
        return fetchOne(ID.eq(bytes(commentId)));
    }

    @Override
    public List<Comment> findByIds(java.util.Collection<PublicId> ids) {
        if (ids.isEmpty()) return List.of();
        return dsl.select(COLUMNS).from(COMMENT).where(ID.in(ids.stream().map(id -> bytes(id)).toList()))
                .fetch(this::map);
    }

    @Override
    public List<Comment> contextSide(long tenantId, PublicId contentId, PublicId rootId,
                                     PublicId anchor, boolean newer, int limit) {
        Condition scope = TENANT_ID.eq(tenantId).and(CONTENT_ID.eq(bytes(contentId)))
                .and(ROOT_ID.eq(bytes(rootId))).and(PARENT_ID.eq(bytes(rootId))).and(ANONYMOUS.isFalse());
        if (anchor != null) {
            scope = scope.and(newer ? ID.gt(bytes(anchor)) : ID.lt(bytes(anchor)));
        }
        return withMedia(dsl.select(COLUMNS).from(COMMENT).where(scope)
                .orderBy(newer ? ID.asc() : ID.desc()).limit(limit).fetch());
    }

    @Override
    public Optional<Comment> findForReply(PublicId commentId) {
        // Shared record locks allow concurrent replies and serialize moderation/deletion.
        return dsl.select(COLUMNS).from(COMMENT).where(ID.eq(bytes(commentId))).forShare()
                .fetchOptional(row -> map(row));
    }

    @Override
    public Optional<Comment> findForLegacyRepublish(PublicId commentId) {
        return dsl.select(COLUMNS).from(COMMENT).where(ID.eq(bytes(commentId))).forUpdate()
                .fetchOptional(row -> map(row));
    }

    @Override
    public Optional<PublicId> legacyRepublishTarget(long tenantId, PublicId authorId, PublicId sourceCommentId) {
        return dsl.select(ID).from(COMMENT)
                .where(TENANT_ID.eq(tenantId)).and(AUTHOR_ID.eq(bytes(authorId)))
                .and(LEGACY_SOURCE_COMMENT_ID.eq(bytes(sourceCommentId)))
                .limit(1).fetchOptional(row -> id(row.get(ID)));
    }

    @Override
    public void linkLegacyRepublish(long tenantId, PublicId authorId, PublicId sourceCommentId,
                                    PublicId publishedCommentId) {
        try {
            int affected = dsl.update(COMMENT).set(LEGACY_SOURCE_COMMENT_ID, bytes(sourceCommentId))
                    .where(ID.eq(bytes(publishedCommentId))).and(TENANT_ID.eq(tenantId))
                    .and(AUTHOR_ID.eq(bytes(authorId))).and(ANONYMOUS.isFalse())
                    .and(LEGACY_SOURCE_COMMENT_ID.isNull()).execute();
            if (affected == 1) return;
            Optional<PublicId> existing = legacyRepublishTarget(tenantId, authorId, sourceCommentId);
            if (existing.filter(publishedCommentId::equals).isPresent()) return;
            throw ErrorCode.CONFLICT.of("历史匿名评论实名重发映射已存在或目标评论不匹配");
        } catch (RuntimeException ex) {
            if (isDuplicateKey(ex)) {
                throw ErrorCode.CONFLICT.of("历史匿名评论已被另一请求实名重发");
            }
            throw ex;
        }
    }

    @Override
    public CursorPage<Comment> topLevelOf(PublicId contentId, String cursor, int limit, boolean hottest) {
        Condition condition = CONTENT_ID.eq(bytes(contentId)).and(PARENT_ID.isNull()).and(ANONYMOUS.isFalse());
        // HOTTEST（论坛审查 Phase 2 / 执行计划 B1.3）：回复数降序、id 降序收尾。reply_count 无列、
        // 由带索引的 root_id 子查询实时推导，候选集是单篇内容的评论，代价可控。
        // 游标必须是复合 keyset（replyCount:id）：只按 id 跳页会把"热度低于游标但 id 更大"的
        // 评论整段跳过（重复返回 + 永久不可达）。
        return page(condition, cursor, limit,
                hottest ? new org.jooq.OrderField<?>[] {REPLY_COUNT.desc(), ID.desc()}
                        : new org.jooq.OrderField<?>[] {ID.desc()},
                hottest);
    }

    @Override
    public CursorPage<Comment> repliesOf(PublicId rootCommentId, String cursor, int limit) {
        // 顶层评论自身 parent_id 为 NULL，天然不会混进回复流。
        Condition condition = ROOT_ID.eq(bytes(rootCommentId)).and(PARENT_ID.isNotNull()).and(ANONYMOUS.isFalse());
        // 显式 ORDER BY id desc（B1.3）：无序 LIMIT 的返回顺序由执行计划决定，跨页必重复/漏读。
        return page(condition, cursor, limit, new org.jooq.OrderField<?>[] {ID.desc()}, false);
    }

    @Override
    public java.util.Map<PublicId, List<Comment>> recentRepliesByRootIds(
            java.util.Collection<PublicId> rootIds, int perRootLimit) {
        if (rootIds == null || rootIds.isEmpty() || perRootLimit < 1) {
            return java.util.Map.of();
        }
        List<byte[]> keys = rootIds.stream().map(id -> bytes(id)).distinct().toList();
        // 每根最新 N 条用窗口函数 ROW_NUMBER() OVER (PARTITION BY root_id ORDER BY id DESC) 一次取回，
        // 避免 N 次单根小查询的 N+1。外层按 root_id, id DESC 排序，应用层按 root_id 分组即可。
        org.jooq.Field<Integer> rn = org.jooq.impl.DSL.rowNumber()
                .over().partitionBy(ROOT_ID).orderBy(ID.desc());
        java.util.List<org.jooq.Field<?>> projected = new java.util.ArrayList<>(java.util.List.of(COLUMNS));
        projected.add(rn.as("preview_rn"));
        org.jooq.Table<?> sub = dsl.select(projected).from(COMMENT)
                .where(ROOT_ID.in(keys))
                .and(PARENT_ID.isNotNull())
                .and(ANONYMOUS.isFalse())
                .asTable("reply_preview_rn");
        org.jooq.Field<Integer> previewRn = java.util.Objects.requireNonNull(
                sub.field("preview_rn", Integer.class), "reply_preview_rn.preview_rn");
        List<Record> rows = dsl.select(sub.fields()).from(sub)
                .where(previewRn.le(perRootLimit))
                // 排序字段必须显式指到派生表：投影列沿用 content_comment 限定的字段对象，
                // sub.field("root_id") 渲染回去还是 content_comment.root_id → 真库 Unknown column。
                // （preview_rn 不踩坑是因为投影时 .as("preview_rn") 显式去限定。）
                .orderBy(org.jooq.impl.DSL.field(name("reply_preview_rn", "root_id")),
                        org.jooq.impl.DSL.field(name("reply_preview_rn", "id")).desc())
                .fetch();
        Map<PublicId, List<Comment>> byRoot = new java.util.LinkedHashMap<>();
        for (Comment reply : withMedia(rows)) {
            byRoot.computeIfAbsent(reply.rootId(), ignored -> new ArrayList<>()).add(reply);
        }
        return byRoot;
    }

    @Override
    public CursorPage<Comment> byAuthor(PublicId authorId, long tenantId, String cursor, int limit) {
        Condition condition = AUTHOR_ID.eq(bytes(authorId)).and(TENANT_ID.eq(tenantId)).and(ANONYMOUS.isFalse());
        return page(condition, cursor, limit, new org.jooq.OrderField<?>[] {ID.desc()}, false);
    }

    @Override
    public CursorPage<Comment> legacyAnonymousByAuthor(long tenantId, PublicId authorId, String cursor, int limit) {
        Condition condition = TENANT_ID.eq(tenantId).and(AUTHOR_ID.eq(bytes(authorId)))
                .and(ANONYMOUS.isTrue()).and(STATE.ne(STATE_DELETED)).and(DELETED_AT.isNull());
        return page(condition, cursor, limit, new org.jooq.OrderField<?>[] {ID.desc()}, false);
    }

    @Override
    public CursorPage<CommentRepository.LegacyAnonymousNotice> findLegacyAnonymousNoticePage(
            String cursor, int limit) {
        if (limit < 1 || limit > 100) {
            throw ErrorCode.VALIDATION_FAILED.of("历史匿名评论提醒扫描页大小须为 1..100");
        }
        Condition condition = ANONYMOUS.isTrue().and(STATE.ne(STATE_DELETED)).and(DELETED_AT.isNull());
        if (cursor != null && !cursor.isBlank()) {
            condition = condition.and(ID.gt(UuidBytes.toBytes(PublicId.parse(cursor).uuid())));
        }
        List<CommentRepository.LegacyAnonymousNotice> fetched = dsl
                .select(TENANT_ID, AUTHOR_ID, ID)
                .from(COMMENT)
                .where(condition)
                .orderBy(ID)
                .limit(limit + 1)
                .fetch(row -> new CommentRepository.LegacyAnonymousNotice(
                        requireColumn(row.get(TENANT_ID), "tenant_id", "LegacyAnonymousNotice", null),
                        id(row.get(AUTHOR_ID)), id(row.get(ID))));
        return SocialValues.pageOf(fetched, limit, item -> item.commentId().value());
    }

    @Override
    public long countOf(PublicId contentId) {
        Objects.requireNonNull(contentId, "contentId");
        // 口径与楼中楼计数（REPLY_COUNT）及详情出口（JooqCommentThreadQueryAdapter.countOf）统一（B2）：
        // 已删（deleted_at 非空 或 state=DELETED）的行不计入——"删了就不算"。此前这里数的是该内容下
        // 所有行（含已删），与内容侧同名方法 countOf 语义相反，两端口同名不同义必然对不上。
        Integer count = dsl.selectCount().from(COMMENT)
                .where(CONTENT_ID.eq(bytes(contentId)))
                .and(DELETED_AT.isNull())
                .and(STATE.ne(STATE_DELETED))
                .and(STATE.ne(STATE_POLICY_HIDDEN))
                .and(ANONYMOUS.isFalse())
                .and(PARENT_ID.isNull().or(publicRoot()))
                .fetchOne(0, Integer.class);
        return count == null ? 0L : count;
    }

    private Condition publicRoot() {
        Table<?> root = table(name("content_comment")).as("public_root");
        return org.jooq.impl.DSL.exists(dsl.selectOne().from(root)
                .where(field(name("public_root", "id"), byte[].class).eq(ROOT_ID))
                .and(field(name("public_root", "anonymous"), Boolean.class).isFalse()));
    }

    @Override
    public List<Comment> recentOf(PublicId contentId, int limit) {
        Objects.requireNonNull(contentId, "contentId");
        int bounded = Math.max(1, limit);
        List<Record> rows = dsl.select(COLUMNS).from(COMMENT)
                .where(CONTENT_ID.eq(bytes(contentId)))
                .orderBy(ID.desc())
                .limit(bounded)
                .fetch();
        return withMedia(rows);
    }

    @Override
    public Optional<Instant> lastAuthoredAt(long tenantId, PublicId authorId) {
        // 含已删/被折叠行：删评不能洗掉冷却计时，否则"发一条删一条"绕过间隔闸（端口契约口径）。
        LocalDateTime last = dsl.select(org.jooq.impl.DSL.max(CREATED_AT)).from(COMMENT)
                .where(AUTHOR_ID.eq(bytes(authorId)))
                .and(TENANT_ID.eq(tenantId))
                .fetchOne(0, LocalDateTime.class);
        return last == null ? Optional.empty() : Optional.of(last.toInstant(java.time.ZoneOffset.UTC));
    }

    @Override
    public long countAuthoredSince(long tenantId, PublicId authorId, Instant since) {
        Integer count = dsl.selectCount().from(COMMENT)
                .where(AUTHOR_ID.eq(bytes(authorId)))
                .and(TENANT_ID.eq(tenantId))
                .and(CREATED_AT.ge(LocalDateTime.ofInstant(since, java.time.ZoneOffset.UTC)))
                .fetchOne(0, Integer.class);
        return count == null ? 0L : count;
    }

    @Override
    public CursorPage<Comment> adminPageOfContent(long tenantId, PublicId contentId, String cursor, int limit) {
        // 治理视角不过滤状态（端口契约）：已删/被举报折叠的楼层对管理员同样可见。
        Condition condition = TENANT_ID.eq(tenantId).and(CONTENT_ID.eq(bytes(contentId)));
        return page(condition, cursor, limit, new org.jooq.OrderField<?>[] {ID.desc()}, false);
    }

    @Override
    public CursorPage<Comment> adminPageByAuthor(long tenantId, PublicId authorId, String cursor, int limit) {
        // 治理视角不过滤状态（端口契约）；租户+作者双谓词，游标按 id 倒序。
        Condition condition = TENANT_ID.eq(tenantId).and(AUTHOR_ID.eq(bytes(authorId)));
        return page(condition, cursor, limit, new org.jooq.OrderField<?>[] {ID.desc()}, false);
    }

    @Override
    public java.util.Optional<com.feige.v2.kernel.anon.AnonymousPersona> findAuthorPersonaInThread(
            PublicId contentId, PublicId authorId) {
        Objects.requireNonNull(contentId, "contentId");
        Objects.requireNonNull(authorId, "authorId");
        // 含已删/被折叠行（端口契约：删评不能洗掉本帖身份）；不按状态过滤、不过滤 deleted_at。
        // 只读 anon_alias/anon_avatar_key 列（NULL 不派生 legacy——写路径冲突集只需要真实占用）。
        Record row = dsl.select(ANON_ALIAS, ANON_AVATAR_KEY).from(COMMENT)
                .where(CONTENT_ID.eq(bytes(contentId)))
                .and(AUTHOR_ID.eq(bytes(authorId)))
                .and(ANONYMOUS.isTrue())
                .and(ANON_ALIAS.isNotNull())
                .orderBy(CREATED_AT.asc(), ID.asc())
                .limit(1)
                .fetchOne();
        return Optional.ofNullable(row).map(found -> personaOfRow(found.get(ANON_ALIAS), found.get(ANON_AVATAR_KEY)));
    }

    @Override
    public java.util.Set<com.feige.v2.kernel.anon.AnonymousPersona> findThreadPersonas(PublicId contentId) {
        Objects.requireNonNull(contentId, "contentId");
        // distinct (anon_alias, anon_avatar_key)：含已删/被折叠行（防"删评洗身份"）。
        // 残缺行（头像 key 未知）跳过——冲突集漏一个残缺身份的代价远小于发评论整链失败。
        java.util.Set<com.feige.v2.kernel.anon.AnonymousPersona> personas = new java.util.HashSet<>();
        for (Record row : dsl.selectDistinct(ANON_ALIAS, ANON_AVATAR_KEY).from(COMMENT)
                .where(CONTENT_ID.eq(bytes(contentId)))
                .and(ANONYMOUS.isTrue())
                .and(ANON_ALIAS.isNotNull())
                .fetch()) {
            com.feige.v2.kernel.anon.AnonymousPersona persona =
                    personaOfRow(row.get(ANON_ALIAS), row.get(ANON_AVATAR_KEY));
            if (persona != null) {
                personas.add(persona);
            }
        }
        return personas;
    }

    /** 直读列构造 persona：残缺（昵称空/头像未知）返回 null，绝不抛错。 */
    private static com.feige.v2.kernel.anon.AnonymousPersona personaOfRow(String alias, String avatarKey) {
        if (!personaColumnsIntact(alias, avatarKey)) {
            return null;
        }
        return new com.feige.v2.kernel.anon.AnonymousPersona(alias, avatarKey);
    }

    private CursorPage<Comment> page(Condition condition, String cursor, int limit,
            org.jooq.OrderField<?>[] ordering, boolean heatKeyset) {
        int bounded = Math.max(1, limit);
        Condition keyset = condition;
        if (cursor != null && !cursor.isBlank()) {
            keyset = keyset.and(heatKeyset ? heatKeysetPredicate(cursor) : ID.lt(idBytes(cursor)));
        }
        List<Record> fetched = dsl.select(COLUMNS).from(COMMENT)
                .where(keyset)
                .orderBy(ordering)
                .limit(bounded + 1)
                .fetch();
        List<Comment> comments = withMedia(fetched);
        return SocialValues.pageOf(comments, bounded,
                heatKeyset ? comment -> comment.replyCount() + ":" + comment.id().value()
                        : comment -> comment.id().value());
    }

    /**
     * HOTTEST 复合 keyset 谓词（B1.3）：{@code reply_count < c OR (reply_count = c AND id < x)}。
     * WHERE 不能引用 SELECT 别名，这里用与 ORDER BY 同一子查询的无别名形态；游标格式
     * {@code replyCount:commentId} 对客户端不透明，解析失败按 400 拒绝（与内容/搜索游标同口径）。
     */
    private static Condition heatKeysetPredicate(String cursor) {
        int separator = cursor.indexOf(':');
        if (separator <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("评论热度游标格式非法（应为 replyCount:commentId）");
        }
        final int heat;
        try {
            heat = Integer.parseInt(cursor.substring(0, separator));
        } catch (NumberFormatException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("评论热度游标的热度值不是整数");
        }
        PublicId tail = PublicId.parse(cursor.substring(separator + 1));
        return REPLY_COUNT_EXPR.lessThan(heat)
                .or(REPLY_COUNT_EXPR.eq(heat).and(ID.lt(UuidBytes.toBytes(tail.uuid()))));
    }

    private static byte[] idBytes(String cursor) {
        return UuidBytes.toBytes(PublicId.parse(cursor).uuid());
    }

    private Optional<Comment> fetchOne(Condition condition) {
        List<Record> rows = dsl.select(COLUMNS).from(COMMENT).where(condition).limit(1).fetch();
        return rows.stream().findFirst().map(row -> map(row,
                loadMedia(List.of(id(row.get(ID)))).getOrDefault(id(row.get(ID)), List.of())));
    }

    /** 行集 → 聚合（一次配图批查附加到整页，杜绝 N+1）。 */
    private List<Comment> withMedia(List<Record> rows) {
        Map<PublicId, List<PublicId>> media = loadMedia(rows.stream()
                .map(row -> id(row.get(ID))).toList());
        return rows.stream().map(row -> map(row, media.getOrDefault(id(row.get(ID)), List.of()))).toList();
    }

    /** 兼容旧签名（无配图装载）：仅测试/诊断使用。 */
    Comment map(Record row) {
        return map(row, List.of());
    }

    Comment map(Record row, List<PublicId> mediaIds) {
        PublicId commentId = requireColumn(id(row.get(ID)), "id", "评论", null);
        boolean anonymous = Boolean.TRUE.equals(row.get(ANONYMOUS));
        byte[] pseudonymBytes = row.get(PSEUDONYM_ID);
        // persona 两列三段兜底（与 db.content 的 JooqAnonymousPersonaAdapter 同口径，D10）：
        // 列固化且头像 key 可识别 → 直读；列 NULL/残缺但 pseudonymId 在 → 按存量别名确定性派生
        // （读侧不落库、幂等，同一种子恒同一身份）；都缺 → 保持 null，聚合不变式显式拒绝。
        String anonAlias = row.get(ANON_ALIAS);
        String anonAvatarKey = row.get(ANON_AVATAR_KEY);
        if (anonymous && !personaColumnsIntact(anonAlias, anonAvatarKey)) {
            if (pseudonymBytes == null) {
                anonAlias = null;
                anonAvatarKey = null;
            } else {
                com.feige.v2.kernel.anon.AnonymousPersona legacy =
                        com.feige.v2.kernel.anon.AnonymousPersonaGenerator.legacyDerive(pseudonymBytes);
                anonAlias = legacy.alias();
                anonAvatarKey = legacy.avatarKey();
            }
        }
        return Comment.restore(commentId,
                requireColumn(id(row.get(CONTENT_ID)), "content_id", "评论", commentId),
                requireColumn(row.get(TENANT_ID), "tenant_id", "评论", commentId),
                requireColumn(id(row.get(AUTHOR_ID)), "author_id", "评论", commentId),
                anonymous,
                id(pseudonymBytes),
                anonAlias,
                anonAvatarKey,
                requireColumn(verificationOf(row.get(AUTHOR_VERIFICATION)), "author_verification", "评论", commentId),
                id(row.get(PARENT_ID)),
                requireColumn(id(row.get(ROOT_ID)), "root_id", "评论", commentId),
                id(bytesOrNull(row, "reply_to_account_id")),
                id(bytesOrNull(row, "reply_to_comment_id")),
                openBody(commentId, requireColumn(row.get(BODY_CIPHERTEXT), "body_ciphertext", "评论", commentId)),
                requireColumn(statusOf(row.get(STATE)), "state", "评论", commentId),
                requireInstant(row.get(CREATED_AT), "created_at", "评论", commentId),
                // 表无 updated_at 列：以 created_at 还原（编辑时刻不留痕，见类注释的错位清单）。
                requireInstant(row.get(CREATED_AT), "created_at", "评论", commentId),
                SocialValues.instant(row.get(DELETED_AT)),
                row.get(REPLY_COUNT) == null ? 0 : row.get(REPLY_COUNT),
                requireColumn(row.get(VERSION), "version", "评论", commentId),
                mediaIds);
    }

    /** 按列名从行取二进制值（P0-3）：对基表与派生表投影都稳健，不依赖 Field 实例同一性。 */
    private static byte[] bytesOrNull(org.jooq.Record row, String columnName) {
        Object value = row.get(columnName);
        return value instanceof byte[] bytes ? bytes : null;
    }

    /** persona 两列是否完整可用：昵称非空且头像 key 在目录内（残缺按未分配处理，走 legacy 派生）。 */
    private static boolean personaColumnsIntact(String alias, String avatarKey) {
        return alias != null && !alias.isBlank()
                && com.feige.v2.kernel.anon.AnonymousPersonaCatalog.isKnownAvatar(avatarKey);
    }

    private byte[] sealBody(Comment comment) {
        return cipher.encrypt(comment.persistedBodyForStorage(), bodyAad(comment.id()));
    }

    private String openBody(PublicId commentId, byte[] ciphertext) {
        return cipher.decryptToText(ciphertext, bodyAad(commentId));
    }

    /**
     * 评论正文密文的唯一 AAD 出口（W8-E2E-P0-4）：本类是这张列的<b>唯一写入方</b>，
     * 库里每一行密文都带着这套 AAD；读取方（content 上下文的评论线程适配器）必须委托本出口，
     * 否则同一列密文两套 AAD，详情页带评论必 500。
     */
    public static String bodyAad(PublicId commentId) {
        return "social:comment:" + commentId.value() + ":body";
    }

    private ContentSnapshot contentSnapshot(PublicId contentId) {
        Record row = dsl.select(CONTENT_POLICY_VERSION, CONTENT_VERIFICATION_SCHOOL_ID)
                .from(CONTENT)
                .where(field(name("content", "id"), byte[].class).eq(bytes(contentId)))
                .limit(1)
                .fetchOne();
        if (row == null) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("评论所属内容不存在: " + contentId);
        }
        return new ContentSnapshot(requireColumn(row.get(CONTENT_POLICY_VERSION), "policy_version", "内容", contentId),
                row.get(CONTENT_VERIFICATION_SCHOOL_ID));
    }

    private static record ContentSnapshot(long policyVersion, Long verificationSchoolId) {
    }

    static String stateOf(CommentStatus status) {
        return switch (status) {
            case VISIBLE -> STATE_PUBLISHED;
            case HIDDEN_BY_REPORT -> STATE_HIDDEN;
            case POLICY_HIDDEN -> STATE_POLICY_HIDDEN;
            case DELETED -> STATE_DELETED;
        };
    }

    static CommentStatus statusOf(String state) {
        if (state == null) {
            return null;
        }
        return switch (state) {
            case STATE_PUBLISHED -> CommentStatus.VISIBLE;
            case STATE_HIDDEN -> CommentStatus.HIDDEN_BY_REPORT;
            case STATE_POLICY_HIDDEN -> CommentStatus.POLICY_HIDDEN;
            case STATE_DELETED -> CommentStatus.DELETED;
            default -> throw ErrorCode.INTERNAL_ERROR.of("评论 state 列出现未知值: " + state);
        };
    }

    private static VerificationStatus verificationOf(String raw) {
        if (raw == null || raw.isBlank()) {
            throw ErrorCode.INTERNAL_ERROR.of("评论的 author_verification 列为空");
        }
        return VerificationStatus.fromStorage(raw);
    }
}
