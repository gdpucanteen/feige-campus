package com.feige.v2.bootstrap.event;

import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.port.SettlementCommandPort;
import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.SettlementGateway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 结算命令 worker：轮询 {@code commerce_settlement_command} 的 PENDING 行，
 * 经资金域 {@link SettlementGateway} 真实出账，再把回执交回交易域推进订单状态。
 *
 * <p>在此之前命令队列只有写入方——放款/退款命令永远 PENDING，订单到不了 SETTLED/REFUNDED，
 * 担保资金就此卡死在平台户（集成测试以"缺陷现场留档"记录过这一断链）。
 *
 * <p>编排纪律（真正的规则都在两侧领域内）：
 * <ul>
 *   <li><b>先出账、后终态</b>：{@code settle} 幂等（{@code businessEventId} 唯一索引，重放得
 *       DUPLICATE），因此"settle 成功 → markApplied"之间的崩溃可以安全重放；反过来先 mark
 *       后 settle 的崩溃会把命令永久丢失；</li>
 *   <li><b>回执路由</b>：ESCROW_RELEASE → 交易域结算回执（成功置 SETTLED，拒绝退回
 *       SETTLEMENT_FAILED 可重试态）；ESCROW_REFUND → 交易域退款回执（工单号从幂等键
 *       {@code <orderId>:ESCROW_REFUND:<ticketId>} 尾段解析）；RIDER_* → 跑腿侧回执；</li>
 *   <li><b>拒绝语义</b>：可判定拒绝（余额不足等）→ 队列行 REJECTED + 订单退回可重试态，
 *       由 SETTLEMENT_SUBMIT 超时任务按同一幂等键自然重投；退款命令的拒绝保持订单
 *       REFUND_REQUESTED，并由跑腿/二手应用层各记拒绝事实——P1-5 起该超时扫描也覆盖中止单的
 *       在途退款，所以退款不再只能等人工：下一轮扫描会按同一幂等键重新入队（队列对 REJECTED
 *       行做条件复位、给全新预算），管理员以同一工单号 FORCE_REFUND 退回纯人工兜底
 *       （见 V26 头注）；</li>
 *   <li><b>单命令失败不阻塞整批</b>：异常降级为 ERROR 日志并归还租约（attempts 已在领取时
 *       累计），预算未耗尽下轮重试、耗尽转 REJECTED 等重投（完成单放款/中止单退款由
 *       SETTLEMENT_SUBMIT 自动驱动，其余情形仍靠人工）；持续失败的命令由资金域
 *       幂等吸收，不会产生第二笔资金事实；多副本按租约互斥，不再重复执行同一批行。</li>
 * </ul>
 */
public final class CommerceSettlementWorker {

    private static final Logger log = LoggerFactory.getLogger(CommerceSettlementWorker.class);

    private static final String SECONDHAND_AGGREGATE = "secondhand_order";
    private static final String ERRAND_AGGREGATE = "errand_order";
    private static final String REFUND_TICKET_SEPARATOR = ":ESCROW_REFUND:";

    private final SettlementCommandPort commands;
    private final SettlementGateway gateway;
    private final SecondhandSettlementReceipts secondhand;
    private final ErrandSettlementReceipts errands;
    private final String workerId;
    private final int batchSize;

    /** 二手侧回执入口的结构子集（签名与 {@code TradeApplicationService} 一致）。 */
    public interface SecondhandSettlementReceipts {

        SecondhandOrder recordSettlementResult(TradeApplicationService.SettlementReceipt receipt);

        SecondhandOrder confirmRefund(TradeApplicationService.RefundReceipt receipt);

        /** V177：退款被拒回执（卖家钱包付不出时记账，别的付款方拒绝不记）。 */
        SecondhandOrder refundRejected(TradeApplicationService.RefundRejection rejection);

