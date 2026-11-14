package com.feige.v2.platform.operation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.AdminReadGateway;
import com.feige.v2.platform.port.AdminExportJobRepository;
import com.feige.v2.platform.port.OperationAuditGateway;
import com.feige.v2.platform.port.V2PlatformTestFakes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Task 11 验收：校级管理员被强制本校；平台级跨校查询落审计；导出必须登记脱敏列。
 */
@DisplayName("管理端：租户收窄、跨校审计与导出脱敏登记")
class AdminTenantScopeTest {

    private static final Instant T0 = Instant.parse("2026-08-01T00:00:00Z");

    private final PublicId schoolAdmin = V2PlatformTestFakes.id();
    private final PublicId platformAdmin = V2PlatformTestFakes.id();
    private final PublicId recordA = V2PlatformTestFakes.id();
    private final PublicId recordB = V2PlatformTestFakes.id();

    private V2PlatformTestFakes.FakeAdminRead read;
    private V2PlatformTestFakes.FakeCrossTenant crossTenant;
    private V2PlatformTestFakes.FakeCrossTenantRollup rollup;
    private V2PlatformTestFakes.FakeExportJobs exports;
    private V2PlatformTestFakes.FakeAudit audit;
    private AdminQueryService service;

    private ActiveTenant schoolTenant;
    private ActiveTenant platformTenant;

    @BeforeEach
    void setUp() {
        read = new V2PlatformTestFakes.FakeAdminRead();
        crossTenant = new V2PlatformTestFakes.FakeCrossTenant();
        rollup = new V2PlatformTestFakes.FakeCrossTenantRollup();
        exports = new V2PlatformTestFakes.FakeExportJobs();
        audit = new V2PlatformTestFakes.FakeAudit();
        service = new AdminQueryService(read, crossTenant, rollup, exports, audit, TimeProvider.fixed(T0));

        schoolTenant = new ActiveTenant(schoolAdmin, V2PlatformTestFakes.SCHOOL_A, V2PlatformTestFakes.SCHOOL_A,
                ActorRole.SCHOOL_ADMIN, 1L, java.util.Set.of());
        platformTenant = new ActiveTenant(platformAdmin, ActiveTenant.PLATFORM_SCOPE, null,
                ActorRole.PLATFORM_ADMIN, 1L, java.util.Set.of(ActiveTenant.PLATFORM_SCOPE));

        read.table.add(row(recordA, V2PlatformTestFakes.SCHOOL_A, "phone"));
        read.table.add(row(recordB, V2PlatformTestFakes.SCHOOL_B, "phone"));
        crossTenant.table.add(new com.feige.v2.platform.port.CrossTenantReadGateway.CrossMetric(
                LocalDate.of(2026, 8, 1), V2PlatformTestFakes.SCHOOL_A, "dau", new BigDecimal("120.0000")));
        crossTenant.table.add(new com.feige.v2.platform.port.CrossTenantReadGateway.CrossMetric(
                LocalDate.of(2026, 8, 1), V2PlatformTestFakes.SCHOOL_B, "dau", new BigDecimal("80.0000")));
    }

    private static AdminReadGateway.AdminRow row(PublicId id, long tenantId, String maskedField) {
        return new AdminReadGateway.AdminRow("USER", id, tenantId, "ACTIVE", T0,
                List.of(new AdminReadGateway.AdminField("nickname", "小明", false),
                        new AdminReadGateway.AdminField(maskedField, "138****0000", true)));
    }

    @Test
    @DisplayName("校级管理员列表被强制本校")
    void schoolAdminIsForcedToOwnTenant() {
        CursorPage<AdminReadGateway.AdminRow> page = service.listWithinTenant(schoolTenant, "USER", null, 50, AdminReadGateway.AdminFilter.none());

        assertThat(page.items()).extracting(AdminReadGateway.AdminRow::recordId).containsExactly(recordA);
        AdminReadGateway.TenantScoped scope = read.receivedScopes.get(0);
        assertThat(scope.crossTenant()).isFalse();
        assertThat(scope.tenantFilter()).containsExactly(V2PlatformTestFakes.SCHOOL_A);
    }

