package com.feige.service.domain.social.task;

import com.feige.service.domain.social.service.SignUpService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * social 域定时任务 — 报名活动自动关闭（DIMC-05，dim-consistency E-2）
 *
 * 背景: 此前 SignUpActivity.state 仅创建时置 0（报名中），全系统无任何关闭/结束写点，
 *       deadline 只挡新报名不挡列表曝光，活动"开始即永生"（组局有 autoEndExpiredParties、
 *       抽奖有自动开奖，唯独报名活动缺终态兜底）。此处每 5 分钟扫描一次
 *       "报名截止时间(deadline)已过且仍在报名中(state=0)"的活动，CAS 批量置已结束(state=1)。
 *
 * 边界语义（见 SignUpServiceImpl.autoCloseExpiredActivities）:
 *  - 未设置 deadline 的活动无触发时间，仅支持组织者/管理员手动关闭；
 *  - 重复扫描幂等: CAS 仅关闭仍处 state=0 且 deadline 仍已过期的行，多实例/多轮不重复置态。
 *
 * 分布式锁: 复用项目 ShedLockConfig（Redis LockProvider，参考 LotteryScheduledTasks），
 * 多实例部署时同一任务同一时刻只有一个实例执行。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SignUpScheduledTasks {

    private final SignUpService signUpService;

    /** 每 5 分钟扫描一次到期未关闭的报名活动（单批最多 100 条，见 SignUpServiceImpl.AUTO_CLOSE_BATCH_LIMIT） */
    @Scheduled(fixedDelay = 300_000, initialDelay = 150_000)
    @SchedulerLock(name = "signUpAutoCloseExpiredActivities", lockAtMostFor = "PT6M", lockAtLeastFor = "PT10S")
    public void autoCloseExpiredActivities() {
        try {
            int closed = signUpService.autoCloseExpiredActivities();
            if (closed > 0) {
                log.info("报名活动自动关闭定时任务: 本轮关闭 {} 个活动", closed);
            }
        } catch (Exception e) {
            log.error("报名活动自动关闭定时任务执行失败", e);
        }
    }
}
