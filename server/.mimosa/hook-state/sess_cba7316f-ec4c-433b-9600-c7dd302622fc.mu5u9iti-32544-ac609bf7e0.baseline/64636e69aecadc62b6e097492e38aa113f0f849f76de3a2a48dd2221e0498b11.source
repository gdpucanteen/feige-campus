package com.feige.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serializable;

/**
 * 私信发送 DTO — 白名单字段，防止 Mass Assignment 攻击
 *
 * BUG-P1-12修复: ChatController 不再直接接收 Chat 实体，改为接收 ChatSendDTO，
 * 仅暴露允许客户端设置的字段（receiverId / messageContent）。
 * BUG-P2-20修复: 同上，私信发送接口统一使用 DTO。
 *
 * 安全原则:
 *   - senderId 由服务端从 JWT 中提取，客户端无法伪造
 *   - messageType / state / createTime / updateTime / schoolId 均由服务端设置
 *   - 客户端仅能指定接收者和消息内容
 *
 * 协调点2: ChatWebSocketHandler（工程师C）中的消息解析需适配此 DTO 字段清单。
 * 当前字段: receiverId, messageContent
 * 预留字段（后续迭代）: commentText, commentUrl, replyCommentId, isReply, replyNickName, replyUserId, isMain
 */
@Data
public class ChatSendDTO implements Serializable {

    /**
     * 接收者用户ID（必填）
     */
    @NotBlank(message = "接收者不能为空")
    private String receiverId;

    /**
     * 消息内容（必填，最长2000字）
     */
    @NotBlank(message = "消息内容不能为空")
    @Size(max = 2000, message = "消息内容不能超过2000字")
    private String messageContent;

    /**
     * P1-2: 消息类型（可选，默认1=文本；仅允许 3=图片，内容为图片URL）
     * 系统消息(2)等其余类型仍由服务端设置，客户端不可伪造
     */
    private Integer messageType;
}
