package com.feige.v2.web.rest.admin;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.ErrandApplicationService.ApproveRefund;
import com.feige.v2.commerce.application.ErrandApplicationService.CancelErrand;
import com.feige.v2.commerce.application.ErrandApplicationService.CompleteErrand;
import com.feige.v2.commerce.application.ErrandApplicationService.CompletionResult;
import com.feige.v2.commerce.application.SettlementSubmission;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.port.SettlementCommandPort.Outcome;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.platform.schedule.ScheduleApplicationService;
import com.feige.v2.platform.schedule.ScheduleApplicationService.ImportRow;
import com.feige.v2.platform.schedule.ScheduleApplicationService.ImportSummary;
import com.feige.v2.platform.schedule.ScheduleApplicationService.TermImportCommand;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.rest.V2Wire;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端订单强操作与课程导入（契约 {@code POST /api/v2/admin/{orders,courses}}）。
 *
 * <p>订单强操作必须经同一状态机的强制迁移入口（契约 {@code ADMIN_ACTION_REQUIRES_APPROVAL} 语义）：
 * 二手走 {@link TradeApplicationService}，跑腿走 {@link ErrandApplicationService}，租户一律取
 * {@link ActiveTenant#tenantId()}——两服务的 {@code findByIdInTenant} 谓词保证跨校订单不可见，
 * 也不存在"用请求体 schoolId 指到别校"的通道。
 */
@RestController
@RequestMapping("/api/v2/admin")
public class V2AdminOrderController {

    private final TradeApplicationService trades;
    private final ErrandApplicationService errands;
    private final ScheduleApplicationService schedule;

    public V2AdminOrderController(TradeApplicationService trades, ErrandApplicationService errands,
                                  ScheduleApplicationService schedule) {
        this.trades = trades;
        this.errands = errands;
        this.schedule = schedule;
    }

    // ------------------------------------------------------------------ 订单强操作

    @PostMapping("/orders")
    public ActionReceipt actOnOrder(@RequestBody @Valid OrderActionRequest body,
                                    HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.moneyOperator(request);
        String traceId = TraceIdFilter.of(request);
        return switch (body.bizType()) {
            case SECONDHAND -> secondhand(body, operator, traceId);
            case ERRAND -> errand(body, operator, traceId);
        };
    }

    public record OrderActionRequest(@NotNull PublicId orderId, BizType bizType, OrderAction action,
                                     @NotBlank @Size(min = 2, max = 500) String reason, PublicId approvalId,
                                     Long amountMinor, String currency) {

        public enum BizType {
            SECONDHAND, ERRAND
        }

        public enum OrderAction {
            FORCE_REFUND, FORCE_RELEASE_ESCROW, FORCE_COMPLETE, FORCE_CANCEL, CLOSE
        }
    }

    private ActionReceipt secondhand(OrderActionRequest body, ActiveTenant operator, String traceId) {
        long tenantId = operator.tenantId();
        return switch (body.action()) {
            case FORCE_REFUND -> settlementReceipt(body, tenantId, trades.approveRefund(
                    new TradeApplicationService.ApproveRefund(tenantId, body.orderId(), requireApproval(body),
                            requireAmount(body), requireApprovalText(body), body.reason(), traceId), operator));
            case FORCE_RELEASE_ESCROW -> settlementReceipt(body, tenantId, trades.releaseEscrow(
                    new TradeApplicationService.ReleaseEscrow(tenantId, body.orderId(),
                            requireApprovalText(body), traceId), operator));
            case FORCE_COMPLETE -> orderReceipt(body, trades.confirmReceipt(
                    new TradeApplicationService.ConfirmReceipt(tenantId, body.orderId(),
                            requireApprovalText(body), body.reason(), traceId), operator));
            case FORCE_CANCEL -> orderReceipt(body, trades.cancel(
                    new TradeApplicationService.CancelOrder(tenantId, body.orderId(), requireApprovalText(body),
                            body.reason(), traceId), operator));
            case CLOSE -> orderReceipt(body, trades.close(
                    new TradeApplicationService.CloseOrder(tenantId, body.orderId(), requireApprovalText(body),
                            body.reason(), traceId), operator));
        };
    }

    private ActionReceipt errand(OrderActionRequest body, ActiveTenant operator, String traceId) {
        long tenantId = operator.tenantId();
        return switch (body.action()) {
            case FORCE_REFUND -> settlementReceipt(body, tenantId, errands.approveRefund(
                    new ApproveRefund(tenantId, body.orderId(), requireApproval(body), requireAmount(body),
                            requireApprovalText(body), body.reason(), traceId), operator));
            case FORCE_COMPLETE -> {
                CompletionResult result = errands.complete(new CompleteErrand(tenantId, body.orderId(),
                        requireApprovalText(body), body.reason(), traceId), operator);
                yield settlementReceipt(body, tenantId, result.submission());
            }
            case FORCE_CANCEL, CLOSE -> errandReceipt(body, errands.cancel(
                    new CancelErrand(tenantId, body.orderId(), requireApprovalText(body), body.reason(), traceId),
                    operator));
            case FORCE_RELEASE_ESCROW -> throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of(
                    "跑腿没有独立放款入口：骑手收入随完成动作自动投递结算命令");
        };
    }

    // ------------------------------------------------------------------ 课程导入

    /**
     * 课程批量导入（独立 use case）：仅接受 JSON 行数组；CSV 解析尚未装配。
     * {@code semesterStartDate} 契约未声明但教务周计算必需，缺省按当天——需要精确学期起点的
     * 导入方应显式携带该字段。
     *
     * <p>行数组由消息转换器直接绑定成 {@link CourseRow}：交付层不再手持 {@code ObjectMapper}
     * 去解一个字符串字段——那既违反 ArchUnit 的"Controller 只做认证上下文/校验/调用/映射"，
     * 也把整份导入原文二次转义进 JSON 字符串（4 MB 上限、错误定位差、字段拼写漂移无人管）。
     * 现在每行的字段与约束由 Bean Validation 在同一轮校验里报出。
     */
    @PostMapping("/courses")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ImportReceiptView importCourses(@RequestBody @Valid CourseImportRequest body,
                                           HttpServletRequest request) {
        ActiveTenant operator = V2AdminRequests.administrator(request);
        if (body.format() == CourseFormat.CSV) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("CSV 解析器尚未装配，请使用 JSON 格式");
        }
        LocalDate semesterStart = body.semesterStartDate() == null ? LocalDate.now() : body.semesterStartDate();
        String batchKey = body.batchKey() == null || body.batchKey().isBlank()
                ? body.semesterCode() + "-" + semesterStart
                : body.batchKey();
        ImportSummary summary = schedule.importTerm(operator, new TermImportCommand(body.semesterCode(),
                semesterStart, batchKey, body.rows().stream().map(CourseRow::toImportRow).toList(), false,
                body.dryRun() != null && body.dryRun()));
        return new ImportReceiptView(summary.batchKey(), summary.dryRun() ? "RUNNING" : "SUCCEEDED",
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

    public record ActionReceipt(String receiptId, String action, String state, String tenantId, String message,
                                java.time.Instant occurredAt) {
    }

    /** 结算命令回执：ACCEPTED=已投递、DUPLICATE=同键重放（NO_OP）、REJECTED=资金侧拒绝。 */
    private static ActionReceipt settlementReceipt(OrderActionRequest body, long tenantId,
                                                   SettlementSubmission submission) {
        return new ActionReceipt(body.orderId().value(), body.action().name(), switch (submission.outcome()) {
            case ACCEPTED -> "APPLIED";
            case DUPLICATE -> "NO_OP";
            case REJECTED -> "REJECTED";
        }, V2Wire.tenant(tenantId), "结算命令 " + submission.outcome(), null);
    }

    private static ActionReceipt orderReceipt(OrderActionRequest body, SecondhandOrder order) {
        return new ActionReceipt(order.orderId().value(), body.action().name(), "APPLIED", V2Wire.tenant(order.tenantId()),
                order.orderState().name(), order.createdAt());
    }

    private static ActionReceipt errandReceipt(OrderActionRequest body, ErrandOrder order) {
        return new ActionReceipt(order.orderId().value(), body.action().name(), "APPLIED", V2Wire.tenant(order.tenantId()),
                order.status().orderState().name(), null);
    }

    private static Money requireAmount(OrderActionRequest body) {
        if (body.amountMinor() == null) {
            throw ErrorCode.VALIDATION_FAILED.of("强制退款必须携带 amountMinor（不得超过订单可退余额）");
        }
        return Money.ofMinor(body.amountMinor(), body.currency() == null ? "CNY" : body.currency());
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
