package com.feige.web.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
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
     *
     * ⚠️ V4-R2-3: 该字段是【死字段】，/send 与 /offer 均不参与拷贝 — 这是安全屏障的一部分，请勿接通：
     * SecondHandChatController 构造实体时从不读取它，实体 SecondHandChat.messageType 为 primitive int
     * 默认 0，sendMessage 归一化后仅放行 1=文本/2=出价。type=2 出价消息的 content 只能由 /offer
     * 服务端经 OfferMessageCodec.build 构造（价格/商品ID不信任客户端），type=10 商品卡片走
     * sendItemCard 专用通道 — 一旦把本字段接通到实体拷贝，用户即可伪造任意类型消息
     * （伪造 type=2 出价卡/夹带展示文本），破坏 V3-R2-1 的注入面封闭。保留字段仅为兼容历史客户端请求体。
     */
    private Integer messageType;

    /**
     * P2: 出价金额（messageType=2 时必填）
     * C表#1修复: 出价必须大于0且金额格式受控 — 此前可传负数/0/超长小数
     */
    @DecimalMin(value = "0.01", message = "出价金额必须大于0")
    @Digits(integer = 8, fraction = 2, message = "出价金额格式不合法(整数最多8位,小数最多2位)")
    private java.math.BigDecimal offerPrice;

    /**
     * P2: 关联商品ID（出价时必填）
     */
    @Size(max = 64, message = "商品ID过长")
    private String itemId;
}
