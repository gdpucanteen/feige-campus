package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.instant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.pageOf;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireColumn;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireInstant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.truncate;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.ErrandEvidence;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceStage;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceStatus;
import com.feige.v2.commerce.port.ErrandEvidenceRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code errand_evidence} 的 jOOQ 仓储：跑腿阶段证据（一行一媒体）唯一的落库通道。
 *
 * <p>所有读谓词都带 {@code tenant_id}（媒体归属复核是应用服务的事，本层只保证隔离不漏）；
 * 唯一键 {@code uk_errand_evidence_media (order_id, media_id)} 冲突按 1062 判定返回 false，
 * 其余错误原样上抛——禁止 INSERT IGNORE 吞掉真实故障。
 */
public final class JooqErrandEvidenceRepository implements ErrandEvidenceRepository {

    private static final Table<?> EVIDENCE = table(name("errand_evidence"));

    private static final Field<byte[]> ID = field(name("errand_evidence", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("errand_evidence", "tenant_id"), Long.class);
    private static final Field<byte[]> ORDER_ID = field(name("errand_evidence", "order_id"), byte[].class);
    private static final Field<String> STAGE = field(name("errand_evidence", "stage"), String.class);
    private static final Field<byte[]> MEDIA_ID = field(name("errand_evidence", "media_id"), byte[].class);
    private static final Field<byte[]> UPLOADED_BY = field(name("errand_evidence", "uploaded_by"), byte[].class);
    private static final Field<LocalDateTime> CAPTURED_AT =
            field(name("errand_evidence", "captured_at"), LocalDateTime.class);
    private static final Field<String> MEDIA_SHA256 = field(name("errand_evidence", "media_sha256"), String.class);
    private static final Field<String> REVIEW_STATUS =
            field(name("errand_evidence", "review_status"), String.class);
    private static final Field<String> REJECT_REASON =
            field(name("errand_evidence", "reject_reason"), String.class);
    private static final Field<String> VISIBILITY = field(name("errand_evidence", "visibility"), String.class);
    private static final Field<LocalDateTime> EXPIRES_AT =
            field(name("errand_evidence", "expires_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("errand_evidence", "version"), Long.class);
    private static final Field<LocalDateTime> CREATED_AT =
            field(name("errand_evidence", "created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> UPDATED_AT =
            field(name("errand_evidence", "updated_at"), LocalDateTime.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, ORDER_ID, STAGE, MEDIA_ID, UPLOADED_BY,
            CAPTURED_AT, MEDIA_SHA256, REVIEW_STATUS, REJECT_REASON, VISIBILITY, EXPIRES_AT, VERSION,
            CREATED_AT, UPDATED_AT};

    private final DSLContext dsl;

    public JooqErrandEvidenceRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean insert(ErrandEvidence evidence) {
        Objects.requireNonNull(evidence, "evidence");
        try {
            dsl.insertInto(EVIDENCE)
                    .set(ID, UuidBytes.toBytes(evidence.id().uuid()))
                    .set(TENANT_ID, evidence.tenantId())
                    .set(ORDER_ID, UuidBytes.toBytes(evidence.orderId().uuid()))
                    .set(STAGE, evidence.stage().name())
                    .set(MEDIA_ID, UuidBytes.toBytes(evidence.mediaId().uuid()))
                    .set(UPLOADED_BY, UuidBytes.toBytes(evidence.uploadedBy().uuid()))
                    .set(CAPTURED_AT, utc(evidence.capturedAt()))
                    .set(MEDIA_SHA256, truncate(evidence.mediaSha256(), 64))
                    .set(REVIEW_STATUS, evidence.status().name())
                    .set(REJECT_REASON, truncate(evidence.rejectReason(), 255))
                    .set(VISIBILITY, evidence.visibility())
                    .set(EXPIRES_AT, utc(evidence.expiresAt()))
                    .set(VERSION, evidence.version())
                    .set(CREATED_AT, utc(evidence.createdAt()))
                    .set(UPDATED_AT, utc(evidence.updatedAt()))
                    .execute();
        } catch (RuntimeException ex) {
            // 正常 INSERT + 只按数据库判定的唯一键冲突分类（重复提交同一媒体 → false）；其余错误原样上抛。
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            return false;
        }
        return true;
    }

    @Override
    public ErrandEvidence update(ErrandEvidence evidence) {
        Objects.requireNonNull(evidence, "evidence");
        int affected = dsl.update(EVIDENCE)
                .set(REVIEW_STATUS, evidence.status().name())
                .set(REJECT_REASON, truncate(evidence.rejectReason(), 255))
                // 可见范围必须一起写：保留期到达后扫描会把 PARTICIPANTS 收窄成 ADMIN（P2-34），
                // 而那条收窄除 visibility 外没有别的列会变。此前 update 只写审核三列 + 版本，
                // 收窄会变成"版本号涨了但可见范围没动"的静默空操作。
                .set(VISIBILITY, evidence.visibility())
                .set(VERSION, evidence.version())
                .set(UPDATED_AT, utc(evidence.updatedAt()))
                .where(ID.eq(UuidBytes.toBytes(evidence.id().uuid())))
                .and(TENANT_ID.eq(evidence.tenantId()))
                .and(VERSION.eq(evidence.version() - 1))
                .execute();
        if (affected == 0) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("证据 " + evidence.id() + " 已被并发修改，请重读后重试");
        }
        return evidence;
    }

    @Override
    public Optional<ErrandEvidence> findById(long tenantId, PublicId evidenceId) {
        Objects.requireNonNull(evidenceId, "evidenceId");
        return fetch(TENANT_ID.eq(tenantId).and(ID.eq(UuidBytes.toBytes(evidenceId.uuid()))));
    }

    @Override
    public Optional<ErrandEvidence> findByMedia(long tenantId, PublicId orderId, PublicId mediaId) {
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(mediaId, "mediaId");
        return fetch(TENANT_ID.eq(tenantId)
                .and(ORDER_ID.eq(UuidBytes.toBytes(orderId.uuid())))
                .and(MEDIA_ID.eq(UuidBytes.toBytes(mediaId.uuid()))));
    }

    /** 同一媒体被任何订单引用过都算已复用：跨租户/跨订单的照片复用是证据造假信号，全表判。 */
    @Override
    public boolean existsForMedia(PublicId mediaId) {
        Objects.requireNonNull(mediaId, "mediaId");
        Integer counted = dsl.selectCount()
                .from(EVIDENCE)
                .where(MEDIA_ID.eq(UuidBytes.toBytes(mediaId.uuid())))
                .fetchOne(0, Integer.class);
        return counted != null && counted > 0;
    }

    @Override
    public List<ErrandEvidence> findByOrder(long tenantId, PublicId orderId, ErrandEvidenceStage stage) {
        Objects.requireNonNull(orderId, "orderId");
        Condition predicate = TENANT_ID.eq(tenantId)
                .and(ORDER_ID.eq(UuidBytes.toBytes(orderId.uuid())));
        if (stage != null) {
            predicate = predicate.and(STAGE.eq(stage.name()));
        }
        return dsl.select(COLUMNS)
                .from(EVIDENCE)
                .where(predicate)
                .orderBy(ID)
                .fetch(this::map);
    }

    @Override
    public int countAccepted(long tenantId, PublicId orderId, ErrandEvidenceStage stage, PublicId riderId) {
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(riderId, "riderId");
        Integer counted = dsl.selectCount()
                .from(EVIDENCE)
                .where(TENANT_ID.eq(tenantId)
                        .and(ORDER_ID.eq(UuidBytes.toBytes(orderId.uuid())))
                        .and(STAGE.eq(stage.name()))
                        .and(UPLOADED_BY.eq(UuidBytes.toBytes(riderId.uuid())))
                        .and(REVIEW_STATUS.eq(ErrandEvidenceStatus.ACCEPTED.name())))
                .fetchOne(0, Integer.class);
        if (counted == null) {
            throw ErrorCode.INTERNAL_ERROR.of("阶段证据合格计数未返回结果");
        }
        return counted;
    }

    @Override
    public int countPendingOrAccepted(long tenantId, PublicId orderId, ErrandEvidenceStage stage, PublicId riderId) {
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(riderId, "riderId");
        Integer counted = dsl.selectCount()
                .from(EVIDENCE)
                .where(TENANT_ID.eq(tenantId)
                        .and(ORDER_ID.eq(UuidBytes.toBytes(orderId.uuid())))
                        .and(STAGE.eq(stage.name()))
                        .and(UPLOADED_BY.eq(UuidBytes.toBytes(riderId.uuid())))
                        .and(REVIEW_STATUS.in(ErrandEvidenceStatus.PENDING.name(),
                                ErrandEvidenceStatus.ACCEPTED.name())))
                .fetchOne(0, Integer.class);
        if (counted == null) {
            throw ErrorCode.INTERNAL_ERROR.of("阶段证据占额计数未返回结果");
        }
        return counted;
    }

    /** 审核台扫描：租户 + 阶段 + 审核状态三条件，游标按 ID 升序（UUIDv7 即登记序）。 */
    @Override
    public CursorPage<ErrandEvidence> scanByReviewStatus(long tenantId, ErrandEvidenceStage stage,
                                                         String reviewStatus, String cursor, int limit) {
        Condition predicate = TENANT_ID.eq(tenantId)
                .and(STAGE.eq(stage.name()))
                .and(REVIEW_STATUS.eq(reviewStatus));
        return scan(predicate, cursor, limit);
    }

    /**
     * 过保留期但仍对参与方可见的证据（P2-34 输入侧）。
     *
     * <p><b>刻意不带 tenant_id 谓词</b>：这是系统级扫描，没有租户上下文（与媒体的
     * {@code findReclaimable} 同类）。租户归属由返回行自身的 {@code tenantId} 携带，
     * 后续 update 的 CAS 里仍然带 {@code tenant_id}，所以不会跨租户写错行。
     * 写在这里是为了让"为什么少了一个隔离条件"有一个就地答案。
     */
    @Override
    public List<ErrandEvidence> scanExpiredParticipants(Instant now, int limit) {
        Objects.requireNonNull(now, "now");
        return dsl.select(COLUMNS)
                .from(EVIDENCE)
                .where(VISIBILITY.eq(ErrandEvidence.VISIBILITY_PARTICIPANTS)
                        .and(EXPIRES_AT.isNotNull())
                        .and(EXPIRES_AT.le(utc(now))))
                .orderBy(EXPIRES_AT.asc())
                .limit(limit)
                .fetch(this::map);
    }

    /**
     * 仍停留 PENDING 的证据（ER-4 审核回写输入侧）。
     *
     * <p>与 {@link #scanExpiredParticipants(Instant, int)} 同一条"系统级扫描刻意不带 tenant_id"
     * 的理由（见该方法的注释）：租户归属由行携带，回写 CAS 仍带 {@code tenant_id}。
     */
    @Override
    public List<ErrandEvidence> scanPending(int limit) {
        return dsl.select(COLUMNS)
                .from(EVIDENCE)
                .where(REVIEW_STATUS.eq(ErrandEvidenceStatus.PENDING.name()))
                .orderBy(CREATED_AT.asc(), ID.asc())
                .limit(limit)
                .fetch(this::map);
    }

    // ---------------------------------------------------------------- 内部

    private Optional<ErrandEvidence> fetch(Condition condition) {
        return dsl.select(COLUMNS)
                .from(EVIDENCE)
                .where(condition)
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    private CursorPage<ErrandEvidence> scan(Condition predicate, String cursor, int limit) {
        Condition condition = cursor == null || cursor.isBlank()
                ? predicate
                : predicate.and(ID.gt(UuidBytes.toBytes(PublicId.parse(cursor).uuid())));
        List<ErrandEvidence> fetched = dsl.select(COLUMNS)
                .from(EVIDENCE)
                .where(condition)
                .orderBy(ID)
                .limit(limit + 1)
                .fetch(this::map);
        return pageOf(fetched, limit, evidence -> evidence.id().value());
    }

    private ErrandEvidence map(Record row) {
        PublicId evidenceId = requireColumn(id(row.get(ID)), "id", "跑腿证据", null);
        return new ErrandEvidence(
                evidenceId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "跑腿证据", evidenceId),
                requireColumn(id(row.get(ORDER_ID)), "order_id", "跑腿证据", evidenceId),
                ErrandEvidenceStage.valueOf(requireColumn(row.get(STAGE), "stage", "跑腿证据", evidenceId)),
                requireColumn(id(row.get(MEDIA_ID)), "media_id", "跑腿证据", evidenceId),
                requireColumn(id(row.get(UPLOADED_BY)), "uploaded_by", "跑腿证据", evidenceId),
                instant(row.get(CAPTURED_AT)),
                row.get(MEDIA_SHA256),
                ErrandEvidenceStatus.valueOf(requireColumn(row.get(REVIEW_STATUS), "review_status",
                        "跑腿证据", evidenceId)),
                row.get(REJECT_REASON),
                requireColumn(row.get(VISIBILITY), "visibility", "跑腿证据", evidenceId),
                instant(row.get(EXPIRES_AT)),
                requireColumn(row.get(VERSION), "version", "跑腿证据", evidenceId),
                requireInstant(row.get(CREATED_AT), "created_at", "跑腿证据", evidenceId),
                requireInstant(row.get(UPDATED_AT), "updated_at", "跑腿证据", evidenceId));
    }
}
