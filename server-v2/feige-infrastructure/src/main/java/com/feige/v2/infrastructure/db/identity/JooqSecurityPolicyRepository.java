package com.feige.v2.infrastructure.db.identity;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.identity.port.SecurityPolicyPort;
import com.feige.v2.kernel.error.ErrorCode;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code security_policy}（V88）的 jOOQ 适配器：可配置安全策略的唯一读写方。
 *
 * <p>upsert 用 {@code INSERT ... ON DUPLICATE KEY UPDATE}（不是 INSERT IGNORE）：列宽溢出、
 * 非空违规这类真错仍照抛，只有撞 {@code PRIMARY KEY (policy_key)} 才走更新分支。更新只动
 * {@code policy_value}，{@code description} 保留首次录入时的说明；{@code updated_at} 由列上的
 * {@code ON UPDATE CURRENT_TIMESTAMP} 自动刷新，代码不手填（避免与 DB 时钟分叉）。
 */
public final class JooqSecurityPolicyRepository implements SecurityPolicyPort {

    private static final Table<?> SECURITY_POLICY = table(name("security_policy"));

    private static final Field<String> POLICY_KEY = field(name("policy_key"), String.class);
    private static final Field<String> POLICY_VALUE = field(name("policy_value"), String.class);
    private static final Field<String> DESCRIPTION = field(name("description"), String.class);
    private static final Field<LocalDateTime> UPDATED_AT = field(name("updated_at"), LocalDateTime.class);

    private static final Field<?>[] COLUMNS = {POLICY_KEY, POLICY_VALUE, DESCRIPTION, UPDATED_AT};

    private final DSLContext dsl;

    public JooqSecurityPolicyRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public List<PolicyEntry> findAll() {
        return dsl.select(COLUMNS).from(SECURITY_POLICY)
                .orderBy(POLICY_KEY.asc())
                .fetch(JooqSecurityPolicyRepository::map);
    }

    @Override
    public String value(String key) {
        Objects.requireNonNull(key, "key");
        return dsl.select(POLICY_VALUE).from(SECURITY_POLICY)
                .where(POLICY_KEY.eq(key))
                .limit(1)
                .fetchOne(POLICY_VALUE);
    }

    @Override
    public void saveAll(Map<String, String> values) {
        Objects.requireNonNull(values, "values");
        for (Map.Entry<String, String> e : values.entrySet()) {
            String key = IdentityValues.requireWidth(e.getKey(), 64, "policy_key", "安全策略");
            String value = IdentityValues.requireWidth(e.getValue(), 512, "policy_value", "安全策略");
            if (value == null) {
                throw ErrorCode.VALIDATION_FAILED.of("安全策略值不能为空: " + key);
            }
            dsl.insertInto(SECURITY_POLICY)
                    .set(POLICY_KEY, key)
                    .set(POLICY_VALUE, value)
                    .onDuplicateKeyUpdate()
                    .set(POLICY_VALUE, value)
                    .execute();
        }
    }

    private static PolicyEntry map(Record row) {
        String key = IdentityValues.requireColumn(row.get(POLICY_KEY), "policy_key", "安全策略", null);
        String value = IdentityValues.requireColumn(row.get(POLICY_VALUE), "policy_value", "安全策略", key);
        LocalDateTime updatedAt = IdentityValues.requireColumn(row.get(UPDATED_AT), "updated_at",
                "安全策略", key);
        return new PolicyEntry(key, value, row.get(DESCRIPTION),
                IdentityValues.instant(updatedAt));
    }

    /** 供缓存层使用：把行映射成 key→value 的快照。 */
    static Instant updatedAtOf(Record row) {
        LocalDateTime value = row.get(UPDATED_AT);
        return value == null ? null : IdentityValues.instant(value);
    }
}
