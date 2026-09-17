package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.domain.social.entity.ClockInActivity;
import com.feige.service.domain.social.entity.ClockInRecord;
import com.feige.service.domain.social.mapper.ClockInActivityMapper;
import com.feige.service.domain.social.mapper.ClockInRecordMapper;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.social.service.impl.ClockInServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 打卡服务单元测试 — 纯Mockito
 *
 * 覆盖核心业务逻辑:
 *  - createActivity: 名称/费用校验/默认值设置
 *  - getActivityDetail: 不存在时抛NOT_FOUND
 *  - payClockIn: 今日已打卡防重复/dayIndex计算/CAS防并发
 *  - confirmClockIn: 奖励发放CAS防重复
 */
@ExtendWith(MockitoExtension.class)
@Tag("unit")
class ClockInServiceUnitTest extends MybatisPlusTestBase {

    @Mock private ClockInActivityMapper clockInActivityMapper;
    @Mock private ClockInRecordMapper clockInRecordMapper;
    @Mock private PaymentService paymentService;
    @Mock private WalletService walletService;
    // BUG-15/BUG-3修复: ClockInServiceImpl 新增 StringRedisTemplate(分布式锁)与 TransactionTemplate(重试事务)构造参数
    @Mock private org.springframework.data.redis.core.StringRedisTemplate redisTemplate;
    @Mock private org.springframework.data.redis.core.ValueOperations<String, String> valueOperations;
    @Mock private org.springframework.transaction.support.TransactionTemplate transactionTemplate;

