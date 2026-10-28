package com.feige.v2.platform.port;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import com.feige.v2.kernel.id.PublicId;

/**
 * {@code admin_export_job} 仓储端口（V6，GLOBAL 表）。
 *
 * <p>列对应：{@code id / tenant_id / requested_by / scope / filter_ciphertext / row_count /
 * masked_columns / state / download_url_expires_at / created_at / finished_at}。
 * {@code scope} 存的是**读模型网关的 subjectType**（如 {@code user}）：worker 重跑导出时
 * 要拿它直接调 {@code AdminReadGateway#exportBatch}；契约词（{@code USERS}）只活在
 * {@code filter_ciphertext} 的事实串里——历史上 scope 存过契约词，worker 一开跑就是
 * "未登记主体"，两套词表必须在登记处翻好，不能把翻译欠给执行时。
 *
 * <p>状态迁移用 CAS-on-state；RUNNING 迁移还须比较独立租约 token，防止回收重领后
 * RUNNING → PENDING → RUNNING 的 ABA 问题。
 *
 * <p>{@code tenant_id} 可为空 —— 平台级跨校导出正是如此登记，但必须同时落 operation_audit；
 * {@code masked_columns} 非空是导出生成的前置条件（PII 门禁据此校验）。
 */
public interface AdminExportJobRepository {

    boolean insert(ExportJob job);

    Optional<ExportJob> findById(PublicId id);

    /** @return false 表示状态或 RUNNING 租约不再匹配（被其它 worker 抢走） */
    boolean update(ExportJob job, String expectedState);

    List<ExportJob> listRecent(Long tenantId, int limit);

    /**
     * 按状态取队列（created_at 升序，先来先服务）：worker 的领单入口。
     *
     * <p>PENDING 是排队（{@link ExportJob#STATE_PENDING}），RUNNING 配合 {@code runningAt}
     * 检查租约超时（worker 在 RUNNING 中途崩溃时收回来重跑）。
     */
    List<ExportJob> listByState(String state, int limit);

    /** DONE 且下载地址已过期的任务（过期扫描的输入）；实现必须按 {@code download_url_expires_at} 判定。 */
    List<ExportJob> listExpiredDownloads(Instant now, int limit);

