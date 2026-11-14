package com.feige.v2.infrastructure.db.platform;

import static com.feige.v2.infrastructure.db.platform.PlatformValues.bytes;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.conflictKey;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.conflictsOn;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.id;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.instant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireColumn;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireInstant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireNextVersion;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.PageModel;
import com.feige.v2.platform.port.PageTemplateRepository;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code page_template / page_revision / page_release} 三表 jOOQ 仓储（V7）。
 *
 * <p>不可变约束的落点：
 * <ul>
 *   <li><b>revision 只追加</b>：本类没有 updateRevision，写入靠
 *       {@code uk_page_revision (template_id, revision)} 的显式 1062 返回 {@code false}；
 *       读取时校验 {@code schema_checksum}（SHA-256），被就地改写立即暴露。</li>
 *   <li><b>release 行的历史列不可改</b>：{@link #updateRelease} 的 SET 子句只有
 *       {@code state / published_at / failure_reason}，{@code revision} 列被排除在可更新集合之外；
 *       CAS-on-state（{@code WHERE id=? AND state=?}）查影响行数，page_release 没有 version 列。</li>
 *   <li><b>发布事件不在本类发</b>：{@code page.releaseRequested} 由组合层
 *       {@code PagePublisher} 经端口 {@code DomainEventPublisher} 发出；本类不直连
 *       OutboxRepositoryJooq，只写事实行（模板指针推进走版本 CAS）。</li>
 * </ul>
 */
public final class JooqPageTemplateRepository implements PageTemplateRepository {

    private static final Table<?> TEMPLATE = table(name("page_template"));
    private static final Table<?> REVISION = table(name("page_revision"));
    private static final Table<?> RELEASE = table(name("page_release"));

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

    private static final Field<?>[] TEMPLATE_COLUMNS = {T_ID, T_TENANT, T_SLUG, T_PAGE_KEY, T_NAME, T_STATE, T_HEAD,
            T_PUBLISHED, T_VERSION, T_CREATED, T_UPDATED};
    private static final Field<?>[] REVISION_COLUMNS = {R_ID, R_TENANT, R_TEMPLATE, R_REVISION, R_SCHEMA,
            R_CHECKSUM, R_CREATED_BY, R_CREATED_AT};
    private static final Field<?>[] RELEASE_COLUMNS = {P_ID, P_TENANT, P_TEMPLATE, P_REVISION, P_STATE,
            P_PUBLISHED_BY, P_PUBLISHED_AT, P_FAILURE, P_ROLLBACK_OF};

    private static final String UK_PAGE_REVISION = "uk_page_revision";
    private static final String UK_PAGE_SLUG = "uk_page_slug";

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqPageTemplateRepository(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    // ------------------------------------------------------------ template

    @Override
    public Optional<PageModel.Template> template(PublicId templateId) {
        return dsl.select(TEMPLATE_COLUMNS)
                .from(TEMPLATE)
                .where(T_ID.eq(bytes(templateId)))
                .limit(1)
                .fetch(this::mapTemplate)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<PageModel.Template> findBySlug(long tenantId, String slug) {
        return dsl.select(TEMPLATE_COLUMNS)
                .from(TEMPLATE)
                .where(T_TENANT.eq(tenantId))
                .and(T_SLUG.eq(slug))
                .limit(1)
                .fetch(this::mapTemplate)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<PageModel.Template> findAppliedByPageKey(long tenantId, String pageKey) {
        return dsl.select(TEMPLATE_COLUMNS)
                .from(TEMPLATE)
                .where(T_TENANT.eq(tenantId))
                .and(T_PAGE_KEY.eq(pageKey))
                .and(T_STATE.eq(PageModel.Template.PUBLISHED))
                .and(T_PUBLISHED.isNotNull())
                .orderBy(T_UPDATED.desc(), T_ID.desc())
                .limit(1)
                .fetch(this::mapTemplate)
                .stream()
                .findFirst();
    }

    @Override
    public List<PageModel.ArchivedSibling> archivePublishedSiblings(long tenantId, String pageKey,
                                                                    PublicId exceptTemplateId,
                                                                    java.time.Instant at) {
        // 先读出要收起的兄弟方案及其线上 release（事件需要 releaseId/revision），再回收状态。
        List<PageModel.ArchivedSibling> archived = dsl.select(P_ID, P_TEMPLATE, P_REVISION)
                .from(RELEASE)
                .where(P_TENANT.eq(tenantId))
                .and(P_STATE.eq(PageModel.Release.PUBLISHED))
                .and(P_TEMPLATE.in(dsl.select(T_ID)
                        .from(TEMPLATE)
                        .where(T_TENANT.eq(tenantId))
                        .and(T_PAGE_KEY.eq(pageKey))
                        .and(T_ID.ne(bytes(exceptTemplateId)))
                        .and(T_STATE.eq(PageModel.Template.PUBLISHED))))
                .fetch(row -> {
                    PublicId siblingTemplateId = id(row.get(P_TEMPLATE));
                    PublicId siblingReleaseId = id(row.get(P_ID));
                    return new PageModel.ArchivedSibling(siblingTemplateId, siblingReleaseId,
                            row.get(P_REVISION));
                });
        if (archived.isEmpty()) {
            return List.of();
        }
        // 明确按 release id 回收，避免同页其它 release 被误伤。
        dsl.update(RELEASE)
                .set(P_STATE, PageModel.Release.ROLLED_BACK)
                .where(P_ID.in(archived.stream().map(item -> bytes(item.releaseId())).toList()))
                .execute();
        dsl.update(TEMPLATE)
                .set(T_STATE, PageModel.Template.ARCHIVED)
                .set(T_VERSION, T_VERSION.add(1))
                .set(T_UPDATED, utc(at))
                .where(T_TENANT.eq(tenantId))
                .and(T_PAGE_KEY.eq(pageKey))
                .and(T_ID.ne(bytes(exceptTemplateId)))
                .and(T_STATE.eq(PageModel.Template.PUBLISHED))
                .execute();
        return archived;
    }

    @Override
    public boolean insertTemplate(PageModel.Template template) {
        Objects.requireNonNull(template, "template");
        try {
            dsl.insertInto(TEMPLATE)
                    .set(T_ID, bytes(template.id()))
                    .set(T_TENANT, template.tenantId())
                    .set(T_SLUG, template.slug())
                    .set(T_PAGE_KEY, template.pageKey())
                    .set(T_NAME, template.name())
                    .set(T_STATE, template.state())
                    .set(T_HEAD, template.headRevision())
                    .set(T_PUBLISHED, template.publishedRevision())
                    .set(T_VERSION, template.version())
                    .set(T_CREATED, utc(template.createdAt()))
                    .set(T_UPDATED, utc(template.updatedAt()))
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            if (conflictsOn(ex, UK_PAGE_SLUG)) {
                // 同校 slug 已存在：业务级"已占用"语义
                return false;
            }
            throw ErrorCode.CONFLICT.of("页面模板 id 冲突: " + conflictKey(ex));
        }
        return true;
    }

    @Override
    public boolean updateTemplate(PageModel.Template template, long expectedVersion) {
        Objects.requireNonNull(template, "template");
        requireNextVersion(template.version(), expectedVersion + 1, "PageTemplate", template.id());
        return dsl.update(TEMPLATE)
                .set(T_NAME, template.name())
                .set(T_PAGE_KEY, template.pageKey())
                .set(T_STATE, template.state())
                .set(T_HEAD, template.headRevision())
                .set(T_PUBLISHED, template.publishedRevision())
                .set(T_VERSION, template.version())
                .set(T_UPDATED, utc(template.updatedAt()))
                .where(T_ID.eq(bytes(template.id())))
                .and(T_TENANT.eq(template.tenantId()))
                .and(T_VERSION.eq(expectedVersion))
                .execute() == 1;
    }

    // ------------------------------------------------------------ revision（append-only）

    @Override
    public boolean appendRevision(PageModel.Revision revision) {
        Objects.requireNonNull(revision, "revision");
        try {
            dsl.insertInto(REVISION)
                    .set(R_ID, bytes(revision.id()))
                    .set(R_TENANT, revision.tenantId())
                    .set(R_TEMPLATE, bytes(revision.templateId()))
                    .set(R_REVISION, revision.revision())
                    .set(R_SCHEMA, cipher.encrypt(revision.schema(), revisionAad(revision)))
                    .set(R_CHECKSUM, revision.schemaChecksum())
                    .set(R_CREATED_BY, bytes(revision.createdBy()))
                    .set(R_CREATED_AT, utc(revision.createdAt()))
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            if (conflictsOn(ex, UK_PAGE_REVISION)) {
                // 同一修订号已存在：append-only 语义下就是"不可覆写"
                return false;
            }
            throw ErrorCode.CONFLICT.of("页面修订 id 冲突: " + conflictKey(ex));
        }
        return true;
    }

    @Override
    public Optional<PageModel.Revision> revision(PublicId templateId, int revision) {
        return dsl.select(REVISION_COLUMNS)
                .from(REVISION)
                .where(R_TEMPLATE.eq(bytes(templateId)))
                .and(R_REVISION.eq(revision))
                .limit(1)
                .fetch(this::mapRevision)
                .stream()
                .findFirst();
    }

    @Override
    public List<PageModel.Revision> revisions(PublicId templateId, int limit) {
        return dsl.select(REVISION_COLUMNS)
                .from(REVISION)
                .where(R_TEMPLATE.eq(bytes(templateId)))
                .orderBy(R_REVISION.desc())
                .limit(limit)
                .fetch(this::mapRevision);
    }

    @Override
    public List<PageModel.RevisionSummary> revisionSummaries(PublicId templateId, int limit) {
        return dsl.select(R_REVISION, R_CREATED_BY, R_CREATED_AT)
                .from(REVISION)
                .where(R_TEMPLATE.eq(bytes(templateId)))
                .orderBy(R_REVISION.desc())
                .limit(limit)
                .fetch(row -> new PageModel.RevisionSummary(
                        requireColumn(row.get(R_REVISION), "revision", "PageRevision", null),
                        requireColumn(id(row.get(R_CREATED_BY)), "created_by", "PageRevision", null),
                        requireInstant(row.get(R_CREATED_AT), "created_at", "PageRevision", null)));
    }

    // ------------------------------------------------------------ release

    @Override
    public boolean appendRelease(PageModel.Release release) {
        // 注意：不能用 duplicate-key 消息文本区分守卫冲突与主键复用——MySQL 8 会把
        // Duplicate entry 消息里的索引名截断（uk_page_release_active 只剩 'page_release），
        // 与主键冲突消息无法区分。改为按库状态判别：冲突后查同模板 active 行，
        // 有则归档自愈并重试，无则必为主键复用（调用方 bug）。
        try {
            insertReleaseRow(release);
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            int archived = dsl.update(RELEASE)
                    .set(P_STATE, PageModel.Release.ROLLED_BACK)
                    .set(P_FAILURE, PlatformValues.truncate("archived: orphan active release (auto-heal)", 1024))
                    .where(P_TEMPLATE.eq(bytes(release.templateId())))
                    .and(P_TENANT.eq(release.tenantId()))
                    .and(P_STATE.in(PageModel.Release.PENDING, PageModel.Release.RENDERING))
                    .execute();
            if (archived > 0) {
                try {
                    insertReleaseRow(release);
                    return true;
                } catch (RuntimeException retryEx) {
                    if (!isDuplicateKey(retryEx)) {
                        throw retryEx;
                    }
                }
            }
            throw ErrorCode.CONFLICT.of("发布记录写入冲突（同模板存在进行中的发布单且无法归档，或发布 id 被复用）: "
                    + conflictKey(ex));
        }
        return true;
    }

    private void insertReleaseRow(PageModel.Release release) {
        dsl.insertInto(RELEASE)
                .set(P_ID, bytes(release.id()))
                .set(P_TENANT, release.tenantId())
                .set(P_TEMPLATE, bytes(release.templateId()))
                .set(P_REVISION, release.revision())
                .set(P_STATE, release.state())
                .set(P_PUBLISHED_BY, bytes(release.publishedBy()))
                .set(P_PUBLISHED_AT, utc(release.publishedAt()))
                .set(P_FAILURE, PlatformValues.truncate(release.failureReason(), 1024))
                .set(P_ROLLBACK_OF, bytes(release.rollbackOf()))
                .execute();
    }

    @Override
    public Optional<PageModel.Release> release(PublicId releaseId) {
        return dsl.select(RELEASE_COLUMNS)
                .from(RELEASE)
                .where(P_ID.eq(bytes(releaseId)))
                .limit(1)
                .fetch(this::mapRelease)
                .stream()
                .findFirst();
    }

    @Override
    public boolean updateRelease(PageModel.Release release, String expectedState) {
        Objects.requireNonNull(release, "release");
        Objects.requireNonNull(expectedState, "expectedState");
        // page_release 无 version 列：CAS 落在期望态上；revision 列绝不进入 SET
        return dsl.update(RELEASE)
                .set(P_STATE, release.state())
                .set(P_PUBLISHED_AT, utc(release.publishedAt()))
                .set(P_FAILURE, PlatformValues.truncate(release.failureReason(), 1024))
                .where(P_ID.eq(bytes(release.id())))
                .and(P_TENANT.eq(release.tenantId()))
                .and(P_STATE.eq(expectedState))
                .execute() == 1;
    }

    @Override
    public Optional<PageModel.Release> publishedRelease(PublicId templateId) {
        return dsl.select(RELEASE_COLUMNS)
                .from(RELEASE)
                .where(P_TEMPLATE.eq(bytes(templateId)))
                .and(P_STATE.eq(PageModel.Release.PUBLISHED))
                .orderBy(P_PUBLISHED_AT.desc())
                .limit(1)
                .fetch(this::mapRelease)
                .stream()
                .findFirst();
    }

    @Override
    public List<PageModel.Release> releaseHistory(PublicId templateId, int limit) {
        return dsl.select(RELEASE_COLUMNS)
                .from(RELEASE)
                .where(P_TEMPLATE.eq(bytes(templateId)))
                .orderBy(P_PUBLISHED_AT.desc(), P_ID.desc())
                .limit(limit)
                .fetch(this::mapRelease);
    }

    @Override
    public boolean repointPublished(PageModel.Release newRelease, PublicId supersededReleaseId,
                                    long expectedTemplateVersion) {
        Objects.requireNonNull(newRelease, "newRelease");
        // newRelease 已由 publish()/rollback() 通过 appendRelease 插入（PENDING），并由
        // markResult 通过 updateRelease 推进到 PUBLISHED——此处只做指针 CAS 与旧版取代，
        // 不重复 INSERT（同一主键重复插入会导致所有发布永久失败——存量缺陷，E2E 实触后修复）。
        // 1) 模板指针版本 CAS：0 行 = 模板被并发修改，本次发布不得生效
        int repointed = dsl.update(TEMPLATE)
                .set(T_PUBLISHED, newRelease.revision())
                .set(T_STATE, PageModel.Template.PUBLISHED)
                .set(T_VERSION, expectedTemplateVersion + 1)
                .where(T_ID.eq(bytes(newRelease.templateId())))
                .and(T_TENANT.eq(newRelease.tenantId()))
                .and(T_VERSION.eq(expectedTemplateVersion))
                .execute();
        if (repointed != 1) {
            return false;
        }
        // 2) 被取代的 release 标记 ROLLED_BACK（只改状态列，revision 不可改）。
        //    首次发布没有被取代者（null），跳过此步——修正前 requireNonNull 使
        //    "全新页面第一次发布"必然 500（存量缺陷，E2E 首次触发后修复）。
        if (supersededReleaseId == null) {
            return true;
        }
        return dsl.update(RELEASE)
                .set(P_STATE, PageModel.Release.ROLLED_BACK)
                .where(P_ID.eq(bytes(supersededReleaseId)))
                .and(P_STATE.eq(PageModel.Release.PUBLISHED))
                .execute() == 1;
    }

    // ------------------------------------------------------------ row mapping

    private PageModel.Template mapTemplate(Record row) {
        PublicId templateId = requireColumn(id(row.get(T_ID)), "id", "PageTemplate", null);
        return new PageModel.Template(templateId,
                requireColumn(row.get(T_TENANT), "tenant_id", "PageTemplate", templateId),
                requireColumn(row.get(T_SLUG), "slug", "PageTemplate", templateId),
                requireColumn(row.get(T_PAGE_KEY), "page_key", "PageTemplate", templateId),
                requireColumn(row.get(T_NAME), "name", "PageTemplate", templateId),
                requireColumn(row.get(T_STATE), "state", "PageTemplate", templateId),
                requireColumn(row.get(T_HEAD), "head_revision", "PageTemplate", templateId),
                row.get(T_PUBLISHED),
                requireColumn(row.get(T_VERSION), "version", "PageTemplate", templateId),
                requireInstant(row.get(T_CREATED), "created_at", "PageTemplate", templateId),
                requireInstant(row.get(T_UPDATED), "updated_at", "PageTemplate", templateId));
    }

    private PageModel.Revision mapRevision(Record row) {
        PublicId revisionId = requireColumn(id(row.get(R_ID)), "id", "PageRevision", null);
        PublicId templateId = requireColumn(id(row.get(R_TEMPLATE)), "template_id", "PageRevision", revisionId);
        byte[] schema = requireColumn(row.get(R_SCHEMA), "schema_ciphertext", "PageRevision", revisionId);
        String plain = new String(cipher.decrypt(schema, revisionAad(templateId, row.get(R_REVISION))),
                StandardCharsets.UTF_8);
        String checksum = requireColumn(row.get(R_CHECKSUM), "schema_checksum", "PageRevision", revisionId);
        if (!checksum.equalsIgnoreCase(sha256Hex(plain))) {
            // append-only 事实被就地改写：校验和立即暴露，绝不能把被篡改的 schema 当历史用
            throw ErrorCode.INTERNAL_ERROR.of("页面修订 " + templateId.value() + "#" + row.get(R_REVISION)
                    + " 的 schema 校验和不一致，疑似被改写");
        }
        return new PageModel.Revision(revisionId,
                requireColumn(row.get(R_TENANT), "tenant_id", "PageRevision", revisionId),
                templateId,
                requireColumn(row.get(R_REVISION), "revision", "PageRevision", revisionId),
                plain,
                checksum,
                requireColumn(id(row.get(R_CREATED_BY)), "created_by", "PageRevision", revisionId),
                requireInstant(row.get(R_CREATED_AT), "created_at", "PageRevision", revisionId));
    }

    private PageModel.Release mapRelease(Record row) {
        PublicId releaseId = requireColumn(id(row.get(P_ID)), "id", "PageRelease", null);
        return new PageModel.Release(releaseId,
                requireColumn(row.get(P_TENANT), "tenant_id", "PageRelease", releaseId),
                requireColumn(id(row.get(P_TEMPLATE)), "template_id", "PageRelease", releaseId),
                requireColumn(row.get(P_REVISION), "revision", "PageRelease", releaseId),
                requireColumn(row.get(P_STATE), "state", "PageRelease", releaseId),
                requireColumn(id(row.get(P_PUBLISHED_BY)), "published_by", "PageRelease", releaseId),
                instant(row.get(P_PUBLISHED_AT)),
                row.get(P_FAILURE),
                id(row.get(P_ROLLBACK_OF)));
    }

    private static String revisionAad(PageModel.Revision revision) {
        return revisionAad(revision.templateId(), revision.revision());
    }

    private static String revisionAad(PublicId templateId, int revision) {
        return "page_revision:" + templateId.value() + ":" + revision;
    }

    static String sha256Hex(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            StringBuilder hex = new StringBuilder(64);
            for (byte b : digest.digest(text.getBytes(StandardCharsets.UTF_8))) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("JVM 缺少 SHA-256", ex);
        }
    }
}
