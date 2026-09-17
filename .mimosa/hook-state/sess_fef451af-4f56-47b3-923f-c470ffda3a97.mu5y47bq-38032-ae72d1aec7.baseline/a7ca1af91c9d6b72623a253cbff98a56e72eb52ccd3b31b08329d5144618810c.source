package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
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
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * V8-R1修复(dim-offensive A-3, P1)专项: clawbackScore 退款积分冲销。
 * <ul>
 *   <li>CAS 余额充足 → 扣回并落 actionType=10 流水(changeNum=-points)；</li>
 *   <li>余额不足 → 不扣分、不清零、返回 false(调用方落人工补偿)；</li>
 *   <li>同一退款流水号幂等(重复回调只冲销一次)；</li>
 *   <li>points&lt;=0 视为无可冲销项，按成功处理。</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class ScoreRecordRefundClawbackTest extends MybatisPlusTestBase {

    @Mock private ScoreRecordMapper scoreRecordMapper;
    @Mock private UserService userService;
    @Mock private RedisTemplate<String, String> redisTemplate;

    private ScoreRecordServiceImpl service;

    @BeforeEach
    void setUp() {
        service = org.mockito.Mockito.spy(new ScoreRecordServiceImpl(userService, redisTemplate));
        ReflectionTestUtils.setField(service, "baseMapper", scoreRecordMapper);
        lenient().when(scoreRecordMapper.selectCount(any())).thenReturn(0L);
    }

    private User user(int scores) {
        User u = new User();
        u.setUserId("u1");
        u.setScores(scores);
        return u;
    }

    @Test
    @DisplayName("冲销成功: CAS 扣减 User.scores 并落 actionType=10 负数流水")
    void clawbackSuccessDeductsAndRecords() {
        when(scoreRecordMapper.selectCount(any())).thenReturn(0L);
        // clawbackScore 仅在 CAS 扣减后重读一次权威余额(1000-300=700)
        when(userService.getById("u1")).thenReturn(user(700));
        when(userService.update(any(Wrapper.class))).thenReturn(true);
        when(scoreRecordMapper.insert(any(ScoreRecord.class))).thenReturn(1);

        boolean result = service.clawbackScore("u1", 300, "recharge_o1_R1");

        assertTrue(result);
        verify(userService).update(any(Wrapper.class));
        org.mockito.ArgumentCaptor<ScoreRecord> captor = org.mockito.ArgumentCaptor.forClass(ScoreRecord.class);
        verify(scoreRecordMapper).insert(captor.capture());
        ScoreRecord record = captor.getValue();
        assertEquals(10, record.getActionType());
        assertEquals(-300, record.getChangeNum());
        assertEquals("recharge_o1_R1", record.getRelatedId());
        assertEquals(700, record.getNewScore().intValue());
    }

    @Test
    @DisplayName("余额不足: CAS 未命中 → 积分不清零、不落流水、返回 false")
    void clawbackInsufficientKeepsScoreAndReturnsFalse() {
        when(userService.update(any(Wrapper.class))).thenReturn(false);

        boolean result = service.clawbackScore("u1", 300, "recharge_o1_R1");

        assertFalse(result);
        verify(scoreRecordMapper, never()).insert(any(ScoreRecord.class));
    }

    @Test
    @DisplayName("幂等: 同一退款流水已存在冲销流水 → 返回 true 且不再扣分")
    void clawbackIdempotentPerRefundFlow() {
        when(scoreRecordMapper.selectCount(any())).thenReturn(1L);

        boolean result = service.clawbackScore("u1", 300, "recharge_o1_R1");

        assertTrue(result);
        verify(userService, never()).update(any(Wrapper.class));
        verify(scoreRecordMapper, never()).insert(any(ScoreRecord.class));
    }

    @Test
    @DisplayName("points<=0: 无可冲销项，按成功处理(不落补偿)")
    void clawbackNonPositivePointsTreatedAsSuccess() {
        assertTrue(service.clawbackScore("u1", 0, "recharge_o1_R1"));
        assertTrue(service.clawbackScore("u1", -5, "recharge_o1_R1"));
        verify(userService, never()).update(any(Wrapper.class));
        verify(scoreRecordMapper, never()).insert(any(ScoreRecord.class));
    }
}
