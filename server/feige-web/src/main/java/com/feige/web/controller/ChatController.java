package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.social.entity.Chat;
import com.feige.service.domain.social.service.ChatService;
import com.feige.web.dto.ChatSendDTO;
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

/**
 * 私信控制器 — 迁移自原始 ChatController
 * 原始路径: /chat/* → 新路径: /v1/chat/*
 *
 * BUG-P1-12修复: 发送消息接口不再直接接收 Chat 实体，改为接收 ChatSendDTO（白名单字段），
 * 防止客户端通过 Mass Assignment 伪造 senderId / state / messageType 等字段。
 * BUG-P2-20修复: 同上，私信发送统一使用 DTO。
 */
@Slf4j
@RestController
@RequestMapping("/v1/chat")
@RequiredArgsConstructor
@Tag(name = "私信管理", description = "发送消息/消息列表/已读/会话列表")
public class ChatController {

    private final ChatService chatService;

    @Operation(summary = "发送消息")
    @PostMapping("/send")
    @RateLimit(key = "user", limit = RateLimit.MODERATE_LIMIT, window = RateLimit.MODERATE_WINDOW, name = "chat-send")
    public CommonResult<Chat> send(@Valid @RequestBody ChatSendDTO dto, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");

        // 校验: 不能给自己发消息
        if (userId.equals(dto.getReceiverId())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "不能给自己发消息");
        }

        // 从 DTO 构造 Chat 实体，senderId 由服务端设置，客户端无法伪造
        Chat chat = new Chat();
        chat.setSenderId(userId);
        chat.setReceiverId(dto.getReceiverId());
        chat.setMessageContent(dto.getMessageContent());
        // P1-2: 图片消息白名单 — 仅允许客户端声明 3=图片，其余一律按文本处理
        if (Integer.valueOf(3).equals(dto.getMessageType())) {
            chat.setMessageType(3);
        }

        return CommonResult.ok(chatService.sendMessage(chat));
    }

    @Operation(summary = "消息列表")
    @GetMapping("/messages")
    @RateLimit(key = "user", limit = RateLimit.RELAXED_LIMIT, window = RateLimit.RELAXED_WINDOW, name = "chat-messages")
    public CommonResult<PageResult<Chat>> messages(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam String chatterId,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        var p = chatService.pageMessages(page, pageSize, userId, chatterId);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "标记已读")
    @PostMapping("/read")
    @RateLimit(key = "user", limit = RateLimit.MODERATE_LIMIT, window = RateLimit.MODERATE_WINDOW, name = "chat-read")
    public CommonResult<Void> markAsRead(@RequestParam String chatterId, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        chatService.markAsRead(userId, chatterId);
        return CommonResult.ok();
    }

    @Operation(summary = "会话列表")
    @GetMapping("/list")
    @RateLimit(key = "user", limit = RateLimit.RELAXED_LIMIT, window = RateLimit.RELAXED_WINDOW, name = "chat-list")
    public CommonResult<PageResult<Chat>> chatList(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        var p = chatService.getChatList(userId, page, pageSize);
        return CommonResult.ok(PageResult.from(p));
    }

    /**
     * 收尾修复(AF1): 消息撤回端点补齐（小程序 chatApi.recallMessage 调用 /v1/chat/recall）。
     * 仅消息发送者可撤回，state 置 3，与 WS 撤回落库语义一致（归属校验在 Service 层）。
     */
    @Operation(summary = "撤回消息(仅发送者)")
    @PostMapping("/recall")
    @RateLimit(key = "user", limit = RateLimit.MODERATE_LIMIT, window = RateLimit.MODERATE_WINDOW, name = "chat-recall")
    public CommonResult<Void> recall(@RequestParam String messageId, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        chatService.recallMessage(messageId, userId);
        return CommonResult.ok(null, "已撤回");
    }

    /**
     * 收尾修复: 会话删除端点补齐（小程序 chatApi.delete 调用 DELETE /v1/chat/delete）。
     * 最小语义: 删除当前登录用户侧的会话消息副本（对方副本保留）。
     * chatType/orderId 为前端兼容参数: bbs_chat 表无类型/订单维度，不做过滤。
     */
    @Operation(summary = "删除会话(删除当前用户侧副本)")
    @DeleteMapping("/delete")
    @RateLimit(key = "user", limit = RateLimit.MODERATE_LIMIT, window = RateLimit.MODERATE_WINDOW, name = "chat-delete")
    public CommonResult<Void> delete(
            @RequestParam String chatterId,
            @RequestParam(required = false) String chatType,
            @RequestParam(required = false) String orderId,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        chatService.deleteConversation(userId, chatterId);
        return CommonResult.ok(null, "会话已删除");
    }
}
