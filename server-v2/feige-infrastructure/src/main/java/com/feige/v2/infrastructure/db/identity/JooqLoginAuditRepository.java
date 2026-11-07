package com.feige.v2.infrastructure.db.identity;

import static com.feige.v2.infrastructure.db.identity.IdentityValues.truncate;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

import com.feige.v2.identity.port.LoginAuditPort;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code login_audit}（V86）的 jOOQ 适配器：登录安全审计的唯一写入方与查询方。
 *
 * <p>写入纯 INSERT append-only（无 CAS、无版本列——审计行永不更新）。
 * 翻页按主键 {@code id} 倒序：UUIDv7 时间序，BINARY 字典序即时间序，游标是上一页最后一条的字节。
 */
public final class JooqLoginAuditRepository implements LoginAuditPort {

    private static final Table<?> LOGIN_AUDIT = table(name("login_audit"));

    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<byte[]> ACCOUNT_ID = field(name("account_id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<String> IDENTIFIER = field(name("identifier"), String.class);
    private static final Field<Boolean> SUCCESS = field(name("success"), Boolean.class);
    private static final Field<String> FAILURE_REASON = field(name("failure_reason"), String.class);
    private static final Field<String> IP_PREFIX = field(name("ip_prefix"), String.class);
    private static final Field<String> DEVICE_ID = field(name("device_id"), String.class);
    private static final Field<String> DEVICE_FINGERPRINT = field(name("device_fingerprint"), String.class);
    private static final Field<String> USER_AGENT = field(name("user_agent"), String.class);
    private static final Field<Boolean> ANOMALY = field(name("anomaly"), Boolean.class);
    private static final Field<String> ANOMALY_REASON = field(name("anomaly_reason"), String.class);
    private static final Field<String> TRACE_ID = field(name("trace_id"), String.class);
    private static final Field<LocalDateTime> OCCURRED_AT = field(name("occurred_at"), LocalDateTime.class);

    private static final Field<?>[] COLUMNS = {ID, ACCOUNT_ID, TENANT_ID, IDENTIFIER, SUCCESS, FAILURE_REASON,
            IP_PREFIX, DEVICE_ID, DEVICE_FINGERPRINT, USER_AGENT, ANOMALY, ANOMALY_REASON, TRACE_ID, OCCURRED_AT};

    private final DSLContext dsl;

    public JooqLoginAuditRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public void record(LoginAuditEntry entry) {
        Objects.requireNonNull(entry, "entry");
        dsl.insertInto(LOGIN_AUDIT)
                .set(ID, UuidBytes.toBytes(entry.id().uuid()))
                .set(ACCOUNT_ID, IdentityValues.bytes(entry.accountId()))
                .set(TENANT_ID, entry.tenantId())
                .set(IDENTIFIER, truncate(entry.identifier(), 64))
                .set(SUCCESS, entry.success())
                .set(FAILURE_REASON, truncate(entry.failureReason(), 128))
                .set(IP_PREFIX, truncate(entry.ipPrefix(), 64))
                .set(DEVICE_ID, truncate(entry.deviceId(), 128))
                .set(DEVICE_FINGERPRINT, truncate(entry.deviceFingerprint(), 128))
                .set(USER_AGENT, truncate(entry.userAgent(), 256))
                .set(ANOMALY, entry.anomaly())
                .set(ANOMALY_REASON, truncate(entry.anomalyReason(), 128))
                .set(TRACE_ID, truncate(entry.traceId(), 64))
                .set(OCCURRED_AT, utc(entry.occurredAt()))
                .execute();
    }

    @Override
    public boolean hasPriorSuccessfulLogin(PublicId accountId, String deviceFingerprint, String ipPrefix) {
        return hasPriorDeviceLogin(accountId, deviceFingerprint) || hasPriorIpLogin(accountId, ipPrefix);
    }

    @Override
    public boolean hasPriorDeviceLogin(PublicId accountId, String deviceFingerprint) {
        if (accountId == null) {
            return false;
        }
        // 指纹无法判定（null）即视为"非新设备"，不触发新设备告警——与端口 javadoc 同口径。
        if (deviceFingerprint == null) {
            return true;
        }
        Long found = dsl.selectOne()
                .from(LOGIN_AUDIT)
                .where(ACCOUNT_ID.eq(UuidBytes.toBytes(accountId.uuid())))
                .and(SUCCESS.eq(true))
                .and(DEVICE_FINGERPRINT.eq(deviceFingerprint))
                .limit(1)
                .fetchOne(into -> 1L);
        return found != null;
    }

    @Override
    public boolean hasPriorIpLogin(PublicId accountId, String ipPrefix) {
        if (accountId == null) {
            return false;
        }
        // /24 前缀无法判定（null）即视为"非新 IP"，不触发新 IP 告警——与端口 javadoc 同口径。
        if (ipPrefix == null) {
            return true;
        }
        Long found = dsl.selectOne()
                .from(LOGIN_AUDIT)
                .where(ACCOUNT_ID.eq(UuidBytes.toBytes(accountId.uuid())))
                .and(SUCCESS.eq(true))
                .and(IP_PREFIX.eq(ipPrefix))
                .limit(1)
                .fetchOne(into -> 1L);
        return found != null;
    }

    @Override
    public CursorPage<LoginAuditEntry> list(PublicId cursor, int limit, Long tenantId,
                                            Boolean successFilter, boolean anomalyOnly, PublicId accountIdFilter) {
        if (limit < 1 || limit > 200) {
            throw ErrorCode.VALIDATION_FAILED.of("分页大小必须在 1~200");
        }
        org.jooq.Condition condition = org.jooq.impl.DSL.noCondition();
        if (cursor != null) {
            condition = condition.and(ID.lessThan(UuidBytes.toBytes(cursor.uuid())));
        }
        if (tenantId != null) {
            condition = condition.and(TENANT_ID.eq(tenantId));
        }
        if (successFilter != null) {
            condition = condition.and(SUCCESS.eq(successFilter));
        }
        if (anomalyOnly) {
            condition = condition.and(ANOMALY.eq(true));
        }
        if (accountIdFilter != null) {
            condition = condition.and(ACCOUNT_ID.eq(UuidBytes.toBytes(accountIdFilter.uuid())));
        }
        List<LoginAuditEntry> fetched = dsl.select(COLUMNS).from(LOGIN_AUDIT)
                .where(condition)
                .orderBy(ID.desc())
                .limit(limit + 1)
                .fetch(JooqLoginAuditRepository::map);
        return IdentityValues.pageOf(fetched, limit, row -> row.id().value());
    }

    /**
     * 保留期清理：{@code DELETE ... WHERE occurred_at < cutoff LIMIT n}。
     *
     * <p>按时间谓词删除，不带"先查再删"的读窗口；多副本并发执行同一谓词是幂等的（后到者删 0 行）。
     * LIMIT 保证单条语句事务不长时间持锁；调用方循环到返回值小于 limit 为止。
     */
    @Override
    public int purgeBefore(Instant cutoff, int limit) {
        Objects.requireNonNull(cutoff, "cutoff");
        if (limit < 1 || limit > 10_000) {
            throw ErrorCode.VALIDATION_FAILED.of("保留期清理批量必须在 1~10000");
        }
        return dsl.deleteFrom(LOGIN_AUDIT)
                .where(OCCURRED_AT.lessThan(utc(cutoff)))
                .limit(limit)
                .execute();
    }

    private static LoginAuditEntry map(Record row) {
        PublicId id = IdentityValues.requireColumn(IdentityValues.id(row.get(ID)), "id", "登录审计", null);
        PublicId accountId = IdentityValues.id(row.get(ACCOUNT_ID));
        Long tenantId = IdentityValues.requireColumn(row.get(TENANT_ID), "tenant_id", "登录审计", id);
        String identifier = IdentityValues.requireColumn(row.get(IDENTIFIER), "identifier", "登录审计", id);
        Boolean success = IdentityValues.requireColumn(row.get(SUCCESS), "success", "登录审计", id);
        Instant occurredAt = IdentityValues.requireInstant(row.get(OCCURRED_AT), "occurred_at", "登录审计", id);
        return new LoginAuditEntry(id, accountId, tenantId, identifier, success, row.get(FAILURE_REASON),
                row.get(IP_PREFIX), row.get(DEVICE_ID), row.get(DEVICE_FINGERPRINT), row.get(USER_AGENT),
                Boolean.TRUE.equals(row.get(ANOMALY)), row.get(ANOMALY_REASON), row.get(TRACE_ID), occurredAt);
    }
}
