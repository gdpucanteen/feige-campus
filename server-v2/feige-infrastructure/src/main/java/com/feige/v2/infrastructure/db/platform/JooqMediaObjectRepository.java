package com.feige.v2.infrastructure.db.platform;

import static com.feige.v2.infrastructure.db.platform.PlatformValues.bytes;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.id;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.instant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.pageOf;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireColumn;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireInstant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireNextVersion;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.sum;
import static org.jooq.impl.DSL.table;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.media.MediaObject;
import com.feige.v2.platform.port.MediaObjectRepository;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;

/**
 * {@code media_object} 的 jOOQ 仓储（V1）+ {@code content_media} 反查。
 *
 * <p>回收语义的数据库侧落法：
 * <ul>
 *   <li><b>逻辑删除只是置 {@code deleted_at}</b>；物理删除（{@link #purge}）必须同时满足
 *       {@code deleted_at IS NOT NULL AND retention_until IS NOT NULL AND retention_until <= notBefore}，
 *       与应用层判定形成双保险——"回收期未过就物理删除"在 SQL 层就没有成立路径。</li>
 *   <li><b>配额只计未删除</b>：{@code usedBytes*} 一律带 {@code deleted_at IS NULL}，
 *       回收期内的对象不再挤占新上传的配额。</li>
 *   <li><b>登记走显式 1062</b>：{@code uk_media_object_key (object_key)} 冲突返回 {@code false}
 *       （内容寻址不允许覆盖，调用方复用既有对象）；其余错误照抛。</li>
 *   <li><b>CAS</b>：{@code WHERE id=? AND version=?}，0 行受影响即审核/隔离/删除状态被并发
 *       迁移，调用方必须重读，禁止读改写覆盖（V1 媒体状态被并发覆盖是既有的真实事故）。</li>
 * </ul>
 */
public final class JooqMediaObjectRepository implements MediaObjectRepository {

