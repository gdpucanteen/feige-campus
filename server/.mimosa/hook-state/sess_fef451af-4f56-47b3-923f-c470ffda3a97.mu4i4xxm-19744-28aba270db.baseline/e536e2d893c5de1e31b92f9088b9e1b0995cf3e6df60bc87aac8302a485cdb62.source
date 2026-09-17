package com.feige.service.domain.ai.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.ai.entity.AIChatMessage;
import com.feige.service.domain.ai.entity.AIChatSession;

import java.util.List;

/**
 * AI 聊天会话Service — 会话持久化 + 多轮上下文消息读取（P0-1/P0-2）
 * <p>
 * 契约（pm-ai-schedule-misc.md P0-1/P0-2 + 调整）:
 * - GET /v1/ai/chat/sessions            → {@link #pageSessions}
 * - POST /v1/ai/chat/sessions           → {@link #createSession}（title 默认"新对话"）
 * - GET /v1/ai/chat/sessions/{id}/messages → {@link #listMessages}（按时间正序）
 * - DELETE /v1/ai/chat/sessions/{id}    → {@link #deleteSession}（软删，仅本人）
 * - 流式聊天完成后异步落库 user/assistant 两条消息 → {@link #recordExchangeAsync}
 *   （落库失败仅记日志，不影响聊天响应）
 * <p>
 * 归属控制: 所有按 sessionId 操作的方法均以 userId 做归属校验，
 * 非本人会话一律 403（越权防护），不存在或已软删一律 404。
 */
public interface AIChatSessionService extends IService<AIChatSession> {

    /** 每会话消息总量上限，超出截断最旧（DB/应用层共同约定） */
    int MAX_MESSAGES_PER_SESSION = 200;

    /** 多轮上下文携带的最近消息条数（user/assistant 合计） */
    int HISTORY_CONTEXT_MESSAGES = 10;

    /** 会话标题最大长度（首条用户消息截取） */
    int TITLE_MAX_LENGTH = 20;

    /** 默认会话标题 */
    String DEFAULT_TITLE = "新对话";

    /**
     * 新建会话
     *
     * @param userId   用户ID
     * @param schoolId 学校ID（取自JWT，可为0）
     * @param title    可选标题，空白时使用默认"新对话"
     * @return 新建后的会话
     */
    AIChatSession createSession(String userId, int schoolId, String title);

    /**
     * 分页查询当前用户的会话列表（按最近活跃时间倒序，软删过滤）
     */
    Page<AIChatSession> pageSessions(String userId, int page, int pageSize);

    /**
     * 归属校验并返回会话
     *
     * @throws com.feige.common.exception.BusinessException NOT_FOUND(404) 会话不存在/已删除;
     *                                     FORBIDDEN(403) 非本人会话（越权防护）
     */
    AIChatSession getOwnedSession(String sessionId, String userId);

    /**
     * 会话消息列表（按时间正序），需归属校验
     */
    List<AIChatMessage> listMessages(String sessionId, String userId);

    /**
     * 读取最近 limit 条消息（按时间正序返回，供多轮上下文组装），需归属校验
     */
    List<AIChatMessage> getRecentMessages(String sessionId, String userId, int limit);

    /**
     * 删除会话（软删，仅本人）
     *
     * @return 是否删除成功
     */
    boolean deleteSession(String sessionId, String userId);

    /**
     * 流式聊天完成后异步落库 user/assistant 两条消息，并:
     * 1. 首条消息自动生成会话标题（截取前 {@link #TITLE_MAX_LENGTH} 字）
     * 2. 刷新会话 update_time（列表排序键）
     * 3. 超出 {@link #MAX_MESSAGES_PER_SESSION} 条时截断最旧消息
     * <p>
     * 任何一步失败仅记日志，绝不向调用方抛出异常（不影响聊天响应）。
     *
     * @param sessionId        会话ID
     * @param userId           用户ID
     * @param userMessage      用户消息原文
     * @param assistantMessage assistant 完整回复（空白时跳过 assistant 消息落库）
     * @param tokens           当轮 token 数（未知传 null，按0落库）
     */
    void recordExchangeAsync(String sessionId, String userId, String userMessage,
                             String assistantMessage, Integer tokens);
}