    /** 导出任务；{@code maskedColumns} 为空的任务不允许存在。 */
    record ExportJob(
            PublicId id,
            Long tenantId,
            PublicId requestedBy,
            String scope,
            String filterSummary,
            Long rowCount,
            List<String> maskedColumns,
            String state,
            Instant downloadUrlExpiresAt,
            Instant createdAt,
            Instant finishedAt,
            Instant runningAt,
            String leaseToken,
            String artifactKey,
            String format) {

        public static final String STATE_PENDING = "PENDING";
        public static final String STATE_RUNNING = "RUNNING";
        public static final String STATE_DONE = "DONE";
        public static final String STATE_FAILED = "FAILED";
        public static final String STATE_EXPIRED = "EXPIRED";

        public static final String FORMAT_CSV = "CSV";
        public static final String FORMAT_XLSX = "XLSX";

        /**
         * 失败原因在 {@code filterSummary} 里的标记后缀。表上没有 failure_reason 列
         * （V6 建表时的列集），把原因并进 filter 事实串里走同一套加密落库——
         * 原因与 resource/format 一样是"这个任务是什么、为什么成这样"的事实。
         */
        public static final String FAILURE_MARK = "|failure=";

        public ExportJob {
            maskedColumns = maskedColumns == null ? List.of() : List.copyOf(maskedColumns);
            if (maskedColumns.isEmpty()) {
                throw new IllegalArgumentException("导出任务必须登记 masked_columns");
            }
            format = format == null || format.isBlank()
                    ? FORMAT_CSV : format.trim().toUpperCase(Locale.ROOT);
        }

        /**
         * Compatibility constructor for callers that only persisted the original V6 columns.
         * New RUNNING jobs must be created through {@link #withState(String, Long, Instant, Instant)}
         * so that the lease start is recorded explicitly. Format defaults to CSV (V6 produced only CSV).
         */
        public ExportJob(PublicId id, Long tenantId, PublicId requestedBy, String scope,
                         String filterSummary, Long rowCount, List<String> maskedColumns, String state,
                         Instant downloadUrlExpiresAt, Instant createdAt, Instant finishedAt) {
            this(id, tenantId, requestedBy, scope, filterSummary, rowCount, maskedColumns, state,
                    downloadUrlExpiresAt, createdAt, finishedAt, null, null, null, FORMAT_CSV);
        }

        public ExportJob(PublicId id, Long tenantId, PublicId requestedBy, String scope,
                         String filterSummary, Long rowCount, List<String> maskedColumns, String state,
                         Instant downloadUrlExpiresAt, Instant createdAt, Instant finishedAt, Instant runningAt) {
            this(id, tenantId, requestedBy, scope, filterSummary, rowCount, maskedColumns, state,
                    downloadUrlExpiresAt, createdAt, finishedAt, runningAt, null, null, FORMAT_CSV);
        }

        public boolean finished() {
            return STATE_DONE.equals(state) || STATE_FAILED.equals(state) || STATE_EXPIRED.equals(state);
        }

        /**
         * 迁移状态。
         *
         * <p>PENDING → RUNNING → DONE/FAILED 是单向的；{@code downloadUrlExpiresAt} 只在 DONE 时携带，
         * 并作为下载链接的过期判定依据。
         */
        public ExportJob withState(String next, Long rows, Instant timestamp, Instant urlExpiresAt) {
            if (finished()) {
                throw new IllegalStateException("导出任务已处于终态 " + state + "，不可再迁移");
            }
            if (STATE_DONE.equals(next) && urlExpiresAt == null) {
                throw new IllegalArgumentException("DONE 必须带下载链接过期时间");
            }
            Instant stamp = STATE_DONE.equals(next) || STATE_FAILED.equals(next) ? timestamp : finishedAt;
            Instant leaseStartedAt = STATE_RUNNING.equals(next) ? timestamp
                    : STATE_PENDING.equals(next) ? null : runningAt;
            return new ExportJob(id, tenantId, requestedBy, scope, filterSummary,
                    rows == null ? rowCount : rows, maskedColumns, next,
                    STATE_DONE.equals(next) ? urlExpiresAt : downloadUrlExpiresAt, createdAt, stamp,
                    leaseStartedAt, STATE_RUNNING.equals(next) ? UUID.randomUUID().toString() : leaseToken,
                    artifactKey, format);
        }

        public ExportJob withArtifactKey(String key) {
            if (!STATE_DONE.equals(state) || key == null || key.isBlank()) {
                throw new IllegalArgumentException("Only a completed export can reference a nonempty artifact key");
            }
            return new ExportJob(id, tenantId, requestedBy, scope, filterSummary, rowCount, maskedColumns,
                    state, downloadUrlExpiresAt, createdAt, finishedAt, runningAt, leaseToken, key, format);
        }

        /**
         * 终态失败并携带原因：原因并进 filterSummary（{@link #FAILURE_MARK} 标记），
         * 随 {@code update} 的 filter 列一起落库，读侧经 {@link #failureReason()} 取回。
         */
        public ExportJob withFailure(String reason, Instant at) {
            if (reason == null || reason.isBlank()) {
                throw new IllegalArgumentException("FAILED 必须带失败原因");
            }
            String trimmed = reason.length() > 500 ? reason.substring(0, 500) : reason;
            String summary = (filterSummary == null || filterSummary.isBlank() ? "" : filterSummary + " ")
                    + FAILURE_MARK + trimmed;
            ExportJob failed = withState(STATE_FAILED, null, at, null);
            return new ExportJob(id, tenantId, requestedBy, scope, summary, rowCount, maskedColumns,
                    failed.state(), failed.downloadUrlExpiresAt(), createdAt, failed.finishedAt(),
                    failed.runningAt(), failed.leaseToken(), failed.artifactKey(), format);
        }

        /**
         * 下载地址过期（DONE → EXPIRED）：唯一允许"离开终态"的迁移——它不是重跑任务，
         * 而是把"产物还能不能取"这个事实改写成 EXPIRED；rowCount 与审计事实保留。
         * {@code withState} 拒绝从终态出发是刻意的，本迁移必须显式走这里。
         */
        public ExportJob expired(Instant at) {
            if (!STATE_DONE.equals(state)) {
                throw new IllegalStateException("只有 DONE 任务会下载过期，当前 " + state);
            }
            return new ExportJob(id, tenantId, requestedBy, scope, filterSummary, rowCount, maskedColumns,
                    STATE_EXPIRED, downloadUrlExpiresAt, createdAt, at, null, leaseToken, artifactKey, format);
        }

        /** 终态失败的原因（{@link #FAILURE_MARK} 之后的部分）；没有标记返回 null。 */
        public String failureReason() {
            if (filterSummary == null) {
                return null;
            }
            int mark = filterSummary.lastIndexOf(FAILURE_MARK);
            return mark < 0 ? null : filterSummary.substring(mark + FAILURE_MARK.length());
        }
    }
}
