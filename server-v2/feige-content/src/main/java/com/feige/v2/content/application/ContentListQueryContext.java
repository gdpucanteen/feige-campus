package com.feige.v2.content.application;

import java.util.List;

import com.feige.v2.content.domain.Content;
import com.feige.v2.content.domain.ContentListQuery;
import com.feige.v2.kernel.error.ErrorCode;

/**
 * 列表判定输入：一次查询的条件 + 该页候选（+ 审核视角的审计理由）。
 *
 * <p>候选用聚合而不是可见性快照，是为了让"草稿/审核中/已隐藏/已删除"这类状态闸门与认证闸门
 * 在同一个入口生效；只传快照会让列表出口绕过状态检查（历史上正是这条路径泄漏了未发布内容）。
 */
public record ContentListQueryContext(ContentListQuery query, List<Content> candidates, String reviewJustification) {

    public ContentListQueryContext {
        if (query == null) {
            throw ErrorCode.VALIDATION_FAILED.of("缺少列表查询条件");
        }
        candidates = candidates == null ? List.of() : List.copyOf(candidates);
        if (candidates.size() > 200) {
            throw ErrorCode.VALIDATION_FAILED.of("单页候选不得超过 200，请缩小游标页");
        }
        if (query.scope() == ContentListQuery.Scope.REVIEW_QUEUE
                && (reviewJustification == null || reviewJustification.isBlank())) {
            throw ErrorCode.VALIDATION_FAILED.of("审核队列列表必须提供审计理由");
        }
    }

    public static ContentListQueryContext of(ContentListQuery query, List<Content> candidates) {
        return new ContentListQueryContext(query, candidates, null);
    }

    public static ContentListQueryContext forReview(ContentListQuery query, List<Content> candidates,
                                                    String reviewJustification) {
        return new ContentListQueryContext(query, candidates, reviewJustification);
    }
}
