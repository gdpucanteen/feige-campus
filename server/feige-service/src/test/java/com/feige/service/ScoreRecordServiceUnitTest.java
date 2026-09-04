package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.social.entity.ScoreRecord;
import com.feige.service.domain.social.mapper.ScoreRecordMapper;
import com.feige.service.domain.social.service.impl.ScoreRecordServiceImpl;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 积分服务单元测试 — 手动构造 + Mockito
 *
 * T4.5 新增:
 *  - 规则表计分: actionType 在规则表中的事件，服务端按固定分值计分
 *  - 幂等校验: 同事件同日/同目标不重复计分
 *
 * 覆盖核心业务逻辑:
 *  - addScore: 规则表计分 + 幂等校验 + User表原子更新
 *  - getUserScore: 查询当前积分
 *  - redeemScore: 兑换扣减积分(含余额不足校验)
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class ScoreRecordServiceUnitTest extends MybatisPlusTestBase {

    @Mock
    private ScoreRecordMapper scoreRecordMapper;

    @Mock
    private UserService userService;

    @Mock
    private RedisTemplate<String, String> redisTemplate;

    private ScoreRecordServiceImpl scoreRecordService;

    @BeforeEach
    void setUp() {
        // PER_CLASS 下 MockitoExtension 不自动重置mock，手动reset防止stub泄漏
        org.mockito.Mockito.reset(userService, scoreRecordMapper, redisTemplate);
        // 手动构造确保 userService 和 redisTemplate 正确注入
        scoreRecordService = spy(new ScoreRecordServiceImpl(userService, redisTemplate));
        ReflectionTestUtils.setField(scoreRecordService, "baseMapper", scoreRecordMapper);
        // ServiceImpl.getOne 内部调用 selectList，返回空列表时 getOne 返回 null
        lenient().when(scoreRecordMapper.selectList(any())).thenReturn(java.util.Collections.emptyList());
        // Mock RedisTemplate.opsForValue() 防止 NPE
        ValueOperations<String, String> mockValueOps = mock(ValueOperations.class);
        lenient().when(redisTemplate.opsForValue()).thenReturn(mockValueOps);
        lenient().when(mockValueOps.get(anyString())).thenReturn(null);
        lenient().when(redisTemplate.hasKey(anyString())).thenReturn(false);
        // SVC-SCORE-01修复: setIfAbsent 必须返回 true，否则 addScore 会被分布式锁拦截
        lenient().when(mockValueOps.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);
        // delete 操作返回 true
        lenient().when(redisTemplate.delete(anyString())).thenReturn(true);
    }

    /** 创建带积分的 User mock */
    private User mockUser(int scores) {
        User user = new User();
        user.setUserId("user001");
        user.setScores(scores);
        return user;
    }

    // ==================== T4.5: 规则表计分 ====================

    @Test
    @DisplayName("T4.5-addScore-规则表事件(actionType=1发帖)用固定分值10，忽略客户端传入的50")
    void addScore_ruleBasedEvent_usesRuleTableValue() {
        String userId = "user001";
        lenient().when(userService.getById(userId)).thenReturn(mockUser(100), mockUser(110));
        lenient().when(userService.update(any(Wrapper.class))).thenReturn(true);
        lenient().when(scoreRecordMapper.selectCount(any())).thenReturn(0L);
        lenient().when(scoreRecordMapper.insert(any(ScoreRecord.class))).thenReturn(1);

        scoreRecordService.addScore(userId, 1, "post001", 50); // 客户端传50

        // 规则表规定 actionType=1 → 10分，忽略客户端传入的50
        verify(scoreRecordMapper).insert(argThat((ScoreRecord record) ->
                record.getChangeNum() == 10 && record.getNewScore() == 110));
    }

    @Test
    @DisplayName("T4.5-addScore-签到(actionType=6)使用活动配置传入的分值(非规则表)")
    void addScore_signIn_usesConfiguredValue() {
        String userId = "user001";
        lenient().when(userService.getById(userId)).thenReturn(mockUser(0));
        lenient().when(userService.update(any(Wrapper.class))).thenReturn(true);
        lenient().when(scoreRecordMapper.selectCount(any())).thenReturn(0L);
        lenient().when(scoreRecordMapper.insert(any(ScoreRecord.class))).thenReturn(1);

        // 签到积分由 ClockInActivity 配置决定，不在规则表中，使用传入值
        scoreRecordService.addScore(userId, 6, null, 15);

        verify(scoreRecordMapper).insert(argThat((ScoreRecord record) ->
                record.getChangeNum() == 15));
    }

    @Test
    @DisplayName("T4.5-addScore-非规则事件(actionType=8支付返积分)使用调用方传入的分值")
    void addScore_nonRuleEvent_usesPassedValue() {
        String userId = "user001";
        lenient().when(userService.getById(userId)).thenReturn(mockUser(50), mockUser(80));
        lenient().when(userService.update(any(Wrapper.class))).thenReturn(true);
        lenient().when(scoreRecordMapper.selectCount(any())).thenReturn(0L);
        lenient().when(scoreRecordMapper.insert(any(ScoreRecord.class))).thenReturn(1);

        scoreRecordService.addScore(userId, 8, "order001", 30);

        verify(scoreRecordMapper).insert(argThat((ScoreRecord record) ->
                record.getChangeNum() == 30 && record.getNewScore() == 80));
    }

    @Test
    @DisplayName("T4.5-addScore-非规则事件传入0或负值时忽略不记账")
    void addScore_nonRuleEvent_zeroOrNegative_ignored() {
        String userId = "user001";
        lenient().when(userService.getById(userId)).thenReturn(mockUser(100));
        lenient().when(scoreRecordMapper.selectCount(any())).thenReturn(0L);

        scoreRecordService.addScore(userId, 8, "order001", 0);
        scoreRecordService.addScore(userId, 8, "order002", -5);

        verify(scoreRecordMapper, never()).insert(any(ScoreRecord.class));
    }

    // ==================== T4.5: 幂等校验 ====================

    @Test
    @DisplayName("T4.5-addScore-签到同日重复调用不重复计分(幂等)")
    void addScore_signIn_sameDay_idempotent() {
        String userId = "user001";
        lenient().when(userService.getById(userId)).thenReturn(mockUser(0));
        lenient().when(userService.update(any(Wrapper.class))).thenReturn(true);
        lenient().when(scoreRecordMapper.insert(any(ScoreRecord.class))).thenReturn(1);

        // count() 内部调用 selectCount
        lenient().when(scoreRecordMapper.selectCount(any()))
                .thenReturn(0L)      // 第一次: 无记录
                .thenReturn(1L);     // 第二次: 有记录

        scoreRecordService.addScore(userId, 6, null, 5); // 第一次: 成功
        scoreRecordService.addScore(userId, 6, null, 5); // 第二次: 幂等拦截

        verify(scoreRecordMapper, times(1)).insert(any(ScoreRecord.class));
    }

    @Test
    @DisplayName("T4.5-addScore-发帖同目标重复调用不重复计分(幂等)")
    void addScore_post_sameTarget_idempotent() {
        String userId = "user001";
        lenient().when(userService.getById(userId)).thenReturn(mockUser(0));
        lenient().when(userService.update(any(Wrapper.class))).thenReturn(true);
        lenient().when(scoreRecordMapper.insert(any(ScoreRecord.class))).thenReturn(1);

        lenient().when(scoreRecordMapper.selectCount(any()))
                .thenReturn(0L)
                .thenReturn(1L);

        scoreRecordService.addScore(userId, 1, "post001", 10); // 第一次: 成功
        scoreRecordService.addScore(userId, 1, "post001", 10); // 第二次: 幂等拦截

        verify(scoreRecordMapper, times(1)).insert(any(ScoreRecord.class));
    }

    // ==================== getUserScore ====================

    @Test
    @DisplayName("getUserScore-有记录时返回最新积分")
    void getUserScore_hasRecord_returnsLatest() {
        String userId = "user001";
        lenient().when(userService.getById(userId)).thenReturn(mockUser(250));

        assertEquals(250, scoreRecordService.getUserScore(userId));
    }

    @Test
    @DisplayName("getUserScore-无记录时返回0")
    void getUserScore_noRecord_returnsZero() {
        lenient().when(userService.getById(any())).thenReturn(null);
        lenient().when(scoreRecordMapper.selectList(any())).thenReturn(java.util.Collections.emptyList());
        assertEquals(0, scoreRecordService.getUserScore("user001"));
    }

    // ==================== redeemScore ====================

    @Test
    @DisplayName("redeemScore-积分充足时正常扣减: 200-50=150")
    void redeemScore_sufficientBalance_deductsCorrectly() {
        String userId = "user001";
        lenient().when(userService.getById(userId)).thenReturn(mockUser(200));
        lenient().when(userService.update(any(Wrapper.class))).thenReturn(true);
        lenient().when(scoreRecordMapper.insert(any(ScoreRecord.class))).thenReturn(1);

        assertDoesNotThrow(() -> scoreRecordService.redeemScore(userId, 50, "兑换商品"));

        verify(scoreRecordMapper).insert(argThat((ScoreRecord record) ->
                record.getNewScore() == 150 && record.getChangeNum() == -50));
    }

    @Test
    @DisplayName("redeemScore-积分不足时抛出BusinessException")
    void redeemScore_insufficientBalance_throwsException() {
        String userId = "user001";
        lenient().when(userService.getById(userId)).thenReturn(mockUser(30));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> scoreRecordService.redeemScore(userId, 50, "兑换商品"));
        assertTrue(ex.getMessage().contains("积分不足"));
    }

    @Test
    @DisplayName("redeemScore-传入0或负数时抛出异常")
    void redeemScore_zeroOrNegative_throwsException() {
        assertThrows(BusinessException.class,
                () -> scoreRecordService.redeemScore("user001", 0, "测试"));
        assertThrows(BusinessException.class,
                () -> scoreRecordService.redeemScore("user001", -10, "测试"));
    }
}