        static SecondhandSettlementReceipts of(TradeApplicationService service) {
            Objects.requireNonNull(service, "service");
            return new SecondhandSettlementReceipts() {
                @Override
                public SecondhandOrder recordSettlementResult(TradeApplicationService.SettlementReceipt receipt) {
                    return service.recordSettlementResult(receipt);
                }

                @Override
                public SecondhandOrder confirmRefund(TradeApplicationService.RefundReceipt receipt) {
                    return service.confirmRefund(receipt);
                }

                @Override
                public SecondhandOrder refundRejected(TradeApplicationService.RefundRejection rejection) {
                    return service.refundRejected(rejection);
                }
            };
        }
    }

    /** 跑腿侧回执入口的结构子集（签名与 {@code ErrandApplicationService} 一致）。 */
    public interface ErrandSettlementReceipts {

        ErrandOrder recordSettlementResult(ErrandApplicationService.SettlementReceipt receipt);

        ErrandOrder confirmRefund(ErrandApplicationService.RefundReceipt receipt);

        ErrandOrder refundRejected(ErrandApplicationService.RefundRejection rejection);

        static ErrandSettlementReceipts of(ErrandApplicationService service) {
            Objects.requireNonNull(service, "service");
            return new ErrandSettlementReceipts() {
                @Override
                public ErrandOrder recordSettlementResult(ErrandApplicationService.SettlementReceipt receipt) {
                    return service.recordSettlementResult(receipt);
                }

                @Override
                public ErrandOrder confirmRefund(ErrandApplicationService.RefundReceipt receipt) {
                    return service.confirmRefund(receipt);
                }

                @Override
                public ErrandOrder refundRejected(ErrandApplicationService.RefundRejection rejection) {
                    return service.refundRejected(rejection);
                }
            };
        }
    }

    public CommerceSettlementWorker(SettlementCommandPort commands, SettlementGateway gateway,
                                    SecondhandSettlementReceipts secondhand, ErrandSettlementReceipts errands,
                                    String workerId, int batchSize) {
        this.commands = Objects.requireNonNull(commands, "commands");
        this.gateway = Objects.requireNonNull(gateway, "gateway");
        this.secondhand = Objects.requireNonNull(secondhand, "secondhand");
        this.errands = Objects.requireNonNull(errands, "errands");
        if (workerId == null || workerId.isBlank()) {
            throw new IllegalArgumentException("结算 worker 必须有逐副本互异的 worker-id（租约署名）");
        }
        this.workerId = workerId;
        if (batchSize < 1) {
            throw new IllegalArgumentException("结算 worker batch-size 必须 >= 1");
        }
        this.batchSize = batchSize;
    }

    /** 单轮批量（{@code feige.v2.commerce.settlement.batch-size}），日志与排障用。 */
    public int batchSize() {
        return batchSize;
    }

    /** 轮询并处理一批 PENDING 命令（租约互斥领取，fullaudit-20261006 D-FA-033）。 */
    @Scheduled(fixedDelayString = "${feige.v2.commerce.settlement.poll-interval:2s}")
    public void dispatchPending() {
        List<SettlementCommand> batch = commands.claimPending(workerId, batchSize);
        for (SettlementCommand command : batch) {
            try {
                process(command);
            } catch (RuntimeException ex) {
                // 失败归还租约（attempts 已在领取时累计）：预算未耗尽清租约待下轮；
                // 耗尽转 REJECTED——submit 对 REJECTED 行的条件复位是重投通道，
                // 完成单放款 / 中止单退款由 SETTLEMENT_SUBMIT 扫描自动驱动之。
                boolean requeued;
                try {
                    requeued = commands.releaseClaim(workerId, command.businessEventId());
                } catch (RuntimeException releaseFailure) {
                    // 归还失败只影响重试节奏（租约到期后仍可被重新领取），不得掩盖原始失败。
                    log.error("结算命令归还租约失败 businessEventId={}", command.businessEventId(), releaseFailure);
                    requeued = true;
                }
                if (requeued) {
                    log.error("结算命令处理失败，已归还租约等待下轮重投 businessEventId={}",
                            command.businessEventId(), ex);
                } else {
                    log.error("结算命令重试预算耗尽，转 REJECTED 等重投 businessEventId={}",
                            command.businessEventId(), ex);
                }
            }
        }
    }