    @Test
    @DisplayName("校级管理员请求跨校收窄被拒（TenantScoped 构造期即失败）")
    void schoolAdminCannotWidenScope() {
        assertThatThrownBy(() -> service.scopeFor(schoolTenant,
                List.of(V2PlatformTestFakes.SCHOOL_A, V2PlatformTestFakes.SCHOOL_B), "导出"))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.TENANT_MISMATCH);

        assertThatThrownBy(() -> new AdminReadGateway.TenantScoped(V2PlatformTestFakes.SCHOOL_A, List.of(), false,
                schoolAdmin))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("必须给出租户收窄集合");
    }

    @Test
    @DisplayName("校级管理员统计同样只覆盖本校")
    void schoolAdminStatsAreScoped() {
        var stats = service.statsWithinTenant(schoolTenant, "USER", T0, T0.plusSeconds(3600));
        assertThat(stats).extracting(AdminReadGateway.AdminStatRow::tenantId)
                .containsExactly(V2PlatformTestFakes.SCHOOL_A);
    }

    @Test
    @DisplayName("平台级跨校统计只走 CROSS_TENANT_READ_MODEL 并落审计")
    void platformCrossTenantReadIsAudited() {
        var metrics = service.crossTenantStats(platformTenant,
                List.of(V2PlatformTestFakes.SCHOOL_A, V2PlatformTestFakes.SCHOOL_B), "dau",
                T0, T0.plusSeconds(86_400));

        assertThat(metrics).hasSize(2);
        assertThat(crossTenant.calls).isEqualTo(1);
        assertThat(read.receivedScopes).as("跨校统计不得走普通业务表读路径").isEmpty();
        assertThat(audit.entries).anySatisfy(entry -> {
            assertThat(entry.action()).isEqualTo("CROSS_TENANT_READ");
            assertThat(entry.platformLevel()).as("平台级审计行 tenant_id 为空").isTrue();
            assertThat(entry.actorId()).isEqualTo(platformAdmin);
            assertThat(entry.afterSummary()).contains("schools=");
        });
    }

    @Test
    @DisplayName("校级管理员不能调用跨校统计")
    void schoolAdminCannotReadCrossTenant() {
        assertThatThrownBy(() -> service.crossTenantStats(schoolTenant, List.of(V2PlatformTestFakes.SCHOOL_B),
                "dau", T0, T0.plusSeconds(3600)))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(audit.entries).isEmpty();
    }

    @Test
    @DisplayName("未显式给出学校集合时不返回任何数据（而不是全量）")
    void emptySchoolSetIsNotAllSchools() {
        assertThatThrownBy(() -> service.crossTenantStats(platformTenant, List.of(), "dau", T0,
                T0.plusSeconds(3600)))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("显式给出学校集合");
    }

    @Test
    @DisplayName("未登记的跨校指标被拒绝")
    void unregisteredMetricRejected() {
        assertThatThrownBy(() -> service.crossTenantStats(platformTenant,
                List.of(V2PlatformTestFakes.SCHOOL_A), "secret_revenue", T0, T0.plusSeconds(3600)))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("未登记的跨校指标");
    }

    @Test
    @DisplayName("跨校派生重算：平台管理员显式触发，白名单透传并落 CROSS_TENANT_REFRESH 审计")
    void platformCrossTenantRefreshIsAudited() {
        rollup.rowsWritten = 6;

        int rows = service.refreshCrossTenantStats(platformTenant,
                List.of(V2PlatformTestFakes.SCHOOL_A, V2PlatformTestFakes.SCHOOL_B),
                java.time.LocalDate.parse("2026-11-01"), java.time.LocalDate.parse("2026-11-07"));

        assertThat(rows).isEqualTo(6);
        assertThat(rollup.calls).isEqualTo(1);
        assertThat(rollup.lastSchools).containsExactly(V2PlatformTestFakes.SCHOOL_A, V2PlatformTestFakes.SCHOOL_B);
        assertThat(rollup.lastFrom).isEqualTo(java.time.LocalDate.parse("2026-11-01"));
        assertThat(rollup.lastTo).isEqualTo(java.time.LocalDate.parse("2026-11-07"));
        assertThat(audit.entries).anySatisfy(entry -> {
            assertThat(entry.action()).isEqualTo("CROSS_TENANT_REFRESH");
            assertThat(entry.platformLevel()).as("平台级派生审计行 tenant_id 为空").isTrue();
            assertThat(entry.afterSummary()).contains("rows=6");
        });
    }

    @Test
    @DisplayName("校级管理员不能触发跨校派生")
    void schoolAdminCannotRefreshCrossTenant() {
        assertThatThrownBy(() -> service.refreshCrossTenantStats(schoolTenant, List.of(V2PlatformTestFakes.SCHOOL_A),
                java.time.LocalDate.parse("2026-11-01"), java.time.LocalDate.parse("2026-11-07")))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(rollup.calls).isZero();
        assertThat(audit.entries).isEmpty();
    }

    @Test
    @DisplayName("跨校派生：空白名单/倒置窗口/越权学校一律拒绝，且不触发写入")
    void refreshRejectsInvalidScopeAndWindow() {
        assertThatThrownBy(() -> service.refreshCrossTenantStats(platformTenant, List.of(),
                java.time.LocalDate.parse("2026-11-01"), java.time.LocalDate.parse("2026-11-07")))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("显式给出学校集合");

        assertThatThrownBy(() -> service.refreshCrossTenantStats(platformTenant,
                List.of(V2PlatformTestFakes.SCHOOL_A),
                java.time.LocalDate.parse("2026-11-07"), java.time.LocalDate.parse("2026-11-01")))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("to 必须不早于 from");

        // 平台管理员默认持全量哨兵，viewScopeAllowed 恒真；这里显式构造一个"只授权 A 校"的
        // 平台账号，验证逐校校验确实是"看集合"而不是"见 PLATFORM_ADMIN 就放行"。
        ActiveTenant limitedPlatform = new ActiveTenant(platformAdmin, ActiveTenant.PLATFORM_SCOPE, null,
                ActorRole.PLATFORM_ADMIN, 1L, java.util.Set.of(V2PlatformTestFakes.SCHOOL_A));
        assertThatThrownBy(() -> service.refreshCrossTenantStats(limitedPlatform,
                List.of(V2PlatformTestFakes.SCHOOL_B),
                java.time.LocalDate.parse("2026-11-01"), java.time.LocalDate.parse("2026-11-07")))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.TENANT_MISMATCH);

        assertThat(rollup.calls).isZero();
        assertThat(audit.entries).isEmpty();
    }

    @Test
    @DisplayName("导出必须登记脱敏列，且登记要覆盖实际被脱敏字段")
    void exportRegistersMaskedColumns() {
        var job = service.createExportJob(schoolTenant, "USER", "user-export", "state=ACTIVE",
                List.of("phone", "id_card"), "CSV");

        assertThat(job.maskedColumns()).contains("phone");
        assertThat(exports.rows).hasSize(1);
        assertThat(job.rowCount()).isEqualTo(1L);
        assertThat(job.state()).isEqualTo("PENDING");
        assertThat(audit.withAction("EXPORT_CREATE")).hasSize(1);
        assertThat(read.receivedScopes.get(0).tenantFilter()).containsExactly(V2PlatformTestFakes.SCHOOL_A);
    }

    @Test
    @DisplayName("漏登记被脱敏字段：任务不予创建")
    void exportFailsWhenMaskedColumnNotDeclared() {
        assertThatThrownBy(() -> service.createExportJob(schoolTenant, "USER", "user-export", "state=ACTIVE",
                List.of("nickname"), "CSV"))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("未登记");
        assertThat(exports.rows).isEmpty();
    }

    @Test
    @DisplayName("不带 masked_columns 的导出任务根本无法构造")
    void exportJobCannotExistWithoutMaskedColumns() {
        assertThatThrownBy(() -> new com.feige.v2.platform.port.AdminExportJobRepository.ExportJob(
                V2PlatformTestFakes.id(), V2PlatformTestFakes.SCHOOL_A, schoolAdmin, "user-export", null, 0L,
                List.of(), "PENDING", null, T0, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("masked_columns");
    }

    @Test
    @DisplayName("导出执行统一由 durable worker 负责，查询服务不再执行单批导出")
    void exportStateMachineIsOneWayAndCasGuarded() {
        var job = service.createExportJob(schoolTenant, "USER", "user-export", null, List.of("phone"), "CSV");
        assertThatThrownBy(() -> service.runExportJob(schoolTenant, job.id()))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("worker");

        var running = job.withState(AdminExportJobRepository.ExportJob.STATE_RUNNING, null, T0, null);
        var done = running.withState(AdminExportJobRepository.ExportJob.STATE_DONE, 0L, T0,
                T0.plusSeconds(60));

        // 已终态：不能再迁移，也不能被再次执行
        assertThatThrownBy(() -> done.withState("RUNNING", null, T0, null))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.runExportJob(schoolTenant, job.id()))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("worker");
        var conflicting = new com.feige.v2.platform.port.AdminExportJobRepository.ExportJob(job.id(),
                job.tenantId(), job.requestedBy(), job.scope(), job.filterSummary(), 99L, job.maskedColumns(),
                "DONE", T0.plusSeconds(60), job.createdAt(), T0.plusSeconds(10));
        assertThat(exports.update(conflicting, "RUNNING"))
                .as("期望态不匹配 -> CAS 失败").isFalse();
    }

    @Test
    void legacyPlatformExportStatusRequiresPlatformScope() {
        var job = new AdminExportJobRepository.ExportJob(V2PlatformTestFakes.id(), null, platformAdmin,
                "USER", null, 1L, List.of("phone"), AdminExportJobRepository.ExportJob.STATE_DONE,
                T0.plusSeconds(60), T0, T0);
        exports.insert(job);
        ActiveTenant platformWithoutScope = new ActiveTenant(platformAdmin, ActiveTenant.PLATFORM_SCOPE, null,
                ActorRole.PLATFORM_ADMIN, 1L, java.util.Set.of());

        assertThatThrownBy(() -> service.runExportJob(schoolTenant, job.id()))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.TENANT_MISMATCH);
        assertThatThrownBy(() -> service.runExportJob(platformWithoutScope, job.id()))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.TENANT_MISMATCH);
        assertThat(service.runExportJob(platformTenant, job.id())).isEqualTo(job);
    }

    @Test
    @DisplayName("审计查询：校级只看本校，平台级看\"本人租户行 + 平台级行\"，两边都按操作者收窄")
    void auditQueriesRespectRole() {
        service.crossTenantStats(platformTenant, List.of(V2PlatformTestFakes.SCHOOL_A), "dau", T0,
                T0.plusSeconds(3600));
        var adminService = new AdminAuditService(audit, TimeProvider.fixed(T0));
        adminService.record(platformTenant, AdminAuditService.SensitiveAction.FORCE_REFUND, "refund_order",
                recordA, "争议判定成立需强制退款", "APPROVAL-2026-0001", null, null, "203.0.113.77", "trace-9");

        var platformView = adminService.listForActor(platformTenant, platformAdmin, null, 20, OperationAuditGateway.AuditFilter.NONE);
        assertThat(platformView.items()).anyMatch(entry -> entry.action().equals("CROSS_TENANT_READ"));
        assertThat(platformView.items())
                .as("平台管理员自己的强操作行记在他的租户下（不是 NULL）：只读平台级行集会把每一条资金动作漏掉")
                .anyMatch(entry -> entry.action().equals("FORCE_REFUND"));
        var schoolView = adminService.listForActor(schoolTenant, schoolAdmin, null, 20, OperationAuditGateway.AuditFilter.NONE);
        assertThat(schoolView.items()).noneMatch(entry -> entry.action().equals("CROSS_TENANT_READ"));

        adminService.record(schoolTenant, AdminAuditService.SensitiveAction.ACCOUNT_BAN, "account", recordA,
                "多次骚扰他人已核实", null, null, null, "10.1.2.3", "trace-10");
        adminService.record(schoolTenant, AdminAuditService.SensitiveAction.CONTENT_FORCE_DELETE, "content",
                recordB, "违规内容已核实", null, null, null, "10.1.2.3", "trace-11");
        assertThat(adminService.listForActor(schoolTenant, schoolAdmin, null, 20,
                new OperationAuditGateway.AuditFilter("ACCOUNT_BAN", null, null)).items())
                .as("筛选项要真的生效：按动作码查封禁时不得把内容删除也带回来")
                .allSatisfy(entry -> assertThat(entry.action()).isEqualTo("ACCOUNT_BAN"));
        assertThatThrownBy(() -> adminService.listForActor(schoolTenant, schoolAdmin, null, 20,
                new OperationAuditGateway.AuditFilter(null, T0.plusSeconds(3600), T0)))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .as("倒挂的时间窗不静默返回空页——空页读起来像\"这个人什么都没做过\"")
                .extracting(failure -> ((com.feige.v2.kernel.error.V2Exception) failure).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);

        // 结论筛选同样要真的生效。上面那行 ACCOUNT_BAN 走的是 requireFilterShape 里"动作码非空 →
        // 修剪后重建 AuditFilter"那条分支：重建时漏带 states，这一格就会静默变成"不过滤"，
        // 而单看动作码那条断言完全看不出来。
        assertThat(adminService.listForActor(schoolTenant, schoolAdmin, null, 20,
                new OperationAuditGateway.AuditFilter("ACCOUNT_BAN", null, null,
                        java.util.Set.of(OperationAuditGateway.StateFilter.UNKNOWN))).items())
                .as("UNKNOWN 只匹配结论为空的行——把 ALLOWED 也放进来，这份清单就是在说\"这次强操作结论不可考\"")
                .isEmpty();
        assertThat(adminService.listForActor(schoolTenant, schoolAdmin, null, 20,
                new OperationAuditGateway.AuditFilter("ACCOUNT_BAN", null, null,
                        java.util.Set.of(OperationAuditGateway.StateFilter.APPLIED))).items())
                .as("APPLIED 必须查出刚记下的那一行：这里空了说明谓词被拼反了")
                .isNotEmpty()
                .allSatisfy(entry -> assertThat(entry.outcome())
                        .isEqualTo(OperationAuditGateway.Outcome.ALLOWED));
    }

    @Test
    @DisplayName("敏感操作缺理由/缺审批引用被拒绝；IP 只留 /24 前缀")
    void sensitiveAuditRequiresReasonAndApproval() {
        var adminService = new AdminAuditService(audit, TimeProvider.fixed(T0));
        // 理由下限与契约 reason.minLength 同源（台账 §27 口径）：审计侧不得比交付层多要，
        // 否则"动作已执行、审计被拒"会在资金动作上留下无据可查的一格。
        assertThatThrownBy(() -> adminService.record(schoolTenant,
                AdminAuditService.SensitiveAction.ESCROW_RELEASE, "secondhand_order", recordA, "调", null, null, null,
                "10.1.2.3", null))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> adminService.record(schoolTenant,
                AdminAuditService.SensitiveAction.ESCROW_RELEASE, "secondhand_order", recordA, "   ", null, null, null,
                "10.1.2.3", null))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .as("两个空格不是理由：下限数的是非空白字符")
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> adminService.record(schoolTenant,
                AdminAuditService.SensitiveAction.ESCROW_RELEASE, "secondhand_order", recordA, "补偿历史漏单需人工调账",
                null, null, null, "10.1.2.3", null))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL);
        assertThatThrownBy(() -> adminService.record(schoolTenant,
                AdminAuditService.SensitiveAction.ACCOUNT_ENABLE, "account", recordA, null, null, null, null,
                "10.1.2.3", null))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .as("理由缺失先于审批判定：两道闸都要响亮，但顺序不能反")
                .isEqualTo(ErrorCode.VALIDATION_FAILED);

        var entry = adminService.record(schoolTenant, AdminAuditService.SensitiveAction.ACCOUNT_BAN, "account",
                recordA, "多次骚扰他人已核实", null, null, null, "10.20.30.40", "trace-1");
        assertThat(entry.ipPrefix()).isEqualTo("10.20.30.0/24");
        assertThat(AdminAuditService.ipPrefix("2001:db8::1")).isEqualTo("unknown");
        assertThat(AdminAuditService.ipPrefix("10.1.2")).isEqualTo("unknown");
        assertThat(AdminAuditService.ipPrefix("10.1.2.999")).isEqualTo("unknown");
        assertThat(AdminAuditService.ipPrefix(null)).isNull();
    }

    @Test
    @DisplayName("动作目录与审批闸一致：闸按「客户端能不能填这一格」定，不按「看着严重」定")
    void approvalGateFollowsActionSeverity() {
        var adminService = new AdminAuditService(audit, TimeProvider.fixed(T0));
        // 资金类：契约请求体里确有这一格（AdminOrderActionRequest.approvalId，全仓 approvalId 只命中它），
        // 交付层在进入领域前就校，所以这道闸是真的能被满足、也真的会拦下缺审批单的请求。
        for (var action : List.of(AdminAuditService.SensitiveAction.FORCE_REFUND,
                AdminAuditService.SensitiveAction.ESCROW_RELEASE,
                AdminAuditService.SensitiveAction.ORDER_FORCE_COMPLETE,
                AdminAuditService.SensitiveAction.ORDER_FORCE_CANCEL,
                AdminAuditService.SensitiveAction.ORDER_CLOSE,
                AdminAuditService.SensitiveAction.ERRAND_DISPUTE_RESOLVE,
                AdminAuditService.SensitiveAction.ERRAND_RIDER_DEFAULT)) {
            assertThat(action.requiresApproval()).as("%s 是资金类强操作，必须带审批引用", action).isTrue();
            assertThatThrownBy(() -> adminService.record(schoolTenant, action, "secondhand_order", recordA,
                    "已核实的争议判定", null, null, null, "10.1.2.3", null))
                    .isInstanceOf(V2Exception.class)
                    .extracting(error -> ((V2Exception) error).errorCode())
                    .as("%s 缺审批引用不得登记", action)
                    .isEqualTo(ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL);
        }
        for (var action : List.of(AdminAuditService.SensitiveAction.CONTENT_APPROVE,
                AdminAuditService.SensitiveAction.CONTENT_REJECT,
                AdminAuditService.SensitiveAction.CONTENT_TOP,
                AdminAuditService.SensitiveAction.CONTENT_UNTOP,
                AdminAuditService.SensitiveAction.CONTENT_FOLD,
                AdminAuditService.SensitiveAction.CONTENT_UNFOLD,
                AdminAuditService.SensitiveAction.CONTENT_FORCE_DELETE,
                AdminAuditService.SensitiveAction.CONTENT_RESTORE,
                AdminAuditService.SensitiveAction.ACCOUNT_BAN,
                AdminAuditService.SensitiveAction.ACCOUNT_ENABLE,
                // 身份类三条 + 策略：契约请求体里没有审批引用这一格（openapi.yaml 全文 approval_ref
                // 命中 0 处、approvalId 只有订单动作那一个），标成 true 只会得到"动作已生效、回执 500、
                // 审计零行"。它们的闸在领域内的 MFA 二次因子（见 StudentVerificationLifecycleTest
                // #revokeIsGatedBySecondFactor 与 #review 那三条 MFA 断言）。
                AdminAuditService.SensitiveAction.VERIFICATION_APPROVE,
                AdminAuditService.SensitiveAction.VERIFICATION_REJECT,
                AdminAuditService.SensitiveAction.VERIFICATION_REVOKE,
                AdminAuditService.SensitiveAction.SCHOOL_ACCESS_POLICY_CHANGE,
                // D2（PM 2026-11-03）：余额调整当前无生产调用方，审批中心也无法表达其目标；
                // 保留 true 只会留下"随机 UUID 冒充审批"的假闸，收敛为 false（接线时单独立项）。
                AdminAuditService.SensitiveAction.BALANCE_ADJUST)) {
            assertThat(action.requiresApproval()).as("%s 的闸门是审核流程/MFA，不是审批单", action).isFalse();
            assertThat(adminService.record(schoolTenant, action, "content", recordA, "板块运营已复核", null,
                    null, null, "10.1.2.3", null).action()).isEqualTo(action.actionCode());
        }
    }
    @Test
    @DisplayName("带 state 过滤时收窄一格未变，且筛不中就是空集（不许退化成全量）")
    void stateFilterNeverWidensScope() {
        CursorPage<AdminReadGateway.AdminRow> active = service.listWithinTenant(schoolTenant, "USER", null, 50,
                new AdminReadGateway.AdminFilter("ACTIVE"));

        assertThat(active.items()).extracting(AdminReadGateway.AdminRow::recordId).containsExactly(recordA);
        assertThat(read.receivedScopes.get(0).tenantFilter())
                .as("过滤参数不能成为第二只租户旋钮").containsExactly(V2PlatformTestFakes.SCHOOL_A);

        assertThat(service.listWithinTenant(schoolTenant, "USER", null, 50,
                new AdminReadGateway.AdminFilter("REVOKED")).items())
                .as("表里没有 REVOKED 行就该空集，返回两行才是真事故")
                .isEmpty();
    }


}
