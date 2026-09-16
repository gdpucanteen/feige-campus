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
 *  - 提现转账 / 担保打款两类"业务状态已推进但资金动作未发生"窗口由 D3-08 批次新增的
 *    {@link #reconcileStuckWithdrawals()}（提现单停留 REFUNDING 超 30 分钟）与
 *    {@link #reconcileEscrowUnsettled()}（二手已成交 escrow=0 超 7 天未推进）覆盖 —
 *    二者为纯告警型对账（log.error 需人工核对），不自动操作资金；
 *  - 不覆盖(已知缺口): 骑手入账 afterCommit 崩溃（跑腿单 FINISHED 但骑手收入流水未发生）仍无专项
 *    比对任务，依赖 RIDER_INCOME 补偿/死信链路重放，需后续补充入账比对。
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
    // P0-1: 二手资金定时任务依赖
    private final com.feige.service.domain.trade.service.SecondhandService secondhandService;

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

    /**
     * D3-08(a): 每 15 分钟对账一次提现 REFUNDING 超时 — 提现操作超 30 分钟仍停留 REFUNDING(3)
     * 的提现单逐条 log.error 告警需人工核对（微信终态回调丢失 / afterCommit 崩溃）。
     * 保守设计: 纯告警型对账，不回补余额、不改支付单状态、不落补偿表 — 不自动操作资金。
     */
    @Scheduled(fixedDelay = 900_000, initialDelay = 270_000)
    @SchedulerLock(name = "paymentWithdrawRefundingReconcile", lockAtMostFor = "PT15M", lockAtLeastFor = "PT1M")
    public void reconcileStuckWithdrawals() {
        try {
            int alerted = paymentService.reconcileStuckRefundingWithdrawals();
            if (alerted > 0) {
                log.warn("提现 REFUNDING 超时对账定时任务: 本轮告警 {} 笔，需人工核对", alerted);
            }
        } catch (Exception e) {
            log.error("提现 REFUNDING 超时对账定时任务执行失败", e);
        }
    }

    /**
     * D3-08(b): 每 15 分钟对账一次二手担保未入账 — orderState=2(已成交) 且 escrowState=0(托管中)
     * 超 7 天未被推进的订单逐条 log.error 告警需人工介入（autoConfirmEscrow 管线失效信号）。
     * 保守设计: 纯告警型对账，不自动确认收货、不自动打款 — 不自动操作资金。
     */
    @Scheduled(fixedDelay = 900_000, initialDelay = 330_000)
    @SchedulerLock(name = "paymentEscrowUnsettledReconcile", lockAtMostFor = "PT15M", lockAtLeastFor = "PT1M")
    public void reconcileEscrowUnsettled() {
        try {
            int alerted = paymentService.reconcileEscrowUnsettledOrders();
            if (alerted > 0) {
                log.warn("二手担保未入账对账定时任务: 本轮告警 {} 笔，需人工介入", alerted);
            }
        } catch (Exception e) {
            log.error("二手担保未入账对账定时任务执行失败", e);
        }
    }

    // ==================== P0-1/P2-9.3: 二手资金定时任务正式挂载 ====================
    // 此前 autoConfirmEscrow/autoApproveRefund 三个 Service 方法写好但无任何调度器调用
    // （前端 7天/3天倒计时文案在跑，后端不执行）—— 本节补齐引信。 ShedLock 复用项目配置。

    /** P0-1a: 每 30 分钟扫描一次 — 7 天未确认收货的担保订单自动放款给卖家 */
    @Scheduled(fixedDelay = 1_800_000, initialDelay = 400_000)
    @SchedulerLock(name = "secondhandAutoConfirmEscrow", lockAtMostFor = "PT15M", lockAtLeastFor = "PT1M")
    public void secondhandAutoConfirmEscrow() {
        try {
            int confirmed = secondhandService.autoConfirmEscrow();
            if (confirmed > 0) {
                log.info("二手担保自动放款定时任务: 本轮自动确认 {} 笔", confirmed);
            }
        } catch (Exception e) {
            log.error("二手担保自动放款定时任务执行失败", e);
        }
    }

    /** P0-1b: 每 30 分钟扫描一次 — 退款申请 3 天未处理的自动原路退款 */
    @Scheduled(fixedDelay = 1_800_000, initialDelay = 460_000)
    @SchedulerLock(name = "secondhandAutoApproveRefund", lockAtMostFor = "PT15M", lockAtLeastFor = "PT1M")
    public void secondhandAutoApproveRefund() {
        try {
            int refunded = secondhandService.autoApproveRefund();
            if (refunded > 0) {
                log.info("二手退款超时自动同意定时任务: 本轮自动退款 {} 笔", refunded);
            }
        } catch (Exception e) {
            log.error("二手退款超时自动同意定时任务执行失败", e);
        }
    }

    /** P2-9.3: 每 30 分钟扫描一次 — 买家付款 72h 卖家未发货自动原路退款并扣卖家信用分 */
    @Scheduled(fixedDelay = 1_800_000, initialDelay = 520_000)
    @SchedulerLock(name = "secondhandAutoRefundUnshipped", lockAtMostFor = "PT15M", lockAtLeastFor = "PT1M")
    public void secondhandAutoRefundUnshipped() {
        try {
            int refunded = secondhandService.autoRefundUnshippedOrders();
            if (refunded > 0) {
                log.info("二手发货超时自动退款定时任务: 本轮自动退款 {} 笔", refunded);
            }
        } catch (Exception e) {
            log.error("二手发货超时自动退款定时任务执行失败", e);
        }
    }
}