    @InjectMocks
    private ClockInServiceImpl clockInService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(clockInService, "clockInActivityMapper", clockInActivityMapper);
        ReflectionTestUtils.setField(clockInService, "clockInRecordMapper", clockInRecordMapper);
        ReflectionTestUtils.setField(clockInService, "paymentService", paymentService);
        ReflectionTestUtils.setField(clockInService, "walletService", walletService);
        // BUG-15修复: payClockIn 使用 SET NX EX 分布式锁，占位需桩化为成功
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(valueOperations.setIfAbsent(any(), any(), any(java.time.Duration.class))).thenReturn(true);
    }

    // ==================== createActivity ====================

    @Test
    @DisplayName("createActivity-名称为空时抛出异常")
    void createActivity_emptyName_throwsException() {
        ClockInActivity activity = new ClockInActivity();
        activity.setActivityName("");
        activity.setFee(BigDecimal.ZERO);
        assertThrows(BusinessException.class,
                () -> clockInService.createActivity(activity, "user001"));
    }

    @Test
    @DisplayName("createActivity-费用为负时抛出异常")
    void createActivity_negativeFee_throwsException() {
        ClockInActivity activity = new ClockInActivity();
        activity.setActivityName("21天打卡");
        activity.setFee(new BigDecimal("-1"));
        assertThrows(BusinessException.class,
                () -> clockInService.createActivity(activity, "user001"));
    }

    @Test
    @DisplayName("createActivity-正常创建: 生成ID+设置创建者+状态1")
    void createActivity_normal_success() {
        ClockInActivity activity = new ClockInActivity();
        activity.setActivityName("21天打卡");
        activity.setFee(BigDecimal.ZERO);
        when(clockInActivityMapper.insert(any(ClockInActivity.class))).thenReturn(1);

        ClockInActivity result = clockInService.createActivity(activity, "user001");

        assertNotNull(result.getId());
        assertEquals("user001", result.getCreatorId());
        assertEquals(1, result.getState());
        verify(clockInActivityMapper).insert(any(ClockInActivity.class));
    }

    // ==================== getActivityDetail ====================

    @Test
    @DisplayName("getActivityDetail-活动不存在时抛NOT_FOUND")
    void getActivityDetail_notFound_throwsException() {
        when(clockInActivityMapper.selectById("act001")).thenReturn(null);
        assertThrows(BusinessException.class,
                () -> clockInService.getActivityDetail("act001"));
    }

    @Test
    @DisplayName("getActivityDetail-正常返回活动详情")
    void getActivityDetail_normal_returnsActivity() {
        ClockInActivity activity = new ClockInActivity();
        activity.setId("act001");
        activity.setActivityName("21天打卡");
        when(clockInActivityMapper.selectById("act001")).thenReturn(activity);

        ClockInActivity result = clockInService.getActivityDetail("act001");
        assertNotNull(result);
        assertEquals("21天打卡", result.getActivityName());
    }

    // ==================== payClockIn ====================

    @Test
    @DisplayName("payClockIn-今日已打卡时抛出异常")
    void payClockIn_alreadyClockedToday_throwsException() {
        ClockInActivity activity = new ClockInActivity();
        activity.setId("act001");
        activity.setFee(BigDecimal.ZERO);
        when(clockInActivityMapper.selectById("act001")).thenReturn(activity);
        when(clockInRecordMapper.selectCount(any())).thenReturn(1L); // 今日已打卡

        assertThrows(BusinessException.class,
                () -> clockInService.payClockIn("user001", "act001", "appId"));
    }

    @Test
    @DisplayName("payClockIn-活动不存在时抛NOT_FOUND")
    void payClockIn_activityNotFound_throwsException() {
        when(clockInActivityMapper.selectById("act001")).thenReturn(null);
        assertThrows(BusinessException.class,
                () -> clockInService.payClockIn("user001", "act001", "appId"));
    }

    @Test
    @DisplayName("payClockIn-dayIndex正确计算: 已打卡2天→第3天(免费活动直接确认)")
    void payClockIn_dayIndexCalculation_correct() {
        ClockInActivity activity = new ClockInActivity();
        activity.setId("act001");
        activity.setActivityName("21天打卡");
        activity.setFee(BigDecimal.ZERO); // 免费活动: payClockIn内部直接confirmClockIn
        when(clockInActivityMapper.selectById("act001")).thenReturn(activity);
        // BUG-15修复后doPayClockIn的selectCount调用顺序:
        // 1)hasClockedToday→0(今日未打卡) 2)activeDays(state=0/1)→2 3)插入后当日有效数→1(不>1通过)
        when(clockInRecordMapper.selectCount(any())).thenReturn(0L, 2L, 1L);
        when(clockInRecordMapper.insert(any(ClockInRecord.class))).thenReturn(1);

        ClockInRecord pendingRecord = new ClockInRecord();
        pendingRecord.setId("rec001");
        pendingRecord.setUserId("user001");
        pendingRecord.setActivityId("act001");
        pendingRecord.setState(0); // 待支付
        // selectOne顺序: 1)getMaxDayIndex→null(无历史记录,maxUsedDay=0) 2)confirmClockIn按payOrderNum查→待支付记录
        when(clockInRecordMapper.selectOne(any())).thenReturn(null, pendingRecord);
        when(clockInRecordMapper.update(any(), any())).thenReturn(1); // CAS成功

        Map<String, Object> result = clockInService.payClockIn("user001", "act001", "appId");

        // 免费活动: 不需要支付, dayIndex=已打卡2天+1=3
        assertEquals(false, result.get("needPay"));
        assertEquals(3, result.get("dayIndex"));
        assertEquals("免费打卡成功", result.get("message"));

        // 落库的打卡记录dayIndex必须为3
        ArgumentCaptor<ClockInRecord> recordCaptor = ArgumentCaptor.forClass(ClockInRecord.class);
        verify(clockInRecordMapper).insert(recordCaptor.capture());
        assertEquals(3, recordCaptor.getValue().getDayIndex());
        // 免费路径应已完成CAS确认 state 0→1
        verify(clockInRecordMapper).update(any(), any());
    }

    // ==================== getActivityList ====================

    @Test
    @DisplayName("getActivityList-按学校查询活动列表")
    void getActivityList_success() {
        ClockInActivity act = new ClockInActivity();
        act.setId("act001");
        act.setActivityName("21天打卡");
        act.setSchoolId(1);
        when(clockInActivityMapper.selectList(any())).thenReturn(java.util.List.of(act));

        java.util.List<ClockInActivity> result = clockInService.getActivityList(1);
        assertNotNull(result);
        assertEquals(1, result.size());
        assertEquals("act001", result.get(0).getId());
    }

    // ==================== confirmClockIn ====================

    @Test
    @DisplayName("confirmClockIn-记录不存在时安全返回(不抛异常)")
    void confirmClockIn_recordNotFound_safeReturn() {
        when(clockInRecordMapper.selectOne(any())).thenReturn(null);
        assertDoesNotThrow(() -> clockInService.confirmClockIn("user001", "act001", "order001"));
    }

    @Test
    @DisplayName("confirmClockIn-已确认记录幂等跳过")
    void confirmClockIn_alreadyConfirmed_idempotent() {
        ClockInRecord record = new ClockInRecord();
        record.setId("record001");
        record.setUserId("user001");
        record.setActivityId("act001");
        record.setPayOrderNum("order001");
        record.setState(1); // 已确认
        when(clockInRecordMapper.selectOne(any())).thenReturn(record);

        assertDoesNotThrow(() -> clockInService.confirmClockIn("user001", "act001", "order001"));
        // 不应执行CAS更新
        verify(clockInRecordMapper, never()).update(any(), any());
    }

    @Test
    @DisplayName("confirmClockIn-支付记录归属人与活动不一致时拒绝确认")
    void confirmClockIn_mismatchedOwnership_rejected() {
        ClockInRecord record = new ClockInRecord();
        record.setId("record001");
        record.setUserId("owner");
        record.setActivityId("activity-owner");
        record.setState(0);
        when(clockInRecordMapper.selectOne(any())).thenReturn(record);

        assertThrows(BusinessException.class,
                () -> clockInService.confirmClockIn("attacker", "activity-attacker", "order001"));
        verify(clockInRecordMapper, never()).update(any(), any());
    }

    // ==================== createActivity 边界场景 ====================

    @Test
    @DisplayName("createActivity-null名称时抛出异常")
    void createActivity_nullName_throwsException() {
        ClockInActivity activity = new ClockInActivity();
        activity.setActivityName(null);
        activity.setFee(BigDecimal.ZERO);
        assertThrows(BusinessException.class,
                () -> clockInService.createActivity(activity, "user001"));
    }

    @Test
    @DisplayName("createActivity-null费用时抛出异常")
    void createActivity_nullFee_throwsException() {
        ClockInActivity activity = new ClockInActivity();
        activity.setActivityName("21天打卡");
        activity.setFee(null);
        assertThrows(BusinessException.class,
                () -> clockInService.createActivity(activity, "user001"));
    }
}
