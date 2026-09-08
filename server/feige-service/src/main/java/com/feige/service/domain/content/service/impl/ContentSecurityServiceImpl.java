package com.feige.service.domain.content.service.impl;

import com.feige.common.enums.ContentState;
import com.feige.service.domain.content.service.ContentSecurityService;
import com.feige.service.domain.content.service.WeChatContentModerationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;

/**
 * T2.1: UGC 内容安全服务实现 — 封装微信内容安全 API。
 *
 * <p>文本审核：同步调用 WeChatContentModerationService.checkText。
 * <p>图片审核：P0-5 已落地 — 调用微信 mediaCheckAsync 异步送审，
 * 审核结果经微信消息推送(/v1/wx/push)回调 handleImageCallback 更新，
 * 不通过时联动内容下架（ContentService 经 ObjectProvider 延迟获取，避免循环依赖）。
 *
 * <p>审核状态对齐 P4 举报/人审队列：
 * <ul>
 *   <li>0 = 待审</li>
 *   <li>1 = 通过</li>
 *   <li>2 = 拒绝</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ContentSecurityServiceImpl implements ContentSecurityService {

    private final WeChatContentModerationService weChatContentModerationService;
    private final StringRedisTemplate redisTemplate;
    // P0-5: 延迟获取 ContentService（ContentServiceImpl 依赖本服务，直接注入会循环依赖）
    private final ObjectProvider<com.feige.service.domain.content.service.ContentService> contentServiceProvider;

    // BUG-19: 本地敏感词库 — P1-9 的 getEnabledWords 此前无任何业务消费，管理端配置纯摆设。
    // 注入为发布链路的前置/降级过滤（字段注入保持既有构造器兼容）
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.domain.content.service.SensitiveWordService sensitiveWordService;

    // BUG-19: 敏感词本地缓存（60 秒），避免每次发布都查库
    private volatile java.util.Set<String> cachedSensitiveWords = java.util.Set.of();
    private volatile long sensitiveWordsLoadedAt = 0L;
    private static final long SENSITIVE_WORD_CACHE_TTL_MS = 60_000L;

    private static final String AUDIT_STATE_KEY_PREFIX = "content:audit:";
    private static final String AUDIT_TRACE_KEY_PREFIX = "feige:audit:trace:";
    private static final Duration AUDIT_STATE_TTL = Duration.ofDays(7);

    /**
     * BUG-19: 本地敏感词过滤 — 简单 contains 匹配（带 60 秒本地缓存）。
     * 作为微信机审的前置闸门与降级手段：命中即拒绝，机审不可用(Fail-Closed)时
     * 管理员配置的敏感词库仍能发挥作用。
     */
    private boolean containsSensitiveWord(String content) {
        if (sensitiveWordService == null) {
            return false; // 单元测试/未装配场景降级跳过
        }
        long now = System.currentTimeMillis();
        if (now - sensitiveWordsLoadedAt > SENSITIVE_WORD_CACHE_TTL_MS) {
            try {
                java.util.List<String> words = sensitiveWordService.getEnabledWords();
                if (words != null) {
                    cachedSensitiveWords = java.util.Set.copyOf(words);
                }
                sensitiveWordsLoadedAt = now;
            } catch (Exception e) {
                // 词库读取失败不阻断主流程，沿用上次缓存
                log.warn("读取本地敏感词库失败，沿用缓存: {}", e.getMessage());
            }
        }
        if (cachedSensitiveWords.isEmpty()) {
            return false;
        }
        for (String word : cachedSensitiveWords) {
            if (word != null && !word.isBlank() && content.contains(word)) {
                log.info("命中本地敏感词: word={}", word);
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean checkText(String content, String userId) {
        if (content == null || content.trim().isEmpty()) {
            return true; // 空内容不校验
        }
        // BUG-19: 先过本地敏感词库（机审前置闸门），命中直接拒绝
        if (containsSensitiveWord(content)) {
            log.warn("本地敏感词命中，拒绝发布: userId={}", userId);
            return false;
        }
        // 调用微信 msgSecCheck — Fail-Closed
        WeChatContentModerationService.ModerationResult result =
                weChatContentModerationService.checkText(content, userId);
        if (!result.passed()) {
            log.warn("文本内容审核不通过: userId={}, label={}, message={}",
                    userId, result.label(), result.message());
        }
        return result.passed();
    }

    @Override
    public void checkImageAsync(String mediaUrl, String contentType, String contentId, String userId) {
        // 审核状态存入 Redis: 0=待审
        redisTemplate.opsForValue().set(
                AUDIT_STATE_KEY_PREFIX + contentId,
                "0",
                AUDIT_STATE_TTL
        );

        // P0-5: 真实调用微信 mediaCheckAsync 提交异步审核任务
        String traceId = weChatContentModerationService.submitImageCheckAsync(mediaUrl, userId);
        if (traceId != null) {
            // trace_id → contentId 映射，供消息推送回调定位内容
            redisTemplate.opsForValue().set(
                    AUDIT_TRACE_KEY_PREFIX + traceId,
                    contentId + "|" + contentType,
                    AUDIT_STATE_TTL
            );
            log.info("图片异步送审成功: contentId={}, traceId={}", contentId, traceId);
        } else {
            // 送审不可用（未配置/微信异常）：先发后审，置为通过，交由举报+人审队列兜底
            redisTemplate.opsForValue().set(
                    AUDIT_STATE_KEY_PREFIX + contentId,
                    "1",
                    AUDIT_STATE_TTL
            );
            log.warn("图片异步送审不可用，先发后审(举报兜底): contentId={}", contentId);
        }
    }

    @Override
    public void handleImageCallback(String contentId, String contentType, boolean passed, String label) {
        String state = passed ? "1" : "2";
        redisTemplate.opsForValue().set(
                AUDIT_STATE_KEY_PREFIX + contentId,
                state,
                AUDIT_STATE_TTL
        );
        if (passed) {
            log.info("图片审核通过: contentId={}", contentId);
        } else {
            log.warn("图片审核不通过，内容下架: contentId={}, contentType={}, label={}",
                    contentId, contentType, label);
            // P0-5: 审核不通过联动内容下架
            var contentService = contentServiceProvider.getIfAvailable();
            if (contentService != null && "content".equals(contentType)) {
                try {
                    contentService.updateContentState(contentId, ContentState.TAKEN_DOWN.getCode());
                    log.info("图片审核联动下架完成: contentId={}", contentId);
                } catch (Exception e) {
                    log.error("图片审核联动下架失败: contentId={}, error={}", contentId, e.getMessage());
                }
            }
        }
    }

    @Override
    public int getAuditState(String contentId) {
        String state = redisTemplate.opsForValue().get(AUDIT_STATE_KEY_PREFIX + contentId);
        if (state == null) {
            return 1; // 无记录默认通过（文本内容不存审核状态）
        }
        try {
            return Integer.parseInt(state);
        } catch (NumberFormatException e) {
            return 1;
        }
    }
}
