package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.domain.social.entity.ScoreRecord;
import com.feige.service.domain.social.mapper.ScoreRecordMapper;
import com.feige.service.domain.social.service.impl.ScoreRecordServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.*;

/**
 * 积分服务单元测试 — 纯Mockito @InjectMocks
 *
 * 覆盖核心业务逻辑:
 *  - addScore: 新增积分(含FOR UPDATE行锁)
 *  - getUserScore: 查询当前积分(含null安全处理)
 *  - redeemScore: 兑换扣减积分(含余额不足校验)
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class ScoreRecordServiceUnitTest extends MybatisPlusTestBase {

    @Mock
    private ScoreRecordMapper scoreRecordMapper;

    @InjectMocks
    private ScoreRecordServiceImpl scoreRecordService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(scoreRecordService, "baseMapper", scoreRecordMapper);
    }

    // ==================== addScore ====================

    @Test
    @DisplayName("addScore-正常增加积分: 当前100+50=150")
    void addScore_normalAdd_calculatesCorrectly() {
        String userId = "user001";
        ScoreRecord latest = new ScoreRecord();
        latest.setNewScore(100);

        lenient().when(scoreRecordMapper.selectOne(any(), anyBoolean())).thenReturn(latest);
        lenient().when(scoreRecordMapper.insert(any(ScoreRecord.class))).thenReturn(1);

        assertDoesNotThrow(() -> scoreRecordService.addScore(userId, 1, "post001", 50));

        verify(scoreRecordMapper).insert(argThat((ScoreRecord record) ->
                record.getNewScore() == 150 && record.getChangeNum() == 50));
    }

    @Test
    @DisplayName("addScore-无历史记录时从0开始: 0+30=30")
    void addScore_noHistory_startsFromZero() {
        String userId = "user001";
        lenient().when(scoreRecordMapper.selectOne(any(), anyBoolean())).thenReturn(null);
        lenient().when(scoreRecordMapper.insert(any(ScoreRecord.class))).thenReturn(1);

        assertDoesNotThrow(() -> scoreRecordService.addScore(userId, 1, "post001", 30));

        verify(scoreRecordMapper).insert(argThat((ScoreRecord record) -> record.getNewScore() == 30));
    }

    @Test
    @DisplayName("addScore-newScore为null时不NPE: 视为0")
    void addScore_nullNewScore_treatedAsZero() {
        String userId = "user001";
        ScoreRecord latest = new ScoreRecord();
        latest.setNewScore(null); // Bug#90场景

        lenient().when(scoreRecordMapper.selectOne(any(), anyBoolean())).thenReturn(latest);
        lenient().when(scoreRecordMapper.insert(any(ScoreRecord.class))).thenReturn(1);

        assertDoesNotThrow(() -> scoreRecordService.addScore(userId, 1, "post001", 20));

        verify(scoreRecordMapper).insert(argThat((ScoreRecord record) -> record.getNewScore() == 20));
    }

    @Test
    @DisplayName("addScore-负分不允许低于0: 10+(-20)=0")
    void addScore_negativeResult_clampedToZero() {
        String userId = "user001";
        ScoreRecord latest = new ScoreRecord();
        latest.setNewScore(10);

        lenient().when(scoreRecordMapper.selectOne(any(), anyBoolean())).thenReturn(latest);
        lenient().when(scoreRecordMapper.insert(any(ScoreRecord.class))).thenReturn(1);

        scoreRecordService.addScore(userId, 2, "deduct001", -20);

        verify(scoreRecordMapper).insert(argThat((ScoreRecord record) -> record.getNewScore() == 0));
    }

    // ==================== getUserScore ====================

    @Test
    @DisplayName("getUserScore-有记录时返回最新积分")
    void getUserScore_hasRecord_returnsLatest() {
        String userId = "user001";
        ScoreRecord latest = new ScoreRecord();
        latest.setNewScore(250);

        lenient().when(scoreRecordMapper.selectOne(any(), anyBoolean())).thenReturn(latest);

        assertEquals(250, scoreRecordService.getUserScore(userId));
    }

    @Test
    @DisplayName("getUserScore-无记录时返回0")
    void getUserScore_noRecord_returnsZero() {
        lenient().when(scoreRecordMapper.selectOne(any(), anyBoolean())).thenReturn(null);
        assertEquals(0, scoreRecordService.getUserScore("user001"));
    }

    @Test
    @DisplayName("getUserScore-newScore为null时返回0(Bug#90防护)")
    void getUserScore_nullNewScore_returnsZero() {
        ScoreRecord latest = new ScoreRecord();
        latest.setNewScore(null);
        lenient().when(scoreRecordMapper.selectOne(any(), anyBoolean())).thenReturn(latest);
        assertEquals(0, scoreRecordService.getUserScore("user001"));
    }

    // ==================== redeemScore ====================

    @Test
    @DisplayName("redeemScore-积分充足时正常扣减: 200-50=150")
    void redeemScore_sufficientBalance_deductsCorrectly() {
        String userId = "user001";
        ScoreRecord latest = new ScoreRecord();
        latest.setNewScore(200);

        lenient().when(scoreRecordMapper.selectOne(any(), anyBoolean())).thenReturn(latest);
        lenient().when(scoreRecordMapper.insert(any(ScoreRecord.class))).thenReturn(1);

        assertDoesNotThrow(() -> scoreRecordService.redeemScore(userId, 50, "兑换商品"));

        verify(scoreRecordMapper).insert(argThat((ScoreRecord record) ->
                record.getNewScore() == 150 && record.getChangeNum() == -50));
    }

    @Test
    @DisplayName("redeemScore-积分不足时抛出BusinessException")
    void redeemScore_insufficientBalance_throwsException() {
        String userId = "user001";
        ScoreRecord latest = new ScoreRecord();
        latest.setNewScore(30);

        lenient().when(scoreRecordMapper.selectOne(any(), anyBoolean())).thenReturn(latest);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> scoreRecordService.redeemScore(userId, 50, "兑换商品"));
        assertTrue(ex.getMessage().contains("积分不足"));
    }

    @Test
    @DisplayName("redeemScore-积分恰好够时正常扣减: 50-50=0")
    void redeemScore_exactBalance_deductsToZero() {
        String userId = "user001";
        ScoreRecord latest = new ScoreRecord();
        latest.setNewScore(50);

        lenient().when(scoreRecordMapper.selectOne(any(), anyBoolean())).thenReturn(latest);
        lenient().when(scoreRecordMapper.insert(any(ScoreRecord.class))).thenReturn(1);

        scoreRecordService.redeemScore(userId, 50, "兑换商品");

        verify(scoreRecordMapper).insert(argThat((ScoreRecord record) -> record.getNewScore() == 0));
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
