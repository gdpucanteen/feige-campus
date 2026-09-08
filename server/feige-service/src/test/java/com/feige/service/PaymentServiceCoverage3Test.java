package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.enums.PayState;
import com.feige.common.exception.BusinessException;
import com.feige.common.event.DomainEventPublisher;
import com.feige.common.event.PaymentCompletedEvent;
import com.feige.service.config.WeChatPayConfig;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.mapper.PayRecordMapper;
import com.feige.service.domain.payment.service.PaymentCompensationService;
import com.feige.service.domain.payment.service.UserWalletService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.payment.service.impl.PaymentServiceImpl;
import com.feige.service.domain.trade.entity.Secondhand;
import com.feige.service.domain.trade.service.SecondhandService;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import com.feige.service.domain.user.service.VirtualPaymentComplianceService;
import com.feige.service.mq.MessageProducer;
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
import org.springframework.web.client.ResourceAccessException;

import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * PaymentServiceImpl 第三轮覆盖：TianQue 全流程(内嵌 HttpServer) + refund 分支 + paySearchStatus + fulfill 各业务类型
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PaymentServiceCoverage3Test extends MybatisPlusTestBase {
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
    private final AtomicReference<String> respBody = new AtomicReference<>("{}");
    private final AtomicReference<Integer> respCode = new AtomicReference<>(200);

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/", exchange -> {
            byte[] body = respBody.get().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(respCode.get(), body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();

        service = spy(new PaymentServiceImpl(userService, payConfig, errandService, secondhandService,
                walletService, userWalletService, compensationService, eventPublisher, messageProducer,
                new ObjectMapper(), complianceService, redis,
                mock(com.feige.service.domain.user.service.MinorProtectionService.class)));
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        ReflectionTestUtils.setField(service, "tianqueMerchantKey", "merchantKey");
        ReflectionTestUtils.setField(service, "tianqueMerchantId", "mch1001");
        ReflectionTestUtils.setField(service, "tianqueApiUrl", base + "/pay");
        ReflectionTestUtils.setField(service, "tianqueRefundUrl", base + "/refund");
        ReflectionTestUtils.setField(service, "tianqueNotifyUrl", base + "/notify");
        lenient().when(redis.opsForValue()).thenReturn(values);
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private User wxUser() {
        User u = new User();
        u.setOpenId("open1");
        return u;
    }

    private Secondhand item(String id, int state) {
        return new Secondhand().setId(id).setOrderState(state).setApplicantId("u1")
                .setOrderCost(new BigDecimal("9.90"));
    }

    // ============ createPaymentByTianQue ============

    @Test
    void createPaymentByTianQue_degradeWhenNoMerchantKey() {
        ReflectionTestUtils.setField(service, "tianqueMerchantKey", "");
        when(values.setIfAbsent(anyString(), anyString(), any())).thenReturn(false);
        assertThrows(BusinessException.class,
                () -> service.createPaymentByTianQue("app", "u1", "RECHARGE", "b1", BigDecimal.ONE, "d"));

        when(values.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);
        com.feige.service.domain.payment.service.PaymentService.PaymentResult result =
                new com.feige.service.domain.payment.service.PaymentService.PaymentResult("n", "s", "t", "RSA", "pkg", "ord");
        doReturn(result).when(service).createPayment(anyString(), anyString(), anyString(), anyString(),
                any(BigDecimal.class), anyString());
        assertEquals("ord", service.createPaymentByTianQue("app", "u1", "RECHARGE", "b1", BigDecimal.ONE, "d").payNumber());

        doThrow(new IllegalStateException("boom")).when(service).createPayment(anyString(), anyString(), anyString(),
                anyString(), any(BigDecimal.class), anyString());
        assertThrows(IllegalStateException.class,
                () -> service.createPaymentByTianQue("app", "u1", "RECHARGE", "b1", BigDecimal.ONE, "d"));
        // BUG-14修复: 成功与失败路径都会清除幂等标记
        verify(redis, atLeastOnce()).delete("pay:idempotent:RECHARGE:b1:u1");
    }

    @Test
    void createPaymentByTianQue_validationBranches() {
        assertThrows(BusinessException.class,
                () -> service.createPaymentByTianQue("app", "u1", "", "b1", BigDecimal.ONE, "d"));
        assertThrows(BusinessException.class,
                () -> service.createPaymentByTianQue("app", "u1", "SECONDHAND", "", BigDecimal.ONE, "d"));
        when(secondhandService.getById("i1")).thenReturn(null);
        assertThrows(BusinessException.class,
                () -> service.createPaymentByTianQue("app", "u1", "SECONDHAND", "i1", BigDecimal.ONE, "d"));
        when(secondhandService.getById("i1")).thenReturn(item("i1", 2));
        assertThrows(BusinessException.class,
                () -> service.createPaymentByTianQue("app", "u1", "SECONDHAND", "i1", BigDecimal.ONE, "d"));
        when(secondhandService.getById("i1")).thenReturn(item("i1", 1).setApplicantId("other"));
        assertThrows(BusinessException.class,
                () -> service.createPaymentByTianQue("app", "u1", "SECONDHAND", "i1", BigDecimal.ONE, "d"));
        when(secondhandService.getById("i1")).thenReturn(item("i1", 1).setOrderCost(BigDecimal.ZERO));
        assertThrows(BusinessException.class,
                () -> service.createPaymentByTianQue("app", "u1", "SECONDHAND", "i1", BigDecimal.ONE, "d"));
        assertThrows(BusinessException.class,
                () -> service.createPaymentByTianQue("app", "u1", "RECHARGE", "b1", BigDecimal.ZERO, "d"));
    }

    @Test
    void createPaymentByTianQue_secondhandExistingPaidAndClaimConflict() {
        Secondhand s = item("i1", 1);
        s.setOrderPayNumber("ord-paid");
        when(secondhandService.getById("i1")).thenReturn(s);
        PayRecord paid = new PayRecord().setOrderNum("ord-paid").setUserId("u1")
                .setPayState(PayState.PAID.getCode());
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(paid);
        assertThrows(BusinessException.class,
                () -> service.createPaymentByTianQue("app", "u1", "SECONDHAND", "i1", BigDecimal.ONE, "d"));

        Secondhand fresh = item("i2", 1);
        when(secondhandService.getById("i2")).thenReturn(fresh);
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        when(secondhandService.update(any(Wrapper.class))).thenReturn(false);
        assertThrows(BusinessException.class,
                () -> service.createPaymentByTianQue("app", "u1", "SECONDHAND", "i2", BigDecimal.ONE, "d"));
    }

    @Test
    void createPaymentByTianQue_successNewRecordAndPendingReuse() throws Exception {
        respBody.set("{\"code\":\"0\",\"prepayId\":\"pp1\",\"paySign\":\"ps1\"}");
        when(userService.getPublicUserInfo("u1")).thenReturn(wxUser());
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        when(secondhandService.update(any(Wrapper.class))).thenReturn(true);

        Secondhand fresh = item("i1", 1);
        when(secondhandService.getById("i1")).thenReturn(fresh);
        var r1 = service.createPaymentByTianQue("app", "u1", "SECONDHAND", "i1", BigDecimal.ONE, "desc");
        assertNotNull(r1.paySign());
        verify(mapper).insert(any(PayRecord.class));

        // PENDING 复用: 现有单号等于 item.orderPayNumber → 跳过 CAS claim，走 updateById
        Secondhand pend = item("i2", 1);
        pend.setOrderPayNumber("ord-pend");
        when(secondhandService.getById("i2")).thenReturn(pend);
        PayRecord pending = new PayRecord().setOrderNum("ord-pend").setUserId("u1")
                .setPayState(PayState.PENDING.getCode());
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(pending);
        var r2 = service.createPaymentByTianQue("app", "u1", "SECONDHAND", "i2", BigDecimal.ONE, "desc");
        assertNotNull(r2.paySign());
        verify(mapper).updateById(any(PayRecord.class));
    }

    @Test
    void createPaymentByTianQue_httpExceptionDegradesToWechat() throws Exception {
        ReflectionTestUtils.setField(service, "tianqueApiUrl", "not-a-valid-url");
        when(userService.getPublicUserInfo("u1")).thenReturn(wxUser());
        when(payConfig.getMerchantId()).thenReturn("merchant");
        com.wechat.pay.java.service.payments.jsapi.JsapiService jsapi =
                mock(com.wechat.pay.java.service.payments.jsapi.JsapiService.class);
        com.wechat.pay.java.service.payments.jsapi.model.PrepayResponse pr =
                new com.wechat.pay.java.service.payments.jsapi.model.PrepayResponse();
        pr.setPrepayId("prepay");
        when(payConfig.getJsapiService()).thenReturn(jsapi);
        when(jsapi.prepay(any())).thenReturn(pr);
        var r = service.createPaymentByTianQue("app", "u1", "RECHARGE", "b1", BigDecimal.ONE, "desc");
        assertNotNull(r.paySign());
    }

    // ============ refundWithOrderNum ============

    private com.wechat.pay.java.service.refund.RefundService mockRefundService() {
        com.wechat.pay.java.service.refund.RefundService refundService =
                mock(com.wechat.pay.java.service.refund.RefundService.class);
        when(payConfig.getRefundService()).thenReturn(refundService);
        return refundService;
    }

    @Test
    void refundWithOrderNum_secondhandEscrowBlocks() {
        PayRecord record = new PayRecord().setId(1L).setOrderNum("o1").setUserId("u1")
                .setOrderType("SECONDHAND").setAmount(new BigDecimal("10"));
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        Secondhand s = new Secondhand().setId("i1").setOrderPayNumber("o1").setEscrowState(1);
        when(secondhandService.getOne(any(), anyBoolean())).thenReturn(s);
        assertThrows(BusinessException.class, () -> service.refundWithOrderNum(new BigDecimal("5"), "o1"));
    }

    @Test
    void refundWithOrderNum_successWithExistingRefundEntries() {
        PayRecord record = new PayRecord().setId(1L).setOrderNum("o1").setUserId("u1")
                .setOrderType("ORDER").setAmount(new BigDecimal("10"))
                .setRefundNum("o1_R1");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(any(), any(Wrapper.class))).thenReturn(1);
        var refundService = mockRefundService();
        assertEquals(1, service.refundWithOrderNum(new BigDecimal("5"), "o1"));
        // BUG-1配套修复: 状态回写改用定向 UPDATE(仅写退款单号/状态/时间)，
        // 不再 updateById 全量覆盖实体，防止把 CAS 刚累加的 refundAmount 回写旧值
        verify(mapper, times(2)).update(isNull(), any(Wrapper.class)); // CAS 累加 + 定向回写
        verify(mapper, never()).updateById(any(PayRecord.class));
        // 退款单号序列: 已有 o1_R1 → 新单号 o1_R2（经微信退款请求下发）
        var captor = org.mockito.ArgumentCaptor.forClass(
                com.wechat.pay.java.service.refund.model.CreateRequest.class);
        verify(refundService).create(captor.capture());
        org.junit.jupiter.api.Assertions.assertEquals("o1_R2", captor.getValue().getOutRefundNo());

        // 已有数组格式
        PayRecord arr = new PayRecord().setId(2L).setOrderNum("o2").setUserId("u1")
                .setOrderType("ORDER").setAmount(new BigDecimal("20"))
                .setRefundNum("[{\"no\":\"o2_R1\",\"amount\":\"5\"}]");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(arr);
        assertEquals(1, service.refundWithOrderNum(new BigDecimal("5"), "o2"));
    }

    @Test
    void refundWithOrderNum_refundServiceMissingOrFails() {
        PayRecord record = new PayRecord().setId(1L).setOrderNum("o1").setUserId("u1")
                .setOrderType("ORDER").setAmount(new BigDecimal("10"));
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(any(), any(Wrapper.class))).thenReturn(1);
        when(payConfig.getRefundService()).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.refundWithOrderNum(new BigDecimal("5"), "o1"));

        com.wechat.pay.java.service.refund.RefundService rs =
                mock(com.wechat.pay.java.service.refund.RefundService.class);
        when(payConfig.getRefundService()).thenReturn(rs);
        doThrow(new RuntimeException("wx down")).when(rs).create(any());
        assertThrows(BusinessException.class, () -> service.refundWithOrderNum(new BigDecimal("5"), "o1"));
    }

    // ============ refundByTianQue ============

    @Test
    void refundByTianQue_branchesWithoutHttp() {
        // 未配置密钥 → 走微信
        ReflectionTestUtils.setField(service, "tianqueMerchantKey", "");
        doReturn(1).when(service).refundWithOrderNum(any(BigDecimal.class), anyString());
        assertEquals(1, service.refundByTianQue(new BigDecimal("5"), "o1"));
        ReflectionTestUtils.setField(service, "tianqueMerchantKey", "merchantKey");

        // 记录不存在
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        assertEquals(0, service.refundByTianQue(new BigDecimal("5"), "o1"));

        // 已全额退
        PayRecord full = new PayRecord().setId(1L).setOrderNum("o1").setAmount(new BigDecimal("10"))
                .setRefundAmount(new BigDecimal("10"));
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(full);
        assertEquals(2, service.refundByTianQue(new BigDecimal("5"), "o1"));

        // 超额
        PayRecord over = new PayRecord().setId(2L).setOrderNum("o2").setAmount(new BigDecimal("10"))
                .setRefundAmount(new BigDecimal("8"));
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(over);
        assertEquals(0, service.refundByTianQue(new BigDecimal("5"), "o2"));

        // CAS 失败
        PayRecord cas = new PayRecord().setId(3L).setOrderNum("o3").setAmount(new BigDecimal("10"));
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(cas);
        when(mapper.update(any(), any(Wrapper.class))).thenReturn(0);
        assertEquals(0, service.refundByTianQue(new BigDecimal("5"), "o3"));
    }

    @Test
    void refundByTianQue_httpExceptionDegradesToWechat() {
        ReflectionTestUtils.setField(service, "tianqueRefundUrl", "not-a-valid-url");
        PayRecord record = new PayRecord().setId(1L).setOrderNum("o1").setAmount(new BigDecimal("10"));
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(any(), any(Wrapper.class))).thenReturn(1);
        doReturn(1).when(service).refundWithOrderNum(any(BigDecimal.class), anyString());
        assertEquals(1, service.refundByTianQue(new BigDecimal("5"), "o1"));
    }

    @Test
    void refundByTianQue_httpSuccessAndFailures() {
        PayRecord record = new PayRecord().setId(1L).setOrderNum("o1").setAmount(new BigDecimal("10"))
                .setOrderType("SECONDHAND");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(any(), any(Wrapper.class))).thenReturn(1);
        when(secondhandService.getOne(any(), anyBoolean())).thenReturn(null);

        // 成功
        respBody.set("{\"code\":\"0\"}");
        respCode.set(200);
        assertEquals(1, service.refundByTianQue(new BigDecimal("5"), "o1"));
        // BUG-1配套: 状态回写改用定向 UPDATE（不再用 updateById 全量覆盖实体）
        verify(mapper, atLeast(1)).update(any(), any(Wrapper.class));
        verify(secondhandService).update(any(Wrapper.class));

        // 非 200 → 回滚
        respCode.set(500);
        assertEquals(0, service.refundByTianQue(new BigDecimal("5"), "o1"));

        // 业务码非0 → 回滚
        respCode.set(200);
        respBody.set("{\"code\":\"FAIL\",\"msg\":\"no money\"}");
        assertEquals(0, service.refundByTianQue(new BigDecimal("5"), "o1"));
    }

    // ============ paySearchStatus ============

    @Test
    void paySearchStatus_branches() throws Exception {
        // 不存在
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.paySearchStatus("o1"));

        // jsapi 未配置
        PayRecord rec = new PayRecord().setId(1L).setOrderNum("o1").setUserId("u1")
                .setPayState(PayState.PENDING.getCode()).setOrderType("ORDER");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(rec);
        when(payConfig.getJsapiService()).thenReturn(null);
        assertEquals(rec, service.paySearchStatus("o1"));

        // 支付成功且状态更新 → fulfill
        com.wechat.pay.java.service.payments.jsapi.JsapiService jsapi =
                mock(com.wechat.pay.java.service.payments.jsapi.JsapiService.class);
        when(payConfig.getJsapiService()).thenReturn(jsapi);
        com.wechat.pay.java.service.payments.model.Transaction tx =
                mock(com.wechat.pay.java.service.payments.model.Transaction.class);
        when(tx.getTradeState()).thenReturn(
                com.wechat.pay.java.service.payments.model.Transaction.TradeStateEnum.SUCCESS);
        when(tx.getTransactionId()).thenReturn("tx1");
        when(jsapi.queryOrderByOutTradeNo(any())).thenReturn(tx);
        PayRecord orderRec = new PayRecord().setId(2L).setOrderNum("o2").setUserId("u1")
                .setPayState(PayState.PENDING.getCode()).setOrderType("ORDER");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(orderRec);
        ErrandOrder errand = new ErrandOrder().setId("e1").setOrderPayNumber("o2");
        when(errandService.getOne(any(), anyBoolean())).thenReturn(errand);
        // BUG-4修复: 回查改为 @Transactional + CAS(PENDING→PAID)，CAS 命中才履约
        when(mapper.update(any(), any(Wrapper.class))).thenReturn(1);
        // D3-06修复: 跑腿履约改为 CAS 推进（PENDING→PAID + 回写支付单号），不再 updateById 全量覆盖
        when(errandService.update(any(Wrapper.class))).thenReturn(true);
        assertEquals(orderRec, service.paySearchStatus("o2"));
        verify(mapper).update(any(), any(Wrapper.class));
        verify(errandService).update(any(Wrapper.class));

        // 已支付 → CAS 未命中（update 返回 0）→ 跳过状态写入与重复履约
        // BUG-4修复: 回查改为 CAS(PENDING→PAID)，非待支付状态 CAS 必然未命中
        PayRecord paidRec = new PayRecord().setId(3L).setOrderNum("o3").setUserId("u1")
                .setPayState(PayState.PAID.getCode()).setOrderType("ORDER");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(paidRec);
        when(mapper.update(any(), any(Wrapper.class))).thenReturn(0);
        service.paySearchStatus("o3");
        verify(mapper, times(2)).update(any(), any(Wrapper.class)); // o2 CAS 命中1次 + o3 CAS 未命中1次
        verify(errandService, times(1)).update(any(Wrapper.class)); // 仅 o2 履约一次

        // 通用异常（查询抛运行时异常）
        when(jsapi.queryOrderByOutTradeNo(any())).thenThrow(new IllegalStateException("boom"));
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(orderRec);
        assertEquals(orderRec, service.paySearchStatus("o2"));
    }

    // ============ fulfillBusinessOrder ============

    private void fulfill(String orderType, PayRecord record, boolean retry) {
        ReflectionTestUtils.invokeMethod(service, "fulfillBusinessOrder", "o1", "tx1", record, orderType, retry);
    }

    @Test
    void fulfillBusinessOrder_switchBranches() {
        // ORDER 且 errand 找到 — D3-06修复: 履约改为 CAS 推进（update），不再 updateById
        ErrandOrder errand = new ErrandOrder().setId("e1").setOrderPayNumber("o1");
        when(errandService.getOne(any(), anyBoolean())).thenReturn(errand);
        when(errandService.update(any(Wrapper.class))).thenReturn(true);
        fulfill("ORDER", new PayRecord().setUserId("u1"), false);
        verify(errandService).update(any(Wrapper.class));

        // ORDER 未找到（relatedId 为空仅告警，不入补偿队列）
        when(errandService.getOne(any(), anyBoolean())).thenReturn(null);
        fulfill("ORDER", new PayRecord(), false);

        // 轻量类型
        fulfill("SIGNUP", new PayRecord(), false);
        fulfill("VIP", new PayRecord(), false);
        fulfill("SEVEN_DAY", new PayRecord(), false);

        // CLOCK_IN 事件
        fulfill("CLOCK_IN", new PayRecord().setUserId("u1").setAmount(new BigDecimal("1")), false);
        verify(eventPublisher).publish(any(PaymentCompletedEvent.class));

        // RECHARGE 成功 + 失败补偿
        fulfill("RECHARGE", new PayRecord().setUserId("u1").setAmount(new BigDecimal("10")), false);
        verify(walletService).addBalanceInternal(eq("u1"), eq(new BigDecimal("10")), anyString(), anyString());
        doThrow(new IllegalStateException("wallet down"))
                .when(walletService).addBalanceInternal(anyString(), any(BigDecimal.class), anyString(), anyString());
        fulfill("RECHARGE", new PayRecord().setUserId("u1").setAmount(new BigDecimal("10")), false);
        verify(compensationService).recordCompensation(eq("o1"), eq("u1"), eq(new BigDecimal("10")),
                eq("RECHARGE"), any(), anyString());
        doNothing().when(walletService).addBalanceInternal(anyString(), any(BigDecimal.class), anyString(), anyString());

        // SECONDHAND 命中 + CAS 成功
        Secondhand sh = new Secondhand().setId("i1").setOrderState(1);
        when(secondhandService.getOne(any(), anyBoolean())).thenReturn(sh);
        when(secondhandService.update(any(Wrapper.class))).thenReturn(true);
        fulfill("SECONDHAND", new PayRecord(), false);

        // SECONDHAND CAS 失败
        when(secondhandService.update(any(Wrapper.class))).thenReturn(false);
        fulfill("SECONDHAND", new PayRecord(), false);

        // ADMIRE authorId 为空
        fulfill("ADMIRE", new PayRecord().setAmount(new BigDecimal("5")), false);

        // ADMIRE 成功
        fulfill("ADMIRE", new PayRecord().setUserId("u1").setRelatedId("author1").setAmount(new BigDecimal("5")), false);
        verify(userWalletService).addBalance(eq("author1"), eq(new BigDecimal("5")), eq(3), eq("o1"), anyString());

        // ADMIRE 失败补偿
        doThrow(new IllegalStateException("wallet down"))
                .when(userWalletService).addBalance(anyString(), any(BigDecimal.class), anyInt(), anyString(), anyString());
        fulfill("ADMIRE", new PayRecord().setUserId("u1").setRelatedId("author1").setAmount(new BigDecimal("5")), false);
        verify(compensationService).recordCompensation(eq("o1"), eq("author1"), eq(new BigDecimal("5")),
                eq("ADMIRE_SETTLE"), eq("author1"), anyString());

        // 未知类型
        fulfill("UNKNOWN_TYPE", new PayRecord(), false);
    }

    @Test
    void fulfillBusinessOrder_exceptionRetryAndMq() {
        // 异常 → 注册事务回调 (isRetry=false 发 MQ)
        // D3-06修复: 履约推进改走 errandService.update(CAS)，DB 异常经该调用抛出
        ErrandOrder errand = new ErrandOrder().setId("e1").setOrderPayNumber("o1");
        when(errandService.getOne(any(), anyBoolean())).thenReturn(errand);
        doThrow(new IllegalStateException("db down")).when(errandService).update(any(Wrapper.class));
        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        fulfill("ORDER", new PayRecord(), false);
        org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations()
                .forEach(s -> s.afterCommit());
        verify(messageProducer).sendPaymentCallbackMessage("o1", "FULFILL_RETRY");
        org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();

        // isRetry=true
        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        fulfill("ORDER", new PayRecord(), true);
        org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
    }
}
