package com.feige.service.domain.ai.service;

import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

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

    /**
     * BUG-P1-5: 语义搜索关键词扩展 — 将用户输入的关键词发送给Coze API，
     * 获取语义相关的扩展关键词，用于ES搜索。
     * <p>
     * 例如: 用户输入"考研" → Coze返回 ["考研","研究生","复习","备考","初试","复试","数学","英语","政治"]
     * <p>
     * 若Coze不可用或未配置，返回包含原始关键词的单元素列表（降级策略）。
     *
     * @param keyword 用户输入的搜索关键词
     * @return 语义扩展后的关键词列表（至少包含原始关键词）
     */
    List<String> expandSearchKeywords(String keyword);
}
