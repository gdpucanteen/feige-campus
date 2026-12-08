package com.feige.v2.platform.operation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.AdminExportJobRepository;
import com.feige.v2.platform.port.AdminExportJobRepository.ExportJob;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.port.AdminReadGateway;
import com.feige.v2.platform.port.AdminReadGateway.AdminField;
import com.feige.v2.platform.port.AdminReadGateway.AdminRow;
import com.feige.v2.platform.port.BlobStorageGateway;
import com.feige.v2.platform.port.CrossTenantReadGateway;
import com.feige.v2.platform.port.CrossTenantRollupGateway;
import com.feige.v2.platform.port.OperationAuditGateway;
import com.feige.v2.platform.port.V2PlatformTestFakes;

/**
 * 导出 worker 的状态机判据：QUEUED→RUNNING→SUCCEEDED 带签名与过期、失败落原因、
 * 崩溃租约回收、下载过期转 EXPIRED 并删产物、多副本 CAS 只有一个赢家、masked 字段以占位进产物。
 */
@DisplayName("管理端导出 worker：durable 状态机")
class AdminExportJobWorkerTest {

    private static final Instant T0 = Instant.parse("2026-09-01T00:00:00Z");
    private static final long TENANT_A = 101L;
    private static final Duration URL_TTL = Duration.ofMinutes(30);

    private V2PlatformTestFakes.FakeExportJobs jobs;
    private PagingRead read;
    private FakeBlob storage;
    private MutableTime time;
    private AdminExportJobWorker worker;

    @BeforeEach
    void setUp() {
        jobs = new V2PlatformTestFakes.FakeExportJobs();
        read = new PagingRead();
        storage = new FakeBlob();
        time = new MutableTime(T0);
        worker = new AdminExportJobWorker(jobs, read, storage, time, 2, URL_TTL, URL_TTL, 2);
    }

    /**
     * 按 id 推进游标的读替身：worker 的批次循环以"游标前进 + 不足一批"终止，
     * 共享假件的 exportBatch 忽略游标，会让任何 batch==limit 的用例永远读同一批（worker 的
     * 游标守卫会把这类数据源当场判失败）。只实现导出批次读一条路径，其余读路径本用例不走。
     */
    static final class PagingRead implements AdminReadGateway {

        @Override
        public OpsSnapshot opsSnapshot(TenantScoped scope, Instant dayStart) {
            return new OpsSnapshot(0, null, 0, 0);
        }

        final java.util.List<AdminRow> table = new java.util.ArrayList<>();
        /** 绕过租户过滤的注入行：只用来验证 worker 自己那道收窄集合防线。 */
        final java.util.List<AdminRow> leaks = new java.util.ArrayList<>();

        @Override
        public java.util.List<AdminRow> exportBatch(TenantScoped scope, String subjectType,
                                                    PublicId cursor, int limit) {
            var merged = new java.util.ArrayList<>(table);
            if (cursor == null) {
                merged.addAll(leaks);
            }
            return merged.stream()
                    .filter(row -> row.subjectType().equals(subjectType)
                            || (cursor == null && leaks.contains(row)))
                    .filter(row -> scope.contains(row.tenantId())
                            || (cursor == null && leaks.contains(row)))
                    .filter(row -> cursor == null || row.recordId().value().compareTo(cursor.value()) > 0)
                    .sorted(java.util.Comparator.comparing(row -> row.recordId().value()))
                    .limit(limit)
                    .toList();
        }

        @Override
        public java.util.Set<String> subjectTypes() {
            return java.util.Set.copyOf(table.stream().map(AdminRow::subjectType).toList());
        }

        @Override
        public AdminReadGateway.QueuesOverview queueOverview(TenantScoped scope, java.time.Instant now) {
            return new AdminReadGateway.QueuesOverview(0, 0, 0, 0, 0, 0, 0, 0, 0);
        }

        @Override
        public AdminReadGateway.FunnelStats funnel(TenantScoped scope, java.time.Instant from,
                                                   java.time.Instant to) {
            return new AdminReadGateway.FunnelStats(0, 0, 0, 0, 0, 0, 0, 0);
        }

