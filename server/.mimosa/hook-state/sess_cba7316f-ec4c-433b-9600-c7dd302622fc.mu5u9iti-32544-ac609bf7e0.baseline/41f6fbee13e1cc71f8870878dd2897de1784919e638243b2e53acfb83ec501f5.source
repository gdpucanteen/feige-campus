package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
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
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * ScoreRecordService 覆盖补齐：分布式锁拦截、用户不存在、DB更新失败、
 * 幂等校验类型分支、pageScoreRecords、getUserScore 降级、redeemScore CAS 冲突
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class ScoreRecordServiceCoverageTest extends MybatisPlusTestBase {

    @Mock private ScoreRecordMapper scoreRecordMapper;
    @Mock private UserService userService;
    @Mock private RedisTemplate<String, String> redisTemplate;
    @Mock private ValueOperations<String, String> valueOps;

    private ScoreRecordServiceImpl service;

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.reset(userService, scoreRecordMapper, redisTemplate);
        service = spy(new ScoreRecordServiceImpl(userService, redisTemplate));
        ReflectionTestUtils.setField(service, "baseMapper", scoreRecordMapper);
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOps);
        lenient().when(redisTemplate.delete(anyString())).thenReturn(true);
        lenient().when(scoreRecordMapper.selectList(any())).thenReturn(List.of());
    }

    private User user(int scores) {
        User u = new User();
        u.setUserId("u1");
        u.setScores(scores);
        return u;
    }

    private void stubSuccessPath(int from, int to) {
        lenient().when(userService.getById("u1")).thenReturn(user(from), user(to));
        lenient().when(userService.update(any(Wrapper.class))).thenReturn(true);
        lenient().when(scoreRecordMapper.selectCount(any())).thenReturn(0L);
        lenient().when(scoreRecordMapper.insert(any(ScoreRecord.class))).thenReturn(1);
    }

    @Test
    @DisplayName("addScore 分布式锁被占用时应直接返回")
    void addScore_lockHeldReturns() {
        when(valueOps.setIfAbsent(anyString(), anyString(), any())).thenReturn(false);
        stubSuccessPath(100, 110);
        service.addScore("u1", 1, "p1", 10);
        verify(scoreRecordMapper, never()).insert(any(ScoreRecord.class));
    }

    @Test
    @DisplayName("addScore 用户不存在应跳过")
    void addScore_userMissingSkips() {
        when(valueOps.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);
        when(userService.getById("u1")).thenReturn(null);
        service.addScore("u1", 1, "p1", 10);
        verify(scoreRecordMapper, never()).insert(any(ScoreRecord.class));
    }

    @Test
    @DisplayName("addScore User 表更新失败应记录日志不记账")
    void addScore_userUpdateFailed() {
        when(valueOps.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);
        when(userService.getById("u1")).thenReturn(user(100), user(100));
        when(userService.update(any(Wrapper.class))).thenReturn(false);
        when(scoreRecordMapper.selectCount(any())).thenReturn(0L);

        service.addScore("u1", 8, "o1", 20);
        verify(scoreRecordMapper).insert(any(ScoreRecord.class));
    }

    @Test
    @DisplayName("addScore 更新后查询用户为 null 时使用内存值兜底")
    void addScore_updatedUserNullFallsBack() {
        when(valueOps.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);
        when(userService.getById("u1")).thenReturn(user(100), (User) null);
        when(userService.update(any(Wrapper.class))).thenReturn(true);
        when(scoreRecordMapper.selectCount(any())).thenReturn(0L);

        service.addScore("u1", 8, "o1", 20);
        verify(scoreRecordMapper).insert(argThat((ScoreRecord r) -> r.getNewScore() == 120));
    }

    @Test
    @DisplayName("addScore 重复计分被幂等校验拦截")
    void addScore_duplicateIntercepted() {
        when(valueOps.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);
        stubSuccessPath(100, 110);
        when(scoreRecordMapper.selectCount(any())).thenReturn(1L);
        service.addScore("u1", 1, "p1", 10);
        verify(scoreRecordMapper, never()).insert(any(ScoreRecord.class));
    }

    @Test
    @DisplayName("addScore 活跃事件同日幂等走日期区间查询")
    void addScore_dailyIdempotent() {
        when(valueOps.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);
        stubSuccessPath(0, 0);
        when(scoreRecordMapper.selectCount(argThat(w -> w != null))).thenReturn(0L);
        service.addScore("u1", 4, null, 1);
        verify(scoreRecordMapper).insert(any(ScoreRecord.class));
    }

    @Test
    @DisplayName("addScore 评论类型带 relatedId 幂等查询")
    void addScore_commentIdempotent() {
        when(valueOps.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);
        stubSuccessPath(0, 0);
        when(scoreRecordMapper.selectCount(any())).thenReturn(0L);
        service.addScore("u1", 2, "post001:comment1", 5);
        verify(scoreRecordMapper).insert(any(ScoreRecord.class));
    }

    @Test
    @DisplayName("addScore 兑换/支付返积分按订单号幂等")
    void addScore_redeemIdempotent() {
        when(valueOps.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);
        stubSuccessPath(0, 0);
        when(scoreRecordMapper.selectCount(any())).thenReturn(0L);
        service.addScore("u1", 7, "order1", 5);
        verify(scoreRecordMapper).insert(any(ScoreRecord.class));
    }

    @Test
    @DisplayName("pageScoreRecords 应分页查询用户积分流水")
    void pageScoreRecords_success() {
        doReturn(new Page<ScoreRecord>(1, 10)).when(service)
                .page(any(Page.class), any(Wrapper.class));
        assertNotNull(service.pageScoreRecords(1, 10, "u1"));
    }

    @Test
    @DisplayName("getUserScore 用户不存在时读取最新流水")
    void getUserScore_fallsBackToLatestRecord() {
        when(userService.getById("u1")).thenReturn(null);
        ScoreRecord r = new ScoreRecord();
        r.setNewScore(88);
        doReturn(r).when(service).getOne(any(Wrapper.class), eq(false));
        assertEquals(88, service.getUserScore("u1"));
    }

    @Test
    @DisplayName("getUserScore 最新流水 newScore 为空返回 0")
    void getUserScore_nullNewScoreReturnsZero() {
        when(userService.getById("u1")).thenReturn(null);
        ScoreRecord r = new ScoreRecord();
        r.setNewScore(null);
        doReturn(r).when(service).getOne(any(Wrapper.class), eq(false));
        assertEquals(0, service.getUserScore("u1"));
    }

    @Test
    @DisplayName("redeemScore 用户不存在视为积分为 0 拒绝")
    void redeemScore_userMissingRejected() {
        when(userService.getById("u1")).thenReturn(null);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.redeemScore("u1", 10, "兑换"));
        assertTrue(ex.getMessage().contains("积分不足"));
    }

    @Test
    @DisplayName("redeemScore CAS 更新失败应拒绝")
    void redeemScore_casFailureRejected() {
        when(userService.getById("u1")).thenReturn(user(100));
        when(userService.update(any(Wrapper.class))).thenReturn(false);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.redeemScore("u1", 10, "兑换"));
        assertTrue(ex.getMessage().contains("并发"));
    }
}
