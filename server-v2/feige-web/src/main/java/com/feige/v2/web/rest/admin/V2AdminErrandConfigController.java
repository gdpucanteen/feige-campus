package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.commerce.domain.errand.ErrandOperationSettings;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台跑腿工作台 · 履约配置子域（E08，R-14 从 {@code V2AdminErrandController} 按子域拆出，行为不变）。
 *
 * <p>本类只承载配置中心端点：配置看板、草稿、发布与回滚。URL、HTTP method、权限路由、
 * 审计动作码（CONFIG_PUBLISH / CONFIG_ROLLBACK）、请求/响应契约与异常码全部与拆分前一致；
 * payload 依赖规则仍由服务层经 {@code ErrandFulfillmentPolicy} 构造校验兜底（422）。
 */
@RestController
@RequestMapping("/api/v2/admin/errand")
public class V2AdminErrandConfigController {

    private final com.feige.v2.commerce.application.ErrandFulfillmentConfigService configs;
    private final AdminAuditService adminAudit;

    public V2AdminErrandConfigController(
            com.feige.v2.commerce.application.ErrandFulfillmentConfigService configs,
            AdminAuditService adminAudit) {
        this.configs = Objects.requireNonNull(configs, "configs");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
    }

    // ------------------------------------------------------------------ 配置中心（E08）

    /** 契约 {@code ErrandFulfillmentConfigView}（payload 十四格平铺自 {@code ConfigPayload}；V98 加 effectiveAt）。 */
    public record ErrandFulfillmentConfigView(java.util.UUID id, int version, String status, ErrandFulfillmentConfigPayload payload,
                                   String changeReason, java.util.UUID createdBy, java.util.UUID approvedBy,
                                   String checksum, Instant createdAt, Instant publishedAt, Instant effectiveAt) {
    }

    /**
     * 契约 {@code ErrandFulfillmentConfigPayload}（V98 费用区间 + V100 建议价系数 + currency；币种恒 CNY；
     * V147 运营参数十四格平铺）。
     */
    public record ErrandFulfillmentConfigPayload(String pickupEvidenceReq, int pickupEvidenceMin, int pickupEvidenceMax,
                                    String deliveryEvidenceReq, int deliveryEvidenceMin, int deliveryEvidenceMax,
                                    int phoneVisibleMinutes, int autoCompleteHours, int receiptCodeMaxAttempts,
                                    int evidenceRetentionDays, int postSaleWindowDays, boolean riskExempt,
                                    long minFeeMinor, long maxFeeMinor, String currency,
                                    int quoteBaseFeeMinor, int quotePerKmFeeMinor,
                                    int urgeCooldownMinutes,
                                    int acceptWindowMinutes, int pickupWindowMinutes, int deliveryWindowMinutes,
                                    int platformCommissionBps, int riderDefaultBps, boolean riderDefaultEnabled,
                                    int riderDailyQuota, int riderMaxDistanceMeters,
                                    int receiptCodeLockMinutes, int receiptRegenerateCooldownSeconds,
                                    int locationStaleMinutes, int locationJumpMeters,
                                    int urgeMaxPerOrder, long itemValueCeilingMinor) {
    }

    /** 契约 {@code ErrandConfigBoard}：有界集合（当前发布 + 待生效 + 草稿 + 历史），不是游标分页。 */
    public record ErrandConfigBoard(ErrandFulfillmentConfigView published, List<ErrandFulfillmentConfigView> scheduled,
                                    List<ErrandFulfillmentConfigView> drafts, List<ErrandFulfillmentConfigView> history) {
    }

    /** 配置看板：当前发布 + 待生效 + 草稿 + 版本历史（最近 50）。 */
    @GetMapping("/config")
    public ErrandConfigBoard getErrandConfig(HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        long tenantId = admin.tenantId();
        return new ErrandConfigBoard(configs.published(tenantId).map(V2AdminErrandConfigController::configViewOf)
                .orElse(null),
                configs.scheduled(tenantId).stream().map(V2AdminErrandConfigController::configViewOf).toList(),
                configs.drafts(tenantId).stream().map(V2AdminErrandConfigController::configViewOf).toList(),
                configs.history(tenantId).stream().map(V2AdminErrandConfigController::configViewOf).toList());
    }