    private void process(SettlementCommand command) {
        SettlementGateway.SettlementReceipt receipt = gateway.settle(command);
        boolean fundsMoved = receipt.status() != SettlementGateway.Status.REJECTED;
        boolean marked = routeReceiptThenMark(command, receipt, fundsMoved);
        if (!marked) {
            log.warn("结算命令终态已被并发处理（回执已在标记前送达），跳过标记 businessEventId={} status={}",
                    command.businessEventId(), receipt.status());
        }
        if (!fundsMoved) {
            log.error("结算命令被资金侧可判定拒绝 businessEventId={} kind={} amount={}",
                    command.businessEventId(), command.kind(), command.amount());
        }
    }

    /**
     * 先路由回执、后落命令终态（D-B26-002）。旧顺序是先 markApplied/markRejected 再路由：
     * 崩在两者之间时命令已 APPLIED——{@code claimPending} 不再领取、重投的 SUBMIT 被
     * DUPLICATE 吸收，回执永久丢失，订单停在待结算且无任何自愈通道。
     *
     * <p>新顺序的崩溃窗口全部可收敛：
     * <ul>
     *   <li>路由前崩溃 → 命令仍 PENDING，重投重跑（settle 幂等重放）；</li>
     *   <li>路由后、标记前崩溃 → 命令仍 PENDING，重投后路由重放——回执对订单已终态的
     *       重放是幂等吸收（{@code SETTLEMENT_ALREADY_DONE}；退款回执天然幂等），随后标记收敛；</li>
     *   <li>标记被并发 worker 抢先 → 回执已在本轮路由过，跳过标记即可。</li>
     * </ul>
     */
    private boolean routeReceiptThenMark(SettlementCommand command, SettlementGateway.SettlementReceipt receipt,
                                         boolean fundsMoved) {
        try {
            switch (command.kind()) {
                // 佣金腿与放款腿都路由真实资金回执；交易域用持久分腿事实决定何时整体完成。
                case ESCROW_RELEASE, SECONDHAND_PLATFORM_FEE -> secondhand.recordSettlementResult(
                        new TradeApplicationService.SettlementReceipt(
                                command.tenantId(), command.aggregateId(), command.businessEventId(), fundsMoved,
                                reason(receipt), command.traceId(), command.amount(), command.payeeAccountId()));
                case ESCROW_REFUND -> confirmRefund(command, fundsMoved, reason(receipt));
                case RIDER_EARNING -> errands.recordSettlementResult(
                        new ErrandApplicationService.SettlementReceipt(command.tenantId(), command.aggregateId(),
                                command.businessEventId(), fundsMoved, reason(receipt), command.traceId()));
                // 违约扣回与订单结算轴无关（骑手收益/退款各自独立）：成功只记事实，
                // 失败由 submit 侧审计 + 队列 REJECTED 留痕，不能用 earning 的收据键去推订单态。
                case RIDER_DEBIT -> {
                    if (!fundsMoved) {
                        log.error("骑手违约扣回被资金侧拒绝 businessEventId={} reason={}",
                                command.businessEventId(), reason(receipt));
                    }
                }
                default -> log.error("结算命令类型不属于交易域出口，落队列出站白名单的分支缺失 kind={} businessEventId={}",
                        command.kind(), command.businessEventId());
            }
        } catch (V2Exception replayed) {
            // 订单已终态 = 同一 businessEventId 的回执在更早一次执行里已成功送达
            //（本执行是崩溃窗口后的重投重放）：按已送达吸收，让命令标记继续收敛。
            // 其余错误（瞬时故障、并发版本冲突）原样上抛，命令保持 PENDING 等下轮重投。
            if (replayed.errorCode() != ErrorCode.SETTLEMENT_ALREADY_DONE
                    && replayed.errorCode() != ErrorCode.EVENT_ALREADY_CONSUMED) {
                throw replayed;
            }
            log.info("结算回执为重放（订单已终态），按已送达吸收 businessEventId={} kind={}",
                    command.businessEventId(), command.kind());
        }
        return fundsMoved
                ? commands.markApplied(command.businessEventId())
                : commands.markRejected(command.businessEventId(), "settlement-" + receipt.status().name());
    }

