package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.operation.AdminAuditService.SensitiveAction;
import com.feige.v2.platform.operation.AdSlot;
import com.feige.v2.platform.operation.OperationApplicationService;
import com.feige.v2.web.error.TraceIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 广告位投放管理（契约 {@code /api/v2/admin/ad-slots*}，V85 接线）。
 *
 * <p>域与仓储 V7 起就存在（{@code OperationApplicationService#createAdSlot/activateAdSlot/pauseAdSlot}），
 * 长期"有芯无壳"。本控制器只做壳：角色闸（schoolAdministrator）、读模型队列、动作转发与审计——
 * 资金与合规判断都在域内（{@code AdSlot} 的跳转链接白名单、投放时间窗校验）。
 */
@RestController
@RequestMapping("/api/v2/admin/ad-slots")
public class V2AdminAdSlotController {

    private final OperationApplicationService operations;
    private final com.feige.v2.platform.operation.AdminQueryService adminQueries;
    private final AdminAuditService adminAudit;

    public V2AdminAdSlotController(OperationApplicationService operations,
                                   com.feige.v2.platform.operation.AdminQueryService adminQueries,
                                   AdminAuditService adminAudit) {
        this.operations = operations;
        this.adminQueries = adminQueries;
        this.adminAudit = adminAudit;
    }

    /** 投放队列：走 AD_SLOT 读模型（id/placement/state），明细以动作回执为准。 */
    @GetMapping
    public AdSlotListView list(@RequestParam(required = false) String cursor,
                               @RequestParam(defaultValue = "20") int limit,
                               HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.schoolAdministrator(request);
        CursorPage<com.feige.v2.platform.port.AdminReadGateway.AdminRow> page =
                adminQueries.listWithinTenant(actor, "AD_SLOT",
                        parseCursor(cursor), limit,
                        com.feige.v2.platform.port.AdminReadGateway.AdminFilter.none());
        List<AdSlotView> items = page.items().stream().map(row -> new AdSlotView(
                row.recordId().value(),
                AdminStateVocabulary.requirePresent("AdminAdSlotRecord.placement",
                        row.fields().stream().filter(f -> f.name().equals("placement")).findFirst()
                                .map(com.feige.v2.platform.port.AdminReadGateway.AdminField::value)
                                .orElse(null),
                        row.recordId()),
                null, null, null, null, null,
                AdminStateVocabulary.requireEmitted("AdminAdSlotRecord.state", row.state(), row.recordId()),
                0L))
                .toList();
        return new AdSlotListView(items, page.nextCursor(), page.hasMore());
    }

    @PostMapping
    public AdSlotView create(@RequestBody @Valid AdSlotUpsertRequest body, HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.schoolAdministrator(request);
        AdSlot slot = operations.createAdSlot(actor, body.placement(), body.creative(), body.targetUrl(),
                body.startAt(), body.endAt(), body.impressionsCap());
        adminAudit.record(actor, SensitiveAction.AD_SLOT_CREATE, "ad_slot", slot.id(),
                "创建投放位 " + body.placement(), null, null,
                "window=" + body.startAt() + "~" + body.endAt(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return toView(slot);
    }

    @PostMapping("/{id}/activate")
    public AdSlotView activate(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.schoolAdministrator(request);
        // 启停动作在 OperationApplicationService 内已落 AD_SLOT_ACTIVATE/PAUSE 审计，控制器不重复登记。
        AdSlot slot = operations.activateAdSlot(actor, parseId(id));
        return toView(slot);
    }

    @PostMapping("/{id}/pause")
    public AdSlotView pause(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.schoolAdministrator(request);
        AdSlot slot = operations.pauseAdSlot(actor, parseId(id));
        return toView(slot);
    }

    public record AdSlotListView(List<AdSlotView> items, String nextCursor, boolean hasMore) {
    }

    public record AdSlotView(String id, String placement, String creative, String targetUrl,
                             Instant startAt, Instant endAt, Long impressionsCap, String state,
                             long version) {
    }

    public record AdSlotUpsertRequest(
            @NotBlank @Size(max = 64) String placement,
            @NotBlank @Size(max = 512) String creative,
            @NotBlank @Size(max = 512) String targetUrl,
            @NotNull Instant startAt,
            @NotNull Instant endAt,
            Long impressionsCap) {
    }

    // ------------------------------------------------------------------ 私有

    /** AD_SLOT 读模型游标是行 ID（PublicId）；空白=null，非法形状按 400。 */
    private static PublicId parseCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        try {
            return PublicId.parse(cursor.trim());
        } catch (IllegalArgumentException malformed) {
            throw ErrorCode.VALIDATION_FAILED.of("游标必须是合法的资源 ID");
        }
    }

    private static AdSlotView toView(AdSlot slot) {
        return new AdSlotView(slot.id().value(), slot.placement(), slot.creative(), slot.targetUrl(),
                slot.startAt(), slot.endAt(), slot.impressionsCap(),
                AdminStateVocabulary.requireEmitted("AdminAdSlotRecord.state", slot.state(), slot.id()),
                slot.version());
    }

    private static PublicId parseId(String raw) {
        try {
            return PublicId.parse(raw);
        } catch (IllegalArgumentException malformed) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("广告位不存在: " + raw);
        }
    }
}
