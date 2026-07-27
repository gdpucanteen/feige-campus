package com.feige.service.domain.ai.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.service.domain.ai.service.CozeService;
import lombok.extern.slf4j.Slf4j;
import okhttp3.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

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

    private final OkHttpClient httpClient = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build();

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    public void chatStream(String message, String userId, SseEmitter emitter) {
        // 降级检查
        if (cozeToken == null || cozeToken.isEmpty() || botId == null || botId.isEmpty()) {
            sendFallbackResponse(emitter, message);
            return;
        }

        try {
            // 1. 构建Coze对话请求
            Map<String, Object> messageObj = new LinkedHashMap<>();
            messageObj.put("role", "user");
            messageObj.put("content", message);
            messageObj.put("content_type", "text");

            Map<String, Object> requestBody = new LinkedHashMap<>();
            requestBody.put("bot_id", botId);
            requestBody.put("user_id", userId);
            requestBody.put("stream", true);
            requestBody.put("auto_save_history", true);
            requestBody.put("additional_messages", List.of(messageObj));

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
                    emitter.send(SseEmitter.event().data("AI服务暂时不可用，请稍后再试"));
                    emitter.complete();
                    return;
                }

                // S14修复: BufferedReader 嵌套在 try-with-resources 中，确保资源释放
                if (response.body() != null) {
                    try (BufferedReader reader = new BufferedReader(
                            new InputStreamReader(response.body().byteStream()))) {
                        String line;
                        while ((line = reader.readLine()) != null) {
                            if (line.startsWith("data:")) {
                                String data = line.substring(5).trim();
                                if ("[DONE]".equals(data)) break;

                                try {
                                    JsonNode node = objectMapper.readTree(data);
                                    String event = node.path("event").asText();
                                    // type=delta 表示增量内容
                                    if ("conversation.message.delta".equals(event)) {
                                        String delta = node.path("data").path("content").asText("");
                                        if (!delta.isEmpty()) {
                                            emitter.send(SseEmitter.event().data(delta));
                                        }
                                    }
                                } catch (Exception e) {
                                    // 忽略解析错误的行
                                }
                            }
                        }
                    }
                }
            }

            emitter.complete();
            log.info("Coze对话完成: userId={}", userId);

        } catch (Exception e) {
            log.error("Coze对话异常: userId={}, err={}", userId, e.getMessage(), e);
            try {
                emitter.send(SseEmitter.event().data("AI对话出现异常，请稍后再试"));
            } catch (Exception ignored) {}
            // S5修复: 不向客户端泄露堆栈，用 complete() 代替 completeWithError(e)
            emitter.complete();
        }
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
            for (String chunk : response) {
                emitter.send(SseEmitter.event().data(chunk));
                Thread.sleep(50);
            }
            emitter.complete();
        } catch (Exception e) {
            // S5修复: 不向客户端泄露堆栈
            emitter.complete();
        }
    }
}
