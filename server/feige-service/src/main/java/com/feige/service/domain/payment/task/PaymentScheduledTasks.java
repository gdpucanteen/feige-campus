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
 * D3-06(d)修复: 新增跑腿履约对账任务 — 扫描"PayRecord 已 PAID 但跑腿单仍 PENDING"的订单重放履约。
 * 对账范围说明（对应 D3-08 afterCommit 崩溃掉单窗口）:
 *  - 覆盖: "支付成功但履约未发生" — 回调履约 CAS 失败、履约异常且 MQ 补偿丢失、
 *    JVM 在事务提交后/履约执行前崩溃（afterCommit 回调不保证执行）。
 *    本任务与 retryCompensations(ERRAND_FULFILL 补偿重放) 双兜底，二者共享同一 CAS 推进方法，天然幂等。
 *  - 不覆盖(已知缺口): 提现转账/骑手入账/担保打款这三类 afterCommit 窗口是"业务状态已推进但
 *    资金动作未发生"（提现单停留 REFUNDING、骑手 FINISHED 未入账、escrow=1 未打款），
 *    方向与本任务相反，需后续按 D3-08 建议补充专门的转账结果查询/入账比对任务。
 *
 * P2-12修复: 新增超时关单任务 — 30 分钟仍 PENDING 的支付单经微信 closeOrder 后本地关单，
 * 并释放二手预订/跑腿认领，防止"仅创建支付不付款"零成本锁死在售商品（与回调 CAS 竞态互斥）。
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

    /**
     * D3-06(d): 每 10 分钟对账一次跑腿履约（创建超 5 分钟的 PAID 支付单 → 跑腿单仍 PENDING 则重放）。
     * 幂等: tryAdvanceErrandToPaid 仅允许 PENDING→PAID。
     */
    @Scheduled(fixedDelay = 600_000, initialDelay = 150_000)
    @SchedulerLock(name = "paymentErrandReconcile", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
    public void reconcileErrandFulfillment() {
        try {
            int reconciled = paymentService.reconcileErrandFulfillment();
            if (reconciled > 0) {
                log.warn("跑腿履约对账定时任务: 本轮重放履约 {} 笔", reconciled);
            }
        } catch (Exception e) {
            log.error("跑腿履约对账定时任务执行失败", e);
        }
    }

    /**
     * P2-12: 每 10 分钟关单一次超时未支付支付单（创建超 30 分钟，先微信 closeOrder 再本地 CAS 关单+释放）。
     */
    @Scheduled(fixedDelay = 600_000, initialDelay = 210_000)
    @SchedulerLock(name = "paymentCloseExpired", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
    public void closeExpiredPendingPayments() {
        try {
            int closed = paymentService.closeExpiredPendingPayments();
            if (closed > 0) {
                log.info("支付单超时关单定时任务: 本轮关单 {} 笔", closed);
            }
        } catch (Exception e) {
            log.error("支付单超时关单定时任务执行失败", e);
        }
    }
}
