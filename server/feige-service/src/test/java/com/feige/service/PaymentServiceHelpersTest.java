package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.feige.service.config.WeChatPayConfig;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.mapper.PayRecordMapper;
import com.feige.service.domain.payment.service.PaymentCompensationService;
import com.feige.service.domain.payment.service.UserWalletService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.payment.service.impl.PaymentServiceImpl;
import com.feige.service.domain.user.service.UserService;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.VirtualPaymentComplianceService;
import com.feige.service.mq.MessageProducer;
import com.feige.common.event.DomainEventPublisher;
import com.feige.common.event.PaymentCompletedEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.enums.PayState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import com.wechat.pay.java.service.payments.jsapi.JsapiService;
import com.wechat.pay.java.service.payments.jsapi.model.PrepayResponse;
import com.wechat.pay.java.service.refund.RefundService;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentServiceHelpersTest extends MybatisPlusTestBase {

    @Mock private PayRecordMapper mapper;
    @Mock private UserService userService;
    @Mock private WeChatPayConfig weChatPayConfig;
    @Mock private ErrandOrderService errandOrderService;
    @Mock private com.feige.service.domain.trade.service.SecondhandService secondhandService;
    @Mock private WalletService walletService;
    @Mock private UserWalletService userWalletService;
    @Mock private PaymentCompensationService compensationService;
    @Mock private DomainEventPublisher eventPublisher;
    @Mock private MessageProducer messageProducer;
    @Mock private VirtualPaymentComplianceService complianceService;
    @Mock private StringRedisTemplate redisTemplate;

    private PaymentServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new PaymentServiceImpl(userService, weChatPayConfig, errandOrderService,
                secondhandService, walletService, userWalletService, compensationService,
                eventPublisher, messageProducer, new ObjectMapper(), complianceService, redisTemplate,
                mock(com.feige.service.domain.user.service.MinorProtectionService.class));
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
    }

    @Test
    void yuanToFenValidatesAndRoundsMonetaryValues() {
        assertEquals(123L, (long) invoke("yuanToFen", BigDecimal.valueOf(1.23)));
        assertEquals(124L, (long) invoke("yuanToFen", new BigDecimal("1.235")));
        assertThrows(RuntimeException.class, () -> invoke("yuanToFen", (Object) null));
        assertThrows(RuntimeException.class, () -> invoke("yuanToFen", BigDecimal.ZERO));
        assertThrows(RuntimeException.class, () -> invoke("yuanToFen", new BigDecimal("-0.01")));
    }

    @Test
    void refundSequenceParserSupportsJsonLegacyAndMalformedValues() {
        assertEquals(8, (int) invoke("extractMaxRefundSeq",
                "[{\"no\":\"order_R2\"},{\"no\":\"order_R8\"}]"));
        assertEquals(4, (int) invoke("extractMaxRefundSeq", "order_R4"));
        assertEquals(0, (int) invoke("extractMaxRefundSeq", "order"));
        assertEquals(0, (int) invoke("extractMaxRefundSeq", "[{\"no\":\"broken\"}"));
        assertEquals(0, (int) invoke("extractSeqFromRefundNo", (Object) null));
        assertEquals(0, (int) invoke("extractSeqFromRefundNo", "order_Rx"));
    }

    @Test
    void refundEntryAppenderPreservesExistingDataAndFallbacksOnInvalidJson() throws Exception {
        String empty = invoke("appendRefundEntry", null, "refund_R1", new BigDecimal("2.50"));
        String legacy = invoke("appendRefundEntry", "refund-old", "refund_R2", BigDecimal.ONE);
        String json = invoke("appendRefundEntry", "[{\"no\":\"refund_R1\",\"amount\":\"2.50\"}]",
                "refund_R2", BigDecimal.ONE);
        String invalid = invoke("appendRefundEntry", "[broken", "refund_R3", BigDecimal.ONE);

        assertEquals(1, new ObjectMapper().readTree(empty).size());
        assertEquals(2, new ObjectMapper().readTree(legacy).size());
        assertEquals(2, new ObjectMapper().readTree(json).size());
        assertEquals("refund_R3", invalid);
    }

    @Test
    void refundAmountExtractorFindsMatchingEntryOnly() {
        String records = "[{\"no\":\"refund_R1\",\"amount\":\"2.50\"},{\"no\":\"refund_R2\",\"amount\":\"1.25\"}]";

        assertEquals(new BigDecimal("1.25"), invoke("extractRefundAmount", records, "refund_R2"));
        assertNull(invoke("extractRefundAmount", records, "missing"));
        assertNull(invoke("extractRefundAmount", "refund_R1", "refund_R1"));
        assertNull(invoke("extractRefundAmount", null, "refund_R1"));
    }

    @Test
    void paymentStatsUsesBigDecimalAndHandlesEmptyAggregateRows() {
        Map<String, Object> income = new HashMap<>();
        income.put("total", "123.456");
        Map<String, Object> refund = new HashMap<>();
        refund.put("total", "4.5");
        Map<String, Object> month = new HashMap<>();
        month.put("total", "1000");
        when(mapper.selectMaps(any(QueryWrapper.class))).thenReturn(List.of(income), List.of(refund), List.of(month));
        when(mapper.selectCount(any())).thenReturn(3L);

        Map<String, Object> result = service.getPaymentStats();

        assertEquals("123.46", result.get("todayIncome"));
        assertEquals("4.50", result.get("todayExpense"));
        assertEquals(3L, result.get("pendingRefunds"));
        assertEquals("1000.00", result.get("monthTotal"));
    }

    @Test
    void paymentStatsDefaultsMissingAggregatesToZero() {
        when(mapper.selectMaps(any(QueryWrapper.class))).thenReturn(List.of(), List.of(), List.of());
        when(mapper.selectCount(any())).thenReturn(0L);

        Map<String, Object> result = service.getPaymentStats();

        assertEquals("0.00", result.get("todayIncome"));
        assertEquals("0.00", result.get("todayExpense"));
        assertEquals(0L, result.get("pendingRefunds"));
        assertEquals("0.00", result.get("monthTotal"));
    }

    @Test
    void paymentSigningAndOrderInferenceFollowStableFormats() {
        String virtual = invoke("generateVirtualPaySign", "app", "1", "nonce", "prepay", "secret");
        assertNotNull(virtual);
        assertFalse(virtual.isBlank());

        Map<String, String> params = new java.util.TreeMap<>();
        params.put("b", "2");
        params.put("a", "1");
        params.put("empty", "");
        String tianque = invoke("generateTianQueSign", params, "key");
        assertEquals(32, tianque.length());
        assertEquals(tianque.toUpperCase(), tianque);

        assertEquals("SIGNUP", invoke("inferOrderType", "signup_123"));
        assertEquals("SIGNUP", invoke("inferOrderType", "x_signup_123"));
        assertEquals("VIP", invoke("inferOrderType", "vip_123"));
        assertEquals("ADMIRE", invoke("inferOrderType", "admire_123"));
        assertEquals("RECHARGE", invoke("inferOrderType", "recharge_123"));
        assertEquals("SEVEN_DAY", invoke("inferOrderType", "sevenDay_123"));
        assertEquals("CLOCK_IN", invoke("inferOrderType", "clockIn_123"));
        assertEquals("ORDER", invoke("inferOrderType", (Object) null));
        assertEquals("ORDER", invoke("inferOrderType", "ordinary-123"));
    }

    @Test
    void refundBusinessStateRejectsReleasedEscrowOnly() {
        PayRecord record = new PayRecord().setOrderNum("SECONDHAND-1").setOrderType("SECONDHAND");
        when(secondhandService.getOne(any(), eq(false)))
                .thenReturn(new com.feige.service.domain.trade.entity.Secondhand().setEscrowState(1));
        assertThrows(RuntimeException.class, () -> invoke("validateBusinessStateForRefund", record));

        when(secondhandService.getOne(any(), eq(false)))
                .thenReturn(new com.feige.service.domain.trade.entity.Secondhand().setEscrowState(0));
        assertDoesNotThrow(() -> invoke("validateBusinessStateForRefund", record));
    }

    @Test
    void executeWechatPaymentCreatesPendingRecordWithServerAmount() {
        com.feige.service.domain.user.entity.User user = new com.feige.service.domain.user.entity.User().setOpenId("openid-1");
        when(userService.getPublicUserInfo("u1")).thenReturn(user);
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        when(mapper.insert((PayRecord) any(PayRecord.class))).thenReturn(1);
        when(weChatPayConfig.getMerchantId()).thenReturn("mch-1");
        JsapiService jsapi = mock(JsapiService.class);
        PrepayResponse prepay = new PrepayResponse();
        prepay.setPrepayId("prepay-1");
        when(weChatPayConfig.getJsapiService()).thenReturn(jsapi);
        when(jsapi.prepay(any())).thenReturn(prepay);

        Object result = invoke("executeWeChatPayment", "app", "u1", new BigDecimal("1.23"),
                "order-1", "desc", "RECHARGE", null);
        assertNotNull(result);
        verify(mapper).insert(argThat((PayRecord record) -> record.getPayState() == PayState.PENDING.getCode()
                && record.getAmount().compareTo(new BigDecimal("1.23")) == 0
                && "RECHARGE".equals(record.getOrderType())));
    }

    @Test
    void fulfillBusinessOrderRoutesOrderAndSimplePaymentTypes() {
        com.feige.service.domain.errand.entity.ErrandOrder order = new com.feige.service.domain.errand.entity.ErrandOrder()
                .setId("e1").setOrderPayNumber("o1");
        when(errandOrderService.getOne(any(), eq(false))).thenReturn(order);
        // D3-06修复: 跑腿履约改为 CAS 推进（PENDING→PAID + 回写支付单号），不再 updateById 全量覆盖
        when(errandOrderService.update(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(true);
        PayRecord record = new PayRecord().setUserId("u1").setAmount(BigDecimal.ONE);
        invoke("fulfillBusinessOrder", "o1", "tx", record, "ORDER", false);
        verify(errandOrderService).update(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));

        assertDoesNotThrow(() -> invoke("fulfillBusinessOrder", "s1", "tx", record, "SIGNUP", false));
        assertDoesNotThrow(() -> invoke("fulfillBusinessOrder", "v1", "tx", record, "VIP", false));
        assertDoesNotThrow(() -> invoke("fulfillBusinessOrder", "d1", "tx", record, "SEVEN_DAY", false));
        assertDoesNotThrow(() -> invoke("fulfillBusinessOrder", "x1", "tx", record, "UNKNOWN", false));
    }

    @Test
    void fulfillBusinessOrderRechargeAndClockInPublishDomainEffects() {
        PayRecord record = new PayRecord().setUserId("u1").setAmount(new BigDecimal("3.00"));
        invoke("fulfillBusinessOrder", "r1", "tx", record, "RECHARGE", false);
        verify(walletService).addBalanceInternal(eq("u1"), eq(new BigDecimal("3.00")), anyString(), eq("SYSTEM_PAY_CALLBACK"));

        invoke("fulfillBusinessOrder", "c1", "tx", record, "CLOCK_IN", false);
        verify(eventPublisher).publish(any(PaymentCompletedEvent.class));
    }

    @Test
    void fulfillBusinessOrderRechargeFailureCreatesCompensation() {
        PayRecord record = new PayRecord().setUserId("u1").setAmount(BigDecimal.ONE);
        doThrow(new IllegalStateException("wallet down")).when(walletService)
                .addBalanceInternal(anyString(), any(), anyString(), anyString());
        invoke("fulfillBusinessOrder", "r1", "tx", record, "RECHARGE", false);
        verify(compensationService).recordCompensation(eq("r1"), eq("u1"), eq(BigDecimal.ONE),
                eq("RECHARGE"), isNull(), contains("wallet down"));
    }

    @Test
    void fulfillBusinessOrderSecondhandUsesCasAndAdmireSettlesAuthor() {
        com.feige.service.domain.trade.entity.Secondhand item = new com.feige.service.domain.trade.entity.Secondhand()
                .setId("i1").setOrderState(1).setEscrowState(null);
        when(secondhandService.getOne(any(), eq(false))).thenReturn(item);
        when(secondhandService.update(any())).thenReturn(true);
        PayRecord record = new PayRecord().setUserId("buyer").setRelatedId("author").setAmount(new BigDecimal("2.00"));
        invoke("fulfillBusinessOrder", "o1", "tx", record, "SECONDHAND", false);
        verify(secondhandService).update(any());

        invoke("fulfillBusinessOrder", "o2", "tx", record, "ADMIRE", false);
        verify(userWalletService).addBalance(eq("author"), eq(new BigDecimal("2.00")), eq(3), eq("o2"), anyString());
    }

    @Test
    void fulfillBusinessOrderAdmireFailureCreatesCompensation() {
        PayRecord record = new PayRecord().setRelatedId("author").setAmount(BigDecimal.ONE);
        doThrow(new IllegalStateException("settle down")).when(userWalletService)
                .addBalance(anyString(), any(), anyInt(), anyString(), anyString());
        invoke("fulfillBusinessOrder", "a1", "tx", record, "ADMIRE", false);
        verify(compensationService).recordCompensation(eq("a1"), eq("author"), eq(BigDecimal.ONE),
                eq("ADMIRE_SETTLE"), eq("author"), contains("settle down"));
    }

    @Test
    void refundWithOrderNumIsIdempotentAndValidatesAmountAndCas() {
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        assertEquals(0, service.refundWithOrderNum(BigDecimal.ONE, "missing"));

        PayRecord record = new PayRecord().setId(1L).setOrderNum("order-1")
                .setAmount(new BigDecimal("5.00")).setRefundAmount(new BigDecimal("5.00"));
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        assertEquals(2, service.refundWithOrderNum(BigDecimal.ONE, "order-1"));

        record.setRefundAmount(new BigDecimal("4.00"));
        assertEquals(0, service.refundWithOrderNum(new BigDecimal("2.00"), "order-1"));
        record.setRefundAmount(BigDecimal.ZERO);
        when(mapper.update(isNull(), any())).thenReturn(0);
        assertEquals(0, service.refundWithOrderNum(BigDecimal.ONE, "order-1"));
    }

    @Test
    void refundWithOrderNumCreatesWechatRefundAndLinksBusinessState() {
        PayRecord record = new PayRecord().setId(2L).setOrderNum("order-2")
                .setOrderType("SECONDHAND").setAmount(new BigDecimal("5.00"))
                .setRefundAmount(BigDecimal.ZERO);
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(isNull(), any())).thenReturn(1);
        RefundService refundService = mock(RefundService.class);
        when(weChatPayConfig.getRefundService()).thenReturn(refundService);
        when(secondhandService.update(any())).thenReturn(true);

        assertEquals(1, service.refundWithOrderNum(new BigDecimal("1.25"), "order-2"));
        verify(refundService).create(any());
        // BUG-1配套修复: 状态回写改用定向 UPDATE(仅写退款单号/REFUNDING 状态/时间)，
        // 不再 updateById 全量覆盖实体，防止把 CAS 刚累加的 refundAmount 回写旧值
        verify(mapper, times(2)).update(isNull(), any()); // CAS 累加 + 定向回写
        verify(mapper, never()).updateById(any(PayRecord.class));
        verify(secondhandService).update(any());

        when(weChatPayConfig.getRefundService()).thenReturn(null);
        assertThrows(RuntimeException.class,
                () -> service.refundWithOrderNum(BigDecimal.ONE, "order-2"));
    }

    @Test
    void paymentCallbackChecksRecordAmountIdempotencyAndCas() {
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        assertDoesNotThrow(() -> service.handlePaySuccess("missing", "tx"));

        PayRecord record = new PayRecord().setId(3L).setOrderNum("recharge_3")
                .setOrderType("RECHARGE").setAmount(new BigDecimal("2.00"))
                .setPayState(PayState.PENDING.getCode()).setUserId("u1");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        assertThrows(RuntimeException.class,
                () -> service.handlePaySuccess("recharge_3", "tx", "RECHARGE", new BigDecimal("3.00")));

        record.setPayState(PayState.PAID.getCode());
        assertDoesNotThrow(() -> service.handlePaySuccess("recharge_3", "tx"));

        record.setPayState(PayState.PENDING.getCode());
        when(mapper.update(isNull(), any())).thenReturn(0);
        assertDoesNotThrow(() -> service.handlePaySuccess("recharge_3", "tx"));

        when(mapper.update(isNull(), any())).thenReturn(1);
        service.handlePaySuccess("recharge_3", "tx", null, new BigDecimal("2.00"));
        verify(walletService).addBalanceInternal(eq("u1"), eq(new BigDecimal("2.00")), anyString(), eq("SYSTEM_PAY_CALLBACK"));
    }

    @Test
    void ownershipAndSearchStatusRejectMissingOrdersAndReturnLocalRecordWhenWechatUnavailable() {
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        assertThrows(RuntimeException.class, () -> service.validateOrderOwnership("missing", "u1"));

        PayRecord record = new PayRecord().setOrderNum("o1").setUserId("u1");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        assertDoesNotThrow(() -> service.validateOrderOwnership("o1", "u1"));
        assertThrows(RuntimeException.class, () -> service.validateOrderOwnership("o1", "u2"));

        when(weChatPayConfig.getJsapiService()).thenReturn(null);
        assertSame(record, service.paySearchStatus("o1"));
    }

    @Test
    void virtualPaymentValidatesComplianceAmountAndBoundaries() {
        assertThrows(com.feige.common.exception.BusinessException.class,
                () -> service.createVirtualPayment("app", "u1", "", "b1", BigDecimal.ONE, "x"));

        when(complianceService.isVirtual("order")).thenReturn(false);
        assertThrows(com.feige.common.exception.BusinessException.class,
                () -> service.createVirtualPayment("app", "u1", "ORDER", "b1", BigDecimal.ONE, "x"));

        when(complianceService.isVirtual("vip")).thenReturn(true);
        assertThrows(com.feige.common.exception.BusinessException.class,
                () -> service.createVirtualPayment("app", "u1", "VIP", "b1", BigDecimal.ZERO, "x"));
        assertThrows(com.feige.common.exception.BusinessException.class,
                () -> service.createVirtualPayment("app", "u1", "VIP", "b1", new BigDecimal("10000.01"), "x"));

        when(userService.getPublicUserInfo("u1")).thenReturn(null);
        assertThrows(com.feige.common.exception.BusinessException.class,
                () -> service.createVirtualPayment("app", "u1", "VIP", "b1", BigDecimal.ONE, "x"));
    }

    @Test
    void virtualPaymentRejectsUninitializedSdkBeforePersisting() {
        when(complianceService.isVirtual("vip")).thenReturn(true);
        when(userService.getPublicUserInfo("u1"))
                .thenReturn(new com.feige.service.domain.user.entity.User().setOpenId("openid"));
        when(weChatPayConfig.getSdkConfig()).thenReturn(null);

        assertThrows(com.feige.common.exception.BusinessException.class,
                () -> service.createVirtualPayment("app", "u1", "VIP", "b1", BigDecimal.ONE, "x"));
        verify(mapper, never()).insert(any(PayRecord.class));
    }

    @Test
    void virtualPaymentCallbackIsIdempotentAndUsesStoredOrderType() {
        PayRecord missing = new PayRecord().setId(1L).setOrderNum("v-missing").setPayState(PayState.PAID.getCode());
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null, missing);

        service.handleVirtualPaySuccess("unknown", "tx", "VIP");
        service.handleVirtualPaySuccess("v-missing", "tx", "VIP");
        verify(mapper, never()).update(isNull(), any());

        PayRecord pending = new PayRecord().setId(2L).setOrderNum("v1")
                .setPayState(PayState.PENDING.getCode()).setOrderType("RECHARGE").setUserId("u1")
                .setAmount(BigDecimal.ONE);
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(pending);
        when(mapper.update(isNull(), any())).thenReturn(1);
        service.handleVirtualPaySuccess("v1", "tx-1", null);
        verify(mapper).update(isNull(), any());
        verify(walletService).addBalanceInternal(eq("u1"), eq(BigDecimal.ONE), anyString(), eq("SYSTEM_PAY_CALLBACK"));
    }

    @Test
    void wechatPaymentReusesPendingRecordAndRejectsPaidRecord() {
        var user = new com.feige.service.domain.user.entity.User().setOpenId("openid");
        when(userService.getPublicUserInfo("u1")).thenReturn(user);
        var jsapi = mock(JsapiService.class);
        var response = new PrepayResponse();
        response.setPrepayId("prepay-1");
        when(weChatPayConfig.getJsapiService()).thenReturn(jsapi);
        when(weChatPayConfig.getMerchantId()).thenReturn("mch");
        when(jsapi.prepay(any())).thenReturn(response);

        PayRecord pending = new PayRecord().setId(8L).setOrderNum("o1").setPayState(PayState.PENDING.getCode());
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(pending);
        Object result = invoke("executeWeChatPayment", "app", "u1", new BigDecimal("1.00"),
                "o1", "desc", "VIP", "b1");
        assertNotNull(result);
        verify(mapper).updateById(pending);
        verify(mapper, never()).insert(any(PayRecord.class));

        pending.setPayState(PayState.PAID.getCode());
        assertThrows(com.feige.common.exception.BusinessException.class,
                () -> invoke("executeWeChatPayment", "app", "u1", BigDecimal.ONE, "o1", "desc", "VIP", "b1"));
    }

    @Test
    void tianQueWithoutMerchantKeyFallsBackToWechatWithRedisIdempotency() {
        ReflectionTestUtils.setField(service, "tianqueMerchantKey", "");
        var ops = mock(org.springframework.data.redis.core.ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(ops);
        when(ops.setIfAbsent(anyString(), eq("1"), any())).thenReturn(false);
        assertThrows(com.feige.common.exception.BusinessException.class,
                () -> service.createPaymentByTianQue("app", "u1", "VIP", "o1", BigDecimal.ONE, "x"));

        when(ops.setIfAbsent(anyString(), eq("1"), any())).thenReturn(true);
        when(userService.getPublicUserInfo("u1")).thenReturn(null);
        assertThrows(com.feige.common.exception.BusinessException.class,
                () -> service.createPaymentByTianQue("app", "u1", "VIP", "o1", BigDecimal.ONE, "x"));
        verify(redisTemplate).delete(anyString());
    }

    @Test
    void transferCallbackHandlesMissingInputAndFailedTransfer() {
        service.handleTransferSuccess(null, "detail", true);
        service.handleTransferSuccess("batch", null, true);
        verifyNoInteractions(mapper);

        PayRecord record = new PayRecord().setId(10L).setPayState(PayState.REFUNDING.getCode())
                .setRefundNum("detail").setTransferBatchNum("batch");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(isNull(), any())).thenReturn(1);
        service.handleTransferSuccess("batch", "detail", false);
        verify(mapper).update(isNull(), any());
    }

    @Test
    void createPaymentRechargeUsesValidatedServerAmountAndPersistsPendingOrder() {
        when(userService.getPublicUserInfo("u1"))
                .thenReturn(new com.feige.service.domain.user.entity.User().setOpenId("openid-1"));
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        when(mapper.insert((PayRecord) any(PayRecord.class))).thenReturn(1);
        when(weChatPayConfig.getMerchantId()).thenReturn("mch-1");
        JsapiService jsapi = mock(JsapiService.class);
        PrepayResponse response = new PrepayResponse();
        response.setPrepayId("prepay-recharge");
        when(weChatPayConfig.getJsapiService()).thenReturn(jsapi);
        when(jsapi.prepay(any())).thenReturn(response);

        PaymentServiceImpl.PaymentResult result = service.createPayment("app", "u1", "RECHARGE", "biz-1",
                new BigDecimal("12.34"), "充值");

        assertNotNull(result);
        verify(mapper).insert(argThat((PayRecord record) -> record.getPayState() == PayState.PENDING.getCode()
                && record.getAmount().compareTo(new BigDecimal("12.34")) == 0
                && "RECHARGE".equals(record.getOrderType())
                && "u1".equals(record.getUserId())));
    }

    @Test
    void createPaymentSecondhandUsesOrderCostAndLinksGeneratedPaymentNumber() {
        var item = new com.feige.service.domain.trade.entity.Secondhand()
                .setId("item-1").setOrderCost(new BigDecimal("88.80"))
                .setOrderState(1).setApplicantId("buyer-1");
        when(secondhandService.getById("item-1")).thenReturn(item);
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        when(mapper.insert((PayRecord) any(PayRecord.class))).thenReturn(1);
        when(secondhandService.update(any())).thenReturn(true);
        when(userService.getPublicUserInfo("buyer-1"))
                .thenReturn(new com.feige.service.domain.user.entity.User().setOpenId("openid-buyer"));
        when(weChatPayConfig.getMerchantId()).thenReturn("mch-1");
        JsapiService jsapi = mock(JsapiService.class);
        PrepayResponse response = new PrepayResponse();
        response.setPrepayId("prepay-secondhand");
        when(weChatPayConfig.getJsapiService()).thenReturn(jsapi);
        when(jsapi.prepay(any())).thenReturn(response);

        PaymentServiceImpl.PaymentResult result = service.createPayment("app", "buyer-1", "SECONDHAND", "item-1",
                new BigDecimal("0.01"), "商品");

        assertNotNull(result);
        assertFalse(result.payNumber().isBlank());
        verify(secondhandService).update(any());
        verify(mapper).insert(argThat((PayRecord record) -> record.getAmount().compareTo(new BigDecimal("88.80")) == 0
                && "SECONDHAND".equals(record.getOrderType())
                && result.payNumber().equals(record.getOrderNum())));
    }

    @Test
    void createPaymentSecondhandRejectsWhenOrderNumberClaimLosesRace() {
        var item = new com.feige.service.domain.trade.entity.Secondhand()
                .setId("item-race").setOrderCost(new BigDecimal("18.00"))
                .setOrderState(1).setApplicantId("buyer-race");
        when(secondhandService.getById("item-race")).thenReturn(item);
        when(secondhandService.update(any())).thenReturn(false);

        assertThrows(com.feige.common.exception.BusinessException.class,
                () -> service.createPayment("app", "buyer-race", "SECONDHAND", "item-race",
                        new BigDecimal("18.00"), "商品"));
        verifyNoInteractions(weChatPayConfig, userService);
        verify(mapper, never()).insert((PayRecord) any(PayRecord.class));
    }

    @Test
    void paymentByMiniAppRejectsInvalidAmountBeforeExternalPayment() {
        assertThrows(com.feige.common.exception.BusinessException.class,
                () -> service.paymentByMiniApp("app", "u1", BigDecimal.ZERO, "o1", "desc", "ORDER"));
        verifyNoInteractions(userService, weChatPayConfig);
    }

    @Test
    void createPaymentSecondhandValidatesStateOwnerPriceAndReusesPendingOrder() {
        var item = new com.feige.service.domain.trade.entity.Secondhand().setId("item-check")
                .setOrderCost(BigDecimal.TEN).setApplicantId("buyer").setOrderState(0);
        when(secondhandService.getById("item-check")).thenReturn(item);
        assertThrows(BusinessException.class, () -> service.createPayment("app", "buyer", "SECONDHAND",
                "item-check", BigDecimal.TEN, "item"));

        item.setOrderState(1).setApplicantId("other");
        assertThrows(BusinessException.class, () -> service.createPayment("app", "buyer", "SECONDHAND",
                "item-check", BigDecimal.TEN, "item"));
        item.setApplicantId("buyer").setOrderCost(BigDecimal.ZERO);
        assertThrows(BusinessException.class, () -> service.createPayment("app", "buyer", "SECONDHAND",
                "item-check", BigDecimal.TEN, "item"));

        item.setOrderCost(BigDecimal.TEN).setOrderPayNumber("pending-order");
        PayRecord pending = new PayRecord().setId(40L).setUserId("buyer").setPayState(PayState.PENDING.getCode());
        when(mapper.selectOne(any(), eq(false))).thenReturn(pending);
        when(userService.getPublicUserInfo("buyer")).thenReturn(new User().setOpenId("openid"));
        when(weChatPayConfig.getMerchantId()).thenReturn("merchant");
        var jsapi = mock(com.wechat.pay.java.service.payments.jsapi.JsapiService.class);
        var response = new PrepayResponse();
        response.setPrepayId("pending-prepay");
        when(weChatPayConfig.getJsapiService()).thenReturn(jsapi);
        when(jsapi.prepay(any())).thenReturn(response);
        assertNotNull(service.createPayment("app", "buyer", "SECONDHAND", "item-check",
                BigDecimal.ONE, "item"));
        verify(mapper).updateById(pending);
    }

    @Test
    void paymentByTianQueFallsBackToWechatWhenRemoteThrows() {
        ReflectionTestUtils.setField(service, "tianqueMerchantKey", "merchant-key");
        when(userService.getPublicUserInfo("u")).thenReturn(new User().setOpenId("openid"));
        when(weChatPayConfig.getMerchantId()).thenReturn("merchant");
        var jsapi = mock(com.wechat.pay.java.service.payments.jsapi.JsapiService.class);
        var response = new PrepayResponse();
        response.setPrepayId("fallback-prepay");
        when(weChatPayConfig.getJsapiService()).thenReturn(jsapi);
        when(jsapi.prepay(any())).thenReturn(response);
        ReflectionTestUtils.setField(service, "tianqueApiUrl", "http://127.0.0.1:1/unavailable");
        assertNotNull(service.paymentByTianQue("app", "u", BigDecimal.ONE, "fallback-order", "desc", "ORDER"));
        verify(jsapi).prepay(any());
    }

    @SuppressWarnings("unchecked")
    private <T> T invoke(String method, Object... args) {
        return (T) ReflectionTestUtils.invokeMethod(service, method, args);
    }
}
