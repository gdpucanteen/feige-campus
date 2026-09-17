package com.feige.service.domain.user.task;

import com.feige.service.domain.user.service.UserService;
import com.feige.service.domain.user.service.VipService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * user 域定时任务
 *
 * BUG-2修复: VIP 过期状态原先没有任何调度触发（expireVipIfNeeded 仅测试引用），
 * 过期 VIP 行 state 永远停留 1，与 activateVip 的 NOT EXISTS(state=1) CAS 互相卡死，
 * 用户付费后永久无法再次激活。此处每 10 分钟全量扫描兜底。
 *
 * BUG-3修复: 注销冷静期 processPendingDeletions 原先无任何调用方，
 * 注销用户永远停留在 state=3 冷静期，内容匿名化与最终注销永远不会完成。
 * 此处每小时处理一次到期（15 天）的冷静期用户。
 *
 * 分布式锁: 复用项目 ShedLockConfig（Redis LockProvider），
 * 多实例部署时同一任务同一时刻只有一个实例执行。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class UserScheduledTasks {

    private final VipService vipService;
    private final UserService userService;

    /** 每 10 分钟扫描一次过期 VIP（CAS: state=1 AND expireTime < now → 2），幂等可重入 */
    @Scheduled(fixedDelay = 600_000, initialDelay = 60_000)
    @SchedulerLock(name = "expireAllExpiredVips", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
    public void expireAllExpiredVips() {
        try {
            int expired = vipService.expireAllExpiredVips();
            if (expired > 0) {
                log.info("VIP过期定时任务: 共更新 {} 条过期会员记录", expired);
            }
        } catch (Exception e) {
            log.error("VIP过期定时任务执行失败", e);
        }
    }

    /** 每小时处理一次冷静期（15天）到期的注销申请: userState 3 → 4 */
    @Scheduled(fixedDelay = 3_600_000, initialDelay = 120_000)
    @SchedulerLock(name = "processPendingDeletions", lockAtMostFor = "PT55M", lockAtLeastFor = "PT5M")
    public void processPendingDeletions() {
        try {
            int processed = userService.processPendingDeletions();
            if (processed > 0) {
                log.info("注销冷静期定时任务: 共处理 {} 个到期用户", processed);
            }
        } catch (Exception e) {
            log.error("注销冷静期定时任务执行失败", e);
        }
    }
}
