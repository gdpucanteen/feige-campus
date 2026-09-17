package com.feige.service.domain.ai.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.ai.entity.AIChatMessage;
import com.feige.service.domain.ai.entity.AIChatSession;
import com.feige.service.domain.ai.mapper.AIChatMessageMapper;
import com.feige.service.domain.ai.mapper.AIChatSessionMapper;
import com.feige.service.domain.ai.service.AIChatSessionService;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * AI 聊天会话Service实现 — 会话持久化 + 多轮上下文消息读取（P0-1/P0-2）
 * <p>
 * 并发/一致性约定:
 * - 落库走独立有界线程池异步执行，任何异常吞掉仅记日志（聊天响应不受影响）
 * - 截断最旧消息按 (create_time, id) 排序，避免秒级 DATETIME 同秒并列导致顺序漂移
 * - 会话软删依赖 MyBatis-Plus 全局逻辑删除（deleted 字段），查询自动过滤
 */
@Slf4j
@Service
public class AIChatSessionServiceImpl extends ServiceImpl<AIChatSessionMapper, AIChatSession>
        implements AIChatSessionService {

    /** 标题列宽上限（VARCHAR(64)，按字符截断防超长入库失败） */
    private static final int TITLE_COLUMN_MAX = 60;

    private final AIChatMessageMapper messageMapper;

    /**
     * 异步落库线程池: 有界（2线程/500队列），拒绝时记日志丢弃，
     * 落库失败不影响聊天响应（SSE 已在独立的 AIController 线程池完成转发）。
     */
    private final ThreadPoolExecutor persistExecutor = new ThreadPoolExecutor(
            1, 2, 60L, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(500),
            r -> {
                Thread t = new Thread(r, "ai-chat-persist");
                t.setDaemon(true);
                return t;
            },
            (r, executor) -> log.warn("AI会话落库队列已满，本次消息丢弃: queueSize={}", executor.getQueue().size())
    );

    @Autowired
    public AIChatSessionServiceImpl(AIChatMessageMapper messageMapper) {
        this.messageMapper = messageMapper;
    }

    @PreDestroy
    public void shutdown() {
        persistExecutor.shutdown();
        try {
            if (!persistExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
                persistExecutor.shutdownNow();
            }
        } catch (InterruptedException e) {
            persistExecutor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public AIChatSession createSession(String userId, int schoolId, String title) {
        if (userId == null || userId.isBlank()) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        String normalizedTitle = normalizeTitle(title, DEFAULT_TITLE);
        AIChatSession session = new AIChatSession()
                .setUserId(userId)
                .setTitle(normalizedTitle)
                .setSchoolId(schoolId)
                .setDeleted(0);
        save(session);
        log.info("AI会话创建: userId={}, sessionId={}, title={}", userId, session.getId(), normalizedTitle);
        return session;
    }

    @Override
    public Page<AIChatSession> pageSessions(String userId, int page, int pageSize) {
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(pageSize, 1), 100);
        Page<AIChatSession> result = new Page<>(safePage, safeSize);
        LambdaQueryWrapper<AIChatSession> wrapper = new LambdaQueryWrapper<AIChatSession>()
                .eq(AIChatSession::getUserId, userId)
                .orderByDesc(AIChatSession::getUpdateTime)
                .orderByDesc(AIChatSession::getId);
        return page(result, wrapper);
    }

    @Override
    public AIChatSession getOwnedSession(String sessionId, String userId) {
        if (sessionId == null || sessionId.isBlank() || userId == null || userId.isBlank()) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "会话不存在");
        }
        // getById 命中全局逻辑删除: 已软删返回 null → 404，不泄露会话存在性
        AIChatSession session = getById(sessionId);
        if (session == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "会话不存在");
        }
        if (!session.getUserId().equals(userId)) {
            // 越权防护: 非本人会话一律 403
            log.warn("AI会话越权访问被拒绝: userId={}, sessionId={}, owner={}", userId, sessionId, session.getUserId());
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权限访问该会话");
        }
        return session;
    }

    @Override
    public List<AIChatMessage> listMessages(String sessionId, String userId) {
        getOwnedSession(sessionId, userId);
        return messageMapper.selectList(new LambdaQueryWrapper<AIChatMessage>()
                .eq(AIChatMessage::getSessionId, sessionId)
                .orderByAsc(AIChatMessage::getCreateTime)
                .orderByAsc(AIChatMessage::getId));
    }

    @Override
    public List<AIChatMessage> getRecentMessages(String sessionId, String userId, int limit) {
        getOwnedSession(sessionId, userId);
        int safeLimit = Math.min(Math.max(limit, 1), MAX_MESSAGES_PER_SESSION);
        // DESC 取最近 N 条后反转为正序，避免全量扫描
        // (防御性拷贝: selectList 结果可能为不可变列表，reverse 前必须可写)
        List<AIChatMessage> recent = new java.util.ArrayList<>(messageMapper.selectList(new LambdaQueryWrapper<AIChatMessage>()
                .eq(AIChatMessage::getSessionId, sessionId)
                .orderByDesc(AIChatMessage::getCreateTime)
                .orderByDesc(AIChatMessage::getId)
                .last("LIMIT " + safeLimit)));
        Collections.reverse(recent);
        return recent;
    }

    @Override
    public boolean deleteSession(String sessionId, String userId) {
        getOwnedSession(sessionId, userId);
        // 逻辑删除（全局配置 deleted 字段），消息行保留随会话不可达
        boolean removed = removeById(sessionId);
        log.info("AI会话删除: userId={}, sessionId={}, removed={}", userId, sessionId, removed);
        return removed;
    }

    @Override
    public void recordExchangeAsync(String sessionId, String userId, String userMessage,
                                    String assistantMessage, Integer tokens) {
        try {
            // B2(可观测性审计)修复: 落库任务 wrap 透传当前请求 MDC（traceId/userId），
            // 守护线程池日志可按 traceId 追踪；执行后恢复防止线程复用串号
            persistExecutor.execute(com.feige.common.utils.MdcTaskDecorator.wrap(() ->
                    doRecordExchange(sessionId, userId, userMessage, assistantMessage, tokens)));
        } catch (Exception e) {
            // 落库失败绝不影响聊天响应
            log.warn("AI会话落库任务提交失败: userId={}, sessionId={}, err={}", userId, sessionId, e.getMessage());
        }
    }

    /**
     * 同步落库实现（public 供单测直调绕过异步线程池；生产入口为 recordExchangeAsync）。
     * 每个步骤独立 try/catch: 单步失败不影响其余步骤，且绝不向调用方抛出。
     */
    public void doRecordExchange(String sessionId, String userId, String userMessage,
                                 String assistantMessage, Integer tokens) {
        if (sessionId == null || sessionId.isBlank() || userId == null || userId.isBlank()) {
            return;
        }
        // 1. user 消息
        try {
            insertMessage(sessionId, userId, "user", userMessage, 0);
        } catch (Exception e) {
            log.warn("AI会话user消息落库失败: sessionId={}, err={}", sessionId, e.getMessage(), e);
        }
        // 2. assistant 消息（空白回复跳过，保持历史问答成对）
        if (assistantMessage != null && !assistantMessage.isBlank()) {
            try {
                insertMessage(sessionId, userId, "assistant", assistantMessage, tokens == null ? 0 : tokens);
            } catch (Exception e) {
                log.warn("AI会话assistant消息落库失败: sessionId={}, err={}", sessionId, e.getMessage(), e);
            }
        }
        // 3. 标题生成 + 活跃时间刷新
        try {
            touchSession(sessionId, userId, userMessage);
        } catch (Exception e) {
            log.warn("AI会话标题/活跃时间刷新失败: sessionId={}, err={}", sessionId, e.getMessage(), e);
        }
        // 4. 超量截断最旧
        try {
            truncateOldest(sessionId);
        } catch (Exception e) {
            log.warn("AI会话消息截断失败: sessionId={}, err={}", sessionId, e.getMessage(), e);
        }
    }

    private void insertMessage(String sessionId, String userId, String role, String content, int tokens) {
        AIChatMessage message = new AIChatMessage()
                .setSessionId(sessionId)
                .setUserId(userId)
                .setRole(role)
                .setContent(content == null ? "" : content)
                .setTokens(tokens);
        messageMapper.insert(message);
    }

    private void touchSession(String sessionId, String userId, String firstUserMessage) {
        AIChatSession session = getById(sessionId);
        if (session == null) {
            return;
        }
        LambdaUpdateWrapper<AIChatSession> update = new LambdaUpdateWrapper<AIChatSession>()
                .eq(AIChatSession::getId, sessionId)
                .set(AIChatSession::getUpdateTime, LocalDateTime.now());
        // 首条消息自动生成标题: 标题仍为默认值（或空白）时取用户消息前20字
        boolean needTitle = session.getTitle() == null || session.getTitle().isBlank()
                || DEFAULT_TITLE.equals(session.getTitle());
        if (needTitle && firstUserMessage != null && !firstUserMessage.isBlank()) {
            update.set(AIChatSession::getTitle, truncate(firstUserMessage, TITLE_MAX_LENGTH));
        }
        update(update);
        log.debug("AI会话活跃刷新: sessionId={}, userId={}", sessionId, userId);
    }

    private void truncateOldest(String sessionId) {
        Long count = messageMapper.selectCount(new LambdaQueryWrapper<AIChatMessage>()
                .eq(AIChatMessage::getSessionId, sessionId));
        int overflow = (count == null ? 0 : count.intValue()) - MAX_MESSAGES_PER_SESSION;
        if (overflow <= 0) {
            return;
        }
        List<AIChatMessage> oldest = messageMapper.selectList(new LambdaQueryWrapper<AIChatMessage>()
                .select(AIChatMessage::getId)
                .eq(AIChatMessage::getSessionId, sessionId)
                .orderByAsc(AIChatMessage::getCreateTime)
                .orderByAsc(AIChatMessage::getId)
                .last("LIMIT " + overflow));
        if (!oldest.isEmpty()) {
            List<String> ids = oldest.stream().map(AIChatMessage::getId).toList();
            messageMapper.deleteByIds(ids);
            log.info("AI会话消息截断最旧: sessionId={}, removed={}", sessionId, ids.size());
        }
    }

    private String truncate(String text, int maxLength) {
        String trimmed = text.trim();
        return trimmed.length() <= maxLength ? trimmed : trimmed.substring(0, maxLength);
    }

    private String normalizeTitle(String title, String defaultTitle) {
        if (title == null || title.isBlank()) {
            return defaultTitle;
        }
        String trimmed = title.trim();
        return truncate(trimmed, TITLE_COLUMN_MAX);
    }
}
