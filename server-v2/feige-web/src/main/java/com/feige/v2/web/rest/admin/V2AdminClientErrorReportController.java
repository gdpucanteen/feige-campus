package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.ClientErrorReportService;
import com.feige.v2.platform.port.ClientErrorReportRepository.ClientErrorReport;
import com.feige.v2.web.error.TraceIdFilter;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端客户端错误查看（契约 {@code /api/v2/admin/client-errors}，V120 monitoring/errors）。
 *
 * <p>只读 + 标记已处理，绝不回写/删除上报内容。安全边界：
 * <ul>
 *   <li>列表只回 {@code stack_summary} 截断列，不回完整堆栈（服务层模型里也没有全量堆栈）；</li>
 *   <li>用户态只回 {@code user_id_masked}，原始账号 {@code user_id} 不下发；</li>
 *   <li>查询永远以服务端 {@link ActiveTenant#tenantId()} 为第一谓词，校级管理员看不到别校上报。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v2/admin/client-errors")
public class V2AdminClientErrorReportController {

    private final ClientErrorReportService service;

    public V2AdminClientErrorReportController(ClientErrorReportService service) {
        this.service = Objects.requireNonNull(service, "service");
    }

    @GetMapping
    public ErrorReportPage list(@RequestParam(required = false) String errorType,
                                @RequestParam(required = false) String pagePath,
                                @RequestParam(required = false) String status,
                                @RequestParam(required = false) String from,
                                @RequestParam(required = false) String to,
                                @RequestParam(required = false) String cursor,
                                @RequestParam(defaultValue = "20") int limit,
                                HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        String cursorId = parseCursor(cursor);
        Instant fromInstant = parseInstant(from).orElse(null);
        Instant toInstant = parseInstant(to).orElse(null);
        CursorPage<ClientErrorReport> page = service.list(actor, errorType, pagePath, status,
                fromInstant, toInstant, cursorId, limit);
        List<ErrorReportView> items = page.items().stream().map(ErrorReportView::of).toList();
        return new ErrorReportPage(items, page.nextCursor(), page.hasMore());
    }

    @PatchMapping("/{id}/resolve")
    public ErrorReportView resolve(@PathVariable String id,
                                   @RequestBody @Valid ResolveRequest body,
                                   HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        if (!com.feige.v2.kernel.id.PublicId.isValid(id)) {
            throw ErrorCode.VALIDATION_FAILED.of("行 id 必须是合法 UUID");
        }
        ClientErrorReport row = service.resolve(actor, com.feige.v2.kernel.id.PublicId.parse(id),
                body.reason(), V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        // 标记幂等；回执给最新行（status=RESOLVED），枚举格在 ErrorReportView.of 内过闸。
        return ErrorReportView.of(row);
    }

    /** 行主键游标：非空且合法 UUID 才透传（非法按无游标，与旧 Long.parseLong 失败回落一致）。 */
    private static String parseCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        return com.feige.v2.kernel.id.PublicId.isValid(cursor.trim()) ? cursor.trim() : null;
    }

    private static Optional<Instant> parseInstant(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(Instant.parse(value.trim()));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    public record ResolveRequest(@NotBlank @Size(max = 200) String reason) {
    }

    /** 列表行：只含后台需要的字段；user_id（原始账号）与全量堆栈均不下发。 */
    public record ErrorReportView(
            String id,
            String userIdMasked,
            String pagePath,
            String errorType,
            String errorMessage,
            String stackSummary,
            String networkStatus,
            long clientTime,
            String status,
            Instant resolvedAt,
            Instant createdAt) {
        static ErrorReportView of(ClientErrorReport r) {
            // 两枚枚举出参格必发过闸（H 段）：requireEmitted 内联在构造实参里，
            // 域外值当场 500，不原样透给页面标签表。
            return new ErrorReportView(r.id().value(), r.userIdMasked(), r.pagePath(),
                    AdminStateVocabulary.requireEmitted("ClientErrorReport.errorType", r.errorType()),
                    r.errorMessage(), r.stackSummary(), r.networkStatus(), r.clientTime(),
                    AdminStateVocabulary.requireEmitted("ClientErrorReport.status", r.status()),
                    r.resolvedAt(), r.createdAt());
        }
    }

    public record ErrorReportPage(List<ErrorReportView> items, String nextCursor, boolean hasMore) {
    }
}
