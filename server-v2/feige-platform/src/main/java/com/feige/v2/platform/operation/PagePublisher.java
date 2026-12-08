package com.feige.v2.platform.operation;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.lowcode.LowcodeSchemaPrecheck;
import com.feige.v2.platform.port.DomainEventPublisher;
import com.feige.v2.platform.port.PageTemplateRepository;

/**
 * 页面发布器：revision 不可变 + release 走 Outbox + 回滚指向旧 revision。
 *
 * <p>三条规则（附录B Task 11 "运营配置、公告、广告、动态页面和模板发布全部使用版本和发布 Outbox"）：
 * <ol>
 *   <li><b>revision 不可变</b>：只能 {@link #submitRevision} 追加，任何"就地改已发布 schema"的入口都不存在；
 *       回读时用 {@code schema_checksum} 比对，被篡改立即暴露。</li>
 *   <li><b>发布即激活（v1，runtime-pull 模型）</b>：预检通过后发布用例内同步把 release
 *       推进到 {@code PUBLISHED} 并移动模板指针——"渲染"对拉取式页面就是本地校验，
 *       不存在需要离线生成的静态产物。outbox 事件仍照常投递，供未来的异步消费者
 *       （索引/观测/静态化）使用；{@link #markResult} 保留为公开回调以兼容该演进。
 *       同一页面同时最多一个进行中发布单，由 {@code uk_page_release_active} 唯一键
 *       在仓储层强制（重复发布 → 409）。</li>
 *   <li><b>上线闸门</b>：发布与回滚共用 {@link #requirePublishable}——修订校验和必须能重放
 *       （被改写即拒），声明 {@code schemaVersion} 的内容必须完整通过红线预检。
 *       判据落在服务层而非只落在控制器：调用方换谁都绕不过。</li>
 *   <li><b>回滚 = 新增一条指向旧 revision 的 release</b>，把被取代的 release 标为
 *       {@code ROLLED_BACK}，历史行不覆写。</li>
 * </ol>
 *
 * <p><b>设计边界（v1 有意不做）</b>：审批流与灰度百分比发布未实现——发布即 100% 生效，
 * 失误恢复依赖 {@link #rollback}（秒级、不覆写历史）。理由：当前租户内不存在"审批人"角色
 * 与灰度分流的运行时载体，硬做一个只有自己能点的审批按钮等于假闭环。<b>这两项不是"没做完"，
 * 而是缺前置件，补齐顺序如下</b>：
 * <ol>
 *   <li><b>审批流</b>：先要有租户内的审批人角色与"提交人 ≠ 审批人"的互斥规则
 *       （当前角色体系见 {@code com.feige.v2.identity.application.AdminPermissionCatalog}），
 *       再谈发布单的待审状态机。</li>
 *   <li><b>灰度</b>：先要有页面级的分流运行时载体（按租户/用户/百分比选 revision 的读路径），
 *       当前读取是"模板指针指到哪个 revision 就渲染哪个"，没有第二条读路径可供分流。</li>
 * </ol>
 * 在这两项前置件落地前，{@code PUBLISH} + {@code ROLLBACK} + {@code OFFLINE} 三件套已构成
 * 可运营的最小闭环：能拦住脏内容上线（{@link #requirePublishable}）、能秒级回退、能紧急下线。
 */
public final class PagePublisher {

    private final PageTemplateRepository pages;
    private final DomainEventPublisher events;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;
    private final java.util.function.Predicate<String> readableAgreement;

    public PagePublisher(PageTemplateRepository pages, DomainEventPublisher events, TimeProvider time) {
        this(pages, events, time, UnitOfWork.passthrough());
    }

    public PagePublisher(PageTemplateRepository pages, DomainEventPublisher events, TimeProvider time,
                         UnitOfWork unitOfWork) {
        this(pages, events, time, unitOfWork, key -> false);
    }

    public PagePublisher(PageTemplateRepository pages, DomainEventPublisher events, TimeProvider time,
                         UnitOfWork unitOfWork, java.util.function.Predicate<String> readableAgreement) {
        this.pages = Objects.requireNonNull(pages, "pages");
        this.events = Objects.requireNonNull(events, "events");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.readableAgreement = Objects.requireNonNull(readableAgreement, "readableAgreement");
    }

