package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.instant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireColumn;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireInstant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.trade.SecondhandTransactionRating;
import com.feige.v2.commerce.domain.trade.SecondhandTransactionRating.Dimensions;
import com.feige.v2.commerce.domain.trade.SecondhandTransactionRating.RatedSide;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.commerce.port.SecondhandTransactionRatingRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/** V49 评价仓储；订单读取与评价查询/写入均限定 tenant_id，重复写入由数据库唯一键原子拒绝。 */
public final class JooqSecondhandTransactionRatingRepository implements SecondhandTransactionRatingRepository {

    private static final Table<?> RATINGS = table(name("secondhand_transaction_rating"));
    private static final Table<?> ORDERS = table(name("secondhand_order"));
    /**
     * 重加密失败跳过表借用 durable_job（台账 O-04 第②件，不新增迁移）：每条确定性失败记一行
     * BLOCKED（该状态语义就是"无法自动收敛、不得进入下一次重试、必须人工介入"），
     * 唯一键 (job_type, business_key) 保证一行评价只登记一次；两个 dispatcher 都按已登记
     * 处理器的 job_type 领取，不会把这里的跳过行领走执行。
     */
    private static final Table<?> ENCRYPT_SKIP_JOBS = table(name("durable_job"));
    private static final Field<byte[]> ID = field(name("secondhand_transaction_rating", "id"), byte[].class);
    private static final Field<Long> TENANT = field(name("secondhand_transaction_rating", "tenant_id"), Long.class);
    private static final Field<byte[]> ORDER = field(name("secondhand_transaction_rating", "order_id"), byte[].class);
    private static final Field<byte[]> RATER = field(name("secondhand_transaction_rating", "rater_id"), byte[].class);
    private static final Field<byte[]> RATEE = field(name("secondhand_transaction_rating", "ratee_id"), byte[].class);
    private static final Field<String> SIDE = field(name("secondhand_transaction_rating", "rated_side"), String.class);
    private static final Field<Integer> SCORE = field(name("secondhand_transaction_rating", "score"), Integer.class);
    private static final Field<Integer> COMMUNICATION = field(name("secondhand_transaction_rating", "communication"), Integer.class);
    private static final Field<Integer> ITEM_ACCURACY = field(name("secondhand_transaction_rating", "item_accuracy"), Integer.class);
    private static final Field<Integer> HANDOFF = field(name("secondhand_transaction_rating", "handoff"), Integer.class);
    private static final Field<String> COMMENT = field(name("secondhand_transaction_rating", "comment_text"), String.class);
    private static final Field<Byte> IS_POSITIVE =
            field(name("secondhand_transaction_rating", "is_positive"), Byte.class);
    private static final Field<byte[]> COMMENT_CIPHERTEXT =
            field(name("secondhand_transaction_rating", "comment_ciphertext"), byte[].class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("secondhand_transaction_rating", "created_at"),
            LocalDateTime.class);

