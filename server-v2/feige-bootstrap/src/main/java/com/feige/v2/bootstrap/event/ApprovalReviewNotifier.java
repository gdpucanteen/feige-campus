package com.feige.v2.bootstrap.event;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.domain.MembershipStatus;
import com.feige.v2.identity.domain.TenantMembership;
import com.feige.v2.identity.port.TenantMembershipRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.platform.notification.NotificationApplicationService;
import com.feige.v2.platform.operation.ApprovalReminderPort;
import com.feige.v2.platform.operation.ApprovalRequest;
import com.feige.v2.platform.port.NotificationChannelConfigPort;

/**
 * 审批到达提醒（零新迁移，卡 #44）：把"这张审批单等你复核"写成复核人的**站内平台通知**。
 *
 * <p>与 {@code AdminSecurityAlertNotifier}（V91）同一形状：收件人解析要读身份上下文的
 * {@code tenant_membership}，而 {@code feige-platform} 看不见这张表，因此实现落在装配层。
 *
 * <p>三条口径：
 * <ol>
 *   <li><b>被提醒的人必须真有入口</b>：收件人谓词用 {@link ActorRole#canOperateMoney()}，
 *       与审批控制器 {@code V2AdminRequests.moneyOperator} 用的是同一枚角色判据。
 *       用"是不是管理员"另写一套，迟早出现"催一个投不了票的人来投票"。</li>
 *   <li><b>只提醒还能推动这张单的人</b>：申请人不得自审（{@code ApprovalRequest.decide} 直接拒），
 *       已经投过票的人也不该再被催——两者都在入参里排除掉。</li>
 *   <li><b>不外发</b>：{@code requestedChannels} 传空集，只落站内事实。订阅消息/短信/WS 三个
 *       外部渠道在本环境都是 {@code UnconfiguredNotificationChannelAdapter}（fail-closed 拒绝），
 *       申报一个永远会 drop 的渠道只会把"站内信已送达"和"外部触达失败"混成一片噪音；
 *       接真实渠道后要走 {@code notification_channel_config}（V111）按 kind 配模板，不在本卡。</li>
 * </ol>
 *
 * <p>幂等：唯一键 {@code uk_notification_dedupe (recipient_id, dedupe_key)}，
 * {@code dedupe_key = 申请人 : action : operation_approval : 审批单 id}——同一收件人对同一张单
 * 的同一触发原因只会有一条（重复调用被 {@code appendIfAbsent} 收成 false，不重复打扰）。
 * 两种触发原因用不同 action，因此"到达"与"还差一票"各留一条、互不覆盖。
 */
public final class ApprovalReviewNotifier implements ApprovalReminderPort {

    private static final Logger log = LoggerFactory.getLogger(ApprovalReviewNotifier.class);

    /** {@code notification.kind} 列宽 32；以 REMINDER 开头 ⇒ {@code categoryOf} 归入 REMINDER。 */
    public static final String KIND = "REMINDER_APPROVAL";

    /** 触发原因写进 dedupe_key 的 action 段（不是 kind），两种原因因此各自成键。 */
    public static final String ACTION_ARRIVAL = "APPROVAL_REVIEW_REQUESTED";
    public static final String ACTION_SECOND_VOTE = "APPROVAL_SECOND_VOTE_NEEDED";

    /** 与 V91 同一上限：超大租户逐人落通知会把管理端一次点击的尾延迟拉长。 */
    private static final int MAX_RECIPIENTS = 50;

    private final NotificationApplicationService notifications;
    private final TenantMembershipRepository memberships;
    private final NotificationChannelConfigPort channelConfig;

    public ApprovalReviewNotifier(NotificationApplicationService notifications,
                                  TenantMembershipRepository memberships) {
        this(notifications, memberships, null);
    }

    public ApprovalReviewNotifier(NotificationApplicationService notifications,
                                  TenantMembershipRepository memberships,
                                  NotificationChannelConfigPort channelConfig) {
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.memberships = Objects.requireNonNull(memberships, "memberships");
        this.channelConfig = channelConfig;
    }

