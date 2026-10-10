package com.feige.v2.web.rest.admin;

import java.util.List;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.AdminPermissionService;
import com.feige.v2.identity.application.AdminPermissionService.RoleView;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.web.security.V2Requests;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 细粒度 RBAC 交付面（V72）：权限目录、自定义角色 CRUD、账号指派。
 *
 * <p>本类的授权不在方法体里——全部端点由 {@code AdminPermissionInterceptor} 按注册表强制：
 * GET 一律 {@code roles.read}，写动作一律 {@code roles.manage}，指派是 {@code roles.assign}。
 * 防提权（角色权限集 ⊆ 操作者本人有效权限）在 {@link AdminPermissionService}，这里只搬上下文。
 */
@RestController
@RequestMapping("/api/v2/admin")
public class V2AdminRoleController {

    private final AdminPermissionService permissions;

    public V2AdminRoleController(AdminPermissionService permissions) {
        this.permissions = permissions;
    }

    // ------------------------------------------------------------------ 请求体（契约形状）

    /** 契约 {@code AdminRoleUpsertRequest}；权限键的目录校验在应用层（错误码带点名）。 */
    public record RoleUpsertRequest(@NotBlank @Size(min = 2, max = 64) String name,
                                    @Size(max = 256) String description,
                                    @Size(max = 16) String status,
                                    @NotEmpty @Size(max = 128) List<String> permissionKeys) {
    }

    /** 契约 {@code AdminRoleAssignRequest}：roleId=null（显式）解除指派，回退内置权限集；
     *  值合法性（UUID 形状/是否属于目标租户）在应用层判，这里不做注解约束。 */
    public record RoleAssignRequest(String roleId) {
    }

    // ------------------------------------------------------------------ 响应体（契约形状）

    public record PermissionOptionView(String key, String label) {
    }

    public record PermissionGroupView(String key, String label, List<PermissionOptionView> items) {
    }

    public record PermissionCatalogView(List<PermissionGroupView> groups) {
    }

    /** 契约 {@code AdminRoleView}；createdAt 仅自定义角色携带（内置无入库事实，契约可选项）。 */
    public record RoleRowView(String roleId, String tenantId, String name, String description,
                              List<String> permissionKeys, boolean builtIn, long memberCount,
                              String status, String createdAt) {

        static RoleRowView of(RoleView view) {
            // roleId/status 对两种行都有值（内置 = 稳定合成 ID + ACTIVE），不存在"读模型说谎"的分支；
            // createdAt 是契约可选项，内置行如实省略。status 走出参闸：域外值就地 500，不带脏数据出门。
            return new RoleRowView(view.roleId().value(),
                    V2Wire.tenant(view.tenantId()), view.name(), view.description(),
                    view.permissionKeys(), view.builtIn(), view.memberCount(),
                    AdminStateVocabulary.requireEmitted("AdminRoleView.status", view.status()),
                    view.createdAt() == null ? null : view.createdAt().toString());
        }
    }

    /** 契约 {@code AdminRoleListResponse}：角色数量有限，一次全给，hasMore 恒 false。 */
    public record RoleListView(List<RoleRowView> items, String nextCursor, boolean hasMore) {
    }

    /** 契约 {@code AdminRoleAssignResult}。 */
    public record RoleAssignResultView(String accountId, String roleId) {
    }

    // ------------------------------------------------------------------ 端点

    @GetMapping("/permissions")
    public PermissionCatalogView permissionCatalog(HttpServletRequest request) {
        V2Requests.tenant(request);
        return new PermissionCatalogView(permissions.catalog().stream()
                .map(group -> new PermissionGroupView(group.key(), group.label(), group.items().stream()
                        .map(option -> new PermissionOptionView(option.key(), option.label()))
                        .toList()))
                .toList());
    }

    @GetMapping("/roles")
    public RoleListView listRoles(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        return new RoleListView(permissions.listRoles(actor).stream().map(RoleRowView::of).toList(),
                null, false);
    }

    @PostMapping("/roles")
    @ResponseStatus(HttpStatus.CREATED)
    public RoleRowView createRole(@RequestBody @Valid RoleUpsertRequest body, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        return RoleRowView.of(permissions.createRole(actor, V2Requests.context(request),
                new AdminPermissionService.UpsertCommand(body.name(), body.description(), body.status(),
                        body.permissionKeys())));
    }

    @PutMapping("/roles/{roleId}")
    public RoleRowView updateRole(@PathVariable String roleId, @RequestBody @Valid RoleUpsertRequest body,
                                  HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        return RoleRowView.of(permissions.updateRole(actor, V2Requests.context(request),
                PublicId.parse(roleId),
                new AdminPermissionService.UpsertCommand(body.name(), body.description(), body.status(),
                        body.permissionKeys())));
    }

    /** 契约 {@code AdminRoleMember} / {@code AdminRoleMemberListResponse}。 */
    public record RoleMemberView(String accountId, String nickname, String tenantId, String assignedAt) {
    }

    public record RoleMemberListView(List<RoleMemberView> items, String nextCursor, boolean hasMore) {
    }

    @GetMapping("/roles/{roleId}/members")
    public RoleMemberListView roleMembers(@PathVariable String roleId,
                                          @org.springframework.web.bind.annotation.RequestParam(required = false) String cursor,
                                          @org.springframework.web.bind.annotation.RequestParam(defaultValue = "20") int limit,
                                          HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        // 上限钳制与契约 Limit 参数同界：一次拉全库的请求不算分页。
        var page = permissions.membersOf(actor, PublicId.parse(roleId), parseCursor(cursor),
                Math.max(1, Math.min(limit, 200)));
        return new RoleMemberListView(page.items().stream()
                .map(member -> new RoleMemberView(member.accountId().value(), member.nickname(),
                        V2Wire.tenant(member.tenantId()), member.assignedAt().toString()))
                .toList(), page.nextCursor(), page.hasMore());
    }

    /** 游标参数解析：缺失/畸形一律 null（首页），上限收在 200（与契约 Limit 参数同界）。 */
    private static PublicId parseCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        return PublicId.parse(cursor);
    }

    /** 契约 {@code AdminAccountRoleView}：roleId/roleName 省略 = 未指派。 */
    public record AccountRoleView(String accountId, String roleId, String roleName) {
    }

    @GetMapping("/users/{accountId}/role")
    public AccountRoleView accountRole(@PathVariable String accountId, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        var view = permissions.assignmentOf(actor, PublicId.parse(accountId));
        return new AccountRoleView(view.accountId().value(),
                view.roleId() == null ? null : view.roleId().value(), view.roleName());
    }

    @DeleteMapping("/roles/{roleId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteRole(@PathVariable String roleId, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        permissions.deleteRole(actor, V2Requests.context(request), PublicId.parse(roleId));
    }

    @PutMapping("/users/{accountId}/role")
    public RoleAssignResultView assignRole(@PathVariable String accountId,
                                           @RequestBody @Valid RoleAssignRequest body,
                                           HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        PublicId roleId = body.roleId() == null || body.roleId().isBlank() ? null : PublicId.parse(body.roleId());
        var result = permissions.assignRole(actor, V2Requests.context(request),
                PublicId.parse(accountId), roleId);
        return new RoleAssignResultView(result.accountId().value(),
                result.roleId() == null ? null : result.roleId().value());
    }
}
