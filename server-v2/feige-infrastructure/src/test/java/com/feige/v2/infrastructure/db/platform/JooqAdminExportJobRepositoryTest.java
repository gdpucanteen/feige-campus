package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.function.Function;

import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.AdminExportJobRepository.ExportJob;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqAdminExportJobRepository} 的语句形状断言：无 version 列的状态迁移 CAS-on-state、
 * 平台级任务（tenant_id NULL）按 IS NULL 收窄、masked_columns 是 CSV 载体。
 */
class JooqAdminExportJobRepositoryTest {

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");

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

    private static final Field<?>[] ROW = {ID, TENANT_ID, REQUESTED_BY, SCOPE, FORMAT, FILTER, ROW_COUNT,
            MASKED_COLUMNS, STATE, URL_EXPIRES_AT, CREATED_AT, FINISHED_AT, RUNNING_AT,
            LEASE_TOKEN, ARTIFACT_KEY};

    private static final Function<String, byte[]> BYTES =
            text -> text == null ? null : com.feige.v2.infrastructure.db.UuidBytes.toBytes(text);

    private RecordingDatabase db;
    private JooqAdminExportJobRepository repository;
    private PublicId jobId;
    private PublicId requesterId;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        repository = new JooqAdminExportJobRepository(db.dsl(), new AesGcmCipher(key));
        jobId = PublicId.random();
        requesterId = PublicId.random();
    }

    private ExportJob pendingJob() {
        return new ExportJob(jobId, 7L, requesterId, "FEEDBACK_TICKET", "state=OPEN", 0L,
                List.of("contact_ciphertext"), ExportJob.STATE_PENDING, null, T0, null);
    }

    private Object[] row(ExportJob job) {
        return new Object[] {BYTES.apply(job.id().value()), job.tenantId(),
                BYTES.apply(job.requestedBy().value()), job.scope(), job.format(), (byte[]) null,
                job.rowCount(),
                String.join(",", job.maskedColumns()), job.state(),
                job.downloadUrlExpiresAt() == null ? null
                        : LocalDateTime.ofInstant(job.downloadUrlExpiresAt(), ZoneOffset.UTC),
                LocalDateTime.ofInstant(job.createdAt(), ZoneOffset.UTC),
                job.finishedAt() == null ? null
                        : LocalDateTime.ofInstant(job.finishedAt(), ZoneOffset.UTC),
                job.runningAt() == null ? null
                        : LocalDateTime.ofInstant(job.runningAt(), ZoneOffset.UTC),
                job.leaseToken(), job.artifactKey()};
    }

    @Test
    @DisplayName("update：CAS 落期望态；本校任务 WHERE tenant_id = ?")
    void updateCasOnState() {
        ExportJob running = pendingJob().withState(ExportJob.STATE_RUNNING, null, T0.plusSeconds(1), null);

        assertThat(repository.update(running, ExportJob.STATE_PENDING)).isTrue();
        assertThat(db.setPart()).contains("`state` = ?").contains("`row_count` = ?")
                .contains("`finished_at` = ?").contains("`running_at` = ?");
        assertThat(db.wherePart()).contains("`id` = ?").contains("`tenant_id` = ?")
                .contains("`state` = ?");
        assertThat(db.lastBindings()).contains("PENDING", "RUNNING");
        assertThat(running.leaseToken()).isNotBlank();

        db.enqueueUpdateCount(0);
        assertThat(repository.update(running, ExportJob.STATE_PENDING))
                .as("两个 worker 抢同一任务时后到者拿 false")
                .isFalse();
    }

    @Test
    void runningTransitionsFenceOnLeaseTokenAndPersistWinningArtifact() {
        ExportJob running = pendingJob().withState(ExportJob.STATE_RUNNING, null, T0, null);
        ExportJob done = running.withState(ExportJob.STATE_DONE, 2L, T0, T0.plusSeconds(60))
                .withArtifactKey("admin-exports/7/attempt.csv");

        assertThat(repository.update(done, ExportJob.STATE_RUNNING)).isTrue();
        assertThat(db.wherePart()).contains("`lease_token` = ?");
        assertThat(db.setPart()).contains("`artifact_key` = ?");
        assertThat(db.lastBindings()).contains(running.leaseToken(), done.artifactKey());

        db.enqueueRows(ROW, row(done));
        assertThat(repository.findById(done.id()).orElseThrow().artifactKey())
                .isEqualTo(done.artifactKey());
    }

    @Test
    @DisplayName("update：平台级任务（tenant_id NULL）按 IS NULL 收窄，绝不放宽到全表")
    void updatePlatformLevelJobUsesIsNull() {
        ExportJob platformJob = new ExportJob(jobId, null, requesterId, "FEEDBACK_TICKET", "cross", 0L,
                List.of("contact_ciphertext"), ExportJob.STATE_PENDING, null, T0, null);
        ExportJob running = platformJob.withState(ExportJob.STATE_RUNNING, null, T0.plusSeconds(1), null);

        assertThat(repository.update(running, ExportJob.STATE_PENDING)).isTrue();
        assertThat(db.wherePart()).contains("`tenant_id` is null");
    }

    @Test
    @DisplayName("listRecent：tenantId=null 即平台级任务列表（端口签名显式）")
    void listRecentPlatformLevel() {
        db.enqueueRows(ROW, row(pendingJob()));
        assertThat(repository.listRecent(null, 10)).hasSize(1);
        assertThat(db.wherePart()).contains("`tenant_id` is null");

        db.enqueueRows(ROW, row(pendingJob()));
        assertThat(repository.listRecent(7L, 10)).hasSize(1);
        assertThat(db.wherePart()).contains("`tenant_id` = ?");
    }

    @Test
    @DisplayName("insert：PRIMARY 冲突抛 CONFLICT；masked_columns 以 CSV 落列")
    void insertWritesMaskedCsv() {
        assertThat(repository.insert(pendingJob())).isTrue();
        assertThat(db.lastBindings()).contains("PENDING", "contact_ciphertext");

        db.enqueueDuplicateKey("PRIMARY");
        assertThatThrownBy(() -> repository.insert(pendingJob()))
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("findById：状态与脱敏列登记还原完整")
    void findByIdRoundTrip() {
        db.enqueueRows(ROW, row(pendingJob()));
        ExportJob loaded = repository.findById(jobId).orElseThrow();

        assertThat(loaded.state()).isEqualTo("PENDING");
        assertThat(loaded.maskedColumns()).containsExactly("contact_ciphertext");
        assertThat(loaded.finished()).isFalse();
        assertThat(loaded.runningAt()).isNull();
    }
}
