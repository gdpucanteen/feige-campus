package com.feige.v2.social.domain;

/** 反应/收藏/举报的目标类型。内容侧只有 ID 引用，不复制内容事实。 */
public enum ReactionTargetType {

    CONTENT,
    COMMENT,
    /** 二手商品（V65 批次）：收藏夹的 LISTING 目标，可见性由 SecondhandListingVisibilityPort 裁决。 */
    LISTING,
    /** 课程（契约 FavoriteItem.targetType 已含 COURSE，收藏服务引用它；可见性随课程域落地收口）。 */
    COURSE,
    USER
}
