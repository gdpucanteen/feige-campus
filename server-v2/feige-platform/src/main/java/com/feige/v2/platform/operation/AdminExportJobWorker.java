package com.feige.v2.platform.operation;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.AdminExportJobRepository;
import com.feige.v2.platform.port.AdminReadGateway;
import com.feige.v2.platform.port.BlobStorageGateway;

/**
 * 管理端导出 worker：把 {@code admin_export_job} 的状态机跑完的执行器。
 *
 * <p>状态机（契约 {@code ExportJob.state}，表值在仓储常量里）：
 * <pre>
 *   PENDING(QUEUED) → RUNNING → DONE(SUCCEEDED, 带签名下载地址+过期时刻)
 *                            ↘ FAILED（原因并进 filter 事实串，withFailure）
 *   RUNNING（worker 崩溃遗留）→（租约过期回收）→ PENDING
 *   DONE →（下载地址过期扫描）→ EXPIRED（唯一允许离开终态的迁移，产物同步删除）
 * </pre>
 * <ul>
 *   <li><b>租约</b>：领取生成唯一 lease_token，RUNNING 的迁移同时按状态和 token 做 CAS——
 *       多副本只有一个 worker 能把 PENDING 推进 RUNNING；RUNNING 中的行超过 {@code staleAfter}
 *       仍无终态，视为持有人已死，收回来重排；旧持有人不能提交或删除新产物。</li>
 *   <li><b>重试</b>：批次读取的瞬时故障在本次持有内做有限重试（{@code maxBatchAttempts}），
 *       耗尽即 FAILED 终态并落原因——导出是可重发起的读路径，不做无限重试循环，
 *       失败任务留在终态让人看得见，比静默重排队更可审计。</li>
 *   <li><b>文件存储</b>：每次领取使用独立 key，DONE 的实际产物 key 落库供下载和过期回收，
 *       下载地址由网关签名（{@code sign(key, expiresAt, acl)}），过期时刻落在
 *       {@code download_url_expires_at}——URL 本身不入库：签名可由 key+过期时刻随时重推，
 *       库里存签名反而制造第二份会过期的事实。对象存储未配置（fail-closed 适配器）时任务
 *       FAILED 并点名原因，绝不假装成功。</li>
 *   <li><b>PII</b>：行数据一律来自 {@code AdminReadGateway#exportBatch}——网关在投影层脱敏，
 *       masked 字段到 worker 手里已是 {@code [MASKED]} 占位；worker 不接触任何原列。</li>
 * </ul>
 */
public class AdminExportJobWorker {

    /** 一次批次处理的产出（告警与日志读这一格）。 */
    public record BatchSummary(int claimed, int succeeded, int failed, int requeued, int expired) {

        public static BatchSummary empty() {
            return new BatchSummary(0, 0, 0, 0, 0);
        }
    }

    /**
     * 取件视图：任务事实（scope/state/rowCount/failureReason）+ 本次重签的短时效地址。
     * {@code resourceScope} 用创建时登记的契约词表，web 层原样透出、不做二次翻译。
     */
    public record Download(PublicId jobId, String resourceScope, String state, Long rowCount,
                           String url, Instant expiresAt, String failureReason, String format) {
    }

    /** CSV 一行的字段名（列序固定，产物可被机器复核）。 */
    static final List<String> HEADER = List.of("recordId", "tenantId", "state", "createdAt");

    private final AdminExportJobRepository jobs;
    private final AdminReadGateway read;
    private final BlobStorageGateway storage;
    private final TimeProvider time;
    private final int batchSize;
    private final Duration urlTtl;
    private final Duration staleAfter;
    private final int maxBatchAttempts;

    private record Configuration(AdminExportJobRepository jobs, AdminReadGateway read,
                                 BlobStorageGateway storage, TimeProvider time,
                                 int batchSize, Duration urlTtl, Duration staleAfter,
                                 int maxBatchAttempts) {
    }

    public AdminExportJobWorker(AdminExportJobRepository jobs, AdminReadGateway read, BlobStorageGateway storage,
                                TimeProvider time, int batchSize, Duration urlTtl, Duration staleAfter,
                                int maxBatchAttempts) {
        this(validate(jobs, read, storage, time, batchSize, urlTtl, staleAfter, maxBatchAttempts));
    }

    private AdminExportJobWorker(Configuration configuration) {
        this.jobs = configuration.jobs();
        this.read = configuration.read();
        this.storage = configuration.storage();
        this.time = configuration.time();
        this.batchSize = configuration.batchSize();
        this.urlTtl = configuration.urlTtl();
        this.staleAfter = configuration.staleAfter();
        this.maxBatchAttempts = configuration.maxBatchAttempts();
    }

