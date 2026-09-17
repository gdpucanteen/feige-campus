package com.feige.service.domain.ai.service;

import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
/**
 * Coze AI对话Service接口
 */
public interface CozeService {

    /**
     * 发送消息到Coze API，以SSE流式返回响应（无会话形态）
     *
     * @param message 用户消息
     * @param userId  用户ID
     * @return SseEmitter
     */
    default void chatStream(String message, String userId, SseEmitter emitter) {
        chatStream(message, userId, null, emitter);
    }

    /**
     * 发送消息到Coze API，以SSE流式返回响应（P0-1 多轮上下文 + P0-2 会话持久化）
     * <p>
     * 多轮上下文选型: 不透传 Coze conversation_id（Coze 侧历史有保留期，且与本地
     * 会话删除/恢复语义难对齐），改为读取本地消息表最近
     * {@link AIChatSessionService#HISTORY_CONTEXT_MESSAGES} 条组装
     * additional_messages 上下文，本地库为唯一事实源。
     * 积分扣减仍按次（由 AIController 在进入本方法前完成，本方法不变）。
     * <p>
     * 流式完成后异步落库 user/assistant 两条消息（失败不影响响应）。
     *
     * @param message   用户消息
     * @param userId    用户ID
     * @param sessionId 会话ID（可空=不落库不带历史；非空时读取最近历史并在完成后落库）
     * @param emitter   SSE 输出
     */
    void chatStream(String message, String userId, String sessionId, SseEmitter emitter);

    /**
     * P2-6: 长帖 AI 摘要（非流式）
     *
     * @param title   帖子标题
     * @param content 帖子正文（内部截断）
     * @return 摘要文本；Coze 未配置或调用失败时返回 null（调用方降级为不展示）
     */
    String summarize(String title, String content);

    /**
     * P2-9.8: 二手闲置出售文案生成（非流式）
     *
     * @param itemName  物品名
     * @param condition 成色描述（全新/几乎全新/轻微使用/明显使用）
     * @param notes     卖家补充要点（可空）
     * @return 文案文本；Coze 未配置或失败时返回 null
     */
    String generateSecondhandCopy(String itemName, String condition, String notes);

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
