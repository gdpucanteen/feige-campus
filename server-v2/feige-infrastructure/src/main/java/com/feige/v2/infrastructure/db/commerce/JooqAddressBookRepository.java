package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.address.AddressBookEntry;
import com.feige.v2.commerce.port.AddressBookRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code address_book_entry}（V70）的 jOOQ 仓储：地址簿事实的唯一落点。
 *
 * <p>电话密文在持久化边界处理：写路径 AES-GCM 加密（AAD {@code address:<id>:phone}，绑定行身份，
 * 密文搬不到别的行）、读路径解密回领域明文中转——明文不出本类与交付层脱敏点，不落日志。
 * 列表排序 {@code is_default DESC, last_used_at DESC, created_at DESC}（MySQL DESC 下 NULL
 * 排在非空之后，从未使用的地址自然沉底）；软删行在所有读路径恒过滤。
 */
public final class JooqAddressBookRepository implements AddressBookRepository {

    private static final Table<?> ENTRIES = table(name("address_book_entry"));

    private static final Field<byte[]> ID = field(name("address_book_entry", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("address_book_entry", "tenant_id"), Long.class);
    private static final Field<byte[]> ACCOUNT_ID = field(name("address_book_entry", "account_id"), byte[].class);
    private static final Field<String> POINT_NAME = field(name("address_book_entry", "point_name"), String.class);
    private static final Field<String> DOOR_DETAIL = field(name("address_book_entry", "door_detail"), String.class);
    private static final Field<String> CONTACT_NAME = field(name("address_book_entry", "contact_name"), String.class);
    private static final Field<byte[]> PHONE_CIPHERTEXT =
            field(name("address_book_entry", "phone_ciphertext"), byte[].class);
    private static final Field<Boolean> IS_DEFAULT = field(name("address_book_entry", "is_default"), Boolean.class);
    private static final Field<LocalDateTime> LAST_USED_AT =
            field(name("address_book_entry", "last_used_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("address_book_entry", "version"), Long.class);
    private static final Field<LocalDateTime> CREATED_AT =
            field(name("address_book_entry", "created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> UPDATED_AT =
            field(name("address_book_entry", "updated_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> DELETED_AT =
            field(name("address_book_entry", "deleted_at"), LocalDateTime.class);

    /** 显式类型化投影，列顺序即 map() 的读取顺序（与 JooqErrandOrderRepository 同纪律）。 */
    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, ACCOUNT_ID, POINT_NAME, DOOR_DETAIL, CONTACT_NAME,
            PHONE_CIPHERTEXT, IS_DEFAULT, LAST_USED_AT, VERSION, CREATED_AT, UPDATED_AT, DELETED_AT};

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqAddressBookRepository(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    @Override
    public List<AddressBookEntry> listActive(long tenantId, PublicId accountId) {
        return dsl.select(COLUMNS)
                .from(ENTRIES)
                .where(ownerOf(tenantId, accountId))
                .orderBy(IS_DEFAULT.desc(), LAST_USED_AT.desc(), CREATED_AT.desc())
                .fetch(this::map);
    }

    @Override
    public Optional<AddressBookEntry> findActive(long tenantId, PublicId accountId, PublicId id) {
        Record row = dsl.select(COLUMNS)
                .from(ENTRIES)
                .where(ownerOf(tenantId, accountId))
                .and(ID.eq(bytes(id)))
                .fetchOne();
        return row == null ? Optional.empty() : Optional.of(map(row));
    }

    @Override
    public void insert(AddressBookEntry entry) {
        Objects.requireNonNull(entry, "entry");
        dsl.insertInto(ENTRIES)
                .set(ID, bytes(entry.id()))
                .set(TENANT_ID, entry.tenantId())
                .set(ACCOUNT_ID, bytes(entry.accountId()))
                .set(POINT_NAME, entry.pointName())
                .set(DOOR_DETAIL, entry.doorDetail())
                .set(CONTACT_NAME, entry.contactName())
                .set(PHONE_CIPHERTEXT, phoneCiphertextOf(entry))
                .set(IS_DEFAULT, entry.isDefault())
                .set(LAST_USED_AT, utcNullable(entry.lastUsedAt()))
                .set(VERSION, entry.version())
                .set(CREATED_AT, utc(entry.createdAt()))
                .set(UPDATED_AT, utc(entry.updatedAt()))
                .set(DELETED_AT, utcNullable(entry.deletedAt()))
                .execute();
    }

    @Override
    public boolean update(AddressBookEntry entry, long expectedVersion) {
        Objects.requireNonNull(entry, "entry");
        return dsl.update(ENTRIES)
                .set(POINT_NAME, entry.pointName())
                .set(DOOR_DETAIL, entry.doorDetail())
                .set(CONTACT_NAME, entry.contactName())
                .set(PHONE_CIPHERTEXT, phoneCiphertextOf(entry))
                .set(IS_DEFAULT, entry.isDefault())
                .set(LAST_USED_AT, utcNullable(entry.lastUsedAt()))
                .set(VERSION, entry.version())
                .set(UPDATED_AT, utc(entry.updatedAt()))
                .where(ownerOf(entry.tenantId(), entry.accountId()))
                .and(ID.eq(bytes(entry.id())))
                .and(DELETED_AT.isNull())
                .and(VERSION.eq(expectedVersion))
                .execute() > 0;
    }

    @Override
    public void clearDefaultsExcept(long tenantId, PublicId accountId, PublicId exceptId, java.time.Instant at) {
        dsl.update(ENTRIES)
                .set(IS_DEFAULT, false)
                .set(UPDATED_AT, utc(at))
                .where(ownerOf(tenantId, accountId))
                .and(IS_DEFAULT.isTrue())
                .and(ID.ne(bytes(exceptId)))
                .and(DELETED_AT.isNull())
                .execute();
    }

    @Override
    public void promoteFirstToDefault(long tenantId, PublicId accountId, java.time.Instant at) {
        // 排序与 listActive 同一口径：默认在前、最近使用在前、其余按创建时间倒序
        List<AddressBookEntry> survivors = listActive(tenantId, accountId);
        if (survivors.isEmpty() || survivors.get(0).isDefault()) {
            return;
        }
        dsl.update(ENTRIES)
                .set(IS_DEFAULT, true)
                .set(UPDATED_AT, utc(at))
                .where(ownerOf(tenantId, accountId))
                .and(ID.eq(bytes(survivors.get(0).id())))
                .execute();
    }

    @Override
    public void touchUsed(long tenantId, PublicId accountId, PublicId id, java.time.Instant at) {
        dsl.update(ENTRIES)
                .set(LAST_USED_AT, utc(at))
                .where(ownerOf(tenantId, accountId))
                .and(ID.eq(bytes(id)))
                .and(DELETED_AT.isNull())
                .execute();
    }

    @Override
    public boolean softDelete(long tenantId, PublicId accountId, PublicId id, java.time.Instant at) {
        return dsl.update(ENTRIES)
                .set(DELETED_AT, utc(at))
                .set(IS_DEFAULT, false)
                .set(UPDATED_AT, utc(at))
                .where(ownerOf(tenantId, accountId))
                .and(ID.eq(bytes(id)))
                .and(DELETED_AT.isNull())
                .execute() > 0;
    }

    @Override
    public long countActive(long tenantId, PublicId accountId) {
        Long count = dsl.selectCount()
                .from(ENTRIES)
                .where(ownerOf(tenantId, accountId))
                .fetchOne(0, long.class);
        return count == null ? 0L : count;
    }

    // ---------------------------------------------------------------- 内部

    private static org.jooq.Condition ownerOf(long tenantId, PublicId accountId) {
        return TENANT_ID.eq(tenantId).and(ACCOUNT_ID.eq(bytes(accountId))).and(DELETED_AT.isNull());
    }

    /** 明文 → 密文（AAD 绑行身份）；无电话写 SQL NULL，与"要存 NULL 请传 SQL NULL"的容器口径一致。 */
    private byte[] phoneCiphertextOf(AddressBookEntry entry) {
        return entry.phone() == null ? null
                : cipher.encrypt(entry.phone().getBytes(StandardCharsets.UTF_8), aad(entry.id()));
    }

    private AddressBookEntry map(Record row) {
        byte[] ciphertext = row.get(PHONE_CIPHERTEXT);
        String phone = ciphertext == null ? null
                : new String(cipher.decrypt(ciphertext, aad(publicId(row.get(ID)))), StandardCharsets.UTF_8);
        return new AddressBookEntry(publicId(row.get(ID)), row.get(TENANT_ID), publicId(row.get(ACCOUNT_ID)),
                row.get(POINT_NAME), row.get(DOOR_DETAIL), row.get(CONTACT_NAME), phone,
                Boolean.TRUE.equals(row.get(IS_DEFAULT)), local(row.get(LAST_USED_AT)), row.get(VERSION),
                local(row.get(CREATED_AT)), local(row.get(UPDATED_AT)), local(row.get(DELETED_AT)));
    }

    private static byte[] bytes(PublicId id) {
        return UuidBytes.toBytes(id.uuid());
    }

    private static PublicId publicId(byte[] raw) {
        return PublicId.parse(UuidBytes.fromBytes(raw).toString());
    }

    private static LocalDateTime utcNullable(java.time.Instant at) {
        return at == null ? null : utc(at);
    }

    private static java.time.Instant local(LocalDateTime at) {
        return at == null ? null : at.toInstant(java.time.ZoneOffset.UTC);
    }

    private static String aad(PublicId id) {
        return "address:" + id.value() + ":phone";
    }
}