    @Override
    public void notifyReviewers(ApprovalRequest request, Reason reason, List<PublicId> alreadyReviewed) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(reason, "reason");
        List<PublicId> reviewers = resolveReviewers(request, alreadyReviewed);
        if (reviewers.isEmpty()) {
            // 没有可提醒的人是事实（例如全校只剩申请人自己），不是失败：留一条 INFO 供复盘，
            // 但不谎称已提醒。
            log.info("审批提醒无可用收件人 approvalId={} tenantId={} reason={}",
                    request.id(), request.tenantId(), reason);
            return;
        }
        String action = reason == Reason.ARRIVAL ? ACTION_ARRIVAL : ACTION_SECOND_VOTE;
        String title = buildTitle(request, reason);
        String body = buildBody(request, reason);
        int failed = 0;
        for (PublicId reviewerId : reviewers) {
            try {
                notifications.notifyRecipient(new NotificationApplicationService.NotificationCommand(
                        request.tenantId(), reviewerId, request.requestedBy(), action, KIND,
                        "operation_approval", request.id(), null,
                        "approval-review:" + request.id().value() + ":" + reason.name(),
                        title, body, null, null, null,
                        NotificationRequestedChannels.forKind(channelConfig, KIND, false),
                        null, null));
            } catch (RuntimeException ex) {
                // 逐收件人隔离：一个人写不进去不该让后面几个复核人静默收不到。
                // 调用方（ApprovalApplicationService）已经在这一层之外再兜一次，审批写入不受影响。
                failed++;
                log.warn("审批提醒单个收件人投递失败 approvalId={} reason={} recipientIndex={}",
                        request.id(), reason, reviewerId.value(), ex);
            }
        }
        if (failed > 0) {
            log.warn("审批提醒部分失败 approvalId={} reason={} 收件人={} 失败={}",
                    request.id(), reason, reviewers.size(), failed);
        }
    }

    /** 生效中 + 有资金操作资格 + 本校（或平台全域），再去掉申请人与已投票者，按会员表顺序去重截断。 */
    private List<PublicId> resolveReviewers(ApprovalRequest request, List<PublicId> alreadyReviewed) {
        if (request.tenantId() <= 0) {
            return List.of();
        }
        Set<PublicId> excluded = new java.util.HashSet<>();
        if (request.requestedBy() != null) {
            excluded.add(request.requestedBy());
        }
        if (alreadyReviewed != null) {
            alreadyReviewed.stream().filter(Objects::nonNull).forEach(excluded::add);
        }
        Map<PublicId, Boolean> distinct = new LinkedHashMap<>();
        for (TenantMembership m : memberships.listBySchool(request.tenantId(), MAX_RECIPIENTS)) {
            if (m.status() != MembershipStatus.ACTIVE) {
                continue;
            }
            ActorRole role = m.role();
            boolean inScope = role != null && role.canOperateMoney()
                    && (m.platformWide() || m.schoolId() == request.tenantId());
            if (inScope && !excluded.contains(m.accountId())) {
                distinct.putIfAbsent(m.accountId(), Boolean.TRUE);
            }
            if (distinct.size() >= MAX_RECIPIENTS) {
                break;
            }
        }
        return List.copyOf(distinct.keySet());
    }

    private static String buildTitle(ApprovalRequest request, Reason reason) {
        String lead = reason == Reason.ARRIVAL ? "新的审批单待复核（需 " : "审批单还差一票（已投 ";
        return lead + request.approvedCount() + "/" + request.requiredApprovals() + " 票）";
    }

    /**
     * 正文只带复核所必需的四格事实（动作、目标、金额、票数）与申请理由，回指审批中心。
     * 申请理由本来就是申请人写给复核人看的，管理端审批详情页同样下发这一格，不构成额外披露。
     */
    private static String buildBody(ApprovalRequest request, Reason reason) {
        StringBuilder text = new StringBuilder();
        text.append(reason == Reason.ARRIVAL
                ? "有一张审批单已进入待复核，需要你或其他复核人表态。"
                : "这张审批单已收到一票，还差一票才能执行。");
        text.append(" 动作 ").append(safe(request.action()))
                .append(" · 目标 ").append(safe(request.targetType())).append(':').append(
                        request.targetId() == null ? "-" : request.targetId().value())
                .append(" · 金额 ").append(amountText(request.amountMinor(), request.currency()))
                .append(" · 票数 ").append(request.approvedCount()).append('/')
                .append(request.requiredApprovals())
                .append(" · 有效期至 ").append(request.expiresAt())
                .append("。");
        String reason_ = request.reason();
        if (reason_ != null && !reason_.isBlank()) {
            text.append(" 申请理由：").append(truncate(reason_.trim(), 160)).append("。");
        }
        text.append(" 请到管理后台审批中心处理；这是站内提醒，不替代待复核角标。");
        return text.toString();
    }

    /**
     * 金额口径与项目一致：最小货币单位 + 币种，只在能确定是人民币时才打 ¥。
     * 臆造一个货币符号比少写一个符号危险得多。
     */
    private static String amountText(Long amountMinor, String currency) {
        if (amountMinor == null) {
            return "未附金额";
        }
        if (currency == null || currency.isBlank()) {
            return amountMinor + " 最小货币单位（未记币种）";
        }
        if (Money.CNY.equals(currency)) {
            return "¥" + Money.ofMinor(amountMinor, currency).decimal().toPlainString();
        }
        return amountMinor + " " + currency + "(最小单位)";
    }

    private static String safe(String value) {
        return value == null || value.isBlank() ? "-" : value;
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max) + "…";
    }
}
