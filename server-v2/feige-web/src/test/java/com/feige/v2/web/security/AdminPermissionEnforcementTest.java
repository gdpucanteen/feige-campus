package com.feige.v2.web.security;

import java.util.Set;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.AdminPermissionService;
import com.feige.v2.identity.application.AdminPermissionCatalog;
import com.feige.v2.identity.domain.TokenClaims;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 细粒度权限闸的端到端强制（V72）：真拦截器 + 真注册表 + 替身解析服务。
 *
 * <p>这里钉的是注册表不变量之外的行为面：
 * <ul>
 *   <li>持有键 → 放行，且 CUSTOM 来源打上粗闸让路标记（基础角色非管理角色也能进管理端）；</li>
 *   <li>缺键 → 403 ACCESS_DENIED 点名键，处理器不被触碰；</li>
 *   <li>BUILTIN 来源即使放行也不打标（粗闸口径不变，版主/财务不被错误提权）；</li>
 *   <li>未注册路径 → 拦截器直接放行，判定权交回既有粗闸。</li>
 *   <li>路径坐标：注册表匹配的是<b>解码并剥掉段参数</b>后的路径（与 MVC 找 handler 用同一把尺），
 *       {@code %72oles}、{@code roles;x=1} 这类形状不能再靠"未命中"混成放行；而 {@code %2F}
 *       与畸形转义这类可疑编码形状一律拒绝，不交回粗闸。</li>
 * </ul>
 */
@DisplayName("AdminPermissionInterceptor：端到端强制")
class AdminPermissionEnforcementTest {

    private static final PublicId ACTOR = PublicId.random();

    /** 版主的全部权限键：与 {@code AdminPermissionCatalog} 里 forum.* 四枚一致。 */
    private static final Set<String> MODERATOR_KEYS =
            Set.of("forum.contents", "forum.reports", "forum.topics", "forum.boards");

    @RestController
    static class ProbeController {

        @GetMapping("/api/v2/admin/contents")
        String contents() {
            return "contents-ok";
        }

        @GetMapping("/api/v2/admin/users")
        String users() {
            return "users-ok";
        }

        /** 角色表：细闸规则 GET /api/v2/admin/roles/** → roles.read，版主没有这枚键。 */
        @GetMapping("/api/v2/admin/roles")
        String roles() {
            return "roles-ok";
        }

        /** 页面列表：发布与装修共用的读入口（双键规则）。 */
        @GetMapping("/api/v2/admin/pages")
        String pages() {
            return "pages-ok";
        }

        @GetMapping("/api/v2/admin/errand/orders/{id}/handoff/history")
        String errandHandoffHistory(@PathVariable String id) {
            return "handoff-history-ok:" + id;
        }

        @GetMapping("/api/v2/admin/errand/riders/{id}/finance")
        String errandRiderFinance(@PathVariable String id) {
            return "finance-ok:" + id;
        }

        @GetMapping("/api/v2/admin/schools/{id}/access-policy/workspace")
        String schoolPolicyWorkspace() { return "policy"; }

        @GetMapping("/api/v2/admin/agreements/{docKey}")
        String agreement(@PathVariable String docKey) { return "agreement:" + docKey; }

        @org.springframework.web.bind.annotation.PutMapping("/api/v2/admin/agreements/{docKey}")
        String updateAgreement(@PathVariable String docKey) { return "updated:" + docKey; }

        @org.springframework.web.bind.annotation.PostMapping("/api/v2/admin/agreements/{docKey}/schedule")
        String scheduleAgreement(@PathVariable String docKey) { return "scheduled:" + docKey; }

        @org.springframework.web.bind.annotation.PostMapping(
                "/api/v2/admin/agreements/{docKey}/schedule/{scheduleId}/cancel")
        String cancelAgreementSchedule(@PathVariable String docKey, @PathVariable String scheduleId) {
            return "cancelled:" + docKey + ":" + scheduleId;
        }

