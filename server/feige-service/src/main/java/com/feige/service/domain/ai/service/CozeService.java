package com.feige.service.domain.ai.service;

import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Coze AI对话Service接口
 */
public interface CozeService {

    /**
     * 发送消息到Coze API，以SSE流式返回响应
     *
     * @param message 用户消息
     * @param userId  用户ID
     * @return SseEmitter
     */
    void chatStream(String message, String userId, SseEmitter emitter);
}