    private static final Table<?> MEDIA_OBJECT = table(name("media_object"));
    private static final Table<?> CONTENT_MEDIA = table(name("content_media"));

    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<byte[]> QUALIFIED_ID = field(name("media_object", "id"), byte[].class);
    private static final Table<?> AGREEMENT_REVISION_IMAGE = table(name("agreement_revision_image"));
    private static final Field<byte[]> AGREEMENT_IMAGE_MEDIA_ID =
            field(name("agreement_revision_image", "media_id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> OWNER_ID = field(name("owner_id"), byte[].class);
    private static final Field<String> OBJECT_KEY = field(name("object_key"), String.class);
    private static final Field<String> MIME_TYPE = field(name("mime_type"), String.class);
    private static final Field<Long> BYTE_SIZE = field(name("byte_size"), Long.class);
    private static final Field<String> SHA256 = field(name("sha256"), String.class);
    private static final Field<String> DEDUPE_KEY = field(name("dedupe_key"), String.class);
    private static final Field<String> MAGIC_SNIFFED = field(name("magic_sniffed"), String.class);
    private static final Field<String> MODERATION_STATE = field(name("moderation_state"), String.class);
    private static final Field<Boolean> QUARANTINE = field(name("quarantine"), Boolean.class);
    private static final Field<LocalDateTime> RETENTION_UNTIL = field(name("retention_until"),
            LocalDateTime.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> DELETED_AT = field(name("deleted_at"), LocalDateTime.class);
    private static final Field<Boolean> STRIP_EXIF = field(name("strip_exif"), Boolean.class);
    private static final Field<String> UPLOAD_PURPOSE = field(name("upload_purpose"), String.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);

    private static final Field<byte[]> CM_CONTENT_ID = field(name("content_media", "content_id"), byte[].class);
    private static final Field<byte[]> CM_MEDIA_ID = field(name("content_media", "media_id"), byte[].class);

    // -------------------------------------------------- 媒体引用面（退休判据的全部清点对象）
    // 每张持 media_object 引用的表都在这里有一份字段常量，且必须出现在 hasLiveReferences 的
    // OR 链里；新增引用面漏加即让删帖级联误杀仍在使用的图（JooqMediaObjectRepositoryTest
    // 的 surfaces 用例钉住面数）。
    private static final Table<?> COMMENT_MEDIA = table(name("comment_media"));
    private static final Table<?> DIRECT_MESSAGE = table(name("direct_message"));
    private static final Table<?> SECONDHAND_LISTING = table(name("secondhand_listing"));
    private static final Table<?> ERRAND_RIDER_DOCUMENT = table(name("errand_rider_document"));
    private static final Table<?> ERRAND_EVIDENCE = table(name("errand_evidence"));
    private static final Table<?> ERRAND_HANDOFF = table(name("errand_handoff"));
    private static final Table<?> COURSE_MATERIAL = table(name("course_material"));
    private static final Table<?> CONTACT_CONFIG = table(name("platform_contact_config"));
    private static final Table<?> ACTIVITY = table(name("activity"));
    private static final Table<?> ARBITRATION_EVIDENCE_MEDIA =
            table(name("secondhand_arbitration_evidence_media"));
    private static final Table<?> SECONDHAND_LISTING_APPEAL_MEDIA =
            table(name("secondhand_listing_appeal_media"));
    private static final Table<?> ARBITRATIONS = table(name("secondhand_order_arbitration"));

    private static final Field<byte[]> CMD_MEDIA_ID = field(name("comment_media", "media_id"), byte[].class);
    private static final Field<byte[]> COMMENT_ID = field(name("comment_media", "comment_id"), byte[].class);
    private static final Field<byte[]> DM_MEDIA_ID = field(name("direct_message", "media_id"), byte[].class);
    private static final Field<String> LISTING_MEDIA_IDS =
            field(name("secondhand_listing", "media_ids"), String.class);
    private static final Field<byte[]> LISTING_ID = field(name("secondhand_listing", "id"), byte[].class);
    private static final Field<byte[]> DOC_MEDIA_ID =
            field(name("errand_rider_document", "media_id"), byte[].class);
    private static final Field<byte[]> EV_MEDIA_ID = field(name("errand_evidence", "media_id"), byte[].class);
    private static final Field<byte[]> HANDOFF_EVIDENCE_MEDIA_ID =
            field(name("errand_handoff", "evidence_media_id"), byte[].class);
    private static final Field<byte[]> MATERIAL_MEDIA_ID =
            field(name("course_material", "media_id"), byte[].class);
    private static final Field<byte[]> SERVICE_QR_MEDIA_ID =
            field(name("platform_contact_config", "service_qr_media_id"), byte[].class);
    private static final Field<byte[]> ACTIVITY_COVER_MEDIA_ID =
            field(name("activity", "cover_media_id"), byte[].class);
    private static final Field<byte[]> ARBITRATION_EVIDENCE_MEDIA_ID =
            field(name("secondhand_arbitration_evidence_media", "media_id"), byte[].class);
    private static final Field<byte[]> LISTING_APPEAL_MEDIA_ID =
            field(name("secondhand_listing_appeal_media", "media_id"), byte[].class);
    private static final Table<?> LISTING_SNAPSHOT_IMAGE = table(name("secondhand_order_listing_snapshot_image"));
    private static final Field<byte[]> LISTING_SNAPSHOT_MEDIA_ID =
            field(name("secondhand_order_listing_snapshot_image", "media_id"), byte[].class);
    private static final Field<Boolean> ARBITRATION_EVIDENCE_INDEX_COMPLETE =
            field(name("secondhand_order_arbitration", "evidence_media_index_complete"), Boolean.class);
    private static final Field<Long> ARBITRATION_TENANT_ID =
            field(name("secondhand_order_arbitration", "tenant_id"), Long.class);
    private static final Field<Long> MEDIA_TENANT_ID =
            field(name("media_object", "tenant_id"), Long.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, OWNER_ID, OBJECT_KEY, MIME_TYPE, BYTE_SIZE,
            SHA256, MAGIC_SNIFFED, MODERATION_STATE, QUARANTINE, RETENTION_UNTIL, CREATED_AT, DELETED_AT,
            STRIP_EXIF, UPLOAD_PURPOSE, VERSION};

    private final DSLContext dsl;

    public JooqMediaObjectRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean insert(MediaObject object) {
        Objects.requireNonNull(object, "object");
        try {
            dsl.insertInto(MEDIA_OBJECT)
                    .set(ID, bytes(object.id()))
                    .set(TENANT_ID, object.tenantId())
                    .set(OWNER_ID, bytes(object.ownerId()))
                    .set(OBJECT_KEY, object.objectKey())
                    .set(DEDUPE_KEY, MediaObject.logicalKeyOf(object.objectKey()))
                    .set(MIME_TYPE, object.mimeType())
                    .set(BYTE_SIZE, object.byteSize())
                    .set(SHA256, object.sha256())
                    .set(MAGIC_SNIFFED, object.magicSniffed())
                    .set(MODERATION_STATE, object.moderationState())
                    .set(QUARANTINE, object.quarantine())
                    .set(RETENTION_UNTIL, utc(object.retentionUntil()))
                    .set(CREATED_AT, utc(object.createdAt()))
                    .set(DELETED_AT, utc(object.deletedAt()))
                    .set(STRIP_EXIF, object.stripExif())
                    .set(UPLOAD_PURPOSE, object.uploadPurpose())
                    .set(VERSION, object.version())
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            return false;
        }
        return true;
    }

    @Override
    public Optional<MediaObject> findById(PublicId id) {
        Objects.requireNonNull(id, "id");
        return fetchOne(ID.eq(bytes(id)));
    }

    @Override
    public Optional<MediaObject> findByIdForUpdate(PublicId id) {
        Objects.requireNonNull(id, "id");
        return dsl.select(COLUMNS).from(MEDIA_OBJECT)
                .where(ID.eq(bytes(id)))
                .forUpdate()
                .fetchOptional(this::map);
    }

    @Override
    public Optional<MediaObject> findByObjectKey(String objectKey) {
        Objects.requireNonNull(objectKey, "objectKey");
        return fetchOne(OBJECT_KEY.eq(objectKey));
    }

    @Override
    public Optional<MediaObject> findByLogicalKey(String logicalKey) {
        Objects.requireNonNull(logicalKey, "logicalKey");
        return fetchOne(DEDUPE_KEY.eq(logicalKey));
    }

    @Override
    public boolean update(MediaObject object, long expectedVersion) {
        Objects.requireNonNull(object, "object");
        requireNextVersion(object.version(), expectedVersion + 1, "MediaObject", object.id().value());
        return dsl.update(MEDIA_OBJECT)
                .set(MODERATION_STATE, object.moderationState())
                .set(QUARANTINE, object.quarantine())
                .set(RETENTION_UNTIL, utc(object.retentionUntil()))
                .set(DELETED_AT, utc(object.deletedAt()))
                .set(VERSION, expectedVersion + 1)
                .where(ID.eq(bytes(object.id())))
                .and(VERSION.eq(expectedVersion))
                .execute() == 1;
    }

    @Override
    public boolean rekeyAfterCleanup(MediaObject object, String newObjectKey, long newByteSize, String newSha256) {
        Objects.requireNonNull(object, "object");
        // CAS 与逻辑去重键的唯一约束同时保护清洗后字节身份。
        try {
            return dsl.update(MEDIA_OBJECT)
                    .set(OBJECT_KEY, newObjectKey)
                    .set(DEDUPE_KEY, MediaObject.logicalKeyOf(newObjectKey))
                    .set(BYTE_SIZE, newByteSize)
                    .set(SHA256, newSha256)
                    .set(VERSION, object.version() + 1)
                    .where(ID.eq(bytes(object.id())))
                    .and(VERSION.eq(object.version()))
                    .execute() == 1;
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) throw ex;
            return false;
        }
    }

    @Override
    public long usedBytesByOwner(long tenantId, PublicId ownerId) {
        return sumBytes(TENANT_ID.eq(tenantId).and(OWNER_ID.eq(bytes(ownerId))).and(DELETED_AT.isNull())
                // 只登记未上传的行不占配额：它们没有真实字节，按声明值计费会让空登记
                // 无限期占住用户/学校额度；完成上传时再按真实字节复核（MediaApplicationService#completeUpload）。
                .and(MODERATION_STATE.ne(MediaObject.PENDING_UPLOAD)));
    }

    @Override
    public long usedBytesByTenant(long tenantId) {
        return sumBytes(TENANT_ID.eq(tenantId).and(DELETED_AT.isNull())
                .and(MODERATION_STATE.ne(MediaObject.PENDING_UPLOAD)));
    }

    @Override
    public CursorPage<MediaObject> listByOwner(long tenantId, PublicId ownerId, PublicId cursor, int limit) {
        Objects.requireNonNull(ownerId, "ownerId");
        Condition condition = TENANT_ID.eq(tenantId).and(OWNER_ID.eq(bytes(ownerId)));
        if (cursor != null) {
            condition = condition.and(ID.gt(bytes(cursor)));
        }
        List<MediaObject> fetched = dsl.select(COLUMNS)
                .from(MEDIA_OBJECT)
                .where(condition)
                .orderBy(ID.asc())
                .limit(limit + 1)
                .fetch(this::map);
        return pageOf(fetched, limit, object -> object.id().value());
    }

    @Override
    public CursorPage<MediaObject> pageApprovedWithinTenant(long tenantId, PublicId cursor, int limit) {
        Condition condition = TENANT_ID.eq(tenantId)
                .and(MODERATION_STATE.eq(MediaObject.APPROVED))
                .and(QUARANTINE.isFalse())
                .and(DELETED_AT.isNull());
        if (cursor != null) {
            condition = condition.and(ID.gt(bytes(cursor)));
        }
        List<MediaObject> fetched = dsl.select(COLUMNS)
                .from(MEDIA_OBJECT)
                .where(condition)
                .orderBy(ID.asc())
                .limit(limit + 1)
                .fetch(this::map);
        return pageOf(fetched, limit, object -> object.id().value());
    }

    @Override
    public List<PublicId> linkedContentIds(PublicId mediaId) {
        Objects.requireNonNull(mediaId, "mediaId");
        return dsl.select(CM_CONTENT_ID)
                .from(CONTENT_MEDIA)
                .where(CM_MEDIA_ID.eq(bytes(mediaId)))
                .fetch(row -> id(row.get(CM_CONTENT_ID)));
    }

    @Override
    public List<PublicId> linkedCommentIds(PublicId mediaId) {
        var commentId = field(name("comment_media", "comment_id"), byte[].class);
        return dsl.select(commentId).from(COMMENT_MEDIA).where(CMD_MEDIA_ID.eq(bytes(mediaId)))
                .fetch(row -> id(row.get(commentId)));
    }

    @Override
    public boolean hasLiveReferences(PublicId mediaId, PublicId excludedContentId) {
        Objects.requireNonNull(mediaId, "mediaId");
        byte[] key = bytes(mediaId);
        Condition contentRefs = CM_MEDIA_ID.eq(key);
        if (excludedContentId != null) {
            // 触发本次退休的那条内容自己的引用行必须让路，否则"最后一张图"永远退不掉。
            contentRefs = contentRefs.and(CM_CONTENT_ID.ne(bytes(excludedContentId)));
        }
        Condition commentRefs = CMD_MEDIA_ID.eq(key);
        if (excludedContentId != null) {
            commentRefs = commentRefs.and(COMMENT_ID.ne(bytes(excludedContentId)));
        }
        Condition referenced = DSL.exists(dsl.selectOne().from(CONTENT_MEDIA).where(contentRefs))
                .or(DSL.exists(dsl.selectOne().from(COMMENT_MEDIA).where(commentRefs)))
                .or(existsByMediaId(DIRECT_MESSAGE, DM_MEDIA_ID, key))
                .or(existsByMediaId(ERRAND_RIDER_DOCUMENT, DOC_MEDIA_ID, key))
                .or(existsByMediaId(ERRAND_EVIDENCE, EV_MEDIA_ID, key))
                .or(existsByMediaId(ERRAND_HANDOFF, HANDOFF_EVIDENCE_MEDIA_ID, key))
                .or(existsByMediaId(COURSE_MATERIAL, MATERIAL_MEDIA_ID, key))
                .or(existsByMediaId(CONTACT_CONFIG, SERVICE_QR_MEDIA_ID, key))
                .or(existsByMediaId(ACTIVITY, ACTIVITY_COVER_MEDIA_ID, key))
                .or(existsByMediaId(ARBITRATION_EVIDENCE_MEDIA, ARBITRATION_EVIDENCE_MEDIA_ID, key))
                .or(existsByMediaId(SECONDHAND_LISTING_APPEAL_MEDIA, LISTING_APPEAL_MEDIA_ID, key))
                .or(existsByMediaId(LISTING_SNAPSHOT_IMAGE, LISTING_SNAPSHOT_MEDIA_ID, key))
                .or(existsByMediaId(AGREEMENT_REVISION_IMAGE, AGREEMENT_IMAGE_MEDIA_ID, key))
                .or(unindexedArbitrationExists())
                // 二手图把媒体 ID 存成 CSV（V18:41 明确不为此建关联表），因此按元素匹配而不是 LIKE。
                // 必须套 EXISTS：裸写 find_in_set(?, secondhand_listing.media_ids) 的列不在外层查询的
                // FROM 里，MySQL 在 prepare 期就报 Unknown column —— 真库 IT 实测该 SQL 一发必炸。
                .or(DSL.exists(dsl.selectOne().from(SECONDHAND_LISTING)
                        .where(DSL.function("find_in_set", Integer.class,
                                DSL.val(mediaId.value()), LISTING_MEDIA_IDS).gt(0))
                        .and(excludedContentId == null
                                ? DSL.noCondition()
                                : LISTING_ID.ne(bytes(excludedContentId)))));
        return !dsl.selectOne().from(MEDIA_OBJECT)
                .where(ID.eq(key).and(referenced))
                .limit(1)
                .fetch()
                .isEmpty();
    }

    private <T> Condition existsByMediaId(Table<?> refTable, Field<T> mediaColumn, T key) {
        return DSL.exists(dsl.selectOne().from(refTable).where(mediaColumn.eq(key)));
    }

    @Override
    public List<MediaObject> findReclaimable(Instant now, int limit) {
        Objects.requireNonNull(now, "now");
        return dsl.select(COLUMNS)
                .from(MEDIA_OBJECT)
                .where(DELETED_AT.isNotNull().and(RETENTION_UNTIL.isNotNull()).and(RETENTION_UNTIL.le(utc(now))))
                .and(DSL.notExists(dsl.selectOne().from(COMMENT_MEDIA)
                        .where(CMD_MEDIA_ID.eq(field(name("media_object", "id"), byte[].class)))))
                .and(noArchivedMediaReference())
                .orderBy(RETENTION_UNTIL.asc())
                .limit(limit)
                .fetch(this::map);
    }

    @Override
    public int purge(PublicId id, Instant notBefore) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(notBefore, "notBefore");
        // 双保险：即使应用层判定被绕过，回收期未过的行在 SQL 层也删不掉。
        return dsl.deleteFrom(MEDIA_OBJECT)
                .where(ID.eq(bytes(id)))
                .and(DELETED_AT.isNotNull())
                .and(RETENTION_UNTIL.isNotNull())
                .and(RETENTION_UNTIL.le(utc(notBefore)))
                .and(noArchivedMediaReference())
                .execute();
    }

    @Override
    public boolean claimDeletion(PublicId id, Instant now, Instant leaseUntil,
                                 Instant orphanBefore, PublicId token) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(leaseUntil, "leaseUntil");
        Objects.requireNonNull(token, "token");
        Field<LocalDateTime> lease = field(name("delete_lease_until"), LocalDateTime.class);
        Field<byte[]> owner = field(name("delete_lease_token"), byte[].class);
        var claim = dsl.update(MEDIA_OBJECT)
                .set(lease, utc(leaseUntil))
                .set(owner, bytes(token));
        if (orphanBefore != null) {
            claim = claim.set(DELETED_AT, utc(now))
                    .set(RETENTION_UNTIL, utc(now))
                    .set(VERSION, VERSION.add(1L));
        }
        return claim
                .where(ID.eq(bytes(id)))
                .and(deletionClaimCandidate(now, orphanBefore))
                .and(lease.isNull().or(lease.le(utc(now))))
                .and(noArchivedMediaReference())
                .execute() == 1;
    }

