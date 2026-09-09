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
     * 消息内容
     * V3-R2-1: /send 文本消息必填（服务端 sendMessage 复核）；
     * /offer 出价消息内容由服务端构造为出价 JSON，客户端传入值被忽略，故不强制 @NotBlank
     */
    @Size(max = 2000, message = "消息内容不能超过2000字")
    private String messageContent;

    /**
     * P2: 消息类型 (0=普通消息, 2=出价, 3=接受出价)
     */
    private Integer messageType;

    /**
     * P2: 出价金额（messageType=2 时必填）
     */
    private java.math.BigDecimal offerPrice;

    /**
     * P2: 关联商品ID（出价时必填）
     */
    private String itemId;
}
