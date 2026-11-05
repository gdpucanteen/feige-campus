package com.feige.v2.infrastructure.db.identity;

import static com.feige.v2.infrastructure.db.identity.IdentityValues.bytes;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.id;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.instant;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.identity.IdentityValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.identity.domain.ConsentRecord;
import com.feige.v2.identity.port.ConsentRepository;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code user_consent}（V144，TENANT_OWNED，append-only）的 jOOQ 仓储。
 *
 * <p>幂等由表上唯一键 {@code uk_user_consent (account_id, doc_key, doc_version)} 裁决：
 * 插入撞键按 {@code IdentityValues.isDuplicateKey} 口径翻译成 false（其余异常原样上抛，
 * 不把真 bug 吞成"已存在"），调用方据此回读既有行。读取按 account_id 取——同意是账号级
 * 事实（uk 不含 tenant_id），tenant_id 只记录同意发生的校区。
 */
public final class JooqConsentRepository implements ConsentRepository {

    private static final Table<?> CONSENT = table(name("user_consent"));
    private static final Field<byte[]> C_ID = field(name("id"), byte[].class);
    private static final Field<Long> C_TENANT = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> C_ACCOUNT = field(name("account_id"), byte[].class);
    private static final Field<String> C_DOC_KEY = field(name("doc_key"), String.class);
    private static final Field<String> C_DOC_VERSION = field(name("doc_version"), String.class);
    private static final Field<java.time.LocalDateTime> C_CONSENTED_AT =
            field(name("consented_at"), java.time.LocalDateTime.class);

    private final DSLContext dsl;

    public JooqConsentRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean insert(ConsentRecord record) {
        Objects.requireNonNull(record, "record");
        try {
            dsl.insertInto(CONSENT)
                    .set(C_ID, bytes(record.id()))
                    .set(C_TENANT, record.tenantId())
                    .set(C_ACCOUNT, bytes(record.accountId()))
                    .set(C_DOC_KEY, record.docKey())
                    .set(C_DOC_VERSION, record.docVersion())
                    .set(C_CONSENTED_AT, utc(record.consentedAt()))
                    .execute();
            return true;
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // 撞 uk_user_consent = 同账号对同协议版本已同意过（幂等重放）；其余冲突语义由调用方回读。
            return false;
        }
    }

    @Override
    public List<ConsentRecord> listByAccount(PublicId accountId) {
        Objects.requireNonNull(accountId, "accountId");
        return dsl.selectFrom(CONSENT)
                .where(C_ACCOUNT.eq(bytes(accountId)))
                .orderBy(C_CONSENTED_AT.desc(), C_DOC_KEY.asc())
                .fetch(this::mapRow);
    }

    @Override
    public Optional<ConsentRecord> find(PublicId accountId, String docKey, String docVersion) {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(docKey, "docKey");
        Objects.requireNonNull(docVersion, "docVersion");
        return dsl.selectFrom(CONSENT)
                .where(C_ACCOUNT.eq(bytes(accountId)))
                .and(C_DOC_KEY.eq(docKey))
                .and(C_DOC_VERSION.eq(docVersion))
                .limit(1)
                .fetch(this::mapRow)
                .stream()
                .findFirst();
    }

    private ConsentRecord mapRow(Record row) {
        return new ConsentRecord(
                id(row.get(C_ID)),
                IdentityValues.requireColumn(row.get(C_TENANT), "tenant_id", "ConsentRecord", null),
                id(row.get(C_ACCOUNT)),
                IdentityValues.requireColumn(row.get(C_DOC_KEY), "doc_key", "ConsentRecord", null),
                IdentityValues.requireColumn(row.get(C_DOC_VERSION), "doc_version", "ConsentRecord", null),
                // 显式类型 get：DATETIME 列经 JDBC/jOOQ 内部存取可能以 Timestamp 形态出现，
                // 带 class 的 get 走 jOOQ Convert 官方转换口，不依赖内部存储形态。
                instant(row.get(C_CONSENTED_AT, java.time.LocalDateTime.class)));
    }
}
