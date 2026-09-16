package com.feige.service.domain.payment.task;

import com.feige.service.domain.payment.service.PaymentService;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.scheduling.annotation.Scheduled;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * PaymentScheduledTasks 定时任务入口直接测试（DIM 测试质量审计 A1-1: 此前零覆盖）
 *
 * 覆盖 5 个 @Scheduled 资金任务的:
 *  1. 服务层委托调用（补偿重放 / 跑腿履约对账 / 超时关单 / 提现 REFUNDING 超时对账 / 二手担保未入账对账）
 *  2. 异常不逃逸（任务失败不得中断调度线程）
 *  3. ShedLock 锁名注册契约（多实例部署互斥依赖锁名稳定）
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("资金定时任务 — 补偿重放/履约对账/超时关单")
class PaymentScheduledTasksTest {

    @Mock private PaymentService paymentService;
    @Mock private com.feige.service.domain.trade.service.SecondhandService secondhandService;

    private PaymentScheduledTasks tasks;

    @BeforeEach
    void setUp() {
        tasks = new PaymentScheduledTasks(paymentService, secondhandService);
    }

    @Test
    @DisplayName("retryCompensations — 委托 paymentService.retryCompensations")
    void retryCompensations_delegates() {
        tasks.retryCompensations();
        verify(paymentService, times(1)).retryCompensations();
        verifyNoMoreInteractions(paymentService);
    }

    @Test
    @DisplayName("retryCompensations — 服务层异常不逃逸（BUG-7: 掉单兜底任务不可中断）")
    void retryCompensations_swallowsException() {
        doThrow(new RuntimeException("db down")).when(paymentService).retryCompensations();
        assertDoesNotThrow(() -> tasks.retryCompensations());
        verify(paymentService).retryCompensations();
    }

    @Test
    @DisplayName("reconcileErrandFulfillment — 委托并接收重放笔数（D3-06(d)）")
    void reconcileErrandFulfillment_delegates() {
        when(paymentService.reconcileErrandFulfillment()).thenReturn(3);
        assertDoesNotThrow(() -> tasks.reconcileErrandFulfillment());
        verify(paymentService).reconcileErrandFulfillment();
    }

    @Test
    @DisplayName("reconcileErrandFulfillment — 0 笔与异常路径均不逃逸")
    void reconcileErrandFulfillment_zeroAndException() {
        when(paymentService.reconcileErrandFulfillment()).thenReturn(0);
        assertDoesNotThrow(() -> tasks.reconcileErrandFulfillment());
        when(paymentService.reconcileErrandFulfillment()).thenThrow(new IllegalStateException("redis down"));
        assertDoesNotThrow(() -> tasks.reconcileErrandFulfillment());
        verify(paymentService, times(2)).reconcileErrandFulfillment();
    }

    @Test
    @DisplayName("closeExpiredPendingPayments — 委托并接收关单笔数（P2-12）")
    void closeExpiredPendingPayments_delegates() {
        when(paymentService.closeExpiredPendingPayments()).thenReturn(2);
        assertDoesNotThrow(() -> tasks.closeExpiredPendingPayments());
        verify(paymentService).closeExpiredPendingPayments();
    }

    @Test
    @DisplayName("closeExpiredPendingPayments — 服务层异常不逃逸")
    void closeExpiredPendingPayments_swallowsException() {
        when(paymentService.closeExpiredPendingPayments()).thenThrow(new RuntimeException("wechat closeOrder failed"));
        assertDoesNotThrow(() -> tasks.closeExpiredPendingPayments());
        verify(paymentService).closeExpiredPendingPayments();
    }

    @Test
    @DisplayName("reconcileStuckWithdrawals — 有匹配: 委托并接收告警笔数（D3-08(a)）")
    void reconcileStuckWithdrawals_withMatches_delegates() {
        when(paymentService.reconcileStuckRefundingWithdrawals()).thenReturn(2);
        assertDoesNotThrow(() -> tasks.reconcileStuckWithdrawals());
        verify(paymentService).reconcileStuckRefundingWithdrawals();
        verifyNoMoreInteractions(paymentService);
    }

    @Test
    @DisplayName("reconcileStuckWithdrawals — 无匹配: 返回 0 不告警、不抛异常")
    void reconcileStuckWithdrawals_noMatches_delegates() {
        when(paymentService.reconcileStuckRefundingWithdrawals()).thenReturn(0);
        assertDoesNotThrow(() -> tasks.reconcileStuckWithdrawals());
        verify(paymentService).reconcileStuckRefundingWithdrawals();
    }

    @Test
    @DisplayName("reconcileStuckWithdrawals — 服务层异常不逃逸（告警型对账不可中断调度线程）")
    void reconcileStuckWithdrawals_swallowsException() {
        when(paymentService.reconcileStuckRefundingWithdrawals()).thenThrow(new RuntimeException("db down"));
        assertDoesNotThrow(() -> tasks.reconcileStuckWithdrawals());
        verify(paymentService).reconcileStuckRefundingWithdrawals();
    }

    @Test
    @DisplayName("reconcileEscrowUnsettled — 有匹配: 委托并接收告警笔数（D3-08(b)）")
    void reconcileEscrowUnsettled_withMatches_delegates() {
        when(paymentService.reconcileEscrowUnsettledOrders()).thenReturn(3);
        assertDoesNotThrow(() -> tasks.reconcileEscrowUnsettled());
        verify(paymentService).reconcileEscrowUnsettledOrders();
        verifyNoMoreInteractions(paymentService);
    }

