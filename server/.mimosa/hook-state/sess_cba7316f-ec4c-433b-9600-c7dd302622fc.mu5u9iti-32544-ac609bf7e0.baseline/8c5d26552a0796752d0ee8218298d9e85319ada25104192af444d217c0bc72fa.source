package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.social.entity.SignUpActivity;
import com.feige.service.domain.social.entity.SignUpInfo;
import com.feige.service.domain.social.mapper.SignUpActivityMapper;
import com.feige.service.domain.social.mapper.SignUpInfoMapper;
import com.feige.service.domain.social.service.impl.SignUpServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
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
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 报名活动服务单元测试 — 纯Mockito @InjectMocks
 *
 * 覆盖核心业务逻辑:
 *  - createActivity: Mass Assignment防护(服务端强制赋值state/count)
 *  - getActivityDetail: 不存在校验
 *  - signUp: 截止时间校验/已报名防重/原子名额抢占/插入失败回退计数/签发6位核销码
 *  - cancelSignUp: 未找到报名记录/CAS原子取消/计数自减
 *  - checkIn: 原子签到(条件UPDATE防重复签到)/有码活动必须凭码签到(防自签)
 *  - verifyByCode: 组织者按码核销(格式校验/无效码/重复核销/CAS)
 *  - getMySignUp: 查询我的报名/存量记录懒生成核销码
 *  - hasSignedUp: 查询是否已报名(state=0或1)
 *  - getMyActivities: 分页查询用户报名活动
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class SignUpServiceUnitTest extends MybatisPlusTestBase {

    @Mock private SignUpActivityMapper signUpActivityMapper;
    @Mock private SignUpInfoMapper signUpInfoMapper;
    // 限界修复: SignUpServiceImpl 改经 payment 域 PayRecordService 门面校验已支付记录
    @Mock private com.feige.service.domain.payment.service.PayRecordService payRecordService;

    private SignUpServiceImpl signUpService;

    @BeforeEach
    void setUp() {
        // 手动创建实例确保依赖正确注入
        signUpService = new SignUpServiceImpl(signUpInfoMapper, payRecordService);
        ReflectionTestUtils.setField(signUpService, "baseMapper", signUpActivityMapper);
        // selectOne 和 list 内部调用 selectList (default 方法 fallback)
        lenient().when(signUpActivityMapper.selectList(any())).thenReturn(java.util.Collections.emptyList());
    }

    // ==================== createActivity ====================

    @Nested
    @DisplayName("createActivity 创建报名活动")
    class CreateActivityTests {

        @Test
        @DisplayName("正常创建: 强制赋值id/state/count/时间戳(Mass Assignment防护)")
        void normalCreate_overwritesClientFields() {
            SignUpActivity activity = new SignUpActivity();
            activity.setTitle("测试活动");
            activity.setOwnerId("user001");
            activity.setSchoolId(1);
            activity.setState(1);       // 客户端试图设置异常状态
            activity.setCurrentCount(999); // 客户端试图伪造已报名数

            when(signUpActivityMapper.insert(any(SignUpActivity.class))).thenReturn(1);

            SignUpActivity result = signUpService.createActivity(activity);

            assertNotNull(result);
            assertNotNull(result.getId()); // 服务端生成ID
            assertEquals(0, result.getState()); // 服务端强制设为0
            assertEquals(0, result.getCurrentCount()); // 服务端强制设为0
            assertNotNull(result.getCreateTime());
            assertNotNull(result.getUpdateTime());
            verify(signUpActivityMapper).insert(any(SignUpActivity.class));
        }
    }

    // ==================== getActivityDetail ====================

    @Nested
    @DisplayName("getActivityDetail 获取活动详情")
    class GetActivityDetailTests {

        @Test
        @DisplayName("活动不存在时抛出NOT_FOUND")
        void notFound_throwsException() {
            when(signUpActivityMapper.selectById("act001")).thenReturn(null);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> signUpService.getActivityDetail("act001"));
            assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("活动不存在"));
        }

        @Test
        @DisplayName("正常返回活动详情")
        void normalReturn_success() {
            SignUpActivity activity = new SignUpActivity();
            activity.setId("act001");
            activity.setTitle("测试活动");
            activity.setQuota(50);

            when(signUpActivityMapper.selectById("act001")).thenReturn(activity);

            SignUpActivity result = signUpService.getActivityDetail("act001");
            assertNotNull(result);
            assertEquals("act001", result.getId());
            assertEquals("测试活动", result.getTitle());
        }
    }

    // ==================== signUp ====================

    @Nested
    @DisplayName("signUp 用户报名")
    class SignUpTests {

        @Test
        @DisplayName("活动不存在时抛出NOT_FOUND")
        void activityNotFound_throwsException() {
            when(signUpActivityMapper.selectById("act001")).thenReturn(null);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> signUpService.signUp("act001", "user001", "张三", "13800138000", "备注"));
            assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("报名已截止(deadline<now)时抛出异常")
        void deadlinePassed_throwsException() {
            SignUpActivity activity = new SignUpActivity();
            activity.setId("act001");
            activity.setDeadline(LocalDateTime.now().minusDays(1)); // 已截止

            when(signUpActivityMapper.selectById("act001")).thenReturn(activity);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> signUpService.signUp("act001", "user001", "张三", "13800138000", "备注"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("截止"));
        }

        @Test
        @DisplayName("已结束活动不可报名")
        void endedActivity_throwsException() {
            SignUpActivity activity = new SignUpActivity();
            activity.setId("act-ended");
            activity.setState(1);
            activity.setDeadline(LocalDateTime.now().plusDays(1));
            when(signUpActivityMapper.selectById("act-ended")).thenReturn(activity);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> signUpService.signUp("act-ended", "user001", "张三", "13800138000", null));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            verify(signUpInfoMapper, never()).atomicIncrementCount(anyString());
        }

        @Test
        @DisplayName("已报名过时抛出异常(幂等防重)")
        void alreadySignedUp_throwsException() {
            SignUpActivity activity = new SignUpActivity();
            activity.setId("act001");
            activity.setDeadline(LocalDateTime.now().plusDays(7)); // 未截止

            when(signUpActivityMapper.selectById("act001")).thenReturn(activity);
            when(signUpInfoMapper.selectCount(any(Wrapper.class))).thenReturn(1L); // 已报名

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> signUpService.signUp("act001", "user001", "张三", "13800138000", "备注"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("已报名"));
        }

        @Test
        @DisplayName("名额已满(atomicIncrementCount返回0)时抛出异常")
        void quotaFull_throwsException() {
            SignUpActivity activity = new SignUpActivity();
            activity.setId("act001");
            activity.setDeadline(LocalDateTime.now().plusDays(7));
            activity.setQuota(50);

            when(signUpActivityMapper.selectById("act001")).thenReturn(activity);
            when(signUpInfoMapper.selectCount(any(Wrapper.class))).thenReturn(0L); // 未报名
            when(signUpInfoMapper.atomicIncrementCount("act001")).thenReturn(0); // 名额已满

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> signUpService.signUp("act001", "user001", "张三", "13800138000", "备注"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("名额已满"));
        }

        @Test
        @DisplayName("正常报名: 原子抢占名额+插入报名记录")
        void normalSignUp_success() {
            SignUpActivity activity = new SignUpActivity();
            activity.setId("act001");
            activity.setDeadline(LocalDateTime.now().plusDays(7));
            activity.setQuota(50);

            when(signUpActivityMapper.selectById("act001")).thenReturn(activity);
            when(signUpInfoMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
            when(signUpInfoMapper.atomicIncrementCount("act001")).thenReturn(1); // 抢占成功
            when(signUpInfoMapper.insert(any(SignUpInfo.class))).thenReturn(1);

            SignUpInfo result = signUpService.signUp("act001", "user001", "张三", "13800138000", "测试备注");

            assertNotNull(result);
            assertNotNull(result.getId());
            assertEquals("act001", result.getActivityId());
            assertEquals("user001", result.getUserId());
            assertEquals("张三", result.getName());
            assertEquals("13800138000", result.getPhone());
            assertEquals("测试备注", result.getRemark());
            assertEquals(0, result.getState()); // 已报名
            // P0-7: 报名成功即签发6位数字核销码
            assertNotNull(result.getVerifyCode());
            assertTrue(result.getVerifyCode().matches("\\d{6}"),
                    "核销码应为6位数字, 实际: " + result.getVerifyCode());
            assertNotNull(result.getCreateTime());
        }

        @Test
        @DisplayName("插入报名记录失败时抛出异常(事务自动回滚计数)")
        void insertFails_rollsBackCount() {
            SignUpActivity activity = new SignUpActivity();
            activity.setId("act001");
            activity.setDeadline(LocalDateTime.now().plusDays(7));
            activity.setQuota(50);

            when(signUpActivityMapper.selectById("act001")).thenReturn(activity);
            when(signUpInfoMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
            when(signUpInfoMapper.atomicIncrementCount("act001")).thenReturn(1); // 抢占成功
            when(signUpInfoMapper.insert(any(SignUpInfo.class)))
                    .thenThrow(new RuntimeException("DB error")); // 插入失败

            // SVC-009修复: 整个方法有 @Transactional，insert 失败时事务会自动回滚 atomicIncrementCount
            // 不再手动调用 atomicDecrementCount，避免双重回退
            assertThrows(RuntimeException.class,
                    () -> signUpService.signUp("act001", "user001", "张三", "13800138000", "备注"));

            // 验证不手动调用 atomicDecrementCount（由事务回滚保证）
            verify(signUpInfoMapper, never()).atomicDecrementCount(anyString());
        }

        @Test
        @DisplayName("deadline为null时不检查截止时间(无截止时间限制)")
        void nullDeadline_noCheck() {
            SignUpActivity activity = new SignUpActivity();
            activity.setId("act001");
            activity.setDeadline(null); // 无截止时间
            activity.setQuota(0); // 不限名额

            when(signUpActivityMapper.selectById("act001")).thenReturn(activity);
            when(signUpInfoMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
            when(signUpInfoMapper.atomicIncrementCount("act001")).thenReturn(1);
            when(signUpInfoMapper.insert(any(SignUpInfo.class))).thenReturn(1);

            SignUpInfo result = signUpService.signUp("act001", "user001", "张三", "13800138000", null);
            assertNotNull(result);
        }

        @Test
        @DisplayName("付费活动无PAID支付记录时应拒绝报名(V2复审修复)")
        void paidActivity_unpaid_rejected() {
            SignUpActivity activity = new SignUpActivity();
            activity.setId("act-pay");
            activity.setDeadline(LocalDateTime.now().plusDays(7));
            activity.setQuota(50);
            activity.setDeposit(new java.math.BigDecimal("19.90"));

            when(signUpActivityMapper.selectById("act-pay")).thenReturn(activity);
            when(signUpInfoMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
            // 无已支付记录（F-1修复: 校验收紧为金额匹配，无记录同样拒绝）
            when(payRecordService.hasPaidRecordWithAmount("user001", "SIGNUP", "act-pay",
                    new java.math.BigDecimal("19.90"))).thenReturn(false);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> signUpService.signUp("act-pay", "user001", "张三", "13800138000", null));
            assertTrue(ex.getMessage().contains("先完成支付"));
            // 未支付直接拒绝，不占用名额
            verify(signUpInfoMapper, never()).atomicIncrementCount(anyString());
        }

        @Test
        @DisplayName("历史低价单不认可: 有PAID记录但金额与押金不等时拒绝报名(F-1修复)")
        void paidActivity_amountMismatch_rejected() {
            SignUpActivity activity = new SignUpActivity();
            activity.setId("act-pay");
            activity.setDeadline(LocalDateTime.now().plusDays(7));
            activity.setQuota(50);
            activity.setDeposit(new java.math.BigDecimal("500.00"));

            when(signUpActivityMapper.selectById("act-pay")).thenReturn(activity);
            when(signUpInfoMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
            // 存在 0.01 元攻击单等低价 PAID 记录: 金额与押金(500)不等 → 不认可
            when(payRecordService.hasPaidRecordWithAmount("user001", "SIGNUP", "act-pay",
                    new java.math.BigDecimal("500.00"))).thenReturn(false);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> signUpService.signUp("act-pay", "user001", "张三", "13800138000", null));
            assertTrue(ex.getMessage().contains("先完成支付"));
            // 金额不匹配直接拒绝，不占用名额
            verify(signUpInfoMapper, never()).atomicIncrementCount(anyString());
        }

        @Test
        @DisplayName("付费活动已有等额PAID支付记录时可正常报名")
        void paidActivity_withPaidRecord_success() {
            SignUpActivity activity = new SignUpActivity();
            activity.setId("act-pay");
            activity.setDeadline(LocalDateTime.now().plusDays(7));
            activity.setQuota(50);
            activity.setDeposit(new java.math.BigDecimal("19.90"));

            when(signUpActivityMapper.selectById("act-pay")).thenReturn(activity);
            when(signUpInfoMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
            // F-1修复: 仅认可 amount == deposit 的 PAID 记录
            when(payRecordService.hasPaidRecordWithAmount("user001", "SIGNUP", "act-pay",
                    new java.math.BigDecimal("19.90"))).thenReturn(true);
            when(signUpInfoMapper.atomicIncrementCount("act-pay")).thenReturn(1);
            when(signUpInfoMapper.insert(any(SignUpInfo.class))).thenReturn(1);

            SignUpInfo result = signUpService.signUp("act-pay", "user001", "张三", "13800138000", null);
            assertNotNull(result);
        }
    }

    // ==================== cancelSignUp ====================

    @Nested
    @DisplayName("cancelSignUp 取消报名")
    class CancelSignUpTests {

        @Test
        @DisplayName("未找到报名记录时抛出NOT_FOUND")
        void noRecord_throwsException() {
            when(signUpInfoMapper.selectOne(any(Wrapper.class))).thenReturn(null);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> signUpService.cancelSignUp("act001", "user001"));
            assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("未找到"));
        }

        @Test
        @DisplayName("正常取消: CAS原子更新state=2 + 计数自减")
        void normalCancel_success() {
            SignUpInfo info = new SignUpInfo();
            info.setId("info001");
            info.setActivityId("act001");
            info.setUserId("user001");
            info.setState(0); // 已报名

            when(signUpInfoMapper.selectOne(any(Wrapper.class))).thenReturn(info);
            when(signUpInfoMapper.update(isNull(), any(Wrapper.class))).thenReturn(1); // CAS成功
            when(signUpInfoMapper.atomicDecrementCount("act001")).thenReturn(1);

            assertDoesNotThrow(() -> signUpService.cancelSignUp("act001", "user001"));

            verify(signUpInfoMapper).update(isNull(), any(Wrapper.class));
            verify(signUpInfoMapper).atomicDecrementCount("act001");
        }

        @Test
        @DisplayName("CAS更新失败(已取消)时抛出NOT_FOUND")
        void casFails_throwsException() {
            SignUpInfo info = new SignUpInfo();
            info.setState(0);

            when(signUpInfoMapper.selectOne(any(Wrapper.class))).thenReturn(info);
            when(signUpInfoMapper.update(isNull(), any(Wrapper.class))).thenReturn(0); // CAS失败(并发已取消)

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> signUpService.cancelSignUp("act001", "user001"));
            assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("CAS失败时不自减计数")
        void casFails_noDecrement() {
            SignUpInfo info = new SignUpInfo();
            info.setState(0);

            when(signUpInfoMapper.selectOne(any(Wrapper.class))).thenReturn(info);
            when(signUpInfoMapper.update(isNull(), any(Wrapper.class))).thenReturn(0);

            assertThrows(BusinessException.class,
                    () -> signUpService.cancelSignUp("act001", "user001"));

            verify(signUpInfoMapper, never()).atomicDecrementCount(anyString());
        }
    }

    // ==================== checkIn ====================

    @Nested
    @DisplayName("checkIn 签到")
    class CheckInTests {

        @Test
        @DisplayName("存量无码记录: 直接原子签到(state=0→1), 无需核销码")
        void legacyRecord_withoutCode_directCheckIn() {
            SignUpInfo info = new SignUpInfo();
            info.setId("info001");
            info.setActivityId("act001");
            info.setUserId("user001");
            info.setState(0);
            info.setVerifyCode(null); // 存量记录未签发核销码

            when(signUpInfoMapper.selectOne(any(Wrapper.class))).thenReturn(info);
            when(signUpInfoMapper.atomicCheckIn("act001", "user001")).thenReturn(1);

            assertDoesNotThrow(() -> signUpService.checkIn("act001", "user001", null));
            verify(signUpInfoMapper).atomicCheckIn("act001", "user001");
        }

        @Test
        @DisplayName("已签发核销码: 未携带verifyCode时拒绝(防用户自签)")
        void codedRecord_withoutCode_rejected() {
            SignUpInfo info = new SignUpInfo();
            info.setState(0);
            info.setVerifyCode("123456");

            when(signUpInfoMapper.selectOne(any(Wrapper.class))).thenReturn(info);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> signUpService.checkIn("act001", "user001", null));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("组织者"));
            verify(signUpInfoMapper, never()).atomicCheckIn(anyString(), anyString());
        }

        @Test
        @DisplayName("已签发核销码: 任意提交码(含错误码)均拒绝 — 自签分支已整体禁用")
        void codedRecord_wrongCode_rejected() {
            // V5-R1-2: 有码记录不再比对"本人码", 任何 /check-in 请求(无码/错码/对码)统一拒绝
            SignUpInfo info = new SignUpInfo();
            info.setState(0);
            info.setVerifyCode("123456");

            when(signUpInfoMapper.selectOne(any(Wrapper.class))).thenReturn(info);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> signUpService.checkIn("act001", "user001", "000000"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("组织者核验签到"));
            verify(signUpInfoMapper, never()).atomicCheckIn(anyString(), anyString());
        }

        @Test
        @DisplayName("已签发核销码: 即便携带正确本人码也被拒绝(V5-R1-2 防自签彻底化)")
        void codedRecord_evenCorrectCode_rejected() {
            // 核销码对本人可见(/my-signup 回传), "本人持本人码"自签等于没防 —
            // 有码记录一律拒绝 /check-in, 权威核销仅组织者 /verify
            SignUpInfo info = new SignUpInfo();
            info.setState(0);
            info.setVerifyCode("123456");

            when(signUpInfoMapper.selectOne(any(Wrapper.class))).thenReturn(info);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> signUpService.checkIn("act001", "user001", "123456"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("组织者核验签到"));
            assertTrue(ex.getMessage().contains("出示您的签到码"));
            verify(signUpInfoMapper, never()).atomicCheckIn(anyString(), anyString());
        }

        @Test
        @DisplayName("未找到有效报名记录或已签到时抛出NOT_FOUND")
        void alreadyCheckedIn_orNotFound_throwsException() {
            when(signUpInfoMapper.selectOne(any(Wrapper.class))).thenReturn(null);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> signUpService.checkIn("act001", "user001", null));
            assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("未找到") || ex.getMessage().contains("已签到"));
        }

        @Test
        @DisplayName("CAS签到失败(并发已签到)时抛出NOT_FOUND")
        void casFails_throwsException() {
            SignUpInfo info = new SignUpInfo();
            info.setState(0);
            info.setVerifyCode(null);

            when(signUpInfoMapper.selectOne(any(Wrapper.class))).thenReturn(info);
            when(signUpInfoMapper.atomicCheckIn("act001", "user001")).thenReturn(0);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> signUpService.checkIn("act001", "user001", null));
            assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
        }
    }

    // ==================== verifyByCode 组织者按码核销 ====================

    @Nested
    @DisplayName("verifyByCode 组织者按核销码核销")
    class VerifyByCodeTests {

        @Test
        @DisplayName("空核销码时抛出VALIDATION_ERROR")
        void blankCode_throwsException() {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> signUpService.verifyByCode("act001", "  "));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("非6位数字格式被拒绝")
        void badFormat_throwsException() {
            BusinessException ex1 = assertThrows(BusinessException.class,
                    () -> signUpService.verifyByCode("act001", "12345"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex1.getCode());
            BusinessException ex2 = assertThrows(BusinessException.class,
                    () -> signUpService.verifyByCode("act001", "12a456"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex2.getCode());
        }

        @Test
        @DisplayName("核销码无效(无匹配记录)时抛出NOT_FOUND")
        void notFound_throwsException() {
            when(signUpInfoMapper.selectList(any(Wrapper.class))).thenReturn(Collections.emptyList());

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> signUpService.verifyByCode("act001", "999999"));
            assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
            verify(signUpInfoMapper, never()).atomicVerifyById(anyString());
        }

        @Test
        @DisplayName("重复核销(记录已是签到态)时抛出CONFLICT")
        void alreadyVerified_throwsConflict() {
            SignUpInfo checked = new SignUpInfo();
            checked.setId("info001");
            checked.setState(1); // 已签到
            checked.setVerifyCode("123456");

            when(signUpInfoMapper.selectList(any(Wrapper.class))).thenReturn(List.of(checked));

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> signUpService.verifyByCode("act001", "123456"));
            assertEquals(ErrorCode.CONFLICT.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("已核销"));
            verify(signUpInfoMapper, never()).atomicVerifyById(anyString());
        }

        @Test
        @DisplayName("正常核销: CAS置state=1并回写核销时间")
        void normalVerify_success() {
            SignUpInfo pending = new SignUpInfo();
            pending.setId("info001");
            pending.setActivityId("act001");
            pending.setUserId("user001");
            pending.setName("张三");
            pending.setState(0);
            pending.setVerifyCode("123456");

            when(signUpInfoMapper.selectList(any(Wrapper.class))).thenReturn(List.of(pending));
            when(signUpInfoMapper.atomicVerifyById("info001")).thenReturn(1);

            SignUpInfo result = signUpService.verifyByCode("act001", " 123456 "); // 带空白应被trim

            assertNotNull(result);
            assertEquals(1, result.getState());
            assertNotNull(result.getCheckedInTime());
            verify(signUpInfoMapper).atomicVerifyById("info001");
        }

        @Test
        @DisplayName("CAS失败(并发已核销)时抛出CONFLICT")
        void casFails_throwsConflict() {
            SignUpInfo pending = new SignUpInfo();
            pending.setId("info001");
            pending.setState(0);
            pending.setVerifyCode("123456");

            when(signUpInfoMapper.selectList(any(Wrapper.class))).thenReturn(List.of(pending));
            when(signUpInfoMapper.atomicVerifyById("info001")).thenReturn(0);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> signUpService.verifyByCode("act001", "123456"));
            assertEquals(ErrorCode.CONFLICT.getCode(), ex.getCode());
        }
    }

    // ==================== getMySignUp 查询我的报名(含懒生成) ====================

    @Nested
    @DisplayName("getMySignUp 查询我的报名记录")
    class GetMySignUpTests {

        @Test
        @DisplayName("未报名时返回null")
        void notSignedUp_returnsNull() {
            when(signUpInfoMapper.selectOne(any(Wrapper.class))).thenReturn(null);

            assertNull(signUpService.getMySignUp("act001", "user001"));
        }

        @Test
        @DisplayName("存量记录无核销码时懒生成并回写(6位数字)")
        void legacyRecord_lazyGeneratesCode() {
            SignUpInfo info = new SignUpInfo();
            info.setId("info001");
            info.setActivityId("act001");
            info.setUserId("user001");
            info.setState(0);
            info.setVerifyCode(null);

            when(signUpInfoMapper.selectOne(any(Wrapper.class))).thenReturn(info);
            when(signUpInfoMapper.selectCount(any(Wrapper.class))).thenReturn(0L); // 活动内码未占用
            when(signUpInfoMapper.backfillVerifyCode(eq("info001"), anyString())).thenReturn(1);

            SignUpInfo result = signUpService.getMySignUp("act001", "user001");

            assertNotNull(result);
            assertNotNull(result.getVerifyCode());
            assertTrue(result.getVerifyCode().matches("\\d{6}"));
            verify(signUpInfoMapper).backfillVerifyCode(eq("info001"), anyString());
        }

        @Test
        @DisplayName("已有核销码时不重复生成")
        void existingCode_noBackfill() {
            SignUpInfo info = new SignUpInfo();
            info.setId("info001");
            info.setState(0);
            info.setVerifyCode("654321");

            when(signUpInfoMapper.selectOne(any(Wrapper.class))).thenReturn(info);

            SignUpInfo result = signUpService.getMySignUp("act001", "user001");

            assertEquals("654321", result.getVerifyCode());
            verify(signUpInfoMapper, never()).backfillVerifyCode(anyString(), anyString());
        }

        @Test
        @DisplayName("懒生成CAS失败(并发已写入)时重读最新记录")
        void backfillRace_rereadsLatest() {
            SignUpInfo stale = new SignUpInfo();
            stale.setId("info001");
            stale.setState(0);
            stale.setVerifyCode(null);

            SignUpInfo latest = new SignUpInfo();
            latest.setId("info001");
            latest.setState(0);
            latest.setVerifyCode("111222");

            when(signUpInfoMapper.selectOne(any(Wrapper.class))).thenReturn(stale);
            when(signUpInfoMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
            when(signUpInfoMapper.backfillVerifyCode(eq("info001"), anyString())).thenReturn(0);
            when(signUpInfoMapper.selectById("info001")).thenReturn(latest);

            SignUpInfo result = signUpService.getMySignUp("act001", "user001");

            assertEquals("111222", result.getVerifyCode());
        }
    }

    // ==================== countCheckedIn ====================

    @Test
    @DisplayName("countCheckedIn: 统计活动已签到人数")
    void countCheckedIn_success() {
        when(signUpInfoMapper.selectCount(any(Wrapper.class))).thenReturn(7L);

        assertEquals(7L, signUpService.countCheckedIn("act001"));
    }

    // ==================== hasSignedUp ====================

    @Nested
    @DisplayName("hasSignedUp 检查是否已报名")
    class HasSignedUpTests {

        @Test
        @DisplayName("已报名(state=0或1)返回true")
        void signedUp_returnsTrue() {
            when(signUpInfoMapper.selectCount(any(Wrapper.class))).thenReturn(1L);

            assertTrue(signUpService.hasSignedUp("act001", "user001"));
        }

        @Test
        @DisplayName("未报名返回false")
        void notSignedUp_returnsFalse() {
            when(signUpInfoMapper.selectCount(any(Wrapper.class))).thenReturn(0L);

            assertFalse(signUpService.hasSignedUp("act001", "user001"));
        }

        @Test
        @DisplayName("已取消(state=2)不算已报名: selectCount返回0")
        void cancelled_returnsFalse() {
            // state=2(已取消)不在in(0,1)条件中，所以selectCount返回0
            when(signUpInfoMapper.selectCount(any(Wrapper.class))).thenReturn(0L);

            assertFalse(signUpService.hasSignedUp("act001", "user001"));
        }
    }

    // ==================== getSignUpList ====================

    @Test
    @DisplayName("getSignUpList: 分页查询活动的报名记录")
    void getSignUpList_success() {
        Page<SignUpInfo> mockPage = new Page<>(1, 20);
        SignUpInfo info = new SignUpInfo();
        info.setId("info001");
        info.setActivityId("act001");
        info.setUserId("user001");
        mockPage.setRecords(List.of(info));

        when(signUpInfoMapper.selectPage(any(), any(Wrapper.class))).thenReturn(mockPage);

        Page<SignUpInfo> result = signUpService.getSignUpList("act001", 1, 20);

        assertNotNull(result);
        assertEquals(1, result.getRecords().size());
        verify(signUpInfoMapper).selectPage(any(), any(Wrapper.class));
    }

    // ==================== getMyActivities ====================

    @Nested
    @DisplayName("getMyActivities 查询我参与的活动")
    class GetMyActivitiesTests {

        @Test
        @DisplayName("无报名记录时返回空分页")
        void noRecords_returnsEmptyPage() {
            Page<SignUpInfo> emptyInfoPage = new Page<>(1, 10, 0);
            emptyInfoPage.setRecords(Collections.emptyList());

            when(signUpInfoMapper.selectPage(any(), any(Wrapper.class))).thenReturn(emptyInfoPage);

            Page<SignUpActivity> result = signUpService.getMyActivities("user001", 1, 10);

            assertNotNull(result);
            assertEquals(0, result.getRecords().size());
            assertEquals(0, result.getTotal());
        }

        @Test
        @DisplayName("有报名记录时返回对应活动(保持报名顺序)")
        void hasRecords_returnsActivities() {
            SignUpInfo info1 = new SignUpInfo();
            info1.setActivityId("act001");

            SignUpInfo info2 = new SignUpInfo();
            info2.setActivityId("act002");

            Page<SignUpInfo> infoPage = new Page<>(1, 10, 2);
            infoPage.setRecords(List.of(info1, info2));

            SignUpActivity act1 = new SignUpActivity();
            act1.setId("act001");
            act1.setTitle("活动1");

            SignUpActivity act2 = new SignUpActivity();
            act2.setId("act002");
            act2.setTitle("活动2");

            when(signUpInfoMapper.selectPage(any(), any(Wrapper.class))).thenReturn(infoPage);
            when(signUpActivityMapper.selectList(any(Wrapper.class))).thenReturn(List.of(act2, act1)); // 顺序故意不同

            Page<SignUpActivity> result = signUpService.getMyActivities("user001", 1, 10);

            assertNotNull(result);
            assertEquals(2, result.getRecords().size());
            // 保持与报名记录相同的顺序
            assertEquals("act001", result.getRecords().get(0).getId());
            assertEquals("act002", result.getRecords().get(1).getId());
        }
    }

    // ==================== getActivityList ====================

    @Test
    @DisplayName("getActivityList: 多条件筛选分页查询活动列表")
    void getActivityList_withFilters_success() {
        Page<SignUpActivity> mockPage = new Page<>(1, 10);
        SignUpActivity act = new SignUpActivity();
        act.setId("act001");
        act.setTitle("测试活动");
        mockPage.setRecords(List.of(act));

        when(signUpActivityMapper.selectPage(any(), any(Wrapper.class))).thenReturn(mockPage);

        Page<SignUpActivity> result = signUpService.getActivityList(
                "user001", 0, 0, 1, 0, 1, 10);

        assertNotNull(result);
        assertEquals(1, result.getRecords().size());
        verify(signUpActivityMapper).selectPage(any(), any(Wrapper.class));
    }

    @Test
    @DisplayName("getActivityList: 无ownerId时查询全部(不按owner过滤)")
    void getActivityList_noOwner_returnsAll() {
        Page<SignUpActivity> mockPage = new Page<>(1, 10);
        mockPage.setRecords(Collections.emptyList());

        when(signUpActivityMapper.selectPage(any(), any(Wrapper.class))).thenReturn(mockPage);

        Page<SignUpActivity> result = signUpService.getActivityList(
                null, -1, -1, 0, -1, 1, 10); // 全部使用-1表示不过滤

        assertNotNull(result);
        verify(signUpActivityMapper).selectPage(any(), any(Wrapper.class));
    }
}
