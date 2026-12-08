package com.feige.v2.platform.operation;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * 页面模板三件套：{@code page_template / page_revision / page_release}（V7）。
 *
 * <p>{@link Revision} 不可变（{@code append_only=1}），{@link Release} 每次发布新增一行，
 * 回滚 = 指向旧 revision 的新 release（{@code rollbackOf} 指向被回退掉的那次发布），
 * 历史永不被覆写。
 */
public final class PageModel {

    private PageModel() {
    }

    public record PublishedSchema(PublicId templateId, String slug, String pageKey, String name, int revision,
                                  String schema) { }

    /**
     * {@code page_template}：{@code pageKey} 是逻辑页（同一页面多方案的共同标识），
     * {@code slug} 是该方案的存储标识；{@code head_revision} 是最新草稿修订号，
     * {@code publishedRevision} 是线上修订号。
     */
    public record Template(
            PublicId id,
            long tenantId,
            String slug,
            String pageKey,
            String name,
            String state,
            int headRevision,
            Integer publishedRevision,
            long version,
            Instant createdAt,
            Instant updatedAt) {

        public static final String DRAFT = "DRAFT";
        public static final String PUBLISHED = "PUBLISHED";
        public static final String ARCHIVED = "ARCHIVED";

        public Template {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(slug, "slug");
            Objects.requireNonNull(pageKey, "pageKey");
            if (headRevision < 0) {
                throw new IllegalArgumentException("head_revision 不能为负");
            }
        }

        public static Template create(PublicId id, long tenantId, String slug, String name, Instant now) {
            return create(id, tenantId, slug, slug, name, now);
        }

        public static Template create(PublicId id, long tenantId, String slug, String pageKey, String name,
                                      Instant now) {
            return new Template(id, tenantId, slug, pageKey, name, DRAFT, 0, null, 1L, now, now);
        }

        public Template withHeadRevision(int next, Instant updatedAt) {
            if (next != headRevision + 1) {
                throw new IllegalArgumentException("修订号必须线性递增: 当前 " + headRevision + "，请求 " + next);
            }
            return new Template(id, tenantId, slug, pageKey, name, state, next, publishedRevision, version + 1,
                    createdAt, updatedAt);
        }

        public Template withPublishedRevision(int revision, Instant updatedAt) {
            return new Template(id, tenantId, slug, pageKey, name, PUBLISHED, headRevision, revision, version + 1,
                    createdAt, updatedAt);
        }

        /**
         * 下线：模板转 ARCHIVED。只能从 PUBLISHED（有线上版本）出发——DRAFT 模板没有"在线"可下。
         * ARCHIVED 表示“当前不对外提供”，不是不可逆终态：发布历史 revision 仍可把模板重新置回
         * PUBLISHED（管理端发布按钮对归档行同样可用）；真正不可逆的是删除模板/修订，本模型不提供。
         */
        public Template archived(Instant updatedAt) {
            if (!PUBLISHED.equals(state)) {
                throw new IllegalArgumentException("只有 PUBLISHED 模板可以下线，当前 " + state);
            }
            return new Template(id, tenantId, slug, pageKey, name, ARCHIVED, headRevision, publishedRevision,
                    version + 1, createdAt, updatedAt);
        }
    }

    /**
     * {@code page_revision}：append-only。
     *
     * <p>{@code schemaChecksum} 是 {@code schema} 的 SHA-256，落库与回读时比对，
     * 一旦 revisions 被就地改写（违反不可变约束）就能在 verify 时暴露。
     */
    public record Revision(
            PublicId id,
            long tenantId,
            PublicId templateId,
            int revision,
            String schema,
            String schemaChecksum,
            PublicId createdBy,
            Instant createdAt) {

        public Revision {
            Objects.requireNonNull(templateId, "templateId");
            Objects.requireNonNull(schema, "schema");
            Objects.requireNonNull(schemaChecksum, "schemaChecksum");
            if (revision < 1) {
                throw new IllegalArgumentException("revision 从 1 开始");
            }
        }
    }

    /** 修订线元数据（不含 schema 大字段）：修订列表视图用，避免为列表解密全部密文。 */
    public record RevisionSummary(int revision, PublicId createdBy, Instant createdAt) {
    }

    /** 同页多方案归档结果：发布新方案时被收起的兄弟方案及其线上 release（供 outbox 回收）。 */
    public record ArchivedSibling(PublicId templateId, PublicId releaseId, int revision) {
        public ArchivedSibling {
            Objects.requireNonNull(templateId, "templateId");
            Objects.requireNonNull(releaseId, "releaseId");
            if (revision < 1) {
                throw new IllegalArgumentException("revision 从 1 开始");
            }
        }
    }

    /** {@code page_release}：一次发布或一次回滚的执行记录。 */
    public record Release(
            PublicId id,
            long tenantId,
            PublicId templateId,
            int revision,
            String state,
            PublicId publishedBy,
            Instant publishedAt,
            String failureReason,
            PublicId rollbackOf) {

        public static final String PENDING = "PENDING";
        public static final String RENDERING = "RENDERING";
        public static final String PUBLISHED = "PUBLISHED";
        public static final String FAILED = "FAILED";
        public static final String ROLLED_BACK = "ROLLED_BACK";

        public Release {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(templateId, "templateId");
            Objects.requireNonNull(state, "state");
            if (revision < 1) {
                throw new IllegalArgumentException("revision 从 1 开始");
            }
        }

        public static Release pending(PublicId id, long tenantId, PublicId templateId, int revision,
                                      PublicId publishedBy) {
            return new Release(id, tenantId, templateId, revision, PENDING, publishedBy, null, null, null);
        }

        public static Release rollbackRelease(PublicId id, long tenantId, PublicId templateId, int revision,
                                              PublicId publishedBy, PublicId supersededReleaseId) {
            return new Release(id, tenantId, templateId, revision, RENDERING, publishedBy, null, null,
                    Objects.requireNonNull(supersededReleaseId, "supersededReleaseId"));
        }

        public Release published(Instant at) {
            return new Release(id, tenantId, templateId, revision, PUBLISHED, publishedBy, at, null, rollbackOf);
        }

        public Release failed(String reason) {
            return new Release(id, tenantId, templateId, revision, FAILED, publishedBy, publishedAt, reason,
                    rollbackOf);
        }

        public Release rolledBack() {
            return new Release(id, tenantId, templateId, revision, ROLLED_BACK, publishedBy, publishedAt,
                    failureReason, rollbackOf);
        }

        public boolean isRollback() {
            return rollbackOf != null;
        }

        public boolean published() {
            return PUBLISHED.equals(state);
        }
    }
}