    @Test
    @DisplayName("reconcileEscrowUnsettled — 无匹配: 返回 0 不告警、不抛异常")
    void reconcileEscrowUnsettled_noMatches_delegates() {
        when(paymentService.reconcileEscrowUnsettledOrders()).thenReturn(0);
        assertDoesNotThrow(() -> tasks.reconcileEscrowUnsettled());
        verify(paymentService).reconcileEscrowUnsettledOrders();
    }

    @Test
    @DisplayName("reconcileEscrowUnsettled — 服务层异常不逃逸（告警型对账不可中断调度线程）")
    void reconcileEscrowUnsettled_swallowsException() {
        when(paymentService.reconcileEscrowUnsettledOrders()).thenThrow(new IllegalStateException("redis down"));
        assertDoesNotThrow(() -> tasks.reconcileEscrowUnsettled());
        verify(paymentService).reconcileEscrowUnsettledOrders();
    }

    @Test
    @DisplayName("ShedLock 契约 — 5 个任务锁名与 @Scheduled 调度配置稳定")
    void schedulerLockContract_isStable() throws Exception {
        assertLockAndScheduled("retryCompensations", "paymentRetryCompensations");
        assertLockAndScheduled("reconcileErrandFulfillment", "paymentErrandReconcile");
        assertLockAndScheduled("closeExpiredPendingPayments", "paymentCloseExpired");
        assertLockAndScheduled("reconcileStuckWithdrawals", "paymentWithdrawRefundingReconcile");
        assertLockAndScheduled("reconcileEscrowUnsettled", "paymentEscrowUnsettledReconcile");
    }

    // ==================== P0-1/P2-9.3: 二手资金定时任务挂载 ====================

    @Test
    @DisplayName("secondhandAutoConfirmEscrow — 委托并接收确认笔数（P0-1a 挂载引信）")
    void secondhandAutoConfirmEscrow_delegates() {
        when(secondhandService.autoConfirmEscrow()).thenReturn(2);
        assertDoesNotThrow(() -> tasks.secondhandAutoConfirmEscrow());
        verify(secondhandService).autoConfirmEscrow();
    }

    @Test
    @DisplayName("secondhandAutoConfirmEscrow — 服务层异常不逃逸")
    void secondhandAutoConfirmEscrow_swallowsException() {
        when(secondhandService.autoConfirmEscrow()).thenThrow(new RuntimeException("db down"));
        assertDoesNotThrow(() -> tasks.secondhandAutoConfirmEscrow());
        verify(secondhandService).autoConfirmEscrow();
    }

    @Test
    @DisplayName("secondhandAutoApproveRefund — 委托并接收退款笔数（P0-1b 挂载引信）")
    void secondhandAutoApproveRefund_delegates() {
        when(secondhandService.autoApproveRefund()).thenReturn(1);
        assertDoesNotThrow(() -> tasks.secondhandAutoApproveRefund());
        verify(secondhandService).autoApproveRefund();
    }

    @Test
    @DisplayName("secondhandAutoApproveRefund — 服务层异常不逃逸")
    void secondhandAutoApproveRefund_swallowsException() {
        when(secondhandService.autoApproveRefund()).thenThrow(new RuntimeException("wechat api down"));
        assertDoesNotThrow(() -> tasks.secondhandAutoApproveRefund());
        verify(secondhandService).autoApproveRefund();
    }

    @Test
    @DisplayName("secondhandAutoRefundUnshipped — 委托并接收退款笔数（P2-9.3 发货超时）")
    void secondhandAutoRefundUnshipped_delegates() {
        when(secondhandService.autoRefundUnshippedOrders()).thenReturn(1);
        assertDoesNotThrow(() -> tasks.secondhandAutoRefundUnshipped());
        verify(secondhandService).autoRefundUnshippedOrders();
    }

    @Test
    @DisplayName("secondhandAutoRefundUnshipped — 服务层异常不逃逸")
    void secondhandAutoRefundUnshipped_swallowsException() {
        when(secondhandService.autoRefundUnshippedOrders()).thenThrow(new RuntimeException("db down"));
        assertDoesNotThrow(() -> tasks.secondhandAutoRefundUnshipped());
        verify(secondhandService).autoRefundUnshippedOrders();
    }

    @Test
    @DisplayName("ShedLock 契约 — 二手三个资金任务锁名注册（多实例互斥）")
    void secondhandSchedulerLockContract_isStable() throws Exception {
        assertLockAndScheduled("secondhandAutoConfirmEscrow", "secondhandAutoConfirmEscrow");
        assertLockAndScheduled("secondhandAutoApproveRefund", "secondhandAutoApproveRefund");
        assertLockAndScheduled("secondhandAutoRefundUnshipped", "secondhandAutoRefundUnshipped");
    }

    private void assertLockAndScheduled(String methodName, String expectedLockName) throws Exception {
        Method method = PaymentScheduledTasks.class.getMethod(methodName);
        assertNotNull(method.getAnnotation(Scheduled.class), methodName + " 必须保留 @Scheduled 调度注解");
        SchedulerLock lock = method.getAnnotation(SchedulerLock.class);
        assertNotNull(lock, methodName + " 必须保留 @SchedulerLock 分布式锁注解");
        assertEquals(expectedLockName, lock.name(), "锁名变更会导致多实例同任务并发执行");
    }
}
