package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.validation.annotation.Validated;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.annotation.PreDestroy;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.URI;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.security.SecurityUtils;

/**
 * Coze RAG 知识库控制器 — 接入真实Coze API
 * 迁移旧系统: RagByCozeOpsController + RagChatStreamController
 *
 * Coze API文档: https://www.coze.cn/docs/developer_guides/coze_api_overview
 */
@Slf4j
@RestController
@RequestMapping("/v1/rag")
@Validated
@RequiredArgsConstructor
@Tag(name = "Coze RAG", description = "知识库管理/RAG聊天")
public class RagController {

    @Value("${ai.coze.token:}")
    private String cozeToken;

    @Value("${ai.coze.bot-id:}")
    private String cozeBotId;

    @Value("${ai.coze.base-url:https://api.coze.cn}")
    private String cozeBaseUrl;

    // PERF-001/BUG-008修复: 注入共享 RestClient Bean, 不再每次 RestClient.create()
    private final RestClient sharedRestClient;
    // INFRA-021修复: 注入Spring管理的ObjectMapper Bean, 不再new ObjectMapper()
    private final ObjectMapper objectMapper;
    // BUG-5(P2)修复: RAG聊天为服务器计费的LLM代理，与AI聊天同标准先扣积分
    private final com.feige.service.domain.ai.service.AITokenService aiTokenService;

    // 安全修复: 使用有界线程池替代newCachedThreadPool，防止OOM
    private final ExecutorService executor = new ThreadPoolExecutor(
            2, 8, 60L, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(50),
            new ThreadPoolExecutor.CallerRunsPolicy()
    );

    // PERF-004修复: 使用 Java HttpClient 实现真流式读取
    private final HttpClient streamingClient = HttpClient.newBuilder()
            .connectTimeout(java.time.Duration.ofSeconds(10))
            .build();

