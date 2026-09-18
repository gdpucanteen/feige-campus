package com.feige.v2.platform.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;

/**
 * {@code admin_export_job} 仓储端口（V6，GLOBAL 表）。
 *
 * <p>列对应：{@code id / tenant_id / requested_by / scope / filter_ciphertext / row_count /
 * masked_columns / state / download_url_expires_at / created_at / finished_at}。
 *
 * <p>本表**没有** version 列，因此状态迁移用 CAS-on-state：
 * {@link #update(ExportJob, String)} 的实现必须写成
 * {@code UPDATE ... SET state=? WHERE id=? AND state=?（期望态）}，
 * 否则两个 worker 会把同一个导出任务跑两遍。
 *
 * <p>{@code tenant_id} 可为空 —— 平台级跨校导出正是如此登记，但必须同时落 operation_audit；
 * {@code masked_columns} 非空是导出生成的前置条件（PII 门禁据此校验）。
 */
public interface AdminExportJobRepository {

    boolean insert(ExportJob job);

    Optional<ExportJob> findById(PublicId id);

    /** @return false 表示当前状态已不是 {@code expectedState}（被其它 worker 抢走） */
    boolean update(ExportJob job, String expectedState);

    List<ExportJob> listRecent(Long tenantId, int limit);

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
            Instant finishedAt) {

        public static final String STATE_PENDING = "PENDING";
        public static final String STATE_RUNNING = "RUNNING";
        public static final String STATE_DONE = "DONE";
        public static final String STATE_FAILED = "FAILED";
        public static final String STATE_EXPIRED = "EXPIRED";

        public ExportJob {
            maskedColumns = maskedColumns == null ? List.of() : List.copyOf(maskedColumns);
            if (maskedColumns.isEmpty()) {
                throw new IllegalArgumentException("导出任务必须登记 masked_columns");
            }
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
            return new ExportJob(id, tenantId, requestedBy, scope, filterSummary,
                    rows == null ? rowCount : rows, maskedColumns, next,
                    STATE_DONE.equals(next) ? urlExpiresAt : downloadUrlExpiresAt, createdAt, stamp);
        }
    }
}
