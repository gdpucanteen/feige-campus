package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import com.feige.v2.infrastructure.db.UuidBytes;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 细粒度 RBAC 的 **HTTP 全链路** 收口（V72）：真 Spring 上下文 + 真过滤器链 + 真拦截器 +
 * 真库，一层不缺。纵向切片证的是服务与 SQL，本类证的是它们在真实交付面上的组合行为——
 * 请求体按契约字段名进得来、403 信封带得出去、粗闸让路标记在真过滤器链里生效。
 *
 * <p>链路设计刻意让 RBAC 自己完成"从零到管理员"：
 * <ol>
 *   <li>台架账号全是 STUDENT 基础角色——正好证明粗闸衔接（自定义角色持有者可以不是管理角色）；</li>
 *   <li>平台管理员按本文件族的既定口径用 SQL 提升（角色不在令牌 claim 里，改行即生效）；</li>
 *   <li>被指派者不重登：权限解析走库，指派即生效，这也钉住"不用重新登录"这一产品语义。</li>
 * </ol>
 */
@DisplayName("RBAC E2E：建角色 → 指派 → HTTP 放行/拒绝 → 解除 → 回退")
class V2AdminRbacE2EIT extends V2EndToEndFixture {

    @org.springframework.test.context.DynamicPropertySource
    static void wireContainers(org.springframework.test.context.DynamicPropertyRegistry props) {
        registerMiddleware(props, java.util.Map.of());
    }

    /** 平台管理员提升（同族既定口径：只改校行 role，不动 tenant_version 以免作废令牌）。 */
    private void promoteToPlatformAdmin(Session actor) {
        int rows = jdbc.update("UPDATE tenant_membership SET role='PLATFORM_ADMIN'"
                        + " WHERE account_id = ? AND tenant_id = ? AND revoked_at IS NULL",
                UuidBytes.toBytes(UUID.fromString(actor.accountId)), actor.tenantId);
        if (rows != 1) {
            throw new IllegalStateException("提升平台管理员未命中唯一成员关系行（rows=" + rows + "）");
        }
    }

    private ObjectNode upsertBody(String name, String description, List<String> keys) {
        ObjectNode body = body().put("name", name).put("description", description);
        var array = body.putArray("permissionKeys");
        keys.forEach(array::add);
        return body;
    }

    @Test
    @DisplayName("全链：目录 → 建角色 → 指派 → 持键 200/缺键 403 → 回显/成员 → 解除回退 → 删除")
    void fullLifecycleOverHttp() {
        // ── 平台管理员上线（内置权限集全量）
        Session admin = registerAndLogin(SCHOOL_A);
        promoteToPlatformAdmin(admin);

        // 1) my-permissions：BUILTIN 全量，含 users.act
        JsonNode myPerms = get("/api/v2/auth/permissions", admin.accessToken).body();
        assertThat(myPerms.path("source").asText()).isEqualTo("BUILTIN");
        assertThat(myPerms.path("keys").toString()).contains("users.act");
        // permissions 与 keys 等长且带目录标签（V72 标签可读化）
        assertThat(myPerms.path("permissions").size()).isEqualTo(myPerms.path("keys").size());
        assertThat(myPerms.path("permissions").toString()).contains("用户处置");

        // 2) 目录：分组非空且包含 roles.manage 键
        JsonNode catalog = get("/api/v2/admin/permissions", admin.accessToken).body();
        assertThat(catalog.path("groups").isArray()).isTrue();
        assertThat(catalog.path("groups").size()).isGreaterThanOrEqualTo(10);
        assertThat(catalog.toString()).contains("roles.manage");

        // 3) STUDENT 被指派前：打管理端接口 403（粗闸+细闸双闸都拒）
        Session member = registerAndLogin(SCHOOL_A);
        assertThat(get("/api/v2/admin/feedback", member.accessToken).status()).isEqualTo(403);

        // 4) 建角色（契约字段名进得来）
        Response created = post("/api/v2/admin/roles", admin.accessToken, newKey("rbac-create"),
                upsertBody("反馈专员", "只处理反馈工单", List.of("feedback.manage")));
        assertThat(created.status()).as("建角色应 201：%s", created.body()).isEqualTo(201);
        String roleId = created.body().path("roleId").asText();
        assertThat(created.body().path("builtIn").asBoolean()).isFalse();
        assertThat(created.body().path("status").asText()).isEqualTo("ACTIVE");

        // 5) 指派（PUT /admin/users/{accountId}/role）
        ObjectNode assign = body().put("roleId", roleId);
        Response assigned = put("/api/v2/admin/users/" + member.accountId + "/role",
                admin.accessToken, newKey("rbac-assign"), assign);
        assertThat(assigned.status()).as("指派应 200：%s", assigned.body()).isEqualTo(200);

        // 6) 回显：join 带角色名；成员列表带昵称
        JsonNode echo = get("/api/v2/admin/users/" + member.accountId + "/role", admin.accessToken).body();
        assertThat(echo.path("roleId").asText()).isEqualTo(roleId);
        assertThat(echo.path("roleName").asText()).isEqualTo("反馈专员");
        JsonNode members = get("/api/v2/admin/roles/" + roleId + "/members", admin.accessToken).body();
        assertThat(members.path("items").size()).isEqualTo(1);

        // 7) 指派即生效，且无需重新登录：持键 200、缺键 403（DENY 落审计）
        assertThat(get("/api/v2/admin/feedback", member.accessToken).status())
                .as("持 feedback.manage 的自定义角色应放行（基础角色 STUDENT 由粗闸让路标记放行）")
                .isEqualTo(200);
        assertThat(get("/api/v2/admin/users", member.accessToken).status())
                .as("缺 users.read 应 403")
                .isEqualTo(403);

        // 8) 停用角色 → 解析回退内置（缓存 30s：E2E 里直接验证状态翻转为 DISABLED 生效）
        Response disabled = put("/api/v2/admin/roles/" + roleId, admin.accessToken, newKey("rbac-disable"),
                upsertBody("反馈专员", "只处理反馈工单", List.of("feedback.manage"))
                        .put("status", "DISABLED"));
        assertThat(disabled.status()).as("停用应 200：%s", disabled.body()).isEqualTo(200);
        assertThat(disabled.body().path("status").asText()).isEqualTo("DISABLED");

        // 9) 有成员的角色不可删（409）；解除指派后可删（204）
        Response deleteWithMembers = delete("/api/v2/admin/roles/" + roleId,
                admin.accessToken, newKey("rbac-del-1"));
        assertThat(deleteWithMembers.status()).as("有在册成员删除应 409：%s", deleteWithMembers.body())
                .isEqualTo(409);

        Response cleared = put("/api/v2/admin/users/" + member.accountId + "/role",
                admin.accessToken, newKey("rbac-clear"), body().putNull("roleId"));
        assertThat(cleared.status()).as("解除指派应 200：%s", cleared.body()).isEqualTo(200);
        assertThat(cleared.body().has("roleId")).as("解除后 roleId 应省略（回退内置权限集）").isFalse();

        Response deleted = delete("/api/v2/admin/roles/" + roleId, admin.accessToken, newKey("rbac-del-2"));
        assertThat(deleted.status()).as("删除应 204").isEqualTo(204);

        // 10) 解除后回退内置：member 的 feedback 访问重新被拒
        assertThat(get("/api/v2/admin/feedback", member.accessToken).status())
                .as("解除指派后回退 STUDENT 内置（空集）应 403")
                .isEqualTo(403);
    }
}
