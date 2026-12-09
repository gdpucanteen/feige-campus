package com.feige.v2.platform.operation;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.AdminExportJobRepository;
import com.feige.v2.platform.port.AdminReadGateway;
import com.feige.v2.platform.port.CrossTenantReadGateway;
import com.feige.v2.platform.port.CrossTenantRollupGateway;
import com.feige.v2.platform.port.OperationAuditGateway;

/**
 * 管理后台读路径：列表 / 统计 / 导出，全部经过租户策略。
 *
 * <p>本类是"管理端读取只能看到该看的东西"的**唯一**关口（附录B Task 11）：
 * <ol>
 *   <li><b>校级管理员强制本校</b>：{@link #listWithinTenant} 用 {@link AdminReadGateway.TenantScoped#self}
 *       构造收窄集合，请求里出现别的 schoolId 也无效 —— 它压根进不到查询条件。</li>
 *   <li><b>平台级跨校只走 CROSS_TENANT_READ_MODEL</b>：跨校统计必须通过
 *       {@link CrossTenantReadGateway}（{@code cross_tenant_analytics_view}），
 *       绝不允许给普通业务表去掉租户条件；每次跨校读取都落 {@code operation_audit}（{@code tenant_id IS NULL}）。</li>
 *   <li><b>导出必须登记脱敏列</b>：生成任务前先扫批次，把实际带出的 {@code masked=true} 字段登记到
 *       {@code admin_export_job.masked_columns}；有字段被脱敏却未登记，或导出范围为空，直接拒绝建任务。</li>
 * </ol>
 */
public final class AdminQueryService {

    public static final int MAX_PAGE_SIZE = 200;
    public static final int EXPORT_BATCH_SIZE = 500;

    /**
     * 单次导出的行数上限（P2-35）：预扫与执行共用。
     *
     * <p>请求线程内的预扫与 worker 的全量扫描此前都没有上界，大租户导出会把整表读进内存并长时间占用连接。
     * 超限 fail-closed 让任务明确失败，而不是等到 OOM 或连接超时才暴露。
     */
    public static final int EXPORT_ROW_LIMIT = 100_000;


    private final AdminReadGateway read;
    private final CrossTenantReadGateway crossTenant;
    private final CrossTenantRollupGateway crossTenantRollup;
    private final AdminExportJobRepository exports;
    private final OperationAuditGateway audit;
    private final TimeProvider time;

    public AdminQueryService(AdminReadGateway read,
                             CrossTenantReadGateway crossTenant,
                             CrossTenantRollupGateway crossTenantRollup,
                             AdminExportJobRepository exports,
                             OperationAuditGateway audit,
                             TimeProvider time) {
        this.read = Objects.requireNonNull(read, "read");
        this.crossTenant = Objects.requireNonNull(crossTenant, "crossTenant");
        this.crossTenantRollup = Objects.requireNonNull(crossTenantRollup, "crossTenantRollup");
        this.exports = Objects.requireNonNull(exports, "exports");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.time = Objects.requireNonNull(time, "time");
    }

    /**
     * 本校范围内的列表：无论角色，收窄集合永远是"当前安全租户自身"。
     *
     * <p>即使平台管理员调这个入口也只看到本校，要看跨校必须显式使用 {@link #crossTenantStats}。
     */
    public CursorPage<AdminReadGateway.AdminRow> listWithinTenant(ActiveTenant tenant, String subjectType,
                                                                  PublicId cursor, int limit,
                                                                  AdminReadGateway.AdminFilter filter) {
        Objects.requireNonNull(tenant, "tenant");
        requireSubject(subjectType);
        requirePaging(limit);
        Objects.requireNonNull(filter, "filter");
        AdminReadGateway.TenantScoped scope = AdminReadGateway.TenantScoped.self(tenant.tenantId(),
                tenant.actorId());
        return read.list(scope, subjectType, cursor, limit, filter);
    }

    /**
     * 统计总览（契约 {@code GET /admin/stats/overview}）：七个具名指标，口径在网关里逐条写死。
     *
     * <p>这条入口原先调的是 {@code stats(scope, "overview", ...)}——把"总览"当成一个 subjectType
     * 传进"按表数行"的查询里，而 {@code "overview"} 从来没在网关注册过，于是真库上必然
     * {@code VALIDATION_FAILED}（契约要的那七个指标一个也回不来），mock 测试却把它读成绿灯。
     */
    public List<AdminReadGateway.AdminStatRow> overviewWithinTenant(ActiveTenant tenant, Instant from, Instant to) {
        Objects.requireNonNull(tenant, "tenant");
        requireWindow(from, to);
        return read.overviewMetrics(AdminReadGateway.TenantScoped.self(tenant.tenantId(), tenant.actorId()),
                from, to);
    }

