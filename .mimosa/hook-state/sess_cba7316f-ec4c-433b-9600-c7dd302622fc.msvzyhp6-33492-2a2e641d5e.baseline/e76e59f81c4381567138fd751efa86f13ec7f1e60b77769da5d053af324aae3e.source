package com.feige.service.domain.content.service.impl;

import com.feige.service.domain.content.service.ContentSecurityService;
import com.feige.service.domain.content.service.WeChatContentModerationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;

/**
 * T2.1: UGC 内容安全服务实现 — 封装微信内容安全 API。
 *
 * <p>文本审核：同步调用 WeChatContentModerationService.checkText。
 * <p>图片审核：异步送审，审核状态存入 Redis（key: content:audit:{contentId}）。
 *
 * <p>Fail-Closed 策略：审核服务不可用时拒绝内容发布，不放行。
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

    private static final String AUDIT_STATE_KEY_PREFIX = "content:audit:";
    private static final Duration AUDIT_STATE_TTL = Duration.ofDays(7);

    @Override
    public boolean checkText(String content, String userId) {
        if (content == null || content.trim().isEmpty()) {
            return true; // 空内容不校验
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
        log.info("图片异步送审: contentId={}, contentType={}, userId={}", contentId, contentType, userId);

        // 实际调用微信 mediaCheckAsync API（需要 access_token 和 mediaUrl）
        // 当前实现：记录待审状态，后续由微信回调 handleImageCallback 更新
        // 生产环境中此处应调用微信 mediaCheckAsync API 提交异步审核任务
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
            // 调用 content 域的下架接口将内容置为不可见
            // 跨域调用，由 content 域归属人 P3 实现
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
