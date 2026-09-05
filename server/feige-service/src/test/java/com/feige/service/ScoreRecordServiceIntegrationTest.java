package com.feige.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import com.feige.service.domain.social.entity.ScoreRecord;
import com.feige.service.domain.social.mapper.ScoreRecordMapper;
import com.feige.service.domain.social.service.ScoreRecordService;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.mapper.UserMapper;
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

    @Autowired
    private UserMapper userMapper;

    private void ensureUser(String userId) {
        if (userMapper.selectById(userId) != null) {
            return;
        }
        User user = new User()
                .setUserId(userId)
                .setNickName("积分集成测试用户")
                .setScores(0)
                .setUserState(0)
                .setUserType(0)
                .setSchoolId(1)
                .setCreateTime(java.time.LocalDateTime.now())
                .setUpdateTime(java.time.LocalDateTime.now());
        userMapper.insert(user);
    }

    @Test
    @DisplayName("集成测试: addScore + getUserScore 端到端（规则表计分）")
    @Transactional
    void addScore_thenGetUserScore_endToEnd() {
        String userId = "integration-test-user";
        ensureUser(userId);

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
        ensureUser(userId);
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
        String userId = "it-user-insufficient";
        ensureUser(userId);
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
        ensureUser(userId);
        // 第一次: 成功计10分
        scoreRecordService.addScore(userId, 1, "same-target-001", 50);
        // 第二次: 同目标幂等拦截
        scoreRecordService.addScore(userId, 1, "same-target-001", 50);

        int score = scoreRecordService.getUserScore(userId);
        assertEquals(10, score); // 只计一次
    }

    @Test
    @DisplayName("集成测试: 不同目标的积分可叠加")
    @Transactional
    void addScore_differentTargets_accumulates() {
        String userId = "integration-test-user-accum";
        ensureUser(userId);
        scoreRecordService.addScore(userId, 1, "target-A", 50);
        scoreRecordService.addScore(userId, 1, "target-B", 50);
        scoreRecordService.addScore(userId, 2, "target-C", 30);

        int score = scoreRecordService.getUserScore(userId);
        assertEquals(25, score); // 10 + 10 + 5
    }

    @Test
    @DisplayName("集成测试: 积分为0时兑换报异常")
    @Transactional
    void redeemScore_zeroBalance_throwsException() {
        String userId = "integration-test-user-zero";
        ensureUser(userId);
        assertThrows(com.feige.common.exception.BusinessException.class,
                () -> scoreRecordService.redeemScore(userId, 1, "兑换测试"));
    }

    @Test
    @DisplayName("集成测试: 兑换后剩余积分正确")
    @Transactional
    void redeemScore_partialRedeem_correctRemaining() {
        String userId = "integration-test-user-partial";
        ensureUser(userId);
        scoreRecordService.addScore(userId, 1, "target-p1", 100);
        scoreRecordService.addScore(userId, 1, "target-p2", 100);
        // 总计 20 分
        scoreRecordService.redeemScore(userId, 8, "部分兑换");
        int remaining = scoreRecordService.getUserScore(userId);
        assertEquals(12, remaining);
    }

    @Test
    @DisplayName("集成测试: actionType=2(评论)积分正确")
    @Transactional
    void addScore_commentType_correctScore() {
        String userId = "integration-test-user-comment";
        ensureUser(userId);
        scoreRecordService.addScore(userId, 2, "comment-target-001", 999);
        int score = scoreRecordService.getUserScore(userId);
        assertEquals(5, score);
    }

    @Test
    @DisplayName("集成测试: 重复兑换不重复扣减(幂等)")
    @Transactional
    void redeemScore_idempotent() {
        String userId = "it-user-redeem-idem";
        ensureUser(userId);
        scoreRecordService.addScore(userId, 1, "target-idem", 100);
        // 总计 10 分
        scoreRecordService.redeemScore(userId, 3, "兑换1");
        int remaining1 = scoreRecordService.getUserScore(userId);
        assertEquals(7, remaining1);
        // 再次兑换 3 分
        scoreRecordService.redeemScore(userId, 3, "兑换2");
        int remaining2 = scoreRecordService.getUserScore(userId);
        assertEquals(4, remaining2);
    }

    @Test
    @DisplayName("集成测试: 新用户积分为0")
    @Transactional
    void getUserScore_newUser_zero() {
        String userId = "brand-new-user-no-score";
        int score = scoreRecordService.getUserScore(userId);
        assertEquals(0, score);
    }
}