    private static Configuration validate(AdminExportJobRepository jobs, AdminReadGateway read,
                                          BlobStorageGateway storage, TimeProvider time, int batchSize,
                                          Duration urlTtl, Duration staleAfter, int maxBatchAttempts) {
        Objects.requireNonNull(jobs, "jobs");
        Objects.requireNonNull(read, "read");
        Objects.requireNonNull(storage, "storage");
        Objects.requireNonNull(time, "time");
        Objects.requireNonNull(urlTtl, "urlTtl");
        Objects.requireNonNull(staleAfter, "staleAfter");
        if (batchSize < 1 || batchSize > AdminQueryService.EXPORT_BATCH_SIZE) {
            throw new IllegalArgumentException("导出批次必须落在 1~" + AdminQueryService.EXPORT_BATCH_SIZE);
        }
        if (urlTtl.isNegative() || urlTtl.isZero() || staleAfter.isNegative() || staleAfter.isZero()) {
            throw new IllegalArgumentException("下载 TTL 与陈旧租约阈值必须为正");
        }
        if (maxBatchAttempts < 1) {
            throw new IllegalArgumentException("批次重试次数必须 >= 1");
        }

        return new Configuration(jobs, read, storage, time, batchSize, urlTtl, staleAfter, maxBatchAttempts);
    }

    // ---------------------------------------------------------------- 执行

    /** 领取并执行一批 PENDING 任务；每个任务独立成败，坏任务不拖垮整批。 */
    public BatchSummary runDueBatch(String workerId, int limit) {
        Objects.requireNonNull(workerId, "workerId");
        if (workerId.isBlank()) {
            throw new IllegalArgumentException("导出 workerId 不能为空：多副本占有关依赖它");
        }
        int claimed = 0;
        int succeeded = 0;
        int failed = 0;
        for (AdminExportJobRepository.ExportJob queued : jobs.listByState(
                AdminExportJobRepository.ExportJob.STATE_PENDING, limit)) {
            AdminExportJobRepository.ExportJob running =
                    queued.withState(AdminExportJobRepository.ExportJob.STATE_RUNNING, null, time.now(), null);
            if (!jobs.update(running, AdminExportJobRepository.ExportJob.STATE_PENDING)) {
                continue; // 被其它副本抢走：本副本跳过，不算失败
            }
            claimed++;
            try {
                finish(running);
                succeeded++;
            } catch (Exception ex) {
                failQuietly(running, ex);
                failed++;
            }
        }
        return new BatchSummary(claimed, succeeded, failed, 0, 0);
    }