        @Override
        public SecondhandEfficiency secondhandEfficiency(TenantScoped scope, Instant from, Instant asOf,
                                                         SecondhandEfficiencyFilter filter) {
            throw new UnsupportedOperationException();
        }

        @Override
        public java.util.List<SecondhandCompletionGroup> secondhandCompletionGroups(TenantScoped scope,
                                                                                   Instant from, Instant asOf) {
            throw new UnsupportedOperationException();
        }

        @Override
        public java.util.List<AdminReadGateway.DailySeriesRow> dailySeries(TenantScoped scope,
                java.time.Instant from, java.time.Instant to) {
            return java.util.List.of();
        }

        @Override
        public java.util.List<AdminStatRow> overviewMetrics(TenantScoped scope, java.time.Instant from,
                                                            java.time.Instant to) {
            return java.util.List.of();
        }

        @Override
        public CursorPage<AdminRow> list(TenantScoped scope, String subjectType, PublicId cursor, int limit,
                                         AdminFilter filter) {
            return new CursorPage<>(java.util.List.of(), null, false);
        }

        @Override
        public java.util.List<AdminStatRow> stats(TenantScoped scope, String subjectType,
                                                  java.time.Instant from, java.time.Instant to) {
            return java.util.List.of();
        }

        @Override
        public java.util.List<AdminReadGateway.RetentionCohortRow> retentionCohorts(TenantScoped scope,
                Instant cohortFrom, Instant to) {
            return java.util.List.of();
        }
    }

    /**
     * 按序号生成行的读替身：游标即上一行 id，用于验证"全量扫描"类判据而不必预先排好整张表。
     */
    static final class CountingRead implements AdminReadGateway {

        @Override
        public OpsSnapshot opsSnapshot(TenantScoped scope, Instant dayStart) {
            return new OpsSnapshot(0, null, 0, 0);
        }

        private final java.util.List<AdminRow> rows = new java.util.ArrayList<>();
        private final java.util.Map<String, Integer> positions = new java.util.HashMap<>();

        CountingRead(int total) {
            for (int index = 0; index < total; index += 1) {
                AdminRow row = row(PublicId.random(), TENANT_A, "138****0000", false);
                rows.add(row);
                positions.put(row.recordId().value(), index);
            }
        }

        @Override
        public java.util.List<AdminRow> exportBatch(TenantScoped scope, String subjectType,
                                                    PublicId cursor, int limit) {
            int start = cursor == null ? 0 : positions.getOrDefault(cursor.value(), -1) + 1;
            int end = Math.min(rows.size(), start + limit);
            return start >= end ? java.util.List.of() : java.util.List.copyOf(rows.subList(start, end));
        }

        @Override
        public java.util.Set<String> subjectTypes() {
            return java.util.Set.of("user");
        }

        @Override
        public AdminReadGateway.QueuesOverview queueOverview(TenantScoped scope, Instant now) {
            return new AdminReadGateway.QueuesOverview(0, 0, 0, 0, 0, 0, 0, 0, 0);
        }

        @Override
        public AdminReadGateway.FunnelStats funnel(TenantScoped scope, Instant from, Instant to) {
            return new AdminReadGateway.FunnelStats(0, 0, 0, 0, 0, 0, 0, 0);
        }

        @Override
        public SecondhandEfficiency secondhandEfficiency(TenantScoped scope, Instant from, Instant asOf,
                                                         SecondhandEfficiencyFilter filter) {
            throw new UnsupportedOperationException();
        }

        @Override
        public java.util.List<SecondhandCompletionGroup> secondhandCompletionGroups(TenantScoped scope,
                                                                                   Instant from, Instant asOf) {
            throw new UnsupportedOperationException();
        }

        @Override
        public java.util.List<AdminReadGateway.DailySeriesRow> dailySeries(TenantScoped scope,
                Instant from, Instant to) {
            return java.util.List.of();
        }

