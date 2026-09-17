package com.feige.service.mq;

import lombok.Data;
import lombok.Builder;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;

import java.io.Serializable;

/**
 * P1新增: 通知消息模型 — 用于异步推送通知
 *
 * 使用场景:
 *   - 私信消息通知
 *   - 订单状态变更通知
 *   - 系统公告推送
 *   - 点赞/评论/关注通知
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NotificationMessage implements Serializable {

    /**
     * 通知类型
     */
    private NotificationType type;

    /**
     * 接收者用户ID
     */
    private String toUserId;

    /**
     * 发送者用户ID (系统消息为 null)
     */
    private String fromUserId;

    /**
     * 通知标题
     */
    private String title;

    /**
     * 通知内容
     */
    private String content;

    /**
     * 关联业务ID (如帖子ID/订单ID)
     */
    private String bizId;

    /**
     * 通知类型枚举
     */
    public enum NotificationType {
        /** 私信消息 */
        CHAT,
        /** 点赞通知 */
        LIKE,
        /** 评论通知 */
        COMMENT,
        /** 关注通知 */
        FOLLOW,
        /** 订单状态变更 */
        ORDER_STATUS,
        /** 支付结果 */
        PAYMENT,
        /** 系统公告 */
        SYSTEM,
        /** 跑腿相关 */
        ERRAND,
        /** @提及通知 P2-15 */
        MENTION,
    }
}
