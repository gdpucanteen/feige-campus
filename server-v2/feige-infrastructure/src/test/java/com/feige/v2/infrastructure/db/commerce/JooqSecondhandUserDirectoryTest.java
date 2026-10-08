package com.feige.v2.infrastructure.db.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.SecureRandom;

import com.feige.v2.commerce.port.SecondhandUserDirectoryPort;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.infrastructure.security.HmacIndexer;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

class JooqSecondhandUserDirectoryTest {

    private static final Field<byte[]> ID = field(name("account", "id"), byte[].class);
    private static final Field<Long> HOME_SCHOOL_ID = field(name("account", "home_school_id"), Long.class);
    private static final Field<String> STATUS = field(name("account", "status"), String.class);
    private static final Field<String> DISPLAY_NAME = field(name("account", "display_name"), String.class);
    private static final Field<byte[]> PHONE = field(name("account", "phone_ciphertext"), byte[].class);
    private static final Field<String> PHONE_INDEX = field(name("account", "phone_hmac_index"), String.class);

    private RecordingDatabase db;
    private AesGcmCipher cipher;
    private HmacIndexer indexer;
    private JooqSecondhandUserDirectory directory;
    private PublicId accountId;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        byte[] aesKey = new byte[32];
        byte[] hmacKey = new byte[32];
        new SecureRandom().nextBytes(aesKey);
        new SecureRandom().nextBytes(hmacKey);
        cipher = new AesGcmCipher(aesKey);
        indexer = new HmacIndexer(hmacKey);
        directory = new JooqSecondhandUserDirectory(db.dsl(), cipher, indexer);
        accountId = PublicId.random();
    }

    @Test
    @DisplayName("手机号查找只按规范化 HMAC 精确匹配，并按本校且 ACTIVE 收窄")
    void exactPhoneLookupUsesTenantScopedHmacIndex() {
        String phone = "+86 138 0000 0000";
        db.enqueueRows(new Field<?>[] { ID, DISPLAY_NAME, PHONE },
                new Object[] { UuidBytes.toBytes(accountId.uuid()), "张同学",
                        cipher.encrypt("13800000000", "account:" + accountId.value() + ":phone") });

        var result = directory.findByExactPhone(1001L, phone);

        assertThat(result).singleElement().satisfies(identity -> {
            assertThat(identity.userId()).isEqualTo(accountId);
            assertThat(identity.displayName()).isEqualTo("张同学");
            assertThat(identity.phone()).isEqualTo("13800000000");
        });
        String sql = db.lastSql().toLowerCase();
        assertThat(sql).contains("home_school_id").contains("phone_hmac_index").contains("status");
        assertThat(db.lastBindings()).contains(1001L, "ACTIVE", indexer.indexNormalizedPhone(phone));
        assertThat(db.lastBindings()).doesNotContain(phone).doesNotContain("13800000000");
    }

    @Test
    @DisplayName("按用户 ID 查找也必须带本校归属与 ACTIVE 条件")
    void userLookupIsTenantScoped() {
        db.enqueueRows(new Field<?>[] { ID, DISPLAY_NAME, PHONE },
                new Object[] { UuidBytes.toBytes(accountId.uuid()), "张同学", null });

        assertThat(directory.findByUserId(1001L, accountId))
                .get()
                .extracting(SecondhandUserDirectoryPort.Identity::displayName)
                .isEqualTo("张同学");
        assertThat(db.lastSql().toLowerCase()).contains("home_school_id").contains("status");
        assertThat(db.lastBindings()).contains(1001L, "ACTIVE");
    }

    @Test
    @DisplayName("手机号密文缺失时不伪造明文，返回空电话事实")
    void missingPhoneRemainsMissing() {
        db.enqueueRows(new Field<?>[] { ID, DISPLAY_NAME, PHONE },
                new Object[] { UuidBytes.toBytes(accountId.uuid()), "张同学", null });

        assertThat(directory.findByExactPhone(1001L, "13800000000")).singleElement()
                .extracting(SecondhandUserDirectoryPort.Identity::phone)
                .isNull();
    }

    @Test
    @DisplayName("密文认证失败时 fail-closed，不返回可疑身份")
    void tamperedPhoneCiphertextFailsClosed() {
        db.enqueueRows(new Field<?>[] { ID, DISPLAY_NAME, PHONE },
                new Object[] { UuidBytes.toBytes(accountId.uuid()), "张同学", new byte[] { 1, 2, 3 } });

        assertThatThrownBy(() -> directory.findByExactPhone(1001L, "13800000000"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
