package com.feige.v2.web.rest.messaging;

import java.util.List;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.platform.notification.NotificationApplicationService;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 通知退订偏好（契约 {@code GET/PUT /api/v2/notification-preferences}，论坛 B9 设置页）。
 *
 * <h2>口径</h2>
 * <ul>
 *   <li><b>全量替换</b>：PUT 提交完整退订集合（与 profile-privacy 同型），客户端不做单字段补丁；
 *       空数组 = 恢复全部接收。</li>
 *   <li><b>值域在服务内判定</b>：只允许退订论坛互动与二手可选提醒；事务订单、REPORT、DIRECT_MESSAGE、
 *       SYSTEM 等必要通知不可退订（见 {@link NotificationApplicationService#MUTEABLE_KIND_ORDER}），
 *       未知值 400 而不是过滤。</li>
 *   <li><b>静默闭环</b>：退订后 social 侧 {@code issue()} 经 NotificationMuteQueryPort 不再落行、
 *       不推渠道；本控制器只管偏好事实本身。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v2/notification-preferences")
public class V2NotificationPreferenceController {

    private final NotificationApplicationService preferences;

    public V2NotificationPreferenceController(NotificationApplicationService preferences) {
        this.preferences = preferences;
    }

    @GetMapping
    public NotificationPreferenceView get(HttpServletRequest request) {
        return viewOf(preferences.mutedKindsOf(tenant(request).actorId()));
    }

    @PutMapping
    public NotificationPreferenceView update(@RequestBody NotificationPreferenceUpdateRequest body,
                                             HttpServletRequest request) {
        if (body == null || body.mutedKinds() == null) {
            throw ErrorCode.VALIDATION_FAILED.of("mutedKinds 必填（全量替换，空数组 = 恢复全部接收）");
        }
        var accountId = tenant(request).actorId();
        preferences.updateMutedKinds(accountId, body.mutedKinds());
        return viewOf(preferences.mutedKindsOf(accountId));
    }

    /** 契约 {@code NotificationPreference}：退订集合按固定顺序投影，方便客户端稳定渲染。 */
    public record NotificationPreferenceView(List<String> mutedKinds) {
    }

    /** 契约 {@code NotificationPreferenceUpdateRequest}。 */
    public record NotificationPreferenceUpdateRequest(List<String> mutedKinds) {
    }

    // ------------------------------------------------------------------ 私有

    private static ActiveTenant tenant(HttpServletRequest request) {
        return V2Requests.tenant(request);
    }

    private static NotificationPreferenceView viewOf(List<String> mutedKinds) {
        return new NotificationPreferenceView(List.copyOf(mutedKinds));
    }
}
