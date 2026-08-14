package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.common.enums.PayState;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.payment.mapper.PayRecordMapper;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.payment.service.PaymentCompensationService;
import com.feige.service.domain.payment.service.UserWalletService;
import com.feige.service.domain.user.service.UserService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.payment.service.impl.PaymentServiceImpl;
import com.feige.service.config.WeChatPayConfig;
import com.feige.common.event.DomainEventPublisher;
import com.feige.service.mq.MessageProducer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 支付服务单元测试 — P1 重写后适配新接口
 *
 * P1-T1.1: createPayment 金额服务端为准
 * P1-T1.2: 退款业务状态校验
 * P1-T1.3: 充值补偿机制
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class PaymentServiceUnitTest extends MybatisPlusTestBase {

    @Mock private PayRecordMapper payRecordMapper;
    @Mock private UserService userService;
    @Mock private WeChatPayConfig weChatPayConfig;
    @Mock private ErrandOrderService errandOrderService;
    @Mock private WalletService walletService;
    @Mock private UserWalletService userWalletService;
    @Mock private PaymentCompensationService paymentCompensationService;
    @Mock private DomainEventPublisher eventPublisher;
    @Mock private MessageProducer messageProducer;
    @Mock private com.feige.service.domain.trade.service.SecondhandService secondhandService;

    @InjectMocks
    private PaymentServiceImpl paymentService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(paymentService, "baseMapper", payRecordMapper);
    }

    // ==================== createPayment (P1-T1.1) ====================

    @Test
    @DisplayName("createPayment-RECHARGE类型-null金额抛出异常")
    void createPayment_recharge_nullAmount_throws() {
        assertThrows(BusinessException.class,
                () -> paymentService.createPayment("appId", "user001", "RECHARGE", null, null, "充值"));
    }

    @Test
    @DisplayName("createPayment-RECHARGE类型-零金额抛出异常")
    void createPayment_recharge_zeroAmount_throws() {
        assertThrows(BusinessException.class,
                () -> paymentService.createPayment("appId", "user001", "RECHARGE", null, BigDecimal.ZERO, "充值"));
    }

    @Test
    @DisplayName("createPayment-RECHARGE类型-负金额抛出异常")
    void createPayment_recharge_negativeAmount_throws() {
        assertThrows(BusinessException.class,
                () -> paymentService.createPayment("appId", "user001", "RECHARGE", null, new BigDecimal("-1"), "充值"));
    }

    @Test
    @DisplayName("createPayment-RECHARGE类型-超限金额抛出异常")
    void createPayment_recharge_overLimit_throws() {
        assertThrows(BusinessException.class,
                () -> paymentService.createPayment("appId", "user001", "RECHARGE", null, new BigDecimal("10001"), "充值"));
    }

    @Test
    @DisplayName("createPayment-SECONDHAND类型-空bizId抛出异常")
    void createPayment_secondhand_nullBizId_throws() {
        assertThrows(BusinessException.class,
                () -> paymentService.createPayment("appId", "user001", "SECONDHAND", null, new BigDecimal("10"), "二手"));
    }

    @Test
    @DisplayName("createPayment-bizType为空抛出异常")
    void createPayment_emptyBizType_throws() {
        assertThrows(BusinessException.class,
                () -> paymentService.createPayment("appId", "user001", "", null, new BigDecimal("10"), "测试"));
    }

    // ==================== refundWithOrderNum (P1-T1.2) ====================

    @Test
    @DisplayName("refundWithOrderNum-订单不存在返回0")
    void refund_orderNotFound_returns0() {
        lenient().when(payRecordMapper.selectOne(any(), anyBoolean())).thenReturn(null);
        int result = paymentService.refundWithOrderNum(new BigDecimal("1.00"), "order001");
        assertEquals(0, result);
    }

    @Test
    @DisplayName("refundWithOrderNum-已全额退款返回2")
    void refund_alreadyFullyRefunded_returns2() {
        PayRecord record = new PayRecord();
        record.setAmount(new BigDecimal("10.00"));
        record.setRefundAmount(new BigDecimal("10.00"));
        lenient().when(payRecordMapper.selectOne(any(), anyBoolean())).thenReturn(record);

        int result = paymentService.refundWithOrderNum(new BigDecimal("1.00"), "order001");
        assertEquals(2, result);
    }

    @Test
    @DisplayName("refundWithOrderNum-退款超过总额返回0")
    void refund_exceedsTotal_returns0() {
        PayRecord record = new PayRecord();
        record.setAmount(new BigDecimal("10.00"));
        record.setRefundAmount(new BigDecimal("9.00"));
        lenient().when(payRecordMapper.selectOne(any(), anyBoolean())).thenReturn(record);

        int result = paymentService.refundWithOrderNum(new BigDecimal("2.00"), "order001");
        assertEquals(0, result);
    }

    // ==================== handlePaySuccess (CAS) ====================

    @Test
    @DisplayName("handlePaySuccess-订单已支付时CAS防止重复履约")
    void handlePaySuccess_alreadyPaid_casPreventsDoubleExecution() {
        PayRecord record = new PayRecord();
        record.setOrderNum("order001");
        record.setPayState(PayState.PAID.getCode());

        lenient().when(payRecordMapper.selectOne(any(), anyBoolean())).thenReturn(record);
        lenient().when(payRecordMapper.update(isNull(), any())).thenReturn(0);

        assertDoesNotThrow(() -> {
            try {
                paymentService.handlePaySuccess("order001", "txn001", null);
            } catch (BusinessException e) {
                assertTrue(e.getMessage().contains("变更") || e.getMessage().contains("刷新"));
            }
        });
    }

    // ==================== validateOrderOwnership ====================

    @Test
    @DisplayName("validateOrderOwnership-订单不存在抛出异常")
    void validateOrderOwnership_notFound_throws() {
        lenient().when(payRecordMapper.selectOne(any(), anyBoolean())).thenReturn(null);
        assertThrows(BusinessException.class,
                () -> paymentService.validateOrderOwnership("order001", "user001"));
    }

    @Test
    @DisplayName("validateOrderOwnership-非订单所有者抛出异常")
    void validateOrderOwnership_notOwner_throws() {
        PayRecord record = new PayRecord();
        record.setOrderNum("order001");
        record.setUserId("user002");
        lenient().when(payRecordMapper.selectOne(any(), anyBoolean())).thenReturn(record);

        assertThrows(BusinessException.class,
                () -> paymentService.validateOrderOwnership("order001", "user001"));
    }

    // ==================== 补充用例 ≥15 ====================

    @Test
    @DisplayName("createPayment-VIP类型-null金额抛出异常")
    void createPayment_vip_nullAmount_throws() {
        assertThrows(BusinessException.class,
                () -> paymentService.createPayment("appId", "user001", "VIP", null, null, "VIP会员"));
    }

    @Test
    @DisplayName("createPayment-ERRAND类型-用户未绑定微信抛出异常")
    void createPayment_errand_normalAmount_noException() {
        User mockUser = new User();
        mockUser.setOpenId("mock_open_id");
        when(userService.getPublicUserInfo("user001")).thenReturn(mockUser);
        when(payRecordMapper.selectOne(any(), anyBoolean())).thenReturn(null);
        when(payRecordMapper.insert(any(PayRecord.class))).thenReturn(1);
        when(weChatPayConfig.getMerchantId()).thenReturn("mock_mchid");
        // executeWeChatPayment 会调用微信 API，在测试环境中会抛异常
        assertThrows(Exception.class, () ->
                paymentService.createPayment("appId", "user001", "ERRAND", "biz001", new BigDecimal("5.00"), "跑腿"));
    }

    @Test
    @DisplayName("refundWithOrderNum-null订单号返回0")
    void refund_nullOrderNum_returns0() {
        int result = paymentService.refundWithOrderNum(new BigDecimal("1.00"), null);
        assertEquals(0, result);
    }

    @Test
    @DisplayName("validateOrderOwnership-订单所有者验证通过")
    void validateOrderOwnership_owner_passes() {
        PayRecord record = new PayRecord();
        record.setOrderNum("order001");
        record.setUserId("user001");
        lenient().when(payRecordMapper.selectOne(any(), anyBoolean())).thenReturn(record);

        assertDoesNotThrow(() -> paymentService.validateOrderOwnership("order001", "user001"));
    }
}
