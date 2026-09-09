package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.trade.entity.SecondHandChat;
import com.feige.service.domain.trade.service.SecondHandChatService;
import com.feige.web.dto.SecondHandChatSendDTO;
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Objects;

/**
 * 二手交易聊天控制器 — 迁移自旧系统 SecondHandChatController
 * 路径: /v1/secondhand-chat
 * 
 * 重构: Controller直注Mapper改为经SecondHandChatService层
 */
@Slf4j
@RestController
@RequestMapping("/v1/secondhand-chat")
@RequiredArgsConstructor
@Tag(name = "二手聊天", description = "二手交易私信")
public class SecondHandChatController {

    private final SecondHandChatService secondHandChatService;
    // V3-R1-7修复: /offer 出价前置校验需要读商品状态
    private final com.feige.service.domain.trade.service.SecondhandService secondhandService;

    @Operation(summary = "发送消息")
    @PostMapping("/send")
    // V4-R1-5: 三个聊天写入口补 @RateLimit — 对齐 ChatController 同类端点(chat-send)的 MODERATE 档
    @RateLimit(key = "user", limit = RateLimit.MODERATE_LIMIT, window = RateLimit.MODERATE_WINDOW, name = "secondhand-chat-send")
    public CommonResult<SecondHandChat> sendMessage(@Valid @RequestBody SecondHandChatSendDTO dto, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        // BUG-P1-14修复: 从 DTO 构造 SecondHandChat 实体，senderId 由服务端设置，客户端无法伪造
        SecondHandChat chat = new SecondHandChat();
        chat.setReceiverId(dto.getReceiverId());
        chat.setMessageContent(dto.getMessageContent());
        SecondHandChat sent = secondHandChatService.sendMessage(chat, userId);
        return CommonResult.ok(sent, "发送成功");
    }

    @Operation(summary = "获取对话列表")
    @GetMapping("/list")
    public CommonResult<List<SecondHandChat>> getChatList(
            @RequestParam(required = false) String chatterId,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        return CommonResult.ok(secondHandChatService.getChatList(userId, chatterId));
    }

    @Operation(summary = "标记已读")
    @PutMapping("/read/{chatId}")
    public CommonResult<Void> markRead(@PathVariable String chatId, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        secondHandChatService.markRead(chatId, userId);
        return CommonResult.ok();
    }

    @Operation(summary = "获取未读消息数")
    @GetMapping("/unread")
    public CommonResult<Long> getUnreadCount(HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        return CommonResult.ok(secondHandChatService.getUnreadCount(userId));
    }

    // ==================== P2: 议价/砍价 ====================

    @Operation(summary = "P2: 发送出价消息")
    @PostMapping("/offer")
    // V4-R1-5: 写入口限流（每次落库两行/可被刷库），档位对齐 ChatController MODERATE
    @RateLimit(key = "user", limit = RateLimit.MODERATE_LIMIT, window = RateLimit.MODERATE_WINDOW, name = "secondhand-chat-offer")
    public CommonResult<SecondHandChat> sendOffer(@Valid @RequestBody SecondHandChatSendDTO dto, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (dto.getOfferPrice() == null || dto.getOfferPrice().doubleValue() <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "出价金额必须大于0");
        }
        // V4-R1-5修复(a): 出价上限与 accept 侧 validateOfferPrice(≤10000) 对齐 —
        // 防"可发送可展示但永不可被接受"的死路出价（也放大重复通知面）
        if (dto.getOfferPrice().compareTo(SecondHandChatService.MAX_OFFER_PRICE) > 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                    "出价金额不能超过" + SecondHandChatService.MAX_OFFER_PRICE.toPlainString() + "元");
        }
        // 接受出价改价需定位商品（PUT /offer/accept/{chatId} 必传 itemId），出价时必须携带
        if (dto.getItemId() == null || dto.getItemId().isBlank()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "出价必须关联商品");
        }
        // V3-R1-7修复: 出价前置业务校验 — 商品必须存在、在售(orderState=0)且已开启议价(negotiable=1)，
        // 防止对不存在/已售/未开启议价的商品出价（接受出价端 updatePrice 的在售 CAS 亦兜底）
        com.feige.service.domain.trade.entity.Secondhand item = secondhandService.getById(dto.getItemId());
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "商品不存在或已删除");
        }
        if (item.getOrderState() == null || item.getOrderState() != 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "商品当前不可出价（仅在售商品支持议价）");
        }
        if (item.getNegotiable() == null || item.getNegotiable() != 1) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该商品未开启议价");
        }
        // V4-R1-5修复(b): 收件人必须是商品发布者 — 防"指向某商品的出价"发给任意用户构成定向骚扰面
        //（接受侧 receiverId==publisher 强校验兜底，此处发送侧即拒）
        if (item.getPublisherId() == null || !Objects.equals(dto.getReceiverId(), item.getPublisherId())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "出价收件人必须是商品发布者");
        }
        SecondHandChat chat = new SecondHandChat();
        chat.setReceiverId(dto.getReceiverId());
        // V3-R2-1修复: 出价内容由服务端构造为规范出价 JSON（价格/商品ID不信任客户端文本），
        // messageType=2 经 sendMessage 透传落库，前端按出价卡片渲染
        chat.setMessageContent(com.feige.service.domain.trade.service.OfferMessageCodec.build(dto.getOfferPrice(), dto.getItemId()));
        chat.setMessageType(com.feige.service.domain.trade.service.OfferMessageCodec.MESSAGE_TYPE_OFFER);
        SecondHandChat sent = secondHandChatService.sendMessage(chat, userId);
        return CommonResult.ok(sent, "出价已发送");
    }

    @Operation(summary = "P2: 卖家接受出价并改价")
    @PutMapping("/offer/accept/{chatId}")
    public CommonResult<Void> acceptOffer(
            @PathVariable String chatId,
            @RequestParam java.math.BigDecimal newPrice,
            @RequestParam String itemId,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        secondHandChatService.acceptOfferAndUpdatePrice(chatId, userId, newPrice, itemId);
        return CommonResult.ok(null, "已接受出价并更新价格");
    }

    @Operation(summary = "P3: 发送商品卡片消息")
    @PostMapping("/item-card")
    // V4-R1-5: 写入口限流，档位对齐 ChatController MODERATE
    @RateLimit(key = "user", limit = RateLimit.MODERATE_LIMIT, window = RateLimit.MODERATE_WINDOW, name = "secondhand-chat-item-card")
    public CommonResult<SecondHandChat> sendItemCard(
            @RequestParam String receiverId,
            @RequestParam String itemId,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        SecondHandChat sent = secondHandChatService.sendItemCard(receiverId, itemId, userId);
        return CommonResult.ok(sent, "商品卡片已发送");
    }
}