        @Override
        public java.util.List<AdminStatRow> overviewMetrics(TenantScoped scope, Instant from, Instant to) {
            return java.util.List.of();
        }

        @Override
        public CursorPage<AdminRow> list(TenantScoped scope, String subjectType, PublicId cursor, int limit,
                                         AdminFilter filter) {
            return new CursorPage<>(java.util.List.of(), null, false);
        }

        @Override
        public java.util.List<AdminStatRow> stats(TenantScoped scope, String subjectType,
                                                  Instant from, Instant to) {
            return java.util.List.of();
        }

        @Override
        public java.util.List<AdminReadGateway.RetentionCohortRow> retentionCohorts(TenantScoped scope,
                Instant cohortFrom, Instant to) {
            return java.util.List.of();
        }
    }

    private ExportJob queuedJob() {
        ExportJob job = new ExportJob(PublicId.random(), TENANT_A, PublicId.random(), "user",
                "resource=USERS format=CSV piiMode=MASKED", 0L, List.of("phone"), ExportJob.STATE_PENDING,
                null, T0, null);
        jobs.insert(job);
        return job;
    }

    private static AdminRow row(PublicId id, long tenantId, String phoneValue, boolean masked) {
        return new AdminRow("user", id, tenantId, "ACTIVE", T0,
                List.of(new AdminField("phone", phoneValue, masked), new AdminField("nickname", "阿肥", false)));
    }

    /** 指定昵称的变体：用于验证用户可控字段进 CSV 前的公式中和。 */
    private static AdminRow row(PublicId id, long tenantId, String phoneValue, String nickname, boolean masked) {
        return new AdminRow("user", id, tenantId, "ACTIVE", T0,
                List.of(new AdminField("phone", phoneValue, masked), new AdminField("nickname", nickname, false)));
    }

    private String artifactOf(ExportJob job) {
        return jobs.rows.get(job.id()).artifactKey();
    }

    @Test
    @DisplayName("QUEUED→RUNNING→SUCCEEDED：rowCount、过期时刻、产物进对象存储且 masked 字段以占位写出")
    void runsJobToDone() {
        ExportJob job = queuedJob();
        read.table.add(row(PublicId.random(), TENANT_A, "[MASKED]", true));
        read.table.add(row(PublicId.random(), TENANT_A, "138****0000", false));

        AdminExportJobWorker.BatchSummary summary = worker.runDueBatch("w1", 10);

        assertThat(summary.claimed()).isEqualTo(1);
        assertThat(summary.succeeded()).isEqualTo(1);
        assertThat(summary.failed()).isZero();
        ExportJob done = jobs.rows.get(job.id());
        assertThat(done.state()).isEqualTo(ExportJob.STATE_DONE);
        assertThat(done.rowCount()).isEqualTo(2L);
        assertThat(done.downloadUrlExpiresAt()).isEqualTo(T0.plus(URL_TTL));
        assertThat(done.finishedAt()).isEqualTo(T0);
        assertThat(done.artifactKey()).isNotBlank();
        String csv = new String(storage.objects.get(artifactOf(job)), StandardCharsets.UTF_8);
        assertThat(csv).startsWith("recordId,tenantId,state,createdAt,phone,nickname");
        assertThat(csv).contains("[MASKED]").contains("138****0000");
    }

    @Test
    @DisplayName("CSV 公式注入：以 = + - @ 或制表符开头的单元格前置单引号，避免被表格软件当公式执行")
    void csvNeutralizesFormulaInjection() {
        ExportJob job = queuedJob();
        read.table.add(row(PublicId.random(), TENANT_A, "138****0000", "=cmd|' /C calc'!A0", false));
        read.table.add(row(PublicId.random(), TENANT_A, "138****0001", "  +1+1", false));
        read.table.add(row(PublicId.random(), TENANT_A, "138****0002", "@SUM(A1)", false));

        worker.runDueBatch("w1", 10);

        String csv = new String(storage.objects.get(artifactOf(job)), StandardCharsets.UTF_8);
        // 危险前缀被中和成文本，且原始载荷不会以裸 "=" 开头出现在任何一列
        assertThat(csv).contains("'=cmd|' /C calc'!A0");
        assertThat(csv).contains("'  +1+1");
        assertThat(csv).contains("'@SUM(A1)");
        assertThat(csv).doesNotContain(",=cmd");
    }

