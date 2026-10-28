package com.feige.v2.infrastructure.db.platform;

import static com.feige.v2.infrastructure.db.platform.PlatformValues.bytes;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.duplicateKeyDetail;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.id;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.instant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireColumn;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireInstant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.AdminExportJobRepository;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code admin_export_job} 的 jOOQ 仓储（V6，GLOBAL 表）。
 *
 * <p>两条硬约束的落点：
 * <ul>
 *   <li><b>状态迁移 CAS</b>：按任务、租户与期望状态更新，RUNNING 还须匹配本次领取的
 *       lease_token，避免租约回收后的旧 worker 越过新 worker；</li>
 *   <li><b>{@code tenant_id} 可空 = 平台级跨校导出</b>：{@link #update} 对空租户任务按
 *       {@code tenant_id IS NULL} 收窄；{@link #listRecent} 显式区分
 *       "本校任务"（tenant_id = ?）与"平台级任务"（tenant_id IS NULL）两种端口入参。</li>
 * </ul>
 *
 * <p>{@code filter_ciphertext} 存 {@code filterSummary} 的密文（AAD 绑
 * {@code admin_export_job:&lt;id&gt;:filter}）；{@code masked_columns} 是导出合规的前置条件
 * （领域构造器已强制非空），CSV 序列化进 VARCHAR(512)，超宽直接抛列宽错误而不是静默截断。
 */
public final class JooqAdminExportJobRepository implements AdminExportJobRepository {

    private static final Table<?> EXPORT_JOB = table(name("admin_export_job"));
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> REQUESTED_BY = field(name("requested_by"), byte[].class);
    private static final Field<String> SCOPE = field(name("scope"), String.class);
    private static final Field<String> FORMAT = field(name("format"), String.class);
    private static final Field<byte[]> FILTER = field(name("filter_ciphertext"), byte[].class);
    private static final Field<Long> ROW_COUNT = field(name("row_count"), Long.class);
    private static final Field<String> MASKED_COLUMNS = field(name("masked_columns"), String.class);
    private static final Field<String> STATE = field(name("state"), String.class);
    private static final Field<LocalDateTime> URL_EXPIRES_AT =
            field(name("download_url_expires_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> FINISHED_AT = field(name("finished_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> RUNNING_AT = field(name("running_at"), LocalDateTime.class);
    private static final Field<String> LEASE_TOKEN = field(name("lease_token"), String.class);
    private static final Field<String> ARTIFACT_KEY = field(name("artifact_key"), String.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, REQUESTED_BY, SCOPE, FORMAT, FILTER, ROW_COUNT,
            MASKED_COLUMNS, STATE, URL_EXPIRES_AT, CREATED_AT, FINISHED_AT, RUNNING_AT,
            LEASE_TOKEN, ARTIFACT_KEY};

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqAdminExportJobRepository(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    @Override
    public boolean insert(ExportJob job) {
        Objects.requireNonNull(job, "job");
        try {
            dsl.insertInto(EXPORT_JOB)
                    .set(ID, bytes(job.id()))
                    .set(TENANT_ID, job.tenantId())
                    .set(REQUESTED_BY, bytes(requireColumn(job.requestedBy(), "requested_by",
                            "ExportJob", job.id())))
                    .set(SCOPE, requireColumn(job.scope(), "scope", "ExportJob", job.id()))
                    .set(FORMAT, job.format())
                    .set(FILTER, job.filterSummary() == null ? null
                            : cipher.encrypt(job.filterSummary(), aad(job.id())))
                    .set(ROW_COUNT, job.rowCount())
                    .set(MASKED_COLUMNS, String.join(",", job.maskedColumns()))
                    .set(STATE, job.state())
                    .set(URL_EXPIRES_AT, utc(job.downloadUrlExpiresAt()))
                    .set(CREATED_AT, utc(requireColumn(job.createdAt(), "created_at", "ExportJob", job.id())))
                    .set(FINISHED_AT, utc(job.finishedAt()))
                    .set(RUNNING_AT, utc(job.runningAt()))
                    .set(LEASE_TOKEN, job.leaseToken())
                    .set(ARTIFACT_KEY, job.artifactKey())
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            throw ErrorCode.CONFLICT.of("导出任务 id 冲突: " + duplicateKeyDetail(ex));
        }
        return true;
    }

    @Override
    public Optional<ExportJob> findById(PublicId id) {
        return dsl.select(COLUMNS)
                .from(EXPORT_JOB)
                .where(ID.eq(bytes(id)))
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    @Override
    public boolean update(ExportJob job, String expectedState) {
        Objects.requireNonNull(job, "job");
        Objects.requireNonNull(expectedState, "expectedState");
        // RUNNING must also match its unique lease: state-only CAS permits RUNNING->PENDING->RUNNING ABA.
        // filter 列随更新一起写：FAILED 把失败原因并进 filter 事实串（withFailure），不在更新里落
        // 就等于原因只活在内存里。
        return dsl.update(EXPORT_JOB)
                .set(FILTER, job.filterSummary() == null ? null
                        : cipher.encrypt(job.filterSummary(), aad(job.id())))
                .set(ROW_COUNT, job.rowCount())
                .set(STATE, job.state())
                .set(URL_EXPIRES_AT, utc(job.downloadUrlExpiresAt()))
                .set(FINISHED_AT, utc(job.finishedAt()))
                .set(RUNNING_AT, utc(job.runningAt()))
                .set(LEASE_TOKEN, job.leaseToken())
                .set(ARTIFACT_KEY, job.artifactKey())
                .where(ID.eq(bytes(job.id())))
                .and(job.tenantId() == null ? TENANT_ID.isNull() : TENANT_ID.eq(job.tenantId()))
                .and(STATE.eq(expectedState))
                .and(ExportJob.STATE_RUNNING.equals(expectedState)
                        ? (job.leaseToken() == null ? LEASE_TOKEN.isNull() : LEASE_TOKEN.eq(job.leaseToken()))
                        : org.jooq.impl.DSL.trueCondition())
                .execute() == 1;
    }

    @Override
    public List<ExportJob> listByState(String state, int limit) {
        return dsl.select(COLUMNS)
                .from(EXPORT_JOB)
                .where(STATE.eq(state))
                .orderBy(CREATED_AT.asc(), ID.asc())
                .limit(limit)
                .fetch(this::map);
    }

    @Override
    public List<ExportJob> listExpiredDownloads(Instant now, int limit) {
        return dsl.select(COLUMNS)
                .from(EXPORT_JOB)
                .where(STATE.eq(ExportJob.STATE_DONE))
                .and(URL_EXPIRES_AT.isNotNull())
                .and(URL_EXPIRES_AT.le(utc(now)))
                .orderBy(URL_EXPIRES_AT.asc())
                .limit(limit)
                .fetch(this::map);
    }

    @Override
    public List<ExportJob> listRecent(Long tenantId, int limit) {
        // 端口签名显式：tenantId=null 即平台级任务列表（tenant_id IS NULL），非空即本校
        Condition tenant = tenantId == null ? TENANT_ID.isNull() : TENANT_ID.eq(tenantId);
        return dsl.select(COLUMNS)
                .from(EXPORT_JOB)
                .where(tenant)
                .orderBy(CREATED_AT.desc(), ID.desc())
                .limit(limit)
                .fetch(this::map);
    }

    private ExportJob map(Record row) {
        PublicId jobId = requireColumn(id(row.get(ID)), "id", "ExportJob", null);
        byte[] filter = row.get(FILTER);
        return new ExportJob(jobId,
                row.get(TENANT_ID),
                requireColumn(id(row.get(REQUESTED_BY)), "requested_by", "ExportJob", jobId),
                requireColumn(row.get(SCOPE), "scope", "ExportJob", jobId),
                filter == null ? null
                        : new String(cipher.decrypt(filter, aad(jobId)), StandardCharsets.UTF_8),
                row.get(ROW_COUNT),
                splitMasked(row.get(MASKED_COLUMNS), jobId),
                requireColumn(row.get(STATE), "state", "ExportJob", jobId),
                instant(row.get(URL_EXPIRES_AT)),
                requireInstant(row.get(CREATED_AT), "created_at", "ExportJob", jobId),
                instant(row.get(FINISHED_AT)),
                instant(row.get(RUNNING_AT)),
                row.get(LEASE_TOKEN),
                row.get(ARTIFACT_KEY),
                row.get(FORMAT));
    }

    private static List<String> splitMasked(String csv, PublicId jobId) {
        String raw = requireColumn(csv, "masked_columns", "ExportJob", jobId);
        return List.of(raw.split(","));
    }

    private static String aad(PublicId id) {
        return "admin_export_job:" + id.value() + ":filter";
    }
}
