package com.feige.v2.web.rest.admin;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.identity.application.TenantApplicationService.AuthenticatedRequest;
import com.feige.v2.identity.domain.SchoolAccessPolicy;
import com.feige.v2.identity.domain.StudentNumberFingerprint;
import com.feige.v2.identity.domain.StudentVerification;
import com.feige.v2.identity.domain.TokenClaims;
import com.feige.v2.identity.domain.VerificationSource;
import com.feige.v2.identity.domain.VerificationType;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.port.OperationAuditGateway;
import com.feige.v2.web.config.V2GatewayProperties;
import com.feige.v2.web.config.V2ValueJsonModule;
import com.feige.v2.web.error.RestErrorHandler;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2AuthenticationFilter;
import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.SerializationFeature;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 管理端端点测试的公共台架：无容器 standalone MockMvc + 真过滤器链（trace → 认证），
 * 应用服务全部 Mockito 替身。token 语义与 {@code AuthSessionEndpointTest} 一致：
 * "admin-token"=101 校管理员，"student-token"=101 学生，"stale-token" 已撤销。
 */
final class V2AdminEndpointHarness {

    static final PublicId ADMIN = PublicId.random();
    static final PublicId STUDENT = PublicId.random();
    static final long TENANT_A = 101L;
    static final long TENANT_B = 202L;
    static final Instant T0 = Instant.parse("2026-03-01T00:00:00Z");

    private V2AdminEndpointHarness() {
    }

