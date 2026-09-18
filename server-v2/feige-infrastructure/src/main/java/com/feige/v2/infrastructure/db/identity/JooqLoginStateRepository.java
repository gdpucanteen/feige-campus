package com.feige.v2.infrastructure.db.identity;

import static com.feige.v2.infrastructure.db.identity.IdentityValues.requireFreshVersion;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.identity.domain.LoginLockPolicy;
import com.feige.v2.identity.domain.PrincipalLoginState;
import com.feige.v2.identity.port.LoginStateRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code principal_login_state}（V8）的 jOOQ 仓储：登录失败计数与锁定的唯一写入方。
 *
 * <p>写入路径的并发纪律（端口 {@link LoginStateRepository} 契约的落地处）：
 * <ul>
 *   <li>首次失败 INSERT 新行；并发首败撞 {@code PRIMARY KEY (account_id)} 时，
 *       参照 {@link JooqCredentialRepository#insert} 的显式捕获模式——只有数据库明确判定的
 *       1062 才转回条件更新路径，其余异常原样上抛（禁止 onConflictDoNothing 把列宽溢出、
 *       非空违规一起降级成"已存在"）。</li>
 *   <li>后续失败按 CAS 条件更新：{@code WHERE account_id = ? AND version = ?}，
 *       0 行受影响说明并发方先写了——重读最新行、按其重新计算后再试
 *       （失败预算必须全实例共享，但共享绝不以 OPTIMISTIC_LOCK_CONFLICT 打断登录失败路径为代价）。</li>
 *   <li>成功清零是无条件的绝对态写入（不必 CAS：清零覆盖并发失败的陈旧计数，
 *       与"成功登录证明本人"的语义一致），0 行受影响即"从未失败过"，正常返回 false。</li>
 * </ul>
 *
 * <p>列投影遵循 {@link IdentityValues} 的显式类型化风格：内联表没有列元数据，
 * {@code *} 读回的 DATETIME(6) 会是 {@code java.sql.Timestamp}，类型化
 * {@code Field<LocalDateTime>} 直接 ClassCastException。
 */
public final class JooqLoginStateRepository implements LoginStateRepository {

    /** CAS 重读重试预算：单账号的失败写入远达不到这个并发深度，用尽即诚实上报而不是静默丢计数。 */
    static final int MAX_CAS_RETRIES = 4;

    private static final Table<?> LOGIN_STATE = table(name("principal_login_state"));

    private static final Field<byte[]> ACCOUNT_ID = field(name("account_id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<Integer> FAILED_ATTEMPTS = field(name("failed_attempts"), Integer.class);
    private static final Field<LocalDateTime> FIRST_FAILURE_AT =
            field(name("first_failure_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> LAST_FAILURE_AT =
            field(name("last_failure_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> LOCKED_UNTIL = field(name("locked_until"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);

    private static final Field<?>[] COLUMNS = {ACCOUNT_ID, TENANT_ID, FAILED_ATTEMPTS, FIRST_FAILURE_AT,
            LAST_FAILURE_AT, LOCKED_UNTIL, VERSION};

    private final DSLContext dsl;

    public JooqLoginStateRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<PrincipalLoginState> findByAccount(PublicId accountId) {
        Objects.requireNonNull(accountId, "accountId");
        return dsl.select(COLUMNS).from(LOGIN_STATE)
                .where(ACCOUNT_ID.eq(UuidBytes.toBytes(accountId.uuid())))
                .limit(1)
                .fetch(JooqLoginStateRepository::map)
                .stream()
                .findFirst();
    }

    @Override
    public PrincipalLoginState recordFailure(PublicId accountId, long tenantId, LoginLockPolicy policy,
                                             Instant now) {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(policy, "policy");
        Objects.requireNonNull(now, "now");
        PrincipalLoginState current = findByAccount(accountId).orElse(null);
        if (current == null) {
            PrincipalLoginState first = PrincipalLoginState.firstFailure(accountId, tenantId, now);
            requireFreshVersion(first.version(), "登录状态", accountId);
            try {
                insertFresh(first);
                return first;
            } catch (RuntimeException ex) {
                // INSERT IGNORE 会把列宽溢出、非空违规这类真 bug 一起降级成 warning。
                // 只有数据库明确判定的唯一键冲突（并发首败建了同一行）才转回条件更新路径。
                if (!IdentityValues.isDuplicateKey(ex)) {
                    throw ex;
                }
                current = findByAccount(accountId).orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of(
                        "登录状态 " + accountId + " 报唯一键冲突后重读不到行，数据库状态异常"));
            }
        }
        return casRecordFailure(accountId, current, policy, now, MAX_CAS_RETRIES);
    }

    /** CAS 主循环：锁定期内不累计；CAS 落空则重读重算；重试预算用尽才抛冲突。 */
    private PrincipalLoginState casRecordFailure(PublicId accountId, PrincipalLoginState current,
                                                 LoginLockPolicy policy, Instant now, int remainingRetries) {
        if (current.isLockedAt(now)) {
            // 锁定是本仓储刚写下的持久化事实；锁定期内的失败不累计、不写入，
            // 否则攻击者可以用失败请求不断刷新锁定窗口。
            return current;
        }
        PrincipalLoginState next = current.afterFailure(now, policy);
        int affected = dsl.update(LOGIN_STATE)
                .set(FAILED_ATTEMPTS, next.failedAttempts())
                .set(FIRST_FAILURE_AT, utc(next.firstFailureAt()))
                .set(LAST_FAILURE_AT, utc(next.lastFailureAt()))
                .set(LOCKED_UNTIL, utc(next.lockedUntil()))
                .set(VERSION, current.version() + 1)
                .where(ACCOUNT_ID.eq(UuidBytes.toBytes(accountId.uuid())))
                .and(VERSION.eq(current.version()))
                .execute();
        if (affected == 1) {
            return next;
        }
        if (remainingRetries <= 0) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("登录失败计数 " + accountId
                    + " 并发冲突：CAS 重试已用尽（重试次数 " + MAX_CAS_RETRIES + "）");
        }
        PrincipalLoginState reread = findByAccount(accountId).orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of(
                "登录状态 " + accountId + " CAS 落空后重读不到行"));
        return casRecordFailure(accountId, reread, policy, now, remainingRetries - 1);
    }

    @Override
    public boolean resetOnSuccess(PublicId accountId) {
        Objects.requireNonNull(accountId, "accountId");
        int affected = dsl.update(LOGIN_STATE)
                .set(FAILED_ATTEMPTS, 0)
                .set(FIRST_FAILURE_AT, (LocalDateTime) null)
                .set(LOCKED_UNTIL, (LocalDateTime) null)
                .set(VERSION, VERSION.add(1L))
                .where(ACCOUNT_ID.eq(UuidBytes.toBytes(accountId.uuid())))
                .execute();
        return affected > 0;
    }

    private void insertFresh(PrincipalLoginState state) {
        dsl.insertInto(LOGIN_STATE)
                .set(ACCOUNT_ID, UuidBytes.toBytes(state.accountId().uuid()))
                .set(TENANT_ID, state.tenantId())
                .set(FAILED_ATTEMPTS, state.failedAttempts())
                .set(FIRST_FAILURE_AT, utc(state.firstFailureAt()))
                .set(LAST_FAILURE_AT, utc(state.lastFailureAt()))
                .set(LOCKED_UNTIL, utc(state.lockedUntil()))
                .set(VERSION, state.version())
                .execute();
    }

    static PrincipalLoginState map(Record row) {
        PublicId accountId = IdentityValues.requireColumn(IdentityValues.id(row.get(ACCOUNT_ID)), "account_id",
                "登录状态", null);
        Long tenantId = IdentityValues.requireColumn(row.get(TENANT_ID), "tenant_id", "登录状态", accountId);
        Integer failedAttempts = IdentityValues.requireColumn(row.get(FAILED_ATTEMPTS), "failed_attempts",
                "登录状态", accountId);
        Long version = IdentityValues.requireColumn(row.get(VERSION), "version", "登录状态", accountId);
        return new PrincipalLoginState(accountId, tenantId, failedAttempts,
                IdentityValues.instant(row.get(FIRST_FAILURE_AT)),
                IdentityValues.instant(row.get(LAST_FAILURE_AT)),
                IdentityValues.instant(row.get(LOCKED_UNTIL)),
                version);
    }
}