    @Test
    @DisplayName("公式中和只针对首字符，普通负号数值与普通文本不受影响")
    void csvFormulaNeutralizationIsNarrow() {
        assertThat(AdminExportJobWorker.neutralizeFormula("阿肥")).isEqualTo("阿肥");
        assertThat(AdminExportJobWorker.neutralizeFormula("")).isEmpty();
        assertThat(AdminExportJobWorker.neutralizeFormula(null)).isEmpty();
        assertThat(AdminExportJobWorker.neutralizeFormula("   ")).isEqualTo("   ");
        assertThat(AdminExportJobWorker.neutralizeFormula("=1+1")).isEqualTo("'=1+1");
        assertThat(AdminExportJobWorker.neutralizeFormula(" -12")).isEqualTo("' -12");
        assertThat(AdminExportJobWorker.neutralizeFormula("138****0000")).isEqualTo("138****0000");
    }

    @Test
    @DisplayName("超过单任务行数上限：worker 终态 FAILED 且不落产物（P2-35）")
    void rowLimitFailsWorkerJob() {
        AdminExportJobWorker capped = new AdminExportJobWorker(jobs,
                new CountingRead(AdminQueryService.EXPORT_ROW_LIMIT + 1), storage, time, 500, URL_TTL, URL_TTL, 1);
        ExportJob job = queuedJob();

        AdminExportJobWorker.BatchSummary summary = capped.runDueBatch("w1", 10);

        assertThat(summary.failed()).isEqualTo(1);
        ExportJob failed = jobs.rows.get(job.id());
        assertThat(failed.state()).isEqualTo(ExportJob.STATE_FAILED);
        assertThat(failed.failureReason()).contains("上限");
        assertThat(storage.objects).as("超限不产出半截 CSV").isEmpty();
    }

