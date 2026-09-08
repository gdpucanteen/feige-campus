package com.feige.service.domain.payment.task;

import com.feige.service.domain.payment.service.PaymentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * payment 域定时任务
 *
 * BUG-7修复: 资金补偿队列原先"只进不出"——RECHARGE 入账失败、ADMIRE 结算失败、
 * 提现退回失败、二手放款失败均写入 bbs_payment_compensation(status=0)，
 * 但全仓没有任何调度器/接口调用 {@link PaymentService#retryCompensations()}，
 * markCompensated/incrementRetryCount 全部为死代码。触发一次充值入账异常即掉单:
 * 用户已扣款(订单 PAID)但钱包永不到账。此处每 5 分钟重放一次待补偿记录兜底。
 *
 * 分布式锁: 复用项目 ShedLockConfig（Redis LockProvider，参考 domain/user/task/UserScheduledTasks），
 * 多实例部署时同一任务同一时刻只有一个实例执行。
 * 重放本身幂等: markCompensated 带 status=0 CAS，入账由各业务侧保证不重复扣加。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentScheduledTasks {

    private final PaymentService paymentService;

    /** 每 5 分钟重放一次待补偿记录（status=0, 单批最多 50 条, 超过 10 次失败标记永久失败） */
    @Scheduled(fixedDelay = 300_000, initialDelay = 90_000)
    @SchedulerLock(name = "paymentRetryCompensations", lockAtMostFor = "PT5M", lockAtLeastFor = "PT1M")
    public void retryCompensations() {
        try {
            paymentService.retryCompensations();
        } catch (Exception e) {
            log.error("资金补偿重试定时任务执行失败", e);
        }
    }
}
