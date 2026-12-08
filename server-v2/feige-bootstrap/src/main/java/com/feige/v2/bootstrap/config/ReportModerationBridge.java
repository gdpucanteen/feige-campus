package com.feige.v2.bootstrap.config;

import java.util.Objects;
import java.util.Optional;

import com.feige.v2.content.application.CommandContext;
import com.feige.v2.content.application.ContentApplicationService;
import com.feige.v2.content.application.ContentApplicationService.Moderation;
import com.feige.v2.kernel.id.PublicId;

/**
 * 举报→内容治理聚合链桥（A7b）：举报联动治理此前由 JooqContentModerationAdapter 用 SQL
 * 直改 content.state（旁路缓存失效/搜索镜像/状态事件/作者通知，审查 F10c）。本桥委托
 * ContentApplicationService.moderate ——治理走聚合状态机与完整写侧同步链，与管理端同轨。
 * 详见下方分段补全的 javadoc 与方法体。
 */
public final class ReportModerationBridge implements com.feige.v2.social.port.ContentModerationPort {

    /** 与被替换适配器同一审计码字符串（对账口径不变）。 */
    static final String AUDIT_KIND_COLLAPSE = "social.content-moderation.collapse";
    static final String AUDIT_KIND_HIDE = "social.content-moderation.hide";
    static final String AUDIT_KIND_EXPAND = "social.content-moderation.expand";

    private final org.springframework.beans.factory.ObjectProvider<com.feige.v2.content.application.ContentApplicationService> contentsProvider;
    private final com.feige.v2.social.port.ReportRepository reports;
    private final com.feige.v2.infrastructure.db.JooqAuditTrail auditTrail;
    private final com.feige.v2.kernel.time.TimeProvider time;

    public ReportModerationBridge(org.springframework.beans.factory.ObjectProvider<com.feige.v2.content.application.ContentApplicationService> contentsProvider,
                                  com.feige.v2.social.port.ReportRepository reports,
                                  com.feige.v2.infrastructure.db.JooqAuditTrail auditTrail,
                                  com.feige.v2.kernel.time.TimeProvider time) {
        this.contentsProvider = contentsProvider;
        this.reports = reports;
        this.auditTrail = Objects.requireNonNull(auditTrail, "auditTrail");
        this.time = time;
    }

    @Override
    public boolean requestCollapse(PublicId contentId, PublicId reportId, PublicId actorId, String reason) {
        return moderate(contentId, reportId, actorId, reason, Moderation.HIDE);
    }

    @Override
    public boolean requestHide(PublicId contentId, PublicId reportId, PublicId actorId, String reason) {
        return moderate(contentId, reportId, actorId, reason, Moderation.HIDE);
    }

    @Override
    public boolean requestExpand(PublicId contentId, PublicId reportId, PublicId actorId, String reason) {
        return moderate(contentId, reportId, actorId, reason, Moderation.UNHIDE);
    }

    /** "同一举报链路"校验 + 聚合治理 + 安全事件审计。返回 false = 未生效（与旧 SQL 适配器同语义）。 */
    private boolean moderate(PublicId contentId, PublicId reportId, PublicId actorId, String reason,
                             Moderation moderation) {
        Optional<com.feige.v2.social.domain.Report> report = reports.findById(reportId);
        if (report.isEmpty()
                || report.get().targetType() != com.feige.v2.social.domain.ReactionTargetType.CONTENT
                || !report.get().targetId().equals(contentId)) {
            return false;
        }
        long tenantId = report.get().tenantId();
        try {
            // 延迟解析（ObjectProvider 存句柄、调用期 getObject）：桥若在创建期注入 content 实例，
            // 会与既有 content→social 通知装配（V2ContentConfiguration 的 party 通知桥）构成
            // 循环引用（E2E IT 实测 2026-11-16）——content 装配用 getIfAvailable 拉 social 通知，
            // social 通知经 socialPorts 拉本桥，本桥再拉 content 即闭环。调用期解析时上下文已就绪。
            contentsProvider.getObject().moderate(systemContext(tenantId, actorId), contentId, moderation, reason);
        } catch (com.feige.v2.kernel.error.V2Exception conflict) {
            // 状态机拒绝（已隐藏/已删除/无该迁移边）：false = 未生效，不把治理请求变成举报链路失败。
            return false;
        }
        auditTrail.recordSecurityKind(kindOf(moderation), tenantId, actorId,
                "contentId=" + contentId.value() + ";reportId=" + reportId.value()
                        + ";reason=" + truncate(reason, 256),
                time.now(), null);
        return true;
    }

    private static String kindOf(Moderation moderation) {
        return switch (moderation) {
            case HIDE -> AUDIT_KIND_HIDE;
            case UNHIDE -> AUDIT_KIND_EXPAND;
            default -> AUDIT_KIND_COLLAPSE;
        };
    }

    /** 系统治理上下文：MODERATOR 角色（MODERATE 闸需要 administrative 视角；装配层显式决策）。 */
    private CommandContext systemContext(long tenantId, PublicId actorId) {
        return new CommandContext(
                new com.feige.v2.contracts.tenant.ActiveTenant(actorId, tenantId, tenantId,
                        com.feige.v2.contracts.tenant.ActorRole.MODERATOR, 1L, java.util.Set.of()),
                com.feige.v2.contracts.access.VerificationStatus.VERIFIED, tenantId,
                com.feige.v2.contracts.idempotency.IdempotencyKey.of(PublicId.random().value()),
                "report-moderation-bridge");
    }

    private static String truncate(String value, int max) {
        if (value == null || value.length() <= max) {
            return value;
        }
        return value.substring(0, max);
    }
}
