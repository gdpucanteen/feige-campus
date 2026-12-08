package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.commerce.domain.errand.ErrandOperationSettings;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.tx.UnitOfWork;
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
    private final com.feige.v2.commerce.application.SecondhandErrandPricingService secondhandPricing;
    private final AdminAuditService adminAudit;
    private final UnitOfWork unitOfWork;

    public V2AdminErrandConfigController(
            com.feige.v2.commerce.application.ErrandFulfillmentConfigService configs,
            com.feige.v2.commerce.application.SecondhandErrandPricingService secondhandPricing,
            AdminAuditService adminAudit, UnitOfWork unitOfWork) {
        this.configs = Objects.requireNonNull(configs, "configs");
        this.secondhandPricing = Objects.requireNonNull(secondhandPricing, "secondhandPricing");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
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
        return unitOfWork.inTransaction(() -> {
            // 币种闸（V98）：费用区间的币种标注恒 CNY（V2 跑腿费锁 CNY），契约 enum 之外的值 400。
            Invariant.check("CNY".equals(body.currency()), ErrorCode.VALIDATION_FAILED,
                    "费用区间币种只支持 CNY: " + body.currency());
            var previous = configs.published(admin.tenantId()).orElse(null);
            var view = configs.draft(admin.tenantId(), payloadOf(body), body.changeReason().trim(), admin.actorId(),
                    TraceIdFilter.of(request));
            adminAudit.record(admin, AdminAuditService.SensitiveAction.CONFIG_DRAFT_SAVE, "errand_fulfillment_config",
                    view.id(), view.changeReason(), null, configSummary(previous), configSummary(view),
                    V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
            return configViewOf(view);
        });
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
        return unitOfWork.inTransaction(() -> {
            var previous = configs.published(admin.tenantId()).orElse(null);
            var view = configs.publish(admin.tenantId(), draftId, admin.actorId(), body.effectiveAt(),
                    TraceIdFilter.of(request));
            adminAudit.record(admin, AdminAuditService.SensitiveAction.CONFIG_PUBLISH, "errand_fulfillment_config",
                    draftId, view.changeReason(), null,
                    configSummary(previous), configSummary(view, view.status().name(),
                            body.approvalId() == null ? null : body.approvalId().value()),
                    V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
            return configViewOf(view);
        });
    }

    /** 撤销待生效行：SCHEDULED → SUPERSEDED，当前发布不受影响；CONFIG_SCHEDULE_CANCEL 审计。 */
    @PostMapping("/config/scheduled/{id}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancelScheduledConfig(@PathVariable String id,
                                      @RequestBody @Valid ErrandConfigScheduledCancelRequest body,
                                      HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        PublicId rowId = requireId(id);
        unitOfWork.inTransaction(() -> {
            var scheduled = configs.scheduled(admin.tenantId()).stream()
                    .filter(row -> row.id().equals(rowId)).findFirst().orElse(null);
            boolean cancelled = configs.cancelScheduled(admin.tenantId(), rowId, admin.actorId());
            Invariant.check(cancelled, ErrorCode.RESOURCE_NOT_FOUND, "待生效配置不存在或已不在待生效状态: " + rowId);
            adminAudit.record(admin, AdminAuditService.SensitiveAction.CONFIG_SCHEDULE_CANCEL,
                    "errand_fulfillment_config", rowId, body.changeReason().trim(),
                    null, configSummary(scheduled), configSummary(scheduled, "SUPERSEDED"),
                    V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
            return null;
        });
    }

    /** 回滚 = 以历史 payload 发布新版本（不改写旧行）；CONFIG_ROLLBACK 审计。 */
    @PostMapping("/config/rollback")
    @ResponseStatus(HttpStatus.CREATED)
    public ErrandFulfillmentConfigView rollbackErrandConfig(@RequestBody @Valid ErrandConfigRollbackRequest body,
                                                 HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        return unitOfWork.inTransaction(() -> {
            var previous = configs.published(admin.tenantId()).orElse(null);
            var view = configs.rollback(admin.tenantId(), body.toVersion(), body.changeReason().trim(),
                    admin.actorId(), TraceIdFilter.of(request));
            adminAudit.record(admin, AdminAuditService.SensitiveAction.CONFIG_ROLLBACK,
                    "errand_fulfillment_config", view.id(),
                    body.changeReason().trim(), null,
                    configSummary(previous), configSummary(view, view.status().name(),
                            body.approvalId() == null ? null : body.approvalId().value()),
                    V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
            return configViewOf(view);
        });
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

    /** 契约 {@code ErrandConfigScheduledCancelRequest}：取消同样留存操作者提供的理由。 */
    public record ErrandConfigScheduledCancelRequest(@NotBlank @Size(min = 2, max = 500) String changeReason) {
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

    /** 只记配置键值摘要，不携带用户个人信息；包含版本与状态以便对照生命周期前后事实。 */
    private static String configSummary(
            com.feige.v2.commerce.application.ErrandFulfillmentConfigService.ConfigView view) {
        return configSummary(view, view == null ? null : view.status().name());
    }

    private static String configSummary(
            com.feige.v2.commerce.application.ErrandFulfillmentConfigService.ConfigView view, String status) {
        return configSummary(view, status, null);
    }

    private static String configSummary(
            com.feige.v2.commerce.application.ErrandFulfillmentConfigService.ConfigView view,
            String status, String approvalMemo) {
        if (view == null) {
            return null;
        }
        return "version=" + view.version() + ";status=" + status + ";id=" + view.id()
                + ";reason=" + view.changeReason() + ";payload=" + view.payload()
                + (approvalMemo == null ? "" : ";approvalMemo=" + approvalMemo);
    }

    private static void requireIdempotency(HttpServletRequest request) {
        if (V2Requests.idempotencyKey(request) == null) {
            throw ErrorCode.VALIDATION_FAILED.of("配置写操作必须携带 Idempotency-Key 头");
        }
    }

    // ------------------------------------------------------------------ 二手闲置跑腿计价（V164）

    /**
     * 契约 {@code AdminSecondhandErrandPricingConfig}：价目表 + 三个开关 + 审计尾巴。
     *
     * <p>{@code revision = 0} 且 {@code updatedAt/updatedBy} 为空，表示"从未配置、当前是缺省价目表"
     * （≤1kg ¥3、≤3kg ¥5、≤5kg ¥8），前端照缺省值渲染，不要显示成"未启用"。
     */
    public record SecondhandPricingTierView(int tierNo, int maxWeightGrams, long feeMinor) {
    }

    public record SecondhandErrandPricingView(List<SecondhandPricingTierView> tiers, boolean enabled,
                                              String defaultFeeBearer,
                                              int revision, Instant updatedAt, java.util.UUID updatedBy) {
    }

    /** 读：本校当前价目表与开关（缺行回落缺省口径）。 */
    @GetMapping("/secondhand-pricing")
    public SecondhandErrandPricingView getSecondhandPricing(HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        return toView(secondhandPricing.view(admin.tenantId()));
    }

    /**
     * 保存：整份覆盖价目表与开关，revision +1，写 {@code CONFIG_PUBLISH} 审计。
     *
     * <p>档位序号由服务层按重量升序重排成 1..N，后台表单删了中间一档也不会出现序号空洞；
     * 取值域（费用 1 分~200 元、最多 8 档、重量严格递增）由领域构造兜底，越界 422。
     */
    @PostMapping("/secondhand-pricing")
    @ResponseStatus(HttpStatus.CREATED)
    public SecondhandErrandPricingView saveSecondhandPricing(
            @RequestBody @Valid SecondhandErrandPricingRequest body, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        List<com.feige.v2.commerce.domain.errand.SecondhandErrandPricing.WeightPriceTier> tiers =
                new java.util.ArrayList<>(body.tiers().size());
        for (int index = 0; index < body.tiers().size(); index++) {
            SecondhandPricingTierInput tier = body.tiers().get(index);
            // tierNo 是可选字段（契约里就是 Integer）：省略时先按位置补 1..N，服务层随后统一压实，
            // 不能在这里拆箱——null 拆成 int 会变成 500，而不是一条能看懂的校验失败。
            int tierNo = tier.tierNo() == null ? index + 1 : tier.tierNo();
            tiers.add(new com.feige.v2.commerce.domain.errand.SecondhandErrandPricing.WeightPriceTier(
                    tierNo, tier.maxWeightGrams(),
                    com.feige.v2.kernel.money.Money.ofCnyMinor(tier.feeMinor())));
        }
        var next = new com.feige.v2.commerce.domain.errand.SecondhandErrandPricing(
                tiers, body.enabled(),
                com.feige.v2.commerce.domain.errand.SecondhandErrandPricing.FeeBearer.parseOrThrow(
                        body.defaultFeeBearer(),
                        com.feige.v2.commerce.domain.errand.SecondhandErrandPricing.FeeBearer.SELLER));
        var view = secondhandPricing.update(admin.tenantId(), next, admin.actorId(), body.expectedRevision());
        String action = "二手闲置跑腿计价：" + (next.enabled() ? "启用" : "停用")
                + "，" + next.tiers().size() + " 档（最重 " + next.heaviestGrams() / 1000.0 + "kg、最贵 ¥"
                + view.pricing().tiers().stream()
                        .mapToLong(tier -> tier.fee().minor()).max().orElse(0L) / 100.0
                + "），默认" + ("SELLER".equals(next.defaultFeeBearer().name()) ? "卖家承担" : "买家承担")
                + "；超过最重档不给价（提示人工报价）";
        adminAudit.record(admin, AdminAuditService.SensitiveAction.CONFIG_PUBLISH,
                "errand_secondhand_pricing_settings", null, action,
                null, null, "expectedRevision=" + body.expectedRevision() + " revision=" + view.revision(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return toView(view);
    }

    /** 契约 {@code SecondhandErrandPricingTierInput}：一档。序号可省略（服务层会重排）。 */
    public record SecondhandPricingTierInput(Integer tierNo,
                                          @NotNull @Min(1) @Max(1_000_000) Integer maxWeightGrams,
                                          @NotNull @Min(1) @Max(20_000) Long feeMinor) {
    }

    /**
     * 契约 {@code SecondhandErrandPricingRequest}。
     *
     * <p>{@code defaultFeeBearer} 只收 {@code SELLER}/{@code BUYER}：写成自由字符串是为了不和契约里的枚举格
     * 撞门禁，真正的取值校验在领域 {@code FeeBearer#parseOrThrow}（非法值 400，不静默回落）。
     */
    public record SecondhandErrandPricingRequest(
            @NotNull @Size(min = 1, max = 8) List<@Valid SecondhandPricingTierInput> tiers,
            @NotNull Boolean enabled,
            @NotNull @Min(0) Long expectedRevision,
            @NotBlank @Size(max = 16) String defaultFeeBearer) {
    }

    private static SecondhandErrandPricingView toView(
            com.feige.v2.commerce.application.SecondhandErrandPricingService.View view) {
        List<SecondhandPricingTierView> tiers = view.pricing().tiers().stream()
                .map(tier -> new SecondhandPricingTierView(tier.tierNo(), tier.maxWeightGrams(), tier.fee().minor()))
                .toList();
        return new SecondhandErrandPricingView(tiers, view.pricing().enabled(),
                view.pricing().defaultFeeBearer().name(),
                view.revision(), view.updatedAt(),
                view.updatedBy() == null ? null : view.updatedBy().uuid());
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
