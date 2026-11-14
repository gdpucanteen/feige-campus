package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.function.Function;

import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.Announcement;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqAnnouncementRepository} 的语句形状断言：发布/撤回/到期迁移全部走版本 CAS
 * （policy_version 随行固化）、listLive 的三段谓词、findExpired 是端口签名显式的平台级扫描。
 */
class JooqAnnouncementRepositoryTest {

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);

    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<String> TITLE = field(name("title"), String.class);
    private static final Field<byte[]> BODY = field(name("body_ciphertext"), byte[].class);
    private static final Field<String> AUDIENCE = field(name("audience"), String.class);
    private static final Field<String> STATE = field(name("state"), String.class);
    private static final Field<LocalDateTime> PUBLISH_AT = field(name("publish_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> EXPIRE_AT = field(name("expire_at"), LocalDateTime.class);
    private static final Field<Long> POLICY_VERSION = field(name("policy_version"), Long.class);
    private static final Field<byte[]> CREATED_BY = field(name("created_by"), byte[].class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);

    private static final Field<?>[] ROW = {ID, TENANT_ID, TITLE, BODY, AUDIENCE, STATE, PUBLISH_AT, EXPIRE_AT,
            POLICY_VERSION, CREATED_BY, VERSION, CREATED_AT};

    private static final Function<String, byte[]> BYTES =
            text -> text == null ? null : com.feige.v2.infrastructure.db.UuidBytes.toBytes(text);

    private RecordingDatabase db;
    private AesGcmCipher cipher;
    private JooqAnnouncementRepository repository;
    private PublicId announcementId;
    private PublicId authorId;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        cipher = new AesGcmCipher(key);
        repository = new JooqAnnouncementRepository(db.dsl(), cipher);
        announcementId = PublicId.random();
        authorId = PublicId.random();
    }

    private Announcement draft() {
        return Announcement.draft(announcementId, 7L, "开学通知", "正文内容", authorId, T0);
    }

    private Object[] row(Announcement announcement) {
        String aad = "announcement:" + announcementId.value() + ":body";
        return new Object[] {BYTES.apply(announcement.id().value()), announcement.tenantId(),
                announcement.title(),
                announcement.body() == null ? null : cipher.encrypt(announcement.body(), aad),
                announcement.audience(),
                announcement.state(),
                announcement.publishAt() == null ? null
                        : LocalDateTime.ofInstant(announcement.publishAt(), ZoneOffset.UTC),
                announcement.expireAt() == null ? null
                        : LocalDateTime.ofInstant(announcement.expireAt(), ZoneOffset.UTC),
                announcement.policyVersion(), BYTES.apply(announcement.createdBy().value()),
                announcement.version(), UTC_T0};
    }

    @Test
    @DisplayName("update：发布 = 事实行版本 CAS；版本不连续直接拒绝；policy_version 随行更新")
    void publishIsVersionCas() {
        Announcement published = draft().published(T0.plusSeconds(60), T0.plusSeconds(3600), 3L);

        assertThat(repository.update(published, 1L)).isTrue();
        assertThat(db.setPart()).contains("`state` = ?").contains("`publish_at` = ?")
                .contains("`policy_version` = ?").contains("`version` = ?");
        assertThat(db.wherePart()).contains("`id` = ?").contains("`tenant_id` = ?")
                .contains("`version` = ?");
        assertThat(db.lastBindings()).contains(3L, 1L);

        assertThatThrownBy(() -> repository.update(draft().published(T0, null, 2L), 5L))
                .as("领域版本必须是 expectedVersion+1，跳版本说明调用方拿到的是脏对象")
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);

        db.enqueueUpdateCount(0);
        assertThat(repository.update(published, 1L)).isFalse();
    }

    @Test
    @DisplayName("insert：PRIMARY 冲突照抛 CONFLICT")
    void insertPrimaryKeyConflictThrows() {
        assertThat(repository.insert(draft())).isTrue();
        assertThat(db.lastBindings()).contains("开学通知", "DRAFT");

        db.enqueueDuplicateKey("PRIMARY");
        assertThatThrownBy(() -> repository.insert(draft()))
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("listLive：state=PUBLISHED + publish_at ≤ now + expire_at 未过 + 租户谓词")
    void listLivePredicates() {
        db.enqueueRows(ROW, row(draft().published(T0, null, 1L)));
        var page = repository.listLive(7L, T0.plusSeconds(30), false, null, 10);

        assertThat(db.wherePart()).contains("`tenant_id` = ?").contains("`state` = ?")
                .contains("`publish_at`").contains("`expire_at`");
        assertThat(page.hasMore()).isFalse();
    }

    @Test
    @DisplayName("findExpired：平台级到期扫描（按端口签名无租户谓词），只取已过期的 PUBLISHED 行")
    void findExpiredIsPlatformLevelScan() {
        Announcement expiredAlready = draft().published(T0.minusSeconds(7200), T0.minusSeconds(3600), 1L);
        db.enqueueRows(ROW, row(expiredAlready));
        var expired = repository.findExpired(T0, 10);

        assertThat(db.wherePart()).contains("`state` = ?").contains("`expire_at`");
        assertThat(db.wherePart()).doesNotContain("tenant_id");
        assertThat(expired).hasSize(1);
    }

    @Test
    @DisplayName("findById：正文密文按 AAD 解回明文")
    void findByIdRoundTrip() {
        db.enqueueRows(ROW, row(draft()));
        Announcement loaded = repository.findById(announcementId).orElseThrow();

        assertThat(loaded.body()).isEqualTo("正文内容");
        assertThat(loaded.title()).isEqualTo("开学通知");
    }
}
