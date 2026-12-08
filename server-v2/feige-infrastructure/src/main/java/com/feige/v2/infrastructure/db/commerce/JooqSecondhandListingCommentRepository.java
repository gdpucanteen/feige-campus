package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.instant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.pageOf;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireColumn;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireInstant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.trade.SecondhandListingComment;
import com.feige.v2.commerce.port.SecondhandListingCommentRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code secondhand_listing_comment}（V66）的 jOOQ 仓储：商品留言唯一的落库通道。
 *
 * <p><b>正文是密文列</b>：与商品描述、内容评论同一套 AES-GCM 组件（{@link AesGcmCipher}），
 * AAD 绑留言 ID（{@link #aad}）——密文搬到自己行之外就解不开。作者认证快照随 insert 冻结，
 * 读取时原样带回（作者事后掉认证不改变历史留言的展示事实）。
 *
 * <p><b>软删在端口内固定成立</b>：所有读路径都带 {@code state = 'PUBLISHED'} 与租户谓词；
 * {@link #softDelete} 的 WHERE 同样限定 PUBLISHED——对已删留言再删影响 0 行，
 * 幂等由应用层收口（绝不把"已删"升级成错误）。
 */
public final class JooqSecondhandListingCommentRepository implements SecondhandListingCommentRepository {

    private static final Table<?> COMMENTS = table(name("secondhand_listing_comment"));
    private static final Table<?> AUTHOR_LOCKS = table(name("secondhand_listing_comment_author_lock"));
    private static final Table<?> NOTIFICATIONS = table(name("notification"));

    private static final Field<Long> LOCK_TENANT_ID =
            field(name("secondhand_listing_comment_author_lock", "tenant_id"), Long.class);
    private static final Field<byte[]> LOCK_AUTHOR_ID =
            field(name("secondhand_listing_comment_author_lock", "author_id"), byte[].class);

    private static final Field<byte[]> ID = field(name("secondhand_listing_comment", "id"), byte[].class);
    private static final Field<Long> TENANT_ID =
            field(name("secondhand_listing_comment", "tenant_id"), Long.class);
    private static final Field<byte[]> LISTING_ID =
            field(name("secondhand_listing_comment", "listing_id"), byte[].class);
    private static final Field<byte[]> AUTHOR_ID =
            field(name("secondhand_listing_comment", "author_id"), byte[].class);
    private static final Field<byte[]> BODY_CIPHERTEXT =
            field(name("secondhand_listing_comment", "body_ciphertext"), byte[].class);
    private static final Field<String> AUTHOR_VERIFICATION =
            field(name("secondhand_listing_comment", "author_verification"), String.class);
    private static final Field<Long> AUTHOR_VERIFICATION_SCHOOL_ID =
            field(name("secondhand_listing_comment", "author_verification_school_id"), Long.class);
    private static final Field<Boolean> ANONYMOUS =
            field(name("secondhand_listing_comment", "anonymous"), Boolean.class);
    private static final Field<String> STATE = field(name("secondhand_listing_comment", "state"), String.class);
    private static final Field<LocalDateTime> DELETED_AT =
            field(name("secondhand_listing_comment", "deleted_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> CREATED_AT =
            field(name("secondhand_listing_comment", "created_at"), LocalDateTime.class);
    private static final Field<byte[]> NOTIFICATION_RECIPIENT = field(name("notification", "recipient_id"), byte[].class);
    private static final Field<String> NOTIFICATION_DEDUPE = field(name("notification", "dedupe_key"), String.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, LISTING_ID, AUTHOR_ID, BODY_CIPHERTEXT,
            AUTHOR_VERIFICATION, AUTHOR_VERIFICATION_SCHOOL_ID, ANONYMOUS, STATE, CREATED_AT};

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqSecondhandListingCommentRepository(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    @Override
    public boolean insert(SecondhandListingComment comment) {
        Objects.requireNonNull(comment, "comment");
        try {
            dsl.insertInto(COMMENTS)
                    .set(ID, UuidBytes.toBytes(comment.id().uuid()))
                    .set(TENANT_ID, comment.tenantId())
                    .set(LISTING_ID, UuidBytes.toBytes(comment.listingId().uuid()))
                    .set(AUTHOR_ID, UuidBytes.toBytes(comment.authorId().uuid()))
                    .set(BODY_CIPHERTEXT, cipher.encrypt(comment.body().getBytes(StandardCharsets.UTF_8),
                            aad(comment.id())))
                    .set(AUTHOR_VERIFICATION, comment.verification().verification().name())
                    .set(AUTHOR_VERIFICATION_SCHOOL_ID, comment.verification().verificationSchoolId())
                    .set(ANONYMOUS, comment.anonymous())
                    .set(STATE, comment.state().name())
                    .set(CREATED_AT, utc(comment.createdAt()))
                    .execute();
        } catch (RuntimeException ex) {
            // 正常 INSERT、错误照抛，只把数据库判定的唯一键冲突当成 false（幂等重放由上层处理）。
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            return false;
        }
        return true;
    }

    @Override
    public CursorPage<SecondhandListingComment> findPageByListing(long tenantId, PublicId listingId, String cursor,
                                                                  int pageSize) {
        return findPageByListing(tenantId, listingId, cursor, pageSize, false);
    }

    @Override
    public CursorPage<SecondhandListingComment> findPublicPageByListing(long tenantId, PublicId listingId,
                                                                        String cursor, int pageSize) {
        return findPageByListing(tenantId, listingId, cursor, pageSize, true);
    }

    @Override
    public CursorPage<SecondhandListingComment> findLegacyAnonymousPageByAuthor(long tenantId, PublicId authorId,
                                                                                String cursor, int pageSize) {
        Objects.requireNonNull(authorId, "authorId");
        Condition predicate = TENANT_ID.eq(tenantId)
                .and(AUTHOR_ID.eq(UuidBytes.toBytes(authorId.uuid())))
                .and(ANONYMOUS.isTrue())
                .and(STATE.in(SecondhandListingComment.State.PUBLISHED.name(),
                        SecondhandListingComment.State.POLICY_HIDDEN.name()));
        Condition condition = cursor == null || cursor.isBlank()
                ? predicate
                : predicate.and(ID.gt(UuidBytes.toBytes(PublicId.parse(cursor).uuid())));
        List<SecondhandListingComment> fetched = dsl.select(COLUMNS)
                .from(COMMENTS)
                .where(condition)
                .orderBy(ID)
                .limit(pageSize + 1)
                .fetch(this::map);
        return pageOf(fetched, pageSize, comment -> comment.id().value());
    }

    @Override
    public CursorPage<SecondhandListingCommentRepository.LegacyCommentNotice> findLegacyAnonymousNoticePage(
            String cursor, int pageSize) {
        Condition condition = ANONYMOUS.isTrue()
                .and(STATE.in(SecondhandListingComment.State.PUBLISHED.name(), "POLICY_HIDDEN"));
        if (cursor != null && !cursor.isBlank()) {
            condition = condition.and(ID.gt(UuidBytes.toBytes(PublicId.parse(cursor).uuid())));
        }
        List<SecondhandListingCommentRepository.LegacyCommentNotice> fetched =
                dsl.select(TENANT_ID, AUTHOR_ID, LISTING_ID, ID)
                        .from(COMMENTS)
                        .where(condition)
                        .orderBy(ID)
                        .limit(pageSize + 1)
                        .fetch(row -> new SecondhandListingCommentRepository.LegacyCommentNotice(
                                requireColumn(row.get(TENANT_ID), "tenant_id", "LegacyCommentNotice", null),
                                id(row.get(AUTHOR_ID)), id(row.get(LISTING_ID)), id(row.get(ID))));
        return pageOf(fetched, pageSize, item -> item.commentId().value());
    }

    private CursorPage<SecondhandListingComment> findPageByListing(long tenantId, PublicId listingId, String cursor,
                                                                   int pageSize, boolean publicOnly) {
        Objects.requireNonNull(listingId, "listingId");
        Condition predicate = TENANT_ID.eq(tenantId)
                .and(LISTING_ID.eq(UuidBytes.toBytes(listingId.uuid())))
                .and(STATE.eq(SecondhandListingComment.State.PUBLISHED.name()));
        if (publicOnly) {
            predicate = predicate.and(ANONYMOUS.isFalse());
        }
        Condition condition = cursor == null || cursor.isBlank()
                ? predicate
                : predicate.and(ID.gt(UuidBytes.toBytes(PublicId.parse(cursor).uuid())));
        List<SecondhandListingComment> fetched = dsl.select(COLUMNS)
                .from(COMMENTS)
                .where(condition)
                .orderBy(ID)
                .limit(pageSize + 1)
                .fetch(this::map);
        return pageOf(fetched, pageSize, comment -> comment.id().value());
    }

    /** 按主键取行，不限状态：删除用例要看到 DELETED 行才能收口"重复删幂等"（读者列表不走本方法）。 */
    @Override
    public Optional<SecondhandListingComment> findById(PublicId commentId) {
        Objects.requireNonNull(commentId, "commentId");
        return dsl.select(COLUMNS)
                .from(COMMENTS)
                .where(ID.eq(UuidBytes.toBytes(commentId.uuid())))
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    /**
     * 租户谓词下推到 SQL，不用端口的默认实现（默认是"按主键取行→解密正文→再在内存里 filter 判租户"）。
     *
     * <p>差别不是性能而是事实：默认路径会为一条不属于当前租户的留言把 {@code body_ciphertext}
     * 解成明文并构造出完整聚合，越权的读取已经在进程里发生了，随后的 filter 只是把它扔掉——
     * 日志、异常信息或调试器里都可能留下那份明文。谓词进 WHERE 后，跨租户的行根本不会被取出。
     */
    @Override
    public Optional<SecondhandListingComment> findByIdInTenant(PublicId commentId, long tenantId) {
        Objects.requireNonNull(commentId, "commentId");
        return dsl.select(COLUMNS)
                .from(COMMENTS)
                .where(ID.eq(UuidBytes.toBytes(commentId.uuid())))
                .and(TENANT_ID.eq(tenantId))
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    /**
     * 作者频控行锁（V186）：先幂等创建锁行，再以当前读锁定同一事务连接。
     * 重复键分支只把 tenant_id 赋回自身，既获取行锁又不吞掉非重复键错误。
     * 锁行随事务提交/回滚，动作与频控查询、留言插入共用调用方的工作单元。
     */
    @Override
    public <T> T withAuthorCadenceLock(long tenantId, PublicId authorId, java.util.function.Supplier<T> action) {
        Objects.requireNonNull(authorId, "authorId");
        Objects.requireNonNull(action, "action");
        dsl.insertInto(AUTHOR_LOCKS)
                .set(LOCK_TENANT_ID, tenantId)
                .set(LOCK_AUTHOR_ID, UuidBytes.toBytes(authorId.uuid()))
                .onDuplicateKeyUpdate().set(LOCK_TENANT_ID, LOCK_TENANT_ID)
                .execute();
        Long lockedTenant = dsl.select(LOCK_TENANT_ID)
                .from(AUTHOR_LOCKS)
                .where(LOCK_TENANT_ID.eq(tenantId))
                .and(LOCK_AUTHOR_ID.eq(UuidBytes.toBytes(authorId.uuid())))
                .forUpdate()
                .fetchOne(LOCK_TENANT_ID);
        if (lockedTenant == null || lockedTenant.longValue() != tenantId) {
            throw ErrorCode.INTERNAL_ERROR.of("商品留言作者频控行锁缺失: " + authorId);
        }
        return action.get();
    }

    @Override
    public java.util.Optional<java.time.Instant> lastAuthoredAt(long tenantId, PublicId authorId) {
        java.util.Objects.requireNonNull(authorId, "authorId");
        var row = dsl.select(CREATED_AT)
                .from(COMMENTS)
                .where(TENANT_ID.eq(tenantId))
                .and(AUTHOR_ID.eq(UuidBytes.toBytes(authorId.uuid())))
                .orderBy(CREATED_AT.desc())
                .limit(1)
                .fetchOne();
        return row == null || row.get(CREATED_AT) == null
                ? java.util.Optional.empty()
                : java.util.Optional.of(instant(row.get(CREATED_AT)));
    }

    @Override
    public long countAuthoredSince(long tenantId, PublicId authorId, java.time.Instant since) {
        java.util.Objects.requireNonNull(authorId, "authorId");
        Long total = dsl.selectCount()
                .from(COMMENTS)
                .where(TENANT_ID.eq(tenantId))
                .and(AUTHOR_ID.eq(UuidBytes.toBytes(authorId.uuid())))
                .and(CREATED_AT.ge(utc(since)))
                .fetchOne(r -> r.get(0, Long.class));
        return total == null ? 0L : total;
    }

    @Override
    public boolean softDelete(PublicId commentId, long tenantId, java.time.Instant at) {
        Objects.requireNonNull(commentId, "commentId");
        int affected = dsl.update(COMMENTS)
                .set(STATE, SecondhandListingComment.State.DELETED.name())
                .set(DELETED_AT, utc(at))
                .where(ID.eq(UuidBytes.toBytes(commentId.uuid())))
                .and(TENANT_ID.eq(tenantId))
                .and(STATE.in(SecondhandListingComment.State.PUBLISHED.name(),
                        SecondhandListingComment.State.POLICY_HIDDEN.name()))
                .execute();
        return affected > 0;
    }

    private SecondhandListingComment map(Record row) {
        PublicId commentId = requireColumn(id(row.get(ID)), "id", "商品留言", null);
        return new SecondhandListingComment(
                commentId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "商品留言", commentId),
                requireColumn(id(row.get(LISTING_ID)), "listing_id", "商品留言", commentId),
                requireColumn(id(row.get(AUTHOR_ID)), "author_id", "商品留言", commentId),
                decryptBody(row.get(BODY_CIPHERTEXT), commentId),
                Boolean.TRUE.equals(row.get(ANONYMOUS)),
                new SecondhandListingComment.AuthorVerification(
                        verificationOf(row.get(AUTHOR_VERIFICATION), commentId),
                        row.get(AUTHOR_VERIFICATION_SCHOOL_ID)),
                enumOf(requireColumn(row.get(STATE), "state", "商品留言", commentId), commentId),
                requireInstant(row.get(CREATED_AT), "created_at", "商品留言", commentId));
    }

    private String decryptBody(byte[] ciphertext, PublicId commentId) {
        if (ciphertext == null || ciphertext.length == 0) {
            throw ErrorCode.INTERNAL_ERROR.of("商品留言 " + commentId + " 的正文密文缺失");
        }
        return cipher.decryptToText(ciphertext, aad(commentId));
    }

    /** 认证快照取值域冻结在契约枚举：历史行出现未知取值按内部错误处理（需要数据回填或补映射）。 */
    private static com.feige.v2.contracts.access.VerificationStatus verificationOf(String raw, PublicId commentId) {
        if (raw == null) {
            return com.feige.v2.contracts.access.VerificationStatus.UNVERIFIED;
        }
        try {
            return com.feige.v2.contracts.access.VerificationStatus.fromStorage(raw);
        } catch (RuntimeException unknown) {
            throw ErrorCode.INTERNAL_ERROR.of("商品留言 " + commentId + " 的 author_verification 取值 " + raw
                    + " 不在 VerificationStatus 之内（需要数据回填或补映射）", unknown);
        }
    }

    private static SecondhandListingComment.State enumOf(String raw, PublicId commentId) {
        try {
            return SecondhandListingComment.State.valueOf(raw);
        } catch (IllegalArgumentException unknown) {
            throw ErrorCode.INTERNAL_ERROR.of("商品留言 " + commentId + " 的 state 取值 " + raw
                    + " 不在 State 之内（需要数据回填或补映射）", unknown);
        }
    }

    static String aad(PublicId commentId) {
        return "secondhand-listing-comment:" + commentId.value() + ":body";
    }
}
