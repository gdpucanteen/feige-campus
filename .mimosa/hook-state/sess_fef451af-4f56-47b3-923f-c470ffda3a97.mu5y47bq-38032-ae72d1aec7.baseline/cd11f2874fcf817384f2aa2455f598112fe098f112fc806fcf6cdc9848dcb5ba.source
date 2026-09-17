package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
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
import com.feige.service.domain.trade.entity.Secondhand;
import com.feige.service.domain.trade.service.SecondhandService;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import com.feige.service.domain.user.service.VirtualPaymentComplianceService;
import com.feige.service.mq.MessageProducer;
import com.feige.common.event.DomainEventPublisher;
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

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * PaymentServiceImpl 鍓╀綑缂哄彛瑕嗙洊
 * 瑕嗙洊: createPayment 鍚勪笟鍔＄被鍨嬪垎鏀€乪xecuteWeChatPayment 杈圭晫銆? *       handlePaySuccess 閲戦鏍￠獙/CAS/璁㈠崟绫诲瀷鎺ㄦ柇銆乺efundWithOrderNum 杈圭晫銆? *       validateOrderOwnership銆乭andleRefundSuccess 鏌ヤ笉鍒般€佸ぉ闃橲ECONDHAND閲嶅璁㈠崟
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PaymentServiceImplCoverage2Test extends MybatisPlusTestBase {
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

    @BeforeEach
    void setUp() {
        service = new PaymentServiceImpl(userService, payConfig, errandService, secondhandService,
                walletService, userWalletService, compensationService, eventPublisher, messageProducer,
                new ObjectMapper(), complianceService, redis,
                mock(com.feige.service.domain.user.service.MinorProtectionService.class));
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        lenient().when(redis.opsForValue()).thenReturn(values);
    }

    private void mockWechat(User user) {
        when(userService.getPublicUserInfo(anyString())).thenReturn(user);
        when(payConfig.getMerchantId()).thenReturn("merchant");
        com.wechat.pay.java.service.payments.jsapi.JsapiService jsapi =
                mock(com.wechat.pay.java.service.payments.jsapi.JsapiService.class);
        com.wechat.pay.java.service.payments.jsapi.model.PrepayResponse response =
                new com.wechat.pay.java.service.payments.jsapi.model.PrepayResponse();
        response.setPrepayId("prepay");
        when(payConfig.getJsapiService()).thenReturn(jsapi);
        when(jsapi.prepay(any())).thenReturn(response);
    }

    @Test
    void createPayment_secondhandClaimConflictRejects() {
        Secondhand item = new Secondhand().setId("i1").setOrderState(1).setApplicantId("buyer")
                .setOrderCost(new BigDecimal("9.90"));
        when(secondhandService.getById("i1")).thenReturn(item);
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        when(secondhandService.update(any())).thenReturn(false);
        assertThrows(BusinessException.class,
                () -> service.createPayment("app", "buyer", "SECONDHAND", "i1", BigDecimal.ONE, "item"));
    }

    @Test
    void createPayment_errandClaimsOrderPayNumberWithServerAmount() {
        // D3-06修复(a)回归: 跑腿下单 CAS 认领回写 orderPayNumber，金额以服务端 orderCost 为准
        com.feige.service.domain.errand.entity.ErrandOrder errand =
                new com.feige.service.domain.errand.entity.ErrandOrder().setId("e1")
                        .setOrderState(com.feige.common.enums.ErrandOrderState.PENDING.getCode())
                        .setPublisherId("u1").setOrderCost(new BigDecimal("9.90"));
        when(errandService.getById("e1")).thenReturn(errand);
        when(errandService.update(any(Wrapper.class))).thenReturn(true);
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        mockWechat(new User().setOpenId("openid-u1"));

        PaymentServiceImpl.PaymentResult result =
                service.createPayment("app", "u1", "ERRAND", "e1", BigDecimal.ONE, "errand");

        assertNotNull(result.payNumber());
        verify(errandService).update(any(Wrapper.class)); // CAS 认领 orderPayNumber
        verify(mapper).insert(argThat((PayRecord r) -> "ERRAND".equals(r.getOrderType())
                && r.getAmount().compareTo(new BigDecimal("9.90")) == 0));
    }

    @Test
    void createPayment_errandRejectsNonPublisherOrPaidOrder() {
        com.feige.service.domain.errand.entity.ErrandOrder paid =
                new com.feige.service.domain.errand.entity.ErrandOrder().setId("e1")
                        .setOrderState(com.feige.common.enums.ErrandOrderState.PAID.getCode())
                        .setPublisherId("u1").setOrderCost(new BigDecimal("9.90"));
        when(errandService.getById("e1")).thenReturn(paid);
        assertThrows(BusinessException.class,
                () -> service.createPayment("app", "u1", "ERRAND", "e1", BigDecimal.ONE, "errand"));

        com.feige.service.domain.errand.entity.ErrandOrder foreign =
                new com.feige.service.domain.errand.entity.ErrandOrder().setId("e2")
                        .setOrderState(com.feige.common.enums.ErrandOrderState.PENDING.getCode())
                        .setPublisherId("other").setOrderCost(new BigDecimal("9.90"));
        when(errandService.getById("e2")).thenReturn(foreign);
        assertThrows(BusinessException.class,
                () -> service.createPayment("app", "u1", "ERRAND", "e2", BigDecimal.ONE, "errand"));
    }

    @Test
    void createPayment_secondhandMissingIdOrItemOrPriceRejects() {
        assertThrows(BusinessException.class,
                () -> service.createPayment("app", "u", "SECONDHAND", "", BigDecimal.ONE, "item"));
        when(secondhandService.getById("i1")).thenReturn(null);
        assertThrows(BusinessException.class,
                () -> service.createPayment("app", "u", "SECONDHAND", "i1", BigDecimal.ONE, "item"));
        Secondhand badPrice = new Secondhand().setId("i1").setOrderState(1).setApplicantId("u").setOrderCost(BigDecimal.ZERO);
        when(secondhandService.getById("i1")).thenReturn(badPrice);
        assertThrows(BusinessException.class,
                () -> service.createPayment("app", "u", "SECONDHAND", "i1", BigDecimal.ONE, "item"));
        Secondhand foreign = new Secondhand().setId("i1").setOrderState(1).setApplicantId("seller").setOrderCost(BigDecimal.ONE);
        when(secondhandService.getById("i1")).thenReturn(foreign);
        assertThrows(BusinessException.class,
                () -> service.createPayment("app", "u", "SECONDHAND", "i1", BigDecimal.ONE, "item"));
        Secondhand stale = new Secondhand().setId("i1").setOrderState(2).setApplicantId("u").setOrderCost(BigDecimal.ONE);
        when(secondhandService.getById("i1")).thenReturn(stale);
        assertThrows(BusinessException.class,
                () -> service.createPayment("app", "u", "SECONDHAND", "i1", BigDecimal.ONE, "item"));
    }

    @Test
    void createPayment_rechargeValidatesAmountRange() {
        assertThrows(BusinessException.class,
                () -> service.createPayment("app", "u", "RECHARGE", null, BigDecimal.ZERO, "r"));
        assertThrows(BusinessException.class,
                () -> service.createPayment("app", "u", "RECHARGE", null, new BigDecimal("10001"), "r"));
        mockWechat(new User().setOpenId("openid"));
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        when(mapper.insert(any(PayRecord.class))).thenReturn(1);
        var result = service.createPayment("app", "u", "RECHARGE", null, new BigDecimal("5"), "r");
        assertEquals("prepay_id=prepay", result.pkg());
    }

    @Test
    void createPayment_defaultBizTypeUsesClientAmount() {
        mockWechat(new User().setOpenId("openid"));
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        when(mapper.insert(any(PayRecord.class))).thenReturn(1);
        var result = service.createPayment("app", "u", "COURSE", "c1", new BigDecimal("3"), "course");
        assertEquals("prepay_id=prepay", result.pkg());
        assertThrows(BusinessException.class,
                () -> service.createPayment("app", "u", "COURSE", "c1", null, "course"));
    }

    @Test
    void executeWechatPayment_validatesAmountUserAndPaidOrder() {
        assertThrows(BusinessException.class,
                () -> service.paymentByMiniApp("app", "u", BigDecimal.ZERO, "o", "d", "ORDER"));
        when(userService.getPublicUserInfo("u")).thenReturn(null);
        assertThrows(BusinessException.class,
                () -> service.paymentByMiniApp("app", "u", BigDecimal.ONE, "o", "d", "ORDER"));
        when(userService.getPublicUserInfo("u")).thenReturn(new User().setOpenId(" "));
        assertThrows(BusinessException.class,
                () -> service.paymentByMiniApp("app", "u", BigDecimal.ONE, "o", "d", "ORDER"));
        when(userService.getPublicUserInfo("u")).thenReturn(new User().setOpenId("openid"));
        when(mapper.selectOne(any(), anyBoolean()))
                .thenReturn(new PayRecord().setPayState(PayState.PAID.getCode()));
        assertThrows(BusinessException.class,
                () -> service.paymentByMiniApp("app", "u", BigDecimal.ONE, "o", "d", "ORDER"));
    }

    @Test
    void executeWechatPayment_updatesExistingPendingRecord() {
        PayRecord pending = new PayRecord().setId(8L).setOrderNum("o").setUserId("u")
                .setPayState(PayState.PENDING.getCode());
        when(userService.getPublicUserInfo("u")).thenReturn(new User().setOpenId("openid"));
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(pending);
        when(payConfig.getMerchantId()).thenReturn("merchant");
        com.wechat.pay.java.service.payments.jsapi.JsapiService jsapi =
                mock(com.wechat.pay.java.service.payments.jsapi.JsapiService.class);
        com.wechat.pay.java.service.payments.jsapi.model.PrepayResponse response =
                new com.wechat.pay.java.service.payments.jsapi.model.PrepayResponse();
        response.setPrepayId("prepay2");
        when(payConfig.getJsapiService()).thenReturn(jsapi);
        when(jsapi.prepay(any())).thenReturn(response);
        var result = service.paymentByMiniApp("app", "u", BigDecimal.ONE, "o", "d", "ORDER");
        assertEquals("prepay_id=prepay2", result.pkg());
        verify(mapper).updateById((PayRecord) any());
    }

    @Test
    void handlePaySuccess_amountMismatchRejectsAndMissingRecordIgnored() {
        PayRecord record = new PayRecord().setId(9L).setOrderNum("o1").setUserId("u")
                .setAmount(new BigDecimal("3.00")).setPayState(PayState.PENDING.getCode());
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        assertThrows(BusinessException.class,
                () -> service.handlePaySuccess("o1", "tx", "ORDER", new BigDecimal("3.01")));

        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        assertDoesNotThrow(() -> service.handlePaySuccess("missing", "tx", "ORDER", new BigDecimal("1")));
    }

    @Test
    void handlePaySuccess_casFailureReturnsQuietly() {
        PayRecord record = new PayRecord().setId(10L).setOrderNum("o1").setUserId("u")
                .setAmount(new BigDecimal("1.00")).setPayState(PayState.PENDING.getCode());
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(isNull(), any())).thenReturn(0);
        service.handlePaySuccess("o1", "tx", "ORDER");
        verify(mapper, never()).updateById((PayRecord) any());
    }

    @Test
    void handlePaySuccess_fulfillOrderFailureQueuesMqRetry() {
        PayRecord record = new PayRecord().setId(11L).setOrderNum("o1").setUserId("u")
                .setAmount(new BigDecimal("1.00")).setPayState(PayState.PENDING.getCode())
                .setOrderType("ORDER");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(isNull(), any())).thenReturn(1);
        doThrow(new IllegalStateException("errand down")).when(errandService).getOne(any(), eq(false));
        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        try {
            service.handlePaySuccess("o1", "tx", "ORDER");
            for (org.springframework.transaction.support.TransactionSynchronization s :
                    org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations()) {
                s.afterCommit();
            }
            verify(messageProducer).sendPaymentCallbackMessage("o1", "FULFILL_RETRY");
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void inferOrderType_coversSignupVipSevenDayClockIn() {
        PayRecord record = new PayRecord().setId(12L).setUserId("u")
                .setAmount(BigDecimal.ONE).setPayState(PayState.PENDING.getCode());
        for (String num : List.of("signup_1", "vip_1", "sevenDay_1", "clockIn_1")) {
            record.setOrderNum(num);
            when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
            when(mapper.update(isNull(), any())).thenReturn(1);
            service.handlePaySuccess(num, "tx");
        }
        verify(eventPublisher).publish(any());
    }

    @Test
    void refundWithOrderNum_missingOrderAndFullRefundBounds() {
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        assertEquals(0, service.refundWithOrderNum(BigDecimal.ONE, "missing"));

        PayRecord full = new PayRecord().setId(13L).setAmount(BigDecimal.ONE).setRefundAmount(BigDecimal.ONE);
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(full);
        assertEquals(2, service.refundWithOrderNum(BigDecimal.ONE, "full"));

        PayRecord over = new PayRecord().setId(14L).setAmount(BigDecimal.ONE).setRefundAmount(BigDecimal.ZERO);
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(over);
        assertEquals(0, service.refundWithOrderNum(new BigDecimal("2"), "over"));
    }

    @Test
    void refundWithOrderNum_casFailureAndRefundServiceMissing() {
        PayRecord record = new PayRecord().setId(15L).setOrderNum("r1").setAmount(new BigDecimal("3"))
                .setRefundAmount(BigDecimal.ZERO).setOrderType("ORDER");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(isNull(), any())).thenReturn(0);
        assertEquals(0, service.refundWithOrderNum(BigDecimal.ONE, "r1"));

        when(mapper.update(isNull(), any())).thenReturn(1);
        when(payConfig.getRefundService()).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.refundWithOrderNum(BigDecimal.ONE, "r1"));
    }

    @Test
    void refundWithOrderNum_secondhandEscrowStateBlocksRefund() {
        PayRecord record = new PayRecord().setId(16L).setOrderNum("r1").setAmount(new BigDecimal("3"))
                .setRefundAmount(BigDecimal.ZERO).setOrderType("SECONDHAND");
        Secondhand item = new Secondhand().setId("i1").setOrderPayNumber("r1").setEscrowState(1);
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(secondhandService.getOne(any(), eq(false))).thenReturn(item);
        assertThrows(BusinessException.class, () -> service.refundWithOrderNum(BigDecimal.ONE, "r1"));
    }

    @Test
    void refundWithOrderNum_secondhandEscrowRefundRequestedUnlocksRefund() {
        // D3-01修复回归: requestRefund 置 escrowState=3(退款申请中) 后，
        // 卖家同意/超时自动/管理员强制三个入口经 refundWithOrderNum 必须放行（原先只放行 0 造成全链路自锁），
        // 且 linkRefundToBusiness 以 CAS in(0,3)→2 联动
        PayRecord record = new PayRecord().setId(34L).setOrderNum("r1").setAmount(new BigDecimal("3"))
                .setRefundAmount(BigDecimal.ZERO).setOrderType("SECONDHAND");
        Secondhand item = new Secondhand().setId("i1").setOrderPayNumber("r1").setEscrowState(3);
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(secondhandService.getOne(any(), eq(false))).thenReturn(item);
        when(mapper.update(isNull(), any())).thenReturn(1);
        when(payConfig.getRefundService()).thenReturn(mock(com.wechat.pay.java.service.refund.RefundService.class));
        when(secondhandService.update(any(Wrapper.class))).thenReturn(true);

        assertEquals(1, service.refundWithOrderNum(BigDecimal.ONE, "r1"));
        verify(secondhandService).update(any(Wrapper.class)); // linkRefundToBusiness in(0,3)→2 联动触发
    }

    @Test
    void refundFailureRestoresWalletPerRefundFlowEvenWhenOrderStateCasMisses() {
        // D3-02修复回归: 两笔在途部分退款都失败时，第二笔失败回调的订单级状态 CAS 未命中，
        // 钱包回补仍须按退款流水粒度（refund:fail:restore:{outRefundNo} 守卫）执行，不再丢失
        PayRecord record = new PayRecord().setId(35L).setOrderNum("recharge_o35").setUserId("u1")
                .setAmount(new BigDecimal("100")).setOrderType("RECHARGE")
                .setPayState(PayState.PAID.getCode())
                .setRefundNum("[{\"no\":\"recharge_o35_R1\",\"amount\":\"30\"}]");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(isNull(), any())).thenReturn(0); // 订单级 REFUNDING→PAID CAS 未命中
        when(values.setIfAbsent(anyString(), anyString(), any())).thenReturn(true); // 流水守卫占位成功

        service.handleRefundSuccess("recharge_o35_R1", false, new BigDecimal("30"), "recharge_o35");

        verify(userWalletService).addBalance(eq("u1"), eq(new BigDecimal("30")), eq(1),
                eq("recharge_o35"), anyString());
    }

    @Test
    void refundFailureRestoreIsIdempotentPerRefundFlow() {
        // D3-02修复回归: 同一退款流水(outRefundNo)的失败回调重投被幂等拦截，钱包只回补一次
        PayRecord record = new PayRecord().setId(36L).setOrderNum("recharge_o36").setUserId("u1")
                .setAmount(new BigDecimal("100")).setOrderType("RECHARGE")
                .setPayState(PayState.REFUNDING.getCode())
                .setRefundNum("[{\"no\":\"recharge_o36_R1\",\"amount\":\"30\"}]");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(isNull(), any())).thenReturn(1);
        when(values.setIfAbsent(anyString(), anyString(), any())).thenReturn(false); // 守卫已存在(已处理过)

        service.handleRefundSuccess("recharge_o36_R1", false, new BigDecimal("30"), "recharge_o36");

        verify(userWalletService, never()).addBalance(anyString(), any(BigDecimal.class),
                anyInt(), anyString(), anyString());
    }

    @Test
    void refundWithOrderNum_aiTokenDeductsTokensAndRejectsWhenInsufficient() {
        // D3-04修复回归: AI_TOKEN 退款前原子扣回资源点；余额不足直接拒绝（不发起微信退款）
        PayRecord record = new PayRecord().setId(37L).setOrderNum("ai_token_o37").setUserId("u1")
                .setAmount(BigDecimal.ONE).setRefundAmount(BigDecimal.ZERO).setOrderType("AI_TOKEN");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(isNull(), any())).thenReturn(1);
        com.feige.service.domain.ai.service.AITokenService tokenService =
                mock(com.feige.service.domain.ai.service.AITokenService.class);
        ReflectionTestUtils.setField(service, "aiTokenService", tokenService);
        when(tokenService.refundDeductTokens(eq("u1"), eq(100), eq("ai_token_o37"))).thenReturn(false);

        assertThrows(BusinessException.class, () -> service.refundWithOrderNum(BigDecimal.ONE, "ai_token_o37"));
        verify(tokenService).refundDeductTokens(eq("u1"), eq(100), eq("ai_token_o37"));
        verify(payConfig, never()).getRefundService();
    }

    @Test
    void refundWithOrderNum_aiTokenDeductsTokensBeforeWechatRefund() {
        // D3-04修复回归: 资源点充足时扣回成功后正常发起微信退款
        PayRecord record = new PayRecord().setId(38L).setOrderNum("ai_token_o38").setUserId("u1")
                .setAmount(BigDecimal.ONE).setRefundAmount(BigDecimal.ZERO).setOrderType("AI_TOKEN");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(isNull(), any())).thenReturn(1);
        com.feige.service.domain.ai.service.AITokenService tokenService =
                mock(com.feige.service.domain.ai.service.AITokenService.class);
        ReflectionTestUtils.setField(service, "aiTokenService", tokenService);
        when(tokenService.refundDeductTokens(eq("u1"), eq(100), eq("ai_token_o38"))).thenReturn(true);
        when(payConfig.getRefundService()).thenReturn(mock(com.wechat.pay.java.service.refund.RefundService.class));

        assertEquals(1, service.refundWithOrderNum(BigDecimal.ONE, "ai_token_o38"));
        verify(tokenService).refundDeductTokens(eq("u1"), eq(100), eq("ai_token_o38"));
        verify(mapper, times(2)).update(isNull(), any()); // 额度 CAS + 定向状态回写
    }

    @Test
    void refundWithOrderNum_linksSecondhandBusinessState() {
        PayRecord record = new PayRecord().setId(17L).setOrderNum("r1").setAmount(new BigDecimal("3"))
                .setRefundAmount(BigDecimal.ZERO).setOrderType("SECONDHAND");
        Secondhand item = new Secondhand().setId("i1").setOrderPayNumber("r1").setEscrowState(0);
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(secondhandService.getOne(any(), eq(false))).thenReturn(item);
        when(mapper.update(isNull(), any())).thenReturn(1);
        when(payConfig.getRefundService()).thenReturn(mock(com.wechat.pay.java.service.refund.RefundService.class));
        assertEquals(1, service.refundWithOrderNum(BigDecimal.ONE, "r1"));
        verify(secondhandService).update(any());
    }

    @Test
    void paySearchStatus_missingRecordAndUnconfiguredService() {
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.paySearchStatus("missing"));

        PayRecord record = new PayRecord().setId(18L).setOrderNum("o").setPayState(PayState.PENDING.getCode());
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(payConfig.getJsapiService()).thenReturn(null);
        assertSame(record, service.paySearchStatus("o"));
    }

    @Test
    void paySearchStatus_nonSuccessTradeStateLeavesRecord() {
        PayRecord record = new PayRecord().setId(19L).setOrderNum("o").setPayState(PayState.PENDING.getCode());
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        com.wechat.pay.java.service.payments.jsapi.JsapiService jsapi =
                mock(com.wechat.pay.java.service.payments.jsapi.JsapiService.class);
        com.wechat.pay.java.service.payments.model.Transaction transaction =
                new com.wechat.pay.java.service.payments.model.Transaction();
        transaction.setTradeState(com.wechat.pay.java.service.payments.model.Transaction.TradeStateEnum.PAYERROR);
        when(payConfig.getJsapiService()).thenReturn(jsapi);
        when(jsapi.queryOrderByOutTradeNo(any())).thenReturn(transaction);
        assertSame(record, service.paySearchStatus("o"));
        verify(mapper, never()).updateById((PayRecord) any());
    }

    @Test
    void validateOrderOwnership_checksOwner() {
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.validateOrderOwnership("o", "u"));
        PayRecord record = new PayRecord().setOrderNum("o").setUserId("owner");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        assertThrows(BusinessException.class, () -> service.validateOrderOwnership("o", "other"));
        assertDoesNotThrow(() -> service.validateOrderOwnership("o", "owner"));
    }

    @Test
    void handleRefundSuccess_missingRecordInBothLookups() {
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        service.handleRefundSuccess("nope", true);
        verify(mapper, times(2)).selectOne(any(), anyBoolean());
    }

    @Test
    void handleTransferSuccess_casFailureForSuccess() {
        PayRecord record = new PayRecord().setId(20L).setUserId("rider").setAmount(BigDecimal.ONE)
                .setRefundNum("detail").setTransferBatchNum("batch").setPayState(PayState.REFUNDING.getCode());
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(isNull(), any())).thenReturn(0);
        service.handleTransferSuccess("batch", "detail", true);
        verifyNoInteractions(walletService);
    }

    @Test
    void retryCompensations_unknownTypeIsSkipped() {
        PaymentCompensation unknown = new PaymentCompensation().setId(30L).setCompType("UNKNOWN_TYPE")
                .setOrderNum("x").setUserId("u").setAmount(BigDecimal.ONE);
        when(compensationService.findPending(50)).thenReturn(List.of(unknown));
        service.retryCompensations();
        verify(compensationService, never()).markCompensated(anyLong());
    }

    @Test
    void createPaymentByTianQue_secondhandPendingReusesOrderNum() throws Exception {
        ReflectionTestUtils.setField(service, "tianqueMerchantKey", "secret");
        ReflectionTestUtils.setField(service, "tianqueMerchantId", "merchant");
        Secondhand item = new Secondhand().setId("i1").setOrderState(1).setApplicantId("buyer")
                .setOrderCost(new BigDecimal("9.90")).setOrderPayNumber("existing-order");
        PayRecord pending = new PayRecord().setId(31L).setOrderNum("existing-order").setUserId("buyer")
                .setPayState(PayState.PENDING.getCode());
        when(secondhandService.getById("i1")).thenReturn(item);
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(pending);
        com.sun.net.httpserver.HttpServer server = com.sun.net.httpserver.HttpServer.create(
                new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            byte[] body = "{\"code\":\"0\",\"prepayId\":\"tq\",\"paySign\":\"s\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (var os = exchange.getResponseBody()) { os.write(body); }
        });
        server.start();
        ReflectionTestUtils.setField(service, "tianqueApiUrl",
                "http://127.0.0.1:" + server.getAddress().getPort() + "/");
        when(userService.getPublicUserInfo("buyer")).thenReturn(new User().setOpenId("openid"));
        var result = service.createPaymentByTianQue("app", "buyer", "SECONDHAND", "i1", BigDecimal.ONE, "item");
        assertEquals("existing-order", result.payNumber());
        verify(secondhandService, never()).update(any());
        server.stop(0);
    }
}
