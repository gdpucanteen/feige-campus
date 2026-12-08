package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.operation.PlatformContactConfigService;
import com.feige.v2.platform.media.MediaApplicationService;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.web.error.TraceIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 平台客服联系方式的管理端（V137）：微信客服二维码（媒体对象）+ 可选公告的读写。
 *
 * <p>保存走乐观锁（expectedVersion），变更理由必填并随动作进 {@code operation_audit}
 * （{@link AdminAuditService#record}，与协议文档 V109 同一范式——本表不落 reason 列，
 * 行内 version/updated_by/updated_at 留最近变更事实）。权限键 {@code contact.manage}
 * 由 {@code AdminPermissionInterceptor} 裁决（本控制器只做角色闸与请求校验）。
 * serviceQrMediaId 服务端校验为合法 PublicId 或 null；绝不在配置里落短时效签名 URL。
 */
@RestController
@RequestMapping("/api/v2/admin")
public class V2AdminContactConfigController {

    /** 公告上限：与 PlatformContactConfigService.MAX_ANNOUNCEMENT / 契约 maxLength 一致。 */
    private static final int ANNOUNCEMENT_MAX = 500;
    private static final int REASON_MAX = 200;

    private final PlatformContactConfigService contactConfig;
    private final AdminAuditService adminAudit;
    private final MediaApplicationService media;
    private final UnitOfWork unitOfWork;

    public V2AdminContactConfigController(PlatformContactConfigService contactConfig,
                                          AdminAuditService adminAudit,
                                          MediaApplicationService media,
                                          UnitOfWork unitOfWork) {
        this.contactConfig = Objects.requireNonNull(contactConfig, "contactConfig");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
        this.media = Objects.requireNonNull(media, "media");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    @GetMapping("/contact-config")
    public AdminContactConfigView get(HttpServletRequest request) {
        V2AdminRequests.administrator(request);
        var resolved = contactConfig.current();
        return AdminContactConfigView.from(resolved);
    }

    @PutMapping("/contact-config")
    public AdminContactConfigView update(@RequestBody @Valid AdminContactConfigUpdateRequest body,
                                         HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        // 领域构造器即校验（非法 mediaId / 公告超长 400），这里不做第二套规则。
        unitOfWork.inTransaction(() -> {
            if (body.serviceQrMediaId() != null) {
                media.requireAdminApprovedMedia(admin, com.feige.v2.kernel.id.PublicId.parse(body.serviceQrMediaId()));
            }
            contactConfig.update(new PlatformContactConfigService.ContactConfig(
                    body.serviceQrMediaId(), body.announcement()), body.expectedVersion(), admin.actorId().value());
            return null;
        });
        // 审计顺序与协议文档同一口径：领域动作成功 → 写 operation_audit → 出回执。
        // targetId 不传（单行哨兵主键不是对外 PublicId）；明细进 afterSummary。
        adminAudit.record(admin, AdminAuditService.SensitiveAction.CONTACT_CONFIG_UPDATE,
                "platform_contact_config", null, body.reason(), null, null,
                "version=" + (body.expectedVersion() + 1)
                        + " serviceQrMediaId=" + (body.serviceQrMediaId() == null ? "cleared" : body.serviceQrMediaId())
                        + " announcementLength=" + (body.announcement() == null ? 0 : body.announcement().strip().length()),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return AdminContactConfigView.from(contactConfig.current());
    }

    /** 契约 {@code AdminContactConfig}（GET/PUT 返回值；version 乐观锁依据）。 */
    public record AdminContactConfigView(String serviceQrMediaId, String announcement,
                                         long version, String updatedBy, Instant updatedAt) {

        static AdminContactConfigView from(PlatformContactConfigService.Resolved resolved) {
            return new AdminContactConfigView(
                    resolved.config().serviceQrMediaId(),
                    resolved.config().announcement(),
                    resolved.version(),
                    // updatedBy 是操作者 PublicId 字符串；从未变更（无行）时为 null
                    resolved.updatedBy(),
                    resolved.updatedAt());
        }
    }

    /**
     * 契约 {@code AdminContactConfigUpdateRequest}：全量替换 + 乐观锁 + 理由（进审计）。
     * serviceQrMediaId/announcement 均可空（null = 清空对应项；两项全空 = 下线客服入口）。
     */
    public record AdminContactConfigUpdateRequest(
            String serviceQrMediaId,
            @Size(max = ANNOUNCEMENT_MAX) String announcement,
            @NotNull Long expectedVersion,
            @NotBlank @Size(min = 2, max = REASON_MAX) String reason) {
    }
}
