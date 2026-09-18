package com.feige.v2.social.port;

import java.util.List;
import java.util.Map;

import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.ContentSummary;

/**
 * 内容摘要查询端口（读模型）。
 *
 * <p>返回的摘要<b>已经</b>在内容侧按当前读者脱敏：社交侧（评论列表、私信引用、通知卡片）
 * 只搬运文本，永远不截断原文——每多一次截断就多一个出口。
 */
public interface ContentSummaryQueryPort {

    ContentSummary summaryFor(ViewerAccess viewer, PublicId contentId);

    /** 批量版本：实现方必须逐条按同一策略生成，无权条目返回占位摘要而不是省略。 */
    default Map<PublicId, ContentSummary> summariesFor(ViewerAccess viewer, List<PublicId> contentIds) {
        Map<PublicId, ContentSummary> result = new java.util.LinkedHashMap<>();
        contentIds.forEach(id -> result.put(id, summaryFor(viewer, id)));
        return Map.copyOf(result);
    }
}
