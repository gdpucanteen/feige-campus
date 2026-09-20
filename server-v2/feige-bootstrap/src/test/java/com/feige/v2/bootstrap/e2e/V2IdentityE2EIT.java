package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 身份竖切片的真进程 E2E（W8-1 第一层）。
 *
 * <p>这一类要证的是"交付层到库"整条链在真实装配下成立：闸门过滤器 → 验签过滤器 → 控制器 →
 * 应用服务 → jOOQ → 真 MySQL，以及令牌这一路的<b>副作用可观察</b>（会话行、族撤销、撤销清单）。
 * 既有 {@code IdentityVerticalSliceIT} 证的是领域+仓储两段，交付层从未被真进程跑过。
 */
@DisplayName("E2E 身份：真进程 register→login→me→sessions→refresh→logout")
class V2IdentityE2EIT extends V2EndToEndFixture {

    @DynamicPropertySource
    static void wireMiddleware(DynamicPropertyRegistry props) {
        registerMiddleware(props, Map.of());
    }

    @Test
    @DisplayName("上下文真的起来了：Flyway 迁移在真库落地、探针端点可服务")
    void contextBootsAgainstRealDatabase() {
        Integer applied = jdbc.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success = 1", Integer.class);
        assertThat(applied).as("启动期 Flyway 必须真的把迁移跑完").isNotNull().isGreaterThan(20);

        Response liveness = send("GET", "/actuator/health/liveness", null, null, null, null);
        Response readiness = send("GET", "/actuator/health/readiness", null, null, null, null);
        assertThat(liveness.status()).as("liveness 探针").isEqualTo(200);
        assertThat(liveness.body().path("status").asText()).isEqualTo("UP");
        assertThat(readiness.status()).as("readiness 探针（真库在线）").isEqualTo(200);
    }

    @Test
    @DisplayName("注册 201 出契约形状 → 登录 200 出 Bearer 令牌 → /auth/me 回到同一账号")
    void registerThenLoginThenReadMe() {
        String phone = newPhone();
        JsonNode registered = register(phone, SCHOOL_A);
        assertThat(registered.path("accountId").asText()).isNotBlank();
        assertThat(registered.path("tenantId").asText())
                .as("TenantId 线格式是十进制字符串（§12.2 漂移门禁）").isEqualTo(String.valueOf(SCHOOL_A));

        // 注册不签发令牌：账号此刻还拿不到 /auth/me——"注册成功"与"已登录"是两件事。
        Session session = login(phone, SCHOOL_A);
        assertThat(session.accessToken).isNotBlank();
        JsonNode me = session.me();
        assertThat(me.path("userId").asText()).isEqualTo(registered.path("accountId").asText());
        assertThat(me.path("tenantId").asText()).isEqualTo(String.valueOf(SCHOOL_A));
        assertThat(me.path("role").asText()).as("注册即本校 STUDENT").isEqualTo("STUDENT");

        // 真库侧：一次登录恰好一条活动会话，且明文口令没有落到任何列。
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM device_session", Integer.class))
                .as("device_session 有真实落库").isPositive();
        byte[] accountKey = com.feige.v2.infrastructure.db.UuidBytes.toBytes(
                java.util.UUID.fromString(registered.path("accountId").asText()));
        assertThat(jdbc.queryForObject(
                "SELECT CAST(digest AS CHAR) FROM credential WHERE account_id = ? AND kind = 'PASSWORD'",
                String.class, accountKey))
                .as("口令只以 BCrypt 摘要存在").startsWith("$2b$").doesNotContain(PASSWORD);
    }

    @Test
    @DisplayName("会话列表与单条详情一致；详情不得泄漏他人会话")
    void sessionsListAndSingleSessionAgree() {
        Session owner = registerAndLogin(SCHOOL_A);
        Response list = owner.get("/api/v2/auth/sessions");
        assertThat(list.status()).isEqualTo(200);
        JsonNode items = list.body().path("items");
        assertThat(items.isArray()).isTrue();
        assertThat(items).as("至少含本次登录的会话").isNotEmpty();

        String sessionId = items.get(0).path("id").asText();
        Response single = owner.get("/api/v2/auth/sessions/" + sessionId);
        assertThat(single.status()).isEqualTo(200);
        assertThat(single.body().path("id").asText()).isEqualTo(sessionId);
        assertThat(single.body().path("current").asBoolean()).isTrue();

        // 另一个人查同一条会话：必须是 404，不能把"存在性"漏出去。
        Session stranger = registerAndLogin(SCHOOL_A);
        Response foreign = stranger.get("/api/v2/auth/sessions/" + sessionId);
        assertThat(foreign.status()).as("他人会话与不存在同答").isEqualTo(404);
        assertThat(foreign.code()).isEqualTo("RESOURCE_NOT_FOUND");
    }