    @Test
    @DisplayName("创建导出时的预扫同样受行数上限约束（P2-35）")
    void preScanRowLimitRejectsCreation() {
        AdminQueryService service = new AdminQueryService(new CountingRead(AdminQueryService.EXPORT_ROW_LIMIT + 1),
                mock(CrossTenantReadGateway.class), mock(CrossTenantRollupGateway.class), jobs,
                mock(OperationAuditGateway.class), time);

        assertThatThrownBy(() -> service.createExportJob(ActiveTenant.of(TENANT_A, PublicId.random()),
                "user", "scope=all", "filter", List.of("phone"), "CSV"))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.QUOTA_EXCEEDED));
        assertThat(jobs.rows).as("超限任务不落库").isEmpty();
    }

    @Test
    @DisplayName("存储未配置（fail-closed）→ FAILED 终态并带失败原因，不再是假成功")
    void storageFailureMarksFailedWithReason() {
        ExportJob job = queuedJob();
        read.table.add(row(PublicId.random(), TENANT_A, "[MASKED]", true));
        storage.failWrites = true;

        AdminExportJobWorker.BatchSummary summary = worker.runDueBatch("w1", 10);

        assertThat(summary.failed()).isEqualTo(1);
        ExportJob failed = jobs.rows.get(job.id());
        assertThat(failed.state()).isEqualTo(ExportJob.STATE_FAILED);
        assertThat(failed.failureReason()).contains("对象存储");
        assertThat(failed.downloadUrlExpiresAt()).isNull();
    }

    @Test
    @DisplayName("下载过期：DONE→EXPIRED（唯一可离开终态的迁移），产物同步删除")
    void expiresDoneJobsAndDeletesArtifact() {
        ExportJob job = queuedJob();
        read.table.add(row(PublicId.random(), TENANT_A, "[MASKED]", true));
        worker.runDueBatch("w1", 10);
        assertThat(storage.objects).containsKey(artifactOf(job));

        time.advance(Duration.ofMinutes(31));
        int expired = worker.expireOverdue();

        assertThat(expired).isEqualTo(1);
        assertThat(jobs.rows.get(job.id()).state()).isEqualTo(ExportJob.STATE_EXPIRED);
        assertThat(storage.objects).doesNotContainKey(artifactOf(job));
    }

    @Test
    @DisplayName("崩溃恢复：RUNNING 超过租约无终态 → 收回 PENDING，新租约独立产物")
    void reclaimsStaleRunningAndReruns() {
        ExportJob job = queuedJob();
        read.table.add(row(PublicId.random(), TENANT_A, "[MASKED]", true));
        // 模拟持有人崩溃：手动推进 RUNNING 后不再有下文
        jobs.update(job.withState(ExportJob.STATE_RUNNING, null, T0, null), ExportJob.STATE_PENDING);

        assertThat(worker.reclaimStale()).isZero(); // 租约内，不动

        time.advance(Duration.ofMinutes(31));
        assertThat(worker.reclaimStale()).isEqualTo(1);
        assertThat(jobs.rows.get(job.id()).state()).isEqualTo(ExportJob.STATE_PENDING);

        worker.runDueBatch("w2", 10);
        ExportJob done = jobs.rows.get(job.id());
        assertThat(done.state()).isEqualTo(ExportJob.STATE_DONE);
        assertThat(done.rowCount()).isEqualTo(1L);
    }

    @Test
    @DisplayName("回收使用运行租约时间而非创建时间：老任务刚被抢占时不得立即回收")
    void doesNotReclaimOldJobImmediatelyAfterClaim() {
        ExportJob old = new ExportJob(PublicId.random(), TENANT_A, PublicId.random(), "user",
                "resource=USERS format=CSV piiMode=MASKED", 0L, List.of("phone"),
                ExportJob.STATE_PENDING, null, T0.minus(Duration.ofDays(2)), null);
        jobs.insert(old);

        ExportJob running = old.withState(ExportJob.STATE_RUNNING, null, T0, null);
        assertThat(running.runningAt()).isEqualTo(T0);
        jobs.update(running, ExportJob.STATE_PENDING);

        assertThat(worker.reclaimStale()).isZero();
        time.advance(Duration.ofMinutes(31));
        assertThat(worker.reclaimStale()).isEqualTo(1);
    }

    @Test
    @DisplayName("多副本竞争：同一条 PENDING 只被一个 worker 抢到（CAS 输家跳过不失败）")
    void onlyOneWorkerWinsTheClaim() {
        ExportJob job = queuedJob();
        read.table.add(row(PublicId.random(), TENANT_A, "[MASKED]", true));

        AdminExportJobWorker.BatchSummary first = worker.runDueBatch("w1", 10);
        AdminExportJobWorker.BatchSummary second = worker.runDueBatch("w2", 10);

        assertThat(first.claimed()).isEqualTo(1);
        assertThat(second.claimed()).isZero();
        assertThat(jobs.rows.get(job.id()).state()).isEqualTo(ExportJob.STATE_DONE);
    }

    @Test
    @DisplayName("旧租约恢复后不能提交或删除新租约已完成的导出文件")
    void reclaimedWorkerCannotOverwriteOrDeleteNewArtifact() {
        ExportJob job = queuedJob();
        read.table.add(row(PublicId.random(), TENANT_A, "[MASKED]", true));
        storage.afterFirstWrite = () -> {
            time.advance(Duration.ofMinutes(31));
            assertThat(worker.reclaimStale()).isEqualTo(1);
            assertThat(worker.runDueBatch("w2", 1).succeeded()).isEqualTo(1);
        };

        worker.runDueBatch("w1", 1);

        ExportJob done = jobs.rows.get(job.id());
        assertThat(done.state()).isEqualTo(ExportJob.STATE_DONE);
        ActiveTenant admin = new ActiveTenant(PublicId.random(), TENANT_A, TENANT_A,
                ActorRole.SCHOOL_ADMIN, 1L, null);
        String signedKey = worker.download(admin, job.id()).url().split("\\?", 2)[0].substring(9);
        assertThat(storage.objects).containsKey(signedKey);
        assertThat(new String(storage.objects.get(signedKey), StandardCharsets.UTF_8)).contains("[MASKED]");
    }

    @Test
    @DisplayName("RUNNING→PENDING→RUNNING 后旧租约不可越过新租约的 CAS")
    void staleRunningAttemptCannotCompleteNewRunningLease() {
        ExportJob job = queuedJob();
        read.table.add(row(PublicId.random(), TENANT_A, "[MASKED]", true));
        storage.afterFirstWrite = () -> {
            String oldToken = jobs.rows.get(job.id()).leaseToken();
            time.advance(Duration.ofMinutes(31));
            assertThat(worker.reclaimStale()).isEqualTo(1);
            ExportJob pending = jobs.rows.get(job.id());
            ExportJob next = pending.withState(ExportJob.STATE_RUNNING, null, time.now(), null);
            assertThat(jobs.update(next, ExportJob.STATE_PENDING)).isTrue();
            assertThat(next.leaseToken()).isNotEqualTo(oldToken);
        };

        worker.runDueBatch("w1", 1);

        ExportJob current = jobs.rows.get(job.id());
        assertThat(current.state()).isEqualTo(ExportJob.STATE_RUNNING);
        assertThat(current.failureReason()).isNull();
        assertThat(storage.objects).isEmpty();
    }

    @Test
    void preMigrationDoneJobStillSignsLegacyArtifactKey() {
        ExportJob job = queuedJob();
        ExportJob legacy = new ExportJob(job.id(), job.tenantId(), job.requestedBy(), job.scope(),
                job.filterSummary(), 1L, job.maskedColumns(), ExportJob.STATE_DONE,
                T0.plus(URL_TTL), T0, T0);
        jobs.rows.put(job.id(), legacy);
        ActiveTenant admin = new ActiveTenant(PublicId.random(), TENANT_A, TENANT_A,
                ActorRole.SCHOOL_ADMIN, 1L, null);

        assertThat(worker.download(admin, job.id()).url())
                .contains("admin-exports/" + TENANT_A + "/" + job.id().value() + ".csv");
    }

    @Test
    void schoolAdminCannotDownloadLegacyPlatformExport() {
        ExportJob job = new ExportJob(PublicId.random(), null, PublicId.random(), "user",
                "resource=USERS format=CSV piiMode=MASKED", 1L, List.of("phone"),
                ExportJob.STATE_DONE, T0.plus(URL_TTL), T0, T0);
        jobs.insert(job);
        ActiveTenant schoolAdmin = new ActiveTenant(PublicId.random(), TENANT_A, TENANT_A,
                ActorRole.SCHOOL_ADMIN, 1L, null);

        assertThatThrownBy(() -> worker.download(schoolAdmin, job.id()))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .extracting(error -> ((com.feige.v2.kernel.error.V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.TENANT_MISMATCH);

        ActiveTenant platformWithoutScope = new ActiveTenant(PublicId.random(), ActiveTenant.PLATFORM_SCOPE,
                null, ActorRole.PLATFORM_ADMIN, 1L, java.util.Set.of());
        assertThatThrownBy(() -> worker.download(platformWithoutScope, job.id()))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .extracting(error -> ((com.feige.v2.kernel.error.V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.TENANT_MISMATCH);

        ActiveTenant platformAdmin = new ActiveTenant(PublicId.random(), ActiveTenant.PLATFORM_SCOPE,
                null, ActorRole.PLATFORM_ADMIN, 1L, java.util.Set.of(ActiveTenant.PLATFORM_SCOPE));
        assertThat(worker.download(platformAdmin, job.id()).url()).contains(job.id().value());
    }

    @Test
    @DisplayName("取件：DONE 任务按 key+过期时刻重推签名 URL；过期后 404")
    void downloadDerivesSignedUrlAndRefusesExpired() {
        ExportJob job = queuedJob();
        read.table.add(row(PublicId.random(), TENANT_A, "[MASKED]", true));
        worker.runDueBatch("w1", 10);

        ActiveTenant admin = new ActiveTenant(PublicId.random(), TENANT_A, TENANT_A, ActorRole.SCHOOL_ADMIN,
                1L, null);
        AdminExportJobWorker.Download download = worker.download(admin, job.id());
        assertThat(download.url()).contains("signed://").contains(job.id().value());
        assertThat(download.expiresAt()).isEqualTo(T0.plus(URL_TTL));

        time.advance(Duration.ofMinutes(31));
        worker.expireOverdue();
        assertThatThrownBy(() -> worker.download(admin, job.id()))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
    }

    @Test
    @DisplayName("平台角色没有 PLATFORM_SCOPE 时不能下载其他学校的导出")
    void platformAdminWithoutPlatformScopeCannotDownloadOtherTenantExport() {
        ExportJob job = queuedJob();
        read.table.add(row(PublicId.random(), TENANT_A, "[MASKED]", true));
        worker.runDueBatch("w1", 10);

        ActiveTenant platformWithoutScope = new ActiveTenant(PublicId.random(), ActiveTenant.PLATFORM_SCOPE,
                null, ActorRole.PLATFORM_ADMIN, 1L, java.util.Set.of());

        assertThatThrownBy(() -> worker.download(platformWithoutScope, job.id()))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .extracting(error -> ((com.feige.v2.kernel.error.V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.TENANT_MISMATCH);
    }

    @Test
    @DisplayName("跨租户防线：批次里出现收窄集合之外的学校 → FAILED（原因点名学校）")
    void tenantLeakInBatchFailsTheJob() {
        ExportJob job = queuedJob();
        read.leaks.add(row(PublicId.random(), 202L, "[MASKED]", true));

        worker.runDueBatch("w1", 10);

        ExportJob failed = jobs.rows.get(job.id());
        assertThat(failed.state()).isEqualTo(ExportJob.STATE_FAILED);
        assertThat(failed.failureReason()).contains("202");
    }

    // ------------------------------------------------------------------ 假件

    /** 记录对象存储；failWrites 模拟 fail-closed 适配器（未配置 OSS 的拒绝式实现）。 */
    static final class FakeBlob implements BlobStorageGateway {

        final Map<String, byte[]> objects = new LinkedHashMap<>();
        boolean failWrites;
        Runnable afterFirstWrite;

        @Override
        public void put(String objectKey, byte[] payload) {
            if (failWrites) {
                throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("对象存储不可用：导出产物无处落盘");
            }
            if (objects.containsKey(objectKey)) {
                throw new StorageConflictException("export artifact already exists: " + objectKey);
            }
            objects.put(objectKey, payload.clone());
            Runnable callback = afterFirstWrite;
            afterFirstWrite = null;
            if (callback != null) {
                callback.run();
            }
        }

        @Override
        public byte[] readPrefix(String objectKey, int maxBytes) {
            byte[] all = objects.get(objectKey);
            return all == null ? new byte[0]
                    : java.util.Arrays.copyOf(all, Math.min(maxBytes, all.length));
        }

        @Override
        public boolean exists(String objectKey) {
            return objects.containsKey(objectKey);
        }

        @Override
        public void delete(String objectKey) {
            objects.remove(objectKey);
        }

        @Override
        public SignedUrl sign(String objectKey, Instant expiresAt, String aclVersion) {
            return new SignedUrl("signed://" + objectKey + "?acl=" + aclVersion, expiresAt, aclVersion, "sig");
        }

        @Override
        public Optional<MediaMetadata> stat(String objectKey) {
            byte[] all = objects.get(objectKey);
            return all == null ? Optional.empty()
                    : Optional.of(new MediaMetadata(all.length, "text/csv", "etag-" + objectKey));
        }
    }

    /** 可拨动的时钟：租约/过期扫描的时间都从这里走。 */
    static final class MutableTime implements TimeProvider {

        private Instant now;

        MutableTime(Instant start) {
            this.now = start;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public Instant now() {
            return now;
        }
    }
}
