package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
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

    /** 契约 {@code ErrandFulfillmentConfigView}（payload 十二格平铺自 {@code ConfigPayload}）。 */
    public record ErrandFulfillmentConfigView(java.util.UUID id, int version, String status, ErrandFulfillmentConfigPayload payload,
                                   String changeReason, java.util.UUID createdBy, java.util.UUID approvedBy,
                                   String checksum, Instant createdAt, Instant publishedAt) {
    }

    /** 契约 {@code ErrandFulfillmentConfigPayload}。 */
    public record ErrandFulfillmentConfigPayload(String pickupEvidenceReq, int pickupEvidenceMin, int pickupEvidenceMax,
                                    String deliveryEvidenceReq, int deliveryEvidenceMin, int deliveryEvidenceMax,
                                    int phoneVisibleMinutes, int autoCompleteHours, int receiptCodeMaxAttempts,
                                    int evidenceRetentionDays, int postSaleWindowDays, boolean riskExempt) {
    }

    /** 契约 {@code ErrandConfigBoard}：有界集合（当前发布 + 草稿 + 历史），不是游标分页。 */
    public record ErrandConfigBoard(ErrandFulfillmentConfigView published, List<ErrandFulfillmentConfigView> drafts,
                                    List<ErrandFulfillmentConfigView> history) {
    }

    /** 配置看板：当前发布 + 草稿 + 版本历史（最近 50）。 */
    @GetMapping("/config")
    public ErrandConfigBoard getErrandConfig(HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        long tenantId = admin.tenantId();
        return new ErrandConfigBoard(configs.published(tenantId).map(V2AdminErrandConfigController::configViewOf)
                .orElse(null),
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
        var view = configs.draft(admin.tenantId(), payloadOf(body), body.changeReason().trim(), admin.actorId(),
                TraceIdFilter.of(request));
        return configViewOf(view);
    }

    /** 发布草稿：分配新版本号；旧发布行退位 SUPERSEDED；CONFIG_PUBLISH 审计。 */
    @PostMapping("/config/drafts/{id}/publish")
    @ResponseStatus(HttpStatus.CREATED)
    public ErrandFulfillmentConfigView publishErrandConfig(@PathVariable String id,
                                                @RequestBody @Valid ErrandConfigPublishRequest body,
                                                HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        PublicId draftId = requireId(id);
        var view = configs.publish(admin.tenantId(), draftId, admin.actorId(), TraceIdFilter.of(request));
        adminAudit.record(admin, AdminAuditService.SensitiveAction.CONFIG_PUBLISH, "errand_fulfillment_config",
                draftId, "发布履约配置 v" + view.version(), body.approvalId().value(), null,
                "checksum=" + view.checksum(), V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return configViewOf(view);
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
                "回滚到 v" + body.toVersion() + "，发布为 v" + view.version(), body.approvalId().value(), null,
                "checksum=" + view.checksum(), V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return configViewOf(view);
    }

    /** 契约 {@code ErrandConfigDraftRequest}（payload + changeReason 同层）。 */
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
            @NotBlank @Size(min = 2, max = 500) String changeReason) {
    }

    /** 契约 {@code ErrandConfigPublishRequest}。 */
    public record ErrandConfigPublishRequest(@NotNull PublicId approvalId) {
    }

    /** 契约 {@code ErrandConfigRollbackRequest}。 */
    public record ErrandConfigRollbackRequest(@NotNull @Min(1) Integer toVersion,
                                              @NotBlank @Size(min = 2, max = 500) String changeReason,
                                              @NotNull PublicId approvalId) {
    }

    private static com.feige.v2.commerce.application.ErrandFulfillmentConfigService.ConfigPayload payloadOf(
            ErrandConfigDraftRequest body) {
        return new com.feige.v2.commerce.application.ErrandFulfillmentConfigService.ConfigPayload(
                body.pickupEvidenceReq(), body.pickupEvidenceMin(), body.pickupEvidenceMax(),
                body.deliveryEvidenceReq(), body.deliveryEvidenceMin(), body.deliveryEvidenceMax(),
                body.phoneVisibleMinutes(), body.autoCompleteHours(), body.receiptCodeMaxAttempts(),
                body.evidenceRetentionDays(), body.postSaleWindowDays(), body.riskExempt());
    }

    private static ErrandFulfillmentConfigView configViewOf(
            com.feige.v2.commerce.application.ErrandFulfillmentConfigService.ConfigView view) {
        var payload = view.payload();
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
                        payload.postSaleWindowDays(), payload.riskExempt()),
                view.changeReason(), view.createdBy().uuid(),
                view.approvedBy() == null ? null : view.approvedBy().uuid(), view.checksum(), view.createdAt(),
                view.publishedAt());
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
