package com.feige.v2.web.rest.admin;

import java.math.BigDecimal;
import java.util.List;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.CampusAdminService;
import com.feige.v2.identity.application.CampusAdminService.CampusView;
import com.feige.v2.identity.application.CampusAdminService.CreateCommand;
import com.feige.v2.identity.application.CampusAdminService.UpdateCommand;
import com.feige.v2.identity.application.RequestContext;
import com.feige.v2.identity.domain.School;
import com.feige.v2.identity.domain.SchoolStatus;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 校区（学校/租户）管理（契约 {@code /api/v2/admin/campuses*}，V69）。
 *
 * <p>校区即租户：本控制器是管理端"校区管理"页与右上角学校切换器的数据源。
 * 读路径对全部管理角色开放（校级管理员能看到邻校的名字才能理解平台结构，
 * 但看不到邻校业务数据——那仍由各自的 {@code listWithinTenant} 收窄）；
 * 写路径的权限在 {@link CampusAdminService} 里裁决并落审计。
 *
 * <p>会员切校策略（{@code memberSwitchPolicy}）在这里按校区配置，
 * {@code TenantApplicationService.switchTenant} 在切校动作里执行它：
 * LOCKED 的学校禁止非管理角色切出——绑定即锁定，一个学校的学生不应来回看别的学校。
 */
@RestController
@RequestMapping("/api/v2/admin/campuses")
public class V2AdminCampusController {

    private final CampusAdminService campuses;
    private final com.feige.v2.platform.operation.AdminAuditService adminAudit;

    public V2AdminCampusController(CampusAdminService campuses,
                                   com.feige.v2.platform.operation.AdminAuditService adminAudit) {
        this.campuses = campuses;
        this.adminAudit = adminAudit;
    }

    @GetMapping
    public CampusListView list(HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        return new CampusListView(campuses.list(actor).stream().map(V2AdminCampusController::toView).toList());
    }

    @PostMapping
    public CampusRecord create(@RequestBody @Valid CampusCreateRequest body, HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        CampusView created = campuses.create(actor, V2Requests.context(request),
                new CreateCommand(body.name(), body.memberSwitchPolicy(), body.latitude(), body.longitude()));
        // 与身份侧 school.create 双轨：身份审计记"谁建的"，operation_audit 记管理动作目录行，
        // /admin/audit-logs 按目录码（SCHOOL_CREATE）可查。targetId 用数字租户 ID 字符串。
        adminAudit.record(actor, com.feige.v2.platform.operation.AdminAuditService.SensitiveAction.SCHOOL_CREATE,
                "school", null, "新建校区 " + created.name(), null, null,
                "tenantId=" + created.schoolId() + " 切校策略=" + created.memberSwitchPolicy(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return toView(created);
    }

    @PutMapping("/{tenantId}")
    public CampusRecord update(@PathVariable String tenantId,
                               @RequestBody @Valid CampusUpdateRequest body,
                               HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        // 路径上是契约的 TenantId 线格式（十进制字符串），进领域前显式解析：非法值 400，不冒 500。
        long targetTenantId = V2Wire.tenantId(tenantId);
        if (body.expectedVersion() == null) {
            throw ErrorCode.VALIDATION_FAILED.of("校区变更必须携带 expectedVersion（取自列表视图的 version 字段）");
        }
        // 路径上的学校必须落在可视范围：校级管理员对邻校的请求在进领域前就被挡下。
        V2AdminRequests.requireSchoolInScope(actor, targetTenantId);
        CampusView updated = campuses.update(actor, V2Requests.context(request), new UpdateCommand(targetTenantId,
                body.name(), body.status(), body.memberSwitchPolicy(), body.latitude(), body.longitude(),
                body.expectedVersion(), body.reason()));
        adminAudit.record(actor, com.feige.v2.platform.operation.AdminAuditService.SensitiveAction.SCHOOL_UPDATE,
                "school", null, body.reason(), null, null,
                "tenantId=" + targetTenantId + " v" + updated.version() + " 切校策略=" + updated.memberSwitchPolicy(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return toView(updated);
    }

    public record CampusListView(List<CampusRecord> items) {
    }

    /**
     * 契约 {@code CampusRecord}（V78 起 latitude/longitude 可空可选：NULL = 未配置坐标，
     * 客户端按无坐标不参与就近检测降级，不伪装成 (0, 0)）。
     *
     * <p>对外键名是 {@code tenantId}：契约铁律禁止响应体出现 {@code schoolId}，跨校明细一律以租户
     * ID 呈现（同 {@code TenantStat.tenantId}）；线格式也是契约的 {@code TenantId}（十进制字符串，
     * 由 {@link V2Wire#tenant(long)} 发），值取自领域 {@code School.schoolId()}——领域访问器不改名。
     */
    public record CampusRecord(String tenantId, String code, String name, String status,
                               String memberSwitchPolicy, long memberCount, long version, String createdAt,
                               BigDecimal latitude, BigDecimal longitude) {
    }

    private static CampusRecord toView(CampusView view) {
        return new CampusRecord(V2Wire.tenant(view.schoolId()), view.code(), view.name(),
                AdminStateVocabulary.requireEmitted("CampusRecord.status", view.status()),
                AdminStateVocabulary.requireEmitted("CampusRecord.memberSwitchPolicy",
                        view.memberSwitchPolicy().name()),
                view.memberCount(), view.version(), view.createdAt().toString(),
                view.latitude(), view.longitude());
    }

    public record CampusCreateRequest(@NotBlank @Size(max = 64) String name,
                                      @NotNull School.MemberSwitchPolicy memberSwitchPolicy,
                                      @jakarta.validation.constraints.DecimalMin(value = "-90", message = "纬度范围 -90~90")
                                      @jakarta.validation.constraints.DecimalMax(value = "90") BigDecimal latitude,
                                      @jakarta.validation.constraints.DecimalMin(value = "-180", message = "经度范围 -180~180")
                                      @jakarta.validation.constraints.DecimalMax(value = "180") BigDecimal longitude) {
    }

    public record CampusUpdateRequest(@Size(max = 64) String name,
                                      SchoolStatus status,
                                      School.MemberSwitchPolicy memberSwitchPolicy,
                                      @jakarta.validation.constraints.DecimalMin(value = "-90", message = "纬度范围 -90~90")
                                      @jakarta.validation.constraints.DecimalMax(value = "90") BigDecimal latitude,
                                      @jakarta.validation.constraints.DecimalMin(value = "-180", message = "经度范围 -180~180")
                                      @jakarta.validation.constraints.DecimalMax(value = "180") BigDecimal longitude,
                                      Long expectedVersion,
                                      @NotBlank @Size(max = 512) String reason) {
    }
}
