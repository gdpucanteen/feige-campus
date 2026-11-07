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
 * 读路径固定带 {@code state = 'PUBLISHED'} 与租户谓词——软删留言在端口内不可见，
 * 把过滤做成参数就等于让某次漏传把已删原文放出来。
 */
public interface SecondhandListingCommentRepository {

    /** 新增留言；主键冲突返回 false（幂等键重放时由上层按已存在处理）。 */
    boolean insert(SecondhandListingComment comment);

    /** 商品留言列表（只含 PUBLISHED，按 ID 升序游标——对话式阅读流，旧→新）。 */
    CursorPage<SecondhandListingComment> findPageByListing(long tenantId, PublicId listingId, String cursor,
                                                           int pageSize);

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

}
