package com.feige.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.exception.BusinessException;
import com.feige.common.event.DomainEventPublisher;
import com.feige.service.config.WeChatPayConfig;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.mapper.PayRecordMapper;
import com.feige.service.domain.payment.service.PaymentCompensationService;
import com.feige.service.domain.payment.service.UserWalletService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.payment.service.impl.PaymentServiceImpl;
import com.feige.service.domain.social.service.ScoreRecordService;
import com.feige.service.domain.social.service.SignUpService;
import com.feige.service.domain.trade.service.SecondhandService;
import com.feige.service.domain.user.service.MinorProtectionService;
import com.feige.service.domain.user.service.UserService;
import com.feige.service.domain.user.service.VirtualPaymentComplianceService;
import com.feige.service.domain.user.service.VipService;
import com.feige.service.mq.MessageProducer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * V8-R1修复(dim-offensive 渗透审计)专项:
 * <ul>
 *   <li>A-1(P0): VIP 退款回收权益 — 全额退款 CAS 吊销有效会员；无有效会员拒绝退款；
 *       部分退款(激活后多付差额)不吊销；退款失败回调恢复被吊销会员。</li>
 *   <li>A-2(P1): SIGNUP 押金 — 报名有效(state in 0,1)拒绝用户通道退款；已取消/未报名放行。</li>
 *   <li>A-3(P1): 支付返积分退款冲销 — RECHARGE/VIP 退款成功按退款额×10 原子扣回，
 *       余额不足落 REFUND_SCORE_CLAWBACK 人工补偿，非积分类订单不冲销。</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class PaymentRefundEntitlementClawbackTest extends MybatisPlusTestBase {

    @Mock private PayRecordMapper mapper;
    @Mock private UserService userService;
    @Mock private WeChatPayConfig payConfig;
    @Mock private ErrandOrderService errandService;
    @Mock private SecondhandService secondhandService;
    @Mock private WalletService walletService;
    @Mock private UserWalletService userWalletService;
    @Mock private PaymentCompensationService compensationService;
    @Mock private DomainEventPublisher eventPublisher;
    @Mock private MessageProducer messageProducer;
    @Mock private VirtualPaymentComplianceService complianceService;
    @Mock private StringRedisTemplate redis;
    @Mock private MinorProtectionService minorProtectionService;
    @Mock private VipService vipService;
    @Mock private ScoreRecordService scoreRecordService;
    @Mock private SignUpService signUpService;

    private PaymentServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new PaymentServiceImpl(userService, payConfig, errandService, secondhandService,
                walletService, userWalletService, compensationService, eventPublisher, messageProducer,
                new ObjectMapper(), complianceService, redis, minorProtectionService);
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        ReflectionTestUtils.setField(service, "vipService", vipService);
        ReflectionTestUtils.setField(service, "scoreRecordService", scoreRecordService);
        ReflectionTestUtils.setField(service, "signUpService", signUpService);
    }

    private com.wechat.pay.java.service.refund.RefundService mockRefundService() {
        com.wechat.pay.java.service.refund.RefundService refundService =
                mock(com.wechat.pay.java.service.refund.RefundService.class);
        when(payConfig.getRefundService()).thenReturn(refundService);
        return refundService;
    }

    // ==================== A-1: VIP 退款回收权益 ====================

    @Test
    @DisplayName("VIP全额退款: 先CAS吊销有效会员再发起微信退款(吊销先于渠道调用)")
    void vipFullRefundRevokesVipBeforeChannelCall() {
        PayRecord record = new PayRecord().setId(1L).setOrderNum("vip_o1").setUserId("u1")
                .setAmount(new BigDecimal("30")).setRefundAmount(BigDecimal.ZERO)
                .setOrderType("VIP");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(isNull(), any())).thenReturn(1);
        when(vipService.revokeVipForRefund(eq("u1"), any())).thenReturn(true);
        var refundService = mockRefundService();

        int result = service.refundWithOrderNum(new BigDecimal("30"), "vip_o1");

        assertEquals(1, result);
        verify(vipService).revokeVipForRefund(eq("u1"), any());
        verify(refundService).create(any());
        // 吊销必须发生在渠道受理之前（钱退出去之前权益先收回来）
        InOrder inOrder = inOrder(vipService, refundService);
        inOrder.verify(vipService).revokeVipForRefund(eq("u1"), any());
        inOrder.verify(refundService).create(any());
    }

    @Test
    @DisplayName("VIP退款且无有效会员(未激活/已过期): 拒绝退款，不发起渠道退款")
    void vipRefundRejectedWhenNoActiveVip() {
        PayRecord record = new PayRecord().setId(2L).setOrderNum("vip_o2").setUserId("u2")
                .setAmount(new BigDecimal("30")).setRefundAmount(BigDecimal.ZERO)
                .setOrderType("VIP");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(isNull(), any())).thenReturn(1);
        when(vipService.revokeVipForRefund(eq("u2"), any())).thenReturn(false);

        assertThrows(BusinessException.class,
                () -> service.refundWithOrderNum(new BigDecimal("30"), "vip_o2"));
        verify(vipService).revokeVipForRefund(eq("u2"), any());
        verify(payConfig, never()).getRefundService();
    }

    @Test
    @DisplayName("VIP部分退款(激活后多付差额退回): 不吊销会员，退款放行")
    void vipPartialRefundDoesNotRevoke() {
        PayRecord record = new PayRecord().setId(3L).setOrderNum("vip_o3").setUserId("u3")
                .setAmount(new BigDecimal("50")).setRefundAmount(BigDecimal.ZERO)
                .setOrderType("VIP");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(isNull(), any())).thenReturn(1);
        var refundService = mockRefundService();

        int result = service.refundWithOrderNum(new BigDecimal("20"), "vip_o3");

        assertEquals(1, result);
        verify(vipService, never()).revokeVipForRefund(anyString(), any());
        verify(refundService).create(any());
    }

    @Test
    @DisplayName("VIP累计部分退款退满时: 触发权益吊销(补齐差额那笔即全额退款)")
    void vipCumulativeFullRefundTriggersRevoke() {
        PayRecord record = new PayRecord().setId(4L).setOrderNum("vip_o4").setUserId("u4")
                .setAmount(new BigDecimal("30")).setRefundAmount(new BigDecimal("29"))
                .setOrderType("VIP");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(isNull(), any())).thenReturn(1);
        when(vipService.revokeVipForRefund(eq("u4"), any())).thenReturn(true);
        var refundService = mockRefundService();

        int result = service.refundWithOrderNum(BigDecimal.ONE, "vip_o4");

        assertEquals(1, result);
        verify(vipService).revokeVipForRefund(eq("u4"), any());
        verify(refundService).create(any());
    }

    @Test
    @DisplayName("VIP退款失败回调: 恢复被吊销的会员(幂等键按退款流水粒度)")
    void vipRefundFailureRestoresRevokedVip() {
        PayRecord record = new PayRecord().setId(5L).setOrderNum("vip_o5").setUserId("u5")
                .setAmount(new BigDecimal("30")).setRefundAmount(new BigDecimal("30"))
                .setOrderType("VIP")
                .setRefundNum("[{\"no\":\"vip_o5_R1\",\"amount\":\"30\"}]")
                .setRelatedId("vipId-1");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(isNull(), any())).thenReturn(1);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        when(vipService.restoreVipRevokedForRefund("vipId-1")).thenReturn(true);

        service.handleRefundSuccess("vip_o5_R1", false, new BigDecimal("30"), "vip_o5");

        verify(vipService).restoreVipRevokedForRefund("vipId-1");
        verify(compensationService, never()).recordCompensation(anyString(), anyString(), any(),
                anyString(), any(), anyString());
    }

    @Test
    @DisplayName("VIP退款失败回调且恢复失败: 落 VIP_REFUND_RESTORE 人工补偿")
    void vipRefundFailureRestoreFailureFallsToCompensation() {
        PayRecord record = new PayRecord().setId(6L).setOrderNum("vip_o6").setUserId("u6")
                .setAmount(new BigDecimal("30")).setRefundAmount(new BigDecimal("30"))
                .setOrderType("VIP")
                .setRefundNum("[{\"no\":\"vip_o6_R1\",\"amount\":\"30\"}]")
                .setRelatedId("vipId-2");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(isNull(), any())).thenReturn(1);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        when(vipService.restoreVipRevokedForRefund("vipId-2")).thenReturn(false);

        service.handleRefundSuccess("vip_o6_R1", false, new BigDecimal("30"), "vip_o6");

        verify(compensationService).recordCompensation(eq("vip_o6_R1"), eq("u6"),
                eq(new BigDecimal("30")), eq("VIP_REFUND_RESTORE"), eq("vipId-2"), anyString());
    }

    // ==================== A-2: SIGNUP 押金退款不取消报名 ====================

    @Test
    @DisplayName("SIGNUP退款: 报名有效(state=0已报名)拒绝退款 — 堵住付押金锁名额后白嫖退款")
    void signupRefundRejectedWhenSignedUp() {
        PayRecord record = new PayRecord().setId(7L).setOrderNum("signup_o7").setUserId("u7")
                .setAmount(new BigDecimal("50")).setRefundAmount(BigDecimal.ZERO)
                .setOrderType("SIGNUP").setRelatedId("act-1");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(isNull(), any())).thenReturn(1);
        when(signUpService.hasSignedUp("act-1", "u7")).thenReturn(true);

        assertThrows(BusinessException.class,
                () -> service.refundWithOrderNum(new BigDecimal("50"), "signup_o7"));
        verify(payConfig, never()).getRefundService();
    }

    @Test
    @DisplayName("SIGNUP退款: 已核销(state=1)同样拒绝退款(已入场消费)")
    void signupRefundRejectedWhenCheckedIn() {
        PayRecord record = new PayRecord().setId(8L).setOrderNum("signup_o8").setUserId("u8")
                .setAmount(new BigDecimal("50")).setRefundAmount(BigDecimal.ZERO)
                .setOrderType("SIGNUP").setRelatedId("act-2");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(isNull(), any())).thenReturn(1);
        // hasSignedUp 覆盖 state in(0,1)，已核销记录同样命中
        when(signUpService.hasSignedUp("act-2", "u8")).thenReturn(true);

        assertThrows(BusinessException.class,
                () -> service.refundWithOrderNum(new BigDecimal("50"), "signup_o8"));
        verify(payConfig, never()).getRefundService();
    }

    @Test
    @DisplayName("SIGNUP退款: 已取消报名(state=2, hasSignedUp=false)放行退款")
    void signupRefundAllowedAfterCancel() {
        PayRecord record = new PayRecord().setId(9L).setOrderNum("signup_o9").setUserId("u9")
                .setAmount(new BigDecimal("50")).setRefundAmount(BigDecimal.ZERO)
                .setOrderType("SIGNUP").setRelatedId("act-3");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(isNull(), any())).thenReturn(1);
        when(signUpService.hasSignedUp("act-3", "u9")).thenReturn(false);
        var refundService = mockRefundService();

        int result = service.refundWithOrderNum(new BigDecimal("50"), "signup_o9");

        assertEquals(1, result);
        verify(signUpService).hasSignedUp("act-3", "u9");
        verify(refundService).create(any());
    }

    @Test
    @DisplayName("SIGNUP退款: 从未报名(无SignUpInfo记录)放行退款")
    void signupRefundAllowedWhenNeverSignedUp() {
        PayRecord record = new PayRecord().setId(10L).setOrderNum("signup_o10").setUserId("u10")
                .setAmount(new BigDecimal("50")).setRefundAmount(BigDecimal.ZERO)
                .setOrderType("SIGNUP").setRelatedId("act-4");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(isNull(), any())).thenReturn(1);
        when(signUpService.hasSignedUp("act-4", "u10")).thenReturn(false);
        var refundService = mockRefundService();

        int result = service.refundWithOrderNum(new BigDecimal("50"), "signup_o10");

        assertEquals(1, result);
        verify(refundService).create(any());
    }

    // ==================== A-3: 支付返积分退款冲销 ====================

    @Test
    @DisplayName("RECHARGE退款成功回调: 按退款额×10冲销积分(30元→300分)")
    void rechargeRefundSuccessClawsBackScore() {
        PayRecord record = new PayRecord().setId(11L).setOrderNum("recharge_o11").setUserId("u11")
                .setAmount(new BigDecimal("100")).setRefundAmount(new BigDecimal("30"))
                .setOrderType("RECHARGE")
                .setRefundNum("[{\"no\":\"recharge_o11_R1\",\"amount\":\"30\"}]");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(isNull(), any())).thenReturn(1);
        when(scoreRecordService.clawbackScore(eq("u11"), eq(300), eq("recharge_o11_R1"))).thenReturn(true);

        service.handleRefundSuccess("recharge_o11_R1", true, new BigDecimal("30"), "recharge_o11");

        verify(scoreRecordService).clawbackScore("u11", 300, "recharge_o11_R1");
        verify(compensationService, never()).recordCompensation(anyString(), anyString(), any(),
                anyString(), any(), anyString());
    }

    @Test
    @DisplayName("VIP退款成功回调: 同样冲销支付返积分(与发放侧actionType=8对偶)")
    void vipRefundSuccessClawsBackScore() {
        PayRecord record = new PayRecord().setId(12L).setOrderNum("vip_o12").setUserId("u12")
                .setAmount(new BigDecimal("30")).setRefundAmount(new BigDecimal("30"))
                .setOrderType("VIP")
                .setRefundNum("[{\"no\":\"vip_o12_R1\",\"amount\":\"30\"}]");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(isNull(), any())).thenReturn(1);
        when(scoreRecordService.clawbackScore(eq("u12"), eq(300), eq("vip_o12_R1"))).thenReturn(true);

        service.handleRefundSuccess("vip_o12_R1", true, new BigDecimal("30"), "vip_o12");

        verify(scoreRecordService).clawbackScore("u12", 300, "vip_o12_R1");
    }

    @Test
    @DisplayName("退款成功但积分余额不足: 不阻断回调，落 REFUND_SCORE_CLAWBACK 人工补偿")
    void refundSuccessClawbackInsufficientFallsToCompensation() {
        PayRecord record = new PayRecord().setId(13L).setOrderNum("recharge_o13").setUserId("u13")
                .setAmount(new BigDecimal("100")).setRefundAmount(new BigDecimal("30"))
                .setOrderType("RECHARGE")
                .setRefundNum("[{\"no\":\"recharge_o13_R1\",\"amount\":\"30\"}]");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(isNull(), any())).thenReturn(1);
        when(scoreRecordService.clawbackScore(eq("u13"), eq(300), eq("recharge_o13_R1"))).thenReturn(false);

        service.handleRefundSuccess("recharge_o13_R1", true, new BigDecimal("30"), "recharge_o13");

        verify(scoreRecordService).clawbackScore("u13", 300, "recharge_o13_R1");
        verify(compensationService).recordCompensation(eq("recharge_o13_R1"), eq("u13"),
                eq(new BigDecimal("30")), eq("REFUND_SCORE_CLAWBACK"), eq("300"), anyString());
    }

    @Test
    @DisplayName("回调状态CAS未命中(多笔在途退款后到账): 仍按该笔流水冲销积分(流水粒度幂等由clawbackScore保证)")
    void refundSuccessClawbackNotGatedByStateCas() {
        PayRecord record = new PayRecord().setId(14L).setOrderNum("recharge_o14").setUserId("u14")
                .setAmount(new BigDecimal("100")).setRefundAmount(new BigDecimal("100"))
                .setOrderType("RECHARGE")
                .setRefundNum("[{\"no\":\"recharge_o14_R1\",\"amount\":\"40\"},{\"no\":\"recharge_o14_R2\",\"amount\":\"60\"}]");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        // 第一笔已把订单置 REFUNDED，第二笔成功回调 CAS 未命中
        when(mapper.update(isNull(), any())).thenReturn(0);
        when(scoreRecordService.clawbackScore(eq("u14"), eq(600), eq("recharge_o14_R2"))).thenReturn(true);

        service.handleRefundSuccess("recharge_o14_R2", true, new BigDecimal("60"), "recharge_o14");

        verify(scoreRecordService).clawbackScore("u14", 600, "recharge_o14_R2");
    }

    @Test
    @DisplayName("非积分类订单(SECONDHAND)退款成功: 不触发积分冲销")
    void nonScoreOrderRefundSkipsClawback() {
        PayRecord record = new PayRecord().setId(15L).setOrderNum("sh_o15").setUserId("u15")
                .setAmount(new BigDecimal("100")).setRefundAmount(new BigDecimal("100"))
                .setOrderType("SECONDHAND")
                .setRefundNum("[{\"no\":\"sh_o15_R1\",\"amount\":\"100\"}]");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(isNull(), any())).thenReturn(1);

        service.handleRefundSuccess("sh_o15_R1", true, new BigDecimal("100"), "sh_o15");

        verify(scoreRecordService, never()).clawbackScore(anyString(), anyInt(), anyString());
    }
}
