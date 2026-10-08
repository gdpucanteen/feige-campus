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
import com.feige.v2.platform.operation.PageModel;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqPageTemplateRepository} 的语句形状断言：revision append-only（uk 冲突 = false，
 * 校验和防篡改）、release 状态迁移 CAS-on-state 且 revision 列绝不在 SET 里、
 * repointPublished 的三步顺序与指针 CAS。
 */
class JooqPageTemplateRepositoryTest {

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);

    private static final Field<byte[]> T_ID = field(name("id"), byte[].class);
    private static final Field<Long> T_TENANT = field(name("tenant_id"), Long.class);
    private static final Field<String> T_SLUG = field(name("slug"), String.class);
    private static final Field<String> T_NAME = field(name("name"), String.class);
    private static final Field<String> T_STATE = field(name("state"), String.class);
    private static final Field<Integer> T_HEAD = field(name("head_revision"), Integer.class);
    private static final Field<Integer> T_PUBLISHED = field(name("published_revision"), Integer.class);
    private static final Field<Long> T_VERSION = field(name("version"), Long.class);
    private static final Field<LocalDateTime> T_CREATED = field(name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> T_UPDATED = field(name("updated_at"), LocalDateTime.class);

    private static final Field<byte[]> R_ID = field(name("id"), byte[].class);
    private static final Field<Long> R_TENANT = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> R_TEMPLATE = field(name("template_id"), byte[].class);
    private static final Field<Integer> R_REVISION = field(name("revision"), Integer.class);
    private static final Field<byte[]> R_SCHEMA = field(name("schema_ciphertext"), byte[].class);
    private static final Field<String> R_CHECKSUM = field(name("schema_checksum"), String.class);
    private static final Field<byte[]> R_CREATED_BY = field(name("created_by"), byte[].class);
    private static final Field<LocalDateTime> R_CREATED_AT = field(name("created_at"), LocalDateTime.class);

    private static final Field<byte[]> P_ID = field(name("id"), byte[].class);
    private static final Field<Long> P_TENANT = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> P_TEMPLATE = field(name("template_id"), byte[].class);
    private static final Field<Integer> P_REVISION = field(name("revision"), Integer.class);
    private static final Field<String> P_STATE = field(name("state"), String.class);
    private static final Field<byte[]> P_PUBLISHED_BY = field(name("published_by"), byte[].class);
    private static final Field<LocalDateTime> P_PUBLISHED_AT = field(name("published_at"), LocalDateTime.class);
    private static final Field<String> P_FAILURE = field(name("failure_reason"), String.class);
    private static final Field<byte[]> P_ROLLBACK_OF = field(name("rollback_of"), byte[].class);

    private static final Function<String, byte[]> BYTES =
            text -> text == null ? null : com.feige.v2.infrastructure.db.UuidBytes.toBytes(text);

    private RecordingDatabase db;
    private AesGcmCipher cipher;
    private JooqPageTemplateRepository repository;
    private PublicId templateId;
    private PublicId releaseId;
    private PublicId supersededId;
    private PublicId authorId;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        cipher = new AesGcmCipher(key);
        repository = new JooqPageTemplateRepository(db.dsl(), cipher);
        templateId = PublicId.random();
        releaseId = PublicId.random();
        supersededId = PublicId.random();
        authorId = PublicId.random();
    }

    private String schemaOf(int revision) {
        return "{\"rev\":" + revision + "}";
    }

    private PageModel.Revision revision(int number) {
        return new PageModel.Revision(PublicId.random(), 7L, templateId, number, schemaOf(number),
                JooqPageTemplateRepository.sha256Hex(schemaOf(number)), authorId, T0);
    }

    private PageModel.Release pendingRelease() {
        return PageModel.Release.pending(releaseId, 7L, templateId, 1, authorId);
    }

    @Test
    @DisplayName("appendRevision：uk_page_revision 冲突返回 false（append-only 不可覆写）")
    void appendRevisionDuplicate() {
        assertThat(repository.appendRevision(revision(1))).isTrue();

        db.enqueueDuplicateKey("uk_page_revision");
        assertThat(repository.appendRevision(revision(1))).isFalse();

        db.enqueueDuplicateKey("PRIMARY");
        assertThatThrownBy(() -> repository.appendRevision(revision(2)))
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("revision 读取：schema 按 AAD 解密并校验 SHA-256；被改写立即暴露")
    void revisionChecksumVerified() {
        PageModel.Revision stored = revision(1);
        db.enqueueRows(new Field<?>[] {R_ID, R_TENANT, R_TEMPLATE, R_REVISION, R_SCHEMA, R_CHECKSUM,
                R_CREATED_BY, R_CREATED_AT}, new Object[] {BYTES.apply(stored.id().value()), 7L,
                BYTES.apply(templateId.value()), 1,
                cipher.encrypt(schemaOf(1), "page_revision:" + templateId.value() + ":1"),
                "0".repeat(64), BYTES.apply(authorId.value()), UTC_T0});

        assertThatThrownBy(() -> repository.revision(templateId, 1))
                .as("schema 与校验和不一致 = append-only 事实被就地改写")
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.INTERNAL_ERROR);

        db.enqueueRows(new Field<?>[] {R_ID, R_TENANT, R_TEMPLATE, R_REVISION, R_SCHEMA, R_CHECKSUM,
                R_CREATED_BY, R_CREATED_AT}, new Object[] {BYTES.apply(stored.id().value()), 7L,
                BYTES.apply(templateId.value()), 1,
                cipher.encrypt(schemaOf(1), "page_revision:" + templateId.value() + ":1"),
                stored.schemaChecksum(), BYTES.apply(authorId.value()), UTC_T0});
        assertThat(repository.revision(templateId, 1)).isPresent();
    }

    @Test
    @DisplayName("updateRelease：CAS 落期望态；SET 子句只有 state/published_at/failure_reason，无 revision")
    void updateReleaseCasOnState() {
        PageModel.Release published = pendingRelease().published(T0.plusSeconds(10));

        assertThat(repository.updateRelease(published, PageModel.Release.PENDING)).isTrue();
        assertThat(db.setPart()).contains("`state` = ?").contains("`published_at` = ?")
                .doesNotContain("revision");
        assertThat(db.wherePart()).contains("`id` = ?").contains("`tenant_id` = ?")
                .contains("`state` = ?");

        db.enqueueUpdateCount(0);
        assertThat(repository.updateRelease(published, PageModel.Release.PENDING))
                .as("当前状态不是期望态 = 已被其它 worker 迁移")
                .isFalse();
    }

    @Test
    @DisplayName("repointPublished：模板指针版本 CAS + 旧 release 标 ROLLED_BACK（发布行由发布流程预建）；指针冲突即中止")
    void repointPublishedSteps() {
        PageModel.Release newRelease = PageModel.Release.pending(releaseId, 7L, templateId, 2, authorId);

        // 对齐 2f606127：repointPublished 移除重复 appendRelease 后为两步——模板指针 CAS、旧 release 置 ROLLED_BACK
        db.enqueueUpdateCount(1);
        db.enqueueUpdateCount(1);
        assertThat(repository.repointPublished(newRelease, supersededId, 4L)).isTrue();
        assertThat(db.executed()).hasSize(2);
        assertThat(db.at(0).wherePart()).contains("`version` = ?").contains("`tenant_id` = ?");
        assertThat(db.at(0).bindings()).contains(4L);
        assertThat(db.at(1).wherePart()).contains("`state` = ?");

        // 指针 CAS 失败：模板指针更新成功（1）后指针 UPDATE 0 行即中止，不再标记 ROLLED_BACK。
        int executedBefore = db.executed().size();
        db.enqueueUpdateCount(1);
        db.enqueueUpdateCount(0);
        assertThat(repository.repointPublished(newRelease, supersededId, 4L)).isFalse();
        assertThat(db.executed()).hasSize(executedBefore + 2);
    }

    @Test
    @DisplayName("insertTemplate：同校 slug 已占用返回 false（uk_page_slug）")
    void insertTemplateSlugTaken() {
        PageModel.Template template = PageModel.Template.create(PublicId.random(), 7L, "home", "首页", T0);
        assertThat(repository.insertTemplate(template)).isTrue();

        db.enqueueDuplicateKey("uk_page_slug");
        assertThat(repository.insertTemplate(
                PageModel.Template.create(PublicId.random(), 7L, "home", "首页", T0))).isFalse();
    }
}