    @Override
    public boolean completeDeletion(PublicId id, PublicId token, Instant now, Instant orphanBefore) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(token, "token");
        Objects.requireNonNull(now, "now");
        Field<byte[]> owner = field(name("delete_lease_token"), byte[].class);
        return dsl.deleteFrom(MEDIA_OBJECT)
                .where(ID.eq(bytes(id)))
                .and(owner.eq(bytes(token)))
                .and(deletionCompletionCandidate(now, orphanBefore))
                .and(noArchivedMediaReference())
                .execute() == 1;
    }

    private static Condition noArchivedMediaReference() {
        return DSL.notExists(DSL.selectOne().from(ARBITRATION_EVIDENCE_MEDIA)
                .where(ARBITRATION_EVIDENCE_MEDIA_ID.eq(QUALIFIED_ID)))
                .and(DSL.notExists(DSL.selectOne().from(SECONDHAND_LISTING_APPEAL_MEDIA)
                        .where(LISTING_APPEAL_MEDIA_ID.eq(QUALIFIED_ID))))
                .and(unindexedArbitrationExists().not())
                .and(DSL.notExists(DSL.selectOne().from(LISTING_SNAPSHOT_IMAGE)
                        .where(LISTING_SNAPSHOT_MEDIA_ID.eq(QUALIFIED_ID))))
                .and(DSL.notExists(DSL.selectOne().from(AGREEMENT_REVISION_IMAGE)
                        .where(AGREEMENT_IMAGE_MEDIA_ID.eq(QUALIFIED_ID))));
    }

    private static Condition unindexedArbitrationExists() {
        return DSL.exists(DSL.selectOne().from(ARBITRATIONS)
                .where(ARBITRATION_TENANT_ID.eq(MEDIA_TENANT_ID))
                .and(ARBITRATION_EVIDENCE_INDEX_COMPLETE.isFalse()));
    }

    private static Condition deletionClaimCandidate(Instant now, Instant orphanBefore) {
        return orphanBefore == null
                ? DELETED_AT.isNotNull().and(RETENTION_UNTIL.le(utc(now)))
                : DELETED_AT.isNull().and(RETENTION_UNTIL.isNull())
                        .and(MODERATION_STATE.eq(MediaObject.PENDING_UPLOAD))
                        .and(CREATED_AT.lt(utc(orphanBefore)));
    }

    private static Condition deletionCompletionCandidate(Instant now, Instant orphanBefore) {
        Condition retired = DELETED_AT.isNotNull().and(RETENTION_UNTIL.le(utc(now)));
        return orphanBefore == null ? retired : retired
                .and(MODERATION_STATE.eq(MediaObject.PENDING_UPLOAD))
                .and(CREATED_AT.lt(utc(orphanBefore)));
    }

    @Override
    public List<MediaObject> findOrphaned(Instant olderThan, int limit) {
        Objects.requireNonNull(olderThan, "olderThan");
        return dsl.select(COLUMNS)
                .from(MEDIA_OBJECT)
                .where(RETENTION_UNTIL.isNull().and(DELETED_AT.isNull())
                        .and(MODERATION_STATE.eq(MediaObject.PENDING_UPLOAD))
                        .and(CREATED_AT.lt(utc(olderThan))))
                .orderBy(CREATED_AT.asc())
                .limit(limit)
                .fetch(this::map);
    }

    private long sumBytes(Condition condition) {
        // SQL SUM 对整数列返回 DECIMAL：按 BigDecimal 声明后显式收敛，避免隐式窄化
        BigDecimal sum = dsl.select(sum(field(name("byte_size"), Long.class)))
                .from(MEDIA_OBJECT)
                .where(condition)
                .fetchOne(0, BigDecimal.class);
        return sum == null ? 0L : sum.longValue();
    }

    private Optional<MediaObject> fetchOne(Condition condition) {
        return dsl.select(COLUMNS)
                .from(MEDIA_OBJECT)
                .where(condition)
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    private MediaObject map(Record row) {
        PublicId mediaId = requireColumn(id(row.get(ID)), "id", "MediaObject", null);
        return new MediaObject(mediaId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "MediaObject", mediaId),
                requireColumn(id(row.get(OWNER_ID)), "owner_id", "MediaObject", mediaId),
                requireColumn(row.get(OBJECT_KEY), "object_key", "MediaObject", mediaId),
                requireColumn(row.get(MIME_TYPE), "mime_type", "MediaObject", mediaId),
                requireColumn(row.get(BYTE_SIZE), "byte_size", "MediaObject", mediaId),
                requireColumn(row.get(SHA256), "sha256", "MediaObject", mediaId),
                requireColumn(row.get(MAGIC_SNIFFED), "magic_sniffed", "MediaObject", mediaId),
                requireColumn(row.get(MODERATION_STATE), "moderation_state", "MediaObject", mediaId),
                Boolean.TRUE.equals(row.get(QUARANTINE)),
                instant(row.get(RETENTION_UNTIL)),
                requireInstant(row.get(CREATED_AT), "created_at", "MediaObject", mediaId),
                instant(row.get(DELETED_AT)),
                Boolean.TRUE.equals(row.get(STRIP_EXIF)),
                row.get(UPLOAD_PURPOSE),
                requireColumn(row.get(VERSION), "version", "MediaObject", mediaId));
    }
}
