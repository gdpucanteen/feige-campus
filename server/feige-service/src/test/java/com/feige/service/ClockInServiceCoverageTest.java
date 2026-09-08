package com.feige.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.event.PaymentCompletedEvent;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.social.entity.ClockInActivity;
import com.feige.service.domain.social.entity.ClockInRecord;
import com.feige.service.domain.social.mapper.ClockInActivityMapper;
import com.feige.service.domain.social.mapper.ClockInRecordMapper;
import com.feige.service.domain.social.service.impl.ClockInServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ClockInServiceCoverageTest extends MybatisPlusTestBase {
    @Mock private ClockInActivityMapper activityMapper;
    @Mock private ClockInRecordMapper recordMapper;
    @Mock private PaymentService paymentService;
    @Mock private WalletService walletService;
    @Mock private StringRedisTemplate redis;
    @Mock private ListOperations<String, String> listOps;
    @Mock private org.springframework.data.redis.core.ValueOperations<String, String> valueOps;
    private ClockInServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new ClockInServiceImpl(activityMapper, recordMapper, paymentService, walletService, redis,
                new org.springframework.transaction.support.TransactionTemplate(
                        mock(org.springframework.transaction.PlatformTransactionManager.class)));
        lenient().when(redis.opsForList()).thenReturn(listOps);
        // BUG-15修复: payClockIn 使用 SET NX EX 分布式锁，占位需桩化为成功
        // （Mockito 对 Boolean 返回值默认给出 false，会被判为"请求处理中"直接拒绝）
        lenient().when(redis.opsForValue()).thenReturn(valueOps);
        lenient().when(valueOps.setIfAbsent(any(), any(), org.mockito.ArgumentMatchers.any(java.time.Duration.class)))
                .thenReturn(true);
    }

    @Test
    void activityLifecycleValidatesAndMapsFields() {
        assertThrows(BusinessException.class,
                () -> service.createActivity(new ClockInActivity().setActivityName(" ").setFee(BigDecimal.ZERO), "u1"));
        assertThrows(BusinessException.class,
                () -> service.createActivity(new ClockInActivity().setActivityName("a").setFee(new BigDecimal("-0.01")), "u1"));

        ClockInActivity created = service.createActivity(
                new ClockInActivity().setActivityName("7 day").setFee(BigDecimal.ZERO).setSchoolId(2), "u1");
        assertEquals("u1", created.getCreatorId());
        assertEquals(1, created.getState());
        assertNotNull(created.getId());
        verify(activityMapper).insert(created);

        ClockInActivity existing = new ClockInActivity().setId("a1").setActivityName("old").setFee(BigDecimal.ONE);
        when(activityMapper.selectById("a1")).thenReturn(existing);
        ClockInActivity updated = service.updateActivity("a1", new ClockInActivity()
                .setActivityName("new").setFee(new BigDecimal("2")).setTotalDays(7)
                .setRewardAmount(new BigDecimal("3")).setState(2));
        assertEquals("new", updated.getActivityName());
        assertEquals(7, updated.getTotalDays());
        assertEquals(2, updated.getState());
        verify(activityMapper).updateById(existing);

        when(activityMapper.selectById("missing")).thenReturn(null);
        assertThrows(BusinessException.class,
                () -> service.updateActivity("missing", new ClockInActivity()));
        when(activityMapper.deleteById("a1")).thenReturn(1);
        when(activityMapper.deleteById("missing")).thenReturn(0);
        assertTrue(service.deleteActivity("a1"));
        assertFalse(service.deleteActivity("missing"));
    }

    @Test
    void activityQueriesExposeMapperResults() {
        List<ClockInActivity> activities = List.of(new ClockInActivity().setId("a1"));
        when(activityMapper.selectList(any())).thenReturn(activities);
        assertSame(activities, service.getActivityList(3));
        when(activityMapper.selectById("a1")).thenReturn(activities.get(0));
        assertSame(activities.get(0), service.getActivityDetail("a1"));
        when(activityMapper.selectById("none")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.getActivityDetail("none"));

        List<ClockInRecord> records = List.of(new ClockInRecord().setId("r1"));
        when(recordMapper.selectList(any())).thenReturn(records);
        assertSame(records, service.getMyRecords("u1", "a1"));
        Page<ClockInRecord> page = new Page<>(2, 10);
        page.setRecords(records);
        page.setTotal(11);
        when(recordMapper.selectPage(any(), any())).thenReturn(page);
        Map<String, Object> all = service.getAllRecords("a1", 2, 10);
        assertEquals(records, all.get("records"));
        assertEquals(11L, all.get("total"));
        assertEquals(2L, all.get("pages"));
        when(recordMapper.selectOne(any())).thenReturn(records.get(0));
        assertSame(records.get(0), service.getRecordByPayOrderNum("pay-1"));
    }

    @Test
    void payClockInHandlesFreePaidDuplicateAndLimits() {
        ClockInActivity free = new ClockInActivity().setId("a1").setActivityName("free")
                .setFee(BigDecimal.ZERO).setTotalDays(3).setSchoolId(1);
        when(activityMapper.selectById("a1")).thenReturn(free);
        when(recordMapper.selectCount(any())).thenReturn(0L, 0L);
        doAnswer(inv -> null).when(recordMapper).insert(any(ClockInRecord.class));
        when(recordMapper.selectOne(any())).thenAnswer(inv -> {
            ClockInRecord r = new ClockInRecord().setId("r1").setState(0).setUserId("u1").setActivityId("a1").setDayIndex(1);
            return r;
        });
        when(recordMapper.update(isNull(), any())).thenReturn(1);
        Map<String, Object> freeResult = service.payClockIn("u1", "a1", "app");
        assertEquals(false, freeResult.get("needPay"));
        // BUG-5修复: dayIndex = max(全量最大day_index, 有效进度) + 1；selectOne 返回 dayIndex=1 → 第2天
        assertEquals(2, freeResult.get("dayIndex"));

        when(recordMapper.selectCount(any())).thenReturn(1L);
        assertThrows(BusinessException.class, () -> service.payClockIn("u1", "a1", "app"));

        ClockInActivity paid = new ClockInActivity().setId("a2").setActivityName("paid")
                .setFee(new BigDecimal("2.50")).setTotalDays(3).setSchoolId(1);
        when(activityMapper.selectById("a2")).thenReturn(paid);
        when(recordMapper.selectCount(any())).thenReturn(0L, 0L);
        PaymentService.PaymentResult pay = new PaymentService.PaymentResult("n", "s", "t", "RSA", "p", "order");
        when(paymentService.paymentByMiniApp(eq("app"), eq("u1"), eq(new BigDecimal("2.50")),
                anyString(), contains("paid"), eq("CLOCK_IN"))).thenReturn(pay);
        Map<String, Object> paidResult = service.payClockIn("u1", "a2", "app");
        assertEquals(true, paidResult.get("needPay"));
        assertSame(pay, paidResult.get("payInfo"));
        assertNotNull(paidResult.get("orderNum"));

        ClockInActivity oneDay = new ClockInActivity().setId("a3").setActivityName("one")
                .setFee(BigDecimal.ZERO).setTotalDays(1);
        when(activityMapper.selectById("a3")).thenReturn(oneDay);
        when(recordMapper.selectCount(any())).thenReturn(0L, 1L);
        assertThrows(BusinessException.class, () -> service.payClockIn("u1", "a3", "app"));
    }

    @Test
    void payClockInRetriesDuplicateKeyAndFailsAfterThreeAttempts() {
        ClockInActivity activity = new ClockInActivity().setId("a1").setActivityName("retry")
                .setFee(BigDecimal.ZERO).setTotalDays(5);
        when(activityMapper.selectById("a1")).thenReturn(activity);
        when(recordMapper.selectCount(any())).thenReturn(0L, 1L, 2L, 3L);
        doThrow(new DuplicateKeyException("duplicate")).when(recordMapper).insert(any(ClockInRecord.class));
        assertThrows(BusinessException.class, () -> service.payClockIn("u1", "a1", "app"));

        ClockInActivity limited = activity.setTotalDays(1);
        when(activityMapper.selectById("a1")).thenReturn(limited);
        when(recordMapper.selectCount(any())).thenReturn(0L, 1L);
        assertThrows(BusinessException.class, () -> service.payClockIn("u1", "a1", "app"));
    }

    @Test
    void confirmClockInCoversCasRewardAndFailureQueue() {
        service.confirmClockIn("u1", "a1", "missing");

        ClockInRecord already = new ClockInRecord().setId("r0").setUserId("u1").setActivityId("a1").setState(1);
        when(recordMapper.selectOne(any())).thenReturn(already);
        service.confirmClockIn("u1", "a1", "paid-0");
        verify(recordMapper, never()).update(isNull(), any());

        ClockInRecord record = new ClockInRecord().setId("r1").setUserId("u1").setActivityId("a1").setState(0).setDayIndex(2);
        ClockInActivity activity = new ClockInActivity().setId("a1").setActivityName("reward")
                .setTotalDays(2).setRewardAmount(new BigDecimal("5"));
        when(recordMapper.selectOne(any())).thenReturn(record);
        when(recordMapper.update(isNull(), any())).thenReturn(0);
        service.confirmClockIn("u1", "a1", "paid-1");

        when(recordMapper.update(isNull(), any())).thenReturn(1, 1);
        when(activityMapper.selectById("a1")).thenReturn(activity);
        when(recordMapper.selectCount(any())).thenReturn(2L);
        service.confirmClockIn("u1", "a1", "paid-1");
        verify(walletService).addBalanceInternal(eq("u1"), eq(new BigDecimal("5")), contains("打卡活动奖励"), eq("CLOCK_IN_REWARD"));

        when(recordMapper.update(isNull(), any())).thenReturn(1, 0);
        service.confirmClockIn("u1", "a1", "paid-2");

        when(recordMapper.update(isNull(), any())).thenReturn(1, 1);
        doThrow(new IllegalStateException("wallet unavailable")).when(walletService)
                .addBalanceInternal(anyString(), any(), anyString(), anyString());
        service.confirmClockIn("u1", "a1", "paid-3");
        verify(listOps).leftPush(eq("clock_in_reward_fail"), contains("wallet unavailable"));

        doThrow(new IllegalStateException("redis unavailable")).when(listOps)
                .leftPush(anyString(), anyString());
        service.confirmClockIn("u1", "a1", "paid-4");
    }

    @Test
    void paymentEventAndMaintenancePathsAreIdempotent() {
        service.handlePaymentCompleted(new PaymentCompletedEvent("o1", "u1", BigDecimal.ONE, "OTHER"));
        service.handlePaymentCompleted(new PaymentCompletedEvent("o1", "u1", BigDecimal.ONE, "CLOCK_IN"));
        ClockInRecord record = new ClockInRecord().setId("r1").setUserId("u1").setActivityId("a1");
        when(recordMapper.selectOne(any())).thenReturn(record);
        when(activityMapper.selectById("a1")).thenReturn(new ClockInActivity().setId("a1"));
        when(recordMapper.update(isNull(), any())).thenReturn(1);
        service.handlePaymentCompleted(new PaymentCompletedEvent("o1", "u1", BigDecimal.ONE, "CLOCK_IN"));
        verify(recordMapper, times(3)).selectOne(any());

        when(recordMapper.selectList(any())).thenReturn(List.of());
        assertEquals(0, service.cancelExpiredPendingRecords());
        ClockInRecord expired = new ClockInRecord().setId("expired");
        when(recordMapper.selectList(any())).thenReturn(List.of(expired));
        when(recordMapper.update(isNull(), any())).thenReturn(1);
        assertEquals(1, service.cancelExpiredPendingRecords());
        verify(recordMapper, atLeastOnce()).update(isNull(), any());
    }

    @Test
    void retryFailedRewardsProcessesSkipsAndRequeuesMalformedRecords() {
        String valid = "{\"recordId\":\"r1\",\"userId\":\"u1\",\"activityId\":\"a1\",\"amount\":\"2.50\"}";
        when(listOps.rightPop("clock_in_reward_fail")).thenReturn(valid, "{bad", null);
        // BUG-2/BUG-3修复: 补发前校验 state==1 且 rewardStatus==1，且需 CAS(1→2) 抢占成功后同事务入账
        when(recordMapper.selectById("r1")).thenReturn(new ClockInRecord().setId("r1").setState(1).setRewardStatus(1));
        when(recordMapper.update(isNull(), any())).thenReturn(1);
        service.retryFailedRewardRecords();
        verify(walletService).addBalanceInternal(eq("u1"), eq(new BigDecimal("2.50")),
                contains("a1"), eq("CLOCK_IN_REWARD_RETRY"));
        verify(listOps).leftPush("clock_in_reward_fail", "{bad");

        reset(listOps);
        when(redis.opsForList()).thenReturn(listOps);
        when(listOps.rightPop("clock_in_reward_fail")).thenReturn(valid, null);
        when(recordMapper.selectById("r1")).thenReturn(new ClockInRecord().setId("r1").setRewardStatus(2));
        clearInvocations(walletService);
        service.retryFailedRewardRecords();
        verifyNoInteractions(walletService);

        reset(listOps);
        when(redis.opsForList()).thenReturn(listOps);
        when(listOps.rightPop("clock_in_reward_fail")).thenReturn("{\"recordId\":\"missing\",\"amount\":\"1\"}", null);
        when(recordMapper.selectById("missing")).thenReturn(null);
        clearInvocations(walletService);
        service.retryFailedRewardRecords();
        verifyNoMoreInteractions(walletService);
    }

    @Test
    void todayCheckUsesCountAndPendingRecords() {
        when(recordMapper.selectCount(any())).thenReturn(1L, 0L);
        assertTrue(service.hasClockedToday("u1", "a1"));
        assertFalse(service.hasClockedToday("u1", "a1"));
    }
}
