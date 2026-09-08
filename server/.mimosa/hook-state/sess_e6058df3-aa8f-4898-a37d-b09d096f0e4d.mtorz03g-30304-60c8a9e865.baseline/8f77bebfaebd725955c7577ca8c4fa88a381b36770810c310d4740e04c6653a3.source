package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.trade.entity.SecondHandChat;
import com.feige.service.domain.trade.service.SecondHandChatService;
import com.feige.web.dto.SecondHandChatSendDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.List;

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

    @Operation(summary = "发送消息")
    @PostMapping("/send")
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
    public CommonResult<SecondHandChat> sendOffer(@Valid @RequestBody SecondHandChatSendDTO dto, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (dto.getOfferPrice() == null || dto.getOfferPrice().doubleValue() <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "出价金额必须大于0");
        }
        SecondHandChat chat = new SecondHandChat();
        chat.setReceiverId(dto.getReceiverId());
        chat.setMessageContent(dto.getMessageContent());
        chat.setMessageType(2); // 出价消息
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
