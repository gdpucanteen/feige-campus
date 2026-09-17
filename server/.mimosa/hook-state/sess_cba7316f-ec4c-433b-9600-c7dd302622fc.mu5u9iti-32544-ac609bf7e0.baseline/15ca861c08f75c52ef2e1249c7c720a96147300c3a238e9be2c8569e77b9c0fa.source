package com.feige.common.event;

/**
 * 内容发布事件 — 由 Content 上下文发布
 * <p>
 * 消费方: AI 上下文（ES索引同步）、Social 上下文（通知关注者）
 * </p>
 *
 * @param contentId  内容ID
 * @param userId     发布者ID
 * @param schoolId   学校ID
 * @param title      标题
 */
public class ContentPublishedEvent extends DomainEvent {

    private final String contentId;
    private final String userId;
    private final Integer schoolId;
    private final String title;

    public ContentPublishedEvent(String contentId, String userId, Integer schoolId, String title) {
        this.contentId = contentId;
        this.userId = userId;
        this.schoolId = schoolId;
        this.title = title;
    }

    public String getContentId() { return contentId; }
    public String getUserId() { return userId; }
    public Integer getSchoolId() { return schoolId; }
    public String getTitle() { return title; }
}
