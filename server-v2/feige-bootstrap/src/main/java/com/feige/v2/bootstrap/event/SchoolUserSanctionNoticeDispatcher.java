package com.feige.v2.bootstrap.event;

import com.feige.v2.identity.port.SchoolUserSanctionNoticeRepository;
import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.notification.NotificationApplicationService;
import com.feige.v2.platform.notification.NotificationDelivery;
import java.util.Set;

/** Persistent, at-least-once dispatch of a本人 sanction receipt into the notification fact stream. */
public final class SchoolUserSanctionNoticeDispatcher {

    private final SchoolUserSanctionNoticeRepository outbox;
    private final NotificationApplicationService notifications;
    private final TimeProvider time;

    public SchoolUserSanctionNoticeDispatcher(SchoolUserSanctionNoticeRepository outbox,
            NotificationApplicationService notifications, TimeProvider time) {
        this.outbox = outbox;
        this.notifications = notifications;
        this.time = time;
    }

    @org.springframework.scheduling.annotation.Scheduled(fixedDelayString = "${feige.school-sanction-notice.interval-ms:5000}")
    public void dispatch() {
        outbox.materializeExpired(time.now(), 100);
        for (var notice : outbox.pending(100)) {
            try {
                if ("CORRUPT_PAYLOAD".equals(notice.operation())) {
                    outbox.failed(notice.id(), "CORRUPT_PAYLOAD", time.now());
                    continue;
                }
                String event = switch (notice.operation()) {
                    case "CREATED" -> "已创建";
                    case "REVOKED" -> "已解除";
                    case "APPEAL_UPHELD" -> "申诉成立，处分已解除";
                    case "APPEAL_REJECTED" -> "申诉未通过，处分继续生效";
                    case "EXPIRED" -> "已到期";
                    default -> throw new IllegalStateException("未知的学校个人处分通知操作");
                };
                String actionLabels = notice.actionKeys().stream().map(BusinessAction::fromKey)
                        .map(action -> action.label).sorted().collect(java.util.stream.Collectors.joining("、"));
                String body = "学校对你的个人处分" + event + "。限制动作：" + actionLabels
                        + "。原因：" + notice.publicReason() + "。生效时间：" + notice.startsAt()
                        + (notice.endsAt() == null ? "，永久有效。" : "，结束时间：" + notice.endsAt() + "。")
                        + appealOutcome(notice);
                notifications.notifyRecipient(new NotificationApplicationService.NotificationCommand(
                        notice.tenantId(), notice.recipientId(), null, "school.sanction." + notice.operation().toLowerCase(),
                        "SCHOOL_USER_SANCTION", "school_sanction", notice.sanctionId(), null,
                        notice.id().value(), "学校个人处分" + event, body,
                        "/v2/pages/sanctions/index", notice.id(), null,
                        Set.of(NotificationDelivery.Channel.WEBSOCKET, NotificationDelivery.Channel.WECHAT_SUBSCRIBE,
                                NotificationDelivery.Channel.WECHAT_OFFICIAL), notice.id().value(), notice.id().value()));
                outbox.delivered(notice.id(), time.now());
            } catch (RuntimeException failure) {
                String code = failure instanceof V2Exception error ? error.errorCode().name() : "INTERNAL_ERROR";
                outbox.failed(notice.id(), code, time.now());
            }
        }
    }

    private static String appealOutcome(SchoolUserSanctionNoticeRepository.Notice notice) {
        if ("APPEAL_UPHELD".equals(notice.operation()) || "APPEAL_REJECTED".equals(notice.operation())) {
            return "本人结果：" + notice.reviewReason() + "。";
        }
        return "你可以查看本人回执并提交申诉。";
    }
}
