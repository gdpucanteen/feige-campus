package com.feige.v2.bootstrap.event;

import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.port.SettlementCommandPort;
import com.feige.v2.contracts.money.SettlementCommand;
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
 *       由 SETTLEMENT_SUBMIT 超时任务按同一幂等键自然重投；退款命令的拒绝只落队列
 *       REJECTED 并打 ERROR（订单保持 REFUND_REQUESTED，人工通道是管理员以同一工单号
 *       FORCE_REFUND，见 V26 头注）；</li>
 *   <li><b>单命令失败不阻塞整批</b>：异常降级为 ERROR 日志，行保持 PENDING 下轮重试；
 *       持续失败的命令每轮重放一次由资金域幂等吸收，不会产生第二笔资金事实。</li>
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
    private final int batchSize;

    /** 二手侧回执入口的结构子集（签名与 {@code TradeApplicationService} 一致）。 */
    public interface SecondhandSettlementReceipts {

        SecondhandOrder recordSettlementResult(TradeApplicationService.SettlementReceipt receipt);

        SecondhandOrder confirmRefund(TradeApplicationService.RefundReceipt receipt);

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
            };
        }
    }

    /** 跑腿侧回执入口的结构子集（签名与 {@code ErrandApplicationService} 一致）。 */
    public interface ErrandSettlementReceipts {

        ErrandOrder recordSettlementResult(ErrandApplicationService.SettlementReceipt receipt);

        ErrandOrder confirmRefund(ErrandApplicationService.RefundReceipt receipt);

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
            };
        }
    }

    public CommerceSettlementWorker(SettlementCommandPort commands, SettlementGateway gateway,
                                    SecondhandSettlementReceipts secondhand, ErrandSettlementReceipts errands,
                                    int batchSize) {
        this.commands = Objects.requireNonNull(commands, "commands");
        this.gateway = Objects.requireNonNull(gateway, "gateway");
        this.secondhand = Objects.requireNonNull(secondhand, "secondhand");
        this.errands = Objects.requireNonNull(errands, "errands");
        if (batchSize < 1) {
            throw new IllegalArgumentException("结算 worker batch-size 必须 >= 1");
        }
        this.batchSize = batchSize;
    }

    /** 单轮批量（{@code feige.v2.commerce.settlement.batch-size}），日志与排障用。 */
    public int batchSize() {
        return batchSize;
    }

    /** 轮询并处理一批 PENDING 命令。 */
    @Scheduled(fixedDelayString = "${feige.v2.commerce.settlement.poll-interval:2s}")
    public void dispatchPending() {
        List<SettlementCommand> batch = commands.claimPending(batchSize);
        for (SettlementCommand command : batch) {
            try {
                process(command);
            } catch (RuntimeException ex) {
                log.error("结算命令处理失败，保持 PENDING 等待下轮重投 businessEventId={}",
                        command.businessEventId(), ex);
            }
        }
    }

    private void process(SettlementCommand command) {
        SettlementGateway.SettlementReceipt receipt = gateway.settle(command);
        boolean fundsMoved = receipt.status() != SettlementGateway.Status.REJECTED;
        boolean marked = fundsMoved
                ? commands.markApplied(command.businessEventId())
                : commands.markRejected(command.businessEventId(), "settlement-" + receipt.status().name());
        if (!marked) {
            log.warn("结算命令终态已被并发处理，跳过回执 businessEventId={} status={}",
                    command.businessEventId(), receipt.status());
            return;
        }
        switch (command.kind()) {
            case ESCROW_RELEASE -> secondhand.recordSettlementResult(new TradeApplicationService.SettlementReceipt(
                    command.tenantId(), command.aggregateId(), command.businessEventId(), fundsMoved,
                    reason(receipt), command.traceId()));
            case ESCROW_REFUND -> confirmRefund(command, fundsMoved);
            case RIDER_EARNING, RIDER_DEBIT -> errands.recordSettlementResult(
                    new ErrandApplicationService.SettlementReceipt(command.tenantId(), command.aggregateId(),
                            command.businessEventId(), fundsMoved, reason(receipt), command.traceId()));
            default -> log.error("结算命令类型不属于交易域出口，落队列出站白名单的分支缺失 kind={} businessEventId={}",
                    command.kind(), command.businessEventId());
        }
        if (!fundsMoved) {
            log.error("结算命令被资金侧可判定拒绝 businessEventId={} kind={} amount={}",
                    command.businessEventId(), command.kind(), command.amount());
        }
    }

    /** 退款回执：工单号嵌在幂等键尾段（<orderId>:ESCROW_REFUND:<ticketId>），按聚合类型路由。 */
    private void confirmRefund(SettlementCommand command, boolean fundsMoved) {
        if (!fundsMoved) {
            // 订单保持 REFUND_REQUESTED 与在途工单：重投通道是管理员以同一工单号 FORCE_REFUND
            // （submit 对 REJECTED 行条件复位重排），这里不得把回执谎报成退款失败终态。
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

    private static String reason(SettlementGateway.SettlementReceipt receipt) {
        return "settlement-" + receipt.status().name();
    }
}
