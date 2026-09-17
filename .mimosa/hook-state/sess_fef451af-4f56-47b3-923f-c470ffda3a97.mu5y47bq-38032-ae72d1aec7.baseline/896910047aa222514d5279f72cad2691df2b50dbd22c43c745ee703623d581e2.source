package com.feige.service.domain.user.event;

import com.feige.common.event.ContentPublishedEvent;
import com.feige.service.domain.social.service.ScoreRecordService;
import com.feige.service.domain.user.service.UserLevelService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * P2-11/P2-13: 用户成长值 & 创作激励事件监听器
 *
 * 监听 ContentPublishedEvent，在帖子发布后:
 * 1. 增加成长值（发帖+5）
 * 2. 增加积分（actionType=1 → 10分，由 ScoreRecordService 规则表决定）
 * 3. 更新发帖统计字段
 *
 * 使用 @Async 避免阻塞发布流程
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class GrowthScoreEventListener {

    private final UserLevelService userLevelService;
    private final ScoreRecordService scoreRecordService;

    @Async
    @EventListener
    public void onContentPublished(ContentPublishedEvent event) {
        try {
            String userId = event.getUserId();
            String contentId = event.getContentId();

            // P2-11: 增加成长值（发帖+5成长值，统计字段+1）
            userLevelService.addGrowth(userId, 5, "post", 1);

            // P2-13: 创作激励 — 发帖过审后加积分（actionType=1 → 10分）
            scoreRecordService.addScore(userId, 1, contentId, 10);

            log.info("成长值+积分已发放: userId={}, contentId={}", userId, contentId);
        } catch (Exception e) {
            log.error("成长值/积分发放失败: contentId={}, error={}", event.getContentId(), e.getMessage(), e);
        }
    }
}
