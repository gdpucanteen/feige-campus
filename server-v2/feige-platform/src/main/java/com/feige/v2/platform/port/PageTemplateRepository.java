package com.feige.v2.platform.port;

import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.PageModel;

/**
 * 页面模板端口：对应 {@code page_template / page_revision / page_release} 三张表（V7）。
 *
 * <p>不可变约束由本端口的形状保证：
 * <ul>
 *   <li>{@code page_revision} 在 schema_catalog 里登记为 append-only，
 *       因此这里只有 {@link #appendRevision}，**没有** updateRevision —— 修订内容无法原地修改；</li>
 *   <li>{@code UNIQUE KEY uk_page_revision (template_id, revision)} 使重复提交同一修订返回 false；</li>
 *   <li>{@code page_release} 每次发布/回滚新增一行；{@link #repointPublished} 只允许
 *       "新增 release + 移动模板指针 + 把被取代的 release 标为 ROLLED_BACK"，
 *       禁止 UPDATE 历史 release 的 revision 列。</li>
 * </ul>
 */
public interface PageTemplateRepository {

    Optional<PageModel.Template> template(PublicId templateId);

    Optional<PageModel.Template> findBySlug(long tenantId, String slug);

    /**
     * 同一逻辑页当前应用的方案：{@code page_key} 相同、{@code state=PUBLISHED} 且已有线上修订。
     *
     * <p>一份方案发布成功时会把同 page_key 的其它方案归档，因此正常情况下最多命中一行；
     * 查询按 {@code updated_at} 倒序取第一行，用"最近应用"兜住历史数据里可能残留的多行。
     */
    Optional<PageModel.Template> findAppliedByPageKey(long tenantId, String pageKey);

    /** Bounded slug-ordered scan of current published revisions in one authorized tenant. */
    List<PageModel.PublishedSchema> publishedSchemas(long tenantId, String afterSlug, int limit);

    /**
     * 把同逻辑页的其它已发布方案置为未应用：它们的 PUBLISHED release 标 ROLLED_BACK，
     * 模板 state 转 ARCHIVED（published_revision 保留为历史事实，重新发布仍可回到 PUBLISHED）。
     *
     * @return 被归档的兄弟方案（含其线上 release），调用方据此投递回收事件
     */
    List<PageModel.ArchivedSibling> archivePublishedSiblings(long tenantId, String pageKey, PublicId exceptTemplateId,
                                                             java.time.Instant at);

    boolean insertTemplate(PageModel.Template template);

    /** CAS 更新模板头（head_revision / published_revision / state）。 */
    boolean updateTemplate(PageModel.Template template, long expectedVersion);

    /** 追加修订：{@code revision} 必须等于 {@code head_revision + 1}；已存在返回 false。 */
    boolean appendRevision(PageModel.Revision revision);

    Optional<PageModel.Revision> revision(PublicId templateId, int revision);

    List<PageModel.Revision> revisions(PublicId templateId, int limit);

    /** 修订线元数据（不含 schema 解密），最新在前。 */
    List<PageModel.RevisionSummary> revisionSummaries(PublicId templateId, int limit);

    boolean appendRelease(PageModel.Release release);

    Optional<PageModel.Release> release(PublicId releaseId);

    /**
     * 状态迁移。
     *
     * <p>{@code page_release} 没有 version 列，因此实现必须是
     * {@code UPDATE page_release SET state=? WHERE id=? AND state=?（期望态）}，
     * 并把 revision 列排除在可更新集合之外（发布记录指向的版本不可改）。
     *
     * @return false 表示当前状态不是 {@code expectedState}
     */
    boolean updateRelease(PageModel.Release release, String expectedState);

    /** 当前线上 release（state=PUBLISHED 中 published_at 最新的一条）。 */
    Optional<PageModel.Release> publishedRelease(PublicId templateId);

    List<PageModel.Release> releaseHistory(PublicId templateId, int limit);

    /** 管理端发布看板：本租户最近 N 条发布/回滚单（不跨校）。 */
    List<PageModel.Release> releaseHistoryForTenant(long tenantId, int limit);

    /**
     * 把线上指向某个 revision：新增 release 行 + 更新模板 {@code published_revision} +
     * 将被取代的 release 标为 ROLLED_BACK。
     *
     * <p>历史 release 行只改状态列，不改 {@code revision} 列，回滚因此永远可追溯。
     */
    boolean repointPublished(PageModel.Release newRelease, PublicId supersededReleaseId, long expectedTemplateVersion);

    /**
     * 修订保留策略（P2-3）：每模板只保留最新 {@code keepLatestPerTemplate} 版，
     * 且只删 {@code created_at < olderThan} 的；**被任何 page_release 引用的修订永不删**——
     * 回滚与审计都按 {@code (template_id, revision)} 找行，删掉引用版本等于毁掉回滚历史。
     *
     * <p>删除是 append-only 表的唯一例外：口径写在迁移 V190 的 catalog retention_days=180 与
     * {@code docs/operations}；实现只删"既超出近期窗口、又超出时间窗、又没被引用"的三重交集。
     *
     * @return 实际删除行数；0 也正常（没有可回收项）
     */
    int purgeRevisions(int keepLatestPerTemplate, java.time.Instant olderThan);
}