    /** 新建配置草稿：payload 依赖规则由服务层经 ErrandFulfillmentPolicy 构造校验兜底（422）。 */
    @PostMapping("/config/drafts")
    @ResponseStatus(HttpStatus.CREATED)
    public ErrandFulfillmentConfigView createErrandConfigDraft(@RequestBody @Valid ErrandConfigDraftRequest body,
                                                    HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        // 币种闸（V98）：费用区间的币种标注恒 CNY（V2 跑腿费锁 CNY），契约 enum 之外的值 400。
        Invariant.check("CNY".equals(body.currency()), ErrorCode.VALIDATION_FAILED,
                "费用区间币种只支持 CNY: " + body.currency());
        var view = configs.draft(admin.tenantId(), payloadOf(body), body.changeReason().trim(), admin.actorId(),
                TraceIdFilter.of(request));
        return configViewOf(view);
    }

    /** 发布草稿：立即生效或按 effectiveAt 定时生效（SCHEDULED，到点由调度 worker 切换）；CONFIG_PUBLISH 审计。 */
    @PostMapping("/config/drafts/{id}/publish")
    @ResponseStatus(HttpStatus.CREATED)
    public ErrandFulfillmentConfigView publishErrandConfig(@PathVariable String id,
                                                @RequestBody @Valid ErrandConfigPublishRequest body,
                                                HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        PublicId draftId = requireId(id);
        var view = configs.publish(admin.tenantId(), draftId, admin.actorId(), body.effectiveAt(),
                TraceIdFilter.of(request));
        String action = body.effectiveAt() == null ? "发布履约配置 v" + view.version()
                : "定时发布履约配置 v" + view.version() + "（" + body.effectiveAt() + " 生效）";
        adminAudit.record(admin, AdminAuditService.SensitiveAction.CONFIG_PUBLISH, "errand_fulfillment_config",
                draftId, action, body.approvalId() == null ? null : body.approvalId().value(), null,
                "checksum=" + view.checksum(), V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return configViewOf(view);
    }

    /** 撤销待生效行：SCHEDULED → SUPERSEDED，当前发布不受影响；CONFIG_SCHEDULE_CANCEL 审计。 */
    @PostMapping("/config/scheduled/{id}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancelScheduledConfig(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        PublicId rowId = requireId(id);
        boolean cancelled = configs.cancelScheduled(admin.tenantId(), rowId, admin.actorId());
        Invariant.check(cancelled, ErrorCode.RESOURCE_NOT_FOUND, "待生效配置不存在或已不在待生效状态: " + rowId);
        adminAudit.record(admin, AdminAuditService.SensitiveAction.CONFIG_SCHEDULE_CANCEL,
                "errand_fulfillment_config", rowId, "撤销定时生效配置", null, null, null,
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
    }

    /** 回滚 = 以历史 payload 发布新版本（不改写旧行）；CONFIG_ROLLBACK 审计。 */
    @PostMapping("/config/rollback")
    @ResponseStatus(HttpStatus.CREATED)
    public ErrandFulfillmentConfigView rollbackErrandConfig(@RequestBody @Valid ErrandConfigRollbackRequest body,
                                                 HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        var view = configs.rollback(admin.tenantId(), body.toVersion(), body.changeReason().trim(),
                admin.actorId(), TraceIdFilter.of(request));
        adminAudit.record(admin, AdminAuditService.SensitiveAction.CONFIG_ROLLBACK,
                "errand_fulfillment_config", view.id(),
                "回滚到 v" + body.toVersion() + "，发布为 v" + view.version(),
                body.approvalId() == null ? null : body.approvalId().value(), null,
                "checksum=" + view.checksum(), V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return configViewOf(view);
    }

    /** 契约 {@code ErrandConfigDraftRequest}（payload + changeReason 同层；V98 加费用区间）。 */
    public record ErrandConfigDraftRequest(
            @NotBlank @Pattern(regexp = "REQUIRED|OPTIONAL|DISABLED") String pickupEvidenceReq,
            @NotNull @Min(0) @Max(9) Integer pickupEvidenceMin,
            @NotNull @Min(0) @Max(9) Integer pickupEvidenceMax,
            @NotBlank @Pattern(regexp = "REQUIRED|OPTIONAL|DISABLED") String deliveryEvidenceReq,
            @NotNull @Min(0) @Max(9) Integer deliveryEvidenceMin,
            @NotNull @Min(0) @Max(9) Integer deliveryEvidenceMax,
            @NotNull @Min(0) @Max(1440) Integer phoneVisibleMinutes,
            @NotNull @Min(1) @Max(720) Integer autoCompleteHours,
            @NotNull @Min(3) @Max(10) Integer receiptCodeMaxAttempts,
            @NotNull @Min(1) @Max(3650) Integer evidenceRetentionDays,
            @NotNull @Min(0) @Max(30) Integer postSaleWindowDays,
            @NotNull Boolean riskExempt,
            @NotNull @Min(1) @Max(10_000_000) Integer minFeeMinor,
            @NotNull @Min(1) @Max(10_000_000) Integer maxFeeMinor,
            @NotBlank @Pattern(regexp = "CNY") String currency,
            @NotNull @Min(0) @Max(10_000_000) Integer quoteBaseFeeMinor,
            @NotNull @Min(0) @Max(10_000_000) Integer quotePerKmFeeMinor,
            @NotNull @Min(0) @Max(1440) Integer urgeCooldownMinutes,
            // V147 运营参数：取值域与 ErrandOperationSettings 逐字一致（领域构造再兜一次底）
            @NotNull @Min(30) @Max(2880) Integer acceptWindowMinutes,
            @NotNull @Min(15) @Max(2880) Integer pickupWindowMinutes,
            @NotNull @Min(30) @Max(5760) Integer deliveryWindowMinutes,
            @NotNull @Min(0) @Max(1000) Integer platformCommissionBps,
            @NotNull @Min(0) @Max(1000) Integer riderDefaultBps,
            @NotNull Boolean riderDefaultEnabled,
            @NotNull @Min(1) @Max(100) Integer riderDailyQuota,
            @NotNull @Min(100) @Max(50_000) Integer riderMaxDistanceMeters,
            @NotNull @Min(5) @Max(240) Integer receiptCodeLockMinutes,
            @NotNull @Min(30) @Max(3600) Integer receiptRegenerateCooldownSeconds,
            @NotNull @Min(1) @Max(30) Integer locationStaleMinutes,
            @NotNull @Min(50) @Max(1000) Integer locationJumpMeters,
            @NotNull @Min(0) @Max(20) Integer urgeMaxPerOrder,
            @NotNull @Min(0) @Max(10_000_000) Long itemValueCeilingMinor,
            @NotBlank @Size(min = 2, max = 500) String changeReason) {
    }

    /** 契约 {@code ErrandConfigPublishRequest}（V98：effectiveAt 缺省 = 立即生效；未来时刻 = 定时生效）。
     * D2 后 approvalId 为可选审计备注（配置发布不在审批中心的订单目标族内）。 */
    public record ErrandConfigPublishRequest(PublicId approvalId, Instant effectiveAt) {
    }

    /** 契约 {@code ErrandConfigRollbackRequest}。approvalId 同 Publish：可选审计备注。 */
    public record ErrandConfigRollbackRequest(@NotNull @Min(1) Integer toVersion,
                                              @NotBlank @Size(min = 2, max = 500) String changeReason,
                                              PublicId approvalId) {
    }

    private static com.feige.v2.commerce.application.ErrandFulfillmentConfigService.ConfigPayload payloadOf(
            ErrandConfigDraftRequest body) {
        return new com.feige.v2.commerce.application.ErrandFulfillmentConfigService.ConfigPayload(
                body.pickupEvidenceReq(), body.pickupEvidenceMin(), body.pickupEvidenceMax(),
                body.deliveryEvidenceReq(), body.deliveryEvidenceMin(), body.deliveryEvidenceMax(),
                body.phoneVisibleMinutes(), body.autoCompleteHours(), body.receiptCodeMaxAttempts(),
                body.evidenceRetentionDays(), body.postSaleWindowDays(), body.riskExempt(),
                body.minFeeMinor(), body.maxFeeMinor(),
                body.quoteBaseFeeMinor(), body.quotePerKmFeeMinor(),
                body.urgeCooldownMinutes(),
                new ErrandOperationSettings(body.acceptWindowMinutes(), body.pickupWindowMinutes(),
                        body.deliveryWindowMinutes(), body.platformCommissionBps(), body.riderDefaultBps(),
                        body.riderDefaultEnabled(), body.riderDailyQuota(), body.riderMaxDistanceMeters(),
                        body.receiptCodeLockMinutes(), body.receiptRegenerateCooldownSeconds(),
                        body.locationStaleMinutes(), body.locationJumpMeters(), body.urgeMaxPerOrder(),
                        body.itemValueCeilingMinor()));
    }

    private static ErrandFulfillmentConfigView configViewOf(
            com.feige.v2.commerce.application.ErrandFulfillmentConfigService.ConfigView view) {
        var payload = view.payload();
        var operations = payload.operations();
        // 出参枚举格过词表闸（必发格域外 500）；闸长在构造实参里（H 段探针口径）。
        return new ErrandFulfillmentConfigView(view.id().uuid(), view.version(),
                AdminStateVocabulary.requireEmitted("ErrandFulfillmentConfigView.status", view.status().name(),
                        view.id()),
                new ErrandFulfillmentConfigPayload(
                        AdminStateVocabulary.requireEmitted("ErrandFulfillmentConfigPayload.pickupEvidenceReq",
                                payload.pickupEvidenceReq(), view.id()),
                        payload.pickupEvidenceMin(), payload.pickupEvidenceMax(),
                        AdminStateVocabulary.requireEmitted("ErrandFulfillmentConfigPayload.deliveryEvidenceReq",
                                payload.deliveryEvidenceReq(), view.id()),
                        payload.deliveryEvidenceMin(), payload.deliveryEvidenceMax(),
                        payload.phoneVisibleMinutes(), payload.autoCompleteHours(),
                        payload.receiptCodeMaxAttempts(), payload.evidenceRetentionDays(),
                        payload.postSaleWindowDays(), payload.riskExempt(),
                        payload.minFeeMinor(), payload.maxFeeMinor(),
                        AdminStateVocabulary.requireEmitted("ErrandFulfillmentConfigPayload.currency",
                                "CNY", view.id()),
                        payload.quoteBaseFeeMinor(), payload.quotePerKmFeeMinor(),
                        payload.urgeCooldownMinutes(),
                        operations.acceptWindowMinutes(), operations.pickupWindowMinutes(),
                        operations.deliveryWindowMinutes(), operations.platformCommissionBps(),
                        operations.riderDefaultBps(), operations.riderDefaultEnabled(),
                        operations.riderDailyQuota(), operations.riderMaxDistanceMeters(),
                        operations.receiptCodeLockMinutes(), operations.receiptRegenerateCooldownSeconds(),
                        operations.locationStaleMinutes(), operations.locationJumpMeters(),
                        operations.urgeMaxPerOrder(), operations.itemValueCeilingMinor()),
                view.changeReason(), view.createdBy().uuid(),
                view.approvedBy() == null ? null : view.approvedBy().uuid(), view.checksum(), view.createdAt(),
                view.publishedAt(), view.effectiveAt());
    }

    private static void requireIdempotency(HttpServletRequest request) {
        if (V2Requests.idempotencyKey(request) == null) {
            throw ErrorCode.VALIDATION_FAILED.of("配置写操作必须携带 Idempotency-Key 头");
        }
    }

    // ------------------------------------------------------------------ 共享参数校验
    // 逐字复制自原 V2AdminErrandController：异常码与文案不变（requireIdempotency 的
    // 既有提示文案也照原样保留，避免可观测面的行为变化）。

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }
}
