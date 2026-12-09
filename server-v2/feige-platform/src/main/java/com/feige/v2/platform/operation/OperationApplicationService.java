package com.feige.v2.platform.operation;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.notification.NotificationFact;
import com.feige.v2.platform.port.AdSlotRepository;
import com.feige.v2.platform.port.AnnouncementRepository;
import com.feige.v2.platform.port.ContentAccessGateway;
import com.feige.v2.platform.port.DomainEventPublisher;
import com.feige.v2.platform.port.FeedbackFollowUpRepository;
import com.feige.v2.platform.port.FeedbackTicketRepository;
import com.feige.v2.platform.port.NotificationFactGateway;
import com.feige.v2.platform.port.OperationAuditGateway;
import com.feige.v2.contracts.access.ViewerAccess;

/**
 * 运营应用服务：公告、广告位、反馈工单。
 *
 * <p>租户边界：所有写路径都用服务端签发的 {@link ActiveTenant#tenantId()}；
 * 所有读路径先过 {@code viewScopeAllowed(schoolId)}，不接受请求体里的裸 schoolId。
 *
 * <p>公告正文是否可展示给某个读者，本类不判断 —— 只按 {@link ContentAccessGateway} 的结论决定是否
 * 返回正文。广告位只有管理端 CRUD 与状态机；曝光计数链路（V-12）已按休眠面删除，
 * {@code impressions_cap} 仅是配置事实，不存在读取或累加路径。
 */
public final class OperationApplicationService {

    private static final int MAX_PAGE_SIZE = 100;
    private static final String FEEDBACK_NOTICE_KIND = "SECONDHAND_FEEDBACK_UPDATE";
    private static final String FEEDBACK_NOTICE_TARGET = "FEEDBACK_TICKET";
    private static final String FEEDBACK_NOTICE_ROUTE = "/v2/pages/feedback/index?__lc=native";

    private final AnnouncementRepository announcements;
    private final AdSlotRepository adSlots;
    private final FeedbackTicketRepository feedback;
    private final ContentAccessGateway access;
    private final OperationAuditGateway audit;
    private final DomainEventPublisher events;
    private final TimeProvider time;
    private final UnitOfWork transactions;
    private final NotificationFactGateway notificationFacts;
    private final FeedbackFollowUpRepository followUps;
    private final java.util.function.BiPredicate<Long, PublicId> eligibleFeedbackHandler;

    public OperationApplicationService(AnnouncementRepository announcements,
                                       AdSlotRepository adSlots,
                                       FeedbackTicketRepository feedback,
                                       ContentAccessGateway access,
                                       OperationAuditGateway audit,
                                       DomainEventPublisher events,
                                       TimeProvider time, UnitOfWork transactions,
                                       NotificationFactGateway notificationFacts,
                                       FeedbackFollowUpRepository followUps,
                                       java.util.function.BiPredicate<Long, PublicId> eligibleFeedbackHandler) {
        this.announcements = Objects.requireNonNull(announcements, "announcements");
        this.adSlots = Objects.requireNonNull(adSlots, "adSlots");
        this.feedback = Objects.requireNonNull(feedback, "feedback");
        this.access = Objects.requireNonNull(access, "access");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.events = Objects.requireNonNull(events, "events");
        this.time = Objects.requireNonNull(time, "time");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.notificationFacts = Objects.requireNonNull(notificationFacts, "notificationFacts");
        this.followUps = Objects.requireNonNull(followUps, "followUps");
        this.eligibleFeedbackHandler = Objects.requireNonNull(eligibleFeedbackHandler, "eligibleFeedbackHandler");
    }

    // ------------------------------------------------------------------ 公告

    public Announcement createAnnouncement(ActiveTenant tenant, String title, String body) {
        return createAnnouncement(tenant, title, body, Announcement.AUDIENCE_ALL);
    }

