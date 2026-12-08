package com.feige.v2.social.application;

import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.domain.Appeal;
import com.feige.v2.social.domain.Comment;
import com.feige.v2.social.domain.CommentStatus;
import com.feige.v2.social.domain.Notification;

/**
 * 内容治理申诉用例（W2-I-P1-002 收口，2026-11-15）。
 * （完整 javadoc 见 feige-social 包内既有同类服务；分段补全。）
 */
public final class AppealApplicationService {

    private final com.feige.v2.social.port.AppealRepository appeals;
    private final com.feige.v2.social.port.CommentRepository comments;
    private final com.feige.v2.social.port.ContentAccessQueryPort contentAccess;
    private final NotificationApplicationService notifications;
    private final com.feige.v2.kernel.time.TimeProvider time;
    private final com.feige.v2.kernel.tx.UnitOfWork unitOfWork;

    public AppealApplicationService(com.feige.v2.social.port.AppealRepository appeals,
                                    com.feige.v2.social.port.CommentRepository comments,
                                    com.feige.v2.social.port.ContentAccessQueryPort contentAccess,
                                    NotificationApplicationService notifications,
                                    com.feige.v2.kernel.time.TimeProvider time,
                                    com.feige.v2.kernel.tx.UnitOfWork unitOfWork) {
        this.appeals = Objects.requireNonNull(appeals, "appeals");
        this.comments = Objects.requireNonNull(comments, "comments");
        this.contentAccess = Objects.requireNonNull(contentAccess, "contentAccess");
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.time = time;
        this.unitOfWork = unitOfWork;
    }

    /** 申诉受理回执：@param created false = 已有 OPEN 申诉（重放语义，返回既有行）。 */
    public record Filed(com.feige.v2.social.domain.Appeal appeal, boolean created) {
    }

    /** 裁决结果：@param reversal 非空 = 成立且需要调用方执行反转动作（Web 层编排 moderate/unfold）。 */
    public record Decision(com.feige.v2.social.domain.Appeal appeal, java.util.Optional<Reversal> reversal) {
    }

    /** 反转指令：Web 层据此调用内容/评论治理（social 域不 import feige-content）。 */
    public enum Reversal {
        /** 内容 HIDDEN → moderate(UNHIDE)（无 APPROVED 结论自动回 UNDER_REVIEW 重审）。 */
        UNHIDE_CONTENT,
        /** 内容 collapsed → moderate(EXPAND)。 */
        EXPAND_CONTENT,
        /** 评论 HIDDEN_BY_REPORT → unfold。 */
        UNFOLD_COMMENT
    }

    /** 申诉行对外视图（作者/管理端共用形状；decidedBy 只给管理端）。 */
    public record AppealView(com.feige.v2.kernel.id.PublicId appealId, String targetType,
                             com.feige.v2.kernel.id.PublicId targetId, com.feige.v2.kernel.id.PublicId appellantId,
                             String originalState, String reason, String status,
                             java.util.Optional<java.time.Instant> decidedAt,
                             java.util.Optional<String> decisionReason,
                             java.time.Instant dueAt, java.time.Instant createdAt) {
    }

    /** 作者提交申诉：验证本人作者 + 目标处于可申诉治理态；OPEN 唯一（重复提交转重放读回）。 */
    public Filed file(SocialCommandContext ctx, String rawTargetType, com.feige.v2.kernel.id.PublicId targetId,
                      String reason) {
        com.feige.v2.social.domain.Appeal.TargetType targetType =
                com.feige.v2.social.domain.Appeal.TargetType.valueOf(rawTargetType);
        return unitOfWork.inTransaction(() -> {
            long tenantId = tenantOf(ctx, targetId, targetType);
            verifyGovernedAndOwned(ctx, targetId, targetType);
            Optional<com.feige.v2.social.domain.Appeal> existing =
                    appeals.findOpenByTarget(tenantId, targetType, targetId);
            if (existing.isPresent()) {
                return new Filed(existing.get(), false);
            }
            String originalState = originalStateOf(targetId, targetType);
            com.feige.v2.social.domain.Appeal appeal = com.feige.v2.social.domain.Appeal.open(
                    com.feige.v2.kernel.id.PublicId.random(), tenantId, targetType, targetId,
                    ctx.actorId(), originalState, reason, time.now());
            try {
                appeals.insert(appeal);
            } catch (com.feige.v2.kernel.error.V2Exception conflict) {
                // 生成列唯一键压并发双开：读回既有 OPEN 行转重放（与收藏夹 create 同语义）。
                com.feige.v2.social.domain.Appeal raced = appeals.findOpenByTarget(tenantId, targetType, targetId)
                        .orElseThrow(() -> conflict);
                return new Filed(raced, false);
          }
            return new Filed(appeal, true);
        });
    }