        @org.springframework.web.bind.annotation.PostMapping("/api/v2/admin/schools/{id}/access-policy/workspace/preview")
        String previewSchoolPolicy() { return "preview"; }

        @GetMapping("/api/v2/health/probe")
        String health() {
            return "health-ok";
        }
    }

    @Test
    @DisplayName("全局协议读写分权：读键不允许 PUT，发布键允许 PUT")
    void globalAgreementWriteRequiresPublishPermission() throws Exception {
        loginAs(ActorRole.STUDENT);
        when(permissions.effectivePermissions(any()))
                .thenReturn(new AdminPermissionService.EffectivePermissions(
                        Set.of("miniapp.agreements"), "CUSTOM", PublicId.random(), "协议查看"));
        mvc.perform(get("/api/v2/admin/agreements/USER_AGREEMENT")).andExpect(status().isOk());
        mvc.perform(put("/api/v2/admin/agreements/USER_AGREEMENT"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.containsString("miniapp.agreements.publish")));

        when(permissions.effectivePermissions(any()))
                .thenReturn(new AdminPermissionService.EffectivePermissions(
                        Set.of("miniapp.agreements.publish"), "CUSTOM", PublicId.random(), "协议发布"));
        mvc.perform(put("/api/v2/admin/agreements/USER_AGREEMENT")).andExpect(status().isOk());
    }

    @Test
    void scheduledAgreementWritesRequirePublishPermission() throws Exception {
        loginAs(ActorRole.STUDENT);
        when(permissions.effectivePermissions(any()))
                .thenReturn(new AdminPermissionService.EffectivePermissions(
                        Set.of("miniapp.agreements"), "CUSTOM", PublicId.random(), "协议查看"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v2/admin/agreements/TRADING_RULES/schedule"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.containsString("miniapp.agreements.publish")));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v2/admin/agreements/TRADING_RULES/schedule/abc/cancel"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.containsString("miniapp.agreements.publish")));
    }

