package com.feige.v2.bootstrap.event;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import tools.jackson.databind.JsonNode;

import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.notification.NotificationApplicationService;
import com.feige.v2.platform.notification.NotificationDelivery;
import com.feige.v2.platform.operation.Announcement;
import com.feige.v2.platform.port.AdminPushTargetGateway;
import com.feige.v2.platform.port.AnnouncementRepository;
import com.feige.v2.platform.push.AdminPushTask;

/**
 * {@code announcement.published}（feige.v2.notify.queue）→ 本校租户级站内通知扇出。
 *
 * <p>这是 2026-12-19 产品确认（选项 A）的公告通知闭环：公告发布事件不再因为“没有登记处理器”
 * 落 INBOX 死信。扇出范围：
 * <ul>
 *   <li>仅向公告所属租户（{@code envelope.tenantId()} 必须与公告 {@code tenantId} 一致）的
 *       有效账号（{@link AdminPushTargetGateway} 的 {@code TYPE_ALL} 口径：ACTIVE 且未删除、
 *       有归属学校）；</li>
 *   <li>{@code audience=VERIFIED_ONLY} 时，只发给当前在本校持有有效学生认证的收件人
 *       （{@link StudentVerificationApplicationService#verifiedAtSchool}）；</li>
 *   <li>{@code audience=ALL} 时发本校有效账号（含未认证）；</li>
 *   <li>通知 kind 使用渠道配置已登记的 {@code SYSTEM_ANNOUNCEMENT}，动作 {@code ANNOUNCEMENT}；
 *       站内通知事实由 {@link NotificationApplicationService#notifyRecipient} 必达落库；用户关闭
 *       公告总开关（{@code announcementEnabled=false}）时由通知服务按 kind 退订偏好自动 suppress；
 *       免打扰（quiet hours）由通知服务既有的延迟策略处理；</li>
 *   <li>幂等：每个公告 × 每个收件人的通知 dedupe key 固定为
 *       {@code system:ANNOUNCEMENT:ANNOUNCEMENT:<announcementId>}，事件重投/Inbox 重试不会重复落事实；
 *       单事件 sourceEventId 固定为 {@code announcement-published:<announcementId>}；</li>
 *   <li>单个收件人异常不中断其余收件人；整批结束后若存在 failed，抛出可重试异常，由 Inbox 模板按
 *       重试/死信纪律收敛（已成功收件人再次执行只命中 duplicate）；</li>
 *   <li>公告已撤回/已过期时不再发送（避免延迟消费的事件给已下线公告扩散通知）。</li>
 * </ul>
 */
public class AnnouncementPublishedNotificationHandler {

    public static final String ACTION = "ANNOUNCEMENT";
    public static final String KIND = "SYSTEM_ANNOUNCEMENT";
    public static final String TARGET_TYPE = "ANNOUNCEMENT";
    private static final String ROUTE = "/v2/pages/campus/index";
    private static final String SOURCE_EVENT_PREFIX = "announcement-published:";
    private static final int BATCH_SIZE = 100;
    private static final int TITLE_MAX = 120;
    private static final Logger LOG = LoggerFactory.getLogger(AnnouncementPublishedNotificationHandler.class);

    private final AnnouncementRepository announcements;
    private final AdminPushTargetGateway recipients;
    private final StudentVerificationApplicationService verifications;
    private final NotificationApplicationService notifications;
    private final TimeProvider time;

    public AnnouncementPublishedNotificationHandler(AnnouncementRepository announcements,
                                                   AdminPushTargetGateway recipients,
                                                   StudentVerificationApplicationService verifications,
                                                   NotificationApplicationService notifications,
                                                   TimeProvider time) {
        this.announcements = Objects.requireNonNull(announcements, "announcements");
        this.recipients = Objects.requireNonNull(recipients, "recipients");
        this.verifications = Objects.requireNonNull(verifications, "verifications");
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.time = Objects.requireNonNull(time, "time");
    }

    public String onAnnouncementPublished(DomainEventEnvelope<?> envelope) {
        long tenantId = EventPayloads.requireTenant(envelope);
        JsonNode payload = EventPayloads.payloadOf(envelope);
        PublicId announcementId = EventPayloads.requirePublicId(payload, "announcementId");
        EventPayloads.requireText(payload, "title");
        Announcement announcement = announcements.findById(announcementId)
                .orElseThrow(() -> ErrorCode.VALIDATION_FAILED
                        .of("announcement.published 引用的公告不存在: " + announcementId.value()));
        if (announcement.tenantId() != tenantId) {
            throw ErrorCode.VALIDATION_FAILED
                    .of("announcement.published 租户与公告归属不一致: " + announcementId.value());
        }
        if (!Announcement.PUBLISHED.equals(announcement.state())) {
            return "announcement-published:skipped-not-published:" + announcement.state();
        }
        Instant now = time.now();
        if (announcement.expireAt() != null && !announcement.expireAt().isAfter(now)) {
            return "announcement-published:skipped-expired";
        }

        String title = truncate(announcement.title(), TITLE_MAX);
        String body = announcement.body();
        String sourceEventId = SOURCE_EVENT_PREFIX + announcementId.value();
        boolean verifiedOnly = Announcement.AUDIENCE_VERIFIED_ONLY.equals(announcement.audience());
        Set<NotificationDelivery.Channel> channels = Set.of(
                NotificationDelivery.Channel.WECHAT_SUBSCRIBE,
                NotificationDelivery.Channel.WECHAT_OFFICIAL);
        AdminPushTargetGateway.Filter filter = new AdminPushTargetGateway.Filter(
                AdminPushTask.TYPE_ALL, tenantId, Set.of(), Set.of());

        int delivered = 0;
        int skipped = 0;
        int failed = 0;
        PublicId cursor = null;
        while (true) {
            List<AdminPushTargetGateway.Recipient> batch = recipients.listBatch(filter, cursor, BATCH_SIZE);
            if (batch.isEmpty()) {
                break;
            }
            for (AdminPushTargetGateway.Recipient recipient : batch) {
                if (verifiedOnly
                        && !verifications.verifiedAtSchool(recipient.accountId(), tenantId)) {
                    skipped++;
                    continue;
                }
                try {
                    NotificationApplicationService.NotificationOutcome outcome =
                            notifications.notifyRecipient(new NotificationApplicationService.NotificationCommand(
                                    tenantId, recipient.accountId(), null, ACTION, KIND, TARGET_TYPE,
                                    announcementId, null, sourceEventId, title, body, ROUTE, null, null,
                                    channels, envelope.traceId(), null));
                    switch (outcome.status()) {
                        case SENT, IN_APP_ONLY -> delivered++;
                        case SUPPRESSED, DUPLICATE -> skipped++;
                    }
                } catch (RuntimeException ex) {
                    failed++;
                    LOG.warn("公告扇出单收件人失败（announcement={} recipient={}）: {}",
                            announcementId.value(), recipient.accountId().value(), ex.getMessage(), ex);
                }
            }
            cursor = batch.get(batch.size() - 1).accountId();
            if (batch.size() < BATCH_SIZE) {
                break;
            }
        }
        if (failed > 0) {
            // 已成功收件人重跑只会命中 dedupeKey/DUPLICATE；失败者重试，不丢整批。
            throw new IllegalStateException("公告扇出存在失败收件人: failed=" + failed
                    + " announcement=" + announcementId.value());
        }
        return "announcement-published:delivered=" + delivered + ",skipped=" + skipped;
    }

    private static String truncate(String value, int max) {
        String text = value == null ? "" : value.strip();
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }
}