    /** 追加一个不可变修订并把模板头前移（CAS）。 */
    public PageModel.Revision submitRevision(ActiveTenant tenant, PublicId templateId, String schema,
                                             long expectedTemplateVersion) {
        return unitOfWork.inTransaction(() -> submitRevisionInternal(tenant, templateId, schema, expectedTemplateVersion));
    }

    private PageModel.Revision submitRevisionInternal(ActiveTenant tenant, PublicId templateId, String schema,
                                             long expectedTemplateVersion) {
        Objects.requireNonNull(tenant, "tenant");
        validateSchema(schema);
        PageModel.Template template = loadTemplate(tenant, templateId);
        require(template.version() == expectedTemplateVersion, ErrorCode.OPTIMISTIC_LOCK_CONFLICT,
                "模板已被并发修改，请重读（当前版本 " + template.version() + "）");
        int next = template.headRevision() + 1;
        PageModel.Revision revision = new PageModel.Revision(PublicId.random(), template.tenantId(), templateId,
                next, schema, checksum(schema), tenant.actorId(), time.now());
        if (!pages.appendRevision(revision)) {
            throw ErrorCode.CONFLICT.of("修订 " + next + " 已存在，不可覆写");
        }
        if (!pages.updateTemplate(template.withHeadRevision(next, time.now()), template.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("模板头推进失败，请重试");
        }
        return revision;
    }

    // ------------------------------------------------------------------ 草稿用例（REST /admin/pages/drafts）

    /**
     * 草稿快照：模板头（{@code version} 是乐观锁、{@code headRevision} 是最新草稿修订号）
     * 与当前 head 修订（{@code revision} 在"还没有任何草稿"时为 null）。
     */
    public record DraftSnapshot(PageModel.Template template, PageModel.Revision revision) {
    }

    /**
     * 新建页面草稿：slug 同校唯一（冲突 409），模板与第 1 个修订一并落库（{@code revision=1}）。
     *
     * <p>两步写没有工作单元包裹（与 {@link #publish} 同一装配形态），中间失败的窗口由
     * 两条唯一键兜住：slug 冲突让重试拿到 409 而不是半个页面；{@code (template_id, revision)}
     * 冲突让"模板已建、修订没落"的重试在 {@link #submitRevision} 处显式冲突——
     * 修订号 append-only，不存在把半成品悄悄补完的路径。
     */
    public DraftSnapshot createDraft(ActiveTenant tenant, String slug, String name, String schema) {
        return createDraft(tenant, slug, slug, name, schema);
    }

    /**
     * 新建一套方案：{@code pageKey} 是逻辑页 key（同页多方案共用），{@code slug} 是本方案存储标识。
     * 存量调用方走上面的三参重载，自动 {@code pageKey = slug}，行为与 V174 之前完全一致。
     */
    public DraftSnapshot createDraft(ActiveTenant tenant, String slug, String pageKey, String name, String schema) {
        return unitOfWork.inTransaction(() -> createDraftInternal(tenant, slug, pageKey, name, schema));
    }

    private DraftSnapshot createDraftInternal(ActiveTenant tenant, String slug, String pageKey, String name,
                                              String schema) {
        Objects.requireNonNull(tenant, "tenant");
        validateSchema(schema);
        require(slug != null && !slug.isBlank(), ErrorCode.VALIDATION_FAILED, "页面 slug 不能为空");
        require(pageKey != null && !pageKey.isBlank(), ErrorCode.VALIDATION_FAILED, "页面 pageKey 不能为空");
        if (pages.findBySlug(tenant.tenantId(), slug).isPresent()) {
            throw ErrorCode.CONFLICT.of("页面 slug 已存在: " + slug);
        }
        PageModel.Template template = PageModel.Template.create(PublicId.random(), tenant.tenantId(), slug, pageKey,
                name == null || name.isBlank() ? slug : name, time.now());
        if (!pages.insertTemplate(template)) {
            // 预检与插入之间的并发创建：唯一键兜底，语义与预检相同。
            throw ErrorCode.CONFLICT.of("页面 slug 已存在: " + slug);
        }
        PageModel.Revision revision = submitRevisionInternal(tenant, template.id(), schema, template.version());
        return new DraftSnapshot(pages.template(template.id()).orElse(template), revision);
    }

    /**
     * 追加草稿修订（{@code headRevision + 1}，线性递增由 {@link PageModel.Template#withHeadRevision}
     * 与 append-only 的 {@code page_revision} 共同保证）：{@code expectedVersion} 是模板头乐观锁，
     * 不一致 409 提示重读。修订号即发布动作（{@code POST /admin/pages} 的 PUBLISH）
     * {@code targetVersion} 的合法取值——草稿与发布因此共享同一条版本线。
     */
    public DraftSnapshot appendDraft(ActiveTenant tenant, PublicId pageId, String schema, long expectedVersion) {
        PageModel.Revision revision = submitRevision(tenant, pageId, schema, expectedVersion);
        PageModel.Template template = pages.template(pageId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("页面模板不存在: " + pageId));
        return new DraftSnapshot(template, revision);
    }

    /**
     * 当前 head 草稿。没有任何修订（{@code headRevision=0}，本发布器没有这样的写入路径，
     * 但历史数据可能存在）按"无草稿"404——GET 的语义是"取草稿"，不是"取模板元数据"。
     */
    public DraftSnapshot headDraft(ActiveTenant tenant, PublicId pageId) {
        PageModel.Template template = loadTemplate(tenant, pageId);
        if (template.headRevision() < 1) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("页面 " + pageId.value() + " 还没有草稿修订");
        }
        PageModel.Revision head = pages.revision(pageId, template.headRevision())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("页面 " + pageId.value() + " 的 head 修订 "
                        + template.headRevision() + " 不存在（修订被外部改写？）"));
        return new DraftSnapshot(template, head);
    }

    /**
     * 发布指定修订：先落 PENDING release，再投递 outbox 事件。
     *
     * @return PENDING 状态的 release（终态由渲染 worker 回填）
     */
    /**
     * 发布指定修订：红线预检（控制器层）通过后，落 release 并<b>同步激活</b>（PUBLISHED + 指针移动），
     * outbox 事件照常投递供异步消费者使用。
     *
     * @return PUBLISHED 状态的 release（失败原因记录见 {@link #markResult}，v1 仅同步路径）
     */
    public PageModel.Release publish(ActiveTenant tenant, PublicId templateId, int revision,
                                     long expectedTemplateVersion) {
        return unitOfWork.inTransaction(() -> publishInternal(tenant, templateId, revision, expectedTemplateVersion));
    }

    private PageModel.Release publishInternal(ActiveTenant tenant, PublicId templateId, int revision,
                                     long expectedTemplateVersion) {
        Objects.requireNonNull(tenant, "tenant");
        PageModel.Template template = loadTemplate(tenant, templateId);
        require(template.version() == expectedTemplateVersion, ErrorCode.OPTIMISTIC_LOCK_CONFLICT,
                "模板已被并发修改，请重读");
        PageModel.Revision target = pages.revision(templateId, revision)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("模板 " + templateId + " 不存在修订 " + revision));
        require(revision <= template.headRevision(), ErrorCode.CONTENT_STATE_TRANSITION_DENIED,
                "只能发布已提交的修订");
        requirePublishable(target);
        PageModel.Release release = PageModel.Release.pending(PublicId.random(), template.tenantId(), templateId,
                revision, tenant.actorId());
        if (!pages.appendRelease(release)) {
            throw ErrorCode.CONFLICT.of("该页面已有进行中的发布单（PENDING/RENDERING），请等待其终态后再发布");
        }
        events.publish(DomainEventEnvelope.of(EventKind.PAGE_RELEASE_REQUESTED, PublicId.random().value(),
                templateId.value(), template.tenantId(), time.now(), null,
                new PageReleaseRequested(release.id().value(), templateId.value(), revision,
                        target.schemaChecksum(), false)));
        return activate(release);
    }

    /** v1 激活语义：runtime-pull 模型下发布即生效——同步推进终态并移动指针。 */
    private PageModel.Release activate(PageModel.Release release) {
        return markResultInternal(release.id(), true, null);
    }

    /**
     * 上线闸门：一条修订要被放到线上，必须同时过完整性校验与红线预检。
     *
     * <ol>
     *   <li><b>完整性</b>：{@code schema} 现文本必须能重放出落库时的 {@code schemaChecksum}。
     *       被就地改写（或存储层损坏）的修订直接拒绝——回滚路径早有这道判据，发布路径原先漏了，
     *       等于允许把坏内容推到线上。</li>
     *   <li><b>红线预检</b>：声明 {@code schemaVersion} 的内容必须完整通过
     *       {@link LowcodeSchemaPrecheck#requireV3Safe(String)}。判据放在服务层而不是只放在控制器：
     *       任何调用方（控制器、未来 worker、迁移脚本）都不能绕过；今天刚收紧的红线
     *       （如交易关键组件禁止 {@code visibleWhen}）也才对"新建以前的历史修订"生效——
     *       否则老草稿能带着已废弃的写法直接上线。</li>
     * </ol>
     */
    private void requirePublishable(PageModel.Revision revision) {
        if (!checksum(revision.schema()).equalsIgnoreCase(revision.schemaChecksum())) {
            throw ErrorCode.CONFLICT.of("修订 " + revision.revision() + " 校验和不一致，疑似被改写，拒绝上线");
        }
        if (LowcodeSchemaPrecheck.declaresSchemaVersion(revision.schema())) {
            LowcodeSchemaPrecheck.requireV3Safe(revision.schema());
            for (String key : LowcodeSchemaPrecheck.linkedAgreementKeys(revision.schema())) {
                require(readableAgreement.test(key), ErrorCode.VALIDATION_FAILED,
                        "规则文章 " + key + " 尚未发布或不可公开阅读");
            }
        }
    }

    /**
     * 回滚到旧 revision：新增一条 release（带 {@code rollback_of}），不覆写任何历史。
     *
     * @param toRevision 必须是已存在且校验和一致的修订
     */
    public PageModel.Release rollback(ActiveTenant tenant, PublicId templateId, int toRevision,
                                      long expectedTemplateVersion) {
        return unitOfWork.inTransaction(() -> rollbackInternal(tenant, templateId, toRevision, expectedTemplateVersion));
    }

    private PageModel.Release rollbackInternal(ActiveTenant tenant, PublicId templateId, int toRevision,
                                      long expectedTemplateVersion) {
        Objects.requireNonNull(tenant, "tenant");
        PageModel.Template template = loadTemplate(tenant, templateId);
        require(template.version() == expectedTemplateVersion, ErrorCode.OPTIMISTIC_LOCK_CONFLICT,
                "模板已被并发修改，请重读");
        if (template.publishedRevision() == null) {
            throw ErrorCode.CONFLICT.of("模板尚无线上版本，无需回滚");
        }
        PageModel.Revision historical = pages.revision(templateId, toRevision)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("要回滚到的修订 " + toRevision + " 不存在"));
        // 与发布共用同一道上线闸门（完整性 + 红线预检）：旧的发布路径可比，回滚路径没有例外——
        // "回退到的版本"同样是上线内容，不能被改写过、也不能带着已收紧的红线上线。
        requirePublishable(historical);
        if (Objects.equals(template.publishedRevision(), toRevision)) {
            throw ErrorCode.CONTENT_STATE_TRANSITION_DENIED.of("线上版本已是修订 " + toRevision + "，无需回滚");
        }
        PageModel.Release current = pages.publishedRelease(templateId).orElse(null);
        if (current == null) {
            throw ErrorCode.CONFLICT.of("模板尚无线上 release，无法回滚");
        }
        PageModel.Release rollback = PageModel.Release.rollbackRelease(PublicId.random(), template.tenantId(),
                templateId, toRevision, tenant.actorId(), current.id());
        if (!pages.updateRelease(current.rolledBack(), PageModel.Release.PUBLISHED)) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("被回退的 release 正被并发修改，请重读");
        }
        if (!pages.appendRelease(rollback)) {
            throw ErrorCode.CONFLICT.of("回滚记录写入失败");
        }
        // 回滚同样走 outbox：事件供异步消费者使用；激活本身同步完成（与发布同一语义）
        events.publish(DomainEventEnvelope.of(EventKind.PAGE_RELEASE_REQUESTED, PublicId.random().value(),
                templateId.value(), template.tenantId(), time.now(), null,
                new PageReleaseRequested(rollback.id().value(), templateId.value(), toRevision,
                        historical.schemaChecksum(), true)));
        return activate(rollback);
    }

    /**
     * 下线页面：线上 release 标记 ROLLED_BACK + 模板转 ARCHIVED，并投递 outbox 事件让渲染 worker
     * 回收静态产物。与发布/回滚同一套纪律：历史 release 行不覆写（只改状态列）、模板头 CAS 推进、
     * 产物回收走事件而不是就地改文件。
     *
     * <p>没有线上版本的模板无"在线"可下，按状态迁移拒绝——那是对着不存在的页面按下线按钮。
     */
    public PageModel.Release offline(ActiveTenant tenant, PublicId templateId, long expectedTemplateVersion) {
        return unitOfWork.inTransaction(() -> offlineInternal(tenant, templateId, expectedTemplateVersion));
    }

    private PageModel.Release offlineInternal(ActiveTenant tenant, PublicId templateId, long expectedTemplateVersion) {
        Objects.requireNonNull(tenant, "tenant");
        PageModel.Template template = loadTemplate(tenant, templateId);
        require(template.version() == expectedTemplateVersion, ErrorCode.OPTIMISTIC_LOCK_CONFLICT,
                "模板已被并发修改，请重读");
        if (!PageModel.Template.PUBLISHED.equals(template.state()) || template.publishedRevision() == null) {
            throw ErrorCode.CONTENT_STATE_TRANSITION_DENIED.of(
                    "模板当前无线上版本（state=" + template.state() + "），无可下线的页面");
        }
        PageModel.Release current = pages.publishedRelease(templateId).orElse(null);
        if (current == null) {
            throw ErrorCode.CONFLICT.of("模板尚无线上 release，无法下线");
        }
        if (!pages.updateRelease(current.rolledBack(), PageModel.Release.PUBLISHED)) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("线上 release 正被并发修改，请重读");
        }
        if (!pages.updateTemplate(template.archived(time.now()), template.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("模板头推进失败，请重试");
        }
        events.publish(DomainEventEnvelope.of(EventKind.PAGE_RELEASE_REQUESTED, PublicId.random().value(),
                templateId.value(), template.tenantId(), time.now(), null,
                new PageReleaseRequested(current.id().value(), templateId.value(), current.revision(),
                        null, false, true)));
        return current.rolledBack();
    }

    /** 激活/失败回调：状态单向迁移 + 成功时取代旧线上版本并移动指针。v1 由发布/回滚用例同步调用；保留公开以兼容未来异步 worker。 */
    public PageModel.Release markResult(PublicId releaseId, boolean success, String failureReason) {
        return unitOfWork.inTransaction(() -> markResultInternal(releaseId, success, failureReason));
    }

    private PageModel.Release markResultInternal(PublicId releaseId, boolean success, String failureReason) {
        PageModel.Release release = pages.release(releaseId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("发布记录不存在: " + releaseId));
        if (!PageModel.Release.PENDING.equals(release.state())
                && !PageModel.Release.RENDERING.equals(release.state())) {
            throw ErrorCode.CONTENT_STATE_TRANSITION_DENIED.of("release 已处于终态 " + release.state());
        }
        PageModel.Release next = success ? release.published(time.now()) : release.failed(failureReason);
        if (!pages.updateRelease(next, release.state())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("release " + releaseId + " 并发变更");
        }
        if (success) {
            PageModel.Template template = pages.template(release.templateId())
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("模板丢失: " + release.templateId()));
            PageModel.Release previous = pages.publishedRelease(release.templateId())
                    .filter(other -> !other.id().equals(release.id()))
                    .orElse(null);
            // 被取代的 release 只改状态列，revision 指针永不改写
            if (previous != null) {
                pages.updateRelease(previous.rolledBack(), PageModel.Release.PUBLISHED);
            }
            // 同逻辑页只能应用一套：先把其它方案的 PUBLISHED release 标 ROLLED_BACK、模板转 ARCHIVED，
            // 再移动本方案指针。顺序不能反：page_template 上有 uk_page_key_applied（同租户同 page_key
            // 只允许一份 PUBLISHED 方案），先置 PUBLISHED 会与兄弟方案撞唯一键、把发布打成 409。
            // 归档不是"悄悄改库"：每个被收起的方案都投一条 offline 事件，渲染 worker 据此回收旧产物。
            List<PageModel.ArchivedSibling> archived = pages.archivePublishedSiblings(
                    template.tenantId(), template.pageKey(), template.id(), time.now());
            for (PageModel.ArchivedSibling sibling : archived) {
                events.publish(DomainEventEnvelope.of(EventKind.PAGE_RELEASE_REQUESTED, PublicId.random().value(),
                        sibling.templateId().value(), template.tenantId(), time.now(), null,
                        new PageReleaseRequested(sibling.releaseId().value(), sibling.templateId().value(),
                                sibling.revision(), null, false, true)));
            }
            if (!pages.repointPublished(next, previous == null ? null : previous.id(), template.version())) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("模板指针移动失败，请重读");
            }
        }
        return next;
    }

    /** 校验历史 revision 未被改写（供一致性巡检与回滚前检查）。 */
    public boolean revisionIntact(PublicId templateId, int revision) {
        return pages.revision(templateId, revision)
                .map(item -> checksum(item.schema()).equalsIgnoreCase(item.schemaChecksum()))
                .orElse(false);
    }

    public List<PageModel.Release> history(PublicId templateId, int limit) {
        return pages.releaseHistory(templateId, limit);
    }

    /** 管理端读取发布历史：先按租户校验模板归属，再读 {@code page_release}；跨租户一律拒绝。 */
    public List<PageModel.Release> history(ActiveTenant tenant, PublicId templateId, int limit) {
        tenant.requireSameTenant(loadTemplate(tenant, templateId).tenantId());
        return pages.releaseHistory(templateId, limit);
    }

    /** 管理端发布看板：只读本租户最近 N 条发布/回滚单。 */
    public List<PageModel.Release> history(ActiveTenant tenant, int limit) {
        return pages.releaseHistoryForTenant(tenant.tenantId(), limit);
    }

    /** 草稿修订线元数据（最新在前，不含 schema 大字段）；跨租户访问被拒绝。 */
    public List<PageModel.RevisionSummary> revisionSummaries(ActiveTenant tenant, PublicId templateId, int limit) {
        tenant.requireSameTenant(loadTemplate(tenant, templateId).tenantId());
        return pages.revisionSummaries(templateId, limit);
    }

    // ------------------------------------------------------------------ 运行时读取（REST /lowcode/pages/{pageKey}/runtime）

    /**
     * 低代码/H5 渲染运行时的线上页面视图：当前 PUBLISHED release 指向修订的不可变快照
     * （schema 为仓储层解密后的文本）。没有线上版本按 404——运行时据此走安全兜底，
     * 不能用草稿或历史版本冒充线上。
     */
    public record RuntimePage(String pageKey, String releaseId, int revision, String schema, Instant publishedAt) {
    }

    public record AgreementReference(String pageId, String slug, String pageKey, String name, int revision,
                                     List<String> actionIds) {
        public AgreementReference { actionIds = List.copyOf(actionIds); }
    }

    /** Search the online revisions in the trusted active school. The cursor advances over scanned schemes. */
    public CursorPage<AgreementReference> agreementReferences(ActiveTenant tenant, String docKey, String cursor) {
        require(tenant.isPlatformAdmin(), ErrorCode.ACCESS_DENIED, "需要平台管理员权限");
        require(docKey != null && docKey.matches("^[A-Z][A-Z0-9_-]{0,63}$"), ErrorCode.VALIDATION_FAILED,
                "无效的规则文档键");
        require(cursor == null || (!cursor.isBlank() && cursor.length() <= 96), ErrorCode.VALIDATION_FAILED,
                "无效的装修位置游标");
        final int pageSize = 20;
        List<PageModel.PublishedSchema> schemas = pages.publishedSchemas(tenant.tenantId(), cursor, pageSize + 1);
        var references = new java.util.ArrayList<AgreementReference>();
        for (var scheme : schemas.subList(0, Math.min(pageSize, schemas.size()))) {
            List<String> actionIds = LowcodeSchemaPrecheck.linkedAgreementActions(scheme.schema()).get(docKey);
            if (actionIds != null) {
                references.add(new AgreementReference(scheme.templateId().value(), scheme.slug(), scheme.pageKey(),
                        scheme.name(), scheme.revision(), List.copyOf(actionIds)));
            }
        }
        return CursorPage.of(references, schemas.size() > pageSize ? schemas.get(pageSize - 1).slug() : null);
    }

    /** 按 pageKey 读取当前应用的方案；跨租户访问被拒绝。 */
    public RuntimePage publishedRuntimePage(ActiveTenant tenant, String pageKey) {
        Objects.requireNonNull(tenant, "tenant");
        require(pageKey != null && !pageKey.isBlank(), ErrorCode.VALIDATION_FAILED, "pageKey 不能为空");
        PageModel.Template template = pages.findAppliedByPageKey(tenant.tenantId(), pageKey)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("页面没有已发布方案: " + pageKey));
        tenant.requireSameTenant(template.tenantId());
        PageModel.Release release = pages.publishedRelease(template.id())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("页面没有已发布版本: " + pageKey));
        PageModel.Revision revision = pages.revision(template.id(), release.revision())
                .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("已发布修订缺失: template=" + template.id().value()
                        + " revision=" + release.revision()));
        return new RuntimePage(template.pageKey(), release.id().value(), release.revision(), revision.schema(),
                release.publishedAt());
    }

    /** 读取指定修订的 schema 文本（发布/回滚前 v3 红线预检的输入）；跨租户访问被拒绝。 */
    public String revisionSchema(ActiveTenant tenant, PublicId templateId, int revision) {
        // 模板归属校验必须先行（与 submitRevisionInternal 同源），跨租户读取在 loadTemplate 内被拒
        tenant.requireSameTenant(loadTemplate(tenant, templateId).tenantId());
        PageModel.Revision historical = pages.revision(templateId, revision)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("目标修订不存在: " + revision));
        tenant.requireSameTenant(historical.tenantId());
        return historical.schema();
    }

    private PageModel.Template loadTemplate(ActiveTenant tenant, PublicId templateId) {
        PageModel.Template template = pages.template(templateId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("页面模板不存在: " + templateId));
        tenant.requireSameTenant(template.tenantId());
        return template;
    }

    static String checksum(String schema) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(schema.getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder(hash.length * 2);
            for (byte value : hash) {
                builder.append(String.format(Locale.ROOT, "%02x", value));
            }
            return builder.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw ErrorCode.INTERNAL_ERROR.of("SHA-256 不可用", ex);
        }
    }

    private static void validateSchema(String schema) {
        require(schema != null && !schema.isBlank(), ErrorCode.VALIDATION_FAILED, "schema cannot be blank");
        require(schema.getBytes(StandardCharsets.UTF_8).length <= LowcodeSchemaPrecheck.MAX_SCHEMA_BYTES,
                ErrorCode.VALIDATION_FAILED, "schema exceeds 512KB");
    }

    private static void require(boolean condition, ErrorCode code, String detail) {
        if (!condition) {
            throw code.of(detail);
        }
    }

    /** {@code page.releaseRequested} 负载。 */
    public record PageReleaseRequested(String releaseId, String templateId, int revision, String schemaChecksum,
                                       boolean rollback, boolean offline) {

        public PageReleaseRequested {
            Objects.requireNonNull(releaseId, "releaseId");
            // 下线事件回收产物，没有"要渲染的 schema"可言：checksum 只在渲染语义下必填
            if (!offline) {
                Objects.requireNonNull(schemaChecksum, "schemaChecksum");
            }
            if (revision < 1) {
                throw new IllegalArgumentException("revision 从 1 开始");
            }
        }

        /** 发布/回滚事件的兼容构造：渲染语义，checksum 必填。 */
        public PageReleaseRequested(String releaseId, String templateId, int revision, String schemaChecksum,
                                    boolean rollback) {
            this(releaseId, templateId, revision, schemaChecksum, rollback, false);
        }
    }

    /** 时间戳来源（便于测试断言发布事件时间）。 */
    public Instant now() {
        return time.now();
    }
}