    /** 待办队列计数（V69）：存量口径不看时间窗，收窄与总览同一条 self 规则。 */
    public AdminReadGateway.QueuesOverview queuesWithinTenant(ActiveTenant tenant, Instant now) {
        Objects.requireNonNull(tenant, "tenant");
        Objects.requireNonNull(now, "now");
        return read.queueOverview(AdminReadGateway.TenantScoped.self(tenant.tenantId(), tenant.actorId()), now);
    }

    /**
     * 运营驾驶舱存量事实（契约 {@code AdminOpsSnapshot}）：在售/待接单/当日 DAU。
     *
     * <p>收窄与总览同一条 self 规则：校级管理员只能看到本校的在售与待接单。
     *
     * @param dayStart 当日（UTC）00:00 的绝对时刻，只用于 DAU 口径
     */
    public AdminReadGateway.OpsSnapshot opsSnapshotWithinTenant(ActiveTenant tenant, Instant dayStart) {
        Objects.requireNonNull(tenant, "tenant");
        Objects.requireNonNull(dayStart, "dayStart");
        return read.opsSnapshot(AdminReadGateway.TenantScoped.self(tenant.tenantId(), tenant.actorId()),
                dayStart);
    }

    /** 按天时间序列（V69）：窗口校验与总览同一闸（≤366 天）。 */
    public List<AdminReadGateway.DailySeriesRow> dailySeriesWithinTenant(ActiveTenant tenant,
                                                                        Instant from, Instant to) {
        Objects.requireNonNull(tenant, "tenant");
        requireWindow(from, to);
        return read.dailySeries(AdminReadGateway.TenantScoped.self(tenant.tenantId(), tenant.actorId()),
                from, to);
    }

    /** 转化漏斗（M3）：窗口与总览同一闸；四步都是窗口内独立事实。 */
    public AdminReadGateway.FunnelStats funnelWithinTenant(ActiveTenant tenant, Instant from, Instant to) {
        Objects.requireNonNull(tenant, "tenant");
        requireWindow(from, to);
        return read.funnel(AdminReadGateway.TenantScoped.self(tenant.tenantId(), tenant.actorId()), from, to);
    }

    public AdminReadGateway.SecondhandEfficiency secondhandEfficiencyWithinTenant(ActiveTenant tenant,
            Instant from, Instant asOf, AdminReadGateway.SecondhandEfficiencyFilter filter) {
        Objects.requireNonNull(tenant, "tenant");
        requireWindow(from, asOf);
        return read.secondhandEfficiency(AdminReadGateway.TenantScoped.self(tenant.tenantId(), tenant.actorId()),
                from, asOf, filter);
    }

    public List<AdminReadGateway.SecondhandCompletionGroup> secondhandCompletionGroupsWithinTenant(
            ActiveTenant tenant, Instant from, Instant asOf) {
        Objects.requireNonNull(tenant, "tenant");
        requireWindow(from, asOf);
        return read.secondhandCompletionGroups(AdminReadGateway.TenantScoped.self(tenant.tenantId(), tenant.actorId()),
                from, asOf);
    }

    public List<AdminReadGateway.SecondhandCompletionGroup> secondhandCompletionGroupsWithinTenant(
            ActiveTenant tenant, Instant from, Instant asOf, PublicId campusId) {
        Objects.requireNonNull(tenant, "tenant");
        requireWindow(from, asOf);
        return read.secondhandCompletionGroups(AdminReadGateway.TenantScoped.self(tenant.tenantId(), tenant.actorId()),
                from, asOf, campusId);
    }

    /** 留存队列（运营报表扩展）：窗口上限 92 天（足够覆盖次日 + 第 7 日判定）。 */
    public List<AdminReadGateway.RetentionCohortRow> retentionCohortsWithinTenant(ActiveTenant tenant,
                                                                                  Instant from, Instant to) {
        Objects.requireNonNull(tenant, "tenant");
        requireWindow(from, to);
        long days = java.time.Duration.between(from, to).toDays();
        if (days > 92) {
            throw ErrorCode.VALIDATION_FAILED.of("留存窗口不得超过 92 天");
        }
        return read.retentionCohorts(
                AdminReadGateway.TenantScoped.self(tenant.tenantId(), tenant.actorId()), from, to);
    }

