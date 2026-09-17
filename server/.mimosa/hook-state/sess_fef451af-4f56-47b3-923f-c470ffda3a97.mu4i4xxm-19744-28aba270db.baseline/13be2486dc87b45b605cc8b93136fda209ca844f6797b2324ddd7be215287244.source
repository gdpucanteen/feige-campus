package com.feige.service.domain.content.service;

/**
 * T2.1: UGC 内容安全服务 — 统一内容审核接口。
 *
 * <p>封装微信内容安全 API（msgSecCheck 文本 / imgSecCheck 图片），
 * 为四个发布入口（帖子/评论/聊天/二手）提供统一的审核调用。
 *
 * <p>审核状态字段对齐 P4 举报/人审队列：
 * <ul>
 *   <li>0 = 待审（图片异步送审中）</li>
 *   <li>1 = 通过</li>
 *   <li>2 = 拒绝（违规下架）</li>
 * </ul>
 *
 * <p>文本同步校验：违规则拒绝发布并提示。
 * <p>图片异步送审：先入库为"审核中"，回调不通过则下架。
 */
public interface ContentSecurityService {

    /**
     * 文本安全校验（同步）。
     *
     * <p>调用微信 msgSecCheck，违规内容返回 false。
     * Fail-Closed：审核服务不可用时拒绝发布。
     *
     * @param content 待校验文本
     * @param userId 用户ID（用于 trace，传 openId 更佳）
     * @return true=通过, false=违规或审核不可用
     */
    boolean checkText(String content, String userId);

    /**
     * 图片安全校验（异步送审）。
     *
     * <p>调用微信 imgSecCheck / mediaCheckAsync，
     * 先将内容状态置为"审核中"(audit_state=0)，
     * 回调不通过则下架(audit_state=2)。
     *
     * @param mediaUrl 图片URL
     * @param contentType 内容类型（post/comment/chat/secondhand）
     * @param contentId 内容ID
     * @param userId 用户ID
     */
    void checkImageAsync(String mediaUrl, String contentType, String contentId, String userId);

    /**
     * 图片异步回调处理。
     *
     * <p>微信回调不通过时调用此方法，将内容下架。
     *
     * @param contentId 内容ID
     * @param contentType 内容类型
     * @param passed 是否通过
     * @param label 违规标签（不通过时）
     */
    void handleImageCallback(String contentId, String contentType, boolean passed, String label);

    /**
     * 获取内容审核状态。
     *
     * @param contentId 内容ID
     * @return 0=待审 1=通过 2=拒绝
     */
    int getAuditState(String contentId);
}
