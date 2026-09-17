package com.feige.service.domain.ai.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.ai.entity.AIChatMessage;
import com.feige.service.domain.ai.service.AIChatSessionService;
import com.feige.service.domain.ai.service.AITokenService;
import com.feige.service.domain.ai.service.CozeService;
import lombok.extern.slf4j.Slf4j;
import okhttp3.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Coze API集成实现
 * 
 * 使用Coze对话API: POST https://api.coze.cn/v3/chat
 * 文档: https://www.coze.cn/docs/developer_guides/coze_api_overview
 *
 * 降级策略: 当token或botId未配置时，返回友好提示
 */
@Slf4j
@Service
public class CozeServiceImpl implements CozeService {

    @Value("${ai.coze.token:}")
    private String cozeToken;

    @Value("${ai.coze.bot-id:}")
    private String botId;

    @Value("${ai.coze.api-url:https://api.coze.cn/v3/chat}")
    private String apiUrl;

    // INFRA-058修复: 注入共享 OkHttpClient Bean, 不再new OkHttpClient.Builder()
    private final OkHttpClient httpClient;
    // INFRA-058修复: 注入Spring管理的 ObjectMapper Bean, 不再new ObjectMapper()
    private final ObjectMapper objectMapper;

    @Autowired
    private StringRedisTemplate redisTemplate;

    // BUG-4 修复: 退还积分用。金额必须与 AIController.aiChatStream 中的扣费金额(2)保持一致
    private static final int CHAT_CONSUME_AMOUNT = 2;

    // P0-2: 流式完成后异步落库会话消息（失败不影响聊天响应）
    @Autowired
    private AIChatSessionService aiChatSessionService;

    @Autowired
    private AITokenService aiTokenService;

    @Autowired
    public CozeServiceImpl(OkHttpClient httpClient, ObjectMapper objectMapper) {
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
    }

    @Override
    public void chatStream(String message, String userId, String sessionId, SseEmitter emitter) {
        // SVC-AI-03修复: 防御性校验 userId 是否有效
        if (userId == null || userId.isEmpty()) {
            sendFallbackResponse(emitter, "用户身份验证失败，请重新登录");
            return;
        }
        // Bug #218: 消息长度限制，防止超长输入消耗API额度和资源
        if (message == null || message.trim().isEmpty()) {
            // BUG-4 修复: 本次请求未提供AI服务，退还已扣积分
            refundChatFee(userId);
            sendFallbackResponse(emitter, "请输入有效内容");
            return;
        }
        if (message.length() > 2000) {
            // BUG-4 修复: 本次请求未提供AI服务，退还已扣积分
            refundChatFee(userId);
            sendFallbackResponse(emitter, "消息内容过长，请限制在2000字以内");
            return;
        }
        // Bug #219: 频率限制，每个用户30秒内只能发送1次AI对话
        String rateLimitKey = "ai:coze:rate:" + userId;
        Boolean allowed = redisTemplate.opsForValue().setIfAbsent(rateLimitKey, "1", Duration.ofSeconds(30));
        if (Boolean.FALSE.equals(allowed)) {
            // BUG-4 修复: 限流拒绝前已扣积分，退还避免用户资损
            refundChatFee(userId);
            sendFallbackResponse(emitter, "请求过于频繁，请稍后再试");
            return;
        }
        // 降级检查
        if (cozeToken == null || cozeToken.isEmpty() || botId == null || botId.isEmpty()) {
            // BUG-4 修复: AI未配置降级分支同样不提供服务，退还已扣积分
            refundChatFee(userId);
            sendFallbackResponse(emitter, message);
            return;
        }

        // P0-1 多轮上下文: 读取本地会话最近 N 条历史消息组装上下文。
        // 归属校验失败（越权/会话已删）直接拒绝并退费; 其他读取异常降级为无历史（不阻断聊天）。
        List<Map<String, Object>> contextMessages = new java.util.ArrayList<>();
        if (sessionId != null && !sessionId.isBlank()) {
            try {
                List<AIChatMessage> history = aiChatSessionService.getRecentMessages(
                        sessionId, userId, AIChatSessionService.HISTORY_CONTEXT_MESSAGES);
                for (AIChatMessage msg : history) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("role", msg.getRole());
                    m.put("content", msg.getContent());
                    m.put("content_type", "text");
                    contextMessages.add(m);
                }
            } catch (BusinessException e) {
                // 越权访问他人会话/会话不存在: 拒绝服务并退费
                log.warn("AI会话历史读取被拒绝: userId={}, sessionId={}, code={}", userId, sessionId, e.getCode());
                refundChatFee(userId);
                sendFallbackResponse(emitter, "会话不存在或无权访问");
                return;
            } catch (Exception e) {
                log.warn("AI会话历史读取失败，降级为无历史: sessionId={}, err={}", sessionId, e.getMessage());
            }
        }