    /** 单个 subject 的行数统计（按租户分组）。 */
    public List<AdminReadGateway.AdminStatRow> statsWithinTenant(ActiveTenant tenant, String subjectType,
                                                                 Instant from, Instant to) {
        Objects.requireNonNull(tenant, "tenant");
        requireSubject(subjectType);
        requireWindow(from, to);
        return read.stats(AdminReadGateway.TenantScoped.self(tenant.tenantId(), tenant.actorId()),
                subjectType, from, to);
    }

    /**
     * 平台级跨校统计：只读 {@code cross_tenant_analytics_view}，且必须落审计。
     *
     * @param schoolIds 期望的学校集合；每一个都必须落在 {@link ActiveTenant#viewScopeAllowed(long)} 内
     */
    public List<CrossTenantReadGateway.CrossMetric> crossTenantStats(ActiveTenant tenant, List<Long> schoolIds,
                                                                     String metric, Instant fromDate, Instant toDate) {
        Objects.requireNonNull(tenant, "tenant");
        if (!tenant.isPlatformAdmin()) {
            throw ErrorCode.ACCESS_DENIED.of("跨校统计只允许平台管理员");
        }
        require(metric != null && !metric.isBlank(), ErrorCode.VALIDATION_FAILED, "指标名缺失");
        requireWindow(fromDate, toDate);
        List<Long> requested = schoolIds == null ? List.of() : List.copyOf(new LinkedHashSet<>(schoolIds));
        if (requested.isEmpty()) {
            throw ErrorCode.VALIDATION_FAILED.of("跨校统计必须显式给出学校集合");
        }
        for (Long schoolId : requested) {
            if (!tenant.viewScopeAllowed(schoolId)) {
                throw ErrorCode.TENANT_MISMATCH.of("学校 " + schoolId + " 不在授权视图范围内");
            }
        }
        if (!crossTenant.availableMetrics().contains(metric)) {
            throw ErrorCode.VALIDATION_FAILED.of("未登记的跨校指标: " + metric);
        }
        List<CrossTenantReadGateway.CrossMetric> metrics = crossTenant.metrics(
                java.time.LocalDate.ofInstant(fromDate, java.time.ZoneOffset.UTC),
                java.time.LocalDate.ofInstant(toDate, java.time.ZoneOffset.UTC), requested, metric);
        // 跨校读必须留痕：审计行 tenant_id 为空，正是"平台级操作"的表达方式
        audit.append(new OperationAuditGateway.OperationAuditEntry(PublicId.random(), null, tenant.actorId(),
                tenant.role(), AdminAuditService.SensitiveAction.CROSS_TENANT_READ.actionCode(),
                "cross_tenant_analytics_view", null, null,
                "schools=" + requested + " metric=" + metric + " rows=" + metrics.size(), "跨校统计读取", null,
                null, null, time.now(), OperationAuditGateway.Outcome.ALLOWED));
        return metrics;
    }

    /**
     * 跨校读模型的派生重算（W2-P-P1-001 的修复落点）：把事实表里按天按校的计数
     * 重算进 {@code cross_tenant_analytics_view}。
     *
     * <p>为什么由管理端显式触发、而不是定时任务：本仓 {@code @Scheduled /
     * TaskScheduler / @EnableScheduling} 全仓 0 命中，没有可挂的调度设施；在没有
     * 调度与分布式锁的前提下硬造一个"每分钟扫全量"的线程，多副本部署会互相踩写。
     * 显式触发的重算是幂等的（先删后写），重复触发结果一致，运维/运营随时可重跑。
     *
     * <p>审计口径与读取一致：平台级动作，{@code operation_audit.tenant_id} 为空。
     */
    public int refreshCrossTenantStats(ActiveTenant tenant, List<Long> schoolIds, LocalDate from, LocalDate to) {
        Objects.requireNonNull(tenant, "tenant");
        if (!tenant.isPlatformAdmin()) {
            throw ErrorCode.ACCESS_DENIED.of("跨校统计派生只允许平台管理员");
        }
        if (from == null || to == null) {
            throw ErrorCode.VALIDATION_FAILED.of("派生窗口缺失");
        }
        if (to.isBefore(from)) {
            throw ErrorCode.VALIDATION_FAILED.of("派生窗口非法：to 必须不早于 from");
        }
        if (Duration.between(from.atStartOfDay(), to.plusDays(1).atStartOfDay()).toDays() > 366) {
            throw ErrorCode.VALIDATION_FAILED.of("派生窗口不得超过 366 天");
        }
        List<Long> requested = schoolIds == null ? List.of() : List.copyOf(new LinkedHashSet<>(schoolIds));
        if (requested.isEmpty()) {
            throw ErrorCode.VALIDATION_FAILED.of("跨校统计派生必须显式给出学校集合");
        }
        for (Long schoolId : requested) {
            if (!tenant.viewScopeAllowed(schoolId)) {
                throw ErrorCode.TENANT_MISMATCH.of("学校 " + schoolId + " 不在授权视图范围内");
            }
        }
        int rows = crossTenantRollup.rebuild(from, to, requested);
        audit.append(new OperationAuditGateway.OperationAuditEntry(PublicId.random(), null, tenant.actorId(),
                tenant.role(), AdminAuditService.SensitiveAction.CROSS_TENANT_REFRESH.actionCode(),
                "cross_tenant_analytics_view", null, null,
                "schools=" + requested + " from=" + from + " to=" + to + " rows=" + rows, "跨校统计派生重算",
                null, null, null, time.now(), OperationAuditGateway.Outcome.ALLOWED));
        return rows;
    }

