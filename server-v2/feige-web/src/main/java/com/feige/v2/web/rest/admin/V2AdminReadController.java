package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.operation.AdminQueryService;
import com.feige.v2.platform.port.AdminReadGateway;
import com.feige.v2.platform.port.AdminReadGateway.AdminRow;
import com.feige.v2.platform.port.OperationAuditGateway.OperationAuditEntry;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端读路径（契约 {@code GET /api/v2/admin/{contents,users,orders,boards,announcements,pages,
 * activities,courses,ratings,feedback,audit-logs,stats/overview}}）。
 *
 * <p>列表统一走 {@link AdminQueryService#listWithinTenant}：那是"管理端读取只能看到该看的东西"的唯一
 * 关口——校级管理员被 {@code TenantScoped.self} 强制收窄到本校，请求参数里写别的 schoolId 根本进不到
 * 查询条件。本 Controller 不重复租户判定，也不拼任何查询条件。
 *
 * <p>行视图来自通用读模型 {@link AdminRow}（subjectType + 脱敏字段表），字段以
 * {@code fields[name] = {value, masked}} 原样透出：掩码位不可逆，这正是 PII 门禁静态校验的前提。
 */
@RestController
@RequestMapping("/api/v2/admin")
public class V2AdminReadController {

    private final AdminQueryService adminQueries;
    private final AdminAuditService adminAudit;

    public V2AdminReadController(AdminQueryService adminQueries, AdminAuditService adminAudit) {
        this.adminQueries = adminQueries;
        this.adminAudit = adminAudit;
    }

    // ------------------------------------------------------------------ 队列列表

    @GetMapping("/contents")
    public AdminRowListView contents(@RequestParam(required = false) String cursor,
                                     @RequestParam(defaultValue = "20") int limit,
                                     @RequestParam(required = false) String state,
                                     @RequestParam(required = false) Boolean reviewOnly,
                                     HttpServletRequest request) {
        return list("content", cursor, limit, request);
    }

    @GetMapping("/users")
    public AdminRowListView users(@RequestParam(required = false) String cursor,
                                  @RequestParam(defaultValue = "20") int limit,
                                  @RequestParam(required = false) String verification,
                                  @RequestParam(required = false) String keyword,
                                  HttpServletRequest request) {
        return list("user", cursor, limit, request);
    }

    @GetMapping("/orders")
    public AdminRowListView orders(@RequestParam(required = false) String cursor,
                                   @RequestParam(defaultValue = "20") int limit,
                                   @RequestParam(required = false) String bizType,
                                   @RequestParam(required = false) String state,
                                   HttpServletRequest request) {
        return list("order", cursor, limit, request);
    }

    @GetMapping("/boards")
    public AdminRowListView boards(@RequestParam(required = false) String cursor,
                                   @RequestParam(defaultValue = "20") int limit,
                                   HttpServletRequest request) {
        return list("board", cursor, limit, request);
    }

    @GetMapping("/announcements")
    public AdminRowListView announcements(@RequestParam(required = false) String cursor,
                                          @RequestParam(defaultValue = "20") int limit,
                                          @RequestParam(required = false) String state,
                                          HttpServletRequest request) {
        return list("announcement", cursor, limit, request);
    }

    @GetMapping("/pages")
    public AdminRowListView pages(@RequestParam(required = false) String cursor,
                                  @RequestParam(defaultValue = "20") int limit,
                                  @RequestParam(required = false) String state,
                                  HttpServletRequest request) {
        return list("page", cursor, limit, request);
    }

    @GetMapping("/activities")
    public AdminRowListView activities(@RequestParam(required = false) String cursor,
                                       @RequestParam(defaultValue = "20") int limit,
                                       @RequestParam(required = false) String state,
                                       HttpServletRequest request) {
        return list("activity", cursor, limit, request);
    }

    @GetMapping("/courses")
    public AdminRowListView courses(@RequestParam(required = false) String cursor,
                                    @RequestParam(defaultValue = "20") int limit,
                                    @RequestParam(required = false) String keyword,
                                    HttpServletRequest request) {
        return list("course", cursor, limit, request);
    }

    @GetMapping("/ratings")
    public AdminRowListView ratings(@RequestParam(required = false) String cursor,
                                    @RequestParam(defaultValue = "20") int limit,
                                    @RequestParam(required = false) String state,
                                    HttpServletRequest request) {
        return list("rating", cursor, limit, request);
    }

    @GetMapping("/feedback")
    public AdminRowListView feedback(@RequestParam(required = false) String cursor,
                                     @RequestParam(defaultValue = "20") int limit,
                                     @RequestParam(required = false) String state,
                                     HttpServletRequest request) {
        return list("feedback", cursor, limit, request);
    }

    private AdminRowListView list(String subjectType, String cursor, int limit, HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        CursorPage<AdminRow> page = adminQueries.listWithinTenant(actor, subjectType, parseCursor(cursor), limit);
        return new AdminRowListView(page.items().stream().map(V2AdminReadController::toView).toList(),
                page.nextCursor(), page.hasMore());
    }

    public record AdminRowListView(List<AdminRowView> items, String nextCursor, boolean hasMore) {
    }

    public record AdminRowView(String recordId, String tenantId, String state, Instant createdAt,
                               Map<String, AdminFieldView> fields) {
    }

    public record AdminFieldView(String value, boolean masked) {
    }

    // ------------------------------------------------------------------ 审计日志

    @GetMapping("/audit-logs")
    public AuditLogListView auditLogs(@RequestParam(required = false) String cursor,
                                      @RequestParam(defaultValue = "20") int limit,
                                      @RequestParam(required = false) String actorId,
                                      @RequestParam(required = false) String action,
                                      @RequestParam(required = false) Instant from,
                                      @RequestParam(required = false) Instant to,
                                      HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        PublicId actorFilter = actorId == null || actorId.isBlank() ? actor.actorId() : PublicId.parse(actorId);
        CursorPage<OperationAuditEntry> page = adminAudit.listForActor(actor, actorFilter, parseCursor(cursor),
                limit);
        return new AuditLogListView(page.items().stream().map(V2AdminReadController::toView).toList(),
                page.nextCursor(), page.hasMore());
    }

    public record AuditLogListView(List<AuditLogView> items, String nextCursor, boolean hasMore) {
    }

    public record AuditLogView(String id, String actorId, String actorRole, String tenantId, String action,
                               String targetType, String targetId, String reason, String ipMasked, String traceId,
                               Instant occurredAt) {
    }

    // ------------------------------------------------------------------ 统计总览

    /**
     * 统计总览：本校口径（{@code scope=CURRENT_TENANT}）。跨校明细必须显式走
     * {@code CrossTenantReadGateway} 的专用入口并落 CROSS_TENANT_READ 审计——
     * 本路由不接收任何学校集合参数，客户端无法借它跨校。
     */
    @GetMapping("/stats/overview")
    public StatsOverviewView statsOverview(@RequestParam(defaultValue = "30") int rangeDays,
                                           @RequestParam(defaultValue = "20") int topN,
                                           HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        Instant to = Instant.now();
        Instant from = to.minus(java.time.Duration.ofDays(rangeDays));
        Map<String, Long> metrics = new LinkedHashMap<>();
        for (AdminReadGateway.AdminStatRow row : adminQueries.statsWithinTenant(actor, "overview", from, to)) {
            metrics.merge(row.metric(), row.value(), Long::sum);
        }
        StatMetrics totals = new StatMetrics(metrics.get("publishedContentCount"), metrics.get("newContentCount"),
                metrics.get("activeUserCount"), metrics.get("newVerificationCount"), metrics.get("orderCount"),
                metrics.get("gmvAmountMinor"), metrics.get("refundAmountMinor"), "CNY");
        return new StatsOverviewView(to, V2Wire.tenant(actor.tenantId()), "CURRENT_TENANT", rangeDays, totals,
                List.of(new TenantStat(V2Wire.tenant(actor.tenantId()), null, totals)), false);
    }

    public record StatsOverviewView(Instant generatedAt, String tenantId, String scope, int rangeDays,
                                    StatMetrics totals, List<TenantStat> tenants, boolean truncated) {
    }

    public record StatMetrics(Long publishedContentCount, Long newContentCount, Long activeUserCount,
                              Long newVerificationCount, Long orderCount, Long gmvAmountMinor,
                              Long refundAmountMinor, String currency) {
    }

    public record TenantStat(String tenantId, String tenantName, StatMetrics metrics) {
    }

    // ------------------------------------------------------------------ 私有

    private static AdminRowView toView(AdminRow row) {
        Map<String, AdminFieldView> fields = new LinkedHashMap<>();
        for (AdminReadGateway.AdminField field : row.fields()) {
            fields.put(field.name(), new AdminFieldView(field.value(), field.masked()));
        }
        return new AdminRowView(row.recordId().value(), V2Wire.tenant(row.tenantId()), row.state(), row.createdAt(), fields);
    }

    private static AuditLogView toView(OperationAuditEntry entry) {
        return new AuditLogView(entry.id().value(), entry.actorId().value(),
                entry.actorRole() == null ? null : entry.actorRole().name(), V2Wire.tenant(entry.tenantId()), entry.action(),
                entry.targetType(), entry.targetId() == null ? null : entry.targetId().value(), entry.reason(),
                entry.ipPrefix(), entry.traceId(), entry.occurredAt());
    }

    private static PublicId parseCursor(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return PublicId.parse(raw);
        } catch (IllegalArgumentException malformed) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("游标必须是合法的资源 ID");
        }
    }
}
