package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.ai.service.AITokenService;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.ai.service.CozeService;
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * AI模块控制器
 * 迁移旧系统: AISearchController + AIChatStreamController + AITokenController
 * 功能: AI搜索/AI聊天流/AI积分管理
 *
 * 安全修复:
 * 1. userId从JWT Token获取，不接受客户端传入（防止越权操作他人积分）
 * 2. 线程池改为有界线程池（防止OOM）
 */
@Slf4j
@RestController
@RequestMapping("/v1/ai")
@RequiredArgsConstructor
@Tag(name = "AI", description = "AI搜索/聊天/积分管理")
public class AIController {

    private final AITokenService aiTokenService;
    private final ContentService contentService;
    private final CozeService cozeService;

    // 安全修复: 使用有界线程池替代newCachedThreadPool，防止OOM
    private final ExecutorService executor = new ThreadPoolExecutor(
            4, 16, 60L, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(100),
            new ThreadPoolExecutor.CallerRunsPolicy()
    );

    // Bug#21修复: 应用关闭时优雅释放线程池资源，防止线程泄漏
    @PreDestroy
    public void shutdown() {
        log.info("AIController线程池正在关闭...");
        executor.shutdown();
        try {
            if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
                executor.shutdownNow();
                log.warn("AIController线程池强制关闭（仍有任务未完成）");
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
        log.info("AIController线程池已关闭");
    }

    @Operation(summary = "获取用户AI积分")
    @GetMapping("/token")
    public CommonResult<?> getAIToken(HttpServletRequest request) {
        // 安全修复: userId从JWT获取
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        return CommonResult.ok(aiTokenService.getAITokenByUserId(userId));
    }

    @Operation(summary = "AI积分充值")
    @PostMapping("/token/recharge")
    public CommonResult<?> rechargeToken(
            @RequestParam int amount,
            @RequestParam String orderNum,
            HttpServletRequest request) {
        // 安全修复: 充值仅在支付回调内由服务端记账，此接口限管理员手动充值
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth.getAuthorities() == null ||
                auth.getAuthorities().stream().noneMatch(a -> a.getAuthority().equals("ROLE_ADMIN"))) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "AI积分充值请通过支付流程完成");
        }
        return CommonResult.ok(aiTokenService.rechargeToken(userId, amount, orderNum));
    }

    @Operation(summary = "AI搜索帖子")
    @GetMapping("/search")
    public CommonResult<?> aiSearch(
            @RequestParam String text,
            @RequestParam int schoolId,
            @RequestParam(defaultValue = "0") int searchWay,
            HttpServletRequest request) {
        // 安全修复: userId从JWT获取
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }

        // 消耗1积分
        aiTokenService.consumeToken(userId, 1);

        // 基于关键词搜索帖子 (迁移旧系统 FuzzySearchService 的核心逻辑)
        // searchWay: 0=模糊搜索, 1=精确搜索, 2=AI语义搜索
        var result = contentService.searchContents(1, 20, schoolId, text, -1, userId);

        Map<String, Object> response = new HashMap<>();
        response.put("contents", result.getRecords());
        response.put("total", result.getTotal());
        response.put("searchWay", searchWay);
        return CommonResult.ok(response);
    }

    @Operation(summary = "AI聊天(SSE流式)")
    @GetMapping(value = "/chat/stream", produces = "text/event-stream")
    @RateLimit(key = "user", limit = 10, window = 60, name = "ai-chat")
    public SseEmitter aiChatStream(
            @RequestParam String message,
            HttpServletRequest request) {
        // 安全修复: userId从JWT获取
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        // 修复Bug#38: 校验消息长度，防止超长消息导致AI API超时或费用过高
        if (message == null || message.trim().isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "消息内容不能为空");
        }
        if (message.length() > 2000) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "消息内容不能超过2000字符");
        }

        // 消耗2积分
        aiTokenService.consumeToken(userId, 2);

        SseEmitter emitter = new SseEmitter(60_000L);

        executor.execute(() -> {
            cozeService.chatStream(message, userId, emitter);
        });

        return emitter;
    }

    @Operation(summary = "AI Agent (WebSocket端点说明)")
    @GetMapping("/agent/info")
    public CommonResult<?> aiAgentInfo() {
        Map<String, Object> info = new HashMap<>();
        info.put("endpoint", "/ws/ai-agent");
        info.put("protocol", "STOMP");
        info.put("description", "AI Agent WebSocket端点，用于实时AI对话");
        info.put("status", "已接入Coze API");
        return CommonResult.ok(info);
    }
}
