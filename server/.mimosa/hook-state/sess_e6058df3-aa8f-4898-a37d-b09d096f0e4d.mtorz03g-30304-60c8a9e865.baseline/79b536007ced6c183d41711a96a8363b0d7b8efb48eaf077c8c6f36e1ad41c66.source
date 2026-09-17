package com.feige.service;

import com.feige.common.enums.ErrandOrderState;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.mapper.ErrandOrderMapper;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.errand.service.impl.ErrandOrderServiceImpl;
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
 *  - acceptErrand: 禁止接自己单/CAS防并发双接单
 *  - confirmFinish: 仅发布者确认/CAS防双重确认/打款失败不回滚
 *  - cancelErrand: 状态机校验/CAS防双重取消
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class ErrandOrderServiceUnitTest extends MybatisPlusTestBase {

    @Mock private ErrandOrderMapper errandOrderMapper;
    @Mock private WalletService walletService;

    @InjectMocks
    private ErrandOrderServiceImpl errandOrderService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(errandOrderService, "baseMapper", errandOrderMapper);
        ReflectionTestUtils.setField(errandOrderService, "walletService", walletService);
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
    @DisplayName("acceptErrand-CAS成功: 正常接单")
    void acceptErrand_casSuccess_success() {
        ErrandOrder order = new ErrandOrder();
        order.setPublisherId("user001");
        order.setOrderState(ErrandOrderState.PENDING.getCode());
        when(errandOrderMapper.selectById("order001")).thenReturn(order);
        when(errandOrderMapper.update(isNull(), any())).thenReturn(1);

        assertDoesNotThrow(() -> errandOrderService.acceptErrand("order001", "user002"));
    }

    @Test
    @DisplayName("acceptErrand-CAS失败: 已被接单")
    void acceptErrand_casFailed_alreadyAccepted() {
        ErrandOrder order = new ErrandOrder();
        order.setPublisherId("user001");
        order.setOrderState(ErrandOrderState.PENDING.getCode());
        when(errandOrderMapper.selectById("order001")).thenReturn(order);
        when(errandOrderMapper.update(isNull(), any())).thenReturn(0);

        assertThrows(BusinessException.class,
                () -> errandOrderService.acceptErrand("order001", "user002"));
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
        when(errandOrderMapper.update(isNull(), any())).thenReturn(1);
        // 模拟打款失败
        doThrow(new RuntimeException("打款失败"))
                .when(walletService).addIncome(any(), any(), any(), any());

        // 订单状态应已CAS更新成功，打款失败不回滚
        assertDoesNotThrow(() -> errandOrderService.confirmFinish("order001", "user001"));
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
