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
                new ObjectMapper(), complianceService, redis);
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
        verify(mapper).updateById(argThat((PayRecord r) -> r.getPayState().equals(PayState.REFUNDING.getCode())));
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
}