    static ErrandFundsGuard funds(com.feige.v2.platform.operation.ApprovalApplicationService approvals,
                                  com.feige.v2.identity.application.AdminMfaService mfa,
                                  com.feige.v2.identity.port.AuditTrailPort audit) {
        var permissions = mock(com.feige.v2.identity.application.AdminPermissionService.class);
        when(permissions.effectivePermissions(org.mockito.ArgumentMatchers.any())).thenAnswer(call -> {
            ActiveTenant actor = call.getArgument(0);
            return new com.feige.v2.identity.application.AdminPermissionService.EffectivePermissions(
                    com.feige.v2.identity.application.AdminPermissionCatalog.builtInKeys(actor.role()),
                    "BUILTIN", null, null);
        });
        var orders = mock(com.feige.v2.commerce.port.ErrandOrderRepository.class);
        var paidOrder = mock(com.feige.v2.commerce.domain.errand.ErrandOrder.class);
        when(paidOrder.paymentState()).thenReturn(com.feige.v2.commerce.domain.support.PaymentState.PAID);
        when(orders.findByIdInTenant(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(Optional.of(paidOrder));
        when(orders.findByIdInTenantForUpdate(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(Optional.of(paidOrder));
        return new ErrandFundsGuard(permissions, new com.feige.v2.commerce.application.ErrandAdminOrderAccess(orders), mfa, approvals,
                com.feige.v2.kernel.tx.UnitOfWork.passthrough(), audit, TimeProvider.fixed(T0), mock(ErrandFundsImpactService.class),
                mock(com.feige.v2.commerce.port.ErrandImpactReadPort.class),
                new com.feige.v2.web.config.V2ApprovalJson(tools.jackson.databind.json.JsonMapper.builder().findAndAddModules().build()),
                mock(com.feige.v2.commerce.port.ErrandActionReceiptRepository.class));
    }

    static TenantApplicationService tenants() {
        TenantApplicationService tenants = mock(TenantApplicationService.class);
        when(tenants.authenticate("admin-token"))
                .thenReturn(new AuthenticatedRequest(admin(TENANT_A), claims(ADMIN, TENANT_A, ActorRole.SCHOOL_ADMIN)));
        when(tenants.authenticate("platform-token"))
                .thenReturn(new AuthenticatedRequest(
                        new ActiveTenant(ADMIN, TENANT_A, TENANT_A, ActorRole.PLATFORM_ADMIN, 1L, null),
                        claims(ADMIN, TENANT_A, ActorRole.PLATFORM_ADMIN)));
        when(tenants.authenticate("student-token"))
                .thenReturn(new AuthenticatedRequest(student(TENANT_A), claims(STUDENT, TENANT_A, ActorRole.STUDENT)));
        when(tenants.authenticate("stale-token"))
                .thenThrow(com.feige.v2.kernel.error.ErrorCode.AUTH_TOKEN_REVOKED.of("访问令牌已被撤销"));
        return tenants;
    }

    static MockMvc mvc(Object controller, TenantApplicationService tenants) {
        return mvcAll(tenants, controller);
    }

    /**
     * 多控制器版本：R-14 把 {@code V2AdminErrandController} 按子域拆成多个同前缀控制器后，
     * 一个测试类需要在同一 standalone MockMvc 里保留原 HTTP 端点全集（路径不变 ⇒ 用例不变）。
     */
    static MockMvc mvcAll(TenantApplicationService tenants, Object... controllers) {
        return mvcWithPermissions(tenants, null, controllers);
    }

    static MockMvc mvcWithPermissions(TenantApplicationService tenants,
            org.springframework.web.servlet.HandlerInterceptor permissions, Object... controllers) {
        JsonMapper viewMapper = JsonMapper.builder()
                .addModule(new V2ValueJsonModule())
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .changeDefaultPropertyInclusion(inc -> inc.withValueInclusion(JsonInclude.Include.NON_NULL))
                .build();
        V2AuthenticationFilter authentication = new V2AuthenticationFilter(tenants, new JsonMapper(),
                new V2GatewayProperties(null, false, null, null, null).publicPaths());
        var builder = MockMvcBuilders.standaloneSetup(controllers)
                .setControllerAdvice(new RestErrorHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter(viewMapper))
                .addFilters(new TraceIdFilter(), authentication);
        if (permissions != null) builder.addInterceptors(permissions);
        return builder.build();
    }

    static ActiveTenant admin(long tenantId) {
        return new ActiveTenant(ADMIN, tenantId, tenantId, ActorRole.SCHOOL_ADMIN, 1L, null);
    }

    static ActiveTenant student(long tenantId) {
        return new ActiveTenant(STUDENT, tenantId, tenantId, ActorRole.STUDENT, 1L, null);
    }

    static TokenClaims claims(PublicId actor, long tenantId, ActorRole role) {
        return new TokenClaims("token-1", actor, PublicId.random(), tenantId, 1L, tenantId, role, T0,
                T0.plusSeconds(900));
    }

    static SchoolAccessPolicy policy(long schoolId, SchoolAccessPolicyMode mode, long version) {
        return new SchoolAccessPolicy(schoolId, mode, mode != SchoolAccessPolicyMode.OFF, version, T0, ADMIN, "测试");
    }

    /**
     * EDU_EMAIL 自动核验：不需要证据材料，PENDING/VERIFIED/REJECTED/REVOKED 四种形态都可直接构造。
     *
     * <p>{@code StudentVerification} 的构造期不变量要求 VERIFIED 带 verifiedAt/expiresAt/审核人、
     * REVOKED 带撤销操作者与原因——缺任何一项直接抛 {@link IllegalStateException}。替身数据必须
     * 自己满足不变量：否则异常在 {@code when(...).thenReturn(本方法)} 的实参求值阶段抛出，
     * 打断了 Mockito 的打桩流程，报出来的却是**下一个测试**的 UnfinishedStubbing。
     */
    static StudentVerification verification(PublicId id, long schoolId, VerificationStatus status, long version) {
        boolean reviewed = status == VerificationStatus.VERIFIED || status == VerificationStatus.REJECTED
                || status == VerificationStatus.REVOKED;
        boolean revoked = status == VerificationStatus.REVOKED;
        return new StudentVerification(id, STUDENT, schoolId, status, VerificationType.EDU_EMAIL,
                VerificationSource.EDU_EMAIL_AUTO,
                new StudentNumberFingerprint("digest-" + id.value(), "index-" + id.value(), "2023****07"),
                null, 1L, T0, T0.plusSeconds(3600), reviewed ? T0 : null, reviewed ? ADMIN : null,
                reviewed ? "邮箱域名自动通过" : null, status.verified() ? T0 : null,
                status.verified() ? T0.plusSeconds(86400) : null, revoked ? T0 : null,
                revoked ? ADMIN : null, revoked ? "毕业信息失效" : null, version);
    }

    static StudentVerificationApplicationService.VerificationSnapshot snapshot() {
        return new StudentVerificationApplicationService.VerificationSnapshot(STUDENT, TENANT_A,
                VerificationStatus.VERIFIED, TENANT_A, SchoolAccessPolicyMode.VERIFIED_SAME_SCHOOL, 3L, null);
    }

    /**
     * 真的 {@code AdminAuditService} 套在只收不查的审计网关上：动作流程的验收要看
     * "落没落审计行、id 有没有回填进回执"，把服务本身 mock 掉就只剩自说自话。
     */
    static AdminAuditService adminAudit(RecordingAudit gateway) {
        return new AdminAuditService(gateway, TimeProvider.fixed(T0));
    }

    /** {@code OperationAuditGateway} 的测试替身：只保留 append 的收件箱，读路径返回空页。 */
    static final class RecordingAudit implements OperationAuditGateway {

        final List<OperationAuditEntry> appended = new ArrayList<>();

        @Override
        public void append(OperationAuditEntry entry) {
            appended.add(entry);
        }

        @Override
        public CursorPage<OperationAuditEntry> listByActor(long tenantId, PublicId actorId, PublicId cursor,
                                                           int limit, AuditFilter filter) {
            return new CursorPage<>(List.of(), null, false);
        }

        @Override
        public CursorPage<OperationAuditEntry> listVisibleToPlatformAdmin(PublicId actorId, long actorTenantId,
                                                                          PublicId cursor, int limit,
                                                                          AuditFilter filter) {
            return new CursorPage<>(List.of(), null, false);
        }

        @Override
        public CursorPage<OperationAuditEntry> listByTarget(long tenantId, String targetType, PublicId targetId,
                                                            PublicId cursor, int limit, AuditFilter filter) {
            return new CursorPage<>(List.of(), null, false);
        }

        @Override
        public CursorPage<OperationAuditEntry> listByTargetVisibleToPlatformAdmin(long actorTenantId,
                                                                                  String targetType,
                                                                                  PublicId targetId,
                                                                                  PublicId cursor,
                                                                                  int limit,
                                                                                  AuditFilter filter) {
            return new CursorPage<>(List.of(), null, false);
        }

        /**
         * 全局配置历史：替身按 append 收件箱真筛（动作码 + 目标类型），与 jOOQ 实现同语义。
         *
         * <p>原先这里连读路径都返回空页——若历史端点走的是"注入替身的服务"，一条也查不出来，
         * 测试看上去绿、真实行为是空的。按收件箱筛至少让替身的语义与生产一致。
         */
        @Override
        public CursorPage<OperationAuditEntry> listByActionAcrossTenants(String action, String targetType,
                                                                        PublicId cursor, int limit) {
            return new CursorPage<>(appended.stream()
                    .filter(entry -> entry.action().equals(action))
                    .filter(entry -> targetType == null || targetType.isBlank()
                            || targetType.equals(entry.targetType()))
                    .limit(limit).toList(), null, false);
        }

        @Override
        public Optional<OperationAuditEntry> findById(PublicId id) {
            return appended.stream().filter(entry -> entry.id().equals(id)).findFirst();
        }
    }

    /**
     * {@code AuditTrailPort} 的测试替身（P3-32）：只收不查，用来断言"领域拒绝也留了一行 DENIED"。
     * 身份侧审计与 {@code operation_audit} 在实现里同表（见 {@code JooqAuditTrail}），
     * 因此这里记的就是管理端审计页能看到的那条拒绝行。
     */
    static final class RecordingDenials implements com.feige.v2.identity.port.AuditTrailPort {

        final List<Fact> facts = new ArrayList<>();

        @Override
        public void record(Fact fact) {
            facts.add(fact);
        }

        List<Fact> denied() {
            return facts.stream().filter(fact -> fact.outcome() == Outcome.DENIED).toList();
        }
    }
}