    /**
     * 创建导出任务。
     *
     * <p>实际带出的脱敏字段与登记的 {@code masked_columns} 必须完全一致 ——
     * 这是 PII 门禁（{@code scripts/check-pii-masking.mjs}）能静态校验的前提。
     */
    public AdminExportJobRepository.ExportJob createExportJob(ActiveTenant tenant, String subjectType,
                                                             String scopeLabel, String filterSummary,
                                                             List<String> declaredMaskedColumns,
                                                             String format) {
        Objects.requireNonNull(tenant, "tenant");
        requireSubject(subjectType);
        require(scopeLabel != null && !scopeLabel.isBlank(), ErrorCode.VALIDATION_FAILED, "导出范围缺失");
        require(declaredMaskedColumns != null && !declaredMaskedColumns.isEmpty(),
                ErrorCode.VALIDATION_FAILED, "导出必须登记被脱敏列（masked_columns）");

        AdminReadGateway.TenantScoped scope = scopeFor(tenant, List.of(tenant.tenantId()), "导出");
        Set<String> actual = new LinkedHashSet<>();
        long rowCount = 0L;
        List<AdminReadGateway.AdminRow> batch;
        PublicId cursor = null;
        do {
            batch = read.exportBatch(scope, subjectType, cursor, EXPORT_BATCH_SIZE);
            for (AdminReadGateway.AdminRow row : batch) {
                if (!scope.contains(row.tenantId())) {
                    throw ErrorCode.TENANT_MISMATCH.of("导出了收窄集合之外的学校数据: " + row.tenantId());
                }
                rowCount++;
                if (rowCount > EXPORT_ROW_LIMIT) {
                    throw ErrorCode.QUOTA_EXCEEDED.of("导出超过单任务上限 " + EXPORT_ROW_LIMIT + " 行，请缩小筛选范围");
                }
                actual.addAll(row.maskedFieldNames());
            }
            if (!batch.isEmpty()) {
                cursor = batch.get(batch.size() - 1).recordId();
            }
        } while (batch.size() == EXPORT_BATCH_SIZE);

        Set<String> declared = new LinkedHashSet<>(declaredMaskedColumns);
        if (!declared.containsAll(actual)) {
            List<String> missing = new ArrayList<>(actual);
            missing.removeAll(declared);
            throw ErrorCode.VALIDATION_FAILED.of("以下字段实际被脱敏但未登记: " + missing);
        }
        // scope 存网关主体名而不是契约词：worker 重跑时拿 scope 直接调 exportBatch，
        // 存契约词的任务一进执行就是"未登记主体"（词表翻译只能发生在登记这一次）
        AdminExportJobRepository.ExportJob job = new AdminExportJobRepository.ExportJob(PublicId.random(),
                tenant.tenantId(), tenant.actorId(), subjectType, filterSummary, rowCount,
                List.copyOf(new LinkedHashSet<>(declaredMaskedColumns)),
                AdminExportJobRepository.ExportJob.STATE_PENDING, null, time.now(), null,
                null, null, null, format);
        if (!exports.insert(job)) {
            throw ErrorCode.CONFLICT.of("导出任务写入失败");
        }
        audit.append(new OperationAuditGateway.OperationAuditEntry(PublicId.random(), tenant.tenantId(),
                tenant.actorId(), tenant.role(), AdminAuditService.SensitiveAction.EXPORT_CREATE.actionCode(),
                "admin_export_job", job.id(), null,
                "subject=" + subjectType + " rows=" + rowCount + " masked=" + declared, "导出登记", null, null,
                null, time.now(), OperationAuditGateway.Outcome.ALLOWED));
        return job;
    }