    /** 执行到终态：逐批读 →（CSV 或 XLSX）→ 对象存储 → DONE（带过期时刻）。 */
    private void finish(AdminExportJobRepository.ExportJob running) {
        // 平台级任务（tenant_id NULL）需要"给谁看"的显式跨校口径，本期没有该口径：fail-closed 拒绝
        if (running.tenantId() == null) {
            throw ErrorCode.VALIDATION_FAILED.of("平台级导出任务（租户为空）没有可收窄的学校范围，拒绝执行");
        }
        AdminReadGateway.TenantScoped scope = AdminReadGateway.TenantScoped.self(
                running.tenantId(), running.requestedBy());
        List<String> header = null;
        List<List<String>> grid = new ArrayList<>();
        long total = 0L;
        PublicId cursor = null;
        while (true) {
            List<AdminReadGateway.AdminRow> batch = readWithRetry(scope, running, cursor);
            if (header == null && !batch.isEmpty()) {
                header = headerOf(batch);
                grid.add(header);
            }
            for (AdminReadGateway.AdminRow row : batch) {
                if (running.tenantId() != null && row.tenantId() != running.tenantId()) {
                    throw ErrorCode.TENANT_MISMATCH.of("导出批次出现收窄集合之外的学校: " + row.tenantId());
                }
                grid.add(valuesOf(row));
                total++;
                if (total > AdminQueryService.EXPORT_ROW_LIMIT) {
                    throw ErrorCode.QUOTA_EXCEEDED.of("导出超过单任务上限 "
                            + AdminQueryService.EXPORT_ROW_LIMIT + " 行，请缩小筛选范围");
                }
            }
            if (batch.size() < batchSize) {
                break;
            }
            PublicId next = batch.get(batch.size() - 1).recordId();
            // 游标不推进 = 数据源翻页坏了（网关没按 id 前进），继续循环只会无限复制同一批行：
            // 这是数据事故，必须当场失败，而不是靠内存耗尽来终止
            if (next.equals(cursor)) {
                throw ErrorCode.INTERNAL_ERROR.of("导出批次游标未推进（subject=" + running.scope()
                        + " cursor=" + next.value() + "），翻页读已损坏");
            }
            cursor = next;
        }
        byte[] artifact = renderArtifact(running, header, grid);
        String key = objectKey(running);
        storage.put(key, artifact);
        AdminExportJobRepository.ExportJob done = running.withState(
                AdminExportJobRepository.ExportJob.STATE_DONE, total, time.now(), time.now().plus(urlTtl))
                .withArtifactKey(key);
        if (!jobs.update(done, AdminExportJobRepository.ExportJob.STATE_RUNNING)) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("导出任务被并发迁移（租约被回收或重复执行）");
        }
    }

    /** 按任务登记的 format 分流：XLSX 走 OOXML 写出器，其余走 RFC4180 CSV。 */
    private static byte[] renderArtifact(AdminExportJobRepository.ExportJob job,
                                         List<String> header, List<List<String>> grid) {
        if (AdminExportJobRepository.ExportJob.FORMAT_XLSX.equals(job.format())) {
            List<String> head = header == null ? List.of() : header;
            List<List<String>> rows = header == null ? grid : grid.subList(1, grid.size());
            return XlsxArtifactWriter.render(head, rows);
        }
        StringBuilder csv = new StringBuilder();
        for (List<String> line : grid) {
            if (csv.length() > 0) {
                csv.append("\r\n");
            }
            csv.append(csvLine(line));
        }
        return csv.toString().getBytes(StandardCharsets.UTF_8);
    }

    /** 批次读取的有限重试：瞬时抖动在本持有内消化，耗尽后把异常抛给 FAILED 路径。 */
    private List<AdminReadGateway.AdminRow> readWithRetry(AdminReadGateway.TenantScoped scope,
                                                          AdminExportJobRepository.ExportJob running,
                                                          PublicId cursor) {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= maxBatchAttempts; attempt++) {
            try {
                return read.exportBatch(scope, running.scope(), cursor, batchSize);
            } catch (RuntimeException ex) {
                last = ex;
            }
        }
        throw last;
    }

    /** 终态失败：原因并进 filter 事实串随 CAS 落库；CAS 再失败说明租约已被回收，让当次结果让位。 */
    private void failQuietly(AdminExportJobRepository.ExportJob running, Exception ex) {
        String reason = ex.getMessage() == null || ex.getMessage().isBlank()
                ? ex.getClass().getSimpleName() : ex.getMessage();
        try {
            jobs.update(running.withFailure(reason, time.now()),
                    AdminExportJobRepository.ExportJob.STATE_RUNNING);
        } catch (RuntimeException suppressed) {
            // 任务已被回收/迁移：本次执行作废，不做二次伤害
        }
        // FAILED 是终态，过期扫描只收 DONE 的产物——本次已写出的半成品必须当场清掉，
        // 否则对象存储里留一份没有任务会再指向它的孤儿文件
        try {
            storage.delete(objectKey(running));
        } catch (RuntimeException cleanupFailed) {
            // 清理失败不改变终态事实：任务已 FAILED 且带原因，孤儿文件交由存储侧生命周期策略
        }
    }

    // ---------------------------------------------------------------- 回收与过期

    /** 崩溃恢复：RUNNING 超过 {@code staleAfter} 仍无终态的行收回 PENDING（CAS 只有一个收法）。 */
    public int reclaimStale() {
        Instant threshold = time.now().minus(staleAfter);
        int requeued = 0;
        for (AdminExportJobRepository.ExportJob stale : jobs.listByState(
                AdminExportJobRepository.ExportJob.STATE_RUNNING, Integer.MAX_VALUE)) {
            // created_at is queue age, not ownership age. Reclaim only after the
            // explicit RUNNING lease has exceeded the stale threshold.
            Instant leaseStartedAt = stale.runningAt();
            if (leaseStartedAt == null || leaseStartedAt.isAfter(threshold)) {
                continue;
            }
            AdminExportJobRepository.ExportJob requeuedJob = stale.withState(
                    AdminExportJobRepository.ExportJob.STATE_PENDING, null, null, null);
            if (jobs.update(requeuedJob, AdminExportJobRepository.ExportJob.STATE_RUNNING)) {
                requeued++;
            }
        }
        return requeued;
    }

    /** 下载过期扫描：DONE 且地址已过期的任务转 EXPIRED，并删除对象存储里的产物。 */
    public int expireOverdue() {
        Instant now = time.now();
        int expired = 0;
        for (AdminExportJobRepository.ExportJob job : jobs.listExpiredDownloads(now, Integer.MAX_VALUE)) {
            storage.delete(objectKey(job));
            if (jobs.update(job.expired(now), AdminExportJobRepository.ExportJob.STATE_DONE)) {
                expired++;
            }
        }
        return expired;
    }

    /**
     * 取件：任务 DONE 且未过期的，按 key+过期时刻重推签名 URL。
     * 下载路由（契约侧）就绪前这是导出子系统的取件入口；签名不落库，过期后这里直接拒绝。
     */
    public Download download(ActiveTenant tenant, PublicId jobId) {
        Objects.requireNonNull(tenant, "tenant");
        AdminExportJobRepository.ExportJob job = jobs.findById(jobId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("导出任务不存在: " + jobId));
        if (job.tenantId() == null
                ? !(tenant.isPlatformAdmin() && tenant.viewScope().contains(ActiveTenant.PLATFORM_SCOPE))
                : !tenant.viewScopeAllowed(job.tenantId())) {
            throw ErrorCode.TENANT_MISMATCH.of("导出任务不属于当前学校");
        }
        if (!AdminExportJobRepository.ExportJob.STATE_DONE.equals(job.state())) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("导出任务尚未完成或已不可取: " + job.state());
        }
        if (job.downloadUrlExpiresAt() == null || !time.now().isBefore(job.downloadUrlExpiresAt())) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("导出产物已过期回收");
        }
        BlobStorageGateway.SignedUrl signed = storage.sign(objectKey(job), job.downloadUrlExpiresAt(),
                "export:" + job.id().value());
        return new Download(job.id(), job.scope(), job.state(), job.rowCount(),
                signed.url(), signed.expiresAt(), job.failureReason(), job.format());
    }

    // ---------------------------------------------------------------- 私有

    private static String objectKey(AdminExportJobRepository.ExportJob job) {
        String base = "admin-exports/" + (job.tenantId() == null ? "platform" : job.tenantId()) + "/"
                + job.id().value();
        if (job.artifactKey() != null) {
            return job.artifactKey();
        }
        // Existing DONE rows predate the artifact_key column and retain their original key.
        String ext = AdminExportJobRepository.ExportJob.FORMAT_XLSX.equals(job.format()) ? ".xlsx" : ".csv";
        return job.leaseToken() == null ? base + ext : base + "/" + job.leaseToken() + ext;
    }

    private static List<String> headerOf(List<AdminReadGateway.AdminRow> batch) {
        List<String> header = new ArrayList<>(HEADER);
        if (!batch.isEmpty()) {
            for (AdminReadGateway.AdminField field : batch.get(0).fields()) {
                header.add(field.name());
            }
        }
        return header;
    }

    private static List<String> valuesOf(AdminReadGateway.AdminRow row) {
        List<String> values = new ArrayList<>(HEADER.size() + row.fields().size());
        values.add(row.recordId().value());
        values.add(String.valueOf(row.tenantId()));
        values.add(row.state() == null ? "" : row.state());
        values.add(row.createdAt() == null ? "" : row.createdAt().toString());
        for (AdminReadGateway.AdminField field : row.fields()) {
            values.add(field.value() == null ? "" : field.value());
        }
        return values;
    }

    /**
     * RFC 4180 转义 + 公式注入中和。
     *
     * <p>CSV 被 Excel / WPS / Numbers 打开时，以 {@code = + - @} 或制表符/回车开头的单元格会被当成公式
     * （DDE 载荷可执行外部命令）。导出列里有用户可控内容（昵称、标题、备注），因此除 RFC 4180 的
     * 引号转义外，还要在没有被引号包裹前先给危险前缀加一个单引号，让表格软件按文本处理。
     * 单引号在 Excel 单元格里不显示，仅作为"强制文本"标记。
     */
    private static String csvLine(List<String> values) {
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                line.append(',');
            }
            String value = neutralizeFormula(values.get(i));
            if (value.indexOf(',') >= 0 || value.indexOf('"') >= 0 || value.indexOf('\n') >= 0
                    || value.indexOf('\r') >= 0 || value.indexOf('\t') >= 0) {
                line.append('"').append(value.replace("\"", "\"\"")).append('"');
            } else {
                line.append(value);
            }
        }
        return line.toString();
    }

    /**
     * 中和表格软件的公式解析：首字符（跳过前导空格）为 {@code = + - @ \t \r} 时前置单引号。
     *
     * <p>只为导出安全，不改业务数据；XLSX 产物走 {@code t="inlineStr"}，本身不会被当公式求值，
     * 因此这里只作用于 CSV。
     */
    static String neutralizeFormula(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        int i = 0;
        while (i < raw.length() && raw.charAt(i) == ' ') {
            i++;
        }
        if (i >= raw.length()) {
            return raw;
        }
        return switch (raw.charAt(i)) {
            case '=', '+', '-', '@', '\t', '\r' -> "'" + raw;
            default -> raw;
        };
    }
}
