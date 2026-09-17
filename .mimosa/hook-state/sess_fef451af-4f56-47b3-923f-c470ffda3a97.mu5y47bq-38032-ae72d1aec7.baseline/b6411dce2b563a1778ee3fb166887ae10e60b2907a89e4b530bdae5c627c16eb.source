package com.feige.service.domain.social.task;

import com.feige.service.domain.social.service.LotteryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * social 域定时任务 — 抽奖自动开奖（V41，对标 pm-social-errand.md P1-10）
 *
 * 背景: 此前开奖仅创建者手动触发（POST /v1/lottery/draw），创建者忘记开奖时
 *       抽奖永久停留"进行中"（pm-social-errand.md 1.5 "开奖仅创建者手动触发，
 *       无自动到点开奖"）。此处每分钟扫描一次"参与截止时间(deadline)已到且
 *       未开奖(state=0)"的抽奖自动执行开奖。
 *
 * 边界语义（与手动开奖一致）:
 *  - 参与人数不足: doDrawLottery 内回退 state=0 并跳过（保留创建者手动开奖/取消入口），
 *    下轮扫描会重试，日志 INFO 不告警；
 *  - 未设置 deadline 的抽奖无触发时间，仅支持手动开奖；
 *  - 重复开奖幂等: CAS 抢锁 state=0→1，多实例/多轮扫描不会重复开奖。
 *
 * 分布式锁: 复用项目 ShedLockConfig（Redis LockProvider，参考 PaymentScheduledTasks），
 * 多实例部署时同一任务同一时刻只有一个实例执行。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LotteryScheduledTasks {

    private final LotteryService lotteryService;

    /** 每分钟扫描一次到期未开奖的抽奖（单批最多 100 条，见 LotteryServiceImpl.AUTO_DRAW_BATCH_LIMIT） */
    @Scheduled(fixedDelay = 60_000, initialDelay = 90_000)
    @SchedulerLock(name = "lotteryAutoDrawDue", lockAtMostFor = "PT2M", lockAtLeastFor = "PT10S")
    public void autoDrawDueLotteries() {
        try {
            int drawn = lotteryService.autoDrawDueLotteries();
            if (drawn > 0) {
                log.info("抽奖自动开奖定时任务: 本轮自动开奖 {} 个抽奖", drawn);
            }
        } catch (Exception e) {
            log.error("抽奖自动开奖定时任务执行失败", e);
        }
    }
}
