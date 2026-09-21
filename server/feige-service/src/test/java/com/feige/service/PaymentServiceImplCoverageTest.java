package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.enums.PayState;
import com.feige.common.exception.BusinessException;
import com.feige.common.enums.ErrandOrderState;
import com.feige.service.config.DynamicPayConfigManager;
import com.feige.service.config.WeChatPayConfig;
import com.feige.service.domain.ai.service.AITokenService;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.entity.PaymentCompensation;
import com.feige.service.domain.payment.mapper.PayRecordMapper;
import com.feige.service.domain.payment.service.PaymentCompensationService;
import com.feige.service.domain.payment.service.UserWalletService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.payment.service.impl.PaymentServiceImpl;
import com.feige.service.domain.social.service.PartyService;
import com.feige.service.domain.social.service.ScoreRecordService;
import com.feige.service.domain.social.service.SignUpService;
import com.feige.service.domain.trade.entity.Secondhand;
import com.feige.service.domain.trade.service.SecondhandService;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import com.feige.service.domain.user.service.VirtualPaymentComplianceService;
import com.feige.service.mq.MessageProducer;
import com.feige.common.event.DomainEventPublisher;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.wechat.pay.java.service.payments.jsapi.JsapiService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * PaymentServiceImpl 覆盖补充测试 — 资金安全核心路径
 *
 * 覆盖: 补偿重试全分支(D3-07)/超时关单(P2-12)/跑腿履约对账(D3-06)/
 * 退款业务状态校验(D3-01/D3-05/V3-R1-1/V5-R1-1/V8-R1)/退款积分冲销/关单释放预订
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class PaymentServiceImplCoverageTest extends MybatisPlusTestBase {

    @Mock private UserService userService;
    @Mock private WeChatPayConfig weChatPayConfig;
    @Mock private ErrandOrderService errandOrderService;
    @Mock private SecondhandService secondhandService;
    @Mock private WalletService walletService;
    @Mock private UserWalletService userWalletService;
    @Mock private PaymentCompensationService paymentCompensationService;
    @Mock private DomainEventPublisher eventPublisher;
    @Mock private MessageProducer messageProducer;
    @Mock private VirtualPaymentComplianceService complianceService;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private com.feige.service.domain.user.service.MinorProtectionService minorProtectionService;
    @Mock private PayRecordMapper payRecordMapper;

    private PaymentServiceImpl svc;

    @BeforeEach
    void setUp() {
        svc = new PaymentServiceImpl(
                userService, weChatPayConfig, errandOrderService, secondhandService,
                walletService, userWalletService, paymentCompensationService,
                eventPublisher, messageProducer, new ObjectMapper(),
                complianceService, redisTemplate, minorProtectionService);
        ReflectionTestUtils.setField(svc, "baseMapper", payRecordMapper);
    }

    private PaymentCompensation comp(String type, BigDecimal amount) {
        PaymentCompensation c = new PaymentCompensation();
        c.setId(1L);
        c.setCompType(type);
        c.setUserId("u1");
        c.setAmount(amount);
        c.setOrderNum("o-001");
        return c;
    }

    // ==================== retryCompensations (D3-07) ====================

    @Test
    @DisplayName("补偿重试-RECHARGE: 钱包入账+标记已补偿")
    void retryCompensations_recharge() {
        when(paymentCompensationService.findPending(50)).thenReturn(List.of(comp("RECHARGE", new BigDecimal("5.00"))));

        svc.retryCompensations();

        verify(walletService).addBalanceInternal(eq("u1"), eq(new BigDecimal("5.00")),
                contains("o-001"), eq("SYSTEM_PAY_CALLBACK"));
        verify(paymentCompensationService).markCompensated(1L);
    }

    @Test
    @DisplayName("补偿重试-ESCROW_RELEASE: 二手放款+标记已补偿")
    void retryCompensations_escrowRelease() {
        when(paymentCompensationService.findPending(50)).thenReturn(List.of(comp("ESCROW_RELEASE", new BigDecimal("18.50"))));

        svc.retryCompensations();

        verify(walletService).addBalanceInternal(eq("u1"), eq(new BigDecimal("18.50")),
                contains("o-001"), eq("SECONDHAND_ESCROW"));
        verify(paymentCompensationService).markCompensated(1L);
    }

    @Test
    @DisplayName("补偿重试-AI_TOKEN: 5元按×100换算为500资源点")
    void retryCompensations_aiToken() {
        when(paymentCompensationService.findPending(50)).thenReturn(List.of(comp("AI_TOKEN", new BigDecimal("5.00"))));
        AITokenService aiTokenService = mock(AITokenService.class);
        ReflectionTestUtils.setField(svc, "aiTokenService", aiTokenService);

        svc.retryCompensations();

        verify(aiTokenService).rechargeToken("u1", 500, "o-001");
        verify(paymentCompensationService).markCompensated(1L);
    }

    @Test
    @DisplayName("补偿重试-REFUND_FAIL_RESTORE: relatedId解析变更类型2")
    void retryCompensations_refundFailRestore() {
        PaymentCompensation c = comp("REFUND_FAIL_RESTORE", new BigDecimal("3.00"));
        c.setRelatedId("2");
        when(paymentCompensationService.findPending(50)).thenReturn(List.of(c));

        svc.retryCompensations();

        verify(userWalletService).addBalance(eq("u1"), eq(new BigDecimal("3.00")), eq(2), eq("o-001"), anyString());
        verify(paymentCompensationService).markCompensated(1L);
    }

    @Test
    @DisplayName("补偿重试-资金操作抛异常: 递增重试计数而非标记成功")
    void retryCompensations_walletThrows_incrementsRetry() {
        when(paymentCompensationService.findPending(50)).thenReturn(List.of(comp("RECHARGE", BigDecimal.ONE)));
        doThrow(new RuntimeException("wallet down")).when(walletService)
                .addBalanceInternal(any(), any(), any(), any());

        svc.retryCompensations();

        verify(paymentCompensationService, never()).markCompensated(any());
        verify(paymentCompensationService).incrementRetryCount(1L);
    }

    @Test
    @DisplayName("补偿重试-未知类型: 不执行资金操作, 递增计数老化")
    void retryCompensations_unknownType_incrementsOnly() {
        when(paymentCompensationService.findPending(50)).thenReturn(List.of(comp("MYSTERY_TYPE", BigDecimal.TEN)));

        svc.retryCompensations();

        verifyNoInteractions(walletService);
        verify(userWalletService, never()).addBalance(any(), any(), anyInt(), any(), any());
        verify(paymentCompensationService).incrementRetryCount(1L);
    }

    @Test
    @DisplayName("补偿重试-仅人工类型限量老化: 不执行资金操作只递增计数")
    void retryCompensations_manualPending_agedNotExecuted() {
        when(paymentCompensationService.findPending(50)).thenReturn(List.of());
        PaymentCompensation manual = comp("PAYMENT_DLX", BigDecimal.TEN);
        when(paymentCompensationService.findManualPending(10)).thenReturn(List.of(manual));

        svc.retryCompensations();

        verify(walletService, never()).addBalanceInternal(any(), any(), any(), any());
        verify(paymentCompensationService).incrementRetryCount(1L);
        verify(paymentCompensationService, never()).markCompensated(any());
    }

    // ==================== closeExpiredPendingPayments (P2-12) ====================

    private PayRecord pendingWechat(String orderNum, String orderType) {
        PayRecord r = new PayRecord();
        r.setId(100L);
        r.setOrderNum(orderNum);
        r.setPayState(PayState.PENDING.getCode());
        r.setPayType("WECHAT");
        r.setOrderType(orderType);
        r.setUserId("u1");
        r.setCreateTime(LocalDateTime.now().minusHours(1));
        return r;
    }

    @Test
    @DisplayName("超时关单-无过期单: 返回0且不触碰微信渠道")
    void closeExpired_empty_returnsZero() {
        PaymentServiceImpl spySvc = spy(svc);
        doReturn(List.of()).when(spySvc).list(any(LambdaQueryWrapper.class));

        assertEquals(0, spySvc.closeExpiredPendingPayments());
        verify(weChatPayConfig, never()).getJsapiService();
    }

    @Test
    @DisplayName("超时关单-SECONDHAND单: 渠道关单+CAS成功后释放商品预订")
    void closeExpired_secondhand_closesAndReleases() {
        PayRecord record = pendingWechat("sh-001", "SECONDHAND");
        PaymentServiceImpl spySvc = spy(svc);
        doReturn(List.of(record)).when(spySvc).list(any(LambdaQueryWrapper.class));
        JsapiService jsapi = mock(JsapiService.class);
        when(weChatPayConfig.getJsapiService()).thenReturn(jsapi);
        when(payRecordMapper.update(any(), any())).thenReturn(1); // CAS PENDING→CLOSED 命中
        when(secondhandService.update(any(Wrapper.class))).thenReturn(true);

        int closed = spySvc.closeExpiredPendingPayments();

        assertEquals(1, closed);
        verify(jsapi).closeOrder(any());
        verify(payRecordMapper).update(any(), any());
        ArgumentCaptor<Wrapper<Secondhand>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(secondhandService).update(captor.capture());
        assertTrue(captor.getValue().getSqlSegment().contains("order_pay_number"));
    }

    @Test
    @DisplayName("超时关单-渠道侧已支付(ORDERPAID): 保守跳过等待回调履约")
    void closeExpired_channelAlreadyPaid_skips() {
        PayRecord record = pendingWechat("sh-002", "SECONDHAND");
        PaymentServiceImpl spySvc = spy(svc);
        doReturn(List.of(record)).when(spySvc).list(any(LambdaQueryWrapper.class));
        JsapiService jsapi = mock(JsapiService.class);
        when(weChatPayConfig.getJsapiService()).thenReturn(jsapi);
        com.wechat.pay.java.core.exception.ServiceException orderPaid =
                mock(com.wechat.pay.java.core.exception.ServiceException.class);
        when(orderPaid.getErrorCode()).thenReturn("ORDERPAID");
        doThrow(orderPaid).when(jsapi).closeOrder(any());

        assertEquals(0, spySvc.closeExpiredPendingPayments());
        verify(payRecordMapper, never()).update(any(), any());
        verify(secondhandService, never()).update(any(Wrapper.class));
    }

    // ==================== reconcileErrandFulfillment (D3-06) ====================

    @Test
    @DisplayName("履约对账-空批: 直接返回0")
    void reconcile_emptyBatch_returnsZero() {
        PaymentServiceImpl spySvc = spy(svc);
        doReturn(new Page<PayRecord>()).when(spySvc)
                .page(any(Page.class), any(Wrapper.class));

        assertEquals(0, spySvc.reconcileErrandFulfillment());
        verify(errandOrderService, never()).getOne(any(), anyBoolean());
    }

    @Test
    @DisplayName("履约对账-跑腿单不存在或已推进: 跳过不补偿")
    void reconcile_errandGone_skipped() {
        PaymentServiceImpl spySvc = spy(svc);
        Page<PayRecord> page = new Page<>(1, 500, false);
        page.setRecords(List.of(pendingWechat("e-001", "ERRAND")));
        // 首批返回记录, 后续批返回空页终止 while(true) 游标循环
        doReturn(page, new Page<PayRecord>()).when(spySvc).page(any(Page.class), any(Wrapper.class));
        when(errandOrderService.getOne(any(), anyBoolean())).thenReturn(null);
        when(errandOrderService.getById(any())).thenReturn(null); // record.relatedId=null → 不走getById

        assertEquals(0, spySvc.reconcileErrandFulfillment());
        verify(errandOrderService, never()).update(any(Wrapper.class));
    }

    @Test
    @DisplayName("履约对账-待支付单: CAS推进PAID并计入补偿数")
    void reconcile_pendingErrand_advanced() {
        PaymentServiceImpl spySvc = spy(svc);
        PayRecord record = pendingWechat("e-002", "ERRAND");
        record.setId(100L); // 游标 lastId 由此推进
        Page<PayRecord> page = new Page<>(1, 500, false);
        page.setRecords(List.of(record));
        // 首批返回记录, 后续批返回空页终止 while(true) 游标循环
        doReturn(page, new Page<PayRecord>()).when(spySvc).page(any(Page.class), any(Wrapper.class));

        ErrandOrder errand = new ErrandOrder();
        errand.setId("err1");
        errand.setOrderState(ErrandOrderState.PENDING.getCode());
        when(errandOrderService.getOne(any(), anyBoolean())).thenReturn(errand);
        when(errandOrderService.update(any(Wrapper.class))).thenReturn(true); // CAS PENDING→PAID

        assertEquals(1, spySvc.reconcileErrandFulfillment());
        ArgumentCaptor<Wrapper<ErrandOrder>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(errandOrderService).update(captor.capture());
        assertTrue(captor.getValue().getSqlSegment().contains("order_state"));
    }

    // ==================== validateBusinessStateForRefund ====================

    @Test
    @DisplayName("退款校验-二手托管中但卖家已发货: 用户直退拒绝(V9-R0-1)")
    void validateRefund_secondhandShipped_rejected() {
        PayRecord record = pendingWechat("sh-003", "SECONDHAND");
        Secondhand item = new Secondhand().setEscrowState(0).setDeliveryNo("SF0001");
        when(secondhandService.getOne(any(), anyBoolean())).thenReturn(item);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> ReflectionTestUtils.invokeMethod(svc, "validateBusinessStateForRefund", record));
        assertTrue(ex.getMessage().contains("卖家已发货"));
    }

    @Test
    @DisplayName("退款校验-二手escrow=1已放款: 拒绝")
    void validateRefund_secondhandReleased_rejected() {
        PayRecord record = pendingWechat("sh-004", "SECONDHAND");
        when(secondhandService.getOne(any(), anyBoolean()))
                .thenReturn(new Secondhand().setEscrowState(1));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> ReflectionTestUtils.invokeMethod(svc, "validateBusinessStateForRefund", record));
        assertTrue(ex.getMessage().contains("不允许退款"));
    }

    @Test
    @DisplayName("退款校验-仲裁中escrow=4: 用户通道拒绝, 仲裁通道放行(双份支出防线)")
    void validateRefund_arbitration_channelGate() {
        PayRecord record = pendingWechat("sh-005", "SECONDHAND");
        when(secondhandService.getOne(any(), anyBoolean()))
                .thenReturn(new Secondhand().setEscrowState(4));

        assertThrows(BusinessException.class, () -> ReflectionTestUtils.invokeMethod(
                svc, "validateBusinessStateForRefund", record, false));
        assertDoesNotThrow(() -> ReflectionTestUtils.invokeMethod(
                svc, "validateBusinessStateForRefund", record, true));
    }

    @Test
    @DisplayName("退款校验-跑腿单已接单(履约中): 拒绝原路退款(D3-05)")
    void validateRefund_errandAccepted_rejected() {
        PayRecord record = pendingWechat("e-003", "ERRAND");
        ErrandOrder errand = new ErrandOrder();
        errand.setOrderState(ErrandOrderState.ACCEPTED.getCode());
        when(errandOrderService.getById(any())).thenReturn(errand);
        record.setRelatedId("err9");

        BusinessException ex = assertThrows(BusinessException.class,
                () -> ReflectionTestUtils.invokeMethod(svc, "validateBusinessStateForRefund", record));
        assertTrue(ex.getMessage().contains("履约流程"));
    }

    @Test
    @DisplayName("退款校验-组局已占名额: 拒绝(V5-R1-1白嫖席位防线)")
    void validateRefund_partyJoined_rejected() {
        PayRecord record = pendingWechat("pt-001", "PARTY");
        record.setUserId("u1");
        record.setRelatedId("party1");
        PartyService partyService = mock(PartyService.class);
        when(partyService.hasJoined("party1", "u1")).thenReturn(true);
        ReflectionTestUtils.setField(svc, "partyService", partyService);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> ReflectionTestUtils.invokeMethod(svc, "validateBusinessStateForRefund", record));
        assertTrue(ex.getMessage().contains("已加入组局"));
    }

    @Test
    @DisplayName("退款校验-活动押金已报名: 拒绝(V8-R1押金绕过防线)")
    void validateRefund_signupActive_rejected() {
        PayRecord record = pendingWechat("su-001", "SIGNUP");
        record.setUserId("u1");
        record.setRelatedId("act1");
        SignUpService signUpService = mock(SignUpService.class);
        when(signUpService.hasSignedUp("act1", "u1")).thenReturn(true);
        ReflectionTestUtils.setField(svc, "signUpService", signUpService);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> ReflectionTestUtils.invokeMethod(svc, "validateBusinessStateForRefund", record));
        assertTrue(ex.getMessage().contains("取消报名"));
    }

    // ==================== clawbackScoreForRefundSuccess ====================

    @Test
    @DisplayName("积分冲销-非RECHARGE/VIP类型: 未曾发放过积分, 直接返回")
    void clawback_nonRecharge_noop() {
        PayRecord record = pendingWechat("e-010", "ERRAND");

        ReflectionTestUtils.invokeMethod(svc, "clawbackScoreForRefundSuccess", record, "rf1", BigDecimal.TEN);

        verify(paymentCompensationService, never()).recordCompensation(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("积分冲销-退款金额不可确定: 落人工补偿不静默放行")
    void clawback_unknownAmount_recordsManualCompensation() {
        PayRecord record = pendingWechat("rc-001", "RECHARGE");
        record.setAmount(new BigDecimal("50.00"));

        ReflectionTestUtils.invokeMethod(svc, "clawbackScoreForRefundSuccess", record, "rf2", null);

        ArgumentCaptor<String> typeCaptor = ArgumentCaptor.forClass(String.class);
        verify(paymentCompensationService).recordCompensation(eq("rf2"), eq("u1"), any(), typeCaptor.capture(), any(), any());
        assertEquals("REFUND_SCORE_CLAWBACK", typeCaptor.getValue());
    }

    @Test
    @DisplayName("积分冲销-积分服务不可用: 跳过不补偿(不产生资金操作)")
    void clawback_scoreServiceNull_skips() {
        PayRecord record = pendingWechat("rc-002", "RECHARGE");

        ReflectionTestUtils.invokeMethod(svc, "clawbackScoreForRefundSuccess", record, "rf3", BigDecimal.ONE);

        verify(paymentCompensationService, never()).recordCompensation(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("积分冲销-冲销成功: 金额×10取整, 无补偿记录")
    void clawback_success_deductsPoints() {
        PayRecord record = pendingWechat("rc-003", "RECHARGE");
        ScoreRecordService scoreRecordService = mock(ScoreRecordService.class);
        when(scoreRecordService.clawbackScore("u1", 10, "rf4")).thenReturn(true);
        ReflectionTestUtils.setField(svc, "scoreRecordService", scoreRecordService);

        ReflectionTestUtils.invokeMethod(svc, "clawbackScoreForRefundSuccess", record, "rf4", new BigDecimal("1.05"));

        verify(scoreRecordService).clawbackScore("u1", 10, "rf4");
        verify(paymentCompensationService, never()).recordCompensation(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("积分冲销-余额不足: 按应扣积分落人工补偿")
    void clawback_insufficientBalance_compensates() {
        PayRecord record = pendingWechat("rc-004", "RECHARGE");
        ScoreRecordService scoreRecordService = mock(ScoreRecordService.class);
        when(scoreRecordService.clawbackScore("u1", 30, "rf5")).thenReturn(false);
        ReflectionTestUtils.setField(svc, "scoreRecordService", scoreRecordService);

        ReflectionTestUtils.invokeMethod(svc, "clawbackScoreForRefundSuccess", record, "rf5", new BigDecimal("3.00"));

        verify(paymentCompensationService).recordCompensation(eq("rf5"), eq("u1"), eq(new BigDecimal("3.00")),
                eq("REFUND_SCORE_CLAWBACK"), eq("30"), contains("人工扣回"));
    }

    // ==================== releaseReservationForClosedPayment ====================

    @Test
    @DisplayName("关单释放-SECONDHAND: 清空支付单号/申请人, 商品回在售")
    void releaseReservation_secondhand_updatesItem() {
        PayRecord record = pendingWechat("sh-009", "SECONDHAND");
        when(secondhandService.update(any(Wrapper.class))).thenReturn(true);

        ReflectionTestUtils.invokeMethod(svc, "releaseReservationForClosedPayment", record);

        ArgumentCaptor<Wrapper<Secondhand>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(secondhandService).update(captor.capture());
        assertTrue(captor.getValue().getSqlSegment().contains("order_pay_number"));
        verify(errandOrderService, never()).update(any(Wrapper.class));
    }

    @Test
    @DisplayName("关单释放-ERRAND: 仅清空认领支付单号, 保持PENDING可重新支付")
    void releaseReservation_errand_updatesErrand() {
        PayRecord record = pendingWechat("e-020", "ERRAND");
        when(errandOrderService.update(any(Wrapper.class))).thenReturn(true);

        ReflectionTestUtils.invokeMethod(svc, "releaseReservationForClosedPayment", record);

        ArgumentCaptor<Wrapper<ErrandOrder>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(errandOrderService).update(captor.capture());
        assertTrue(captor.getValue().getSqlSegment().contains("order_pay_number"));
        verify(secondhandService, never()).update(any(Wrapper.class));
    }

    // ==================== restoreWalletForFailedRefund (BUG-1/D3-02) ====================

    private PayRecord refundRecord(String orderType, String relatedId) {
        PayRecord record = pendingWechat("rf-001", orderType);
        record.setUserId("u1");
        record.setRelatedId(relatedId);
        record.setAmount(new BigDecimal("6.00"));
        return record;
    }

    @Test
    @DisplayName("退款失败回补-RECHARGE: 流水粒度守卫占位后按充值入账回补")
    void restoreWallet_recharge_addsBalanceOnce() {
        org.springframework.data.redis.core.ValueOperations<String, String> vops =
                mock(org.springframework.data.redis.core.ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(vops);
        when(vops.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);

        ReflectionTestUtils.invokeMethod(svc, "restoreWalletForFailedRefund", refundRecord("RECHARGE", null),
                new BigDecimal("2.00"), "RF-1");

        verify(userWalletService).addBalance(eq("u1"), eq(new BigDecimal("2.00")), eq(1),
                contains("rf-001"), anyString());
    }

    @Test
    @DisplayName("退款失败回补-守卫已存在: 同一流水幂等拦截, 不二次回补")
    void restoreWallet_guardExists_skipped() {
        org.springframework.data.redis.core.ValueOperations<String, String> vops =
                mock(org.springframework.data.redis.core.ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(vops);
        when(vops.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(false);

        ReflectionTestUtils.invokeMethod(svc, "restoreWalletForFailedRefund", refundRecord("RECHARGE", null),
                new BigDecimal("2.00"), "RF-1");

        verify(userWalletService, never()).addBalance(any(), any(), anyInt(), any(), anyString());
    }

    @Test
    @DisplayName("退款失败回补-AI_TOKEN: 资源点返还(×100换算), 非钱包入账")
    void restoreWallet_aiToken_restoresTokens() {
        com.feige.service.domain.ai.service.AITokenService aiTokenService =
                mock(com.feige.service.domain.ai.service.AITokenService.class);
        ReflectionTestUtils.setField(svc, "aiTokenService", aiTokenService);
        org.springframework.data.redis.core.ValueOperations<String, String> vops =
                mock(org.springframework.data.redis.core.ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(vops);
        when(vops.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);

        ReflectionTestUtils.invokeMethod(svc, "restoreWalletForFailedRefund", refundRecord("AI_TOKEN", null),
                new BigDecimal("3.00"), "RF-2");

        verify(aiTokenService).refundRestoreTokens(eq("u1"), eq(300), anyString());
        verify(userWalletService, never()).addBalance(any(), any(), anyInt(), any(), anyString());
    }

    @Test
    @DisplayName("退款失败回补-ADMIRE: 目标用户取 relatedId(作者), changeType=3")
    void restoreWallet_admire_targetsAuthor() {
        org.springframework.data.redis.core.ValueOperations<String, String> vops =
                mock(org.springframework.data.redis.core.ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(vops);
        when(vops.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);

        ReflectionTestUtils.invokeMethod(svc, "restoreWalletForFailedRefund", refundRecord("ADMIRE", "author-9"),
                new BigDecimal("1.50"), "RF-3");

        verify(userWalletService).addBalance(eq("author-9"), eq(new BigDecimal("1.50")), eq(3),
                contains("rf-001"), anyString());
    }

    @Test
    @DisplayName("退款失败回补-VIP: 走会员恢复专用分支而非钱包入账(V8-R1)")
    void restoreWallet_vip_usesVipRestore() {
        com.feige.service.domain.user.service.VipService vipService =
                mock(com.feige.service.domain.user.service.VipService.class);
        when(vipService.restoreVipRevokedForRefund("019517ef-aaaa-7abc-8def-0123456789ab")).thenReturn(true);
        ReflectionTestUtils.setField(svc, "vipService", vipService);
        org.springframework.data.redis.core.ValueOperations<String, String> vops =
                mock(org.springframework.data.redis.core.ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(vops);
        when(vops.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);

        ReflectionTestUtils.invokeMethod(svc, "restoreWalletForFailedRefund", refundRecord("VIP",
                        "019517ef-aaaa-7abc-8def-0123456789ab"), new BigDecimal("9.90"), "RF-4");

        verify(vipService).restoreVipRevokedForRefund("019517ef-aaaa-7abc-8def-0123456789ab");
        verify(userWalletService, never()).addBalance(any(), any(), anyInt(), any(), anyString());
    }

    // ==================== retryCompensations 补充分支 ====================

    @Test
    @DisplayName("补偿重试-ERRAND_FULFILL: CAS 推进成功即标记已补偿(D3-06)")
    void retryCompensations_errandFulfill_advanced() {
        PaymentCompensation c = comp("ERRAND_FULFILL", new BigDecimal("8.00"));
        c.setRelatedId("err-77");
        when(paymentCompensationService.findPending(50)).thenReturn(List.of(c));
        when(errandOrderService.update(any(Wrapper.class))).thenReturn(true); // CAS PENDING→PAID

        svc.retryCompensations();

        verify(paymentCompensationService).markCompensated(1L);
    }

    @Test
    @DisplayName("补偿重试-TRANSFER_REFUND: 提现失败退回骑手余额")
    void retryCompensations_transferRefund_restoresRiderBalance() {
        PaymentCompensation c = comp("TRANSFER_REFUND", new BigDecimal("6.60"));
        when(paymentCompensationService.findPending(50)).thenReturn(List.of(c));

        svc.retryCompensations();

        verify(walletService).restoreRiderBalance(eq("u1"), eq(new BigDecimal("6.60")),
                contains("o-001"));
        verify(paymentCompensationService).markCompensated(1L);
    }
}
