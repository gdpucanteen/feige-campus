package com.feige.v2.web.rest.admin;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.ErrandApplicationService.ApproveRefund;
import com.feige.v2.commerce.application.ErrandApplicationService.CancelErrand;
import com.feige.v2.commerce.application.ErrandApplicationService.CompletionResult;
import com.feige.v2.commerce.domain.errand.ErrandCloseKind;
import com.feige.v2.commerce.domain.support.ArbitrationCase;
import com.feige.v2.commerce.domain.support.StateMove;
import com.feige.v2.commerce.application.SettlementSubmission;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.port.SettlementCommandPort.Outcome;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.domain.HighRiskAction;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.operation.ApprovalApplicationService;
import com.feige.v2.platform.schedule.ScheduleApplicationService;
import com.feige.v2.platform.schedule.ScheduleApplicationService.ImportRow;
import com.feige.v2.platform.schedule.ScheduleApplicationService.ImportSummary;
import com.feige.v2.platform.schedule.ScheduleApplicationService.TermImportCommand;
import com.feige.v2.social.application.DirectMessageApplicationService;
import com.feige.v2.social.port.DirectMessageAdminReadPort;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import com.feige.v2.web.rest.V2Wire;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端订单强操作、沟通记录只读与课程导入（契约 {@code GET/POST /api/v2/admin/{orders,courses}}）。
 *
 * <p>订单强操作必须经同一状态机的强制迁移入口（契约 {@code ADMIN_ACTION_REQUIRES_APPROVAL} 语义）：
 * 二手走 {@link TradeApplicationService}，跑腿走 {@link ErrandApplicationService}，租户一律取
 * {@link ActiveTenant#tenantId()}——两服务的 {@code findByIdInTenant} 谓词保证跨校订单不可见，
 * 也不存在"用请求体 schoolId 指到别校"的通道。
 *
 * <p>每条强操作在领域动作成功后落一行 {@code operation_audit}，回执带 {@code auditLogId}
 * （契约 {@code AdminActionReceipt.auditLogId} 必填）与审计行同一时刻的 {@code occurredAt}：
 * 回执里那个"动作发生时刻"取审计行的时间戳，而不是订单创建时间——订单 createdAt 与"管理员按下
 * 强制退款"没有任何关系，拿它顶替就是一条查得回来却对不上的假事实。
 *
 * <p><b>P3-32</b>：被领域拒绝的那次尝试也落一行 {@code DENIED}（见 {@link #actOnOrder}），
 * 与成功收据同表同形——"成功有痕迹、失败没痕迹"会让"反复撞状态机"这种滥用信号只剩访问日志可查。
 */
@RestController
@RequestMapping("/api/v2/admin")
public class V2AdminOrderController {

    private final TradeApplicationService trades;
    private final ErrandApplicationService errands;
    private final ScheduleApplicationService schedule;
    private final DirectMessageApplicationService directMessages;
    private final DirectMessageAdminReadPort directMessageAdminRead;
    private final AdminAuditService adminAudit;
    /**
     * 身份侧审计端口（P3-32）：只用于写"领域拒绝"那一行 {@code DENIED}，
     * 与 {@link AdminPermissionInterceptor} 的权限拒绝同表同形（{@code operation_audit}）。
     */
    private final AuditTrailPort auditTrail;
    /**
     * 审批中心（V129）：强操作的 {@code approvalId} 必须指向本租户内已通过复核、
     * 且动作/目标/金额三格与本请求一致的有效审批单；执行成功后同一事务内把单据消费掉。
     */
    private final ApprovalApplicationService approvals;
    /** P1-05：订单资金强操作必须过管理员二次因子（与提现放款同一把门禁）。 */
    private final com.feige.v2.identity.application.AdminMfaService adminMfa;
    private final TimeProvider time;

    private static final String MFA_HEADER = "X-MFA-Code";

    public V2AdminOrderController(TradeApplicationService trades, ErrandApplicationService errands,
                                  ScheduleApplicationService schedule,
                                  DirectMessageApplicationService directMessages,
                                  DirectMessageAdminReadPort directMessageAdminRead,
                                  AdminAuditService adminAudit,
                                  AuditTrailPort auditTrail, ApprovalApplicationService approvals,
                                  com.feige.v2.identity.application.AdminMfaService adminMfa,
                                  TimeProvider time) {
        this.trades = trades;
        this.errands = errands;
        this.schedule = schedule;
        this.directMessages = java.util.Objects.requireNonNull(directMessages, "directMessages");
        this.directMessageAdminRead = java.util.Objects.requireNonNull(directMessageAdminRead,
                "directMessageAdminRead");
        this.adminAudit = adminAudit;
        this.auditTrail = java.util.Objects.requireNonNull(auditTrail, "auditTrail");
        this.approvals = java.util.Objects.requireNonNull(approvals, "approvals");
        this.adminMfa = java.util.Objects.requireNonNull(adminMfa, "adminMfa");
        this.time = java.util.Objects.requireNonNull(time, "time");
    }

    // ------------------------------------------------------------------ 订单强操作

    /**
     * 订单强操作（契约 {@code POST /api/v2/admin/orders}）。
     *
     * <p><b>P3-32</b>：成功路径在领域动作生效后落一行 {@code operation_audit} 收据（{@code ALLOWED}）；
     * 拒绝路径（状态机不允许该迁移、乐观锁冲突、无可退余额、审批引用缺失…）此前<b>一行审计都不留</b>。
     * 这不对等：权限拒绝有留痕（{@link AdminPermissionInterceptor} 写 {@code identity.permission.denied}，
     * 理由是"反复撞无权接口是账号被盗最直接的信号"），而"反复尝试强制退款被拒"是<b>更强</b>的滥用信号，
     * 却只能靠访问日志倒推。现在领域拒绝也补一行 {@code DENIED}，随后原样抛出——错误码与文案不变，
     * 调用方看到的行为完全一致。
     */
    @PostMapping("/orders")
    public ActionReceipt actOnOrder(@RequestBody @Valid OrderActionRequest body,
                                    HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.moneyOperator(request);
        String traceId = TraceIdFilter.of(request);
        String ip = V2AdminRequests.clientIp(request);
        try {
            if (body.action() == null) {
                throw ErrorCode.VALIDATION_FAILED.of("action 不能为空");
            }
            // P1-05：订单资金强操作先过 MFA，再走审批单消费（审批 + 二次因子双闸，顺序固定）。
            adminMfa.requireSecondFactor(operator, V2Requests.context(request),
                    HighRiskAction.ORDER_FUNDS_ACTION, request.getHeader(MFA_HEADER));
            // 审批单消费与业务动作同一工作单元：动作失败回滚时审批单不会被烧掉，
            // 并发执行只有一笔 CAS 成功（另一笔连同领域写一起回滚）。
            return approvals.execute(operator, requireApproval(body), requirementOf(body),
                    () -> dispatch(body, operator, traceId, ip));
        } catch (V2Exception rejected) {
            // 审计自身不得掩盖原始拒绝：写失败时保留 rejected 作为主异常（suppressed 挂在它上面）。
            try {
                auditTrail.deny(operator, auditActionOf(body), targetTypeOf(body), body.orderId().value(),
                        body.reason(), time.now(), traceId);
            } catch (RuntimeException auditFailure) {
                rejected.addSuppressed(auditFailure);
            }
            throw rejected;
        }
    }

    private ActionReceipt dispatch(OrderActionRequest body, ActiveTenant operator, String traceId, String ip) {
        return switch (body.bizType()) {
            case SECONDHAND -> secondhand(body, operator, traceId, ip);
            case ERRAND -> errand(body, operator, traceId, ip);
        };
    }

    /**
     * 本次强操作对审批单的三格要求：动作码（审计目录同源）、目标与真实金额。
     * 非退款类裁决（继续履行/放款/驳回）不产生资金，审批单也不得带金额——否则一次裁决就会
     * 顺带批出一笔合同里不存在的钱。
     */
    private static ApprovalApplicationService.ApprovalRequirement requirementOf(OrderActionRequest body) {
        Long amountMinor = switch (body.action()) {
            case FORCE_REFUND -> body.amountMinor();
            case RULE_ARBITRATION -> body.ruling() != null && body.ruling().requiresRefund()
                    ? body.amountMinor() : null;
            default -> null;
        };
        String currency = amountMinor == null ? null
                : (body.currency() == null || body.currency().isBlank() ? "CNY" : body.currency());
        return new ApprovalApplicationService.ApprovalRequirement(auditActionOf(body), targetTypeOf(body),
                body.orderId(), amountMinor, currency);
    }

    public record OrderActionRequest(@NotNull PublicId orderId, BizType bizType, OrderAction action,
                                     @NotBlank @Size(min = 2, max = 500) String reason, PublicId approvalId,
                                     Long amountMinor, String currency, PublicId caseId,
                                     ArbitrationCase.Ruling ruling) {

        public enum BizType {
            SECONDHAND, ERRAND
        }

        public enum OrderAction {
            FORCE_REFUND, FORCE_RELEASE_ESCROW, FORCE_COMPLETE, FORCE_CANCEL, CLOSE,
            RULE_ARBITRATION, EXECUTE_ARBITRATION
        }
    }

    private ActionReceipt secondhand(OrderActionRequest body, ActiveTenant operator, String traceId, String ip) {
        long tenantId = operator.tenantId();
        return switch (body.action()) {
            case FORCE_REFUND -> settlementReceipt(body, operator, traceId, ip, "secondhand_order",
                    trades.approveRefund(new TradeApplicationService.ApproveRefund(tenantId, body.orderId(),
                            requireApproval(body), requireAmount(body), requireApprovalText(body), body.reason(),
                            traceId), operator));
            case FORCE_RELEASE_ESCROW -> settlementReceipt(body, operator, traceId, ip, "secondhand_order",
                    trades.releaseEscrow(new TradeApplicationService.ReleaseEscrow(tenantId, body.orderId(),
                            requireApprovalText(body), traceId), operator));
            case FORCE_COMPLETE -> tradeReceipt(body, operator, traceId, ip,
                    trades.confirmReceipt(new TradeApplicationService.ConfirmReceipt(tenantId, body.orderId(),
                            requireApprovalText(body), body.reason(), traceId), operator));
            case FORCE_CANCEL -> tradeReceipt(body, operator, traceId, ip,
                    trades.cancel(new TradeApplicationService.CancelOrder(tenantId, body.orderId(),
                            requireApprovalText(body), body.reason(), traceId), operator));
            case CLOSE -> tradeReceipt(body, operator, traceId, ip,
                    trades.close(new TradeApplicationService.CloseOrder(tenantId, body.orderId(),
                            requireApprovalText(body), body.reason(), traceId), operator));
            // 仲裁裁决：裁决金额由管理员独立给出（绝不由申请人诉求决定）；非退款类裁决
            // （继续履行/放款/驳回）不得携带 amountMinor，带了就是"顺手多退一笔"。
            case RULE_ARBITRATION -> tradeReceipt(body, operator, traceId, ip,
                    trades.ruleArbitration(new TradeApplicationService.RuleArbitration(tenantId, body.orderId(),
                            requireCaseId(body), requireRuling(body), requireRulingAmount(body),
                            requireApprovalText(body), body.reason(), traceId), operator));
            case EXECUTE_ARBITRATION -> arbitrationExecuteReceipt(body, operator, traceId, ip,
                    trades.executeArbitration(new TradeApplicationService.ExecuteArbitration(tenantId, body.orderId(),
                            requireCaseId(body), body.reason(), traceId), operator));
        };
    }

    private ActionReceipt errand(OrderActionRequest body, ActiveTenant operator, String traceId, String ip) {
        long tenantId = operator.tenantId();
        return switch (body.action()) {
            case FORCE_REFUND -> settlementReceipt(body, operator, traceId, ip, "errand_order",
                    errands.approveRefund(new ApproveRefund(tenantId, body.orderId(), requireApproval(body),
                            requireAmount(body), requireApprovalText(body), body.reason(), traceId), operator));
            case FORCE_COMPLETE -> {
                CompletionResult result = errands.adminComplete(new ErrandApplicationService.AdminComplete(
                        tenantId, body.orderId(), true, requireApprovalText(body), requireApprovalText(body),
                        traceId), operator);
                yield settlementReceipt(body, operator, traceId, ip, "errand_order", result.submission());
            }
            case FORCE_CANCEL, CLOSE -> errandReceipt(body, operator, traceId, ip,
                    errands.cancel(new CancelErrand(tenantId, body.orderId(), ErrandCloseKind.ADMIN_CANCEL,
                            requireApprovalText(body), body.reason(), traceId), operator));
            // 跑腿担保放款：对已完成订单按聚合固化的收益金额重投骑手收益结算命令（幂等键同完成链），
            // 重复调用回 NO_OP；未完成订单服务层按状态迁移拒绝并点名 FORCE_COMPLETE。
            case FORCE_RELEASE_ESCROW -> settlementReceipt(body, operator, traceId, ip, "errand_order",
                    errands.releaseEarning(new ErrandApplicationService.ReleaseEarning(tenantId, body.orderId(),
                            requireApprovalText(body), body.reason(), traceId), operator));
            // 跑腿域没有仲裁用例（ErrandApplicationService 无任何 arbitration 方法）：明拒而不是静默走空。
            case RULE_ARBITRATION, EXECUTE_ARBITRATION -> throw ErrorCode.VALIDATION_FAILED.of(
                    "仲裁裁决/执行只适用于二手订单（bizType=SECONDHAND），跑腿域当前没有仲裁用例");
        };
    }

    /** 强操作 → 审计动作目录；target_type 用真实表名，审计查询按它筛"二手还是跑腿"。 */
    private static AdminAuditService.SensitiveAction auditAction(OrderActionRequest body) {
        return switch (body.action()) {
            case FORCE_REFUND -> AdminAuditService.SensitiveAction.FORCE_REFUND;
            case FORCE_RELEASE_ESCROW -> AdminAuditService.SensitiveAction.ESCROW_RELEASE;
            case FORCE_COMPLETE -> AdminAuditService.SensitiveAction.ORDER_FORCE_COMPLETE;
            case FORCE_CANCEL -> AdminAuditService.SensitiveAction.ORDER_FORCE_CANCEL;
            case CLOSE -> AdminAuditService.SensitiveAction.ORDER_CLOSE;
            case RULE_ARBITRATION -> AdminAuditService.SensitiveAction.ARBITRATION_RULE;
            case EXECUTE_ARBITRATION -> AdminAuditService.SensitiveAction.ARBITRATION_EXECUTE;
        };
    }

    /**
     * 拒绝留痕用的动作码（P3-32）：{@code action} 缺席时不得再抛一次异常——那会把原始拒绝盖掉。
     * 退化成 {@code ORDER_ACTION_UNKNOWN} 而不是不留痕："动作码不准"与"完全没有这一行"相比，
     * 后者在排查时是更坏的处境。
     */
    private static String auditActionOf(OrderActionRequest body) {
        if (body == null || body.action() == null) {
            return "ORDER_ACTION_UNKNOWN";
        }
        return auditAction(body).actionCode();
    }

    /** 拒绝留痕的 {@code target_type}：与成功路径同一口径（真实表名），按 {@code bizType} 分流。 */
    private static String targetTypeOf(OrderActionRequest body) {
        return body != null && body.bizType() == OrderActionRequest.BizType.ERRAND
                ? "errand_order" : "secondhand_order";
    }

    // ------------------------------------------------------------------ 订单沟通记录

    /** 与契约一致的会话读取上界：一页拿全，管理端处置单屏不做翻页。 */
    private static final int CONVERSATION_PAGE_LIMIT = 200;

    /**
     * 订单沟通记录（契约 {@code GET /api/v2/admin/orders/{id}/conversation}）：管理员在客诉与仲裁
     * 处置时只读买卖双方在本单的私信往来。
     *
     * <p>租户与双方身份一律不走请求输入：订单经 {@link TradeApplicationService#findForActor}
     * （管理角色过 administrative 闸 + 同校谓词，跨校单 404），买家/卖家取自订单聚合本身，会话按
     * 这对参与者在服务端租户谓词内查询。双方从未开过会话不是错误——回 {@code messages} 空数组、
     * {@code conversationId} 缺席，页面据此呈现"无沟通记录"，而不是拿 404 冒充"聊过但看不到"。
     *
     * <p>查看即审计：理由必填（契约 2~512 字），一次查看落一行 {@code SECONDHAND_ORDER_CHAT_VIEW}，
     * 消息条数进 after_summary，便于把"例行客诉取证"和"高频翻聊天记录"区分开。
     */
    @GetMapping("/orders/{id}/conversation")
    public AdminOrderConversationView orderConversation(@PathVariable String id,
                                                        @RequestParam(name = "reason") String reason,
                                                        HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.moneyOperator(request);
        String auditedReason = requireReason(reason);
        PublicId orderId = requireId(id);
        SecondhandOrder order = trades.findForActor(operator, orderId);
        long tenantId = operator.tenantId();
        PublicId conversationId = directMessages
                .findBetweenForAdmin(tenantId, order.buyerId(), order.sellerId())
                .map(conversation -> conversation.id())
                .orElse(null);
        List<MessageView> messages = conversationId == null ? List.of()
                : directMessageAdminRead.pageOf(tenantId, conversationId, CONVERSATION_PAGE_LIMIT).stream()
                        .map(message -> new MessageView(message.id(), message.senderId(),
                                message.body(), message.sentAt(), message.readAt(), message.destroyedAt()))
                        .toList();
        adminAudit.record(operator, AdminAuditService.SensitiveAction.SECONDHAND_ORDER_CHAT_VIEW,
                "secondhand_order", orderId, auditedReason, null, null,
                "messages=" + messages.size(), V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new AdminOrderConversationView(conversationId, order.buyerId(), order.sellerId(), messages);
    }

    /**
     * 订单工作台详情（契约 {@code adminGetOrder}）：五轴状态 + 金额/费用快照 + 迁移时间线。
     *
     * <p>时间线直接来自 {@code trade_order_move}（append-only，与状态机 CAS 同事务写入），
     * 不再让运营从聊天记录或日志里反推"为什么退款/谁放的款"。租户与当事人读权限沿用
     * {@code findForActor}：校级管理员只能看本校订单，跨校 404。费用快照缺失的历史订单
     * 省略整格，不按当前费率补算。
     */
    @GetMapping("/orders/{id}")
    public AdminOrderDetailView orderDetail(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.moneyOperator(request);
        PublicId orderId = requireId(id);
        SecondhandOrder order = trades.findForActor(operator, orderId);
        List<StateMoveView> timeline = trades.orderTimeline(operator, orderId).stream()
                .map(V2AdminOrderController::moveView)
                .toList();
        FeeView fee = trades.feeSnapshot(order.tenantId(), orderId)
                .map(snapshot -> new FeeView(snapshot.itemAmount().minor(),
                        snapshot.buyerServiceFee().minor(), snapshot.sellerCommission().minor(),
                        snapshot.buyerTotal().minor(), snapshot.sellerNet().minor(),
                        snapshot.platformRevenue().minor(), snapshot.itemAmount().currency()))
                .orElse(null);
        return new AdminOrderDetailView(order.orderId(), order.orderNo(), order.itemTitle(),
                order.buyerId(), order.sellerId(), order.orderState().name(), order.paymentState().name(),
                order.shippingState().name(), order.escrowState().name(), order.settlementState().name(),
                order.price().minor(), order.paidAmount().minor(), order.refundedAmount().minor(),
                order.price().currency(), order.version(), order.createdAt(), order.paidAt(), order.shippedAt(),
                order.receivedAt(), order.completedAt(), order.cancelledAt(), order.closedAt(), fee,
                List.copyOf(timeline));
    }

    private static StateMoveView moveView(StateMove move) {
        return new StateMoveView(move.action(), move.orderStateFrom(), move.orderStateTo(),
                move.paymentStateFrom(), move.paymentStateTo(), move.shippingStateFrom(), move.shippingStateTo(),
                move.escrowStateFrom(), move.escrowStateTo(), move.settlementStateFrom(),
                move.settlementStateTo(), move.operatorId(), move.operatorRole().name(), move.reason(),
                move.approvalRef(), move.at(), move.toVersion(), move.traceId());
    }

    /** 契约 {@code AdminOrderDetail}：状态以字符串下发（多轴词汇各自独立，不做跨域枚举合并）。 */
    public record AdminOrderDetailView(PublicId id, String orderNo, String listingTitle, PublicId buyerId,
                                       PublicId sellerId, String orderState, String paymentState,
                                       String shippingState, String escrowState, String settlementState,
                                       long priceMinor, long paidMinor, long refundedMinor, String currency,
                                       long version, Instant createdAt, Instant paidAt, Instant shippedAt,
                                       Instant receivedAt, Instant completedAt, Instant cancelledAt,
                                       Instant closedAt, FeeView fee, List<StateMoveView> timeline) {
    }

    /** 契约 {@code AdminOrderFee}：下单时冻结的费用快照；历史无快照缺席。 */
    public record FeeView(long itemAmountMinor, long buyerServiceFeeMinor, long sellerCommissionMinor,
                          long buyerTotalMinor, long sellerNetMinor, long platformRevenueMinor,
                          String currency) {
    }

    /** 契约 {@code AdminOrderMove}：一次迁移的五轴前后值与执行者/依据。 */
    public record StateMoveView(String action, String orderStateFrom, String orderStateTo,
                                String paymentStateFrom, String paymentStateTo, String shippingStateFrom,
                                String shippingStateTo, String escrowStateFrom, String escrowStateTo,
                                String settlementStateFrom, String settlementStateTo, PublicId operatorId,
                                String operatorRole, String reason, String approvalRef, Instant movedAt,
                                long toVersion, String traceId) {
    }

    /**
     * 契约 {@code AdminOrderConversationView}：{@code conversationId} 缺席 = 双方从未开过会话。
     */
    public record AdminOrderConversationView(PublicId conversationId, PublicId buyerUserId,
                                             PublicId sellerUserId, List<MessageView> messages) {

        public AdminOrderConversationView {
            messages = List.copyOf(messages);
        }
    }

    /** 契约 {@code messages[]} 行：销毁的消息只剩元数据（body 为空，见 DirectMessageAdminReadPort）。 */
    public record MessageView(PublicId id, PublicId senderId, String body, Instant sentAt,
                              Instant readAt, Instant destroyedAt) {
    }

    /** 查看理由：契约 2~512 字，下限与 {@link AdminAuditService#REASON_MINIMUM} 同源。 */
    private static String requireReason(String reason) {
        String trimmed = reason == null ? "" : reason.strip();
        if (trimmed.length() < AdminAuditService.REASON_MINIMUM || trimmed.length() > 512) {
            throw ErrorCode.VALIDATION_FAILED.of("查看理由必填（2~512 字，随操作审计落库）");
        }
        return trimmed;
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }

    // ------------------------------------------------------------------ 课程导入

    /**
     * 课程批量导入（独立 use case）：行数组由消息转换器直接绑定成 {@link CourseRow}，
     * 字段与约束由 Bean Validation 在同一轮校验里报出。
     *
     * <p>{@code format} 是<b>来源格式声明</b>，不是线上载体的分叉：契约的 {@code rows} 恒为结构化
     * 行数组（CSV 上传由客户端解析成行再提交，见管理端课程页），JSON 与 CSV 在服务端走进同一条
     * 导入链——历史上这里对 format=CSV 抛 503"解析器未装配"，但契约根本没有第二种载体可解析，
     * 那格 503 拒绝的是一个服务端本就支持、客户端也被允许提交的请求。
     * {@code semesterStartDate} 契约未声明但教务周计算必需，缺省按当天——需要精确学期起点的
     * 导入方应显式携带该字段。
     */
    @PostMapping("/courses")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ImportReceiptView importCourses(@RequestBody @Valid CourseImportRequest body,
                                           HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.administrator(request);
        LocalDate semesterStart = body.semesterStartDate() == null ? LocalDate.now() : body.semesterStartDate();
        String batchKey = body.batchKey() == null || body.batchKey().isBlank()
                ? body.semesterCode() + "-" + semesterStart
                : body.batchKey();
        ImportSummary summary = schedule.importTerm(operator, new TermImportCommand(body.semesterCode(),
                semesterStart, batchKey, body.rows().stream().map(CourseRow::toImportRow).toList(), false,
                body.dryRun() != null && body.dryRun()));
        return new ImportReceiptView(summary.batchKey(),
                AdminStateVocabulary.requireEmitted("CourseImportReceipt.state",
                        summary.dryRun() ? "RUNNING" : "SUCCEEDED"),
                (long) summary.rowsSeen(), (long) summary.coursesCreated() + summary.coursesUpdated(), null, null);
    }

    public enum CourseFormat {
        JSON, CSV
    }

    public record CourseImportRequest(@NotBlank @Size(max = 16) String semesterCode, CourseFormat format,
                                      @Valid @NotEmpty @Size(max = 2000) List<CourseRow> rows,
                                      Boolean dryRun, LocalDate semesterStartDate,
                                      @Size(max = 64) String batchKey) {
    }

    public record ImportReceiptView(String jobId, String state, Long totalRows, Long importedRows, Long failedRows,
                                    String errorReportUrl) {
    }

    /** 教务导出的一行：字段名与 {@link ImportRow} 一一对应（weekParity 取 ALL/ODD/EVEN）。 */
    public record CourseRow(String courseCode, String courseName, String teacherName, String department,
                            BigDecimal credit, Integer weekday, Integer startSlot, Integer endSlot,
                            String weekParity, String classroom, String externalRef) {

        ImportRow toImportRow() {
            return new ImportRow(courseCode, courseName, teacherName, department, credit,
                    weekday == null ? 1 : weekday, startSlot == null ? 1 : startSlot,
                    endSlot == null ? 2 : endSlot, parseParity(weekParity), classroom, externalRef);
        }

        private static com.feige.v2.platform.schedule.CourseSession.WeekParity parseParity(String raw) {
            if (raw == null || raw.isBlank()) {
                return com.feige.v2.platform.schedule.CourseSession.WeekParity.ALL;
            }
            try {
                return com.feige.v2.platform.schedule.CourseSession.WeekParity.valueOf(raw.trim().toUpperCase(
                        java.util.Locale.ROOT));
            } catch (IllegalArgumentException unknown) {
                throw ErrorCode.VALIDATION_FAILED.of("weekParity 只支持 ALL/ODD/EVEN: " + raw, unknown);
            }
        }
    }

    // ------------------------------------------------------------------ 私有

    public record ActionReceipt(String receiptId, String action, String state, String auditLogId, String tenantId,
                                String message, java.time.Instant occurredAt) {
    }

    /**
     * 结算命令回执：ACCEPTED=已投递、DUPLICATE=同键重放（NO_OP）、REJECTED=资金侧拒绝。
     * 三种结局都要落审计——重放同样是管理员的一次真实操作，只是不产生第二份资金事实。
     */
    private ActionReceipt settlementReceipt(OrderActionRequest body, ActiveTenant operator, String traceId,
                                            String ip, String targetType, SettlementSubmission submission) {
        String state = switch (submission.outcome()) {
            case ACCEPTED -> "APPLIED";
            case DUPLICATE -> "NO_OP";
            case REJECTED -> "REJECTED";
        };
        return receipt(body, operator, traceId, ip, targetType, state, "结算命令 " + submission.outcome(),
                "settlement=" + submission.outcome());
    }

    /**
     * 执行裁决的回执：退款类裁决会投递退款命令（走结算回执 ACCEPTED/DUPLICATE/REJECTED）；
     * 继续履行/放款/驳回类不产生退款命令（{@code Optional.empty}），此时按"已执行、无退款"回执。
     * 两种结局都落审计——"什么都没退"同样是管理员的一次真实处置。
     */
    private ActionReceipt arbitrationExecuteReceipt(OrderActionRequest body, ActiveTenant operator, String traceId,
                                                    String ip, java.util.Optional<SettlementSubmission> submission) {
        if (submission.isEmpty()) {
            return receipt(body, operator, traceId, ip, "secondhand_order", "APPLIED",
                    "裁决已执行（不产生退款命令）", "arbitration=executed-no-refund");
        }
        return settlementReceipt(body, operator, traceId, ip, "secondhand_order", submission.get());
    }

    private ActionReceipt tradeReceipt(OrderActionRequest body, ActiveTenant operator, String traceId, String ip,
                                       SecondhandOrder order) {
        return receipt(body, operator, traceId, ip, "secondhand_order", "APPLIED", order.orderState().name(),
                "orderState=" + order.orderState().name());
    }

    private ActionReceipt errandReceipt(OrderActionRequest body, ActiveTenant operator, String traceId, String ip,
                                        ErrandOrder order) {
        return receipt(body, operator, traceId, ip, "errand_order", "APPLIED",
                order.status().orderState().name(), "orderState=" + order.status().orderState().name());
    }

    /** 动作成功后写审计行，回执带它的 id 与时刻；审批引用已由 {@link #requireApproval} 强制存在。 */
    private ActionReceipt receipt(OrderActionRequest body, ActiveTenant operator, String traceId, String ip,
                                  String targetType, String state, String message, String outcomeSummary) {
        var entry = adminAudit.record(operator, auditAction(body), targetType, body.orderId(), body.reason(),
                requireApprovalText(body), null, outcomeSummary, ip, traceId);
        return new ActionReceipt(body.orderId().value(), body.action().name(),
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", state, body.orderId()),
                entry.id().value(),
                V2Wire.tenant(operator.tenantId()), message, entry.occurredAt());
    }

    private static Money requireAmount(OrderActionRequest body) {
        if (body.amountMinor() == null) {
            throw ErrorCode.VALIDATION_FAILED.of("强制退款必须携带 amountMinor（不得超过订单可退余额）");
        }
        return Money.ofMinor(body.amountMinor(), body.currency() == null ? "CNY" : body.currency());
    }

    /** 仲裁相关动作必须点名案号：不点名就只能对"某一单"操作，而一单可能有多起争议。 */
    private static PublicId requireCaseId(OrderActionRequest body) {
        if (body.caseId() == null) {
            throw ErrorCode.VALIDATION_FAILED.of("仲裁裁决/执行必须携带 caseId（取自订单视图 arbitrationCaseId）");
        }
        return body.caseId();
    }

    private static ArbitrationCase.Ruling requireRuling(OrderActionRequest body) {
        if (body.ruling() == null) {
            throw ErrorCode.VALIDATION_FAILED.of("RULE_ARBITRATION 必须携带 ruling（裁决结论）");
        }
        return body.ruling();
    }

    /**
     * 裁决退款额：退款类裁决（REFUND_FULL/REFUND_PARTIAL）必须给金额；其余（继续履行/放款/驳回）
     * 不得携带——否则一次裁决就会顺带退一笔合同里不存在的钱。
     */
    private static Money requireRulingAmount(OrderActionRequest body) {
        if (body.ruling().requiresRefund()) {
            return requireAmount(body);
        }
        if (body.amountMinor() != null) {
            throw ErrorCode.VALIDATION_FAILED.of(body.ruling() + " 不产生退款，不得携带 amountMinor");
        }
        return Money.ZERO_CNY;
    }

    private static PublicId requireApproval(OrderActionRequest body) {
        if (body.approvalId() == null) {
            throw ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL.of(
                    body.action() + " 必须携带审批单 approvalId，二次确认缺位不得执行");
        }
        return body.approvalId();
    }

    private static String requireApprovalText(OrderActionRequest body) {
        if (body.approvalId() == null) {
            throw ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL.of(
                    body.action() + " 必须携带审批单 approvalId，二次确认缺位不得执行");
        }
        return body.approvalId().value();
    }
}
