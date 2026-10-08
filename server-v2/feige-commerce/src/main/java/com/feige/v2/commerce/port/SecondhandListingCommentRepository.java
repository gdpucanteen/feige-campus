package com.feige.v2.commerce.port;

import com.feige.v2.commerce.domain.trade.SecondhandListingComment;
import com.feige.v2.kernel.error.ErrorCode;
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
        return findById(commentId).filter(comment -> {
            if (comment.tenantId() != tenantId) {
                throw ErrorCode.TENANT_MISMATCH.of("留言 " + commentId + " 不属于租户 " + tenantId);
            }
            return true;
        });
    }

    /**
     * 作者软删：{@code state: PUBLISHED → DELETED}，{@code deleted_at} 记时刻。
     * WHERE 固定 {@code state = 'PUBLISHED'}：对已删留言再删影响 0 行返回 {@code false}，
     * 幂等由应用层收口成 204。
     */
    boolean softDelete(PublicId commentId, long tenantId, Instant at);
}
