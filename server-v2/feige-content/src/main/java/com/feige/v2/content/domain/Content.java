package com.feige.v2.content.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 内容聚合根：正文、媒体、板块、话题、转发引用、状态机与写入时固化的可见性快照。
 *
 * <p>安全约束（本轮最重要的一条）：聚合<b>不提供</b>公开的 {@code body()} getter。
 * 所有读取出口必须经 {@link #redactedBody(AccessDecision)} / {@link #summary(AccessDecision, int)} /
 * {@link #redactedRepostNote(AccessDecision)} 取得文本，策略拒绝时只返回占位文案，
 * 正文字节不可能从"忘了判权限"的分支里漏出去。持久化用 {@link #toRecord()}。
 *
 * <p>每次状态迁移都递增 {@code lockVersion}，仓储据此做 CAS；不使用"读-改-写"整行覆盖，
 * 避免并发审核与并发编辑互相吞掉事实。
 */
public final class Content {

    private final PublicId id;
    private final long tenantId;
    private final PublicId authorId;
    private final ContentType type;
    private final PublicId boardId;
    private final Set<PublicId> topicIds;
    private final List<MediaRef> media;
    private final ContentVisibilitySnapshot visibility;
    private final PublicId repostOf;
    private final Instant createdAt;

    private String title;
    private String body;
    private String repostNote;
    private LostAndFoundInfo lostAndFound;
    /** 投票帖的固化选项（发布后不可变，编辑不改写）；非 POLL 恒为空列表。 */
    private List<String> pollOptions;
    /** 串根帖（V60 串文 v1）：追加帖指向根，根帖自身为 NULL；创建后不可变。 */
    private PublicId threadRootId;
    private ContentStatus status;
    private ReviewRecord review;
    private long revision;
    private boolean pinned;
    private boolean collapsed;
    private Instant updatedAt;
    private Instant publishedAt;
    private Instant submittedAt;
    private Instant deletedAt;
    private PublicId deletedBy;
    private long lockVersion;
    /** 作者声明的期望发布时刻（定时发布）；null = 非定时。审批通过且未到点时保持 UNDER_REVIEW。 */
    private Instant scheduledAt;
    /** 生效发布时刻 = 审批通过时的 max(审批时刻, scheduledAt)；到点由调度扫描翻 PUBLISHED。 */
    private Instant publishAt;
    /** 人工审核到期时刻：进入 UNDER_REVIEW 时固化 now+SLA，出审核态清空；运营超时计数按它。 */
    private Instant reviewDueAt;
    private MachineDecision machineDecision;
    private Instant machineScannedAt;
    private String machineReason;
    /** 精华标记时刻（V93）；null = 非精华。只影响分发权重，不改状态机。 */
    private Instant featuredAt;

    /** 定时发布最远可排天数：过远的时间点没有运营意义，且拉长"过审持有"窗口的审计面。 */
    public static final int MAX_SCHEDULABLE_DAYS = 30;

    /** 人工审核 SLA：送审后 4 小时内必须出结论，超时即运营概况的"已超时"计数（V69）。 */
    public static final java.time.Duration REVIEW_SLA = java.time.Duration.ofHours(4);

    private Content(ContentRecord record) {
        this.id = record.id();
        this.tenantId = record.tenantId();
        this.authorId = record.authorId();
        this.type = record.type();
        this.boardId = record.boardId();
        this.topicIds = new LinkedHashSet<>(record.topicIds());
        this.media = new ArrayList<>(record.media());
        this.visibility = record.visibility();
        this.repostOf = record.repostOf();
        this.createdAt = record.createdAt();
        this.title = record.title();
        this.body = record.body();
        this.repostNote = record.repostNote();
        this.lostAndFound = record.lostAndFound();
        this.pollOptions = record.pollOptions();
        this.threadRootId = record.threadRootId();
        this.status = record.status();
        this.review = record.review();
        this.revision = record.revision();
        this.pinned = record.pinned();
        this.collapsed = record.collapsed();
        this.updatedAt = record.updatedAt();
        this.publishedAt = record.publishedAt();
        this.submittedAt = record.submittedAt();
        this.deletedAt = record.deletedAt();
        this.deletedBy = record.deletedBy();
        this.lockVersion = record.lockVersion();
        this.scheduledAt = record.scheduledAt();
        this.publishAt = record.publishAt();
        this.reviewDueAt = record.reviewDueAt();
        this.machineDecision = record.machineDecision();
        this.machineScannedAt = record.machineScannedAt();
        this.machineReason = record.machineReason();
        this.featuredAt = record.featuredAt();
    }

    /**
     * 新内容。初始状态由类型决定（草稿= DRAFT，需审核= UNDER_REVIEW，否则直接 PUBLISHED），
     * 客户端不能指定状态，否则"跳过审核"只需在请求体里写一个字段。
     */
    public static Content create(NewContent spec, ContentVisibilitySnapshot visibility, TimeProvider time) {
        return create(spec, visibility, time, REVIEW_SLA);
    }

    /**
     * SLA 可配版本（forum_setting content.reviewSlaHours 热读）：review_due_at 在创建/送审时定格，
     * 调键不回改在途件。
     */
    public static Content create(NewContent spec, ContentVisibilitySnapshot visibility, TimeProvider time,
                                 java.time.Duration reviewSla) {
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(visibility, "visibility");
        Instant now = Objects.requireNonNull(time, "time").now();
        ContentStatus initial = spec.type().isDraftWorkspace() ? ContentStatus.DRAFT
                : spec.type().requiresReview() ? ContentStatus.UNDER_REVIEW : ContentStatus.PUBLISHED;
        if (spec.scheduledAt() != null) {
            if (!spec.type().requiresReview()) {
                throw ErrorCode.VALIDATION_FAILED.of("该内容类型无需审核、即时发布，不支持定时");
            }
            if (!spec.scheduledAt().isAfter(now)) {
                throw ErrorCode.VALIDATION_FAILED.of("定时发布时刻必须晚于当前时刻");
            }
            if (spec.scheduledAt().isAfter(now.plusSeconds(MAX_SCHEDULABLE_DAYS * 24L * 3600L))) {
                throw ErrorCode.VALIDATION_FAILED.of("定时发布最远 " + MAX_SCHEDULABLE_DAYS + " 天");
            }
        }
        ContentRecord record = new ContentRecord(spec.id(), spec.tenantId(), spec.authorId(), spec.type(),
                spec.boardId(), spec.title(), spec.topicIds(), spec.media(), spec.body(), spec.repostOf(),
                spec.repostNote(), spec.lostAndFound(), visibility, initial, null, 1L, false, false,
                now, now, initial == ContentStatus.PUBLISHED ? now : null,
                initial == ContentStatus.UNDER_REVIEW ? now : null, null, null, 1L,
                spec.scheduledAt(), null, spec.pollOptions(), spec.threadRootId(),
                initial == ContentStatus.UNDER_REVIEW ? now.plus(reviewSla) : null,
                null, null, null, null);
        return new Content(record);
    }

    /** 从存储重建：完全信任记录内容，但记录本身已在 {@link ContentRecord} 构造期校验过不变式。 */
    public static Content restore(ContentRecord record) {
        return new Content(record);
    }

    /** 投票帖的固化选项（发布后不可变）；非投票帖恒为空列表。 */
    public List<String> pollOptions() {
        return List.copyOf(pollOptions);
    }

    /** 串根帖（V60 串文 v1）；根帖或非串内容为 null。 */
    public PublicId threadRootId() {
        return threadRootId;
    }

    public ContentRecord toRecord() {
        return new ContentRecord(id, tenantId, authorId, type, boardId, title, topicIds, media, body, repostOf,
                repostNote, lostAndFound, visibility, status, review, revision, pinned, collapsed,
                createdAt, updatedAt, publishedAt, submittedAt, deletedAt, deletedBy, lockVersion,
                scheduledAt, publishAt, pollOptions, threadRootId,
                reviewDueAt, machineDecision, machineScannedAt, machineReason, featuredAt);
    }

    // ---------------------------------------------------------------- 状态机

    /** 最近一次送审时刻（进入 UNDER_REVIEW 的事实时间）；从未送审为 null。 */
    public Instant submittedAt() {
        return submittedAt;
    }

    public Content submitForReview(TimeProvider time) {
        return submitForReview(time, REVIEW_SLA);
    }

    /** SLA 可配版本（forum_setting content.reviewSlaHours 热读）。 */
    public Content submitForReview(TimeProvider time, java.time.Duration reviewSla) {
        status = status.requireCanTransitionTo(ContentStatus.UNDER_REVIEW);
        review = null;
        submittedAt = time.now();
        reviewDueAt = submittedAt.plus(reviewSla);
        touch(time);
        return this;
    }

    /** 审核未过不可发布：这条规则放在聚合内，任何绕过策略的调用者也无法产出"未审核的公开内容"。 */
    public Content publish(TimeProvider time) {
        if (type.requiresReview() && (review == null || !review.approved())) {
            throw ErrorCode.CONTENT_REVIEW_REQUIRED.of("内容 " + id + " 尚未通过审核");
        }
        if (type.requiresSourceContent() && repostOf == null) {
            throw ErrorCode.VALIDATION_FAILED.of("转发内容缺少源内容引用");
        }
        if (type.requiresLostAndFoundInfo() && lostAndFound == null) {
            throw ErrorCode.VALIDATION_FAILED.of("失物招领缺少必填事实");
        }
        if (body == null || body.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("发布正文不能为空");
        }
        status = status.requireCanTransitionTo(ContentStatus.PUBLISHED);
        publishedAt = time.now();
        touch(time);
        return this;
    }

    public Content approve(ReviewRecord approval, TimeProvider time) {
        requireUnderReview();
        if (!approval.approved()) {
            throw ErrorCode.CONFLICT.of("审核结论不是通过");
        }
        this.review = approval;
        Instant now = time.now();
        this.reviewDueAt = null;
        if (scheduledAt != null) {
            // 晚于预约时刻完成审核时也交给调度器，以作者当前资格完成最后一次检查。
            publishAt = scheduledAt.isAfter(now) ? scheduledAt : now;
            touch(time);
            return this;
        }
        status = status.requireCanTransitionTo(ContentStatus.PUBLISHED);
        publishedAt = now;
        touch(time);
        return this;
    }

    /**
     * 定时发布到期（过审持有模型）：审核已通过、到达 publish_at 时由调度扫描翻 PUBLISHED。
     * 条件不满足返回 null（调度器干净跳过，与交易超时扫描同口径），绝不把迟到扫描覆盖到新状态上。
     */
    public Content publishIfDue(Instant now) {
        if (!scheduledPublishDue(now)) {
            return null;
        }
        status = status.requireCanTransitionTo(ContentStatus.PUBLISHED);
        publishedAt = publishAt;
        touch(time(now));
        return this;
    }

    public boolean scheduledPublishDue(Instant now) {
        return status == ContentStatus.UNDER_REVIEW && review != null && review.approved()
                && publishAt != null && !publishAt.isAfter(now);
    }

    public void returnScheduledPostToDraft(ReviewRecord decision, TimeProvider time) {
        reject(decision, time);
        scheduledAt = null;
        publishAt = null;
    }

    /** publishIfDue 的时间源：调度器传入的统一 now（同一批扫描同一时刻）。 */
    private TimeProvider time(Instant now) {
        return () -> now;
    }

    /** 驳回回到草稿态：作者仍可编辑并重提，与"下架"（HIDDEN，作者不可见即不可编辑）区分开。 */
    public Content reject(ReviewRecord rejection, TimeProvider time) {
        requireUnderReview();
        if (rejection.approved()) {
            throw ErrorCode.CONFLICT.of("审核结论不是驳回");
        }
        this.review = rejection;
        this.reviewDueAt = null;
        status = status.requireCanTransitionTo(ContentStatus.DRAFT);
        touch(time);
        return this;
    }

    public Content hide(TimeProvider time) {
        status = status.requireCanTransitionTo(ContentStatus.HIDDEN);
        touch(time);
        return this;
    }

    /**
     * 恢复公开。需审核类型必须有<b>通过的审核结论</b>才能直接回 PUBLISHED；
     * 没有的（待审中被下架、结论被清）回 UNDER_REVIEW 重新走审核——
     * {@code publish()} 的"审核未过不可发布"不变量不能被一次 RESTORE 绕开（论坛 P1-8）。
     */
    public Content unhide(TimeProvider time) {
        return unhide(time, REVIEW_SLA);
    }

    /** SLA 可配版本（forum_setting content.reviewSlaHours 热读）。 */
    public Content unhide(TimeProvider time, java.time.Duration reviewSla) {
        if (type.requiresReview() && (review == null || !review.approved())) {
            status = status.requireCanTransitionTo(ContentStatus.UNDER_REVIEW);
            review = null;
            submittedAt = time.now();
            reviewDueAt = submittedAt.plus(reviewSla);
            touch(time);
            return this;
        }
        status = status.requireCanTransitionTo(ContentStatus.PUBLISHED);
        touch(time);
        return this;
    }

    public Content archive(TimeProvider time) {
        status = status.requireCanTransitionTo(ContentStatus.ARCHIVED);
        touch(time);
        return this;
    }

    /** 软删事实：保留行与审计链（谁在何时删），只把状态推进到终态，正文不再对任何出口输出。 */
    public Content softDelete(TimeProvider time, PublicId actorId) {
        status = status.requireCanTransitionTo(ContentStatus.DELETED);
        deletedAt = time.now();
        deletedBy = Objects.requireNonNull(actorId, "actorId");
        touch(time);
        return this;
    }

    public Content pin(TimeProvider time) {
        this.pinned = true;
        touch(time);
        return this;
    }

    public Content unpin(TimeProvider time) {
        this.pinned = false;
        touch(time);
        return this;
    }

    /** 精华标记（V93）：只写 featured_at 时刻，不改状态机；与置顶同理影响分发权重。 */
    public Content feature(TimeProvider time) {
        this.featuredAt = time.now();
        touch(time);
        return this;
    }

    public Content unfeature(TimeProvider time) {
        this.featuredAt = null;
        touch(time);
        return this;
    }

    /** 精华标记时刻；null = 非精华。 */
    public Instant featuredAt() {
        return featuredAt;
    }

    /** 折叠只影响排序/展示权重，不改状态：举报联动折叠不能把内容移出可审计集合。 */
    public Content collapse(TimeProvider time) {
        this.collapsed = true;
        touch(time);
        return this;
    }

    public Content expand(TimeProvider time) {
        this.collapsed = false;
        touch(time);
        return this;
    }

    /**
     * 编辑正文/媒体/话题/标题：产生新版本号，由应用层据此发出重索引事件。
     * 需要审核的类型编辑后回到 UNDER_REVIEW，避免"审核通过的正文被静默替换"。
     *
     * <p><b>null 一律是"这一项不改写"</b>，不是"清空"：PATCH 的部分更新语义若把缺省当成删除，
     * 一次只想改标题的请求就会抹掉整段正文。清空正文要显式传空串，且只对草稿类型开放。
     */
    public Content editContent(String newBody, List<MediaRef> newMedia, List<PublicId> newTopics, String newTitle,
                               TimeProvider time) {
        return editContent(newBody, newMedia, newTopics, newTitle, time, REVIEW_SLA);
    }

    /** SLA 可配版本（forum_setting content.reviewSlaHours 热读）：编辑回审的固化口径。 */
    public Content editContent(String newBody, List<MediaRef> newMedia, List<PublicId> newTopics, String newTitle,
                               TimeProvider time, java.time.Duration reviewSla) {
        if (!status.authorEditable()) {
            throw ErrorCode.CONTENT_STATE_TRANSITION_DENIED.of("当前状态 " + status + " 不可编辑");
        }
        boolean draftSave = type.isDraftWorkspace() && newBody != null && newBody.isBlank();
        if (newBody != null && !draftSave) {
            requireBodyLength(newBody);
        }
        if (newBody != null) {
            this.body = newBody;
        }
        if (newTitle != null) {
            requireTitleLength(newTitle);
            this.title = ContentRecord.normalizeTitle(newTitle);
        }
        if (newMedia != null) {
            if (!type.supportsMedia()) {
                throw ErrorCode.MEDIA_REJECTED.of("内容类型 " + type + " 不允许携带媒体");
            }
            this.media.clear();
            this.media.addAll(newMedia);
        }
        if (newTopics != null) {
            this.topicIds.clear();
            this.topicIds.addAll(newTopics);
        }
        this.revision++;
        if (type.requiresReview() && status == ContentStatus.PUBLISHED) {
            // 编辑已发布内容 = 强制下线重审（V-19）：与同文件其余转移同源，必须过状态机守卫——
            // PUBLISHED→UNDER_REVIEW 是合法边，守卫今天恒过；走守卫是拆掉"埋着的逃逸"：
            // authorEditable() 含 ARCHIVED，一旦上面的条件放宽到 ARCHIVED，直写会静默走出
            // 矩阵判非法的 ARCHIVED→UNDER_REVIEW 边。
            status.requireCanTransitionTo(ContentStatus.UNDER_REVIEW);
            this.status = ContentStatus.UNDER_REVIEW;
            this.review = null;
            this.submittedAt = time.now();
            this.reviewDueAt = this.submittedAt.plus(reviewSla);
        }
        if (type.requiresReview() && status == ContentStatus.UNDER_REVIEW && this.review != null) {
            // P0-01：定时帖过审后仍停在 UNDER_REVIEW 等待 publishAt（过审持有）。此时编辑会替换
            // 审核结论对应的旧正文；不清结论、不清 publishAt，到点 publishIfDue 就会拿旧
            // APPROVED 结论发布未经重审的新正文。清空后由机审/人工重新裁决。
            this.review = null;
            this.publishAt = null;
            this.machineDecision = null;
            this.machineScannedAt = null;
            this.machineReason = null;
            this.submittedAt = time.now();
            this.reviewDueAt = this.submittedAt.plus(reviewSla);
        }
        if (type.requiresReview() && (status == ContentStatus.HIDDEN || status == ContentStatus.ARCHIVED)
                && this.review != null) {
            // P1-1：下架/归档件上的旧 APPROVED 结论对应的是被替换前的正文。不清结论，
            // unhide 的"有 APPROVED 即直发"捷径（论坛 P1-8 口径）会把未重审的新正文直接公开
            // ——HIDDEN→作者改写→RESTORE 绕过机审+人工双闸。清空后 unhide 自然落回
            // UNDER_REVIEW，ARCHIVED→DRAFT 再提交也因无结论进队列。状态保持不变：下架件
            // 是否恢复由版主 RESTORE 决定，不得因作者编辑自动回到审核流或公开态。
            this.review = null;
            this.publishAt = null;
            this.machineDecision = null;
            this.machineScannedAt = null;
            this.machineReason = null;
        }
        touch(time);
        return this;
    }

    public Content editRepostNote(String note, TimeProvider time) {
        if (!type.requiresSourceContent()) {
            throw ErrorCode.VALIDATION_FAILED.of("只有转发内容才有附言");
        }
        if (note == null || note.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("转发附言不能为空");
        }
        requireBodyLength(note);
        this.repostNote = note;
        this.revision++;
        touch(time);
        return this;
    }

    public Content resolveLostAndFound(PublicId resolverId, TimeProvider time) {
        if (lostAndFound == null) {
            throw ErrorCode.VALIDATION_FAILED.of("非失物招领内容不能标记归还");
        }
        this.lostAndFound = lostAndFound.markResolved(resolverId, time.now());
        touch(time);
        return this;
    }

    // ---------------------------------------------------------------- 脱敏出口

    /** 正文字节只在决策放行时输出；被拒时返回占位文案，绝不返回空串以外的任何真实前缀。 */
    public String redactedBody(AccessDecision decision) {
        if (decision == null || !decision.allowed()) {
            return placeholderOf(decision);
        }
        return body == null ? "" : body;
    }

    /**
     * 标题按正文同等强度脱敏：一条"寻人：某某某的联系方式"式的标题本身就是内容要点，
     * 因此无权时返回 null（契约的 {@code Content.title} 是可选字段），而不是给一个真实前缀。
     */
    public String redactedTitle(AccessDecision decision) {
        if (decision == null || !decision.allowed()) {
            return null;
        }
        return title;
    }

    public String redactedRepostNote(AccessDecision decision) {
        if (decision == null || !decision.allowed()) {
            return placeholderOf(decision);
        }
        return repostNote == null ? "" : repostNote;
    }

    /** 搜索摘要 / 列表摘要 / 通知摘要共用：截断也属于"输出正文字节"，因此同样受决策约束。 */
    public String summary(AccessDecision decision, int maxLength) {
        if (maxLength <= 0) {
            throw new IllegalArgumentException("摘要长度必须为正");
        }
        if (decision == null || !decision.allowed()) {
            return placeholderOf(decision);
        }
        return truncate(body, maxLength);
    }

    /** 媒体引用同样受策略约束：封面图是正文的等价表达。 */
    public List<MediaRef> redactedMedia(AccessDecision decision) {
        return decision != null && decision.allowed() ? List.copyOf(media) : List.of();
    }

    public boolean hasTextFor(AccessDecision decision) {
        return decision != null && decision.allowed() && body != null && !body.isBlank();
    }

    // ---------------------------------------------------------------- 机审事实（V69）

    /**
     * 记录一次机审扫描结论。<b>只在首次落库前调用</b>（初始状态即 UNDER_REVIEW 的新内容）：
     * 机审与创建是同一次写入，因此本方法不 bump lockVersion、不改 updatedAt——
     * 新增路径的仓储约束（version 必须 = 1）与 CAS 语义都不被它扰动。
     * 已出审核态的内容不回填机审事实，否则"机审说 PASS"会出现在一条人工早已驳回的内容上。
     */
    public Content markMachineScan(MachineDecision decision, Instant scannedAt, String reason) {
        Objects.requireNonNull(decision, "decision");
        Objects.requireNonNull(scannedAt, "scannedAt");
        if (status != ContentStatus.UNDER_REVIEW) {
            throw ErrorCode.CONTENT_STATE_TRANSITION_DENIED.of("只有审核中的内容可补记机审结论，当前 " + status);
        }
        this.machineDecision = decision;
        this.machineScannedAt = scannedAt;
        this.machineReason = reason == null || reason.isBlank() ? null : reason.trim();
        return this;
    }

    /** 人工审核到期时刻；从未进入审核态（或已出审核态）为 null。 */
    public Instant reviewDueAt() {
        return reviewDueAt;
    }

    public MachineDecision machineDecision() {
        return machineDecision;
    }

    public Instant machineScannedAt() {
        return machineScannedAt;
    }

    /** 机审标签/降级原因（不含正文），供审核台解释"当时为什么放行/为什么转人工"。 */
    public String machineReason() {
        return machineReason;
    }

    // ---------------------------------------------------------------- 校验与工具

    private void requireUnderReview() {
        if (status != ContentStatus.UNDER_REVIEW) {
            throw ErrorCode.CONTENT_STATE_TRANSITION_DENIED.of("只有审核中的内容可被审核，当前 " + status);
        }
    }

    private static void requireBodyLength(String newBody) {
        if (newBody == null || newBody.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("正文不能为空");
        }
        if (newBody.codePointCount(0, newBody.length()) > 20_000) {
            throw ErrorCode.VALIDATION_FAILED.of("正文超过 20000 字");
        }
    }

    /** 标题上限在"写进聚合"这一刻把住：等到 {@code toRecord()} 才拒，聚合会短暂持有非法状态。 */
    private static void requireTitleLength(String newTitle) {
        if (newTitle.codePointCount(0, newTitle.length()) > ContentRecord.MAX_TITLE_CODE_POINTS) {
            throw ErrorCode.VALIDATION_FAILED.of("标题超过 " + ContentRecord.MAX_TITLE_CODE_POINTS + " 字");
        }
    }

    private void touch(TimeProvider time) {
        this.updatedAt = Objects.requireNonNull(time, "time").now();
        this.lockVersion++;
    }

    private static String placeholderOf(AccessDecision decision) {
        String excerpt = decision == null ? null : decision.excerpt();
        return excerpt == null ? AccessDecision.MASKED_EXCERPT : excerpt;
    }

    /** 按码点截断，避免把 emoji / 生僻字截成半个字符后再被当成可疑字节序列。 */
    private static String truncate(String text, int maxLength) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        int count = text.codePointCount(0, text.length());
        if (count <= maxLength) {
            return text;
        }
        int end = text.offsetByCodePoints(0, maxLength);
        return text.substring(0, end);
    }

    // ---------------------------------------------------------------- getters（无正文）

    public PublicId id() {
        return id;
    }

    public long tenantId() {
        return tenantId;
    }

    public PublicId authorId() {
        return authorId;
    }

    public ContentType type() {
        return type;
    }

    public PublicId boardId() {
        return boardId;
    }

    public Set<PublicId> topicIds() {
        return Set.copyOf(topicIds);
    }

    public List<MediaRef> mediaRefs() {
        return List.copyOf(media);
    }

    public ContentVisibilitySnapshot visibility() {
        return visibility;
    }

    public PublicId repostOf() {
        return repostOf;
    }

    public LostAndFoundInfo lostAndFoundInfo() {
        return lostAndFound;
    }

    public ContentStatus status() {
        return status;
    }

    public ReviewRecord review() {
        return review;
    }

    public long revision() {
        return revision;
    }

    public boolean pinned() {
        return pinned;
    }

    public boolean collapsed() {
        return collapsed;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public Instant publishedAt() {
        return publishedAt;
    }

    /** 作者声明的期望发布时刻（定时发布）；null = 非定时。 */
    public Instant scheduledAt() {
        return scheduledAt;
    }

    /** 生效发布时刻（过审持有模型：到点翻 PUBLISHED）；null = 非定时或已按普通流程发布。 */
    public Instant publishAt() {
        return publishAt;
    }

    public Instant deletedAt() {
        return deletedAt;
    }

    public PublicId deletedBy() {
        return deletedBy;
    }

    public long lockVersion() {
        return lockVersion;
    }

    public boolean isDeleted() {
        return status.deleted();
    }

    public boolean authorVisible() {
        return status != ContentStatus.DELETED;
    }

    /**
     * 待持久化的正文。命名刻意区别于 {@code body()}：调用方必须先说明自己是在写存储，
     * 而不是在给某个读取出口返回文本。
     */
    public String persistedBodyForStorage() {
        return body;
    }

    /** 待持久化的标题：与 {@link #persistedBodyForStorage()} 同一命名口径（写存储侧读取）。 */
    public String persistedTitleForStorage() {
        return title;
    }

    public String persistedRepostNoteForStorage() {
        return repostNote;
    }

    /** 新建内容时的入参集合：与持久化记录分开，避免调用方伪造 revision/lockVersion。 */
    public record NewContent(
            PublicId id,
            long tenantId,
            PublicId authorId,
            ContentType type,
            PublicId boardId,
            String title,
            Set<PublicId> topicIds,
            List<MediaRef> media,
            String body,
            PublicId repostOf,
            String repostNote,
            LostAndFoundInfo lostAndFound,
            Instant scheduledAt,
            List<String> pollOptions,
            PublicId threadRootId) {

        /** 兼容既有调用（非串内容）。 */
        public NewContent(PublicId id, long tenantId, PublicId authorId, ContentType type, PublicId boardId,
                          String title, Set<PublicId> topicIds, List<MediaRef> media, String body,
                          PublicId repostOf, String repostNote, LostAndFoundInfo lostAndFound,
                          Instant scheduledAt, List<String> pollOptions) {
            this(id, tenantId, authorId, type, boardId, title, topicIds, media, body, repostOf, repostNote,
                    lostAndFound, scheduledAt, pollOptions, null);
        }

        public NewContent {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(authorId, "authorId");
            if (tenantId < 0) {
                throw new V2Exception(ErrorCode.VALIDATION_FAILED, "内容学校非法: " + tenantId);
            }
            if (type.adminOnly() && boardId == null) {
                throw new V2Exception(ErrorCode.VALIDATION_FAILED, "公告必须指定发布板块");
            }
            topicIds = topicIds == null ? Set.of() : Set.copyOf(new LinkedHashSet<>(topicIds));
            media = media == null ? List.of() : List.copyOf(new ArrayList<>(media));
            pollOptions = pollOptions == null ? List.of() : List.copyOf(pollOptions);
            // 写路径的选项单一口径：2~4 项/互异/≤64 码点/仅 POLL 可带（存储恢复不在此闸内，
            // 见 ContentRecord——读侧对历史行容忍，避免一条坏行毒化全部列表）
            ContentRecord.normalizePollOptions(type, pollOptions);
            if (type.requiresLostAndFoundInfo() && lostAndFound == null) {
                throw new V2Exception(ErrorCode.VALIDATION_FAILED, "失物招领必须携带物品事实");
            }
            if (!type.requiresLostAndFoundInfo() && lostAndFound != null) {
                throw new V2Exception(ErrorCode.VALIDATION_FAILED, "只有失物招领才能携带物品事实");
            }
            if (type.requiresSourceContent() && repostOf == null) {
                throw new V2Exception(ErrorCode.VALIDATION_FAILED, "转发必须引用源内容");
            }
            if (!type.requiresSourceContent() && repostOf != null) {
                throw new V2Exception(ErrorCode.VALIDATION_FAILED, "非转发内容不得携带源引用");
            }
            boolean draftWorkspace = type.isDraftWorkspace();
            if (!draftWorkspace && (body == null || body.isBlank())) {
                throw new V2Exception(ErrorCode.VALIDATION_FAILED, "正文不能为空");
            }
            if (!draftWorkspace && body != null) {
                requireBodyLength(body);
            }
            if (title != null) {
                requireTitleLength(title);
            }
        }
    }
}
