package com.feige.v2.web.rest.messaging;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.platform.notification.NotificationApplicationService;
import com.feige.v2.platform.port.NotificationPreferenceGateway.UserNotificationSettings;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户侧通知设置（契约 {@code GET/PUT /api/v2/users/notification-settings}）。
 *
 * <h2>口径</h2>
 * <ul>
 *   <li><b>全量提交</b>：PUT 提交完整 5 个开关 + 起止时间；客户端不做单字段补丁，
 *       与 profile-privacy 同型。</li>
 *   <li><b>默认全开</b>：无设置行时投影为 5 个 {@code true} + 空免打扰（"00:00"），
 *       与 {@link UserNotificationSettings#allOn()} 同口径。</li>
 *   <li><b>免打扰关闭</b>：{@code quietStart} 为 "00:00" 或起止相同即写空窗口，
 *       与列上 NULL 同语义；跨零点由 {@code start > end} 自解释。</li>
 *   <li><b>与细粒度退订集合分工</b>：本控制器只管总开关与免打扰时段，
 *       不动 {@code muted_kinds}（见 {@code V2NotificationPreferenceController}）。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v2/users/notification-settings")
public class V2UserNotificationSettingsController {

    private final NotificationApplicationService notifications;

    public V2UserNotificationSettingsController(NotificationApplicationService notifications) {
        this.notifications = notifications;
    }

    @GetMapping
    public NotificationSettingsView get(HttpServletRequest request) {
        return viewOf(notifications.userSettingsOf(tenant(request).actorId()));
    }

    @PutMapping
    public NotificationSettingsView update(@RequestBody NotificationSettingsUpdateRequest body,
                                           HttpServletRequest request) {
        if (body == null) {
            throw ErrorCode.VALIDATION_FAILED.of("通知设置请求体缺失");
        }
        var accountId = tenant(request).actorId();
        var saved = notifications.updateUserSettings(accountId,
                body.commentEnabled() == null || body.commentEnabled(),
                body.likeEnabled() == null || body.likeEnabled(),
                body.messageEnabled() == null || body.messageEnabled(),
                body.followEnabled() == null || body.followEnabled(),
                body.announcementEnabled() == null || body.announcementEnabled(),
                body.quietStart(), body.quietEnd());
        return viewOf(saved);
    }

    /** 契约 {@code UserNotificationSettings}。 */
    public record NotificationSettingsView(boolean commentEnabled, boolean likeEnabled, boolean messageEnabled,
                                          boolean followEnabled, boolean announcementEnabled,
                                          String quietStart, String quietEnd) {
    }

    /** 契约 {@code UserNotificationSettingsUpdateRequest}：布尔可空（缺省 true），时间为 "HH:mm"。 */
    public record NotificationSettingsUpdateRequest(Boolean commentEnabled, Boolean likeEnabled,
                                                   Boolean messageEnabled, Boolean followEnabled,
                                                   Boolean announcementEnabled,
                                                   String quietStart, String quietEnd) {
    }

    // ------------------------------------------------------------------ 私有

    private static ActiveTenant tenant(HttpServletRequest request) {
        return V2Requests.tenant(request);
    }

    private static NotificationSettingsView viewOf(UserNotificationSettings settings) {
        return new NotificationSettingsView(
                settings.commentEnabled(), settings.likeEnabled(), settings.messageEnabled(),
                settings.followEnabled(), settings.announcementEnabled(),
                settings.quietStart() == null ? "00:00" : settings.quietStart().toString(),
                settings.quietEnd() == null ? "00:00" : settings.quietEnd().toString());
    }
}
