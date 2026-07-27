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
 * 与纯Mockito单元测试不同，此测试启动完整Spring上下文
 * 使用H2内存数据库，测试DAO+Service完整链路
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
    @DisplayName("集成测试: addScore + getUserScore 端到端")
    @Transactional
    void addScore_thenGetUserScore_endToEnd() {
        String userId = "integration-test-user";

        // 增加积分50
        scoreRecordService.addScore(userId, 1, "test-content", 50);

        // 查询应返回50
        int score = scoreRecordService.getUserScore(userId);
        assertEquals(50, score);

        // 再增加30
        scoreRecordService.addScore(userId, 2, "test-content2", 30);
        score = scoreRecordService.getUserScore(userId);
        assertEquals(80, score);
    }

    @Test
    @DisplayName("集成测试: redeemScore 积分充足时正常扣减")
    @Transactional
    void redeemScore_sufficientBalance_success() {
        String userId = "integration-test-user-redeem";
        scoreRecordService.addScore(userId, 1, "test", 100);

        scoreRecordService.redeemScore(userId, 30, "兑换测试");

        int remaining = scoreRecordService.getUserScore(userId);
        assertEquals(70, remaining);
    }

    @Test
    @DisplayName("集成测试: redeemScore 积分不足时抛异常")
    @Transactional
    void redeemScore_insufficientBalance_throwsException() {
        String userId = "integration-test-user-insufficient";
        scoreRecordService.addScore(userId, 1, "test", 10);

        assertThrows(com.feige.common.exception.BusinessException.class,
                () -> scoreRecordService.redeemScore(userId, 50, "兑换测试"));
    }

    @Test
    @DisplayName("集成测试: addScore负分不允许低于0")
    @Transactional
    void addScore_negativeResult_clampedToZero() {
        String userId = "integration-test-user-negative";
        scoreRecordService.addScore(userId, 1, "test", 10);
        scoreRecordService.addScore(userId, 2, "deduct", -20);

        int score = scoreRecordService.getUserScore(userId);
        assertEquals(0, score);
    }
}
