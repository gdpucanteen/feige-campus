package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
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
    private static final Field<String> T_PAGE_KEY = field(name("page_key"), String.class);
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
    @DisplayName("archivePublishedSiblings：先读兄弟 release 再按 release id 收回，模板置 ARCHIVED 且版本 +1")
    void archivePublishedSiblingsSteps() {
        PublicId siblingA = PublicId.random();
        PublicId siblingB = PublicId.random();
        PublicId releaseA = PublicId.random();
        PublicId releaseB = PublicId.random();

        db.enqueueRows(RecordingDatabase.fields(P_ID, P_TEMPLATE, P_REVISION),
                new Object[] {BYTES.apply(releaseA.value()), BYTES.apply(siblingA.value()), 2},
                new Object[] {BYTES.apply(releaseB.value()), BYTES.apply(siblingB.value()), 3});
        db.enqueueUpdateCount(2);
        db.enqueueUpdateCount(2);

        List<PageModel.ArchivedSibling> archived = repository.archivePublishedSiblings(
                7L, "home", templateId, T0.plusSeconds(5));

        assertThat(archived).hasSize(2);
        assertThat(archived.get(0).templateId()).isEqualTo(siblingA);
        assertThat(archived.get(0).releaseId()).isEqualTo(releaseA);
        assertThat(archived.get(0).revision()).isEqualTo(2);
        assertThat(archived.get(1).templateId()).isEqualTo(siblingB);
        assertThat(db.executed()).hasSize(3);

        assertThat(db.at(0).wherePart()).contains("`state` = ?").contains("`page_key` = ?");
        assertThat(db.at(1).setPart()).contains("`state` = ?");
        assertThat(db.at(1).bindings()).contains(PageModel.Release.ROLLED_BACK);
        assertThat(db.at(1).wherePart()).contains("`id` in");
        assertThat(db.at(1).bindings()).contains(BYTES.apply(releaseA.value()), BYTES.apply(releaseB.value()));

        assertThat(db.at(2).setPart()).contains("`state` = ?").contains("`version` = (`version` + ?)")
                .contains("`updated_at` = ?");
        assertThat(db.at(2).bindings()).contains(PageModel.Template.ARCHIVED)
                .contains(BYTES.apply(templateId.value()), "home");
    }

    @Test
    @DisplayName("archivePublishedSiblings：没有兄弟方案时不写任何状态（幂等空操作）")
    void archivePublishedSiblingsNoopWhenNoSibling() {
        db.enqueueRows(RecordingDatabase.fields(P_ID, P_TEMPLATE, P_REVISION));

        assertThat(repository.archivePublishedSiblings(7L, "home", templateId, T0)).isEmpty();
        assertThat(db.executed()).hasSize(1);
    }

    @Test
    @DisplayName("findAppliedByPageKey：只认 PUBLISHED 且 published_revision 非空的方案，归档方案不参与运行时")
    void findAppliedByPageKeyFiltersUnpublishedAndArchived() {
        db.enqueueRows(RecordingDatabase.fields(T_ID, T_TENANT, T_SLUG, T_PAGE_KEY, T_NAME, T_STATE, T_HEAD,
                        T_PUBLISHED, T_VERSION, T_CREATED, T_UPDATED),
                new Object[] {BYTES.apply(templateId.value()), 7L, "home", "home", "首页",
                        PageModel.Template.PUBLISHED, 1, 1, 3L, UTC_T0, UTC_T0});

        PageModel.Template applied = repository.findAppliedByPageKey(7L, "home").orElseThrow();
        assertThat(applied.pageKey()).isEqualTo("home");
        assertThat(applied.state()).isEqualTo(PageModel.Template.PUBLISHED);
        assertThat(applied.publishedRevision()).isEqualTo(1);
        assertThat(db.at(0).wherePart()).contains("`page_key` = ?").contains("`state` = ?")
                .contains("`published_revision` is not null");
        assertThat(db.at(0).bindings()).contains(7L, "home", PageModel.Template.PUBLISHED);

        db.enqueueRows(RecordingDatabase.fields(T_ID, T_TENANT, T_SLUG, T_PAGE_KEY, T_NAME, T_STATE, T_HEAD,
                T_PUBLISHED, T_VERSION, T_CREATED, T_UPDATED));
        assertThat(repository.findAppliedByPageKey(7L, "home")).isEmpty();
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

    @Test
    @DisplayName("updateTemplate：撞 uk_page_key_applied 转 CONFLICT 并点名 pageKey（P2-1 唯一绑定）")
    void updateTemplateConflictsOnAppliedBinding() {
        PageModel.Template template = PageModel.Template.create(PublicId.random(), 7L, "home-alt", "home", "首页B", T0);
        db.enqueueDuplicateKey("uk_page_key_applied");

        assertThatThrownBy(() -> repository.updateTemplate(template, template.version() - 1))
                .as("同租户同 pageKey 已有另一份已发布方案时，不能落成第二条 PUBLISHED")
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONFLICT);
    }
}
