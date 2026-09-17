package com.feige.service.domain.user.task;

import com.feige.service.domain.user.service.UserService;
import com.feige.service.domain.user.service.VipService;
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
 * UserScheduledTasks 定时任务入口直接测试（DIM 测试质量审计 A1-2: 此前零覆盖）
 *
 * 覆盖 2 个 @Scheduled 任务的:
 *  1. 服务层委托调用（VIP 过期 / 注销冷静期处理 — 后者为合规敏感链路）
 *  2. 异常不逃逸（任务失败不得中断调度线程）
 *  3. ShedLock 锁名注册契约
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("用户域定时任务 — VIP 过期/注销冷静期")
class UserScheduledTasksTest {

    @Mock private VipService vipService;
    @Mock private UserService userService;

    private UserScheduledTasks tasks;

    @BeforeEach
    void setUp() {
        tasks = new UserScheduledTasks(vipService, userService);
    }

    @Test
    @DisplayName("expireAllExpiredVips — 委托 vipService.expireAllExpiredVips（BUG-2 兜底）")
    void expireAllExpiredVips_delegates() {
        when(vipService.expireAllExpiredVips()).thenReturn(5);
        assertDoesNotThrow(() -> tasks.expireAllExpiredVips());
        verify(vipService).expireAllExpiredVips();
        verifyNoInteractions(userService);
    }

    @Test
    @DisplayName("expireAllExpiredVips — 0 条与异常路径均不逃逸")
    void expireAllExpiredVips_zeroAndException() {
        when(vipService.expireAllExpiredVips()).thenReturn(0);
        assertDoesNotThrow(() -> tasks.expireAllExpiredVips());
        when(vipService.expireAllExpiredVips()).thenThrow(new RuntimeException("db down"));
        assertDoesNotThrow(() -> tasks.expireAllExpiredVips());
        verify(vipService, times(2)).expireAllExpiredVips();
    }

    @Test
    @DisplayName("processPendingDeletions — 委托 userService.processPendingDeletions（BUG-3: 注销冷静期）")
    void processPendingDeletions_delegates() {
        when(userService.processPendingDeletions()).thenReturn(1);
        assertDoesNotThrow(() -> tasks.processPendingDeletions());
        verify(userService).processPendingDeletions();
        verifyNoInteractions(vipService);
    }

    @Test
    @DisplayName("processPendingDeletions — 服务层异常不逃逸（合规链路不可中断调度）")
    void processPendingDeletions_swallowsException() {
        when(userService.processPendingDeletions()).thenThrow(new IllegalStateException("anonymize failed"));
        assertDoesNotThrow(() -> tasks.processPendingDeletions());
        verify(userService).processPendingDeletions();
    }

    @Test
    @DisplayName("ShedLock 契约 — 2 个任务锁名与 @Scheduled 调度配置稳定")
    void schedulerLockContract_isStable() throws Exception {
        assertLockAndScheduled("expireAllExpiredVips", "expireAllExpiredVips");
        assertLockAndScheduled("processPendingDeletions", "processPendingDeletions");
    }

    private void assertLockAndScheduled(String methodName, String expectedLockName) throws Exception {
        Method method = UserScheduledTasks.class.getMethod(methodName);
        assertNotNull(method.getAnnotation(Scheduled.class), methodName + " 必须保留 @Scheduled 调度注解");
        SchedulerLock lock = method.getAnnotation(SchedulerLock.class);
        assertNotNull(lock, methodName + " 必须保留 @SchedulerLock 分布式锁注解");
        assertEquals(expectedLockName, lock.name(), "锁名变更会导致多实例同任务并发执行");
    }
}
