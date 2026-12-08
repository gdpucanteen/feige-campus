package com.feige.v2.content.domain;

/**
 * 内容类型。类型决定审核与草稿语义，而不是由前端传一个"是否需要审核"的布尔值：
 * 客户端可控字段一旦参与审核判定就等于把审核开关交给了提交者。
 */
public enum ContentType {

    /** 普通帖子：进入公开分发，必须先过审核。 */
    POST(true, true, false, false, false),
    /** 提问：与 POST 同审核/媒体口径（问答机制为产品后续迭代）。论坛 P1-17 拍板落地。 */
    QUESTION(true, true, false, false, false),
    VENT(true, true, false, false, false),
    /** 图片帖：与 POST 同口径，媒体为内容主体（发布器以选图入口引导）。论坛 P1-17 拍板落地。 */
    PHOTO(true, true, false, false, false),
    /** 失物招领：需要额外的拾获/遗失事实，同样过审核。 */
    LOST_AND_FOUND(true, true, true, false, false),
    /** 转发：必须携带源内容引用，附言与正文受同一访问策略约束。 */
    REPOST(true, true, false, true, false),
    /** 投票帖（2026-10-06 重建）：2~4 个固化选项，正文可选说明；与 POST 同审核口径，不带媒体。 */
    POLL(true, false, false, false, false),
    /** 组局（2026-10-14 组局 v1）：带时间/地点/人数上限的约局帖；与 POST 同审核与媒体口径，
     * 组局事实（{@link PartyFacts}）与报名成员落 content_party / content_party_member 侧表。 */
    PARTY(true, true, false, false, false),
    /** 校方公告：由管理员签发，审核在签发动作内完成，因此不再走机审队列。 */
    ANNOUNCEMENT(false, true, false, false, true),
    /** 草稿箱条目：允许长期停留在未发布态，不对任何读取出口暴露。 */
    DRAFT(false, true, false, false, false);

    private final boolean requiresReview;
    private final boolean supportsMedia;
    private final boolean lostAndFoundSpecific;
    private final boolean requiresSourceContent;
    private final boolean adminOnly;

    ContentType(boolean requiresReview, boolean supportsMedia, boolean lostAndFoundSpecific,
                boolean requiresSourceContent, boolean adminOnly) {
        this.requiresReview = requiresReview;
        this.supportsMedia = supportsMedia;
        this.lostAndFoundSpecific = lostAndFoundSpecific;
        this.requiresSourceContent = requiresSourceContent;
        this.adminOnly = adminOnly;
    }

    /** 为 true 时禁止 DRAFT -> PUBLISHED 直跳：审核未过不可发布。 */
    public boolean requiresReview() {
        return requiresReview;
    }

    public boolean supportsMedia() {
        return supportsMedia;
    }

    /** 失物招领必须携带 {@link LostAndFoundInfo}，否则字段语义不完整。 */
    public boolean requiresLostAndFoundInfo() {
        return lostAndFoundSpecific;
    }

    public boolean requiresSourceContent() {
        return requiresSourceContent;
    }

    /** 只有管理端可发布的类型：学生账号提交即拒绝。 */
    public boolean adminOnly() {
        return adminOnly;
    }

    public boolean isDraftWorkspace() {
        return this == DRAFT;
    }
}