    private AdminPermissionService permissions;
    private com.feige.v2.identity.port.AuditTrailPort audit;
    private com.feige.v2.kernel.time.TimeProvider time;
    private AdminPermissionInterceptor interceptor;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        permissions = mock(AdminPermissionService.class);
        // deny() 是接口 default 方法：纯 mock 会把它拦截掉、record 永远不被调用——
        // 用 CALLS_REAL_METHODS 让真实 deny 逻辑执行，再把抽象的 record 打成桩接 captor。
        audit = mock(com.feige.v2.identity.port.AuditTrailPort.class,
                org.mockito.Mockito.withSettings().defaultAnswer(
                        org.mockito.Answers.CALLS_REAL_METHODS));
        org.mockito.Mockito.doNothing().when(audit).record(
                org.mockito.ArgumentMatchers.any());
        time = mock(com.feige.v2.kernel.time.TimeProvider.class);
        when(time.now()).thenReturn(java.time.Instant.parse("2026-10-09T00:00:00Z"));
        interceptor = new AdminPermissionInterceptor(permissions, audit, time);
        mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders
                .standaloneSetup(new ProbeController())
                .addInterceptors(interceptor)
                .setControllerAdvice(new com.feige.v2.web.error.RestErrorHandler())
                .build();
    }

    @AfterEach
    void tearDown() {
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }

    private void loginAs(ActorRole role) {
        ActiveTenant tenant = new ActiveTenant(ACTOR, 101L, 101L, role, 1L, null);
        TokenClaims claims = new TokenClaims("token-1", ACTOR, PublicId.random(), 101L, 1L, 1L,
                role, java.time.Instant.parse("2026-10-09T00:00:00Z"),
                java.time.Instant.parse("2026-10-09T00:15:00Z"));
        org.springframework.security.core.context.SecurityContextHolder.getContext()
                .setAuthentication(new V2Principal(tenant, claims));
    }

    @Test
    @DisplayName("页面列表：发布键或装修键任一即可读；两个都没有 403 且点名需要的键")
    void pageListAcceptsEitherPublisherOrEditorKey() throws Exception {
        loginAs(ActorRole.STUDENT);

        when(permissions.effectivePermissions(any()))
                .thenReturn(new AdminPermissionService.EffectivePermissions(
                        Set.of("miniapp.editor"), "CUSTOM", PublicId.random(), "装修"));
        mvc.perform(get("/api/v2/admin/pages")).andExpect(status().isOk());

        when(permissions.effectivePermissions(any()))
                .thenReturn(new AdminPermissionService.EffectivePermissions(
                        Set.of("miniapp.pages"), "CUSTOM", PublicId.random(), "发布"));
        mvc.perform(get("/api/v2/admin/pages")).andExpect(status().isOk());

        when(permissions.effectivePermissions(any()))
                .thenReturn(new AdminPermissionService.EffectivePermissions(
                        Set.of("forum.contents"), "CUSTOM", PublicId.random(), "版主"));
        mvc.perform(get("/api/v2/admin/pages"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.containsString("miniapp.pages")));
    }

    @Test
    @DisplayName("CUSTOM 持键放行并打粗闸让路标记；缺键 403 且处理器不被触碰")
    void customRoleEnforcement() throws Exception {
        loginAs(ActorRole.STUDENT);
        when(permissions.effectivePermissions(any()))
                .thenReturn(new AdminPermissionService.EffectivePermissions(
                        Set.of("forum.contents"), "CUSTOM", PublicId.random(), "客服专员"));

        // 持有 forum.contents：放行 + 打标
        mvc.perform(get("/api/v2/admin/contents"))
                .andExpect(status().isOk())
                .andExpect(result -> assertThat(
                        result.getRequest().getAttribute(AdminPermissionInterceptor.ATTR_CUSTOM_ROLE))
                        .isEqualTo(Boolean.TRUE));

        // 缺 users.read：403 点名键；处理器不被触碰（users-ok 不出现）；拒绝落 DENY 审计
        mvc.perform(get("/api/v2/admin/users"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("users.read")));

        org.mockito.ArgumentCaptor<com.feige.v2.identity.port.AuditTrailPort.Fact> deny =
                org.mockito.ArgumentCaptor.forClass(com.feige.v2.identity.port.AuditTrailPort.Fact.class);
        org.mockito.Mockito.verify(audit).record(deny.capture());
        org.assertj.core.api.Assertions.assertThat(deny.getValue().action())
                .isEqualTo("identity.permission.denied");
        org.assertj.core.api.Assertions.assertThat(deny.getValue().outcome())
                .isEqualTo(com.feige.v2.identity.port.AuditTrailPort.Outcome.DENIED);
    }

    @Test
    @DisplayName("骑手跨订单资金汇总要求 trade.orders；缺权时在控制器执行前拒绝")
    void riderFinanceSummaryRequiresTradeOrders() throws Exception {
        loginAs(ActorRole.STUDENT);
        String path = "/api/v2/admin/errand/riders/0197abc/finance";
        when(permissions.effectivePermissions(any()))
                .thenReturn(new AdminPermissionService.EffectivePermissions(
                        Set.of("errand.orders"), "CUSTOM", PublicId.random(), "跑腿调度员"));
        mvc.perform(get(path)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("trade.orders")));
        when(permissions.effectivePermissions(any()))
                .thenReturn(new AdminPermissionService.EffectivePermissions(
                        Set.of("trade.orders"), "CUSTOM", PublicId.random(), "财务查看员"));
        mvc.perform(get(path)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("BUILTIN 放行不打标（版主的粗闸口径不被细闸改变）")
    void builtInPassDoesNotSetAttribute() throws Exception {
        loginAs(ActorRole.MODERATOR);
        when(permissions.effectivePermissions(any()))
                .thenReturn(AdminPermissionService.EffectivePermissions.builtIn(Set.of("forum.contents")));

        mvc.perform(get("/api/v2/admin/contents"))
                .andExpect(status().isOk())
                .andExpect(result -> assertThat(
                        result.getRequest().getAttribute(AdminPermissionInterceptor.ATTR_CUSTOM_ROLE)).isNull());
    }

    @Test
    void schoolPolicyWorkspaceAndPreviewRequireAccessPolicyPermission() throws Exception {
        loginAs(ActorRole.STUDENT);
        when(permissions.effectivePermissions(any())).thenReturn(new AdminPermissionService.EffectivePermissions(
                Set.of("forum.contents"), "CUSTOM", PublicId.random(), "内容管理"));
        mvc.perform(get("/api/v2/admin/schools/101/access-policy/workspace"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                "/api/v2/admin/schools/101/access-policy/workspace/preview"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    @DisplayName("后台交接历史必须同时持有订单和敏感位置权限")
    void errandHandoffHistoryRequiresOrderPermission() throws Exception {
        loginAs(ActorRole.STUDENT);
        when(permissions.effectivePermissions(any()))
                .thenReturn(new AdminPermissionService.EffectivePermissions(
                        Set.of("errand.riders"), "CUSTOM", PublicId.random(), "骑手管理员"));

        mvc.perform(get("/api/v2/admin/errand/orders/0197abc/handoff/history"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("errand.orders")));

        when(permissions.effectivePermissions(any()))
                .thenReturn(new AdminPermissionService.EffectivePermissions(
                        Set.of("errand.orders"), "CUSTOM", PublicId.random(), "订单值班员"));
        mvc.perform(get("/api/v2/admin/errand/orders/0197abc/handoff/history"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        when(permissions.effectivePermissions(any()))
                .thenReturn(new AdminPermissionService.EffectivePermissions(
                        Set.of("errand.orders", AdminPermissionCatalog.ERRAND_LOCATION),
                        "CUSTOM", PublicId.random(), "订单值班员"));
        mvc.perform(get("/api/v2/admin/errand/orders/0197abc/handoff/history"))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("未注册路径直接放行，判定权交回既有粗闸")
    void unregisteredPathPassesThrough() throws Exception {
        loginAs(ActorRole.STUDENT);
        mvc.perform(get("/api/v2/health/probe"))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("缺登录态：注册表命中的路径 401（TENANT_CONTEXT_MISSING），不泄露键信息")
    void missingPrincipalIs401() throws Exception {
        when(permissions.effectivePermissions(any()))
                .thenReturn(AdminPermissionService.EffectivePermissions.builtIn(Set.of("forum.contents")));
        mvc.perform(get("/api/v2/admin/contents"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(ErrorCode.TENANT_CONTEXT_MISSING.name()));
    }

    @Test
    @DisplayName("路径坐标：解码 + 剥段参数后才算命中规则；%2F 不许变成段边界")
    void canonicalizeSharesTheHandlerCoordinate() {
        // %72='r'：规范化必须落到 MVC 真正会路由到的那条路径上
        String decoded = AdminPermissionInterceptor.canonicalize("/api/v2/admin/%72oles");
        assertThat(decoded).isEqualTo("/api/v2/admin/roles");
        assertThat(AdminPermissionInterceptor.requiredKey("GET", decoded))
                .as("解码后细闸真的上膛（roles.read），不是仍然未命中")
                .isNotNull()
                .isEqualTo("roles.read");

        // 段参数（矩阵变量）在容器侧不进路径匹配，这里同样先剥掉
        assertThat(AdminPermissionInterceptor.canonicalize("/api/v2/admin/roles;x=1"))
                .isEqualTo("/api/v2/admin/roles");

        // 关键反例：先解码再切分的话 %2F 就成了新的段边界——分隔符注入必须挡住
        String injected = AdminPermissionInterceptor.canonicalize("/api/v2/admin/%2Froles");
        assertThat(injected).isNotEqualTo("/api/v2/admin/roles");
        assertThat(AdminPermissionInterceptor.requiredKey("GET", injected)).isNull();

        // 编码出来的点段不折成真实回退：段数与容器一致（折了就会落到另一条更弱的规则上）
        assertThat(AdminPermissionInterceptor.canonicalize("/api/v2/admin/users/%2E%2E/feedback"))
                .isEqualTo("/api/v2/admin/users/../feedback");

        // 多字节 UTF-8 照常解出，不依赖容器之外的解码宽度
        assertThat(AdminPermissionInterceptor.canonicalize("/api/v2/admin/media/%E4%B8%AD"))
                .isEqualTo("/api/v2/admin/media/中");

        // 畸形转义抛错（由 preHandle 翻成拒绝），绝不"解成什么算什么"地放行
        assertThatThrownBy(() -> AdminPermissionInterceptor.canonicalize("/api/v2/admin/%2roles"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AdminPermissionInterceptor.canonicalize("/api/v2/admin/%"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AdminPermissionInterceptor.canonicalize("/api/v2/admin/%FF%FE"))
                .as("转义合法但不是 UTF-8 编码的字节序列，同样按畸形拒绝")
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("编码绕过：版主用 %72oles 撞角色表 → 403 ACCESS_DENIED 并留 DENY 痕")
    void encodedTargetPathIsDeniedNotPassedThrough() throws Exception {
        loginAs(ActorRole.MODERATOR);
        when(permissions.effectivePermissions(any()))
                .thenReturn(AdminPermissionService.EffectivePermissions.builtIn(MODERATOR_KEYS));

        // URI 重载不做模板转义：走 String 重载的话 MockMvc 会把 '%' 自己编成 '%25'，用例就测不到绕过
        mvc.perform(get(java.net.URI.create("/api/v2/admin/%72oles")))
                // 前提自检：拦截器读到的必须是未解码的原始 URI，否则这条用例测的不是编码绕过
                .andExpect(result -> assertThat(result.getRequest().getRequestURI()).contains("%72"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"))
                .andExpect(jsonPath("$.message")
                        .value(org.hamcrest.Matchers.containsString("roles.read")))
                // 角色表的内容一个字节都不能出去
                .andExpect(result -> assertThat(result.getResponse().getContentAsString())
                        .doesNotContain("roles-ok"));

        org.mockito.ArgumentCaptor<com.feige.v2.identity.port.AuditTrailPort.Fact> deny =
                org.mockito.ArgumentCaptor.forClass(com.feige.v2.identity.port.AuditTrailPort.Fact.class);
        org.mockito.Mockito.verify(audit).record(deny.capture());
        assertThat(deny.getValue()).isInstanceOfSatisfying(
                com.feige.v2.identity.port.AuditTrailPort.AuditFact.class,
                fact -> {
                    assertThat(fact.action()).isEqualTo("identity.permission.denied");
                    assertThat(fact.outcome())
                            .isEqualTo(com.feige.v2.identity.port.AuditTrailPort.Outcome.DENIED);
                    // 痕上记解码后的真实目标，排查者不用自己再解一遍编码
                    assertThat(fact.targetId()).isEqualTo("/api/v2/admin/roles");
                });
    }

    @Test
    @DisplayName("preHandle：解码后命中的规则真的咬住——%72oles 与 roles;x=1 都按 roles.read 拒")
    void encodedShapesResolveToTheMappedRule() {
        loginAs(ActorRole.MODERATOR);
        when(permissions.effectivePermissions(any()))
                .thenReturn(AdminPermissionService.EffectivePermissions.builtIn(MODERATOR_KEYS));

        for (String requestUri : java.util.List.of("/api/v2/admin/%72oles", "/api/v2/admin/roles;x=1")) {
            assertThatThrownBy(() -> interceptor.preHandle(forged("GET", requestUri),
                    new MockHttpServletResponse(), new Object()))
                    .as("%s 必须按 /api/v2/admin/roles 那条规则裁决", requestUri)
                    .isInstanceOfSatisfying(V2Exception.class, ex -> {
                        assertThat(ex.errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED);
                        assertThat(ex.detail()).contains("roles.read");
                    });
        }

        // 两条都被拒绝留痕，且记的是同一个真实目标
        org.mockito.ArgumentCaptor<com.feige.v2.identity.port.AuditTrailPort.Fact> deny =
                org.mockito.ArgumentCaptor.forClass(com.feige.v2.identity.port.AuditTrailPort.Fact.class);
        org.mockito.Mockito.verify(audit, org.mockito.Mockito.times(2)).record(deny.capture());
        assertThat(deny.getAllValues()).hasSize(2).allSatisfy(fact ->
                assertThat(((com.feige.v2.identity.port.AuditTrailPort.AuditFact) fact).targetId())
                        .isEqualTo("/api/v2/admin/roles"));
    }

    @Test
    @DisplayName("preHandle：可疑编码形状不再 fail-open；普通未登记路径仍交回粗闸")
    void suspiciousEncodingShapesAreRefusedAtPreHandle() {
        loginAs(ActorRole.MODERATOR);
        when(permissions.effectivePermissions(any()))
                .thenReturn(AdminPermissionService.EffectivePermissions.builtIn(MODERATOR_KEYS));

        // %2F：段边界注入被挡住后注册表没命中——原始 URI 带编码字符，所以是拒绝而不是"未登记"
        assertRefused("/api/v2/admin/%2Froles");
        // ;段参数把路径拧成规则表没覆盖的形状：同样不许按未登记放行
        assertRefused("/api/v2/admin/not-registered;x=1");
        // 畸形转义：canonicalize 抛出的 IllegalArgumentException 必须变成 ACCESS_DENIED
        assertRefused("/api/v2/admin/%2roles");
        assertRefused("/api/v2/admin/%zz");
        assertRefused("/api/v2/admin/%FF%FE");

        // 口径不变：不含编码字符的未登记管理端路径继续由粗闸（V2AdminRequests）裁决
        assertThat(interceptor.preHandle(forged("GET", "/api/v2/admin/not-registered"),
                new MockHttpServletResponse(), new Object())).isTrue();

        // 拒绝不依赖主体存在：匿名打畸形编码也一样挡（不能变成"解不开就放行"）
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
        assertRefused("/api/v2/admin/%2Froles");
    }

    @Test
    @DisplayName("安全中心：版主持论坛键仍被 security.policy 拒；平台管理员全键放行")
    void securityConsoleRequiresPlatformScopedKey() {
        loginAs(ActorRole.MODERATOR);
        when(permissions.effectivePermissions(any()))
                .thenReturn(AdminPermissionService.EffectivePermissions.builtIn(MODERATOR_KEYS));
        assertThatThrownBy(() -> interceptor.preHandle(forged("PUT", "/api/v2/admin/security/policy"),
                new MockHttpServletResponse(), new Object()))
                .isInstanceOfSatisfying(V2Exception.class, ex -> {
                    assertThat(ex.errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED);
                    assertThat(ex.detail()).contains("security.policy");
                });

        // 平台管理员：目录全键（含 security.*）→ 同一条规则放行
        loginAs(ActorRole.PLATFORM_ADMIN);
        when(permissions.effectivePermissions(any()))
                .thenReturn(AdminPermissionService.EffectivePermissions.builtIn(
                        com.feige.v2.identity.application.AdminPermissionCatalog
                                .builtInKeys(ActorRole.PLATFORM_ADMIN)));
        assertThat(interceptor.preHandle(forged("PUT", "/api/v2/admin/security/policy"),
                new MockHttpServletResponse(), new Object())).isTrue();
    }

    private void assertRefused(String requestUri) {
        assertThatThrownBy(() -> interceptor.preHandle(forged("GET", requestUri),
                new MockHttpServletResponse(), new Object()))
                .as("%s 不许按未命中放行", requestUri)
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));
    }

    /** 伪造请求：{@code getRequestURI()} 必须是未解码的原始串，与 Tomcat 交给过滤器的口径一致。 */
    private static MockHttpServletRequest forged(String method, String requestUri) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, requestUri);
        assertThat(request.getRequestURI()).isEqualTo(requestUri);
        return request;
    }
}
