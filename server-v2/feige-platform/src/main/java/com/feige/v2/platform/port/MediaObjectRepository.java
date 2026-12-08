package com.feige.v2.platform.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.media.MediaObject;

/**
 * {@code media_object} 仓储端口。
 *
 * <p>列对应关系（V1__v2_baseline.sql）：{@code id / tenant_id / owner_id / object_key / mime_type /
 * byte_size / sha256 / magic_sniffed / moderation_state / quarantine / retention_until /
 * created_at / deleted_at / version}。{@code dedupe_key} 与 {@code object_key} 分别有唯一索引，重复登记必须落到
 * {@link #insert} 返回 {@code false}，而不是抛出不受控异常。
 */
public interface MediaObjectRepository {

    /** @return false 表示物理键或逻辑去重键已存在，调用方复用既有对象 */
    boolean insert(MediaObject object);

    Optional<MediaObject> findById(PublicId id);

    /** 调用方事务内锁定媒体行，随后在同一事务检查引用并推进退休状态。 */
    Optional<MediaObject> findByIdForUpdate(PublicId id);

    Optional<MediaObject> findByObjectKey(String objectKey);

    Optional<MediaObject> findByLogicalKey(String logicalKey);

    /** 乐观锁 CAS：版本不匹配返回 false，调用方必须重读而不是覆盖。 */
    boolean update(MediaObject object, long expectedVersion);

    /**
     * EXIF 剥离后按清洗字节重算内容寻址身份：CAS 仅更新 object_key / byte_size / sha256 与版本。
     *
     * <p>行的审核态/隔离位等不变量由后续 {@link #update} 推进；本方法只换"字节身份"。
     * 并发改动（版本已变）返回 false，调用方必须丢弃刚写入存储的清洗对象并按原字节重试/放行。
     */
    boolean rekeyAfterCleanup(MediaObject object, String newObjectKey, long newByteSize, String newSha256);

    /** 配额统计：只计未被逻辑删除的对象字节数（{@code deleted_at IS NULL}）。 */
    long usedBytesByOwner(long tenantId, PublicId ownerId);

    long usedBytesByTenant(long tenantId);

    CursorPage<MediaObject> listByOwner(long tenantId, PublicId ownerId, PublicId cursor, int limit);

    /** 管理端素材库：本租户内 APPROVED、未隔离、未删除的媒体（游标 keyset 按 id 升序）。 */
    CursorPage<MediaObject> pageApprovedWithinTenant(long tenantId, PublicId cursor, int limit);

    /**
     * 反向查询媒体挂载到哪些内容（{@code content_media} 表）。
     *
     * <p>媒体自身的下载授权只看"是不是本人"；一旦挂载到内容，就必须按内容的访问策略判定，
     * 因此需要这个反查把 {@code contentId} 交给 {@link ContentAccessGateway}，
     * 而不是在媒体侧自己判断读者身份。
     */
    List<PublicId> linkedContentIds(PublicId mediaId);

    default List<PublicId> linkedCommentIds(PublicId mediaId) { return List.of(); }

    /**
     * 该媒体是否还有<b>任何</b>引用行存在——跨全部媒体引用面清点，见
     * {@code JooqMediaObjectRepository#hasLiveReferences} 的面清单与口径。
     *
     * <p>这是媒体退休的唯一判据：返回 {@code false} 才允许进入回收期。只查
     * {@code content_media} 会把同一媒体在评论/私信/二手图/履约证据/资质材料/课件/客服码
     * 上的引用视而不见，删一条帖就能让别人的证据图进回收流程——那比"删帖不删图"更坏。
     *
     * <p>不按租户过滤：媒体 ID 是 UUIDv7，跨租户撞号不可能；调用方（媒体应用服务）
     * 已先校验媒体行自己的租户，这里只回答"还有没有人引用它"。
     *
     * @param excludedContentId 本次因删除而释放引用的内容，其自身的 {@code content_media}
     *                          行不计入；为 {@code null} 表示不排除任何内容
     */
    boolean hasLiveReferences(PublicId mediaId, PublicId excludedContentId);

    /**
     * 回收站扫描：已进入回收期（{@code deleted_at IS NOT NULL}）且 {@code retention_until} 已过期的对象。
     * 只有这里返回的对象才允许物理删除。
     */
    List<MediaObject> findReclaimable(Instant now, int limit);

    /**
     * 物理删除行。
     *
     * <p>只允许在 {@code retention_until} 已过期后调用（应用层已判定），实现侧必须再带一次
     * {@code AND deleted_at IS NOT NULL AND retention_until <= NOW(6)} 条件，双保险防止误删在库对象。
     *
     * @return 实际删除行数
     */
    int purge(PublicId id, Instant notBefore);

    /** 租约令牌锁住对象 key；orphanBefore 非空时仅认领超时未完成上传。 */
    default boolean claimDeletion(PublicId id, Instant now, Instant leaseUntil,
                                  Instant orphanBefore, PublicId token) {
        throw new UnsupportedOperationException("媒体删除租约未实现");
    }

    /** 当前租约持有者还须重新验证候选状态，避免上传完成后被迟到的孤儿清扫删除。 */
    default boolean completeDeletion(PublicId id, PublicId token, Instant now, Instant orphanBefore) {
        throw new UnsupportedOperationException("媒体删除租约未实现");
    }

    /** 超过宽限期仍为 {@code PENDING_UPLOAD} 的未完成上传对象；已完成媒体不得挤占清扫批次。 */
    List<MediaObject> findOrphaned(Instant olderThan, int limit);
}
