package com.feige.v2.platform.media;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * {@code media_object} 行的领域表示（V1__v2_baseline.sql）。
 *
 * <p>刻意不可变：任何状态变化都产生新行对象并携带 {@code version} 交给仓储做 CAS，
 * 避免"读出来改一改再写回"的读改写窗口 —— V1 的媒体状态被并发覆盖就是这个问题。
 *
 * @param magicSniffed    服务端魔数结果（如 {@code image/jpeg}）；与客户端声明不一致时以本字段为准
 * @param moderationState {@code PENDING / APPROVED / REJECTED}
 * @param quarantine      隔离位：置位后任何签名 URL 都不得签发
 * @param retentionUntil  回收期截止；未到期禁止物理删除，到期后才是真删候选
 * @param deletedAt       逻辑删除时刻；非空即不可读
 * @param stripExif       受理用途决定的隐私位：true 表示入库前须剥离 JPEG EXIF 等元数据
 *                        （发帖图/头像等公开可见图）；证件类用途（VERIFICATION_PROOF）为 false 保留原件
 */
public record MediaObject(
        PublicId id,
        long tenantId,
        PublicId ownerId,
        String objectKey,
        String mimeType,
        long byteSize,
        String sha256,
        String magicSniffed,
        String moderationState,
        boolean quarantine,
        Instant retentionUntil,
        Instant createdAt,
        Instant deletedAt,
        boolean stripExif,
        String uploadPurpose,
        long version) {

    private static final String GENERATION_SEGMENT = "/generation/";

    public static String generationKey(String logicalKey, PublicId id) {
        return logicalKey + GENERATION_SEGMENT + id.value();
    }

    public static String logicalKeyOf(String objectKey) {
        int generation = objectKey.lastIndexOf(GENERATION_SEGMENT);
        return generation < 0 ? objectKey : objectKey.substring(0, generation);
    }

    public MediaObject(PublicId id, long tenantId, PublicId ownerId, String objectKey, String mimeType,
                       long byteSize, String sha256, String magicSniffed, String moderationState, boolean quarantine,
                       Instant retentionUntil, Instant createdAt, Instant deletedAt, boolean stripExif, long version) {
        this(id, tenantId, ownerId, objectKey, mimeType, byteSize, sha256, magicSniffed, moderationState, quarantine,
                retentionUntil, createdAt, deletedAt, stripExif, null, version);
    }

    public static final String PENDING = "PENDING";
    public static final String PENDING_UPLOAD = "PENDING_UPLOAD";
    public static final String APPROVED = "APPROVED";
    public static final String REJECTED = "REJECTED";

    public MediaObject {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(objectKey, "objectKey");
        Objects.requireNonNull(moderationState, "moderationState");
        if (byteSize < 0) {
            throw new IllegalArgumentException("媒体字节数不能为负: " + byteSize);
        }
    }

    public static MediaObject fresh(PublicId id, long tenantId, PublicId ownerId, String objectKey,
                                    MediaType sniffed, long byteSize, String sha256, Instant createdAt) {
        return new MediaObject(id, tenantId, ownerId, objectKey, sniffed.mime(), byteSize, sha256,
                sniffed.mime(), PENDING, false, null, createdAt, null, false, 1L);
    }

    public static MediaObject pendingUpload(PublicId id, long tenantId, PublicId ownerId, String objectKey,
                                             MediaType declaredType, long byteSize, String sha256,
                                             boolean stripExif, Instant createdAt) {
        return pendingUpload(id, tenantId, ownerId, objectKey, declaredType, byteSize, sha256, stripExif, null, createdAt);
    }

    public static MediaObject pendingUpload(PublicId id, long tenantId, PublicId ownerId, String objectKey,
                                            MediaType declaredType, long byteSize, String sha256,
                                            boolean stripExif, String purpose, Instant createdAt) {
        return new MediaObject(id, tenantId, ownerId, objectKey, declaredType.mime(), byteSize, sha256,
                declaredType.mime(), PENDING_UPLOAD, true, null, createdAt, null, stripExif, purpose, 1L);
    }

    /** EXIF 剥离后按清洗字节重算内容寻址 key/size/sha：版本 +1，其余字段原样携带。 */
    public MediaObject rekeyedAfterCleanup(String newObjectKey, long newByteSize, String newSha256) {
        return new MediaObject(id, tenantId, ownerId, newObjectKey, mimeType, newByteSize, newSha256,
                magicSniffed, moderationState, quarantine, retentionUntil, createdAt, deletedAt,
                stripExif, uploadPurpose, version + 1);
    }

    public MediaObject uploadedForScan(MediaType sniffed) {
        return new MediaObject(id, tenantId, ownerId, objectKey, sniffed.mime(), byteSize, sha256,
                sniffed.mime(), PENDING, true, retentionUntil, createdAt, deletedAt, stripExif, uploadPurpose, version + 1);
    }

    public MediaObject uploadedClean(MediaType sniffed) {
        return new MediaObject(id, tenantId, ownerId, objectKey, sniffed.mime(), byteSize, sha256,
                sniffed.mime(), PENDING, false, retentionUntil, createdAt, deletedAt, stripExif, uploadPurpose, version + 1);
    }

    /** 可对外分发：已审核通过、未隔离、未删除。 */
    public boolean distributable() {
        return APPROVED.equals(moderationState) && !quarantine && deletedAt == null;
    }

    public boolean deleted() {
        return deletedAt != null;
    }

    /** 物理删除条件：已逻辑删除且回收期已过。 */
    public boolean reclaimableAt(Instant now) {
        return deletedAt != null && retentionUntil != null && !now.isBefore(retentionUntil);
    }

    public MediaObject approved(Instant now) {
        return new MediaObject(id, tenantId, ownerId, objectKey, mimeType, byteSize, sha256, magicSniffed,
                APPROVED, false, retentionUntil, createdAt, deletedAt, stripExif, uploadPurpose, version + 1);
    }

    public MediaObject rejected() {
        return new MediaObject(id, tenantId, ownerId, objectKey, mimeType, byteSize, sha256, magicSniffed,
                REJECTED, true, retentionUntil, createdAt, deletedAt, stripExif, uploadPurpose, version + 1);
    }

    /** 扫描未完成：保持待审并把对象锁在隔离态，防止"未扫描即公读"。 */
    public MediaObject quarantinedForScan() {
        return new MediaObject(id, tenantId, ownerId, objectKey, mimeType, byteSize, sha256, magicSniffed,
                PENDING, true, retentionUntil, createdAt, deletedAt, stripExif, uploadPurpose, version + 1);
    }

    public MediaObject withRetention(Instant until) {
        return new MediaObject(id, tenantId, ownerId, objectKey, mimeType, byteSize, sha256, magicSniffed,
                moderationState, quarantine, until, createdAt, deletedAt, stripExif, uploadPurpose, version + 1);
    }

    public MediaObject markedDeleted(Instant now, Instant retention) {
        return new MediaObject(id, tenantId, ownerId, objectKey, mimeType, byteSize, sha256, magicSniffed,
                moderationState, true, retention, createdAt, now, stripExif, uploadPurpose, version + 1);
    }
}
