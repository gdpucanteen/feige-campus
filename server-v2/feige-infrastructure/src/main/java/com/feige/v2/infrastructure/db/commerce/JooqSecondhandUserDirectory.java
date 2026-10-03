package com.feige.v2.infrastructure.db.commerce;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.port.SecondhandUserDirectoryPort;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.infrastructure.security.HmacIndexer;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * 管理端二手用户目录：只允许按手机号 HMAC 精确匹配，并在 SQL 中固定本校 ACTIVE 约束。
 *
 * <p>手机号明文只在审计通过的应用服务响应组装前短暂存在内存；查询条件永远使用
 * {@code phone_hmac_index}，密文仅用于解密返回，不进入 SQL、日志或异常消息。
 */
public final class JooqSecondhandUserDirectory implements SecondhandUserDirectoryPort {

    private static final Table<?> ACCOUNT = table(name("account"));
    private static final Field<byte[]> ID = field(name("account", "id"), byte[].class);
    private static final Field<Long> HOME_SCHOOL_ID = field(name("account", "home_school_id"), Long.class);
    private static final Field<String> STATUS = field(name("account", "status"), String.class);
    private static final Field<String> DISPLAY_NAME = field(name("account", "display_name"), String.class);
    private static final Field<byte[]> PHONE_CIPHERTEXT =
            field(name("account", "phone_ciphertext"), byte[].class);
    private static final Field<String> PHONE_HMAC_INDEX =
            field(name("account", "phone_hmac_index"), String.class);

    private final DSLContext dsl;
    private final AesGcmCipher cipher;
    private final HmacIndexer phoneIndexer;

    public JooqSecondhandUserDirectory(DSLContext dsl, AesGcmCipher cipher, HmacIndexer phoneIndexer) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
        this.phoneIndexer = Objects.requireNonNull(phoneIndexer, "phoneIndexer");
    }

    @Override
    public List<Identity> findByExactPhone(long tenantId, String exactPhone) {
        String phoneIndex = phoneIndexer.indexNormalizedPhone(exactPhone);
        return dsl.select(ID, DISPLAY_NAME, PHONE_CIPHERTEXT)
                .from(ACCOUNT)
                .where(HOME_SCHOOL_ID.eq(tenantId))
                .and(STATUS.eq("ACTIVE"))
                .and(PHONE_HMAC_INDEX.eq(phoneIndex))
                .fetch(this::map);
    }

    @Override
    public Optional<Identity> findByUserId(long tenantId, PublicId userId) {
        Objects.requireNonNull(userId, "userId");
        return dsl.select(ID, DISPLAY_NAME, PHONE_CIPHERTEXT)
                .from(ACCOUNT)
                .where(ID.eq(UuidBytes.toBytes(userId.uuid())))
                .and(HOME_SCHOOL_ID.eq(tenantId))
                .and(STATUS.eq("ACTIVE"))
                .limit(1)
                .fetchOptional(this::map);
    }

    private Identity map(Record row) {
        PublicId userId = PublicId.of(UuidBytes.fromBytes(row.get(ID)));
        String displayName = Objects.requireNonNull(row.get(DISPLAY_NAME), "account.display_name");
        byte[] ciphertext = row.get(PHONE_CIPHERTEXT);
        String phone = ciphertext == null ? null
                : new String(cipher.decrypt(ciphertext, "account:" + userId.value() + ":phone"),
                        StandardCharsets.UTF_8);
        return new Identity(userId, displayName, phone);
    }
}
