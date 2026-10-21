package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.ErrandApplicationService.ErrandUserProfile;
import com.feige.v2.commerce.application.ErrandContactService;
import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.rest.admin.V2AdminErrandOrderController.AdminErrandOrderRow;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户跑腿档案投影（E09，{@code GET /api/v2/admin/users/{id}/errand-profile}）。
 *
 * <p>单独成控制器只因路径归属：管理端用户维度的路由挂在 {@code /api/v2/admin/users} 下，
 * 与 {@link V2AdminErrandOrderController} 的 {@code /api/v2/admin/errand} 前缀不同源；投影所需的
 * 骑手切片/计数/最近订单走 {@link ErrandApplicationService#userProfile}，联系方式半区走
 * {@link ErrandContactService#profileContact}（只有脱敏号与绑定事实），最近订单的行形状与
 * 出参闸复用 {@link V2AdminErrandOrderController#rowOf}——档案里出现的订单行必须和工作台列表逐字同形。
 *
 * <p>敏感口径与联系方式查看同款：capability（管理角色）+ 理由（2–200，契约与
 * {@code AdminAuditService.REASON_MINIMUM} 同源）+ {@code operation_audit} 一行
 * （{@code ERRAND_PROFILE_VIEW}，targetType {@code account}）。响应里只有脱敏号；
 * 真实号码的出口仍然只有订单联系方式那一个端点。租户口径取 {@code admin.tenantId()}：
 * 平台管理员也不跨校（与工作台同轮口径），档案没有跨校读取通道。
 */
@RestController
@RequestMapping("/api/v2/admin/users")
public class V2AdminErrandProfileController {

    private static final int REASON_MAX_LENGTH = 200;

    private final ErrandApplicationService errands;
    private final ErrandContactService contacts;
    private final AdminAuditService adminAudit;
    private final com.feige.v2.content.port.AuthorQueryPort authors;

    public V2AdminErrandProfileController(ErrandApplicationService errands,
                                          ErrandContactService contacts,
                                          AdminAuditService adminAudit,
                                          com.feige.v2.content.port.AuthorQueryPort authors) {
        this.errands = Objects.requireNonNull(errands, "errands");
        this.contacts = Objects.requireNonNull(contacts, "contacts");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
        this.authors = Objects.requireNonNull(authors, "authors");
    }

    /** 用户跑腿档案：骑手切片 + 五项计数 + 最近 5 单；一行 {@code operation_audit}。 */
    @GetMapping("/{id}/errand-profile")
    public AdminErrandUserProfile getAdminUserErrandProfile(@PathVariable String id,
                                                            @RequestParam(required = false) String reason,
                                                            HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        long tenantId = admin.tenantId();
        PublicId userId = requireUserId(id);
        requireReason(reason);

        // 敏感读取在前、审计紧随其后（与联系方式查看同款顺序）；投影里没有真实号码可漏。
        ErrandUserProfile profile = errands.userProfile(tenantId, userId);
        ErrandContactService.ProfileContact contact = contacts.profileContact(tenantId, userId);
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.ERRAND_PROFILE_VIEW,
                "account", userId, reason, null, null,
                "errandProfile published=" + profile.errandStats().publishedCount()
                        + ",ridden=" + profile.errandStats().riddenCount()
                        + ",rider=" + (profile.rider() == null ? "NONE" : profile.rider().state().name()),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return viewOf(profile, contact, tenantId, entry.occurredAt());
    }

    // ------------------------------------------------------------------ 契约形状（响应）

    /**
     * 契约 {@code AdminErrandUserProfile}。{@code tenantId} 是当前安全租户（{@code admin.tenantId()}）的字符串线格式（契约 TenantId），
     * 不是账号归属——档案的每一次读取都以本校口径收窄。
     */
    public record AdminErrandUserProfile(UUID userId, String handle, String tenantId, String maskedPhone,
                                         boolean phoneBound, RiderView rider, ErrandStatsView errandStats,
                                         List<AdminErrandOrderRow> recentOrders, Instant auditedAt) {
    }

    /** 契约 {@code AdminErrandUserProfile.rider}：无档案行时整格 {@code null}（不伪造 NONE 行）。 */
    public record RiderView(String state, String qualificationLevel, Instant suspendedUntil) {
    }

    /** 契约 {@code AdminErrandUserErrandStats}。 */
    public record ErrandStatsView(int publishedCount, int riddenCount, int completedAsPublisher,
                                  int completedAsRider, int disputesOpened) {
    }

    // ------------------------------------------------------------------ 映射

    private AdminErrandUserProfile viewOf(ErrandUserProfile profile, ErrandContactService.ProfileContact contact,
                                          long tenantId, Instant auditedAt) {
        // rider.state / qualificationLevel 来自封闭领域枚举（RiderProfile.State / RiderQualification.Level），
        // 值由构造期收敛；对应的契约出参枚举格登记（AdminStateVocabulary.EMITTED）与契约落地同一批提交，
        // 提前登记会被 contract-sync 的 EMIT_CELL_STALE 判为指向不存在的坐标。
        // 出参枚举格过词表闸（H 段口径）：与骑手列表行同一枚值域（AdminRiderRow.state/qualificationLevel）。
        RiderView rider = profile.rider() == null ? null : new RiderView(
                AdminStateVocabulary.requireEmitted("AdminRiderRow.state",
                        profile.rider().state().name(), profile.userId()),
                profile.rider().qualificationLevel() == null ? null
                        : AdminStateVocabulary.emitOrOmit("AdminRiderRow.qualificationLevel",
                                profile.rider().qualificationLevel().name()),
                profile.rider().suspendedUntil());
        return new AdminErrandUserProfile(profile.userId().uuid(),
                authors.findAuthor(profile.userId()).map(AuthorSnapshot::handle).orElse(null),
                String.valueOf(tenantId), contact.maskedPhone(), contact.phoneBound(), rider,
                new ErrandStatsView(profile.errandStats().publishedCount(), profile.errandStats().riddenCount(),
                        profile.errandStats().completedAsPublisher(), profile.errandStats().completedAsRider(),
                        profile.errandStats().disputesOpened()),
                profile.recentOrders().stream().map(V2AdminErrandOrderController::rowOf).toList(), auditedAt);
    }

    // ------------------------------------------------------------------ 私有

    private static PublicId requireUserId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }

    /** 理由下限与 {@code AdminAuditService.REASON_MINIMUM} 同源；超长同样当场 400（不进审计、不读档案）。 */
    private static void requireReason(String reason) {
        if (reason == null || reason.trim().length() < AdminAuditService.REASON_MINIMUM
                || reason.trim().length() > REASON_MAX_LENGTH) {
            throw ErrorCode.VALIDATION_FAILED.of("reason 必填且长度必须落在 "
                    + AdminAuditService.REASON_MINIMUM + "~" + REASON_MAX_LENGTH);
        }
    }
}
