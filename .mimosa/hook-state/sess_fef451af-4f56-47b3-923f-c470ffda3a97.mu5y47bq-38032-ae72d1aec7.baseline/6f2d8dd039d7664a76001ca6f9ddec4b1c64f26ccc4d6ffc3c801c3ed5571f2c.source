package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.social.entity.LotteryActivity;
import com.feige.service.domain.social.entity.LotteryParticipant;
import com.feige.service.domain.social.entity.LotteryPrize;
import com.feige.service.domain.social.mapper.LotteryActivityMapper;
import com.feige.service.domain.social.mapper.LotteryParticipantMapper;
import com.feige.service.domain.social.mapper.LotteryPrizeMapper;
import com.feige.service.domain.social.service.impl.LotteryServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * LotteryServiceImpl 剩余缺口：3 参数包装方法（tenant 校验 + 委托）与 ensureTenant 全分支
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class LotteryCoverage2Test extends MybatisPlusTestBase {
    @Mock private LotteryPrizeMapper prizeMapper;
    @Mock private LotteryParticipantMapper participantMapper;
    @Mock private LotteryActivityMapper mapper;
    @Mock private ContentService contentService;

    private LotteryServiceImpl service;

    @BeforeEach
    void setUp() {
        service = spy(new LotteryServiceImpl(prizeMapper, participantMapper, contentService));
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
    }

    private LotteryActivity activity(Integer schoolId, Integer state, String userId) {
        return new LotteryActivity()
                .setLotteryId("L1").setSchoolId(schoolId).setState(state).setUserId(userId)
                .setMinParticipants(1).setContentId("c1");
    }

    @Test
    void ensureTenant_allBranches() {
        // null activity → NOT_FOUND
        assertThrows(BusinessException.class,
                () -> service.getLotteryByContentId("c1", 1)); // getOne null → ensureTenant(null)

        // schoolId 非法
        when(mapper.selectById("L1")).thenReturn(activity(1, 0, "u1"));
        assertThrows(BusinessException.class, () -> service.getPrizes("L1", null));
        assertThrows(BusinessException.class, () -> service.getPrizes("L1", 0));

        // activity 无 school 范围
        when(mapper.selectById("L1")).thenReturn(activity(null, 0, "u1"));
        assertThrows(BusinessException.class, () -> service.getPrizes("L1", 1));

        // 学校不匹配
        when(mapper.selectById("L1")).thenReturn(activity(1, 0, "u1"));
        assertThrows(BusinessException.class, () -> service.getPrizes("L1", 2));
    }

    @Test
    void participate_withSchool_delegates() {
        when(mapper.selectById("L1")).thenReturn(activity(1, 0, "u1"));
        when(participantMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
        when(participantMapper.insert(any(LotteryParticipant.class))).thenReturn(1);
        when(mapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
        service.participate("L1", "u9", 1);
        verify(participantMapper).insert(any(LotteryParticipant.class));

        // tenant 不匹配 → 拒绝且不委托
        assertThrows(BusinessException.class, () -> service.participate("L1", "u9", 99));
        verify(participantMapper, times(1)).insert(any(LotteryParticipant.class));
    }

    @Test
    void drawLottery_withSchool_delegates() {
        when(mapper.selectById("L1")).thenReturn(activity(1, 0, "owner1"));
        when(prizeMapper.selectList(any(Wrapper.class))).thenReturn(Collections.emptyList());
        LotteryParticipant p = new LotteryParticipant();
        p.setId("P1");
        p.setUserId("u1");
        when(participantMapper.selectList(any(Wrapper.class))).thenReturn(List.of(p));
        // CAS 锁成功
        when(mapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
        Map<String, Object> result = service.drawLottery("L1", "owner1", 1);
        assertEquals(0, result.get("totalWinners"));

        // 非创建者 → 拒绝
        when(mapper.selectById("L1")).thenReturn(activity(1, 0, "owner1"));
        assertThrows(BusinessException.class, () -> service.drawLottery("L1", "stranger", 1));
    }

    @Test
    void cancelLottery_withSchool_delegates() {
        when(mapper.selectById("L1")).thenReturn(activity(1, 0, "owner1"));
        when(mapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
        service.cancelLottery("L1", "owner1", 1);
        verify(mapper, atLeastOnce()).update(isNull(), any(Wrapper.class));

        // 已开奖无法取消
        when(mapper.selectById("L1")).thenReturn(activity(1, 1, "owner1"));
        when(mapper.update(isNull(), any(Wrapper.class))).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.cancelLottery("L1", "owner1", 1));
    }

    @Test
    void getLotteryByContentId_withSchool_tenantAndPrizes() {
        // BUG-12修复: getOne 改为两参 (wrapper, false) 不抛多行异常版本
        doReturn(activity(1, 0, "u1")).when(service).getOne(any(Wrapper.class), anyBoolean());
        LotteryPrize prize = new LotteryPrize().setLotteryId("L1").setPrizeLevel(1).setPrizeName("奖品A");
        when(prizeMapper.selectList(any(Wrapper.class))).thenReturn(List.of(prize));
        Map<String, Object> result = service.getLotteryByContentId("c1", 1);
        assertEquals("L1", ((LotteryActivity) result.get("activity")).getLotteryId());
        assertEquals(1, ((List<?>) result.get("prizes")).size());
    }

    @Test
    void createLottery_deadlineFormatFallbackAndInvalid() {
        when(mapper.insert(any(LotteryActivity.class))).thenReturn(1);
        // BUG-12修复: 校验帖子存在且归属当前用户，一帖一抽奖查重需通过
        when(contentService.getContentById("c1"))
                .thenReturn(new com.feige.service.domain.content.entity.Content()
                        .setContentId("c1").setUserId("u1"));
        when(mapper.selectCount(any(Wrapper.class))).thenReturn(0L);
        // "yyyy-MM-dd HH:mm:ss" 回退格式
        String id = service.createLottery("u1", "c1", 1, "标题", null, null, 2,
                "2026-12-31 23:59:59", Collections.emptyList());
        assertNotNull(id);
        // 完全非法格式 → 抛错
        assertThrows(BusinessException.class,
                () -> service.createLottery("u1", "c1", 1, "标题", null, null, 2,
                        "not-a-date", Collections.emptyList()));
        // 空 deadline
        service.createLottery("u1", "c1", 1, "标题", null, null, 2, null, Collections.emptyList());
    }
}
