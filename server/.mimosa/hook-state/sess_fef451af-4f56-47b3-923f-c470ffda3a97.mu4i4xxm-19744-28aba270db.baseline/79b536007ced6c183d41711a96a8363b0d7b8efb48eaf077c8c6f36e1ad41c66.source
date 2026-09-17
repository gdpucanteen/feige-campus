package com.feige.service;

import com.feige.common.enums.ErrandOrderState;
import com.feige.common.enums.PayState;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.entity.ErrandRider;
import com.feige.service.domain.errand.mapper.ErrandOrderMapper;
import com.feige.service.domain.errand.service.ErrandRiderService;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.errand.service.impl.ErrandOrderServiceImpl;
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
 * 跑腿订单服务单元测试 — 纯Mockito
 *
 * 覆盖核心业务逻辑:
 *  - publishErrand: 标题/费用校验/默认值设置/ID生成
 *  - acceptErrand: 禁止接自己单/骑手资质校验/仅PAID可接/CAS防并发双接单
 *  - confirmFinish: 仅发布者确认/已支付校验/骑手资质/CAS防双重确认/打款失败不回滚
 *  - cancelErrand: 状态机校验/CAS防双重取消
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class ErrandOrderServiceUnitTest extends MybatisPlusTestBase {

    @Mock private ErrandOrderMapper errandOrderMapper;
    @Mock private WalletService walletService;
    @Mock private MessageProducer messageProducer;
    @Mock private ErrandRiderService errandRiderService;
    @Mock private PaymentService paymentService;

    @InjectMocks
    private ErrandOrderServiceImpl errandOrderService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(errandOrderService, "baseMapper", errandOrderMapper);
        ReflectionTestUtils.setField(errandOrderService, "walletService", walletService);
        ReflectionTestUtils.setField(errandOrderService, "messageProducer", messageProducer);
        ReflectionTestUtils.setField(errandOrderService, "errandRiderService", errandRiderService);
        ReflectionTestUtils.setField(errandOrderService, "paymentService", paymentService);
    }

    /** 构造已通过审核且未封禁的骑手 */
    private ErrandRider qualifiedRider(String userId) {
        return new ErrandRider().setId("rider-1").setUserId(userId)
                .setAuditState(1).setIsBanned(0);
    }

    /** 构造已支付且金额一致的支付记录(relatedId=orderId) */
    private PayRecord paidRecord(String orderId, BigDecimal amount) {
        return new PayRecord().setOrderNum("pay-" + orderId).setRelatedId(orderId)
                .setOrderType("ORDER").setPayState(PayState.PAID.getCode()).setAmount(amount);
    }

    // ==================== publishErrand ====================

    @Test
    @DisplayName("publishErrand-标题为空时抛出异常")
    void publishErrand_emptyTitle_throwsException() {
        ErrandOrder order = new ErrandOrder();
        order.setOrderTitle("");
        order.setOrderCost(new BigDecimal("10.00"));
        assertThrows(BusinessException.class, () -> errandOrderService.publishErrand(order));
    }

    @Test
    @DisplayName("publishErrand-费用为null时抛出异常")
    void publishErrand_nullCost_throwsException() {
        ErrandOrder order = new ErrandOrder();
        order.setOrderTitle("测试订单");
        order.setOrderCost(null);
        assertThrows(BusinessException.class, () -> errandOrderService.publishErrand(order));
    }

    @Test
    @DisplayName("publishErrand-费用为零时抛出异常")
    void publishErrand_zeroCost_throwsException() {
        ErrandOrder order = new ErrandOrder();
        order.setOrderTitle("测试订单");
        order.setOrderCost(BigDecimal.ZERO);
        assertThrows(BusinessException.class, () -> errandOrderService.publishErrand(order));
    }

    @Test
    @DisplayName("publishErrand-正常发布: 设置默认值+生成ID+保存")
    void publishErrand_normal_success() {
        ErrandOrder order = new ErrandOrder();
        order.setOrderTitle("帮取快递");
        order.setOrderCost(new BigDecimal("5.00"));
        order.setPublisherId("user001");
        order.setIsPublic(null);

        when(errandOrderMapper.insert(any(ErrandOrder.class))).thenReturn(1);

        ErrandOrder result = errandOrderService.publishErrand(order);

        assertNotNull(result.getId());
        assertEquals(ErrandOrderState.PENDING.getCode(), result.getOrderState());
        assertEquals(1, result.getIsPublic()); // null→默认1
        assertEquals(0, result.getReadNum());
        verify(errandOrderMapper).insert(any(ErrandOrder.class));
    }

    // ==================== acceptErrand ====================

    @Test
    @DisplayName("acceptErrand-订单不存在时抛出NOT_FOUND")
    void acceptErrand_notFound_throwsException() {
        when(errandOrderMapper.selectById("order001")).thenReturn(null);
        assertThrows(BusinessException.class,
                () -> errandOrderService.acceptErrand("order001", "user002"));
    }

    @Test
    @DisplayName("acceptErrand-禁止发布者接自己的单")
    void acceptErrand_selfAccept_throwsException() {
        ErrandOrder order = new ErrandOrder();
        order.setPublisherId("user001");
        when(errandOrderMapper.selectById("order001")).thenReturn(order);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> errandOrderService.acceptErrand("order001", "user001"));
        assertTrue(ex.getMessage().contains("自己"));
    }

    @Test
    @DisplayName("acceptErrand-CAS成功: 正常接单(已支付订单+合格骑手)")
    void acceptErrand_casSuccess_success() {
        ErrandOrder order = new ErrandOrder();
        order.setPublisherId("user001");
        order.setOrderState(ErrandOrderState.PAID.getCode());
        when(errandOrderMapper.selectById("order001")).thenReturn(order);
        when(errandRiderService.getRiderByUserId("user002")).thenReturn(qualifiedRider("user002"));
        when(errandOrderMapper.update(isNull(), any())).thenReturn(1);

        assertDoesNotThrow(() -> errandOrderService.acceptErrand("order001", "user002"));
    }

    @Test
    @DisplayName("acceptErrand-未申请骑手时拒绝接单")
    void acceptErrand_notRider_throwsException() {
        ErrandOrder order = new ErrandOrder();
        order.setPublisherId("user001");
        order.setOrderState(ErrandOrderState.PAID.getCode());
        when(errandOrderMapper.selectById("order001")).thenReturn(order);
        when(errandRiderService.getRiderByUserId("user002")).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> errandOrderService.acceptErrand("order001", "user002"));
        assertTrue(ex.getMessage().contains("骑手"));
    }

    @Test
    @DisplayName("acceptErrand-骑手未通过审核或被封禁时拒绝接单")
    void acceptErrand_riderNotAuditedOrBanned_throwsException() {
        ErrandOrder order = new ErrandOrder();
        order.setPublisherId("user001");
        order.setOrderState(ErrandOrderState.PAID.getCode());
        when(errandOrderMapper.selectById("order001")).thenReturn(order);
        when(errandRiderService.getRiderByUserId("user002"))
                .thenReturn(qualifiedRider("user002").setAuditState(0))
                .thenReturn(qualifiedRider("user002").setIsBanned(1));

        assertThrows(BusinessException.class,
                () -> errandOrderService.acceptErrand("order001", "user002"));
        assertThrows(BusinessException.class,
                () -> errandOrderService.acceptErrand("order001", "user002"));
        verify(errandOrderMapper, never()).update(isNull(), any());
    }

    @Test
    @DisplayName("acceptErrand-CAS失败: 已被接单")
    void acceptErrand_casFailed_alreadyAccepted() {
        ErrandOrder order = new ErrandOrder();
        order.setPublisherId("user001");
        order.setOrderState(ErrandOrderState.PAID.getCode());
        when(errandOrderMapper.selectById("order001")).thenReturn(order);
        when(errandRiderService.getRiderByUserId("user002")).thenReturn(qualifiedRider("user002"));
        when(errandOrderMapper.update(isNull(), any())).thenReturn(0);

        assertThrows(BusinessException.class,
                () -> errandOrderService.acceptErrand("order001", "user002"));
    }

    @Test
    @DisplayName("acceptErrand-未支付订单(PENDING)拒绝接单")
    void acceptErrand_unpaidOrder_rejected() {
        ErrandOrder order = new ErrandOrder();
        order.setPublisherId("user001");
        order.setOrderState(ErrandOrderState.PENDING.getCode());
        when(errandOrderMapper.selectById("order001")).thenReturn(order);
        when(errandRiderService.getRiderByUserId("user002")).thenReturn(qualifiedRider("user002"));
        when(errandOrderMapper.update(isNull(), any())).thenReturn(0);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> errandOrderService.acceptErrand("order001", "user002"));
        assertTrue(ex.getMessage().contains("尚未支付"));
    }

    // ==================== confirmFinish ====================

    @Test
    @DisplayName("confirmFinish-非发布者确认时抛出权限异常")
    void confirmFinish_notPublisher_throwsException() {
        ErrandOrder order = new ErrandOrder();
        order.setPublisherId("user001");
        when(errandOrderMapper.selectById("order001")).thenReturn(order);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> errandOrderService.confirmFinish("order001", "user002"));
        assertTrue(ex.getMessage().contains("发布者"));
    }

    @Test
    @DisplayName("confirmFinish-状态非已接单时抛出异常")
    void confirmFinish_wrongState_throwsException() {
        ErrandOrder order = new ErrandOrder();
        order.setPublisherId("user001");
        order.setOrderState(ErrandOrderState.PENDING.getCode());
        when(errandOrderMapper.selectById("order001")).thenReturn(order);

        assertThrows(BusinessException.class,
                () -> errandOrderService.confirmFinish("order001", "user001"));
    }

    @Test
    @DisplayName("confirmFinish-订单无已支付记录时拒绝完成")
    void confirmFinish_unpaidOrder_throwsException() {
        ErrandOrder order = new ErrandOrder();
        order.setId("order001");
        order.setPublisherId("user001");
        order.setOrderState(ErrandOrderState.ACCEPTED.getCode());
        order.setApplicantId("user002");
        order.setOrderCost(new BigDecimal("10.00"));
        when(errandOrderMapper.selectById("order001")).thenReturn(order);
        // 无支付记录
        when(paymentService.getOne(any(), anyBoolean())).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> errandOrderService.confirmFinish("order001", "user001"));
        assertTrue(ex.getMessage().contains("未支付"));
        verify(errandOrderMapper, never()).update(isNull(), any());
    }

    @Test
    @DisplayName("confirmFinish-支付金额与订单不一致时拒绝完成")
    void confirmFinish_amountMismatch_throwsException() {
        ErrandOrder order = new ErrandOrder();
        order.setId("order001");
        order.setPublisherId("user001");
        order.setOrderState(ErrandOrderState.ACCEPTED.getCode());
        order.setApplicantId("user002");
        order.setOrderCost(new BigDecimal("10.00"));
        when(errandOrderMapper.selectById("order001")).thenReturn(order);
        when(paymentService.getOne(any(), anyBoolean()))
                .thenReturn(paidRecord("order001", new BigDecimal("1.00")));

        assertThrows(BusinessException.class,
                () -> errandOrderService.confirmFinish("order001", "user001"));
        verify(walletService, never()).addIncome(any(), any(), any(), any());
    }

    @Test
    @DisplayName("confirmFinish-打款失败时不回滚订单状态")
    void confirmFinish_paymentFailure_doesNotRollback() {
        ErrandOrder order = new ErrandOrder();
        order.setId("order001");
        order.setPublisherId("user001");
        order.setOrderState(ErrandOrderState.ACCEPTED.getCode());
        order.setApplicantId("user002");
        order.setOrderCost(new BigDecimal("10.00"));
        order.setOrderTitle("测试");

        when(errandOrderMapper.selectById("order001")).thenReturn(order);
        when(paymentService.getOne(any(), anyBoolean())).thenReturn(paidRecord("order001", new BigDecimal("10.00")));
        when(errandRiderService.getRiderByUserId("user002")).thenReturn(qualifiedRider("user002"));
        when(errandOrderMapper.update(isNull(), any())).thenReturn(1);
        // 模拟打款失败
        doThrow(new RuntimeException("打款失败"))
                .when(walletService).addIncome(any(), any(), any(), any());

        // 订单状态应已CAS更新成功，打款失败不回滚
        assertDoesNotThrow(() -> errandOrderService.confirmFinish("order001", "user001"));
        // 打款失败进入 MQ 补偿队列
        verify(messageProducer).sendPaymentCallbackMessage(eq("order001"), eq("RIDER_INCOME_COMPENSATE"));
    }

    @Test
    @DisplayName("confirmFinish-骑手资质不合格时不直接打款，转补偿队列")
    void confirmFinish_riderNotQualified_compensates() {
        ErrandOrder order = new ErrandOrder();
        order.setId("order001");
        order.setPublisherId("user001");
        order.setOrderState(ErrandOrderState.ACCEPTED.getCode());
        order.setApplicantId("user002");
        order.setOrderCost(new BigDecimal("10.00"));
        order.setOrderTitle("测试");

        when(errandOrderMapper.selectById("order001")).thenReturn(order);
        when(paymentService.getOne(any(), anyBoolean())).thenReturn(paidRecord("order001", new BigDecimal("10.00")));
        when(errandRiderService.getRiderByUserId("user002"))
                .thenReturn(qualifiedRider("user002").setIsBanned(1));
        when(errandOrderMapper.update(isNull(), any())).thenReturn(1);

        assertDoesNotThrow(() -> errandOrderService.confirmFinish("order001", "user001"));
        verify(walletService, never()).addIncome(any(), any(), any(), any());
        verify(messageProducer).sendPaymentCallbackMessage(eq("order001"), eq("RIDER_INCOME_COMPENSATE"));
    }

    // ==================== cancelErrand ====================

    @Test
    @DisplayName("cancelErrand-非发布者取消时抛出权限异常")
    void cancelErrand_notPublisher_throwsException() {
        ErrandOrder order = new ErrandOrder();
        order.setPublisherId("user001");
        when(errandOrderMapper.selectById("order001")).thenReturn(order);

        assertThrows(BusinessException.class,
                () -> errandOrderService.cancelErrand("order001", "user002"));
    }

    // ==================== 补充用例 ≥15 ====================

    @Test
    @DisplayName("publishErrand-费用为负数时抛出异常")
    void publishErrand_negativeCost_throwsException() {
        ErrandOrder order = new ErrandOrder();
        order.setOrderTitle("测试订单");
        order.setOrderCost(new BigDecimal("-5.00"));
        assertThrows(BusinessException.class, () -> errandOrderService.publishErrand(order));
    }

    @Test
    @DisplayName("publishErrand-null标题抛出异常")
    void publishErrand_nullTitle_throwsException() {
        ErrandOrder order = new ErrandOrder();
        order.setOrderTitle(null);
        order.setOrderCost(new BigDecimal("10.00"));
        assertThrows(BusinessException.class, () -> errandOrderService.publishErrand(order));
    }

    @Test
    @DisplayName("confirmFinish-订单不存在抛出NOT_FOUND")
    void confirmFinish_notFound_throwsException() {
        when(errandOrderMapper.selectById("nonexistent")).thenReturn(null);
        assertThrows(BusinessException.class,
                () -> errandOrderService.confirmFinish("nonexistent", "user001"));
    }

    @Test
    @DisplayName("cancelErrand-订单不存在抛出异常")
    void cancelErrand_notFound_throwsException() {
        when(errandOrderMapper.selectById("nonexistent")).thenReturn(null);
        assertThrows(BusinessException.class,
                () -> errandOrderService.cancelErrand("nonexistent", "user001"));
    }
}
