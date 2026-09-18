package com.feige.v2.content.application;

import java.time.Instant;

import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.kernel.id.PublicId;

/**
 * 列表项视图。摘要与作者呈现都来自与详情完全相同的策略判定。
 *
 * <p>注意：只有<b>允许</b>的候选才会生成列表项（见 {@code ContentListAccess}），
 * 被拒候选整条丢弃，因此这里不存在"占位列表项"这一说。
 */
public record ContentListItem(PublicId contentId, ContentType type, ContentStatus status,
                              OutletProjection excerpt, AuthorPresentation author,
                              PublicId boardId, Instant createdAt, Instant publishedAt,
                              boolean pinned, long policyVersion) {

    public ContentListItem {
        if (excerpt != null && !excerpt.allowed()) {
            throw new IllegalStateException("被拒条目不应出现在列表结果中，请检查 canList 过滤");
        }
    }
}
