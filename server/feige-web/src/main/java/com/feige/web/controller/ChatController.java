package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.social.entity.Chat;
import com.feige.service.domain.social.service.ChatService;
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
    @RateLimit(key = "user", limit = 30, window = 60, name = "chat-send")
    public CommonResult<Chat> send(@Valid @RequestBody Chat chat, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        // 修复: 校验receiverId不为空且不能给自己发消息
        if (chat.getReceiverId() == null || chat.getReceiverId().isEmpty()) {
            throw new com.feige.common.exception.BusinessException(com.feige.common.result.ErrorCode.VALIDATION_ERROR, "接收者不能为空");
        }
        if (userId.equals(chat.getReceiverId())) {
            throw new com.feige.common.exception.BusinessException(com.feige.common.result.ErrorCode.VALIDATION_ERROR, "不能给自己发消息");
        }
        chat.setSenderId(userId);
        return CommonResult.ok(chatService.sendMessage(chat));
    }

    @Operation(summary = "消息列表")
    @GetMapping("/messages")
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
    public CommonResult<Void> markAsRead(@RequestParam String chatterId, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        chatService.markAsRead(userId, chatterId);
        return CommonResult.ok();
    }

    @Operation(summary = "会话列表")
    @GetMapping("/list")
    public CommonResult<PageResult<Chat>> chatList(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        var p = chatService.getChatList(userId, page, pageSize);
        return CommonResult.ok(PageResult.from(p));
    }
}