    /**
     * 创建公告并按受众落库。audience 缺省/空白 = ALL；只接受 ALL 与 VERIFIED_ONLY，
     * 其它值一律 400 —— 没有投递落点的 BOARD_ONLY 不给管理员选。
     */
    public Announcement createAnnouncement(ActiveTenant tenant, String title, String body, String audience) {
        requireAdmin(tenant, "创建公告");
        require(title != null && !title.isBlank(), ErrorCode.VALIDATION_FAILED, "公告标题缺失");
        require(body != null && !body.isBlank(), ErrorCode.VALIDATION_FAILED, "公告正文缺失");
        String normalizedAudience = audience == null || audience.isBlank()
                ? Announcement.AUDIENCE_ALL : audience.trim();
        require(Announcement.AUDIENCE_ALL.equals(normalizedAudience)
                || Announcement.AUDIENCE_VERIFIED_ONLY.equals(normalizedAudience),
                ErrorCode.VALIDATION_FAILED, "公告受众必须是 ALL 或 VERIFIED_ONLY");
        Announcement draft = Announcement.draft(PublicId.random(), tenant.tenantId(), title.trim(), body.trim(),
                normalizedAudience, tenant.actorId(), time.now());
        if (!announcements.insert(draft)) {
            throw ErrorCode.CONFLICT.of("公告写入失败，请重试");
        }
        return draft;
    }

