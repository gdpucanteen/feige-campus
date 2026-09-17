package com.feige.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serializable;

/**
 * 二手交易聊天发送 DTO — 白名单字段，防止 Mass Assignment 攻击
 *
 * BUG-P1-14修复: SecondHandChatController 不再直接接收 SecondHandChat 实体，
 * 改为接收 SecondHandChatSendDTO，仅暴露允许客户端设置的字段。
 *
 * 安全原则:
 *   - senderId 由服务端从 JWT 中提取，客户端无法伪造
 *   - state / readState / createTime / updateTime 均由服务端设置
 *   - 客户端仅能指定接收者和消息内容
 */
@Data
public class SecondHandChatSendDTO implements Serializable {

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
}
