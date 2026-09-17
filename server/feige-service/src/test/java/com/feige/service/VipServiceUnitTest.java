package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.feige.common.enums.PayState;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.user.entity.Vip;
import com.feige.service.domain.payment.service.PayConfigService;
import com.feige.service.domain.payment.service.PayRecordService;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.user.mapper.VipMapper;
import com.feige.service.domain.user.service.impl.VipServiceImpl;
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

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 会员服务单元测试 — 纯Mockito @InjectMocks
 *
 * 覆盖核心业务逻辑:
 *  - getMyVip: 查询会员/过期自动CAS更新状态
 *  - isVip: 会员状态判断
 *  - activateVip: 类型校验/订单号校验/支付记录校验/金额匹配/
 *                  CAS防重复激活/已有生效会员拒绝/月卡季卡年卡过期时间计算
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class VipServiceUnitTest extends MybatisPlusTestBase {

    @Mock private VipMapper vipMapper;
    @Mock private PayRecordService payRecordService;
    @Mock private PayConfigService payConfigService; // 构造器新增依赖
    @Mock private PaymentService paymentService;     // 构造器新增依赖

    private VipServiceImpl vipService;

    @BeforeEach
    void setUp() {
        // 手动创建实例确保依赖正确注入
        vipService = spy(new VipServiceImpl(payRecordService, payConfigService, paymentService));
        ReflectionTestUtils.setField(vipService, "baseMapper", vipMapper);
        // selectOne 是 default 方法，Mockito 不执行 default 方法体
        // 使用 spy 直接 stub getOne 绕过 default 方法问题
        lenient().doReturn(null).when(vipService).getOne(any(Wrapper.class), anyBoolean());
        lenient().when(vipMapper.selectList(any())).thenReturn(java.util.Collections.emptyList());
        lenient().when(payRecordService.getByOrderNum(any(), any())).thenReturn(null);
        // SVC-038修复: activateVip 从 PayConfig 表读取 VIP 价格，必须 mock
        lenient().when(payConfigService.getVipPrices()).thenReturn(new BigDecimal[]{
                BigDecimal.ZERO,      // index 0 unused
                new BigDecimal("9.90"),  // 月卡
                new BigDecimal("25.90"), // 季卡
                new BigDecimal("88.00")  // 年卡
        });
        // SVC-015修复: activateVip 使用 CAS insertIfNoActiveVip 原子插入
        lenient().when(vipMapper.insertIfNoActiveVip(any(Vip.class))).thenReturn(1);
    }

    // ==================== getMyVip ====================

    @Nested
    @DisplayName("getMyVip 查询我的会员")
    class GetMyVipTests {

        @Test
        @DisplayName("无会员记录时返回null")
        void noVip_returnsNull() {
            // null return is default from setUp();

            Vip result = vipService.getMyVip("user001");
            assertNull(result);
        }

        @Test
        @DisplayName("会员生效中(state=1)且未过期: 返回会员信息不更新状态")
        void activeVip_notExpired_noStateChange() {
            Vip vip = new Vip();
            vip.setId("vip001");
            vip.setUserId("user001");
            vip.setState(1); // 生效中
            vip.setExpireTime(LocalDateTime.now().plusDays(30));

            doReturn(vip).when(vipService).getOne(any(Wrapper.class), anyBoolean());;

            Vip result = vipService.getMyVip("user001");

            assertNotNull(result);
            assertEquals(1, result.getState()); // 状态不变
            // 不应调用update
            verify(vipMapper, never()).update(any(), any());
        }

        @Test
        @DisplayName("会员已过期(state=1但expireTime<now): 内存标记为state=2，不写DB(BUG-P2-47修复)")
        void expiredVip_casUpdateToExpired() {
            Vip vip = new Vip();
            vip.setId("vip001");
            vip.setUserId("user001");
            vip.setState(1); // 数据库中仍是生效中
            vip.setExpireTime(LocalDateTime.now().minusDays(1)); // 已过期

            doReturn(vip).when(vipService).getOne(any(Wrapper.class), anyBoolean());;

            Vip result = vipService.getMyVip("user001");

            assertNotNull(result);
            assertEquals(2, result.getState()); // 内存中已标记为过期
            // BUG-P2-47修复: getMyVip 仅查询不写 DB，不调用 vipMapper.update
            verify(vipMapper, never()).update(any(), any());
        }

        @Test
        @DisplayName("已过期会员(state=2): 不再重复更新")
        void alreadyExpired_noUpdate() {
            Vip vip = new Vip();
            vip.setId("vip001");
            vip.setState(2); // 已过期
            vip.setExpireTime(LocalDateTime.now().minusDays(10));

            doReturn(vip).when(vipService).getOne(any(Wrapper.class), anyBoolean());;

            Vip result = vipService.getMyVip("user001");

            assertNotNull(result);
            assertEquals(2, result.getState());
            verify(vipMapper, never()).update(any(), any());
        }

        @Test
        @DisplayName("会员state为null: 不触发过期更新")
        void nullState_noUpdate() {
            Vip vip = new Vip();
            vip.setId("vip001");
            vip.setState(null);
            vip.setExpireTime(LocalDateTime.now().minusDays(1));

            doReturn(vip).when(vipService).getOne(any(Wrapper.class), anyBoolean());;

            Vip result = vipService.getMyVip("user001");
            assertNotNull(result);
            assertNull(result.getState());
            verify(vipMapper, never()).update(any(), any());
        }
    }

    // ==================== isVip ====================

    @Nested
    @DisplayName("isVip 判断是否会员")
    class IsVipTests {

        @Test
        @DisplayName("无会员记录返回false")
        void noVip_returnsFalse() {
            // null return is default from setUp();
            assertFalse(vipService.isVip("user001"));
        }

        @Test
        @DisplayName("生效中会员(state=1)返回true")
        void activeVip_returnsTrue() {
            Vip vip = new Vip();
            vip.setState(1);
            vip.setExpireTime(LocalDateTime.now().plusDays(30));

            doReturn(vip).when(vipService).getOne(any(Wrapper.class), anyBoolean());;

            assertTrue(vipService.isVip("user001"));
        }

        @Test
        @DisplayName("已过期会员(state=2)返回false")
        void expiredVip_returnsFalse() {
            Vip vip = new Vip();
            vip.setState(2);

            doReturn(vip).when(vipService).getOne(any(Wrapper.class), anyBoolean());;

            assertFalse(vipService.isVip("user001"));
        }
    }

    // ==================== activateVip ====================

    @Nested
    @DisplayName("activateVip 激活会员")
    class ActivateVipTests {

        @Test
        @DisplayName("无效会员类型(vipType=0)时抛出异常")
        void invalidTypeZero_throwsException() {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> vipService.activateVip("user001", 0, "order001"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("无效"));
        }

        @Test
        @DisplayName("无效会员类型(vipType=4)时抛出异常")
        void invalidTypeFour_throwsException() {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> vipService.activateVip("user001", 4, "order001"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("缺少支付订单号时抛出异常")
        void missingOrderNum_throwsException() {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> vipService.activateVip("user001", 1, ""));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("支付订单号"));
        }

        @Test
        @DisplayName("支付订单号null时抛出异常")
        void nullOrderNum_throwsException() {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> vipService.activateVip("user001", 1, null));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("支付记录不存在时抛出异常")
        void payRecordNotFound_throwsException() {
            when(payRecordService.getByOrderNum(any(), any())).thenReturn(null);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> vipService.activateVip("user001", 1, "order001"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("支付订单不存在"));
        }

        @Test
        @DisplayName("订单未支付(payState!=PAID)时抛出异常")
        void unpaidOrder_throwsException() {
            PayRecord payRecord = new PayRecord();
            payRecord.setOrderNum("order001");
            payRecord.setUserId("user001");
            payRecord.setPayState(PayState.PENDING.getCode()); // 待支付
            payRecord.setAmount(new BigDecimal("9.90"));

            doReturn(payRecord).when(payRecordService).getByOrderNum(any(), any());

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> vipService.activateVip("user001", 1, "order001"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("未支付"));
        }

        @Test
        @DisplayName("支付金额不匹配(少于月卡价格)时抛出异常")
        void amountMismatch_throwsException() {
            PayRecord payRecord = new PayRecord();
            payRecord.setOrderNum("order001");
            payRecord.setUserId("user001");
            payRecord.setPayState(PayState.PAID.getCode());
            payRecord.setAmount(new BigDecimal("5.00")); // 少于9.90

            doReturn(payRecord).when(payRecordService).getByOrderNum(any(), any());

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> vipService.activateVip("user001", 1, "order001"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("金额不匹配"));
        }

        @Test
        @DisplayName("CAS抢占订单失败(订单已被使用)时抛出异常")
        void casClaimFailed_throwsException() {
            PayRecord payRecord = new PayRecord();
            payRecord.setOrderNum("order001");
            payRecord.setUserId("user001");
            payRecord.setPayState(PayState.PAID.getCode());
            payRecord.setAmount(new BigDecimal("9.90"));

            doReturn(payRecord).when(payRecordService).getByOrderNum(any(), any());
            when(payRecordService.claimIfUnused(any(), any(), any())).thenReturn(false); // CAS失败

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> vipService.activateVip("user001", 1, "order001"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("已被使用"));
        }

        @Test
        @DisplayName("已有生效中会员: 审计P1-16改为续费顺延expireTime并关联订单")
        void existingActiveVip_extendsExpireTime() {
            PayRecord payRecord = new PayRecord();
            payRecord.setOrderNum("order001");
            payRecord.setUserId("user001");
            payRecord.setPayState(PayState.PAID.getCode());
            payRecord.setAmount(new BigDecimal("9.90"));

            Vip existingVip = new Vip();
            existingVip.setId("vip001");
            existingVip.setState(1); // 已有生效中会员
            existingVip.setExpireTime(LocalDateTime.now().plusDays(30));

            doReturn(payRecord).when(payRecordService).getByOrderNum(any(), any());
            when(payRecordService.claimIfUnused(any(), any(), any())).thenReturn(true); // CAS成功
            // getMyVip内部调用getOne(wrapper, false)，需在spy上stub而非vipMapper.selectOne
            doReturn(existingVip).when(vipService).getOne(any(Wrapper.class), anyBoolean());
            doNothing().when(payRecordService).saveRelatedId(any());
            // 覆盖 @BeforeEach 中的默认 mock: 已有生效中会员时 insertIfNoActiveVip 返回 0 → 走续费顺延分支
            when(vipMapper.insertIfNoActiveVip(any(Vip.class))).thenReturn(0);
            when(vipMapper.update(any(), any())).thenReturn(1); // 顺延CAS成功

            Vip result = vipService.activateVip("user001", 1, "order001");

            assertSame(existingVip, result);
            // 月卡: expireTime = 原30天基础上顺延1个月
            assertTrue(result.getExpireTime().isAfter(LocalDateTime.now().plusDays(30)));
            verify(vipMapper, atLeast(1)).update(any(), any());
            // 订单关联到现有会员(退款归属判定依赖)
            verify(payRecordService).saveRelatedId(argThat((PayRecord pr) -> "vip001".equals(pr.getRelatedId())));
        }

        @Test
        @DisplayName("已有生效中会员但顺延CAS三次失败: 回滚抢占并提示重试")
        void existingActiveVip_casExhausted_rollsBackClaim_throwsException() {
            PayRecord payRecord = new PayRecord();
            payRecord.setOrderNum("order001");
            payRecord.setUserId("user001");
            payRecord.setPayState(PayState.PAID.getCode());
            payRecord.setAmount(new BigDecimal("9.90"));

            Vip existingVip = new Vip();
            existingVip.setId("vip001");
            existingVip.setState(1);
            existingVip.setExpireTime(LocalDateTime.now().plusDays(30));

            doReturn(payRecord).when(payRecordService).getByOrderNum(any(), any());
            when(payRecordService.claimIfUnused(any(), any(), any())).thenReturn(true);
            doReturn(existingVip).when(vipService).getOne(any(Wrapper.class), anyBoolean());
            when(vipMapper.insertIfNoActiveVip(any(Vip.class))).thenReturn(0);
            when(vipMapper.update(any(), any())).thenReturn(0); // 顺延CAS三次全失败

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> vipService.activateVip("user001", 1, "order001"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("续费失败"));

            // 验证回滚：relatedId被设为null
            verify(payRecordService).saveRelatedId(argThat((PayRecord pr) -> pr.getRelatedId() == null));
        }

        @Test
        @DisplayName("月卡(vipType=1): 正常激活，过期时间=1个月后")
        void monthlyCard_success() {
            PayRecord payRecord = new PayRecord();
            payRecord.setOrderNum("order001");
            payRecord.setUserId("user001");
            payRecord.setPayState(PayState.PAID.getCode());
            payRecord.setAmount(new BigDecimal("9.90"));

            doReturn(payRecord).when(payRecordService).getByOrderNum(any(), any());
            when(payRecordService.claimIfUnused(any(), any(), any())).thenReturn(true); // CAS成功
            // null return is default from setUp(); // 无已有会员
            when(vipMapper.insert(any(Vip.class))).thenReturn(1); // save成功
            doNothing().when(payRecordService).saveRelatedId(any());

            Vip result = vipService.activateVip("user001", 1, "order001");

            assertNotNull(result);
            assertEquals(1, result.getVipType());
            assertEquals(1, result.getState()); // 生效中
            assertNotNull(result.getExpireTime());
            // 过期时间应约为1个月后
            assertTrue(result.getExpireTime().isAfter(LocalDateTime.now().plusDays(29)));
            assertTrue(result.getExpireTime().isBefore(LocalDateTime.now().plusMonths(1).plusMinutes(1)));

            // 验证支付记录被标记为已使用(relatedId=会员ID)
            verify(payRecordService).saveRelatedId(argThat((PayRecord pr) ->
                    pr.getRelatedId() != null && pr.getRelatedId().equals(result.getId())));
        }

        @Test
        @DisplayName("季卡(vipType=2): 正常激活，过期时间=3个月后")
        void quarterlyCard_success() {
            PayRecord payRecord = new PayRecord();
            payRecord.setOrderNum("order002");
            payRecord.setUserId("user001");
            payRecord.setPayState(PayState.PAID.getCode());
            payRecord.setAmount(new BigDecimal("25.90"));

            doReturn(payRecord).when(payRecordService).getByOrderNum(any(), any());
            when(payRecordService.claimIfUnused(any(), any(), any())).thenReturn(true);
            // null return is default from setUp();
            when(vipMapper.insert(any(Vip.class))).thenReturn(1);
            doNothing().when(payRecordService).saveRelatedId(any());

            Vip result = vipService.activateVip("user001", 2, "order002");

            assertNotNull(result);
            assertEquals(2, result.getVipType());
            // 过期时间应约为3个月后
            assertTrue(result.getExpireTime().isAfter(LocalDateTime.now().plusMonths(2).plusDays(29)));
        }

        @Test
        @DisplayName("年卡(vipType=3): 正常激活，过期时间=1年后")
        void yearlyCard_success() {
            PayRecord payRecord = new PayRecord();
            payRecord.setOrderNum("order003");
            payRecord.setUserId("user001");
            payRecord.setPayState(PayState.PAID.getCode());
            payRecord.setAmount(new BigDecimal("88.00"));

            doReturn(payRecord).when(payRecordService).getByOrderNum(any(), any());
            when(payRecordService.claimIfUnused(any(), any(), any())).thenReturn(true);
            // null return is default from setUp();
            when(vipMapper.insert(any(Vip.class))).thenReturn(1);
            doNothing().when(payRecordService).saveRelatedId(any());

            Vip result = vipService.activateVip("user001", 3, "order003");

            assertNotNull(result);
            assertEquals(3, result.getVipType());
            // 过期时间应约为1年后
            assertTrue(result.getExpireTime().isAfter(LocalDateTime.now().plusMonths(11).plusDays(29)));
        }

        @Test
        @DisplayName("支付金额等于VIP价格: 正常激活")
        void exactPriceAmount_success() {
            PayRecord payRecord = new PayRecord();
            payRecord.setOrderNum("order004");
            payRecord.setUserId("user001");
            payRecord.setPayState(PayState.PAID.getCode());
            payRecord.setAmount(new BigDecimal("88.00")); // 刚好等于年卡价格

            doReturn(payRecord).when(payRecordService).getByOrderNum(any(), any());
            when(payRecordService.claimIfUnused(any(), any(), any())).thenReturn(true);
            // null return is default from setUp();
            when(vipMapper.insert(any(Vip.class))).thenReturn(1);
            doNothing().when(payRecordService).saveRelatedId(any());

            Vip result = vipService.activateVip("user001", 3, "order004");
            assertNotNull(result);
            assertEquals(1, result.getState());
        }

        @Test
        @DisplayName("支付金额大于VIP价格: 正常激活（多付不拒绝）")
        void overpaidAmount_success() {
            PayRecord payRecord = new PayRecord();
            payRecord.setOrderNum("order005");
            payRecord.setUserId("user001");
            payRecord.setPayState(PayState.PAID.getCode());
            payRecord.setAmount(new BigDecimal("100.00")); // 大于月卡9.90

            doReturn(payRecord).when(payRecordService).getByOrderNum(any(), any());
            when(payRecordService.claimIfUnused(any(), any(), any())).thenReturn(true);
            // null return is default from setUp();
            when(vipMapper.insert(any(Vip.class))).thenReturn(1);
            doNothing().when(payRecordService).saveRelatedId(any());

            Vip result = vipService.activateVip("user001", 1, "order005");
            assertNotNull(result);
        }
    }
}
