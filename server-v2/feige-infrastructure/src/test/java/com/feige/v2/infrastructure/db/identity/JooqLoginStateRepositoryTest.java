package com.feige.v2.infrastructure.db.identity;

import static com.feige.v2.infrastructure.db.identity.V2Rejections.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import com.feige.v2.identity.domain.LoginLockPolicy;
import com.feige.v2.identity.domain.PrincipalLoginState;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.jooq.exception.DataAccessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqLoginStateRepository} 的 SQL 与映射断言（HANDOFF §2.1 的适配器收口）。
 *
 * <p>重点锁四件事：首败 INSERT 显式区分 1062 与其它失败、递增走
 * {@code WHERE account_id = ? AND version = ?} 的条件更新且 CAS 落空重读重试、
 * 锁定期内不产生任何写入、成功清零是不带版本谓词的绝对态写入。
 */
class JooqLoginStateRepositoryTest {

    private static final Field<byte[]> ACCOUNT_ID = field(name("account_id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<Integer> FAILED_ATTEMPTS = field(name("failed_attempts"), Integer.class);
    private static final Field<LocalDateTime> FIRST_FAILURE_AT =
            field(name("first_failure_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> LAST_FAILURE_AT =
            field(name("last_failure_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> LOCKED_UNTIL = field(name("locked_until"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);
    private static final Field<?>[] ROW = {ACCOUNT_ID, TENANT_ID, FAILED_ATTEMPTS, FIRST_FAILURE_AT,
            LAST_FAILURE_AT, LOCKED_UNTIL, VERSION};

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);
    private static final long TENANT = 7301L;
    private static final LoginLockPolicy POLICY = LoginLockPolicy.standard();

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqLoginStateRepository repository = new JooqLoginStateRepository(db.dsl());

    private Object[] row(PublicId accountId, int attempts, LocalDateTime first, LocalDateTime last,
                         LocalDateTime lockedUntil, long version) {
        return new Object[] {UuidBytes.toBytes(accountId.uuid()), TENANT, attempts, first, last, lockedUntil,
                version};
    }

    @Test
    @DisplayName("首败插入新行：7 列全量绑定，version 从 1 起，先探测后插入")
    void firstFailureInsertsFreshRow() {
        PublicId accountId = PublicId.random();

        PrincipalLoginState state = repository.recordFailure(accountId, TENANT, POLICY, T0);

        assertThat(state.failedAttempts()).isEqualTo(1);
        assertThat(state.version()).isEqualTo(1L);
        assertThat(state.lockedUntil()).isNull();
        assertThat(db.statementCount()).isEqualTo(2);
        assertThat(db.executed().get(0).sql()).containsIgnoringCase("from `principal_login_state`");
        String sql = db.lastSql().toLowerCase(java.util.Locale.ROOT);
        assertThat(sql).startsWith("insert into `principal_login_state`");
        assertThat(db.lastBindings()).containsExactly(UuidBytes.toBytes(accountId.uuid()), TENANT, 1,
                UTC_T0, UTC_T0, null, 1L);
    }

    @Test
    @DisplayName("并发首败撞主键（1062）：只有唯一键冲突转回条件更新，其余异常原样上抛")
    void duplicateKeyOnInsertFallsBackToConditionalUpdate() {
        PublicId accountId = PublicId.random();
        db.enqueueEmptySelect();
        db.enqueueDuplicateKey("PRIMARY");
        db.enqueueRows(ROW, row(accountId, 2, UTC_T0, UTC_T0, null, 3L));

        PrincipalLoginState state = repository.recordFailure(accountId, TENANT, POLICY, T0);

        assertThat(state.failedAttempts()).as("基于重读到的行递增").isEqualTo(3);
        assertThat(state.version()).isEqualTo(4L);
        assertThat(db.statementCount()).as("探测、插入（冲突）、重读、条件更新").isEqualTo(4);
        List<String> statements = db.executed().stream().map(RecordingDatabase.Executed::normalised).toList();
        assertThat(statements.get(1)).startsWith("insert into");
        assertThat(statements.get(3)).startsWith("update");
    }

    @Test
    @DisplayName("非唯一键失败的 INSERT 不转分类：连接类异常原样穿透，绝不伪装成已存在")
    void otherInsertFailuresAreRethrown() {
        PublicId accountId = PublicId.random();
        db.enqueueFailure(new DataAccessException("connection dead"));

        assertThatExceptionOfType(DataAccessException.class)
                .isThrownBy(() -> repository.recordFailure(accountId, TENANT, POLICY, T0));

        assertThat(db.statementCount()).as("冲突分支不得执行").isEqualTo(2);
    }

    @Test
    @DisplayName("CAS 落空：重读最新行重算再试，写入谓词绑的是重读版本")
    void casLossRereadsAndRetries() {
        PublicId accountId = PublicId.random();
        db.enqueueRows(ROW, row(accountId, 1, UTC_T0, UTC_T0, null, 1L));
        db.enqueueUpdateCount(0);
        db.enqueueRows(ROW, row(accountId, 2, UTC_T0, UTC_T0, null, 2L));
        db.enqueueUpdateCount(1);

        PrincipalLoginState state = repository.recordFailure(accountId, TENANT, POLICY, T0);

        assertThat(state.failedAttempts()).isEqualTo(3);
        assertThat(state.version()).isEqualTo(3L);
        assertThat(db.wherePart()).contains("`account_id` = ?").contains("`version` = ?");
        Object[] bindings = db.lastBindings();
        assertThat(bindings[0]).as("递增结果基于重读行的 attempts+1").isEqualTo(3);
        assertThat(bindings[4]).as("SET version = current + 1").isEqualTo(3L);
        assertThat(bindings[6]).as("CAS 谓词绑定的是重读到的版本 2").isEqualTo(2L);
    }

    @Test
    @DisplayName("重试预算用尽：诚实上报 OPTIMISTIC_LOCK_CONFLICT，不静默丢计数")
    void exhaustedRetriesSurfaceOptimisticLockConflict() {
        PublicId accountId = PublicId.random();
        for (int i = 0; i <= JooqLoginStateRepository.MAX_CAS_RETRIES; i++) {
            db.enqueueRows(ROW, row(accountId, 1, UTC_T0, UTC_T0, null, 1L));
            db.enqueueUpdateCount(0);
        }

        assertRejected(ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "CAS 重试已用尽",
                () -> repository.recordFailure(accountId, TENANT, POLICY, T0));
    }

    @Test
    @DisplayName("锁定期内不累计也不写入：原样返回当前状态，仅一次读取")
    void lockedStateIsReturnedWithoutWrites() {
        PublicId accountId = PublicId.random();
        LocalDateTime lockedUntil = UTC_T0.plusMinutes(15);
        db.enqueueRows(ROW, row(accountId, 0, null, UTC_T0, lockedUntil, 2L));

        PrincipalLoginState state = repository.recordFailure(accountId, TENANT, POLICY, T0.plusSeconds(30));

        assertThat(state.version()).as("锁定窗口内的失败不得触碰行").isEqualTo(2L);
        assertThat(state.failedAttempts()).isZero();
        assertThat(state.isLockedAt(T0.plusSeconds(30))).isTrue();
        assertThat(db.statementCount()).as("除读取外不允许任何写入").isEqualTo(1);
    }

    @Test
    @DisplayName("成功清零：无版本谓词的绝对写入，0 行视为从未失败过")
    void resetOnSuccessIsAnAbsoluteClear() {
        PublicId accountId = PublicId.random();
        db.enqueueUpdateCount(1);

        assertThat(repository.resetOnSuccess(accountId)).isTrue();

        String setPart = db.setPart();
        assertThat(setPart).contains("`failed_attempts` = ?").contains("`locked_until` = ?");
        assertThat(setPart).contains("`version` = (`version` + ?)");
        assertThat(db.wherePart()).as("清零是绝对态写入，不带 CAS 谓词").contains("`account_id` = ?");
        assertThat(db.lastBindings()).containsExactly(0, null, null, 1L, UuidBytes.toBytes(accountId.uuid()));

        db.enqueueUpdateCount(0);
        assertThat(repository.resetOnSuccess(accountId))
                .as("从未失败过的账号清零返回 false，属正常路径")
                .isFalse();
    }

    @Test
    @DisplayName("按主体读取：显式类型化投影 + UTC 还原，锁定时刻逐列映射")
    void findByAccountMapsTypedColumns() {
        PublicId accountId = PublicId.random();
        db.enqueueRows(ROW, row(accountId, 4, UTC_T0, UTC_T0.plusSeconds(60), UTC_T0.plusSeconds(900), 3L));

        PrincipalLoginState state = repository.findByAccount(accountId).orElseThrow();

        assertThat(state.accountId()).isEqualTo(accountId);
        assertThat(state.tenantId()).isEqualTo(TENANT);
        assertThat(state.failedAttempts()).isEqualTo(4);
        assertThat(state.firstFailureAt()).isEqualTo(T0);
        assertThat(state.lastFailureAt()).isEqualTo(T0.plusSeconds(60));
        assertThat(state.lockedUntil()).isEqualTo(T0.plusSeconds(900));
        assertThat(state.isLockedAt(T0.plusSeconds(899))).isTrue();
        assertThat(state.isLockedAt(T0.plusSeconds(900))).isFalse();
    }

    @Test
    @DisplayName("无行 = 从未失败过：返回 empty 而不是构造默认对象")
    void missingRowMeansNeverFailed() {
        PublicId accountId = PublicId.random();

        assertThat(repository.findByAccount(accountId)).isEmpty();
    }
}
