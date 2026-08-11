package com.feige.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import com.feige.service.domain.social.entity.ScoreRecord;
import com.feige.service.domain.social.mapper.ScoreRecordMapper;
import com.feige.service.domain.social.service.ScoreRecordService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 积分服务集成测试 — SpringBootTest + H2
 *
 * T4.5更新: addScore 现在按规则表计分（actionType=1→10分, actionType=2→5分），
 * 不再使用调用方传入的 changeNum。
 *
 * 运行条件: 需要H2和Spring配置，CI环境自动跳过
 */
@SpringBootTest
@ActiveProfiles("test")
@Tag("integration")
@EnabledIfEnvironmentVariable(named = "INTEGRATION_TEST", matches = "true")
class ScoreRecordServiceIntegrationTest {

    @Autowired
    private ScoreRecordService scoreRecordService;

    @Autowired
    private ScoreRecordMapper scoreRecordMapper;

    @Test
    @DisplayName("集成测试: addScore + getUserScore 端到端（规则表计分）")
    @Transactional
    void addScore_thenGetUserScore_endToEnd() {
        String userId = "integration-test-user";

        // T4.5: actionType=1(发帖) 规则表固定10分，传入50被忽略
        scoreRecordService.addScore(userId, 1, "test-content-001", 50);
        int score = scoreRecordService.getUserScore(userId);
        assertEquals(10, score);

        // T4.5: actionType=2(评论) 规则表固定5分，传入30被忽略
        scoreRecordService.addScore(userId, 2, "test-content-002", 30);
        score = scoreRecordService.getUserScore(userId);
        assertEquals(15, score);
    }

    @Test
    @DisplayName("集成测试: redeemScore 积分充足时正常扣减")
    @Transactional
    void redeemScore_sufficientBalance_success() {
        String userId = "integration-test-user-redeem";
        // T4.5: actionType=1 → 10分
        scoreRecordService.addScore(userId, 1, "test-redeem-001", 100);

        scoreRecordService.redeemScore(userId, 5, "兑换测试");

        int remaining = scoreRecordService.getUserScore(userId);
        assertEquals(5, remaining);
    }

    @Test
    @DisplayName("集成测试: redeemScore 积分不足时抛异常")
    @Transactional
    void redeemScore_insufficientBalance_throwsException() {
        String userId = "integration-test-user-insufficient";
        // T4.5: actionType=1 → 10分
        scoreRecordService.addScore(userId, 1, "test-insufficient-001", 10);

        assertThrows(com.feige.common.exception.BusinessException.class,
                () -> scoreRecordService.redeemScore(userId, 50, "兑换测试"));
    }

    @Test
    @DisplayName("集成测试: T4.5幂等-发帖同目标不重复计分")
    @Transactional
    void addScore_sameTarget_idempotent() {
        String userId = "integration-test-user-idempotent";
        // 第一次: 成功计10分
        scoreRecordService.addScore(userId, 1, "same-target-001", 50);
        // 第二次: 同目标幂等拦截
        scoreRecordService.addScore(userId, 1, "same-target-001", 50);

        int score = scoreRecordService.getUserScore(userId);
        assertEquals(10, score); // 只计一次
    }
}