    /** 退款回执：工单号嵌在幂等键尾段（<orderId>:ESCROW_REFUND:<ticketId>），按聚合类型路由。 */
    private void confirmRefund(SettlementCommand command, boolean fundsMoved, String rejectionReason) {
        if (!fundsMoved) {
            // 订单保持 REFUND_REQUESTED 与在途工单：重投由 SETTLEMENT_SUBMIT 扫描自动驱动
            // （submit 对 REJECTED 行条件复位重排），人工兜底是管理员以同一工单号 FORCE_REFUND；
            // 这里不得把回执谎报成退款失败终态——那会让订单与队列事实互相矛盾。
            //
            // V177：二手侧被拒不等于"什么都不用做"。如果这笔退款的付款方是卖家自己的收款钱包
            //（货款早已放给他、他提走钱了），这就是一笔"卖家欠买家"的债：记进台账，
            // 提现/发布两处闸门立刻生效，等他有新进账时这条命令仍按同一幂等键重投成交。
            // 跑腿侧只记拒绝事实，不改退款状态；骑手收益与差价另走补偿工单。
            if (ERRAND_AGGREGATE.equals(command.aggregateType())) {
                errands.refundRejected(new ErrandApplicationService.RefundRejection(command.tenantId(),
                        command.aggregateId(), refundTicketOf(command), command.businessEventId(),
                        rejectionReason, command.traceId()));
            } else if (SECONDHAND_AGGREGATE.equals(command.aggregateType())) {
                secondhand.refundRejected(new TradeApplicationService.RefundRejection(command.tenantId(),
                        command.aggregateId(), command.payerAccountId(), command.amount(),
                        refundTicketOrNull(command), rejectionReason, command.traceId()));
            }
            return;
        }
        PublicId ticketId = refundTicketOf(command);
        if (command.aggregateType().equals(ERRAND_AGGREGATE)) {
            errands.confirmRefund(new ErrandApplicationService.RefundReceipt(command.tenantId(),
                    command.aggregateId(), ticketId, command.amount(), command.businessEventId(),
                    command.traceId()));
            return;
        }
        secondhand.confirmRefund(new TradeApplicationService.RefundReceipt(command.tenantId(),
                command.aggregateId(), ticketId, command.amount(), command.businessEventId(), command.traceId()));
    }

    private static PublicId refundTicketOf(SettlementCommand command) {
        String businessEventId = command.businessEventId();
        int separator = businessEventId.lastIndexOf(REFUND_TICKET_SEPARATOR);
        if (separator < 0) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of(
                    "退款命令幂等键不含工单号: " + businessEventId);
        }
        return PublicId.parse(businessEventId.substring(separator + REFUND_TICKET_SEPARATOR.length()));
    }

    /** 被拒分支要在台账里记"这笔记账对应哪张工单"；键尾不是合法工单号时记 null，不让坏键拖垮回执循环。 */
    private static PublicId refundTicketOrNull(SettlementCommand command) {
        String businessEventId = command.businessEventId();
        int separator = businessEventId.lastIndexOf(REFUND_TICKET_SEPARATOR);
        if (separator < 0) {
            return null;
        }
        try {
            return PublicId.parse(businessEventId.substring(separator + REFUND_TICKET_SEPARATOR.length()));
        } catch (RuntimeException malformed) {
            return null;
        }
    }

    private static String reason(SettlementGateway.SettlementReceipt receipt) {
        return "settlement-" + receipt.status().name();
    }
}