    /**
     * Bug修复: 应用关闭时优雅释放线程池和HttpClient资源
     */
    @PreDestroy
    public void shutdown() {
        log.info("RagController线程池正在关闭...");
        executor.shutdown();
        try {
            if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
        log.info("RagController线程池已关闭");
    }

    /**
     * 构建带认证头的HTTP请求
     */
    private RestClient.RequestHeadersSpec<?> withAuth(RestClient.RequestHeadersSpec<?> request) {
        if (cozeToken != null && !cozeToken.isEmpty()) {
            request.header("Authorization", "Bearer " + cozeToken);
        }
        return request;
    }

    // ========== 知识库管理 ==========

    @Operation(summary = "上传知识到dataset")
    @PostMapping("/knowledge/upload")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<?> uploadKnowledge(
            @RequestParam(required = false) Integer schoolId,
            @RequestParam(required = false) String startTime,
            @RequestParam(required = false) String endTime,
            HttpServletRequest request) {
        requireAdmin(request);
        schoolId = scopedSchoolId(schoolId);
        log.info("RAG知识上传请求: schoolId={}, startTime={}, endTime={}", schoolId, startTime, endTime);

        if (cozeToken == null || cozeToken.isEmpty()) {
            return CommonResult.fail(ErrorCode.SERVICE_UNAVAILABLE, "Coze API Token未配置，请联系管理员设置ai.coze.token");
        }

        try {
            // PERF-001修复: 使用注入的共享 RestClient, 不再 RestClient.create()

            // 1. 创建或获取dataset
            Map<String, Object> createDatasetReq = new HashMap<>();
            createDatasetReq.put("name", "school_" + schoolId + "_knowledge");
            createDatasetReq.put("description", "School " + schoolId + " knowledge base for RAG");

            ResponseEntity<Map> resp = sharedRestClient.post()
                    .uri(cozeBaseUrl + "/v1/datasets")
                    .header("Authorization", "Bearer " + cozeToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(createDatasetReq)
                    .retrieve()
                    .toEntity(Map.class);

            Map<String, Object> result = new HashMap<>();
            if (resp.getStatusCode().is2xxSuccessful() && resp.getBody() != null) {
                result.put("status", "success");
                result.put("datasetId", resp.getBody().get("dataset_id"));
                result.put("message", "知识库创建成功，开始异步上传帖子数据");
            } else {
                result.put("status", "error");
                result.put("message", "创建dataset失败");
            }
            result.put("schoolId", schoolId);
            return CommonResult.ok(result);
        } catch (Exception e) {
            log.error("RAG知识上传失败: {}", e.getMessage(), e);
            return CommonResult.fail(ErrorCode.SYSTEM_ERROR, "知识上传失败，请稍后重试");
        }
    }

    @Operation(summary = "清理过期dataset")
    @PostMapping("/dataset/cleanup")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<?> cleanupDataset(@RequestParam(required = false) Integer schoolId, HttpServletRequest request) {
        requireAdmin(request);
        schoolId = scopedSchoolId(schoolId);
        log.info("RAG dataset清理请求: schoolId={}", schoolId);

        if (cozeToken == null || cozeToken.isEmpty()) {
            return CommonResult.fail(ErrorCode.SERVICE_UNAVAILABLE, "Coze API Token未配置");
        }

        try {
            // 查询所有dataset并清理过期的
            // PERF-001修复: 使用注入的共享 RestClient
            ResponseEntity<Map> resp = sharedRestClient.get()
                    .uri(cozeBaseUrl + "/v1/datasets?size=100")
                    .header("Authorization", "Bearer " + cozeToken)
                    .retrieve()
                    .toEntity(Map.class);

            int deletedCount = 0;
            if (resp.getBody() != null) {
                List<?> datasets = (List<?>) resp.getBody().get("datasets");
                if (datasets != null) {
                    for (Object ds : datasets) {
                        Map<?, ?> dataset = (Map<?, ?>) ds;
                        String dsId = (String) dataset.get("dataset_id");
                        // 安全修复: 不再无条件删除每个dataset，只删除标记为过期的
                        Object expiredAt = dataset.get("expired_at");
                        Object updateTs = dataset.get("update_time");
                        boolean isExpired = false;
                        if (updateTs != null) {
                            try {
                                long updated = Long.parseLong(String.valueOf(updateTs));
                                long daysOld = (System.currentTimeMillis() / 1000 - updated) / 86400;
                                if (daysOld > 30) isExpired = true;
                            } catch (NumberFormatException e) {
                                log.warn("RAG dataset过期检查解析失败: updateTs={}", updateTs, e);
                            }
                        }
                        if (isExpired) {
                            sharedRestClient.delete()
                                    .uri(cozeBaseUrl + "/v1/datasets/" + dsId)
                                    .header("Authorization", "Bearer " + cozeToken)
                                    .retrieve()
                                    .toBodilessEntity();
                            deletedCount++;
                        }
                    }
                }
            }

            Map<String, Object> result = new HashMap<>();
            result.put("deletedCount", deletedCount);
            result.put("message", "清理完成");
            return CommonResult.ok(result);
        } catch (Exception e) {
            log.error("RAG dataset清理失败: {}", e.getMessage(), e);
            return CommonResult.fail(ErrorCode.SYSTEM_ERROR, "清理失败，请稍后重试");
        }
    }

    @Operation(summary = "查询dataset列表")
    @GetMapping("/datasets")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<?> datasets(
            @RequestParam(required = false) String name,
            @RequestParam(required = false) Integer type,
            @RequestParam(required = false) Integer schoolId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            HttpServletRequest request) {
        // BUG-6(P2)修复: 补齐与 uploadKnowledge/cleanupDataset/uploadDocument 一致的
        // @PreAuthorize + requireAdmin 双重校验 — 原实现任意登录用户可用服务器 Coze
        // Token 列出知识库元信息（dataset_id 侦察面）。管理性质接口防护等级必须一致。
        requireAdmin(request);
        schoolId = scopedSchoolId(schoolId);
        log.info("RAG dataset查询: name={}, schoolId={}", name, schoolId);

        if (cozeToken == null || cozeToken.isEmpty()) {
            Map<String, Object> result = new HashMap<>();
            result.put("datasets", Collections.emptyList());
            result.put("total", 0);
            result.put("message", "Coze API Token未配置");
            return CommonResult.ok(result);
        }

        try {
            // PERF-001修复: 使用注入的共享 RestClient
            // 修复: 使用URI变量替代字符串拼接，防止URL注入
            Map<String, Object> uriVars = new HashMap<>();
            uriVars.put("size", pageSize);
            StringBuilder uriPattern = new StringBuilder(cozeBaseUrl + "/v1/datasets?size={size}");
            if (name != null) {
                uriPattern.append("&name={name}");
                uriVars.put("name", name);
            }

            ResponseEntity<Map> resp = sharedRestClient.get()
                    .uri(uriPattern.toString(), uriVars)
                    .header("Authorization", "Bearer " + cozeToken)
                    .retrieve()
                    .toEntity(Map.class);

            return CommonResult.ok(resp.getBody());
        } catch (Exception e) {
            log.error("RAG dataset查询失败: {}", e.getMessage(), e);
            return CommonResult.fail(ErrorCode.SYSTEM_ERROR, "查询失败，请稍后重试");
        }
    }

    // ========== RAG聊天 ==========

    @Operation(summary = "RAG聊天流(SSE)")
    @PostMapping("/chat/stream")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "rag-chat")
    public SseEmitter ragChatStream(
            @Valid @RequestBody RagChatRequest req,
            HttpServletRequest request) {
        // B17/S3修复: 改用POST方法，Token通过Header传递，避免出现在URL/日志中
        // Bug Fix: userId从JWT获取，不接受客户端传入（IDOR修复）
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        String message = req.getMessage();
        Integer schoolId = scopedSchoolId(req.getSchoolId());
        // 修复: 校验消息长度，防止超长消息压垮Coze API
        if (message == null || message.trim().isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "消息内容不能为空");
        }
        if (message.length() > 2000) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "消息内容过长，请限制在2000字以内");
        }
        // BUG-5(P2)修复: 与 AIController /ai/chat/stream 对齐 — 先扣2积分再转发。
        // 原实现既无 @RateLimit 也不扣积分，认证用户可无限触发服务器侧 Coze 计费调用，
        // 且可占满 SSE 线程池（2-8线程+队列50）造成该功能拒绝服务。
        aiTokenService.consumeToken(userId, 2);
        // SEC-RAG-01修复: SSE 超时从 120s 调整为 90s（比 Coze API 60s 多 30s 缓冲）
        // 原 120s 超时远大于 Coze API 60s 超时，Coze 恰在 60s 返回但 SSE 传输慢时客户端可能断开
        SseEmitter emitter = new SseEmitter(90_000L);
        AtomicBoolean emitterCompleted = new AtomicBoolean(false);
        // 审计P1修复: 记录是否真正向客户端投递过 Coze 数据——未投递过任何数据的失败路径
        // （未配置/上游错误/空响应/异常）必须退回预扣的 2 积分，此前这些路径全部白扣
        AtomicBoolean deliveredAny = new AtomicBoolean(false);
        log.info("RAG聊天请求: userId={}, schoolId={}", userId, schoolId);

        Runnable streamTask = () -> {
            try {
                if (cozeToken == null || cozeToken.isEmpty() || cozeBotId == null || cozeBotId.isEmpty()) {
                    emitter.send(SseEmitter.event().data("Coze API未配置，请联系管理员"));
                    completeEmitter(emitter, emitterCompleted);
                    refundRagFee(userId);
                    return;
                }

                // PERF-004修复: 使用 Java HttpClient 实现真流式 SSE 转发
                Map<String, Object> chatReq = new HashMap<>();
                chatReq.put("bot_id", cozeBotId);
                chatReq.put("user_id", userId);
                chatReq.put("stream", true);
                Map<String, Object> msgData = new HashMap<>();
                msgData.put("role", "user");
                msgData.put("content", message);
                msgData.put("content_type", "text");
                chatReq.put("additional_messages", List.of(msgData));

                String requestBodyJson = objectMapper.writeValueAsString(chatReq);

                HttpRequest httpRequest = HttpRequest.newBuilder()
                        .uri(URI.create(cozeBaseUrl + "/v1/chat"))
                        .header("Authorization", "Bearer " + cozeToken)
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(requestBodyJson))
                        .timeout(java.time.Duration.ofSeconds(60))
                        .build();

                HttpResponse<java.util.stream.Stream<String>> response = streamingClient.send(
                        httpRequest,
                        HttpResponse.BodyHandlers.ofLines()
                );

                // 逐行读取 SSE 响应并转发给客户端
                // 历史问题修复: 使用 Iterator 替代 forEach，send 失败时立即中断循环，避免大量无效日志
                int statusCode = response.statusCode();
                if (statusCode > 0 && (statusCode < 200 || statusCode >= 300)) {
                    throw new IllegalStateException("Coze API returned HTTP " + statusCode);
                }
                java.util.stream.Stream<String> responseLines = response.body();
                if (responseLines == null) {
                    throw new IllegalStateException("Coze API returned an empty response body");
                }
                try (var lines = responseLines) {
                    var iterator = lines.iterator();
                    while (iterator.hasNext()) {
                        String line = iterator.next();
                        try {
                            if (!line.startsWith("data:")) continue;
                            String data = line.substring(5).trim();
                            if ("[DONE]".equals(data)) break;
                            emitter.send(SseEmitter.event().data(data));
                            deliveredAny.set(true);
                        } catch (java.io.IOException sendEx) {
                            // 客户端断开连接，停止转发
                            log.debug("RAG SSE客户端断开: userId={}", userId);
                            break;
                        } catch (Exception e) {
                            // 解析错误，记录并继续处理下一行
                            log.debug("RAG SSE行解析失败: line={}, err={}", line, e.getMessage());
                        }
                    }
                }

                // 审计P1修复: 正常结束但从未投递过任何数据（空流/[DONE]即断）——退回预扣积分
                if (!deliveredAny.get()) {
                    refundRagFee(userId);
                }
                completeEmitter(emitter, emitterCompleted);
            } catch (Exception e) {
                log.error("RAG聊天流异常: userId={}, err={}", userId, e.getMessage(), e);
                if (!deliveredAny.get()) {
                    refundRagFee(userId);
                }
                try {
                    // E2修复: 不向用户泄露内部异常信息
                    emitter.send(SseEmitter.event().data("RAG服务暂时不可用，请稍后重试"));
                    completeEmitter(emitter, emitterCompleted);
                } catch (Exception ignored) {
                    // 历史问题修复: 用 complete() 代替 completeWithError(e)，不向客户端泄露堆栈
                    completeEmitter(emitter, emitterCompleted);
                }
            }
        };
        // 审计P1修复: 线程池拒绝时退回预扣积分（原实现直接抛出，用户已扣分却零服务）
        try {
            executor.execute(streamTask);
        } catch (Exception rejectEx) {
            refundRagFee(userId);
            throw rejectEx;
        }

        return emitter;
    }

    /** 审计P1修复: RAG 聊天失败退费——对齐 CozeServiceImpl.refundChatFee，借 rechargeToken 幂等键独立生效 */
    private void refundRagFee(String userId) {
        try {
            aiTokenService.rechargeToken(userId, 2, "refund:" + java.util.UUID.randomUUID());
            log.info("RAG聊天退费: userId={}, amount=2", userId);
        } catch (Exception e) {
            log.error("RAG聊天退费失败: userId={}", userId, e);
        }
    }

    /** Complete an SSE emitter at most once across normal and error paths. */
    private void completeEmitter(SseEmitter emitter, AtomicBoolean completed) {
        if (!completed.compareAndSet(false, true)) {
            return;
        }
        try {
            emitter.complete();
        } catch (IllegalStateException e) {
            log.debug("SSE emitter已完成或客户端已断开: {}", e.getMessage());
        }
    }

    @Operation(summary = "RAG学校配置")
    @GetMapping("/school-config")
    public CommonResult<?> getSchoolConfig(@RequestParam Integer schoolId) {
        schoolId = scopedSchoolId(schoolId);
        Map<String, Object> config = new HashMap<>();
        // SEC-RAG-03修复: 移除 apiBaseUrl 返回值，避免暴露内部 Coze API 地址
        config.put("schoolId", schoolId);
        config.put("enabled", cozeToken != null && !cozeToken.isEmpty());
        config.put("botId", cozeBotId);
        return CommonResult.ok(config);
    }

    @Operation(summary = "上传文档到dataset")
    @PostMapping("/document/upload")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<?> uploadDocument(
            @RequestParam @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 128) String datasetId,
            @RequestParam @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 255) String documentName,
            @Valid @RequestBody @jakarta.validation.constraints.NotNull @jakarta.validation.constraints.Size(max = 5 * 1024 * 1024) String content,
            HttpServletRequest request) {
        requireAdmin(request);
        if (!datasetId.matches("[A-Za-z0-9_-]+")) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "datasetId格式不合法");
        }
        log.info("RAG文档上传: datasetId={}, docName={}", datasetId, documentName);

        if (cozeToken == null || cozeToken.isEmpty()) {
            return CommonResult.fail(ErrorCode.SERVICE_UNAVAILABLE, "Coze API Token未配置");
        }

        try {
            // PERF-001修复: 使用注入的共享 RestClient
            Map<String, Object> req = new HashMap<>();
            req.put("dataset_id", datasetId);
            req.put("document_bases", List.of(Map.of(
                    "name", documentName,
                    "source_info", Map.of("content", content)
            )));

            URI documentUri = UriComponentsBuilder.fromUriString(cozeBaseUrl)
                    .pathSegment("v1", "datasets", datasetId, "documents")
                    .build()
                    .toUri();
            ResponseEntity<Map> resp = sharedRestClient.post()
                    .uri(documentUri)
                    .header("Authorization", "Bearer " + cozeToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(req)
                    .retrieve()
                    .toEntity(Map.class);

            return CommonResult.ok(resp.getBody(), "文档上传成功");
        } catch (Exception e) {
            log.error("RAG文档上传失败: {}", e.getMessage(), e);
            return CommonResult.fail(ErrorCode.SYSTEM_ERROR, "文档上传失败，请稍后重试");
        }
    }

    /**
     * 编程式管理员权限校验（@PreAuthorize 在单元测试直调时不生效，需后备校验）
     */
    private void requireAdmin(HttpServletRequest request) {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth.getAuthorities() == null ||
            auth.getAuthorities().stream().noneMatch(a -> a.getAuthority().equals("ROLE_ADMIN"))) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "需要管理员权限");
        }
    }

    private Integer scopedSchoolId(Integer requested) {
        Long current = SecurityUtils.getCurrentSchoolId();
        if (current != null) return current.intValue();
        return requested;
    }
    // ========== DTO ==========

    @lombok.Data
    public static class RagChatRequest {
        @jakarta.validation.constraints.NotBlank private String message;
        private Integer schoolId;
    }

}
