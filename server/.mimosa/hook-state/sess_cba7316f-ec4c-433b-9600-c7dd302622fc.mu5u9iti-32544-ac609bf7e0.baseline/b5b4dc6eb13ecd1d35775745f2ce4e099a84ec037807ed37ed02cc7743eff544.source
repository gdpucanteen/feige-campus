package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.enums.PayState;
import com.feige.common.exception.BusinessException;
import com.feige.service.config.WeChatPayConfig;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.entity.PaymentCompensation;
import com.feige.service.domain.payment.mapper.PayRecordMapper;
import com.feige.service.domain.payment.service.PaymentCompensationService;
import com.feige.service.domain.payment.service.UserWalletService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.payment.service.impl.PaymentServiceImpl;
import com.feige.service.domain.trade.service.SecondhandService;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import com.feige.service.domain.user.service.VirtualPaymentComplianceService;
import com.feige.service.mq.MessageProducer;
import com.feige.common.event.DomainEventPublisher;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PaymentServiceDeepCoverageTest extends MybatisPlusTestBase {
    @Mock PayRecordMapper mapper;
    @Mock UserService userService;
    @Mock WeChatPayConfig payConfig;
    @Mock ErrandOrderService errandService;
    @Mock SecondhandService secondhandService;
    @Mock WalletService walletService;
    @Mock UserWalletService userWalletService;
    @Mock PaymentCompensationService compensationService;
    @Mock DomainEventPublisher eventPublisher;
    @Mock MessageProducer messageProducer;
    @Mock VirtualPaymentComplianceService complianceService;
    @Mock StringRedisTemplate redis;
    @Mock ValueOperations<String, String> values;

    private PaymentServiceImpl service;
    private HttpServer server;

    @BeforeEach
    void setUp() {
        service = new PaymentServiceImpl(userService, payConfig, errandService, secondhandService,
                walletService, userWalletService, compensationService, eventPublisher, messageProducer,
                new ObjectMapper(), complianceService, redis,
                mock(com.feige.service.domain.user.service.MinorProtectionService.class));
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        when(redis.opsForValue()).thenReturn(values);
    }

    @AfterEach
    void tearDown() {
        if (server != null) server.stop(0);
    }

    @Test
    void virtualPaymentValidatesChannelAmountAndUserBeforeNetwork() {
        assertThrows(BusinessException.class, () -> service.createVirtualPayment("app", "u", "", "b", BigDecimal.ONE, "x"));
        when(complianceService.isVirtual("secondhand")).thenReturn(false);
        assertThrows(BusinessException.class, () -> service.createVirtualPayment("app", "u", "SECONDHAND", "b", BigDecimal.ONE, "x"));
        when(complianceService.isVirtual("vip")).thenReturn(true);
        assertThrows(BusinessException.class, () -> service.createVirtualPayment("app", "u", "VIP", "b", BigDecimal.ZERO, "x"));
        assertThrows(BusinessException.class, () -> service.createVirtualPayment("app", "u", "VIP", "b", new BigDecimal("10000.01"), "x"));
        when(userService.getPublicUserInfo("u")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.createVirtualPayment("app", "u", "VIP", "b", BigDecimal.ONE, "x"));
        User unbound = new User().setOpenId(" ");
        when(userService.getPublicUserInfo("u")).thenReturn(unbound);
        assertThrows(BusinessException.class, () -> service.createVirtualPayment("app", "u", "VIP", "b", BigDecimal.ONE, "x"));
    }

    @Test
    void virtualPaymentRejectsUninitializedSdkAndConvertsAmount() {
        when(complianceService.isVirtual("vip")).thenReturn(true);
        when(userService.getPublicUserInfo("u")).thenReturn(new User().setOpenId("openid"));
        when(payConfig.getMerchantId()).thenReturn("merchant");
        when(payConfig.getApiV3Key()).thenReturn("api-key");
        when(payConfig.getSdkConfig()).thenReturn(null);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.createVirtualPayment("app", "u", "VIP", "b", new BigDecimal("1.26"), null));
        assertTrue(ex.getMessage().contains("SDK"));
        verify(payConfig).getSdkConfig();
        verify(mapper, never()).insert(any(PayRecord.class));
    }

    @Test
    void virtualCallbackIsIdempotentAndPublishesRechargeCompensation() {
        service.handleVirtualPaySuccess("missing", "tx", "VIP");
        verify(mapper).selectOne(any(), eq(false));

        PayRecord paid = new PayRecord().setPayState(PayState.PAID.getCode());
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(paid);
        service.handleVirtualPaySuccess("paid", "tx", "VIP");
        verify(mapper, never()).update(any(), any());

        PayRecord pending = new PayRecord().setId(7L).setUserId("u").setAmount(new BigDecimal("2.00"))
                .setOrderType("RECHARGE").setPayState(PayState.PENDING.getCode());
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(pending);
        when(mapper.update(any(), any())).thenReturn(1);
        doThrow(new IllegalStateException("wallet down")).when(walletService)
                .addBalanceInternal(anyString(), any(), anyString(), anyString());
        service.handleVirtualPaySuccess("recharge_1", "tx", null);
        verify(compensationService).recordCompensation(eq("recharge_1"), eq("u"), eq(new BigDecimal("2.00")),
                eq("RECHARGE"), isNull(), contains("wallet down"));
    }

    @Test
    void tianQuePaymentValidatesAndHandlesHttpResponses() throws Exception {
        ReflectionTestUtils.setField(service, "tianqueMerchantKey", "secret");
        ReflectionTestUtils.setField(service, "tianqueMerchantId", "merchant");
        User user = new User().setOpenId("openid");
        when(userService.getPublicUserInfo("u")).thenReturn(user);
        when(payConfig.getMerchantId()).thenReturn("fallback");

        assertThrows(BusinessException.class, () -> service.paymentByTianQue("app", "u", BigDecimal.ZERO, "o", "d", "ORDER"));
        assertThrows(BusinessException.class, () -> service.createPaymentByTianQue("app", "u", "", null, BigDecimal.ONE, "d"));
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(new PayRecord().setPayState(PayState.PAID.getCode()));
        assertThrows(BusinessException.class, () -> service.paymentByTianQue("app", "u", BigDecimal.ONE, "paid", "d", "ORDER"));
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);

        startServer(500, "{}");
        ReflectionTestUtils.setField(service, "tianqueApiUrl", url());
        assertThrows(BusinessException.class, () -> service.paymentByTianQue("app", "u", BigDecimal.ONE, "o500", "d", "ORDER"));

        server.stop(0);
        startServer(200, "{\"code\":\"1\",\"msg\":\"declined\"}");
        ReflectionTestUtils.setField(service, "tianqueApiUrl", url());
        assertThrows(BusinessException.class, () -> service.paymentByTianQue("app", "u", BigDecimal.ONE, "obad", "d", "ORDER"));

        server.stop(0);
        startServer(200, "{\"code\":\"SUCCESS\",\"prepayId\":\"prepay\",\"paySign\":\"sig\"}");
        ReflectionTestUtils.setField(service, "tianqueApiUrl", url());
        when(mapper.insert(any(PayRecord.class))).thenReturn(1);
        var result = service.paymentByTianQue("app", "u", new BigDecimal("1.01"), "ook", null, "ORDER");
        assertEquals("prepay_id=prepay", result.pkg());
        verify(mapper).insert(argThat((PayRecord r) -> r.getPayType().equals("TIANQUE") && r.getAmount().compareTo(new BigDecimal("1.01")) == 0));
    }

    @Test
    void tianQuePaymentUpdatesPendingRecordAndFallsBackOnTransportError() throws Exception {
        ReflectionTestUtils.setField(service, "tianqueMerchantKey", "secret");
        ReflectionTestUtils.setField(service, "tianqueMerchantId", "merchant");
        when(userService.getPublicUserInfo("u")).thenReturn(new User().setOpenId("openid"));
        PayRecord pending = new PayRecord().setId(2L).setPayState(PayState.PENDING.getCode());
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(pending);
        startServer(200, "{\"code\":\"0\",\"prepayId\":\"prepay\",\"paySign\":\"sig\"}");
        ReflectionTestUtils.setField(service, "tianqueApiUrl", url());
        var result = service.paymentByTianQue("app", "u", BigDecimal.ONE, "opending", "d", "ORDER");
        assertEquals("prepay_id=prepay", result.pkg());
        verify(mapper).updateById(argThat((PayRecord r) -> r.getPayType().equals("TIANQUE")));

        server.stop(0);
        ReflectionTestUtils.setField(service, "tianqueApiUrl", "http://127.0.0.1:1/unavailable");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        when(mapper.insert(any(PayRecord.class))).thenReturn(1);
        assertThrows(Exception.class, () -> service.paymentByTianQue("app", "u", BigDecimal.ONE, "ofallback", "d", "ORDER"));
    }

    @Test
    void tianQueRefundHandlesNotFoundBoundsHttpAndSuccess() throws Exception {
        ReflectionTestUtils.setField(service, "tianqueMerchantKey", "secret");
        ReflectionTestUtils.setField(service, "tianqueMerchantId", "merchant");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        assertEquals(0, service.refundByTianQue(BigDecimal.ONE, "missing"));

        PayRecord full = new PayRecord().setAmount(BigDecimal.ONE).setRefundAmount(BigDecimal.ONE);
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(full);
        assertEquals(2, service.refundByTianQue(BigDecimal.ONE, "full"));
        PayRecord over = new PayRecord().setAmount(BigDecimal.ONE).setRefundAmount(BigDecimal.ZERO);
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(over);
        assertEquals(0, service.refundByTianQue(new BigDecimal("2"), "over"));

        PayRecord record = new PayRecord().setId(3L).setOrderNum("refund").setAmount(new BigDecimal("3"))
                .setRefundAmount(BigDecimal.ZERO).setOrderType("ORDER");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(any(), any())).thenReturn(1);
        startServer(500, "{}");
        ReflectionTestUtils.setField(service, "tianqueRefundUrl", url());
        assertEquals(0, service.refundByTianQue(BigDecimal.ONE, "refund"));

        server.stop(0);
        startServer(200, "{\"code\":\"FAIL\"}");
        ReflectionTestUtils.setField(service, "tianqueRefundUrl", url());
        assertEquals(0, service.refundByTianQue(BigDecimal.ONE, "refund"));

        server.stop(0);
        startServer(200, "{\"code\":\"0\"}");
        ReflectionTestUtils.setField(service, "tianqueRefundUrl", url());
        assertEquals(1, service.refundByTianQue(BigDecimal.ONE, "refund"));
        // BUG-1配套: 状态回写改用定向 UPDATE（refundState 置 REFUNDING，不再 updateById 全量覆盖）
        verify(mapper, atLeastOnce()).update(isNull(), any());
    }

    @Test
    void compensationRetryProcessesSupportedTypesAndFailures() {
        PaymentCompensation recharge = new PaymentCompensation().setId(1L).setCompType("RECHARGE").setOrderNum("r").setUserId("u").setAmount(BigDecimal.ONE);
        PaymentCompensation escrow = new PaymentCompensation().setId(2L).setCompType("ESCROW_RELEASE").setOrderNum("e").setUserId("u").setAmount(BigDecimal.TWO);
        PaymentCompensation admire = new PaymentCompensation().setId(3L).setCompType("ADMIRE_SETTLE").setOrderNum("a").setUserId("u").setAmount(BigDecimal.ONE);
        PaymentCompensation transfer = new PaymentCompensation().setId(4L).setCompType("TRANSFER_REFUND").setOrderNum("t").setUserId("u").setAmount(BigDecimal.ONE);
        PaymentCompensation failed = new PaymentCompensation().setId(5L).setCompType("RECHARGE").setOrderNum("f").setUserId("u").setAmount(BigDecimal.ONE);
        when(compensationService.findPending(50)).thenReturn(List.of(recharge, escrow, admire, transfer, failed));
        doNothing().when(walletService).addBalanceInternal(anyString(), any(), anyString(), anyString());
        doThrow(new IllegalStateException("down")).when(walletService).addBalanceInternal(eq("u"), eq(BigDecimal.ONE), contains("f"), anyString());
        service.retryCompensations();
        verify(compensationService, times(4)).markCompensated(anyLong());
        verify(compensationService).incrementRetryCount(5L);
        verify(userWalletService).addBalance(eq("u"), eq(BigDecimal.ONE), eq(3), eq("a"), anyString());
        verify(walletService).restoreRiderBalance(eq("u"), eq(BigDecimal.ONE), anyString());
    }

    @Test
    void paymentStatusQueryCompletesSuccessfulOrderAndToleratesNetworkFailure() {
        PayRecord record = new PayRecord().setId(20L).setOrderNum("recharge_status")
                .setOrderType("RECHARGE").setUserId("u").setAmount(new BigDecimal("4.20"))
                .setPayState(PayState.PENDING.getCode());
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        com.wechat.pay.java.service.payments.jsapi.JsapiService jsapi =
                mock(com.wechat.pay.java.service.payments.jsapi.JsapiService.class);
        com.wechat.pay.java.service.payments.model.Transaction transaction =
                new com.wechat.pay.java.service.payments.model.Transaction();
        transaction.setTradeState(com.wechat.pay.java.service.payments.model.Transaction.TradeStateEnum.SUCCESS);
        transaction.setTransactionId("tx-status");
        when(payConfig.getJsapiService()).thenReturn(jsapi);
        when(payConfig.getMerchantId()).thenReturn("merchant");
        when(jsapi.queryOrderByOutTradeNo(any())).thenReturn(transaction);
        when(mapper.update(isNull(), any())).thenReturn(1);

        PayRecord result = service.paySearchStatus("recharge_status");

        assertSame(record, result);
        // BUG-4修复: 状态回写改为 CAS(PENDING→PAID)，CAS 命中才履约
        verify(mapper).update(isNull(), any());
        verify(walletService).addBalanceInternal(eq("u"), eq(new BigDecimal("4.20")), anyString(), eq("SYSTEM_PAY_CALLBACK"));

        when(jsapi.queryOrderByOutTradeNo(any()))
                .thenThrow(new org.springframework.web.client.ResourceAccessException("offline"));
        assertSame(record, service.paySearchStatus("recharge_status"));
    }

    @Test
    void failedRetryFulfillmentDoesNotQueueAnotherRetry() {
        PayRecord record = new PayRecord().setOrderNum("errand-retry").setOrderType("ORDER")
                .setUserId("buyer").setAmount(BigDecimal.ONE);
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        doThrow(new IllegalStateException("errand storage unavailable")).when(errandService)
                .getOne(any(), eq(false));

        assertDoesNotThrow(() -> service.retryFulfillOrder("errand-retry"));

        verify(messageProducer, never()).sendPaymentCallbackMessage("errand-retry", "FULFILL_RETRY");
    }

    @Test
    void virtualCallbackCompletesOrderAndHandlesCasRace() {
        PayRecord record = new PayRecord().setId(21L).setOrderNum("virtual_vip")
                .setOrderType("VIP").setPayState(PayState.PENDING.getCode()).setUserId("u");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(isNull(), any())).thenReturn(1);
        service.handleVirtualPaySuccess("virtual_vip", "tx-v", null);
        verify(mapper).update(isNull(), any());

        reset(mapper);
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(isNull(), any())).thenReturn(0);
        service.handleVirtualPaySuccess("virtual_vip", "tx-race", "VIP");
        verify(mapper, never()).updateById((PayRecord) any());
    }

    @Test
    void refundAndTransferCallbacksCoverCasBranchesAndCompensation() {
        PayRecord refund = new PayRecord().setId(22L).setOrderNum("refund-callback")
                .setPayState(PayState.REFUNDING.getCode()).setRefundNum("[{\"no\":\"r1\",\"amount\":\"2.50\"}]");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(refund);
        when(mapper.update(isNull(), any())).thenReturn(1);
        service.handleRefundSuccess("r1", true, new BigDecimal("2.50"), "refund-callback");
        verify(mapper).update(isNull(), any());

        when(mapper.update(isNull(), any())).thenReturn(0);
        service.handleRefundSuccess("r1", false, new BigDecimal("2.50"), "refund-callback");

        PayRecord transfer = new PayRecord().setId(23L).setUserId("rider").setAmount(BigDecimal.ONE)
                .setRefundNum("detail").setTransferBatchNum("batch").setPayState(PayState.REFUNDING.getCode());
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(transfer);
        when(mapper.update(isNull(), any())).thenReturn(1);
        service.handleTransferSuccess("batch", "detail", true);
        service.handleTransferSuccess("batch", "detail", false);
        verify(mapper, atLeast(2)).update(isNull(), any());

        when(mapper.update(isNull(), any())).thenReturn(1);
        doThrow(new IllegalStateException("restore unavailable")).when(walletService)
                .restoreRiderBalance(eq("rider"), eq(BigDecimal.ONE), anyString());
        service.handleTransferSuccess("batch", "detail", false);
        verify(compensationService).recordCompensation(eq("detail"), eq("rider"), eq(BigDecimal.ONE),
                eq("TRANSFER_REFUND"), isNull(), contains("restore"));
    }

    @Test
    void refundCallbackRejectsMismatchedNotificationAndLegacyEntryPointDelegates() {
        PayRecord refund = new PayRecord().setId(24L).setOrderNum("original-order")
                .setPayState(PayState.REFUNDING.getCode())
                .setRefundNum("[{\"no\":\"refund-2\",\"amount\":\"3.00\"}]");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(refund);

        assertThrows(BusinessException.class,
                () -> service.handleRefundSuccess("refund-2", true, new BigDecimal("3.00"), "other-order"));
        assertThrows(BusinessException.class,
                () -> service.handleRefundSuccess("refund-2", true, new BigDecimal("2.99"), "original-order"));

        when(mapper.update(isNull(), any())).thenReturn(1);
        service.handleRefundSuccess("refund-2", true);
        verify(mapper).update(isNull(), any());
    }

    @Test
    void transferCallbackIgnoresMalformedOrUnknownNotifications() {
        service.handleTransferSuccess("", "detail", true);
        service.handleTransferSuccess("batch", "", false);
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        service.handleTransferSuccess("batch", "unknown-detail", true);

        verify(mapper, never()).update(isNull(), any());
        verifyNoInteractions(walletService, compensationService);
    }

    @Test
    void retryFulfillmentSkipsMissingRecordAndUsesInferredType() {
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        assertDoesNotThrow(() -> service.retryFulfillOrder("missing"));

        PayRecord record = new PayRecord().setOrderNum("recharge_retry").setUserId("u")
                .setAmount(BigDecimal.ONE).setTransactionId("tx");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        service.retryFulfillOrder("recharge_retry");
        verify(walletService).addBalanceInternal(eq("u"), eq(BigDecimal.ONE), anyString(), eq("SYSTEM_PAY_CALLBACK"));
    }

    @Test
    void refundJsonHelpersHandleLegacyMalformedAndMissingEntries() {
        assertEquals(Integer.valueOf(12), (Integer) invoke("extractMaxRefundSeq", "[{\"no\":\"order_R3\"},{\"no\":\"order_R12\"}]"));
        assertEquals(Integer.valueOf(0), (Integer) invoke("extractMaxRefundSeq", "not-a-refund"));
        assertEquals(Integer.valueOf(0), (Integer) invoke("extractSeqFromRefundNo", "order_Rbad"));
        String appended = invoke("appendRefundEntry", "legacy", "new_R2", new BigDecimal("1.50"));
        assertTrue(appended.contains("legacy") && appended.contains("new_R2"));
        assertEquals(new BigDecimal("1.50"), (BigDecimal) invoke("extractRefundAmount",
                "[{\"no\":\"new_R2\",\"amount\":\"1.50\"}]", "new_R2"));
        assertNull((BigDecimal) invoke("extractRefundAmount", "[]", "missing"));
        assertEquals(Long.valueOf(100L), (Long) invoke("yuanToFen", BigDecimal.ONE));
    }

    @Test
    void paymentStatsConvertsAggregatesAndHandlesEmptyRows() {
        when(mapper.selectMaps(any())).thenReturn(
                List.of(java.util.Map.of("total", "12.345")),
                List.of(java.util.Map.of("total", new BigDecimal("2.1"))),
                List.of());
        when(mapper.selectCount(any())).thenReturn(3L);
        java.util.Map<String, Object> stats = service.getPaymentStats();
        assertEquals("12.35", stats.get("todayIncome"));
        assertEquals("2.10", stats.get("todayExpense"));
        assertEquals(3L, stats.get("pendingRefunds"));
        assertEquals("0.00", stats.get("monthTotal"));
    }

    private void startServer(int status, String body) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> respond(exchange, status, body));
        server.start();
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        try (var output = exchange.getResponseBody()) { output.write(bytes); }
    }

    private String url() { return "http://127.0.0.1:" + server.getAddress().getPort() + "/"; }

    @Test
    void createPaymentByTianQueBuildsConfiguredOrderAndPersistsTianQueRecord() throws Exception {
        ReflectionTestUtils.setField(service, "tianqueMerchantKey", "merchant-secret");
        ReflectionTestUtils.setField(service, "tianqueMerchantId", "merchant-id");
        ReflectionTestUtils.setField(service, "tianqueNotifyUrl", "/notify");
        when(userService.getPublicUserInfo("u1")).thenReturn(new User().setOpenId("openid-1"));
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        when(mapper.insert(any(PayRecord.class))).thenReturn(1);
        startServer(200, "{\"code\":\"SUCCESS\",\"prepayId\":\"tq-prepay\",\"paySign\":\"tq-sign\"}");
        ReflectionTestUtils.setField(service, "tianqueApiUrl", url());

        PaymentServiceImpl.PaymentResult result = service.createPaymentByTianQue(
                "app", "u1", "ORDER", "order-1", new BigDecimal("2.35"), "course fee");

        assertEquals("prepay_id=tq-prepay", result.pkg());
        verify(mapper).insert(argThat((PayRecord r) ->
                "TIANQUE".equals(r.getPayType())
                        && r.getAmount().compareTo(new BigDecimal("2.35")) == 0
                        && "ORDER".equals(r.getOrderType())));
    }

    @Test
    void createPaymentByTianQueValidatesConfiguredInputAndRethrowsProviderFailures() throws Exception {
        ReflectionTestUtils.setField(service, "tianqueMerchantKey", "merchant-secret");
        when(userService.getPublicUserInfo("u1")).thenReturn(new User().setOpenId("openid-1"));

        assertThrows(BusinessException.class, () -> service.createPaymentByTianQue(
                "app", "u1", "ORDER", "order-1", BigDecimal.ZERO, "bad amount"));
        assertThrows(BusinessException.class, () -> service.createPaymentByTianQue(
                "app", "u1", "", "order-1", BigDecimal.ONE, "missing type"));

        startServer(500, "{}");
        ReflectionTestUtils.setField(service, "tianqueApiUrl", url());
        assertThrows(BusinessException.class, () -> service.createPaymentByTianQue(
                "app", "u1", "ORDER", "order-2", BigDecimal.ONE, "provider failure"));
    }

    @Test
    void createPaymentByTianQueSecondhandUsesServerPriceAndRejectsUnboundFallback() throws Exception {
        ReflectionTestUtils.setField(service, "tianqueMerchantKey", "merchant-secret");
        ReflectionTestUtils.setField(service, "tianqueMerchantId", "merchant-id");
        var item = new com.feige.service.domain.trade.entity.Secondhand()
                .setId("item-tq").setOrderState(1).setApplicantId("buyer")
                .setOrderCost(new BigDecimal("9.90"));
        when(secondhandService.getById("item-tq")).thenReturn(item);
        when(secondhandService.update(any())).thenReturn(true);
        when(userService.getPublicUserInfo("buyer")).thenReturn(new User().setOpenId("buyer-openid"));
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        when(mapper.insert(any(PayRecord.class))).thenReturn(1);
        startServer(200, "{\"code\":\"0\",\"prepayId\":\"secondhand-tq\",\"paySign\":\"sig\"}");
        ReflectionTestUtils.setField(service, "tianqueApiUrl", url());

        PaymentServiceImpl.PaymentResult result = service.createPaymentByTianQue(
                "app", "buyer", "SECONDHAND", "item-tq", new BigDecimal("0.01"), "item");
        assertEquals("prepay_id=secondhand-tq", result.pkg());
        verify(mapper).insert(argThat((PayRecord r) -> r.getAmount().compareTo(new BigDecimal("9.90")) == 0));

        server.stop(0);
        ReflectionTestUtils.setField(service, "tianqueApiUrl", "http://127.0.0.1:1/unavailable");
        when(userService.getPublicUserInfo("buyer")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.createPaymentByTianQue(
                "app", "buyer", "SECONDHAND", "item-tq", new BigDecimal("0.01"), "item"));
    }

    @Test
    void tianQueAndMiniAppEntrypointsUseWechatFallbackWhenMerchantKeyMissing() {
        ReflectionTestUtils.setField(service, "tianqueMerchantKey", "");
        when(values.setIfAbsent(anyString(), eq("1"), any())).thenReturn(true);
        when(userService.getPublicUserInfo("u1")).thenReturn(new User().setOpenId("openid"));
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        when(mapper.insert(any(PayRecord.class))).thenReturn(1);
        when(payConfig.getMerchantId()).thenReturn("merchant");
        com.wechat.pay.java.service.payments.jsapi.JsapiService jsapi =
                mock(com.wechat.pay.java.service.payments.jsapi.JsapiService.class);
        com.wechat.pay.java.service.payments.jsapi.model.PrepayResponse response =
                new com.wechat.pay.java.service.payments.jsapi.model.PrepayResponse();
        response.setPrepayId("fallback-prepay");
        when(payConfig.getJsapiService()).thenReturn(jsapi);
        when(jsapi.prepay(any())).thenReturn(response);

        PaymentServiceImpl.PaymentResult fallback = service.paymentByTianQue(
                "app", "u1", BigDecimal.ONE, "fallback-order", "desc", "ORDER");
        assertEquals("prepay_id=fallback-prepay", fallback.pkg());
        PaymentServiceImpl.PaymentResult guardedFallback = service.createPaymentByTianQue(
                "app", "u1", "ORDER", "guarded-order", BigDecimal.ONE, "desc");
        assertEquals("prepay_id=fallback-prepay", guardedFallback.pkg());
        PaymentServiceImpl.PaymentResult direct = service.paymentByMiniApp(
                "app", "u1", BigDecimal.ONE, "mini-order", "desc", "ORDER");
        assertEquals("prepay_id=fallback-prepay", direct.pkg());
        verify(mapper, times(3)).insert(any(PayRecord.class));
        verify(values).setIfAbsent(anyString(), eq("1"), any());
    }

    @Test
    void wechatPaymentMapsProviderFailureAndVirtualSignRejectsInvalidKey() {
        when(userService.getPublicUserInfo("u1")).thenReturn(new User().setOpenId("openid"));
        when(payConfig.getMerchantId()).thenReturn("merchant");
        com.wechat.pay.java.service.payments.jsapi.JsapiService jsapi =
                mock(com.wechat.pay.java.service.payments.jsapi.JsapiService.class);
        when(payConfig.getJsapiService()).thenReturn(jsapi);
        when(jsapi.prepay(any())).thenThrow(new IllegalStateException("provider unavailable"));

        BusinessException failure = assertThrows(BusinessException.class,
                () -> service.paymentByMiniApp("app", "u1", BigDecimal.ONE,
                        "provider-failure", "desc", "ORDER"));
        assertEquals(com.feige.common.result.ErrorCode.PAYMENT_FAILED.getCode(), failure.getCode());
        assertThrows(BusinessException.class, () -> invoke("generateVirtualPaySign",
                "app", "time", "nonce", "prepay", null));
    }

    @Test
    void callbackInfersSupportedOrderTypesWhenRecordOmitsType() {
        for (String orderNum : List.of("signup_1", "vip_1", "recharge_1", "sevenDay_1",
                "clockIn_1", "admire_1", "ordinary_1")) {
            PayRecord record = new PayRecord().setId((long) orderNum.hashCode()).setOrderNum(orderNum)
                    .setUserId("u1").setAmount(BigDecimal.ONE).setPayState(PayState.PENDING.getCode());
            if (orderNum.startsWith("admire_")) record.setRelatedId("author");
            when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
            when(mapper.update(isNull(), any())).thenReturn(1);
            service.handlePaySuccess(orderNum, "tx-" + orderNum);
        }
        verify(mapper, times(7)).update(isNull(), any());
        verify(walletService).addBalanceInternal(eq("u1"), eq(BigDecimal.ONE), anyString(), eq("SYSTEM_PAY_CALLBACK"));
        verify(userWalletService).addBalance(eq("author"), eq(BigDecimal.ONE), eq(3), contains("admire_1"), anyString());
    }

    @Test
    void tianQueFallbackReleasesIdempotencyKeyWhenWechatCreationFails() {
        ReflectionTestUtils.setField(service, "tianqueMerchantKey", "");
        when(values.setIfAbsent(anyString(), eq("1"), any())).thenReturn(true);

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.createPaymentByTianQue("app", "u", "RECHARGE", "wallet",
                        BigDecimal.ZERO, "invalid recharge"));

        assertEquals(com.feige.common.result.ErrorCode.VALIDATION_ERROR.getCode(), error.getCode());
        verify(redis).delete("pay:idempotent:RECHARGE:wallet:u");
    }

    @Test
    void tianQueFallbackRejectsDuplicateRequestBeforeCreatingAnOrder() {
        ReflectionTestUtils.setField(service, "tianqueMerchantKey", "");
        when(values.setIfAbsent(anyString(), eq("1"), any())).thenReturn(false);

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.createPaymentByTianQue("app", "u", "RECHARGE", "wallet",
                        BigDecimal.ONE, "duplicate"));

        assertEquals(com.feige.common.result.ErrorCode.ORDER_ALREADY_PAID.getCode(), error.getCode());
        verifyNoInteractions(userService, secondhandService);
    }

    @Test
    void tianQueSecondhandPaymentRejectsStaleOrForeignOrderBeforeGatewayCall() {
        ReflectionTestUtils.setField(service, "tianqueMerchantKey", "merchant-secret");
        var stale = new com.feige.service.domain.trade.entity.Secondhand()
                .setId("item-stale").setOrderState(2).setApplicantId("buyer").setOrderCost(BigDecimal.ONE);
        when(secondhandService.getById("item-stale")).thenReturn(stale);

        BusinessException staleError = assertThrows(BusinessException.class,
                () -> service.createPaymentByTianQue("app", "buyer", "SECONDHAND", "item-stale",
                        BigDecimal.ONE, "item"));
        assertEquals(com.feige.common.result.ErrorCode.VALIDATION_ERROR.getCode(), staleError.getCode());

        var foreign = new com.feige.service.domain.trade.entity.Secondhand()
                .setId("item-foreign").setOrderState(1).setApplicantId("seller").setOrderCost(BigDecimal.ONE);
        when(secondhandService.getById("item-foreign")).thenReturn(foreign);
        BusinessException foreignError = assertThrows(BusinessException.class,
                () -> service.createPaymentByTianQue("app", "buyer", "SECONDHAND", "item-foreign",
                        BigDecimal.ONE, "item"));
        assertEquals(com.feige.common.result.ErrorCode.FORBIDDEN.getCode(), foreignError.getCode());
        verifyNoInteractions(userService);
    }

    @Test
    void createPaymentRejectsAnAlreadyPaidSecondhandOrder() {
        var item = new com.feige.service.domain.trade.entity.Secondhand()
                .setId("item-paid").setOrderState(1).setApplicantId("buyer")
                .setOrderCost(new BigDecimal("18.80")).setOrderPayNumber("paid-order");
        when(secondhandService.getById("item-paid")).thenReturn(item);
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(new PayRecord()
                .setOrderNum("paid-order").setUserId("buyer").setPayState(PayState.PAID.getCode()));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.createPayment("app", "buyer", "SECONDHAND", "item-paid",
                        BigDecimal.ONE, "item"));

        assertEquals(com.feige.common.result.ErrorCode.ORDER_ALREADY_PAID.getCode(), error.getCode());
        verify(secondhandService, never()).update(any());
        verifyNoInteractions(userService);
    }

    @Test
    void createPaymentReusesPendingSecondhandOrderWithoutReclaimingItem() {
        var item = new com.feige.service.domain.trade.entity.Secondhand()
                .setId("item-pending").setOrderState(1).setApplicantId("buyer")
                .setOrderCost(new BigDecimal("18.80")).setOrderPayNumber("pending-order");
        PayRecord pending = new PayRecord().setId(29L).setOrderNum("pending-order")
                .setUserId("buyer").setPayState(PayState.PENDING.getCode());
        when(secondhandService.getById("item-pending")).thenReturn(item);
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(pending);
        when(userService.getPublicUserInfo("buyer")).thenReturn(new User().setOpenId("buyer-openid"));
        when(payConfig.getMerchantId()).thenReturn("merchant");
        var jsapi = mock(com.wechat.pay.java.service.payments.jsapi.JsapiService.class);
        var response = new com.wechat.pay.java.service.payments.jsapi.model.PrepayResponse();
        response.setPrepayId("pending-prepay");
        when(payConfig.getJsapiService()).thenReturn(jsapi);
        when(jsapi.prepay(any())).thenReturn(response);

        PaymentServiceImpl.PaymentResult result = service.createPayment("app", "buyer", "SECONDHAND",
                "item-pending", BigDecimal.ONE, "item");

        assertEquals("pending-order", result.payNumber());
        assertEquals("prepay_id=pending-prepay", result.pkg());
        verify(secondhandService, never()).update(any());
        verify(mapper).updateById(argThat((PayRecord record) ->
                "pending-order".equals(record.getOrderNum()) && record.getAmount().compareTo(new BigDecimal("18.80")) == 0));
    }

    @Test
    void configuredTianQueFailureFallsBackToWechatPayment() {
        ReflectionTestUtils.setField(service, "tianqueMerchantKey", "merchant-secret");
        ReflectionTestUtils.setField(service, "tianqueApiUrl", "http://127.0.0.1:1/unavailable");
        when(userService.getPublicUserInfo("buyer")).thenReturn(new User().setOpenId("buyer-openid"));
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        when(mapper.insert(any(PayRecord.class))).thenReturn(1);
        when(payConfig.getMerchantId()).thenReturn("merchant");
        var jsapi = mock(com.wechat.pay.java.service.payments.jsapi.JsapiService.class);
        var response = new com.wechat.pay.java.service.payments.jsapi.model.PrepayResponse();
        response.setPrepayId("wechat-fallback");
        when(payConfig.getJsapiService()).thenReturn(jsapi);
        when(jsapi.prepay(any())).thenReturn(response);

        PaymentServiceImpl.PaymentResult result = service.createPaymentByTianQue(
                "app", "buyer", "ORDER", "order-fallback", BigDecimal.ONE, "order");

        assertEquals("prepay_id=wechat-fallback", result.pkg());
        verify(mapper).insert(argThat((PayRecord record) -> "WECHAT".equals(record.getPayType())));
    }

    @Test
    void tianQueTransportFailureForSecondhandOrderFallsBackUsingTheClaimedOrderNumber() {
        ReflectionTestUtils.setField(service, "tianqueMerchantKey", "merchant-secret");
        ReflectionTestUtils.setField(service, "tianqueApiUrl", "http://127.0.0.1:1/unavailable");
        var item = new com.feige.service.domain.trade.entity.Secondhand()
                .setId("item-fallback").setOrderState(1).setApplicantId("buyer")
                .setOrderCost(new BigDecimal("9.90"));
        when(secondhandService.getById("item-fallback")).thenReturn(item);
        AtomicInteger updates = new AtomicInteger();
        when(secondhandService.update(any())).thenAnswer(invocation -> {
            if (updates.getAndIncrement() == 0) {
                item.setOrderPayNumber("claimed-by-tianque");
                return true;
            }
            return false;
        });
        when(userService.getPublicUserInfo("buyer")).thenReturn(new User().setOpenId("buyer-openid"));
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        when(mapper.insert(any(PayRecord.class))).thenReturn(1);
        when(payConfig.getMerchantId()).thenReturn("merchant");
        var jsapi = mock(com.wechat.pay.java.service.payments.jsapi.JsapiService.class);
        var response = new com.wechat.pay.java.service.payments.jsapi.model.PrepayResponse();
        response.setPrepayId("secondhand-wechat-fallback");
        when(payConfig.getJsapiService()).thenReturn(jsapi);
        when(jsapi.prepay(any())).thenReturn(response);

        PaymentServiceImpl.PaymentResult result = service.createPaymentByTianQue(
                "app", "buyer", "SECONDHAND", "item-fallback", BigDecimal.ONE, "item");

        assertEquals("prepay_id=secondhand-wechat-fallback", result.pkg());
        verify(secondhandService, times(1)).update(any());
        verify(mapper).insert(argThat((PayRecord record) ->
                "WECHAT".equals(record.getPayType()) && record.getAmount().compareTo(new BigDecimal("9.90")) == 0));
    }

    @Test
    void refundCallbackFindsLegacyJsonEntryAndRestoresPaidStateOnProviderFailure() {
        PayRecord legacy = new PayRecord().setId(25L).setOrderNum("legacy-order")
                .setPayState(PayState.REFUNDING.getCode())
                .setRefundNum("[{\"no\":\"legacy-r1\",\"amount\":\"3.50\"}]");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null, legacy);
        when(mapper.update(isNull(), any())).thenReturn(1);

        service.handleRefundSuccess("legacy-r1", false, new BigDecimal("3.50"), "legacy-order");

        verify(mapper, times(2)).selectOne(any(), anyBoolean());
        verify(mapper).update(isNull(), any());
    }

    @Test
    void failedTransferRestoresRiderBalanceOnlyAfterWinningStateTransition() {
        PayRecord transfer = new PayRecord().setId(26L).setUserId("rider").setAmount(new BigDecimal("8.00"))
                .setRefundNum("detail-cas").setTransferBatchNum("batch-cas")
                .setPayState(PayState.REFUNDING.getCode());
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(transfer);
        when(mapper.update(isNull(), any())).thenReturn(0, 1);

        service.handleTransferSuccess("batch-cas", "detail-cas", false);
        verifyNoInteractions(walletService);

        service.handleTransferSuccess("batch-cas", "detail-cas", false);
        verify(walletService).restoreRiderBalance(eq("rider"), eq(new BigDecimal("8.00")), contains("detail-cas"));
    }

    @SuppressWarnings("unchecked")
    private <T> T invoke(String method, Object... args) {
        return (T) ReflectionTestUtils.invokeMethod(service, method, args);
    }
}
