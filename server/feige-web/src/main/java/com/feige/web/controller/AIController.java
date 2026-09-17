package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.ai.service.AIChatSessionService;
import com.feige.service.domain.ai.service.AITokenService;
import com.feige.service.domain.ai.service.CozeService;
import com.feige.service.domain.ai.service.EsSearchService;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.ContentService;
import com.feige.web.dto.AIChatSessionCreateDTO;
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletRequest;
import com.feige.web.util.RequestAttributes;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.*;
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
    // BUG-P1-5: 注入EsSearchService用于ES语义搜索
    private final EsSearchService esSearchService;
    // P0-2: AI会话持久化（会话CRUD/归属校验/异步落库）
    private final AIChatSessionService aiChatSessionService;

    // 安全修复: 使用有界线程池替代newCachedThreadPool，防止OOM
    // PERF-002修复: 队列容量从100增至500, 避免高并发时SSE请求被拒绝
    private final ExecutorService executor = new ThreadPoolExecutor(
            4, 16, 60L, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(500),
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

    @Operation(summary = "AI积分充值(管理员指定目标用户)")
    @PostMapping("/token/recharge")
    public CommonResult<?> rechargeToken(
            @RequestParam String targetUserId,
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
        // BUG-3(P1)修复: 管理员手动充值必须指定目标用户（原实现无 targetUserId 参数，
        // 只能给管理员自己的 ai_token 记录加积分，管理端补单能力不可达）；
        // amount 必须为正数（原实现负数会直接扣减用户积分）
        if (targetUserId == null || targetUserId.isBlank()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "目标用户不能为空");
        }
        if (amount <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "充值积分必须为正数");
        }
        log.info("管理员AI积分充值: operator={}, targetUserId={}, amount={}, orderNum={}",
                userId, targetUserId, amount, orderNum);
        return CommonResult.ok(aiTokenService.rechargeToken(targetUserId, amount, orderNum));
    }

    @Operation(summary = "帖子AI摘要(TL;DR)")
    @GetMapping("/summary")
    @RateLimit(key = "user", limit = 10, window = 60, name = "ai-summary")
    public CommonResult<?> summary(
            @RequestParam String contentId,
            HttpServletRequest request) {
        // P2-6: 长帖AI摘要 — Coze未配置/失败时返回空摘要，前端降级不展示
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        var content = contentService.getContentById(contentId, userId);
        if (content == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "帖子不存在");
        }
        // 消耗1积分（比对话便宜）
        aiTokenService.consumeToken(userId, 1);
        String summary = cozeService.summarize(content.getTitle(), content.getContentText());
        // 审计P1修复: summarize 在 Coze 未配置/上游失败时返回 null——不退费则用户白扣积分
        if (summary == null) {
            aiTokenService.rechargeToken(userId, 1, "refund:" + java.util.UUID.randomUUID());
        }
        return CommonResult.ok(java.util.Map.of(
                "summary", summary != null ? summary : "",
                "available", summary != null));
    }

    @Operation(summary = "二手闲置出售文案生成")
    @GetMapping("/secondhand-copy")
    @RateLimit(key = "user", limit = 10, window = 60, name = "ai-secondhand-copy")
    public CommonResult<?> secondhandCopy(
            @RequestParam String itemName,
            @RequestParam(required = false) String condition,
            @RequestParam(required = false) String notes,
            HttpServletRequest request) {
        // P2-9.8: 发布页 AI 文案 —— Coze 未配置/失败时返回空文案
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        if (itemName == null || itemName.isBlank()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "物品名不能为空");
        }
        aiTokenService.consumeToken(userId, 1);
        String copy = cozeService.generateSecondhandCopy(itemName, condition, notes);
        // 审计P1修复: 文案生成失败（返回 null）时退回预扣积分
        if (copy == null) {
            aiTokenService.rechargeToken(userId, 1, "refund:" + java.util.UUID.randomUUID());
        }
        return CommonResult.ok(java.util.Map.of(
                "copy", copy != null ? copy : "",
                "available", copy != null));
    }

    @Operation(summary = "AI搜索帖子")
    @GetMapping("/search")
    @RateLimit(key = "user", limit = 10, window = 60, name = "ai-search")    public CommonResult<?> aiSearch(
            @RequestParam String text,
            @RequestParam(defaultValue = "0") int searchWay,
            HttpServletRequest request) {
        // 安全修复: userId从JWT获取
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        // SEC-AI-01修复: schoolId从JWT获取，不接受客户端传入，防止跨校数据泄露
        Object jwtSchoolId = request.getAttribute("schoolId");
        int schoolId = RequestAttributes.schoolIdOrZero(jwtSchoolId);

        // 消耗1积分
        aiTokenService.consumeToken(userId, 1);

        // BUG-P1-5修复: AI搜索真正接入语义搜索
        // searchWay: 0=模糊搜索, 1=精确搜索, 2=AI语义搜索
        // 实现策略:
        //   1. searchWay=2 (AI语义搜索): 调用Coze API扩展关键词 → ES搜索
        //   2. searchWay=0/1: 直接ES搜索（降级为MySQL LIKE）
        //   3. ES不可用时: 降级为MySQL LIKE搜索
        List<Content> searchResults;
        String searchMode;

        if (searchWay == 2) {
            // AI语义搜索模式: Coze关键词扩展 + ES搜索
            List<String> expandedKeywords = cozeService.expandSearchKeywords(text);
            log.info("AI搜索: userId={}, original={}, expanded={}, searchWay={}", userId, text, expandedKeywords, searchWay);

            if (esSearchService.isAvailable()) {
                // ES可用: 用扩展后的关键词在ES中搜索
                // 将多个关键词拼接为空格分隔的搜索串，ES multi_match会自动分词匹配
                String esQuery = String.join(" ", expandedKeywords);
                searchResults = esSearchService.search(esQuery, schoolId, 0, 20, -1);
                searchMode = "AI语义搜索(Coze+ES)";
            } else {
                // ES不可用: 降级为MySQL LIKE搜索（用原始关键词）
                var result = contentService.searchContents(1, 20, schoolId, text, -1, userId);
                searchResults = result == null || result.getRecords() == null
                        ? java.util.Collections.emptyList() : result.getRecords();
                searchMode = "AI语义搜索降级(MySQL LIKE, ES不可用)";
            }
        } else {
            // 普通搜索模式: ES优先，降级MySQL LIKE
            if (esSearchService.isAvailable()) {
                searchResults = esSearchService.search(text, schoolId, 0, 20, -1);
                searchMode = "ES搜索";
            } else {
                var result = contentService.searchContents(1, 20, schoolId, text, -1, userId);
                searchResults = result == null || result.getRecords() == null
                        ? java.util.Collections.emptyList() : result.getRecords();
                searchMode = "MySQL LIKE搜索(ES不可用)";
            }
        }

        log.info("AI搜索完成: userId={}, mode={}, resultCount={}", userId, searchMode, searchResults.size());

        Map<String, Object> response = new HashMap<>();
        response.put("contents", searchResults);
        response.put("total", searchResults.size());
        response.put("searchWay", searchWay);
        response.put("searchMode", searchMode);
        // T2.3: AI生成标识 — 搜索结果由AI语义检索产出，追加显式标识字段
        response.put("aiGenerated", true);
        response.put("aiLabel", "内容由 AI 生成");
        return CommonResult.ok(response);
    }

    @Operation(summary = "AI聊天(SSE流式, 可选sessionId启用多轮上下文+会话持久化)")
    @GetMapping(value = "/chat/stream", produces = "text/event-stream")
    @RateLimit(key = "user", limit = 10, window = 60, name = "ai-chat")
    public SseEmitter aiChatStream(
            @RequestParam String message,
            @RequestParam(value = "sessionId", required = false) String sessionId,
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
        // P0-2: 会话归属校验必须在扣积分之前（404/403 时用户不应被扣费）
        boolean hasSession = sessionId != null && !sessionId.isBlank();
        if (hasSession) {
            aiChatSessionService.getOwnedSession(sessionId, userId);
        }

        // 消耗2积分（积分扣减仍按次，与多轮上下文无关）
        aiTokenService.consumeToken(userId, 2);

        SseEmitter emitter = new SseEmitter(60_000L);

        // T2.3: AI生成标识 — SSE流式输出前先发送AI生成标识事件
        try {
            emitter.send(SseEmitter.event().name("ai-label").data(
                    Map.of("aiGenerated", true, "aiLabel", "内容由 AI 生成")));
        } catch (java.io.IOException e) {
            log.warn("发送AI标识事件失败: userId={}", userId);
            emitter.complete();
            return emitter;
        }

        // B2(可观测性审计)修复: SSE 转发为异步执行，wrap 透传当前请求 MDC（traceId/userId），
        // 使 CozeServiceImpl 流式全程日志可按 traceId 追踪
        executor.execute(com.feige.common.utils.MdcTaskDecorator.wrap(() -> {
            cozeService.chatStream(message, userId, hasSession ? sessionId : null, emitter);
        }));

        return emitter;
    }

    // ==================== P0-2: AI 会话持久化 ====================

    @Operation(summary = "AI会话列表(分页, 按最近活跃倒序, 仅本人)")
    @GetMapping("/chat/sessions")
    @RateLimit(key = "user", limit = RateLimit.RELAXED_LIMIT, window = RateLimit.RELAXED_WINDOW, name = "ai-chat-sessions")
    public CommonResult<?> listChatSessions(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            HttpServletRequest request) {
        String userId = requireUserId(request);
        return CommonResult.ok(PageResult.from(aiChatSessionService.pageSessions(userId, page, pageSize)));
    }

    @Operation(summary = "新建AI会话(title可选, 默认'新对话')")
    @PostMapping("/chat/sessions")
    @RateLimit(key = "user", limit = RateLimit.MODERATE_LIMIT, window = RateLimit.MODERATE_WINDOW, name = "ai-chat-session-create")
    public CommonResult<?> createChatSession(
            @RequestBody(required = false) AIChatSessionCreateDTO body,
            HttpServletRequest request) {
        String userId = requireUserId(request);
        // SEC-AI-01同款: schoolId从JWT获取，不接受客户端传入
        int schoolId = RequestAttributes.schoolIdOrZero(request.getAttribute("schoolId"));
        String title = body == null ? null : body.getTitle();
        return CommonResult.ok(aiChatSessionService.createSession(userId, schoolId, title));
    }

    @Operation(summary = "AI会话消息列表(时间正序, 仅本人)")
    @GetMapping("/chat/sessions/{id}/messages")
    @RateLimit(key = "user", limit = RateLimit.RELAXED_LIMIT, window = RateLimit.RELAXED_WINDOW, name = "ai-chat-messages")
    public CommonResult<?> listChatMessages(@PathVariable("id") String id, HttpServletRequest request) {
        String userId = requireUserId(request);
        return CommonResult.ok(aiChatSessionService.listMessages(id, userId));
    }

    @Operation(summary = "删除AI会话(软删, 仅本人)")
    @DeleteMapping("/chat/sessions/{id}")
    @RateLimit(key = "user", limit = RateLimit.MODERATE_LIMIT, window = RateLimit.MODERATE_WINDOW, name = "ai-chat-session-delete")
    public CommonResult<?> deleteChatSession(@PathVariable("id") String id, HttpServletRequest request) {
        String userId = requireUserId(request);
        aiChatSessionService.deleteSession(id, userId);
        return CommonResult.ok(Map.of("deleted", true));
    }

    /** userId 从 JWT 获取（所有会话接口共用），缺失即 401 */
    private String requireUserId(HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        return userId;
    }

    @Operation(summary = "AI Agent (WebSocket端点说明)")
    @GetMapping("/agent/info")
    public CommonResult<?> aiAgentInfo() {
        // 返回 Agent WebSocket 端点配置 (BUG-002 已修复)
        Map<String, Object> info = new HashMap<>();
        info.put("endpoint", "/ws/ai-agent");
        info.put("protocol", "STOMP");
        info.put("description", "AI Agent WebSocket端点，用于实时AI对话");
        info.put("status", cozeService != null ? "已接入Coze API" : "未配置");
        info.put("config", Map.of(
                "chatEndpoint", "/v1/ai/chat/stream",
                "searchEndpoint", "/v1/ai/search",
                "tokenEndpoint", "/v1/ai/token",
                "maxMessageLength", 2000,
                "timeout", "60s"
        ));
        // T2.3: AI生成标识 — Agent信息也追加AI生成标识
        info.put("aiGenerated", true);
        info.put("aiLabel", "内容由 AI 生成");
        return CommonResult.ok(info);
    }
}