    /**
     * 当前学校最近的导出任务（导出记录区）。
     *
     * <p>复用 {@code admin_export_job} 的 {@code listRecent}：本校管理员只看本校任务
     * （{@code tenant_id = 当前租户}），不暴露平台级跨校任务。列表项不带下载地址——
     * 点单条走 {@code GET /exports/{jobId}} 重签，URL 从不落库。
     */
    public List<AdminExportJobRepository.ExportJob> listRecentExports(ActiveTenant tenant, int limit) {
        Objects.requireNonNull(tenant, "tenant");
        int bounded = Math.max(1, Math.min(limit, 50));
        return exports.listRecent(tenant.tenantId(), bounded);
    }

    /** 导出执行（worker 调用）：逐批读取并推进状态。 */
    public AdminExportJobRepository.ExportJob runExportJob(ActiveTenant tenant, PublicId jobId) {
        Objects.requireNonNull(tenant, "tenant");
        AdminExportJobRepository.ExportJob job = exports.findById(jobId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("导出任务不存在: " + jobId));
        if (job.tenantId() == null
                ? !(tenant.isPlatformAdmin() && tenant.viewScope().contains(ActiveTenant.PLATFORM_SCOPE))
                : !tenant.viewScopeAllowed(job.tenantId())) {
            throw ErrorCode.TENANT_MISMATCH.of("导出任务不属于当前学校");
        }
        if (job.finished()) {
            return job;
        }
        throw ErrorCode.CONFLICT.of("export job execution must be delegated to the durable worker");
    }

    /**
     * 由 {@link ActiveTenant} 推导查询收窄集合。
     *
     * @param operation 触发这次收窄的业务动作名（如"导出"），只进审计理由与错误信息；
     *                  审计的 action 码固定是目录里的 {@code CROSS_TENANT_READ}——原先这里拼
     *                  {@code "CROSS_TENANT_" + action}，产出过 {@code CROSS_TENANT_导出} 这种
     *                  混中文的码，而 {@code GET /admin/audit-logs?action=} 是精确匹配，查不出来。
     * @throws com.feige.v2.kernel.error.V2Exception 校级管理员请求跨校，或平台管理员越出 viewScope
     */
    public AdminReadGateway.TenantScoped scopeFor(ActiveTenant tenant, List<Long> requestedSchoolIds, String action) {
        Objects.requireNonNull(tenant, "tenant");
        if (requestedSchoolIds == null || requestedSchoolIds.isEmpty()) {
            return AdminReadGateway.TenantScoped.self(tenant.tenantId(), tenant.actorId());
        }
        List<Long> distinct = List.copyOf(new LinkedHashSet<>(requestedSchoolIds));
        if (!tenant.isPlatformAdmin()) {
            if (distinct.size() == 1 && distinct.get(0) == tenant.tenantId()) {
                return AdminReadGateway.TenantScoped.self(tenant.tenantId(), tenant.actorId());
            }
            throw ErrorCode.TENANT_MISMATCH.of("校级管理员执行 " + action + " 只能限定本校 " + tenant.tenantId());
        }
        for (Long schoolId : distinct) {
            if (!tenant.viewScopeAllowed(schoolId)) {
                throw ErrorCode.TENANT_MISMATCH.of("学校 " + schoolId + " 不在授权视图范围内");
            }
        }
        audit.append(new OperationAuditGateway.OperationAuditEntry(PublicId.random(), null, tenant.actorId(),
                tenant.role(), AdminAuditService.SensitiveAction.CROSS_TENANT_READ.actionCode(),
                "admin_read", null, null, "schools=" + distinct,
                "平台级跨校读取: " + action, null, null, null, time.now(), OperationAuditGateway.Outcome.ALLOWED));
        return new AdminReadGateway.TenantScoped(tenant.tenantId(), distinct, true, tenant.actorId());
    }

    private static void requireSubject(String subjectType) {
        require(subjectType != null && !subjectType.isBlank(), ErrorCode.VALIDATION_FAILED, "主体类型缺失");
    }

    private static void requirePaging(int limit) {
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw ErrorCode.VALIDATION_FAILED.of("分页大小必须在 1~" + MAX_PAGE_SIZE);
        }
    }

    private static void requireWindow(Instant from, Instant to) {
        require(from != null && to != null && to.isAfter(from), ErrorCode.VALIDATION_FAILED, "统计时间窗非法");
        if (Duration.between(from, to).toDays() > 366) {
            throw ErrorCode.VALIDATION_FAILED.of("统计时间窗不得超过 366 天");
        }
    }

    private static void require(boolean condition, ErrorCode code, String detail) {
        if (!condition) {
            throw code.of(detail);
        }
    }
}
