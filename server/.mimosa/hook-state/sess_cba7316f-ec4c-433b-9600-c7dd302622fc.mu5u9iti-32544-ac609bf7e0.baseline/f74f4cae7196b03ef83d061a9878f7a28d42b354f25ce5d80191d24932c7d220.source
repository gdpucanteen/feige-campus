package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.social.service.ScoreRecordService;
import com.feige.service.domain.user.entity.Sign;
import com.feige.service.domain.user.mapper.SignMapper;
import com.feige.service.domain.user.service.UserLevelService;
import com.feige.service.domain.user.service.impl.SignServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * SignServiceImpl.dailySign 全分支：今日已签、连续天数档次、并发冲突、成长值异常吞掉
 */
class SignServiceImplCoverage2Test extends MybatisPlusTestBase {

    @Mock private ScoreRecordService scoreRecordService;
    @Mock private UserLevelService userLevelService;
    @Mock private SignMapper mapper;
    @Mock private org.springframework.data.redis.core.StringRedisTemplate redis;
    @Mock private org.springframework.data.redis.core.ValueOperations<String, String> valueOps;

    private SignServiceImpl service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        // BUG-6修复: SignServiceImpl 新增 StringRedisTemplate 构造参数（当日签到原子标记）
        service = spy(new SignServiceImpl(scoreRecordService, userLevelService, redis));
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        lenient().when(redis.opsForValue()).thenReturn(valueOps);
        // BUG-6修复: dailySign 使用 SET NX EX 原子占位；Mockito 对 Boolean 返回值默认给出 false
        // （被判为"已占位"直接抛"今日已签到"），必须显式桩化为占位成功
        lenient().when(valueOps.setIfAbsent(any(), any(), any(Duration.class))).thenReturn(true);
    }

    private Sign sign(Integer consecutiveDays) {
        Sign s = new Sign();
        s.setUserId("u1");
        s.setConsecutiveDays(consecutiveDays);
        s.setRewardScore(1);
        return s;
    }

    @Test
    void dailySign_alreadySignedToday_throws() {
        doReturn(sign(1)).when(service).getOne(any(Wrapper.class));
        assertThrows(BusinessException.class, () -> service.dailySign("u1"));
    }

    @Test
    void dailySign_consecutiveTiers() {
        // 无昨天记录 → 1 天 → reward 1
        doReturn(null).when(service).getOne(any(Wrapper.class));
        when(mapper.insert(any(Sign.class))).thenReturn(1);
        Map<String, Object> r = service.dailySign("u1");
        assertEquals(1, r.get("rewardScore"));
        assertEquals(1, r.get("consecutiveDays"));
        verify(scoreRecordService).addScore(eq("u1"), eq(6), isNull(), eq(1));
        verify(userLevelService).addGrowth(eq("u1"), eq(3), eq("signin"), eq(1));
    }

    @Test
    void dailySign_consecutive3_and7() {
        // 第一次 getOne（今日检查）→ null；第二次（昨日）→ 2 天 → 今天 3 天 → reward 2
        doReturn(null).doReturn(sign(2)).when(service).getOne(any(Wrapper.class));
        when(mapper.insert(any(Sign.class))).thenReturn(1);
        assertEquals(2, service.dailySign("u1").get("rewardScore"));

        // 昨天 6 天 → 今天 7 天 → reward 3
        doReturn(null).doReturn(sign(6)).when(service).getOne(any(Wrapper.class));
        assertEquals(3, service.dailySign("u1").get("rewardScore"));

        // 昨天 consecutiveDays 为 null → 1 天
        doReturn(null).doReturn(sign(null)).when(service).getOne(any(Wrapper.class));
        assertEquals(1, service.dailySign("u1").get("rewardScore"));
    }

    @Test
    void dailySign_duplicateKeyConcurrent_throws() {
        doReturn(null).when(service).getOne(any(Wrapper.class));
        doThrow(new DuplicateKeyException("dup")).when(mapper).insert(any(Sign.class));
        assertThrows(BusinessException.class, () -> service.dailySign("u1"));
    }

    @Test
    void dailySign_growthFailureSwallowed() {
        doReturn(null).when(service).getOne(any(Wrapper.class));
        when(mapper.insert(any(Sign.class))).thenReturn(1);
        doThrow(new RuntimeException("level down")).when(userLevelService).addGrowth(anyString(), anyInt(), anyString(), anyInt());
        Map<String, Object> r = service.dailySign("u1");
        assertNotNull(r.get("signTime"));
    }

    @Test
    void getSignStatus_bothPresentAndAbsent() {
        doReturn(sign(5)).when(service).getOne(any(Wrapper.class));
        Map<String, Object> r = service.getSignStatus("u1");
        assertEquals(true, r.get("signedToday"));
        assertEquals(5, r.get("consecutiveDays"));

        doReturn(null).when(service).getOne(any(Wrapper.class));
        r = service.getSignStatus("u1");
        assertEquals(false, r.get("signedToday"));
        assertEquals(0, r.get("consecutiveDays"));
    }
}