        // BUG-4 修复: 记录是否已向用户转发过任何AI内容，用于异常时判断是否退费
        boolean contentDelivered = false;
        // P0-2: 累积完整回复与当轮token数，流式完成后异步落库
        StringBuilder answerBuilder = new StringBuilder();
        int[] usageTokens = {0};
        try {
            // 1. 构建Coze对话请求
            Map<String, Object> messageObj = new LinkedHashMap<>();
            messageObj.put("role", "user");
            messageObj.put("content", message);
            messageObj.put("content_type", "text");
            // 历史在前，当前消息在最后（Coze v3 additional_messages 按时序解释）
            contextMessages.add(messageObj);

            Map<String, Object> requestBody = new LinkedHashMap<>();
            requestBody.put("bot_id", botId);
            requestBody.put("user_id", userId);
            requestBody.put("stream", true);
            requestBody.put("auto_save_history", true);
            requestBody.put("additional_messages", contextMessages);

            String json = objectMapper.writeValueAsString(requestBody);

            Request request = new Request.Builder()
                    .url(apiUrl)
                    .header("Authorization", "Bearer " + cozeToken)
                    .header("Content-Type", "application/json")
                    .post(RequestBody.create(json, MediaType.parse("application/json")))
                    .build();

            // 2. 流式读取响应
            try (Response response = httpClient.newCall(request).execute()) {
                if (!response.isSuccessful()) {
                    log.error("Coze API错误: code={}", response.code());
                    // BUG-4 修复: 上游错误未提供任何AI内容，退还已扣积分
                    refundChatFee(userId);
                    emitter.send(SseEmitter.event().data("AI服务暂时不可用，请稍后再试"));
                    emitter.complete();
                    return;
                }

                // S14修复: BufferedReader 嵌套在 try-with-resources 中，确保资源释放
                if (response.body() != null) {
                    // BUG-2 修复: Coze v3 SSE 事件名位于 event: 行（而非 data JSON 内的 event 字段），
                    // 增量文本位于 data JSON 顶层 content 字段
                    try (BufferedReader reader = new BufferedReader(
                            new InputStreamReader(response.body().byteStream(), StandardCharsets.UTF_8))) {
                        String line;
                        String currentEvent = "";
                        while ((line = reader.readLine()) != null) {
                            if (line.startsWith("event:")) {
                                currentEvent = line.substring(6).trim();
                                continue;
                            }
                            if (!line.startsWith("data:")) {
                                continue;
                            }
                            String data = line.substring(5).trim();
                            if ("[DONE]".equals(data)) break;

                            try {
                                JsonNode node = objectMapper.readTree(data);
                                if ("conversation.message.delta".equals(currentEvent)
                                        && "answer".equals(node.path("type").asText("answer"))) {
                                    String delta = node.path("content").asText("");
                                    if (!delta.isEmpty()) {
                                        emitter.send(SseEmitter.event().data(delta));
                                        answerBuilder.append(delta);
                                        contentDelivered = true;
                                    }
                                } else if ("conversation.chat.completed".equals(currentEvent)) {
                                    // P0-2: 当轮 token 用量（缺失时按0落库）
                                    usageTokens[0] = node.path("usage").path("token_count").asInt(0);
                                }
                            } catch (Exception e) {
                                // B3(可观测性审计)修复: 解析错误不再静默 — AI 回复/usage 可能静默丢失且无现场。
                                // 只记事件名与数据长度，不落 data 原文（对话内容不进日志）
                                log.warn("Coze SSE行解析失败(已跳过该行): event={}, dataLen={}, err={}",
                                        currentEvent, data == null ? 0 : data.length(), e.getMessage(), e);
                            }
                        }
                    }
                }
            }

            emitter.complete();
            log.info("Coze对话完成: userId={}, sessionId={}, answerLength={}, tokens={}",
                    userId, sessionId, answerBuilder.length(), usageTokens[0]);

            // P0-2: 会话持久化 — 异步落库 user/assistant 两条消息 + 标题生成 + 截断。
            // 仅在 Coze 真正完成服务后落库（降级/异常分支不产生假历史）;
            // 落库失败仅记日志，不影响已完成的聊天响应。
            if (sessionId != null && !sessionId.isBlank()) {
                aiChatSessionService.recordExchangeAsync(
                        sessionId, userId, message, answerBuilder.toString(), usageTokens[0]);
            }

        } catch (Exception e) {
            log.error("Coze对话异常: userId={}, err={}", userId, e.getMessage(), e);
            // BUG-4 修复: 异常发生时尚未转发任何AI内容，视为未提供服务，退还已扣积分
            if (!contentDelivered) {
                refundChatFee(userId);
            }
            try {
                emitter.send(SseEmitter.event().data("AI对话出现异常，请稍后再试"));
            } catch (Exception sendEx) {
                log.warn("Coze SSE发送异常消息失败: userId={}", userId, sendEx);
            }
            // S5修复: 不向客户端泄露堆栈，用 complete() 代替 completeWithError(e)
            emitter.complete();
        }
    }

    /**
     * BUG-4 修复: 退还本次AI对话已扣除的积分。
     * <p>
     * AIController.aiChatStream 在调用本服务前已无条件扣除 {@link #CHAT_CONSUME_AMOUNT} 积分，
     * web 层不在本模块可修改范围内，故在"未提供任何AI服务即返回"的分支
     * （校验失败/限流拒绝/AI未配置降级/上游错误/流开始前异常）内退还积分，避免用户资损。
     * orderNum 使用随机 UUID，配合 rechargeToken 的 orderNum 幂等，每次退费独立生效。
     */
    private void refundChatFee(String userId) {
        try {
            aiTokenService.rechargeToken(userId, CHAT_CONSUME_AMOUNT, "refund:" + java.util.UUID.randomUUID());
            log.info("AI对话退费: userId={}, amount={}", userId, CHAT_CONSUME_AMOUNT);
        } catch (Exception e) {
            log.error("AI对话退费失败: userId={}", userId, e);
        }
    }

    /**
     * BUG-P1-5: 语义搜索关键词扩展
     * <p>
     * 将用户关键词作为prompt发送给Coze API，获取语义相关的扩展关键词。
     * 使用非流式API调用，获取完整响应后解析关键词列表。
     * <p>
     * 降级策略:
     * 1. Coze未配置 → 返回原始关键词
     * 2. Coze API调用失败 → 返回原始关键词
     * 3. 响应解析失败 → 返回原始关键词
     *
     * @param keyword 用户输入的搜索关键词
     * @return 语义扩展后的关键词列表（至少包含原始关键词）
     */
    @Override
    public List<String> expandSearchKeywords(String keyword) {
        if (keyword == null || keyword.trim().isEmpty()) {
            return List.of();
        }
        String trimmedKeyword = keyword.trim();

        // 降级检查: Coze未配置
        if (cozeToken == null || cozeToken.isEmpty() || botId == null || botId.isEmpty()) {
            log.debug("Coze未配置，语义搜索降级为原始关键词: {}", trimmedKeyword);
            return List.of(trimmedKeyword);
        }

        try {
            // 构建Coze非流式对话请求 — 让AI扩展搜索关键词
            // BUG-9 修复: objectMapper.writeValueAsString 已对字符串做完整 JSON 转义，
            // 此处直接拼接原始关键词，避免手工转义+Jackson序列化造成双重转义
            Map<String, Object> messageObj = new LinkedHashMap<>();
            messageObj.put("role", "user");
            // 精心设计的prompt: 要求AI返回JSON格式的关键词列表
            messageObj.put("content", "你是一个校园论坛搜索助手。用户想搜索以下内容: \"" + trimmedKeyword +
                    "\"。请基于校园场景，给出5-10个语义相关的搜索关键词（包括原始词），用逗号分隔，不要有其他内容。例如: 考研 → 考研,研究生,复习,备考,初试,复试");
            messageObj.put("content_type", "text");

            Map<String, Object> requestBody = new LinkedHashMap<>();
            requestBody.put("bot_id", botId);
            requestBody.put("user_id", "search_system");
            requestBody.put("stream", false);
            requestBody.put("auto_save_history", false);
            requestBody.put("additional_messages", List.of(messageObj));

            String json = objectMapper.writeValueAsString(requestBody);

            Request request = new Request.Builder()
                    .url(apiUrl)
                    .header("Authorization", "Bearer " + cozeToken)
                    .header("Content-Type", "application/json")
                    .post(RequestBody.create(json, MediaType.parse("application/json")))
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                if (!response.isSuccessful() || response.body() == null) {
                    log.warn("Coze语义搜索API错误: code={}", response.code());
                    return List.of(trimmedKeyword);
                }

                String responseBody = response.body().string();
                JsonNode root = objectMapper.readTree(responseBody);

                // Coze v3 API响应格式: data.content 包含AI回复内容
                // 兼容多种响应格式
                String content = extractCozeResponseContent(root);
                if (content == null || content.isEmpty()) {
                    log.warn("Coze语义搜索响应内容为空");
                    return List.of(trimmedKeyword);
                }

                // 解析逗号分隔的关键词列表
                List<String> keywords = new java.util.ArrayList<>();
                keywords.add(trimmedKeyword); // 始终包含原始关键词
                for (String part : content.split("[,，\\n]")) {
                    String k = part.trim();
                    // 过滤空串、过长关键词（防注入）、重复关键词
                    if (!k.isEmpty() && k.length() <= 50 && !keywords.contains(k)) {
                        keywords.add(k);
                    }
                }

                // 限制最多10个关键词
                if (keywords.size() > 10) {
                    keywords = keywords.subList(0, 10);
                }

                log.info("Coze语义搜索关键词扩展: original={}, expanded={}", trimmedKeyword, keywords);
                return keywords;
            }
        } catch (Exception e) {
            log.warn("Coze语义搜索异常，降级为原始关键词: keyword={}, err={}", trimmedKeyword, e.getMessage());
            return List.of(trimmedKeyword);
        }
    }

    @Override
    public String summarize(String title, String content) {
        // P2-6: 长帖 AI 摘要 — 非流式调用，失败返回 null 由调用方降级
        if (cozeToken == null || cozeToken.isEmpty() || botId == null || botId.isEmpty()) {
            log.debug("Coze未配置，AI摘要不可用");
            return null;
        }
        String safeTitle = title == null ? "" : title.trim();
        String safeContent = content == null ? "" : content.trim();
        if (safeContent.length() > 3000) {
            safeContent = safeContent.substring(0, 3000);
        }
        if (safeContent.isEmpty()) {
            return null;
        }
        try {
            Map<String, Object> messageObj = new LinkedHashMap<>();
            messageObj.put("role", "user");
            messageObj.put("content", "请用不超过100字总结以下校园帖子，突出关键信息，客观中性，不要评论或建议。\n标题: "
                    + safeTitle + "\n正文: " + safeContent);
            messageObj.put("content_type", "text");

            Map<String, Object> requestBody = new LinkedHashMap<>();
            requestBody.put("bot_id", botId);
            requestBody.put("user_id", "summary_system");
            requestBody.put("stream", false);
            requestBody.put("auto_save_history", false);
            requestBody.put("additional_messages", List.of(messageObj));

            String json = objectMapper.writeValueAsString(requestBody);
            Request request = new Request.Builder()
                    .url(apiUrl)
                    .header("Authorization", "Bearer " + cozeToken)
                    .header("Content-Type", "application/json")
                    .post(RequestBody.create(json, MediaType.parse("application/json")))
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                if (!response.isSuccessful() || response.body() == null) {
                    log.warn("Coze摘要API错误: code={}", response.code());
                    return null;
                }
                String responseBody = response.body().string();
                JsonNode root = objectMapper.readTree(responseBody);
                String result = extractCozeResponseContent(root);
                if (result != null && result.length() > 500) {
                    result = result.substring(0, 500);
                }
                return result;
            }
        } catch (Exception e) {
            log.warn("Coze摘要异常: {}", e.getMessage());
            return null;
        }
    }

    /**
     * P2-9.8: 二手闲置出售文案生成（非流式，复用摘要调用管线）
     */
    @Override
    public String generateSecondhandCopy(String itemName, String condition, String notes) {
        if (cozeToken == null || cozeToken.isEmpty() || botId == null || botId.isEmpty()) {
            log.debug("Coze未配置，AI文案不可用");
            return null;
        }
        String safeName = itemName == null ? "" : itemName.trim();
        String safeNotes = notes == null ? "" : notes.trim();
        if (safeNotes.length() > 500) {
            safeNotes = safeNotes.substring(0, 500);
        }
        if (safeName.isEmpty()) {
            return null;
        }
        try {
            Map<String, Object> messageObj = new LinkedHashMap<>();
            messageObj.put("role", "user");
            String prompt = "你是校园二手交易助手。请为以下闲置物品生成一段出售文案（80字以内）：语气亲切真实、"
                    + "突出物品亮点与适用场景、不要夸大、不要出现价格和联系方式。\n"
                    + "物品名: " + safeName + "\n成色: " + (condition == null ? "未知" : condition)
                    + (safeNotes.isEmpty() ? "" : "\n补充: " + safeNotes);
            messageObj.put("content", prompt);
            messageObj.put("content_type", "text");

            Map<String, Object> requestBody = new LinkedHashMap<>();
            requestBody.put("bot_id", botId);
            requestBody.put("user_id", "secondhand_copy_system");
            requestBody.put("stream", false);
            requestBody.put("auto_save_history", false);
            requestBody.put("additional_messages", List.of(messageObj));

            String json = objectMapper.writeValueAsString(requestBody);
            Request request = new Request.Builder()
                    .url(apiUrl)
                    .header("Authorization", "Bearer " + cozeToken)
                    .header("Content-Type", "application/json")
                    .post(RequestBody.create(json, MediaType.parse("application/json")))
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                if (!response.isSuccessful() || response.body() == null) {
                    log.warn("二手文案API错误: code={}", response.code());
                    return null;
                }
                String responseBody = response.body().string();
                JsonNode root = objectMapper.readTree(responseBody);
                String result = extractCozeResponseContent(root);
                if (result != null && result.length() > 800) {
                    result = result.substring(0, 800);
                }
                return result;
            }
        } catch (Exception e) {
            log.warn("二手文案生成异常: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 从Coze API响应中提取AI回复内容（兼容多种响应格式）
     */
    private String extractCozeResponseContent(JsonNode root) {
        // 格式1: Coze v3 API — data.content
        JsonNode dataNode = root.path("data");
        if (!dataNode.isMissingNode()) {
            String content = dataNode.path("content").asText(null);
            if (content != null && !content.isEmpty()) {
                return content;
            }
            // 格式2: data.messages[0].content
            JsonNode messages = dataNode.path("messages");
            if (messages.isArray() && messages.size() > 0) {
                content = messages.get(0).path("content").asText(null);
                if (content != null && !content.isEmpty()) {
                    return content;
                }
            }
        }
        // 格式3: 直接 content 字段
        String content = root.path("content").asText(null);
        if (content != null && !content.isEmpty()) {
            return content;
        }
        return null;
    }

    /**
     * 降级响应 — Coze未配置时返回友好提示
     */
    private void sendFallbackResponse(SseEmitter emitter, String message) {
        try {
            String[] response = {
                    "你好", "！我是肥哥校园AI助手。\n",
                    "你问的是: \"", message, "\"。\n",
                    "AI功能正在配置中", "，请联系管理员完成Coze API配置", "后即可使用完整AI对话功能。"
            };
            // Bug #221修复: 移除 Thread.sleep() 阻塞，直接发送所有分块
            for (String chunk : response) {
                emitter.send(SseEmitter.event().data(chunk));
            }
            emitter.complete();
        } catch (Exception e) {
            // S5修复: 不向客户端泄露堆栈
            emitter.complete();
        }
    }
}