    /** 租户 = 目标的归属租户（内容经治理事实、评论经聚合行），跨校申诉在受理前即拒。 */
    private long tenantOf(SocialCommandContext ctx, com.feige.v2.kernel.id.PublicId targetId,
                          com.feige.v2.social.domain.Appeal.TargetType targetType) {
        long tenantId = switch (targetType) {
            case CONTENT -> contentAccess.tenantOf(targetId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("内容不存在"));
            case COMMENT -> comments.findById(targetId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("评论不存在")).tenantId();
        };
        ctx.tenant().requireSameTenant(tenantId);
        return tenantId;
    }

    /**
     * 可申诉治理态验证：内容 = 本人作者 + (HIDDEN 或 collapsed)；评论 = 本人作者 + HIDDEN_BY_REPORT
     * （DELETED 终态如实 400——状态机无出边，反转无路可走，作者重发即可）。
     */
    private void verifyGovernedAndOwned(SocialCommandContext ctx, com.feige.v2.kernel.id.PublicId targetId,
                                        com.feige.v2.social.domain.Appeal.TargetType targetType) {
        switch (targetType) {
            case CONTENT -> {
                com.feige.v2.social.port.ContentAccessQueryPort.ContentGovernanceFact fact =
                        contentAccess.governanceFactOf(targetId)
                                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("内容不存在"));
                if (!fact.authorId().equals(ctx.actorId())) {
                    throw ErrorCode.ACCESS_DENIED.of("只有作者可以对自己的内容提交申诉");
                }
                if (!fact.hidden() && !fact.collapsed()) {
                    throw ErrorCode.VALIDATION_FAILED.of("该内容当前不在可申诉的治理状态（隐藏/折叠）");
                }
            }
            case COMMENT -> {
                com.feige.v2.social.domain.Comment comment = comments.findById(targetId)
                        .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("评论不存在"));
                if (!comment.authorId().equals(ctx.actorId())) {
                    throw ErrorCode.ACCESS_DENIED.of("只有作者可以对自己的评论提交申诉");
                }
                if (comment.status() == CommentStatus.DELETED) {
                    throw ErrorCode.VALIDATION_FAILED.of("已删除评论不受理申诉");
                }
                if (comment.status() != CommentStatus.HIDDEN_BY_REPORT) {
                    throw ErrorCode.VALIDATION_FAILED.of("该评论当前不在可申诉的治理状态（举报折叠）");
                }
            }
        }
    }

    /** originalState 快照：内容取 state/collapsed 维度词，评论取聚合状态词。 */
    private String originalStateOf(com.feige.v2.kernel.id.PublicId targetId,
                                   com.feige.v2.social.domain.Appeal.TargetType targetType) {
        return switch (targetType) {
            case CONTENT -> {
                var fact = contentAccess.governanceFactOf(targetId).orElseThrow();
                yield fact.hidden() ? "HIDDEN" : "COLLAPSED";
            }
            case COMMENT -> comments.findById(targetId).orElseThrow().status().name();
        };
    }

    /** 管理端裁决：终态守卫在聚合内；成立时给调用方反转指令（Web 层编排治理动作）。 */
    public Decision decide(SocialCommandContext ctx, com.feige.v2.kernel.id.PublicId appealId,
                           boolean upheld, String reason) {
        if (!ctx.administrative()) {
            throw new V2Exception(ErrorCode.ACCESS_DENIED, "只有管理员可裁决申诉");
        }
        return unitOfWork.inTransaction(() -> {
            Appeal appeal = appeals.findById(appealId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("申诉不存在"));
            ctx.tenant().requireSameTenant(appeal.tenantId());
            long expected = appeal.version();
            appeal.decide(upheld, ctx.actorId(), reason, time.now());
            appeals.update(appeal, expected);
            notifyAppellant(appeal, upheld, reason);
            return new Decision(appeal, upheld ? java.util.Optional.of(reversalOf(appeal))
                    : java.util.Optional.empty());
        });
    }

    /** 裁决成立时的反转指令：内容按提交时快照给 UNHIDE/EXPAND，评论给 UNFOLD。 */
    private static Reversal reversalOf(Appeal appeal) {
        return switch (appeal.targetType()) {
            case CONTENT -> "HIDDEN".equals(appeal.originalState()) ? Reversal.UNHIDE_CONTENT
                    : Reversal.EXPAND_CONTENT;
            case COMMENT -> Reversal.UNFOLD_COMMENT;
        };
    }

    /**
     * 裁决结果触达作者（SYSTEM，route=我的帖子；dedupe 键按申诉 ID，重放只落一条）。
     * 结论性文案与举报结果通知同一口径（结论在标题里说清，理由只作摘要）。
     */
    private void notifyAppellant(Appeal appeal, boolean upheld, String reason) {
        // 结论型标题由 action 生成；reason 只作裁决摘要，当前通知事实不持久化正文。
        notifications.issue(new NotificationApplicationService.Issuance(
                appeal.appellantId(), null, Notification.NotificationAction.SYSTEM,
                Notification.NotificationTargetType.CONTENT, appeal.targetId(), null, appeal.tenantId(),
                "appeal:decision:" + appeal.id().value(), null, null, null,
                "/v2/pages/my-posts/index"));
    }

    /** 本人申诉游标列表：归属只取签名账号（不接受查询参数指定他人）。
     *  读语义签名（2026-11-19 修复）：GET 无幂等键，收"命令上下文"会在 Web 层 NPE→500。 */
    public CursorPage<AppealView> listMine(long tenantId, PublicId actorId, String cursor, int limit) {
        int bounded = Math.max(1, Math.min(limit, 50));
        CursorPage<Appeal> page = appeals.pageByAppellant(tenantId, actorId, cursor, bounded);
        return new CursorPage<>(page.items().stream().map(AppealApplicationService::viewOf).toList(),
                page.nextCursor(), page.hasMore());
    }

    /** 管理端 OPEN 队列：due_at 升序（最紧 SLA 在前）。管理员闸在 Web 层（与其它 timeline 链一致）。
     *  读语义签名（2026-11-19 修复）：同 {@link #listMine}。 */
    public CursorPage<AppealView> adminQueue(long tenantId, String cursor, int limit) {
        int bounded = Math.max(1, Math.min(limit, 50));
        CursorPage<Appeal> page = appeals.pageOpenByDue(tenantId, cursor, bounded);
        return new CursorPage<>(page.items().stream().map(AppealApplicationService::viewOf).toList(),
                page.nextCursor(), page.hasMore());
    }

    /** 单条申诉（管理端裁决前查看；管理员闸在 Web 层）。读语义签名（2026-11-19 修复）。 */
    public Optional<AppealView> adminGet(long tenantId, com.feige.v2.kernel.id.PublicId appealId) {
        return appeals.findById(appealId)
                .filter(appeal -> appeal.tenantId() == tenantId)
                .map(AppealApplicationService::viewOf);
    }

    /** 领域行 → 视图（Web 层写回执映射用；读取路径内部已用）。 */
    public static AppealView viewOf(Appeal appeal) {
        return new AppealView(appeal.id(), appeal.targetType().name(), appeal.targetId(),
                appeal.appellantId(), appeal.originalState(), appeal.reason(), appeal.status().name(),
                appeal.decidedAt(), appeal.decisionReason(), appeal.dueAt(), appeal.createdAt());
    }
}
