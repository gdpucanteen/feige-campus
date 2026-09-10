package com.feige.service;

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
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class LotteryServiceCoverageTest extends MybatisPlusTestBase {
    @Mock private LotteryActivityMapper activityMapper;
    @Mock private LotteryPrizeMapper prizeMapper;
    @Mock private LotteryParticipantMapper participantMapper;
    @Mock private ContentService contentService;
    private LotteryServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new LotteryServiceImpl(prizeMapper, participantMapper, contentService);
        ReflectionTestUtils.setField(service, "baseMapper", activityMapper);
    }

    private LotteryActivity activity(int state) {
        return new LotteryActivity().setLotteryId("l1").setContentId("c1").setSchoolId(1)
                .setUserId("owner").setTitle("draw").setState(state).setMinParticipants(1);
    }

    @Test
    void creationParsesDatesAndSafelyConvertsPrizeFields() {
        when(activityMapper.insert(any(LotteryActivity.class))).thenReturn(1);
        when(prizeMapper.insert(any(LotteryPrize.class))).thenReturn(1);
        // BUG-12修复: 校验帖子存在且归属当前用户，一帖一抽奖查重需通过
        when(contentService.getContentById(anyString())).thenAnswer(inv ->
                new com.feige.service.domain.content.entity.Content()
                        .setContentId(inv.getArgument(0)).setUserId("owner"));
        when(activityMapper.selectCount(any())).thenReturn(0L);
        List<Map<String, Object>> prizes = List.of(new java.util.HashMap<>(Map.of(
                "prizeLevel", "1", "prizeName", "first", "prizeDesc", "desc",
                "prizeImage", 123, "winnerCount", 2L, "sortOrder", "bad")));
        String id = service.createLottery("owner", "c1", 1, "draw", "d", "all", null,
                "2030-01-02 03:04:05", prizes);
        assertNotNull(id);
        verify(prizeMapper).insert(argThat((LotteryPrize p) -> p.getPrizeLevel() == 1
                && p.getWinnerCount() == 2 && "123".equals(p.getPrizeImage()) && p.getSortOrder() == null));

        assertDoesNotThrow(() -> service.createLottery("owner", "c2", 1, "iso", null, null, 2,
                "2030-01-02T03:04:05", null));
        assertThrows(BusinessException.class, () -> service.createLottery("owner", "c3", 1, "bad", null, null,
                1, "not-a-date", null));
    }

    @Test
    void creationRequiresTenantSchool() {
        assertThrows(BusinessException.class, () -> service.createLottery("owner", "c4", null, "draw",
                null, null, 1, null, null));
    }

    @Test
    void participationRejectsExpiredDuplicateAndConcurrentClosure() {
        when(activityMapper.selectById("missing")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.participate("missing", "u1"));
        when(activityMapper.selectById("ended")).thenReturn(activity(1));
        assertThrows(BusinessException.class, () -> service.participate("ended", "u1"));
        when(activityMapper.selectById("expired")).thenReturn(activity(0).setDeadline(LocalDateTime.now().minusSeconds(1)));
        assertThrows(BusinessException.class, () -> service.participate("expired", "u1"));

        when(activityMapper.selectById("duplicate")).thenReturn(activity(0));
        when(participantMapper.selectCount(any())).thenReturn(1L);
        assertThrows(BusinessException.class, () -> service.participate("duplicate", "u1"));

        when(activityMapper.selectById("race-insert")).thenReturn(activity(0));
        when(participantMapper.selectCount(any())).thenReturn(0L);
        doThrow(new DuplicateKeyException("duplicate")).when(participantMapper).insert(any(LotteryParticipant.class));
        assertThrows(BusinessException.class, () -> service.participate("race-insert", "u1"));

        reset(participantMapper);
        when(activityMapper.selectById("race-state")).thenReturn(activity(0));
        when(participantMapper.selectCount(any())).thenReturn(0L);
        when(participantMapper.insert(any(LotteryParticipant.class))).thenReturn(1);
        when(activityMapper.update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.participate("race-state", "u1"));

        when(activityMapper.selectById("ok")).thenReturn(activity(0));
        when(activityMapper.update(isNull(), any())).thenReturn(1);
        assertDoesNotThrow(() -> service.participate("ok", "u1"));
    }

    @Test
    void drawLotteryEnforcesOwnershipLockAndMinimumParticipants() {
        when(activityMapper.selectById("missing")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.drawLottery("missing", "owner"));
        when(activityMapper.selectById("forbidden")).thenReturn(activity(0));
        assertThrows(BusinessException.class, () -> service.drawLottery("forbidden", "other"));
        when(activityMapper.selectById("locked")).thenReturn(activity(0));
        when(activityMapper.update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.drawLottery("locked", "owner"));

        when(activityMapper.selectById("few")).thenReturn(activity(0).setMinParticipants(2));
        when(activityMapper.update(isNull(), any())).thenReturn(1);
        when(prizeMapper.selectList(any())).thenReturn(List.of());
        when(participantMapper.selectList(any())).thenReturn(List.of(new LotteryParticipant().setId("p1")));
        assertThrows(BusinessException.class, () -> service.drawLottery("few", "owner"));
        verify(activityMapper, atLeast(2)).update(isNull(), any());
    }

    @Test
    void drawLotteryAssignsEachParticipantAtMostOnceAndReturnsWinners() {
        when(activityMapper.selectById("l1")).thenReturn(activity(0));
        when(activityMapper.update(isNull(), any())).thenReturn(1);
        LotteryPrize first = new LotteryPrize().setPrizeId("pr1").setPrizeLevel(1).setPrizeName("first").setWinnerCount(2);
        LotteryPrize second = new LotteryPrize().setPrizeId("pr2").setPrizeLevel(2).setPrizeName("second").setWinnerCount(null);
        when(prizeMapper.selectList(any())).thenReturn(List.of(first, second));
        List<LotteryParticipant> participants = new java.util.ArrayList<>(List.of(
                new LotteryParticipant().setId("p1").setUserId("u1"),
                new LotteryParticipant().setId("p2").setUserId("u2")));
        when(participantMapper.selectList(any())).thenReturn(participants);
        when(participantMapper.update(isNull(), any())).thenReturn(2);
        Map<String, Object> result = service.drawLottery("l1", "owner");
        assertEquals(2, result.get("totalWinners"));
        assertEquals(2, ((List<?>) result.get("winners")).size());
        // V41: 1 次批量标记中奖 + 2 次逐中奖者签发领奖核销码 = 3 次 update
        verify(participantMapper, times(3)).update(isNull(), any());
        verify(activityMapper, times(2)).update(isNull(), any());
    }

    @Test
    void queriesCancellationAndParticipationExposeState() {
        when(activityMapper.selectOne(any(), anyBoolean())).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.getLotteryByContentId("missing"));
        LotteryActivity lottery = activity(0);
        List<LotteryPrize> prizes = List.of(new LotteryPrize().setPrizeId("p1"));
        when(activityMapper.selectOne(any(), anyBoolean())).thenReturn(lottery);
        when(prizeMapper.selectList(any())).thenReturn(prizes);
        assertSame(lottery, service.getLotteryByContentId("c1").get("activity"));
        assertSame(prizes, service.getPrizes("l1"));

        when(activityMapper.selectById("missing")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.cancelLottery("missing", "owner"));
        when(activityMapper.selectById("other")).thenReturn(lottery);
        assertThrows(BusinessException.class, () -> service.cancelLottery("other", "other"));
        when(activityMapper.selectById("race")).thenReturn(lottery);
        when(activityMapper.update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.cancelLottery("race", "owner"));
        when(activityMapper.selectById("ok")).thenReturn(lottery);
        when(activityMapper.update(isNull(), any())).thenReturn(1);
        assertDoesNotThrow(() -> service.cancelLottery("ok", "owner"));

        when(participantMapper.selectCount(any())).thenReturn(1L, 0L);
        assertTrue(service.checkParticipated("l1", "u1"));
        assertFalse(service.checkParticipated("l1", "u2"));
    }

    @Test
    void tenantAwareOperationsRejectMissingAndForeignSchool() {
        when(activityMapper.selectById("l1")).thenReturn(activity(0));
        assertThrows(BusinessException.class, () -> service.participate("l1", "u1", null));
        assertThrows(BusinessException.class, () -> service.participate("l1", "u1", 2));
        assertThrows(BusinessException.class, () -> service.drawLottery("l1", "owner", 2));
        assertThrows(BusinessException.class, () -> service.getPrizes("l1", 2));
        assertThrows(BusinessException.class, () -> service.cancelLottery("l1", "owner", 2));
        assertThrows(BusinessException.class, () -> service.checkParticipated("l1", "u1", 2));
    }

    @Test
    void tenantAwareQueriesDelegateAfterMatchingSchool() {
        LotteryActivity lottery = activity(0);
        when(activityMapper.selectById("l1")).thenReturn(lottery);
        when(activityMapper.selectOne(any(), anyBoolean())).thenReturn(lottery);
        List<LotteryPrize> prizes = List.of(new LotteryPrize().setPrizeId("p1"));
        when(prizeMapper.selectList(any())).thenReturn(prizes);
        when(participantMapper.selectCount(any())).thenReturn(1L);

        assertSame(prizes, service.getPrizes("l1", 1));
        assertSame(lottery, service.getLotteryByContentId("c1", 1).get("activity"));
        assertTrue(service.checkParticipated("l1", "u1", 1));
    }

    @Test
    void creationConvertsUnsupportedPrizeTypesToNull() {
        when(activityMapper.insert(any(LotteryActivity.class))).thenReturn(1);
        when(prizeMapper.insert(any(LotteryPrize.class))).thenReturn(1);
        // BUG-12修复: 校验帖子存在且归属当前用户，一帖一抽奖查重需通过
        when(contentService.getContentById(anyString())).thenAnswer(inv ->
                new com.feige.service.domain.content.entity.Content()
                        .setContentId(inv.getArgument(0)).setUserId("owner"));
        when(activityMapper.selectCount(any())).thenReturn(0L);
        Map<String, Object> unsupported = new java.util.HashMap<>();
        unsupported.put("prizeLevel", Boolean.TRUE);
        unsupported.put("winnerCount", new Object());
        unsupported.put("sortOrder", null);
        assertDoesNotThrow(() -> service.createLottery("owner", "c1", 1, "draw", null,
                null, 1, null, List.of(unsupported)));
        verify(prizeMapper).insert(argThat((LotteryPrize prize) -> prize.getPrizeLevel() == null
                && prize.getWinnerCount() == null && prize.getSortOrder() == null));
    }

}
