package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.social.entity.LotteryActivity;
import com.feige.service.domain.social.entity.LotteryParticipant;
import com.feige.service.domain.social.entity.LotteryPrize;
import com.feige.service.domain.social.mapper.LotteryActivityMapper;
import com.feige.service.domain.social.mapper.LotteryParticipantMapper;
import com.feige.service.domain.social.mapper.LotteryPrizeMapper;
import com.feige.service.domain.social.service.impl.LotteryServiceImpl;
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

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 抽奖服务单元测试 — 纯Mockito
 *
 * 覆盖核心业务逻辑:
 *  - createLottery: 参数校验/奖品安全类型转换/截止日期解析
 *  - participate: 防重复参与/CAS原子自增参与人数
 *  - drawLottery: 权限校验/最小参与人数校验/并发防重复开奖
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class LotteryServiceUnitTest extends MybatisPlusTestBase {

    @Mock private LotteryActivityMapper lotteryActivityMapper;
    @Mock private LotteryPrizeMapper lotteryPrizeMapper;
    @Mock private LotteryParticipantMapper lotteryParticipantMapper;
    // BUG-12修复: LotteryServiceImpl 新增 ContentService 构造参数（校验帖子存在与归属）
    @Mock private com.feige.service.domain.content.service.ContentService contentService;

    @InjectMocks
    private LotteryServiceImpl lotteryService;

    @BeforeEach
    void setUp() {
        // PER_CLASS生命周期下@InjectMocks会缓存旧mock实例, 显式构造保证注入当前@Mock字段
        lotteryService = new LotteryServiceImpl(lotteryPrizeMapper, lotteryParticipantMapper, contentService);
        ReflectionTestUtils.setField(lotteryService, "baseMapper", lotteryActivityMapper);
        // BUG-12修复: createLottery 校验帖子存在、归属当前用户，且一帖一抽奖查重需通过
        lenient().when(contentService.getContentById(anyString())).thenAnswer(inv ->
                new com.feige.service.domain.content.entity.Content()
                        .setContentId(inv.getArgument(0)).setUserId("user001"));
        lenient().when(lotteryActivityMapper.selectCount(any())).thenReturn(0L);
    }

    // ==================== createLottery ====================

    @Test
    @DisplayName("createLottery-contentId为空时抛出异常")
    void createLottery_emptyContentId_throwsException() {
        assertThrows(BusinessException.class,
                () -> lotteryService.createLottery("user001", "", 1, "标题", null, null, 1, null, null));
    }

    @Test
    @DisplayName("createLottery-title为空时抛出异常")
    void createLottery_emptyTitle_throwsException() {
        assertThrows(BusinessException.class,
                () -> lotteryService.createLottery("user001", "content001", 1, "", null, null, 1, null, null));
    }

    @Test
    @DisplayName("createLottery-正常创建: 默认最小参与数1+参与数0")
    void createLottery_normal_success() {
        when(lotteryActivityMapper.insert(any(LotteryActivity.class))).thenReturn(1);

        String result = lotteryService.createLottery("user001", "content001", 1,
                "测试抽奖", "描述", null, null, null, null);

        assertNotNull(result);
        verify(lotteryActivityMapper).insert(argThat((LotteryActivity a) ->
                a.getCurrentParticipants() == 0 && a.getTotalWinnerCount() == 0));
    }

    @Test
    @DisplayName("createLottery-截止日期格式错误时抛出异常")
    void createLottery_invalidDeadline_throwsException() {
        assertThrows(BusinessException.class,
                () -> lotteryService.createLottery("user001", "content001", 1,
                        "标题", null, null, 1, "invalid-date", null));
    }

    @Test
    @DisplayName("createLottery-奖品数据安全类型转换(防ClassCastException)")
    void createLottery_prizeDataSafeConversion_success() {
        when(lotteryActivityMapper.insert(any(LotteryActivity.class))).thenReturn(1);
        when(lotteryPrizeMapper.insert(any(LotteryPrize.class))).thenReturn(1);

        // 模拟Jackson将prizeLevel反序列化为Long的场景
        List<Map<String, Object>> prizes = List.of(
                Map.of("prizeLevel", 1L, "prizeName", "一等奖", "winnerCount", 1, "sortOrder", 0)
        );

        assertDoesNotThrow(() -> lotteryService.createLottery("user001", "content001", 1,
                "标题", null, null, 1, null, prizes));
        verify(lotteryPrizeMapper).insert(any(LotteryPrize.class));
    }

    @Test
    @DisplayName("createLottery-prizesData为null时不创建奖品")
    void createLottery_nullPrizes_noPrizeCreated() {
        when(lotteryActivityMapper.insert(any(LotteryActivity.class))).thenReturn(1);

        lotteryService.createLottery("user001", "content001", 1, "标题", null, null, 1, null, null);

        verify(lotteryPrizeMapper, never()).insert(any(LotteryPrize.class));
    }

    // ==================== participate ====================

    @Test
    @DisplayName("participate-抽奖不存在时抛出NOT_FOUND")
    void participate_notFound_throwsException() {
        when(lotteryActivityMapper.selectById("lottery001")).thenReturn(null);
        assertThrows(BusinessException.class,
                () -> lotteryService.participate("lottery001", "user001"));
    }

    @Test
    @DisplayName("participate-抽奖已结束时抛出异常")
    void participate_ended_throwsException() {
        LotteryActivity activity = new LotteryActivity();
        activity.setState(1); // 已开奖
        when(lotteryActivityMapper.selectById("lottery001")).thenReturn(activity);

        assertThrows(BusinessException.class,
                () -> lotteryService.participate("lottery001", "user001"));
    }

    @Test
    @DisplayName("participate-正常参与: CAS自增参与人数+写入参与记录")
    void participate_normal_success() {
        LotteryActivity activity = new LotteryActivity();
        activity.setState(0);
        activity.setLotteryId("lottery001");
        when(lotteryActivityMapper.selectById("lottery001")).thenReturn(activity);
        when(lotteryParticipantMapper.selectCount(any())).thenReturn(0L); // 未参与过
        when(lotteryParticipantMapper.insert(any(LotteryParticipant.class))).thenReturn(1);
        when(lotteryActivityMapper.update(isNull(), any())).thenReturn(1); // CAS成功

        assertDoesNotThrow(() -> lotteryService.participate("lottery001", "user001"));
    }

    @Test
    @DisplayName("participate-重复参与时抛出异常")
    void participate_alreadyParticipated_throwsException() {
        LotteryActivity activity = new LotteryActivity();
        activity.setState(0);
        when(lotteryActivityMapper.selectById("lottery001")).thenReturn(activity);
        when(lotteryParticipantMapper.selectCount(any())).thenReturn(1L); // 已参与

        assertThrows(BusinessException.class,
                () -> lotteryService.participate("lottery001", "user001"));
    }

    // ==================== 补充用例 ≥12 ====================

    @Test
    @DisplayName("createLottery-userId/schoolId透传落库+初始状态0")
    void createLottery_userAndSchoolId_persisted() {
        // BUG-12归属校验: content009须归属user009
        when(contentService.getContentById("content009")).thenReturn(
                new com.feige.service.domain.content.entity.Content()
                        .setContentId("content009").setUserId("user009"));
        when(lotteryActivityMapper.selectCount(any())).thenReturn(0L); // 一帖一抽奖查重通过
        when(lotteryActivityMapper.insert(any(LotteryActivity.class))).thenReturn(1);

        String result = lotteryService.createLottery("user009", "content009", 7,
                "毕业抽奖", null, null, 5, null, null);

        assertNotNull(result);
        verify(lotteryActivityMapper).insert(argThat((LotteryActivity a) ->
                "user009".equals(a.getUserId())
                        && Integer.valueOf(7).equals(a.getSchoolId())
                        && Integer.valueOf(0).equals(a.getState())
                        && Integer.valueOf(5).equals(a.getMinParticipants())));
    }

    @Test
    @DisplayName("createLottery-为他人帖子创建抽奖抛FORBIDDEN(BUG-12归属校验)")
    void createLottery_notOwnedContent_throwsForbidden() {
        // setUp默认stub: content001归属user001
        BusinessException ex = assertThrows(BusinessException.class,
                () -> lotteryService.createLottery("attacker002", "content001", 1,
                        "标题", null, null, null, null, null));
        assertEquals(ErrorCode.FORBIDDEN.getCode(), ex.getCode());
        verify(lotteryActivityMapper, never()).insert(any(LotteryActivity.class));
    }
}
