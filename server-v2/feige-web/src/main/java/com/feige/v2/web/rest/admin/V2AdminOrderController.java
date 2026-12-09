package com.feige.v2.web.rest.admin;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.SecondhandCampaignSubsidyService;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.support.ArbitrationCase;
import com.feige.v2.commerce.domain.support.StateMove;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.operation.ApprovalApplicationService;
import com.feige.v2.platform.schedule.ScheduleApplicationService;
import com.feige.v2.platform.schedule.ScheduleApplicationService.ImportRow;
import com.feige.v2.platform.schedule.ScheduleApplicationService.ImportSummary;
import com.feige.v2.platform.schedule.ScheduleApplicationService.TermImportCommand;
import com.feige.v2.social.application.DirectMessageApplicationService;
import com.feige.v2.social.port.DirectMessageAdminReadPort;
import com.feige.v2.web.error.TraceIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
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
    private final SecondhandCampaignSubsidyService subsidies;
    private final ErrandApplicationService errands;
    private final ScheduleApplicationService schedule;
    private final DirectMessageApplicationService directMessages;
    private final DirectMessageAdminReadPort directMessageAdminRead;
    private final AdminAuditService adminAudit;
    /**
     * 订单强操作的执行内核（闸门 + 分发 + 回执）：与仲裁工作台的裁决端点共用同一个类，
     * 两个入口对"动不动钱、要不要审批单与二次因子"永远给同一个答案。
     */
    private final AdminOrderActions actions;

    public V2AdminOrderController(TradeApplicationService trades, ErrandApplicationService errands,
                                  ScheduleApplicationService schedule,
                                  DirectMessageApplicationService directMessages,
                                  DirectMessageAdminReadPort directMessageAdminRead,
                                  AdminAuditService adminAudit,
                                  AuditTrailPort auditTrail, ApprovalApplicationService approvals,
                                  com.feige.v2.identity.application.AdminMfaService adminMfa,
                                  TimeProvider time, UnitOfWork unitOfWork, ErrandFundsGuard funds,
                                  SecondhandCampaignSubsidyService subsidies) {
        this.trades = trades;
        this.subsidies = subsidies;
        this.errands = errands;
        this.schedule = schedule;
        this.directMessages = java.util.Objects.requireNonNull(directMessages, "directMessages");
        this.directMessageAdminRead = java.util.Objects.requireNonNull(directMessageAdminRead,
                "directMessageAdminRead");
        this.adminAudit = adminAudit;
        this.actions = new AdminOrderActions(trades, errands, adminAudit, auditTrail, approvals, adminMfa, time,
                unitOfWork, funds);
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
    public AdminOrderActions.ActionReceipt actOnOrder(@RequestBody @Valid AdminOrderActions.OrderActionRequest body,
                                                       HttpServletRequest request) {
        return actions.act(body, V2AdminRequests.moneyOperator(request), request);
    }

    // ------------------------------------------------------------------ 订单沟通记录

    /** 单次取证有界；更早消息通过游标续页读取。 */
    private static final int CONVERSATION_PAGE_LIMIT = 200;

    /**
     * 订单沟通记录（契约 {@code GET /api/v2/admin/orders/{id}/conversation}）：管理员在客诉与仲裁
     * 处置时只读买卖双方在本单的私信往来。
     *
     * <p>租户与双方身份一律不走请求输入：订单经 {@link TradeApplicationService#findForActor}
     * （管理角色过 administrative 闸 + 同校谓词，跨校单 404），买家/卖家取自订单聚合本身，会话按
     * 持久订单关联查询并复核商品及双方，再只读显式归属于本单的消息。双方从未开过会话不是错误——回 {@code messages} 空数组、
     * {@code conversationId} 缺席，页面据此呈现"无沟通记录"，而不是拿 404 冒充"聊过但看不到"。
     *
     * <p>查看即审计：理由必填（契约 2~512 字），一次查看落一行 {@code SECONDHAND_ORDER_CHAT_VIEW}，
     * 消息条数进 after_summary，便于把"例行客诉取证"和"高频翻聊天记录"区分开。
     */
    @GetMapping("/orders/{id}/conversation")
    public AdminOrderConversationView orderConversation(@PathVariable String id,
                                                        @RequestParam(name = "reason") String reason,
                                                        @RequestParam(name = "cursor", required = false) String cursor,
                                                        HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.moneyOperator(request);
        String auditedReason = requireReason(reason);
        PublicId orderId = requireId(id);
        PublicId before = cursor == null ? null : requireId(cursor);
        SecondhandOrder order = trades.findForActor(operator, orderId);
        long tenantId = operator.tenantId();
        PublicId conversationId = directMessages
                .findForOrderAdmin(tenantId, order.orderId())
                .map(conversation -> conversation.id())
                .orElse(null);
        com.feige.v2.kernel.pagination.CursorPage<DirectMessageAdminReadPort.Message> page = conversationId == null
                ? new com.feige.v2.kernel.pagination.CursorPage<>(List.of(), null, false)
                : directMessageAdminRead.pageOfOrder(tenantId, orderId, conversationId, before,
                        CONVERSATION_PAGE_LIMIT);
        List<MessageView> messages = page.items().stream()
                        .map(message -> new MessageView(message.id(), message.senderId(),
                                message.body(), message.sentAt(), message.readAt(), message.destroyedAt()))
                        .toList();
        adminAudit.record(operator, AdminAuditService.SensitiveAction.SECONDHAND_ORDER_CHAT_VIEW,
                "secondhand_order", orderId, auditedReason, null, null,
                "messages=" + messages.size() + ",cursor=" + (cursor == null ? "FIRST" : cursor),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new AdminOrderConversationView(conversationId, order.buyerId(), order.sellerId(), messages,
                page.nextCursor(), page.hasMore());
    }

    /**
     * 订单工作台详情（契约 {@code adminGetOrder}）：五轴状态 + 金额/费用快照 + 迁移时间线，
     * 外加处置全貌（2026-11-27）——交付方式、仲裁案卷与举证、可退余额、到账期、关联跑腿单。
     *
     * <p>时间线直接来自 {@code trade_order_move}（append-only，与状态机 CAS 同事务写入），
     * 不再让运营从聊天记录或日志里反推"为什么退款/谁放的款"。租户与当事人读权限沿用
     * {@code findForActor}：校级管理员只能看本校订单，跨校 404。费用快照缺失的历史订单
     * 省略整格，不按当前费率补算。
     *
     * <p><b>为什么要补这几格</b>：此前管理端详情比买家自己看到的订单视图还少——没有交付方式
     * （分不清面交还是叫了跑腿）、没有仲裁案卷（买家提交的举证材料运营完全读不到，只能对着
     * 一句"主张"决定钱判给谁）、没有可退余额与到账期（判退款前不知道还能退多少、还能不能强制退）。
     * 举证材料只下发媒体引用，图片本体仍走审核预览签发（每次签发单独落审计），这里不附带任何直链。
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
        // 到账期截止：{@code null} = 没有到账期（未放款 / 已解冻 / 未启用），此时平台不再强制退款。
        Instant payoutHoldUntil = trades.payoutHoldUntilOf(order.tenantId(), List.of(orderId)).get(orderId);
        // 关联跑腿单：取消过的也是事实（"这笔交易叫过跑腿"），展示分组交给前端。
        ErrandLinkView errand = errands
                .sourceLink(order.tenantId(), ErrandOrder.ErrandSource.SECONDHAND_ORDER, orderId)
                .map(link -> new ErrandLinkView(link.orderNo(), link.state(), link.createdAt(), link.paid()))
                .orElse(null);
        List<ArbitrationCaseView> arbitrations = order.arbitrations().stream()
                .map(V2AdminOrderController::caseView)
                .toList();
        return new AdminOrderDetailView(order.orderId(), order.orderNo(), order.itemTitle(),
                order.buyerId(), order.sellerId(), order.orderState().name(), order.paymentState().name(),
                order.shippingState().name(), order.escrowState().name(), order.settlementState().name(),
                order.price().minor(), order.paidAmount().minor(), order.refundedAmount().minor(),
                order.price().currency(), order.version(), order.createdAt(), order.paidAt(), order.shippedAt(),
                order.receivedAt(), order.completedAt(), order.cancelledAt(), order.closedAt(), fee,
                // 交付方式是可选格：未交付的订单没有这一事实，缺席而不是补一个默认值。
                AdminStateVocabulary.emitOrOmit("AdminOrderDetail.deliveryMode", order.carrierCode()),
                order.trackingNo(), order.shipNote(), order.pickupAddress(), order.remark(),
                order.latestArbitrationCaseId(),
                order.refundable().minor(),
                order.pendingRefundAmount() == null ? null : order.pendingRefundAmount().minor(),
                payoutHoldUntil, subsidies.orderSummary(operator.tenantId(), orderId)
                        .map(facts -> new CampaignSubsidyView(facts.campaignKey(), facts.netConsumed().currency(),
                                facts.netConsumed().minor(), facts.sellerDisbursed().minor(),
                                facts.refundReversed().minor(), facts.pendingRestoration().minor(),
                                facts.restored().minor())).orElse(null), errand, List.copyOf(arbitrations),
                List.copyOf(timeline));
    }

    private static ArbitrationCaseView caseView(ArbitrationCase arbitration) {
        return new ArbitrationCaseView(arbitration.caseId(), arbitration.applicantId(),
                arbitration.respondentId(), arbitration.claim(),
                AdminStateVocabulary.requireEmitted("AdminArbitrationCase.state",
                        arbitration.state().name(), arbitration.caseId()),
                AdminStateVocabulary.emitOrOmit("AdminArbitrationCase.ruling",
                        arbitration.ruling() == null ? null : arbitration.ruling().name()),
                arbitration.refundAmount() == null ? null : arbitration.refundAmount().minor(),
                // 币种与金额同进同出：契约里任何 *Minor 金额都要有同级 currency，
                // 这一格不是常量补位——它是裁决金额这个 Money 值对象的另一半。
                arbitration.refundAmount() == null ? null : arbitration.refundAmount().currency(),
                arbitration.filedAt(), arbitration.evidenceDeadline(), arbitration.ruledAt(),
                arbitration.arbitratorId(),
                arbitration.evidences().stream()
                        .map(evidence -> new ArbitrationEvidenceView(evidence.evidenceId(),
                                evidence.submittedBy(), evidence.fileReference(), evidence.description(),
                                evidence.at(), evidence.lateSubmission()))
                        .toList());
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
                                       Instant closedAt, FeeView fee,
                                       String deliveryMode, String trackingNo, String shipNote,
                                       String pickupAddress, String remark,
                                       PublicId arbitrationCaseId, Long refundableMinor,
                                       Long pendingRefundAmountMinor, Instant payoutHoldUntil,
                                       CampaignSubsidyView campaignSubsidy, ErrandLinkView errand, List<ArbitrationCaseView> arbitrations,
                                       List<StateMoveView> timeline) {

        public AdminOrderDetailView {
            arbitrations = List.copyOf(arbitrations);
        }
    }

    public record CampaignSubsidyView(String campaignKey, String currency, long netConsumedMinor,
                                      long sellerDisbursedMinor, long refundReversedMinor,
                                      long pendingRestorationMinor, long restoredMinor) { }

    /** 契约 {@code AdminOrderErrandLink}：这笔二手交易"最新一张"跑腿单的只读投影；没叫过跑腿则缺席。 */
    public record ErrandLinkView(String orderNo, String state, Instant createdAt, boolean paid) {
    }

    /** 契约 {@code AdminArbitrationCase}：一件仲裁案卷——主张、结论、裁决金额与全部举证。 */
    public record ArbitrationCaseView(PublicId caseId, PublicId applicantId, PublicId respondentId,
                                      String claim, String state, String ruling, Long refundAmountMinor,
                                      String currency,
                                      Instant filedAt, Instant evidenceDeadline, Instant ruledAt,
                                      PublicId ruledBy, List<ArbitrationEvidenceView> evidences) {

        public ArbitrationCaseView {
            evidences = List.copyOf(evidences);
        }
    }

    /**
     * 契约 {@code AdminArbitrationEvidence}：一条举证。{@code fileReference} 是媒体 ID
     * （小程序上传图片后提交的 {@code media.id}），图片本体另走审核预览签发，不在这里出直链。
     */
    public record ArbitrationEvidenceView(PublicId evidenceId, PublicId submittedBy, String fileReference,
                                          String description, Instant submittedAt, boolean lateSubmission) {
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
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
    public record AdminOrderConversationView(
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS) PublicId conversationId,
            PublicId buyerUserId, PublicId sellerUserId, List<MessageView> messages, String nextCursor,
            boolean hasMore) {

        public AdminOrderConversationView {
            messages = List.copyOf(messages);
        }
    }

    /** 契约 {@code messages[]} 行：销毁的消息只剩元数据（body 为空，见 DirectMessageAdminReadPort）。 */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
    public record MessageView(PublicId id, PublicId senderId,
                              @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS) String body,
                              Instant sentAt, Instant readAt, Instant destroyedAt) {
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
}