    public Announcement publishAnnouncement(ActiveTenant tenant, PublicId id, Instant publishAt, Instant expireAt) {
        requireAdmin(tenant, "发布公告");
        Announcement current = loadAnnouncement(tenant, id);
        if (!Announcement.DRAFT.equals(current.state()) && !Announcement.WITHDRAWN.equals(current.state())) {
            throw ErrorCode.CONTENT_STATE_TRANSITION_DENIED.of("公告状态 " + current.state() + " 不可再次发布");
        }
        long policyVersion = access.currentPolicyVersion(tenant.tenantId());
        // 发布态未来校验：publishAt 缺位时按"现在"发布，expireAt 必须晚于生效发布时刻——
        // 此前只在 publishAt 显式在场时比对，走"立即发布"链路时一个过去的 expireAt
        // 会发布出一篇"生而已过期"的公告（C 端永远看不到）。
        Instant effectivePublishAt = publishAt == null ? time.now() : publishAt;
        if (expireAt != null && !expireAt.isAfter(effectivePublishAt)) {
            throw ErrorCode.VALIDATION_FAILED.of("过期时间必须晚于发布时间");
        }
        Announcement published = current.published(effectivePublishAt, expireAt,
                policyVersion);
        if (!announcements.update(published, current.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("公告并发变更，请重读");
        }
        events.publish(DomainEventEnvelope.of(EventKind.ANNOUNCEMENT_PUBLISHED, PublicId.random().value(),
                published.id().value(), published.tenantId(), time.now(), null,
                new AnnouncementPublished(published.id().value(), published.title(), published.policyVersion())));
        audit(AdminAuditService.SensitiveAction.ANNOUNCEMENT_PUBLISH, "announcement", tenant, published.id(), current.state(), published.state(), null);
        return published;
    }

    /** 管理端公告详情：正文按需解密（列表不携带正文），供编辑弹窗回填。 */
    public Announcement announcementOf(ActiveTenant tenant, PublicId id) {
        requireAdmin(tenant, "查看公告详情");
        return loadAnnouncement(tenant, id);
    }

    /** 编辑草稿/已撤回公告；已发布/已过期必须撤回后再编辑（领域状态机守卫）。 */
    public Announcement updateAnnouncement(ActiveTenant tenant, PublicId id, String title, String body) {
        requireAdmin(tenant, "编辑公告");
        require(title != null && !title.isBlank(), ErrorCode.VALIDATION_FAILED, "公告标题缺失");
        require(body != null && !body.isBlank(), ErrorCode.VALIDATION_FAILED, "公告正文缺失");
        Announcement current = loadAnnouncement(tenant, id);
        Announcement edited = current.edited(title.trim(), body.trim());
        if (!announcements.update(edited, current.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("公告并发变更，请重读");
        }
        audit(AdminAuditService.SensitiveAction.ANNOUNCEMENT_EDIT, "announcement", tenant, edited.id(),
                current.state(), edited.state(), null);
        return edited;
    }

    public Announcement withdrawAnnouncement(ActiveTenant tenant, PublicId id) {
        requireAdmin(tenant, "撤回公告");
        Announcement current = loadAnnouncement(tenant, id);
        if (!Announcement.PUBLISHED.equals(current.state())) {
            throw ErrorCode.CONTENT_STATE_TRANSITION_DENIED.of("只有已发布公告可以撤回");
        }
        Announcement withdrawn = current.withdrawn();
        if (!announcements.update(withdrawn, current.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("公告并发变更，请重读");
        }
        audit(AdminAuditService.SensitiveAction.ANNOUNCEMENT_WITHDRAW, "announcement", tenant, withdrawn.id(), current.state(), withdrawn.state(), null);
        return withdrawn;
    }

    /** 读者侧公告列表：策略结论决定正文是否返回。 */
    public CursorPage<Announcement> liveAnnouncements(ViewerAccess viewer, long schoolId, PublicId cursor,
                                                      int limit) {
        requirePaging(limit);
        if (!viewer.administrative() && !canReadSchool(viewer, schoolId)) {
            throw ErrorCode.TENANT_MISMATCH.of("无权读取学校 " + schoolId + " 的公告");
        }
        // 受众是读路径的真实闸：未认证读者只拿 ALL，已认证/管理员才拿 VERIFIED_ONLY；
        // 放在 SQL 谓词里而不是取回后再过滤，是为了不让分页条数被过滤成"空页但有 hasMore"。
        boolean verifiedViewer = viewer.verified() || viewer.administrative();
        CursorPage<Announcement> page = announcements.listLive(schoolId, time.now(), verifiedViewer, cursor, limit);
        return new CursorPage<>(page.items(), page.nextCursor(), page.hasMore());
    }

    /** 到期收敛任务：把过期公告转 EXPIRED。 */
    public int expireDueAnnouncements(int limit) {
        Instant now = time.now();
        int expired = 0;
        for (Announcement candidate : announcements.findExpired(now, limit)) {
            if (candidate.liveAt(now)) {
                continue;
            }
            if (announcements.update(candidate.expired(), candidate.version())) {
                expired++;
            }
        }
        return expired;
    }

    // ------------------------------------------------------------------ 广告

    public AdSlot createAdSlot(ActiveTenant tenant, String placement, String creative, String targetUrl,
                              Instant startAt, Instant endAt, Long impressionsCap) {
        requireAdmin(tenant, "创建广告位");
        require(placement != null && !placement.isBlank(), ErrorCode.VALIDATION_FAILED, "投放位缺失");
        require(startAt != null && endAt != null && endAt.isAfter(startAt), ErrorCode.VALIDATION_FAILED,
                "投放时间窗非法");
        AdSlot slot = AdSlot.draft(PublicId.random(), tenant.tenantId(), placement.trim(), creative, targetUrl,
                startAt, endAt, impressionsCap);
        slot.invalidTargetUrlReason().ifPresent(reason -> {
            throw ErrorCode.VALIDATION_FAILED.of("跳转链接非法: " + reason);
        });
        if (!adSlots.insert(slot)) {
            throw ErrorCode.CONFLICT.of("广告位写入失败");
        }
        return slot;
    }

    public AdSlot activateAdSlot(ActiveTenant tenant, PublicId id) {
        requireAdmin(tenant, "启用广告位");
        AdSlot current = loadAdSlot(tenant, id);
        current.invalidTargetUrlReason().ifPresent(reason -> {
            throw ErrorCode.VALIDATION_FAILED.of("跳转链接非法: " + reason);
        });
        if (!AdSlot.DRAFT.equals(current.state()) && !AdSlot.PAUSED.equals(current.state())) {
            throw ErrorCode.CONTENT_STATE_TRANSITION_DENIED.of("广告位状态 " + current.state() + " 不可启用");
        }
        AdSlot activated = current.activate();
        if (!adSlots.update(activated, current.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("广告位并发变更");
        }
        audit(AdminAuditService.SensitiveAction.AD_SLOT_ACTIVATE, "ad_slot", tenant, activated.id(), current.state(), activated.state(), null);
        return activated;
    }

    public AdSlot pauseAdSlot(ActiveTenant tenant, PublicId id) {
        requireAdmin(tenant, "停用广告位");
        AdSlot current = loadAdSlot(tenant, id);
        if (!AdSlot.ACTIVE.equals(current.state())) {
            throw ErrorCode.CONTENT_STATE_TRANSITION_DENIED.of("只有投放中的广告位可以暂停");
        }
        AdSlot paused = current.pause();
        if (!adSlots.update(paused, current.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("广告位并发变更");
        }
        audit(AdminAuditService.SensitiveAction.AD_SLOT_PAUSE, "ad_slot", tenant, paused.id(), current.state(), paused.state(), null);
        return paused;
    }

    // ------------------------------------------------------------------ 反馈

    /**
     * 用户侧提交反馈（契约 {@code POST /api/v2/feedback}）。
     *
     * <p>幂等键由交付层按"操作者 + 动作 + 键值"收窄后传入：同一键的重放返回首次那条工单，
     * 不产生第二条（弱网双击不变成两个工单）。工单表不存原始幂等键对象，只存收窄后的键串
     * （{@code uk_feedback_idem}），重放判定由唯一键仲裁而不是先读后写。
     */
    public FeedbackTicket submitFeedback(ActiveTenant tenant, String kind, String detail, String idempotencyKey) {
        return submitFeedback(tenant, kind, detail, idempotencyKey, Duration.ZERO, Duration.ZERO);
    }

    FeedbackTicket submitFeedback(ActiveTenant tenant, String kind, String detail, String idempotencyKey,
                                  Duration responseWindow, Duration resolutionWindow) {
        Objects.requireNonNull(tenant, "tenant");
        require(kind != null && !kind.isBlank(), ErrorCode.VALIDATION_FAILED, "反馈类型缺失");
        require(detail != null && !detail.isBlank(), ErrorCode.VALIDATION_FAILED, "反馈内容缺失");
        require(detail.length() <= 4000, ErrorCode.VALIDATION_FAILED, "反馈内容超过 4000 字符");
        Instant createdAt = time.now().truncatedTo(ChronoUnit.MICROS);
        Instant responseDeadline = responseWindow.isZero() ? null : createdAt.plus(responseWindow);
        Instant resolutionDeadline = resolutionWindow.isZero() ? null : createdAt.plus(resolutionWindow);
        FeedbackTicket ticket = FeedbackTicket.open(PublicId.random(), tenant.tenantId(), tenant.actorId(),
                kind.trim(), detail.trim(), null, createdAt, responseDeadline, resolutionDeadline);
        return feedback.insertIdempotent(ticket, idempotencyKey == null || idempotencyKey.isBlank()
                ? null : idempotencyKey).orElse(ticket);
    }

    /** 兼容旧签名：无幂等诉求的内部提交路径。 */
    public FeedbackTicket submitFeedback(long tenantId, PublicId accountId, String kind, String detail,
                                         String contact) {
        require(tenantId > 0, ErrorCode.VALIDATION_FAILED, "租户缺失");
        require(kind != null && !kind.isBlank(), ErrorCode.VALIDATION_FAILED, "反馈类型缺失");
        require(detail != null && !detail.isBlank(), ErrorCode.VALIDATION_FAILED, "反馈内容缺失");
        require(detail.length() <= 4000, ErrorCode.VALIDATION_FAILED, "反馈内容超过 4000 字符");
        FeedbackTicket ticket = FeedbackTicket.open(PublicId.random(), tenantId, accountId, kind.trim(),
                detail.trim(), contact, time.now());
        if (!feedback.insert(ticket)) {
            throw ErrorCode.CONFLICT.of("反馈写入失败");
        }
        return ticket;
    }

    /** 列表视图：联系方式属于密文列，列表一律不返回。 */
    public CursorPage<FeedbackTicket> listFeedback(ActiveTenant tenant, String state, PublicId cursor, int limit) {
        requireAdmin(tenant, "查看反馈队列");
        requirePaging(limit);
        CursorPage<FeedbackTicket> page = feedback.listByState(tenant.tenantId(), state, cursor, limit);
        return new CursorPage<>(page.items().stream().map(FeedbackTicket::redacted).toList(),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 用户侧「我的反馈」：归属只取签名账号，租户参数不参与查询；列表视图抹掉联系方式，
     * 但保留 reply/repliedAt——这是管理员回复要回显给用户的事实。
     */
    public CursorPage<FeedbackTicket> listMyFeedback(ActiveTenant tenant, PublicId cursor, int limit) {
        Objects.requireNonNull(tenant, "tenant");
        requirePaging(limit);
        CursorPage<FeedbackTicket> page = feedback.listMine(tenant.actorId(), cursor, limit);
        return new CursorPage<>(page.items().stream().map(FeedbackTicket::redacted).toList(),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 受理反馈（OPEN → HANDLING），可选携带回复文本落库（V36 起契约的 reply 有落点）。
     * 空白回复按"只受理"处理，不产生"回复了空字符串"的假事实。
     */
    public FeedbackTicket startHandlingFeedback(ActiveTenant tenant, PublicId id, String reply) {
        requireFeedbackStaff(tenant);
        return transactions.inTransaction(() -> {
            FeedbackTicket current = loadFeedback(tenant, id);
            boolean linked = followUps.source(tenant.tenantId(), id).isPresent();
            requireCurrentFeedbackHandler(tenant, current, linked);
            Instant now = time.now();
            FeedbackTicket handling = current.startHandling(tenant.actorId(), now, reply);
            if (!feedback.update(handling, current.version())) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("反馈并发变更");
            }
            audit(AdminAuditService.SensitiveAction.FEEDBACK_HANDLE, "feedback_ticket", tenant, handling.id(),
                    current.state(), handling.state(), null);
            if (linked && handling.repliedAt() != null) {
                notifySecondhandFeedback(handling, "REPLIED", "二手客服工单有新回复", now);
            }
            return handling;
        });
    }

    public FeedbackTicket startHandlingFeedback(ActiveTenant tenant, PublicId id) {
        return startHandlingFeedback(tenant, id, null);
    }

    /**
     * 开放或已受理反馈可结单，可选补充回复文本与结单结论。
     * 空白回复保留受理阶段已写下的答复；结单结论（RESOLVED/REJECTED）写入
     * {@code feedback_ticket.outcome}，并原样进操作审计的 reason，用户侧读得回。
     */
    public FeedbackTicket closeFeedback(ActiveTenant tenant, PublicId id, String reply, String outcome) {
        requireFeedbackStaff(tenant);
        return transactions.inTransaction(() -> {
            FeedbackTicket current = loadFeedback(tenant, id);
            boolean linked = followUps.source(tenant.tenantId(), id).isPresent();
            requireCurrentFeedbackHandler(tenant, current, linked);
            Instant now = time.now();
            FeedbackTicket closed = current.close(tenant.actorId(), now, reply, outcome);
            if (!feedback.update(closed, current.version())) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("反馈并发变更");
            }
            audit(AdminAuditService.SensitiveAction.FEEDBACK_CLOSE, "feedback_ticket", tenant, closed.id(),
                    current.state(), closed.state(), "结单结论 " + closed.outcome());
            if (linked) notifySecondhandFeedback(closed, "CLOSED", "二手客服工单已结单", now);
            return closed;
        });
    }

    public enum FeedbackHandlingAction { ASSIGN, TAKE_OVER, ESCALATE }

    public record FeedbackHandling(PublicId assigneeId, long version, boolean overdue) { }

    public FeedbackHandling feedbackHandling(ActiveTenant actor, PublicId id) {
        requireFeedbackStaff(actor);
        FeedbackTicket ticket = linkedFeedback(actor, id);
        return new FeedbackHandling(ticket.handlerId(), ticket.version(), ticket.overdueAt(time.now()));
    }

    public FeedbackHandling routeFeedback(ActiveTenant actor, PublicId id, FeedbackHandlingAction action,
                                          PublicId assignee, long expectedVersion, String reason) {
        requireFeedbackStaff(actor);
        return transactions.inTransaction(() -> {
            FeedbackTicket current = linkedFeedback(actor, id);
            if (current.version() != expectedVersion || current.closed()) {
                throw ErrorCode.CONFLICT.of("工单已经结案或有更新，请刷新详情");
            }
            Instant now = time.now();
            if (action == FeedbackHandlingAction.ESCALATE && !current.overdueAt(now)) {
                throw ErrorCode.CONFLICT.of("工单尚未达到响应或结案时限");
            }
            PublicId next = action == FeedbackHandlingAction.TAKE_OVER ? actor.actorId() : assignee;
            if (next == null || !eligibleFeedbackHandler.test(actor.tenantId(), next)) {
                throw ErrorCode.VALIDATION_FAILED.of("处理人必须是本校具有反馈工单权限的有效成员");
            }
            if (next.equals(current.handlerId())) {
                throw ErrorCode.CONFLICT.of("该成员已是工单处理人");
            }
            FeedbackTicket updated = current.assignTo(next);
            if (!feedback.update(updated, current.version())) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("反馈并发变更");
            }
            var auditAction = switch (action) {
                case ASSIGN -> AdminAuditService.SensitiveAction.FEEDBACK_ASSIGN;
                case TAKE_OVER -> AdminAuditService.SensitiveAction.FEEDBACK_TAKE_OVER;
                case ESCALATE -> AdminAuditService.SensitiveAction.FEEDBACK_ESCALATE;
            };
            audit(auditAction, "feedback_ticket", actor, id,
                    current.handlerId() == null ? null : current.handlerId().value(), next.value(), reason);
            return new FeedbackHandling(next, updated.version(), updated.overdueAt(now));
        });
    }

    private FeedbackTicket linkedFeedback(ActiveTenant actor, PublicId id) {
        return feedback.findByIdInTenant(actor.tenantId(), id)
                .filter(ticket -> ticket.accountId() != null && !"APPEAL".equals(ticket.kind()))
                .filter(ticket -> followUps.source(actor.tenantId(), id).isPresent())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("二手客服工单不存在"));
    }

    void requireFeedbackStaff(ActiveTenant actor) {
        if (!actor.isAdmin() && !eligibleFeedbackHandler.test(actor.tenantId(), actor.actorId())) {
            throw ErrorCode.ACCESS_DENIED.of("需要客服管理权限");
        }
    }

    private void requireCurrentFeedbackHandler(ActiveTenant actor, FeedbackTicket ticket, boolean linked) {
        if (!linked) {
            requireAdmin(actor, "处理反馈");
        } else if (ticket.handlerId() != null && !ticket.handlerId().equals(actor.actorId())) {
            throw ErrorCode.CONFLICT.of("工单已有处理人，请先接管");
        }
    }

    private void notifySecondhandFeedback(FeedbackTicket ticket, String action, String title, Instant now) {
        if (ticket.accountId() == null) return;
        String dedupeKey = NotificationFact.dedupeKeyOf(null, action, FEEDBACK_NOTICE_TARGET, ticket.id());
        notificationFacts.appendIfAbsent(new NotificationFact(PublicId.random(), ticket.tenantId(), ticket.accountId(),
                dedupeKey, FEEDBACK_NOTICE_KIND, title, "请在我的反馈中查看处理进度。",
                FEEDBACK_NOTICE_ROUTE, false, FEEDBACK_NOTICE_TARGET, ticket.id(), null, null, now));
    }

    public FeedbackTicket closeFeedback(ActiveTenant tenant, PublicId id, String reply) {
        return closeFeedback(tenant, id, reply, null);
    }

    public FeedbackTicket closeFeedback(ActiveTenant tenant, PublicId id) {
        return closeFeedback(tenant, id, null, null);
    }

    public Optional<FeedbackTicket> feedbackOf(ActiveTenant tenant, PublicId id) {
        return feedback.findByIdInTenant(tenant.tenantId(), id).map(FeedbackTicket::redacted);
    }

    /**
     * 关联私信证据前锁定工单行，必须在调用方事务内使用；结案 CAS 更新竞争同一行锁。
     */
    public Optional<FeedbackTicket> lockFeedbackForEvidenceLink(ActiveTenant tenant, PublicId id) {
        FeedbackTicket ticket = feedback.findByIdForUpdate(tenant.tenantId(), id).orElse(null);
        if (ticket == null) {
            return Optional.empty();
        }
        tenant.requireSameTenant(ticket.tenantId());
        return Optional.of(ticket.redacted());
    }

    // ------------------------------------------------------------------ 内部

    private Announcement loadAnnouncement(ActiveTenant tenant, PublicId id) {
        Announcement announcement = announcements.findById(id)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("公告不存在: " + id));
        tenant.requireSameTenant(announcement.tenantId());
        return announcement;
    }

    private AdSlot loadAdSlot(ActiveTenant tenant, PublicId id) {
        AdSlot slot = loadAdSlot(tenant.tenantId(), id);
        return slot;
    }

    private AdSlot loadAdSlot(long tenantId, PublicId id) {
        AdSlot slot = adSlots.findById(id).orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("广告位不存在: " + id));
        if (slot.tenantId() != tenantId) {
            throw ErrorCode.TENANT_MISMATCH.of("广告位 " + id + " 不属于当前学校");
        }
        return slot;
    }

    private FeedbackTicket loadFeedback(ActiveTenant tenant, PublicId id) {
        return feedback.findByIdInTenant(tenant.tenantId(), id)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("反馈工单不存在: " + id));
    }

    /** 只有服务端签发的角色可以进入运营写路径。 */
    private static void requireAdmin(ActiveTenant tenant, String action) {
        Objects.requireNonNull(tenant, "tenant");
        if (!tenant.isAdmin()) {
            throw ErrorCode.ACCESS_DENIED.of("执行 " + action + " 需要管理员角色");
        }
    }

    /** 学校读取范围：本校或显式授权的跨校视图。 */
    private static boolean canReadSchool(ViewerAccess viewer, long schoolId) {
        return viewer.activeTenantId() == schoolId;
    }

    /**
     * 业务动作自带留痕：动作码取自 {@link AdminAuditService.SensitiveAction}（编译器不允许游离字符串），
     * targetType 由调用方按真实表名给出——原先这里用 {@code action.split("_")[0]} 推导，
     * 于是 AD_SLOT_* 的目标类型被切成 "AD"，按 targetType 查的时候什么都查不到。
     */
    private void audit(AdminAuditService.SensitiveAction action, String targetType, ActiveTenant tenant,
                       PublicId targetId, String before, String after, String reason) {
        audit.append(new OperationAuditGateway.OperationAuditEntry(PublicId.random(), tenant.tenantId(),
                tenant.actorId(), tenant.role(), action.actionCode(), targetType, targetId, before, after, reason,
                null, null, null, time.now(), OperationAuditGateway.Outcome.ALLOWED));
    }

    private static void requirePaging(int limit) {
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw ErrorCode.VALIDATION_FAILED.of("分页大小必须在 1~" + MAX_PAGE_SIZE);
        }
    }

    private static void require(boolean condition, ErrorCode code, String detail) {
        if (!condition) {
            throw code.of(detail);
        }
    }

    /** {@code announcement.published} 负载。 */
    public record AnnouncementPublished(String announcementId, String title, long policyVersion) {
    }
}
