package com.feige.v2.platform.operation;

import java.util.List;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.platform.notification.NotificationApplicationService;
import com.feige.v2.platform.notification.NotificationDelivery;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 活动取消后的报名人通知（V160）。
 *
 * <p>活动取消会同时作废报名、释放座位并登记退款；此前用户只能通过列表状态变化自己发现，
 * 没有一条主动告知。本类只负责“取消已提交之后的通知扇出”，不参与取消事务：
 * 通知失败不得回滚已经成立的取消事实，因此由控制器在 {@code afterCommit} 调用。
 *
 * <p>kind/action 使用独立词表 {@code ACTIVITY_CANCELLED}：它是交易性告知，不是运营公告，
 * 不能被用户的“公告免打扰”开关吞掉。{@code NotificationApplicationService} 的可退订集合
 * 只含社交互动类型，本类型不在其中，因此站内信事实必落。
 *
 * <p>渠道默认走站内信 + WS + 微信订阅/服务号；微信模板未配置时由渠道适配器 fail-closed
 * 降级为仅站内信，不伪装送达。路由是固定校园页：活动已取消，打开详情没有可操作内容。
 */
public final class ActivityCancellationNotifier {

    private static final Logger log = LoggerFactory.getLogger(ActivityCancellationNotifier.class);

    public static final String KIND = "ACTIVITY_CANCELLED";
    public static final String ACTION = "ACTIVITY_CANCELLED";
    public static final String ROUTE = "/v2/pages-trade/campus/index";

    private final NotificationApplicationService notifications;

    public ActivityCancellationNotifier(NotificationApplicationService notifications) {
        this.notifications = Objects.requireNonNull(notifications, "notifications");
    }

    /**
     * 给每条已作废的报名发一条“活动已取消”。返回真正落了站内事实（或已存在同键事实）的条数。
     *
     * <p>单条失败只记录并继续：通知是取消后的旁路副作用，不能让一个账号的通知异常
     * 把其余报名人的告知一起吞掉；调用方据此可观测“应该通知多少人、实际成功多少”。
     */
    public int notifyCancelled(ActiveTenant admin, Activity activity, List<ActivitySignup> cancelled,
                               String traceId) {
        Objects.requireNonNull(admin, "admin");
        Objects.requireNonNull(activity, "activity");
        if (cancelled == null || cancelled.isEmpty()) {
            return 0;
        }
        int notified = 0;
        for (ActivitySignup signup : cancelled) {
            if (signup == null) {
                continue;
            }
            try {
                NotificationApplicationService.NotificationOutcome outcome = notifications.notifyRecipient(
                        new NotificationApplicationService.NotificationCommand(
                                activity.tenantId(), signup.accountId(), admin.actorId(), ACTION, KIND,
                                "activity", activity.id(), null,
                                // 每条报名一个稳定事件键：同一活动重复取消不会给同一个人再造一条事实。
                                "activity-cancelled:" + activity.id().value() + ":" + signup.id().value(),
                                "活动已取消", bodyOf(activity), ROUTE,
                                null, null,
                                Set.of(NotificationDelivery.Channel.WEBSOCKET,
                                        NotificationDelivery.Channel.WECHAT_SUBSCRIBE,
                                        NotificationDelivery.Channel.WECHAT_OFFICIAL),
                                traceId, null));
                if (outcome.businessSafe()) {
                    notified++;
                }
            } catch (RuntimeException ex) {
                log.warn("活动取消通知失败 activityId={} accountId={}，取消事实不回滚: {}",
                        activity.id().value(), signup.accountId().value(), ex.getMessage());
            }
        }
        if (notified < cancelled.size()) {
            log.warn("活动取消通知部分未送达 activityId={} 报名={} 通知成功={}",
                    activity.id().value(), cancelled.size(), notified);
        }
        return notified;
    }

    private static String bodyOf(Activity activity) {
        return "你报名的活动「" + activity.title() + "」已被取消，报名已作废；如已支付，退款将原路退回。";
    }
}