    /** durable_job 跳过行用到的列（durable_job 与本表同库同 schema，直接相关子查询/写入）。 */
    private static final Field<byte[]> SKIP_JOB_ID = field(name("durable_job", "id"), byte[].class);
    private static final Field<String> SKIP_JOB_TYPE = field(name("durable_job", "job_type"), String.class);
    private static final Field<String> SKIP_JOB_KEY = field(name("durable_job", "business_key"), String.class);
    private static final Field<String> SKIP_JOB_STATE = field(name("durable_job", "state"), String.class);
    private static final Field<String> SKIP_JOB_ERROR = field(name("durable_job", "last_error"), String.class);
    private static final Field<LocalDateTime> SKIP_RUN_AFTER =
            field(name("durable_job", "run_after"), LocalDateTime.class);
    private static final Field<LocalDateTime> SKIP_CREATED_AT =
            field(name("durable_job", "created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> SKIP_UPDATED_AT =
            field(name("durable_job", "updated_at"), LocalDateTime.class);

    /** durable_job.job_type 跳过行的类型值（VARCHAR(64) 内；两个 dispatcher 的处理器清单都不含它）。 */
    static final String ENCRYPT_SKIP_JOB_TYPE = "SECONDHAND_COMMENT_ENCRYPT_SKIP";
    /** durable_job.business_key 前缀 + 大写 HEX(BINARY(16))：SQL 侧可用 hex() 从行主键算出同一个串。 */
    private static final String ENCRYPT_SKIP_KEY_PREFIX = "secondhand-comment-encrypt:";
    private static final int LAST_ERROR_MAX = 1024;

    private static final Field<byte[]> ORDER_ID = field(name("secondhand_order", "id"), byte[].class);
    private static final Field<Long> ORDER_TENANT = field(name("secondhand_order", "tenant_id"), Long.class);
    private static final Field<byte[]> BUYER = field(name("secondhand_order", "buyer_id"), byte[].class);
    private static final Field<byte[]> SELLER = field(name("secondhand_order", "seller_id"), byte[].class);
    private static final Field<String> ORDER_STATE = field(name("secondhand_order", "order_state"), String.class);
    /** 评价窗口起算点（2026-11-14）：COMPLETED 时非空。 */
    private static final Field<LocalDateTime> ORDER_COMPLETED_AT =
            field(name("secondhand_order", "completed_at"), LocalDateTime.class);

    private static final Field<?>[] RATING_COLUMNS = {ID, TENANT, ORDER, RATER, RATEE, SIDE, SCORE,
            COMMUNICATION, ITEM_ACCURACY, HANDOFF, COMMENT, COMMENT_CIPHERTEXT, CREATED_AT};

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqSecondhandTransactionRatingRepository(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    @Override
    public Optional<OrderFacts> findOrder(long tenantId, PublicId orderId) {
        Objects.requireNonNull(orderId, "orderId");
        return dsl.select(ORDER_ID, ORDER_TENANT, BUYER, SELLER, ORDER_STATE, ORDER_COMPLETED_AT)
                .from(ORDERS)
                .where(ORDER_TENANT.eq(tenantId))
                .and(ORDER_ID.eq(UuidBytes.toBytes(orderId.uuid())))
                .limit(1)
                .fetchOptional(row -> new OrderFacts(
                        requireColumn(id(row.get(ORDER_ID)), "id", "订单", orderId),
                        requireColumn(row.get(ORDER_TENANT), "tenant_id", "订单", orderId),
                        requireColumn(id(row.get(BUYER)), "buyer_id", "订单", orderId),
                        requireColumn(id(row.get(SELLER)), "seller_id", "订单", orderId),
                        TradeOrderState.valueOf(requireColumn(row.get(ORDER_STATE), "order_state", "订单", orderId)),
                        // completed_at 可空（未完结单）；评价窗口只在 COMPLETED 上有意义。
                        // 走 CommerceValues.instant()：与 JooqSecondhandOrderRepository 写这一列用的 utc() 是同一对换算，
                        // 不在本类里另造一套时区口径（写 UTC、读 UTC，差一小时都会让窗口整体错位）。
                        instant(row.get(ORDER_COMPLETED_AT))));
    }

    @Override
    public boolean insert(SecondhandTransactionRating rating) {
        Objects.requireNonNull(rating, "rating");
        // 正文只落密文（AAD 绑本行评价 ID）；comment_text 不再写入，只留给历史行回读
        byte[] commentCiphertext = rating.comment() == null ? null
                : cipher.encrypt(rating.comment(), aad(rating.ratingId()));
        try {
            dsl.insertInto(RATINGS)
                    .set(ID, UuidBytes.toBytes(rating.ratingId().uuid()))
                    .set(TENANT, rating.tenantId())
                    .set(ORDER, UuidBytes.toBytes(rating.orderId().uuid()))
                    .set(RATER, UuidBytes.toBytes(rating.raterId().uuid()))
                    .set(RATEE, UuidBytes.toBytes(rating.rateeId().uuid()))
                    .set(SIDE, rating.side().name())
                    .set(SCORE, rating.score())
                    .set(COMMUNICATION, rating.dimensions().communication())
                    .set(ITEM_ACCURACY, rating.dimensions().itemAccuracy())
                    .set(HANDOFF, rating.dimensions().handoff())
                    .set(IS_POSITIVE, (byte) (rating.isPositive() ? 1 : 0))
                    .set(COMMENT_CIPHERTEXT, commentCiphertext)
                    .set(CREATED_AT, utc(rating.createdAt()))
                    .execute();
            return true;
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            return false;
        }
    }

    @Override
    public List<SecondhandTransactionRating> findForUser(long tenantId, PublicId userId) {
        Objects.requireNonNull(userId, "userId");
        return dsl.select(RATING_COLUMNS)
                .from(RATINGS)
                .where(TENANT.eq(tenantId))
                .and(RATEE.eq(UuidBytes.toBytes(userId.uuid())))
                .orderBy(CREATED_AT.asc(), ID.asc())
                .fetch(this::map);
    }
    @Override
    public List<SecondhandTransactionRating> findRecentForUser(long tenantId, PublicId userId, int limit) {
        Objects.requireNonNull(userId, "userId");
        return dsl.select(RATING_COLUMNS)
                .from(RATINGS)
                .where(TENANT.eq(tenantId))
                .and(RATEE.eq(UuidBytes.toBytes(userId.uuid())))
                .orderBy(CREATED_AT.desc(), ID.desc())
                .limit(limit)
                .fetch(this::map);
    }

    @Override
    public List<PendingCommentEncryption> pendingCommentEncryption(int limit) {
        if (limit < 1) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("重加密扫描批次必须为正");
        }
        // NOT EXISTS 排除已记入跳过表的行：ORDER BY created_at, ID 的确定性队首若是永久失败行，
        // 没有这一步它会每轮被重新取回（台账 O-04 队头阻塞的另一半）。business_key 由
        // concat(前缀, hex(id)) 在 SQL 侧算出，与 markEncryptionFailed 写入的串逐字同源。
        return dsl.select(ID, COMMENT).from(RATINGS)
                .where(COMMENT_CIPHERTEXT.isNull()).and(COMMENT.isNotNull())
                .and(notMarkedSkipped())
                .orderBy(CREATED_AT, ID)
                .limit(limit)
                .fetch(row -> new PendingCommentEncryption(
                        requireColumn(id(row.get(ID)), "id", "评价", null),
                        requireColumn(row.get(COMMENT), "comment_text", "评价", id(row.get(ID)))));
    }

    @Override
    public long pendingCommentEncryptionCount() {
        // 跳过行**仍计数**：跳过不是清完，它们还是明文，「存量明文已清完」的合规声称在 N>0 时都不成立。
        Integer counted = dsl.selectCount().from(RATINGS)
                .where(COMMENT_CIPHERTEXT.isNull()).and(COMMENT.isNotNull())
                .fetchOne(0, int.class);
        return counted == null ? 0L : counted.longValue();
    }

    @Override
    public boolean markEncryptionFailed(PublicId ratingId, String reason, java.time.Instant observedAt) {
        Objects.requireNonNull(ratingId, "ratingId");
        Objects.requireNonNull(observedAt, "observedAt");
        LocalDateTime at = utc(observedAt);
        try {
            // BLOCKED 而不是 FAILED：该状态语义即"无法自动收敛、不得进入下一次重试、必须人工介入"，
            // 且会进 feige_v2_durable_job_state{state="BLOCKED"} 与 V2DurableJobFailedOrBlocked 的读数。
            dsl.insertInto(ENCRYPT_SKIP_JOBS)
                    .set(SKIP_JOB_ID, UuidBytes.toBytes(java.util.UUID.randomUUID()))
                    .set(SKIP_JOB_TYPE, ENCRYPT_SKIP_JOB_TYPE)
                    .set(SKIP_JOB_KEY, encryptSkipKey(ratingId))
                    .set(SKIP_JOB_STATE, "BLOCKED")
                    .set(SKIP_JOB_ERROR, truncateLastError(reason))
                    .set(SKIP_RUN_AFTER, at)
                    .set(SKIP_CREATED_AT, at)
                    .set(SKIP_UPDATED_AT, at)
                    .execute();
            return true;
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // uk_job_business_key 撞键 = 该行已在跳过表（并发副本或上一轮已登记），不算失败。
            return false;
        }
    }

    /** 排除已跳过行的相关子查询：business_key 与 markEncryptionFailed 写入的串逐字同源。 */
    private org.jooq.Condition notMarkedSkipped() {
        return org.jooq.impl.DSL.notExists(dsl.selectOne()
                .from(ENCRYPT_SKIP_JOBS)
                .where(SKIP_JOB_TYPE.eq(ENCRYPT_SKIP_JOB_TYPE))
                .and(SKIP_JOB_KEY.eq(org.jooq.impl.DSL.field(
                        "concat('" + ENCRYPT_SKIP_KEY_PREFIX + "', hex({0}))", String.class, ID))));
    }

    static String encryptSkipKey(PublicId ratingId) {
        return ENCRYPT_SKIP_KEY_PREFIX + java.util.HexFormat.of().withUpperCase()
                .formatHex(UuidBytes.toBytes(ratingId.uuid()));
    }

    private static String truncateLastError(String reason) {
        if (reason == null || reason.isBlank()) {
            return "unspecified";
        }
        return reason.length() <= LAST_ERROR_MAX ? reason : reason.substring(0, LAST_ERROR_MAX);
    }

    @Override
    public boolean encryptComment(PublicId ratingId, String plaintext) {
        Objects.requireNonNull(ratingId, "ratingId");
        Objects.requireNonNull(plaintext, "plaintext");
        // 条件更新 + 清空明文列：多副本并发只有一个能把这一行从"明文"推进到"密文"；
        // 0 行 = 已被处理，调用方继续扫下一行即可。AAD 必须与本行写入时同源（评价 ID）。
        return dsl.update(RATINGS)
                .set(COMMENT_CIPHERTEXT, cipher.encrypt(plaintext, aad(ratingId)))
                .set(COMMENT, (String) null)
                .where(ID.eq(UuidBytes.toBytes(ratingId.uuid())))
                .and(COMMENT_CIPHERTEXT.isNull())
                .and(COMMENT.isNotNull())
                .execute() == 1;
    }

    @Override
    public List<SecondhandTransactionRating> findForOrder(long tenantId, PublicId orderId) {
        Objects.requireNonNull(orderId, "orderId");
        return dsl.select(RATING_COLUMNS)
                .from(RATINGS)
                .where(TENANT.eq(tenantId))
                .and(ORDER.eq(UuidBytes.toBytes(orderId.uuid())))
                .orderBy(CREATED_AT.asc(), ID.asc())
                .fetch(this::map);
    }

    private SecondhandTransactionRating map(Record row) {
        PublicId ratingId = requireColumn(id(row.get(ID)), "id", "二手交易评价", null);
        return new SecondhandTransactionRating(ratingId,
                requireColumn(row.get(TENANT), "tenant_id", "二手交易评价", ratingId),
                requireColumn(id(row.get(ORDER)), "order_id", "二手交易评价", ratingId),
                requireColumn(id(row.get(RATER)), "rater_id", "二手交易评价", ratingId),
                requireColumn(id(row.get(RATEE)), "ratee_id", "二手交易评价", ratingId),
                RatedSide.valueOf(requireColumn(row.get(SIDE), "rated_side", "二手交易评价", ratingId)),
                requireColumn(row.get(SCORE), "score", "二手交易评价", ratingId),
                new Dimensions(requireColumn(row.get(COMMUNICATION), "communication", "二手交易评价", ratingId),
                        requireColumn(row.get(ITEM_ACCURACY), "item_accuracy", "二手交易评价", ratingId),
                        requireColumn(row.get(HANDOFF), "handoff", "二手交易评价", ratingId)),
                commentOf(row, ratingId),
                requireInstant(row.get(CREATED_AT), "created_at", "二手交易评价", ratingId));
    }

    /** 新行读密文；历史行（V110 之前）仍只有明文，回退读 comment_text。 */
    private String commentOf(Record row, PublicId ratingId) {
        byte[] ciphertext = row.get(COMMENT_CIPHERTEXT);
        return ciphertext == null ? row.get(COMMENT) : cipher.decryptToText(ciphertext, aad(ratingId));
    }

    static String aad(PublicId ratingId) {
        return "secondhand-transaction-rating:" + ratingId.value() + ":comment";
    }
}
