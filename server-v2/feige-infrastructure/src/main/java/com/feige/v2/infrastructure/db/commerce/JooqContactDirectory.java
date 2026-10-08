package com.feige.v2.infrastructure.db.commerce;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.port.ContactDirectoryPort;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

/**
 * {@code account.phone_ciphertext} 的联系方式目录（只读）：真实/脱敏手机号的唯一出口。
 *
 * <p>明文只从字段级密文解出（AAD {@code account:<id>:phone}，与短信通道同一套密钥体系），
 * 不落日志、不进错误信息；账号没绑定手机号或解不开按端口契约返回 empty，
 * 由调用方展示"未绑定/不可用"，绝不伪造号码。
 */
public final class JooqContactDirectory implements ContactDirectoryPort {

    private static final Table<?> ACCOUNT = table(name("account"));

    private static final Field<byte[]> A_ID = field(name("account", "id"), byte[].class);
    // account 的租户事实列是 home_school_id；tenant_id 列不存在（与 JooqUserProfilePrivacyAdapter 同型修复）
    private static final Field<Long> A_TENANT_ID = field(name("account", "home_school_id"), Long.class);
    private static final Field<byte[]> A_PHONE = field(name("account", "phone_ciphertext"), byte[].class);

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqContactDirectory(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    @Override
    public Optional<String> realPhone(long tenantId, PublicId accountId) {
        Objects.requireNonNull(accountId, "accountId");
        return phoneCiphertext(tenantId, accountId)
                .map(ciphertext -> new String(cipher.decrypt(ciphertext, aad(accountId)),
                        StandardCharsets.UTF_8));
    }

    /** 服务端产出的脱敏号：11 位保留前 3 后 4（138****5678），其余长度保留前 3 后 2，过短全遮。 */
    @Override
    public Optional<String> maskedPhone(long tenantId, PublicId accountId) {
        return realPhone(tenantId, accountId).map(JooqContactDirectory::mask);
    }

    @Override
    public boolean hasPhone(long tenantId, PublicId accountId) {
        Objects.requireNonNull(accountId, "accountId");
        Integer counted = dsl.selectCount()
                .from(ACCOUNT)
                .where(A_ID.eq(UuidBytes(accountId)))
                .and(A_TENANT_ID.eq(tenantId))
                .and(A_PHONE.isNotNull())
                .fetchOne(0, Integer.class);
        return counted != null && counted > 0;
    }

    // ---------------------------------------------------------------- 内部

    private Optional<byte[]> phoneCiphertext(long tenantId, PublicId accountId) {
        Record row = dsl.select(A_PHONE)
                .from(ACCOUNT)
                .where(A_ID.eq(UuidBytes(accountId)))
                .and(A_TENANT_ID.eq(tenantId))
                .limit(1)
                .fetchOne();
        if (row == null || row.get(A_PHONE) == null) {
            return Optional.empty();
        }
        return Optional.of(row.get(A_PHONE));
    }

    private static byte[] UuidBytes(PublicId id) {
        return com.feige.v2.infrastructure.db.UuidBytes.toBytes(id.uuid());
    }

    private static String aad(PublicId accountId) {
        return "account:" + accountId.value() + ":phone";
    }

    private static String mask(String plain) {
        int length = plain.length();
        if (length == 11) {
            return plain.substring(0, 3) + "****" + plain.substring(7);
        }
        if (length >= 6) {
            return plain.substring(0, 3) + "****" + plain.substring(length - 2);
        }
        // 过短号码遮无可遮：全掩码比"露出大半"诚实。
        return "***";
    }
}
