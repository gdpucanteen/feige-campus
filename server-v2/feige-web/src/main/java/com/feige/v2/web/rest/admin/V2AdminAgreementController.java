package com.feige.v2.web.rest.admin;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.operation.AgreementDocument;
import com.feige.v2.platform.operation.AgreementService;
import com.feige.v2.web.error.TraceIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * 协议/政策文档管理端（V109）：列表、详情、改写、发布、下线。
 *
 * <p>权限：所有路由走 {@link V2AdminRequests#administrator}（管理角色闸）；状态机
 * 合法性由 {@link AgreementService} 守门（PUBLISHED 行不可直接改写，要先 offline）。
 *
 * <p>审计顺序与内容审核同一口径：领域动作成功 → 写 {@code operation_audit} → 出回执。
 * 理由必填（{@code AdminAuditService.REASON_MINIMUM} = 2 字），docKey 走 afterSummary
 * （targetId 是 PublicId，doc_key 是字符串枚举，不强行塞 UUID）。
 */
@RestController
@RequestMapping("/api/v2/admin")
public class V2AdminAgreementController {

    private static final int REASON_MAX = 200;

    private final AgreementService agreements;
    private final AdminAuditService adminAudit;

    public V2AdminAgreementController(AgreementService agreements, AdminAuditService adminAudit) {
        this.agreements = Objects.requireNonNull(agreements, "agreements");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
    }

    /** 列表：所有已登记 doc_key 的瘦身行（不含正文），按 doc_key 字典序。 */
    @GetMapping("/agreements")
    public AgreementListResponse list(HttpServletRequest request) {
        V2AdminRequests.administrator(request);
        List<AgreementSummaryView> items = agreements.listAll().stream()
                .map(s -> new AgreementSummaryView(
                        AdminStateVocabulary.requireEmitted("AgreementDocumentSummary.docKey", s.docKey()),
                        s.title(),
                        s.version(),
                        AdminStateVocabulary.requireEmitted("AgreementDocumentSummary.status", s.status().name()),
                        s.updatedBy(),
                        s.updatedAt()))
                .toList();
        return new AgreementListResponse(items);
    }

    /** 详情：含正文（富文本 HTML）；doc_key 未登记或行不存在 404。 */
    @GetMapping("/agreements/{docKey}")
    public AgreementDocumentView detail(@PathVariable String docKey, HttpServletRequest request) {
        V2AdminRequests.administrator(request);
        return toView(agreements.getByKey(docKey));
    }

    /**
     * 改写标题/正文/版本。仅 DRAFT/OFFLINE 态允许；PUBLISHED 行 409（先 offline）。
     * 审计动作 {@code AGREEMENT_UPDATE}，理由必填。
     */
    @PutMapping("/agreements/{docKey}")
    public AgreementDocumentView update(@PathVariable String docKey,
                                        @RequestBody @Valid AgreementUpdateRequest body,
                                        HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        AgreementDocument updated = agreements.update(docKey, body.title(), body.content(),
                body.version(), admin.actorId().value());
        adminAudit.record(admin, AdminAuditService.SensitiveAction.AGREEMENT_UPDATE,
                "agreement_document", null, body.reason(), null, null,
                "docKey=" + docKey + " status=" + updated.status() + " version=" + updated.version(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return toView(updated);
    }

    /** 发布：DRAFT 或 OFFLINE → PUBLISHED。审计动作 {@code AGREEMENT_PUBLISH}。 */
    @PostMapping("/agreements/{docKey}/publish")
    public AgreementDocumentView publish(@PathVariable String docKey,
                                         @RequestBody @Valid AgreementStateChangeRequest body,
                                         HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        AgreementDocument updated = agreements.publish(docKey, admin.actorId().value());
        adminAudit.record(admin, AdminAuditService.SensitiveAction.AGREEMENT_PUBLISH,
                "agreement_document", null, body.reason(), null, null,
                "docKey=" + docKey + " status=" + updated.status() + " version=" + updated.version(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return toView(updated);
    }

    /** 下线：PUBLISHED → OFFLINE。审计动作 {@code AGREEMENT_OFFLINE}。 */
    @PostMapping("/agreements/{docKey}/offline")
    public AgreementDocumentView offline(@PathVariable String docKey,
                                         @RequestBody @Valid AgreementStateChangeRequest body,
                                         HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        AgreementDocument updated = agreements.offline(docKey, admin.actorId().value());
        adminAudit.record(admin, AdminAuditService.SensitiveAction.AGREEMENT_OFFLINE,
                "agreement_document", null, body.reason(), null, null,
                "docKey=" + docKey + " status=" + updated.status() + " version=" + updated.version(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return toView(updated);
    }

    // ------------------------------------------------------------------ 契约形状

    /** 列表响应：不含正文。 */
    public record AgreementListResponse(List<AgreementSummaryView> items) {
        public AgreementListResponse {
            items = List.copyOf(items);
        }
    }

    /**
     * 列表行：docKey/title/version/status/operator/updatedAt（与契约 AgreementDocumentSummary 同形）。
     *
     * <p>故意与 {@link AgreementDocumentView} 差一格：列表行用 {@code operator} 而详情行用
     * {@code updatedBy}——H 段出参闸靠字段集定位"这一处发射的是哪一张行"，差一格才不歧义。
     */
    public record AgreementSummaryView(String docKey, String title, String version, String status,
                                       String operator, Instant updatedAt) {
    }

    /** 详情响应（含正文富文本）。 */
    public record AgreementDocumentView(String docKey, String title, String content, String version,
                                        String status, String updatedBy, Instant updatedAt,
                                        Instant createdAt) {
    }

    /** 改写请求：title/content/version + 变更理由（审计用）。 */
    public record AgreementUpdateRequest(
            @NotBlank @Size(max = 128) String title,
            @NotBlank String content,
            @NotBlank @Size(max = 32) String version,
            @NotBlank @Size(min = 2, max = REASON_MAX) String reason) {
    }

    /** 发布/下线请求：只携带审计理由。 */
    public record AgreementStateChangeRequest(
            @NotBlank @Size(min = 2, max = REASON_MAX) String reason) {
    }

    private static AgreementDocumentView toView(AgreementDocument doc) {
        if (doc.status() == null) {
            throw ErrorCode.INTERNAL_ERROR.of("协议文档状态缺失: " + doc.docKey());
        }
        return new AgreementDocumentView(
                AdminStateVocabulary.requireEmitted("AgreementDocument.docKey", doc.docKey()),
                doc.title(),
                doc.content(),
                doc.version(),
                AdminStateVocabulary.requireEmitted("AgreementDocument.status", doc.status().name()),
                doc.updatedBy(),
                doc.updatedAt(),
                doc.createdAt());
    }
}