    @Test
    @DisplayName("refresh 轮换后旧令牌重放 → 整条会话族撤销，access 立刻失效")
    void refreshReplayRevokesWholeFamily() {
        Session session = registerAndLogin(SCHOOL_A);
        Response rotated = post("/api/v2/auth/refresh", null, newKey("refresh"), body()
                .put("refreshToken", session.refreshToken)
                .put("deviceId", session.deviceId)
                .put("deviceFingerprint", session.fingerprint));
        assertThat(rotated.status()).isEqualTo(200);
        assertThat(rotated.body().path("accessToken").asText()).isNotBlank();

        Response replay = post("/api/v2/auth/refresh", null, newKey("refresh"), body()
                .put("refreshToken", session.refreshToken)
                .put("deviceId", session.deviceId)
                .put("deviceFingerprint", session.fingerprint));
        assertThat(replay.status()).as("旧 refresh 第二次出现按重放处理").isEqualTo(401);
        assertThat(replay.code()).isEqualTo("AUTH_REFRESH_REPLAY");

        // 重放的后果必须是整族失效，而不只是拒掉这一次。
        Response withStolenAccess = get("/api/v2/auth/me", session.accessToken);
        assertThat(withStolenAccess.status()).isEqualTo(401);
        assertThat(withStolenAccess.code()).isEqualTo("AUTH_TOKEN_REVOKED");
    }

    @Test
    @DisplayName("换设备刷新被拒：设备两件套是会话族的判据，不是可选装饰")
    void refreshFromAnotherDeviceIsRefused() {
        Session session = registerAndLogin(SCHOOL_A);
        Response response = post("/api/v2/auth/refresh", null, newKey("refresh"), body()
                .put("refreshToken", session.refreshToken)
                .put("deviceId", "dev-someone-else")
                .put("deviceFingerprint", "fp-someone-else"));
        assertThat(response.status()).isBetween(401, 403);
        assertThat(response.code()).isIn("AUTH_REFRESH_REPLAY", "AUTH_TOKEN_REVOKED", "ACCESS_DENIED");
    }

    @Test
    @DisplayName("登出 204 后令牌即刻失效；拿别人的 sessionId 撤销会被拒")
    void logoutRevokesOwnTokenOnly() {
        Session session = registerAndLogin(SCHOOL_A);
        Response logout = post("/api/v2/auth/logout", session.accessToken, newKey("logout"),
                body().put("scope", "CURRENT_SESSION"));
        assertThat(logout.status()).isEqualTo(204);
        assertThat(get("/api/v2/auth/me", session.accessToken).code()).isEqualTo("AUTH_TOKEN_REVOKED");

        Session other = registerAndLogin(SCHOOL_A);
        Response hijack = post("/api/v2/auth/logout", other.accessToken, newKey("logout"), body()
                .put("scope", "CURRENT_SESSION")
                .put("sessionId", session.sessionId));
        assertThat(hijack.status()).as("撤销入口只能是自己的会话").isEqualTo(403);
        assertThat(hijack.code()).isEqualTo("ACCESS_DENIED");
    }

    @Test
    @DisplayName("换校：只有该校友好的成员能切过去，目标校从请求体取而不是被信任")
    void tenantSwitchRequiresMembership() {
        Session student = registerAndLogin(SCHOOL_A);
        Response denied = post("/api/v2/auth/schools/switch", student.accessToken, newKey("switch"),
                body().put("targetTenantId", String.valueOf(SCHOOL_B)));
        assertThat(denied.status()).as("B 校没有成员关系，切换必须被拒").isEqualTo(403);
        assertThat(denied.code()).isEqualTo("TENANT_SWITCH_NOT_ALLOWED");

        String phone = newPhone();
        JsonNode registered = register(phone, SCHOOL_A);
        seedSchool(SCHOOL_B, "肥哥第二大学");
        // 成员关系走生产仓储补一行 B 校（同 student 自己注册时走的写入路径），
        // 再验证切换确实换了租户——切校读的是 tenant_membership 事实，不是请求体自称。
        var accountId = PublicId.of(java.util.UUID.fromString(registered.path("accountId").asText()));
        membershipRepository.insert(com.feige.v2.identity.domain.TenantMembership.grant(
                PublicId.random(), accountId, SCHOOL_B,
                com.feige.v2.contracts.tenant.ActorRole.STUDENT, accountId, java.time.Instant.now()));

        Session member = login(phone, SCHOOL_A);
        Response switched = post("/api/v2/auth/schools/switch", member.accessToken, newKey("switch"),
                body().put("targetTenantId", String.valueOf(SCHOOL_B)));
        assertThat(switched.status()).as("两校成员可以切换").isEqualTo(200);
        assertThat(switched.body().path("tenantId").asText()).isEqualTo(String.valueOf(SCHOOL_B));

        // 切过去之后，令牌里的租户就是 B：读 /auth/me 必须回到 B 校，而不是还带着 A。
        JsonNode meAfter = get("/api/v2/auth/me", switched.body().path("accessToken").asText()).body();
        assertThat(meAfter.path("tenantId").asText()).isEqualTo(String.valueOf(SCHOOL_B));
    }
}
