package com.feige.v2.social.domain;

import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * 内容摘要读模型：由 {@code ContentSummaryQueryPort} 返回，<b>已经</b>在内容侧按读者脱敏。
 *
 * <p>社交侧不再自行截断正文——那是"第二个出口"的起源。{@code gated} 告诉调用方这段文本
 * 是占位文案还是真摘要，用于通知与私信里决定要不要展示"内容摘要"区块。
 *
 * @param firstMediaId 承载内容的首图媒体（APPROVED、未删）；通知卡片缩略图用，无图为 null。
 *                     首图 ID 不是敏感事实（媒体下载端点另做访问判定），随摘要一并下发。
 */
public record ContentSummary(PublicId contentId, long tenantId, long policyVersion, String text,
                             PublicId exposedAuthorId, boolean anonymousAuthor, boolean gated, boolean deleted,
                             PublicId firstMediaId) {

    public ContentSummary {
        Objects.requireNonNull(contentId, "contentId");
        text = text == null ? "" : text;
        if (gated && exposedAuthorId != null && !anonymousAuthor) {
            // 被闸门内容连"作者是谁"都不披露；端口实现若违反该约定，直接失败比静默放行安全。
            throw new IllegalArgumentException("被策略拦截的内容不得携带作者标识");
        }
    }

    /** 历史口径（无首图）便捷构造：{@code firstMediaId=null}。 */
    public ContentSummary(PublicId contentId, long tenantId, long policyVersion, String text,
                          PublicId exposedAuthorId, boolean anonymousAuthor, boolean gated, boolean deleted) {
        this(contentId, tenantId, policyVersion, text, exposedAuthorId, anonymousAuthor, gated, deleted, null);
    }
}
