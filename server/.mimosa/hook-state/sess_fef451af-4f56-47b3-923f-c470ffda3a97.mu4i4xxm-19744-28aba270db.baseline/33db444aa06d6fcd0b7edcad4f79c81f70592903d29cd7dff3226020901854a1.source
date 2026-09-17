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
 * 覆盖 3 个 @Scheduled 资金任务的:
 *  1. 服务层委托调用（补偿重放 / 跑腿履约对账 / 超时关单）
 *  2. 异常不逃逸（任务失败不得中断调度线程）
 *  3. ShedLock 锁名注册契约（多实例部署互斥依赖锁名稳定）
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("资金定时任务 — 补偿重放/履约对账/超时关单")
class PaymentScheduledTasksTest {

    @Mock private PaymentService paymentService;

    private PaymentScheduledTasks tasks;

    @BeforeEach
    void setUp() {
        tasks = new PaymentScheduledTasks(paymentService);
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
    @DisplayName("ShedLock 契约 — 3 个任务锁名与 @Scheduled 调度配置稳定")
    void schedulerLockContract_isStable() throws Exception {
        assertLockAndScheduled("retryCompensations", "paymentRetryCompensations");
        assertLockAndScheduled("reconcileErrandFulfillment", "paymentErrandReconcile");
        assertLockAndScheduled("closeExpiredPendingPayments", "paymentCloseExpired");
    }

    private void assertLockAndScheduled(String methodName, String expectedLockName) throws Exception {
        Method method = PaymentScheduledTasks.class.getMethod(methodName);
        assertNotNull(method.getAnnotation(Scheduled.class), methodName + " 必须保留 @Scheduled 调度注解");
        SchedulerLock lock = method.getAnnotation(SchedulerLock.class);
        assertNotNull(lock, methodName + " 必须保留 @SchedulerLock 分布式锁注解");
        assertEquals(expectedLockName, lock.name(), "锁名变更会导致多实例同任务并发执行");
    }
}
