package com.feige.v2.commerce.port;

import com.feige.v2.commerce.domain.trade.SecondhandListingComment;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import java.time.Instant;
import java.util.Optional;

/**
 * 二手商品留言仓储端口（{@code secondhand_listing_comment}，V66）。
 *
 * <p>正文密文（AES-GCM，AAD 绑留言 ID）是仓储的事；聚合进出的都是明文。
 * 公开读路径固定带 {@code state = 'PUBLISHED'}、非匿名与租户谓词；治理读路径保留历史匿名记录。
 * 软删留言在两个列表中都不可见，
 * 把过滤做成参数就等于让某次漏传把已删原文放出来。
 */
public interface SecondhandListingCommentRepository {

    /** 新增留言；主键冲突返回 false（幂等键重放时由上层按已存在处理）。 */
    boolean insert(SecondhandListingComment comment);

    /** 商品留言列表（只含 PUBLISHED，按 ID 升序游标——对话式阅读流，旧→新）。 */
    CursorPage<SecondhandListingComment> findPageByListing(long tenantId, PublicId listingId, String cursor,
                                                           int pageSize);

    /** 公开留言只包含非匿名记录；过滤必须在分页前由存储层完成。 */
    CursorPage<SecondhandListingComment> findPublicPageByListing(long tenantId, PublicId listingId, String cursor,
                                                                 int pageSize);

    /** 作者自助处置入口：只读取当前租户、本人、仍发布的历史匿名留言。 */
    CursorPage<SecondhandListingComment> findLegacyAnonymousPageByAuthor(long tenantId, PublicId authorId,
                                                                          String cursor, int pageSize);

    /** 未生成作者提醒的已发布匿名历史留言，按 comment ID 游标扫描；notification 唯一键负责重入去重。 */
    CursorPage<LegacyCommentNotice> findLegacyAnonymousNoticePage(String cursor, int pageSize);

    record LegacyCommentNotice(long tenantId, PublicId authorId, PublicId listingId, PublicId commentId) { }

    /**
     * 按主键取行（<b>不限状态</b>）：删除用例要看到 DELETED 行才能收口"重复删幂等"；
     * 面向读者的列表走 {@link #findPageByListing}（固定 PUBLISHED），不经过本方法。
     */
    Optional<SecondhandListingComment> findById(PublicId commentId);

    /** 租户内读取：跨校留言必须表现为"不存在"（与商品端口同口径）。 */
    default Optional<SecondhandListingComment> findByIdInTenant(PublicId commentId, long tenantId) {
        // 这里抛 TENANT_MISMATCH（403）会把"别校有这么一条留言"变成可枚举探测的事实，
        // 也与本方法自己的契约注释相左：不在租户内就当没有，由应用服务收口成 404。
        return findById(commentId).filter(comment -> comment.tenantId() == tenantId);
    }

    /**
     * 作者软删：{@code state: PUBLISHED → DELETED}，{@code deleted_at} 记时刻。
     * WHERE 固定 {@code state = 'PUBLISHED'}：对已删留言再删影响 0 行返回 {@code false}，
     * 幂等由应用层收口成 204。
     */
    boolean softDelete(PublicId commentId, long tenantId, Instant at);

    /**
     * 该作者在本租户最近一条留言（任意状态）的时刻（P0-5 频控，2026-11-06）。
     * 不过滤状态："发一条删一条洗频控"从这里堵住（与论坛评论冷却同口径）。
     */
    Optional<Instant> lastAuthoredAt(long tenantId, PublicId authorId);

    /** 该作者在本租户自然时间窗内的留言条数（任意状态，P0-5 每日上限判据）。 */
    long countAuthoredSince(long tenantId, PublicId authorId, Instant since);

    /**
     * 在数据库作者频控行锁内执行首次发言的检查与写入；必须由调用方放进同一事务。
     * 默认拒绝而未实现该语义的适配器，避免静默退回先查后插。
     */
    default <T> T withAuthorCadenceLock(long tenantId, PublicId authorId,
                                        java.util.function.Supplier<T> action) {
        throw new UnsupportedOperationException("留言适配器必须实现作者频控行锁");
    }

}
