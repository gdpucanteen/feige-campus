package com.feige.v2.web.rest.messaging;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.social.application.ProfilePrivacyApplicationService;
import com.feige.v2.social.domain.ProfilePrivacySettings;
import com.feige.v2.social.domain.ProfilePrivacySettings.DirectMessagePolicy;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 个人隐私设置（契约 {@code GET/PUT /api/v2/profile-privacy}）。
 *
 * <p>交付层只有两件事：把已验签租户与登录人交给用例，把领域值翻成契约形状。
 * 默认值、部分提交的合并、版本号 CAS 全在 {@link ProfilePrivacyApplicationService}——
 * 尤其"未提交字段沿用现值"不许在这里补一份，两处真源迟早漂移。
 *
 * <p><b>本设置不是只有本页在读</b>：{@code directMessagePolicy} 是私信准入的判据，执行点在
 * {@code DirectMessageApplicationService#open}（发送与建会话的共同必经入口）。因此这里写下的
 * {@code NONE} 会立刻让老会话也停止投递，设置页与行为之间没有"只改显示"的落差。
 *
 * <p>两条路由都要求登录：匿名在 {@code V2AuthenticationFilter} 就 401；进到方法里的再由
 * {@link V2Requests#tenant} 复核已验签租户。设置只属于登录人自己——请求里没有账号参数可传，
 * 因此不存在"改他人设置"的入口。
 */
@RestController
@RequestMapping("/api/v2/profile-privacy")
public class V2ProfilePrivacyController {

    private final ProfilePrivacyApplicationService profilePrivacy;

    public V2ProfilePrivacyController(ProfilePrivacyApplicationService profilePrivacy) {
        this.profilePrivacy = Objects.requireNonNull(profilePrivacy, "profilePrivacy");
    }

    @GetMapping
    public ProfilePrivacy current(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        return viewOf(profilePrivacy.current(actor.tenantId(), actor.actorId()));
    }

    @PutMapping
    public ProfilePrivacy update(@RequestBody @Valid ProfilePrivacyUpdateRequest body, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        // 契约 minProperties: 1：空对象是客户端缺陷，不能和"服务端能力缺失"混成同一个答案。
        if (!body.carriesAnySetting()) {
            throw ErrorCode.VALIDATION_FAILED.of("profile-privacy 更新至少要提交一项设置");
        }
        return viewOf(profilePrivacy.update(actor.tenantId(), actor.actorId(), body.toPatch()));
    }

    /** 契约 {@code ProfilePrivacy}：与 {@code ProfilePrivacySettings} 字段同名。 */
    public record ProfilePrivacy(DirectMessagePolicy directMessagePolicy, boolean showFollowingList,
                                boolean showFavoritesList, boolean showWalletEntry, boolean allowSearchIndexing,
                                boolean showCampusBadge, Instant updatedAt) {
    }

    /** 契约 {@code ProfilePrivacyUpdateRequest}：全部可选，缺席即"不改这项"（合并规则属于应用层）。 */
    public record ProfilePrivacyUpdateRequest(DirectMessagePolicy directMessagePolicy, Boolean showFollowingList,
                                             Boolean showFavoritesList, Boolean showWalletEntry,
                                             Boolean allowSearchIndexing, Boolean showCampusBadge) {

        boolean carriesAnySetting() {
            return directMessagePolicy != null || showFollowingList != null || showFavoritesList != null
                    || showWalletEntry != null || allowSearchIndexing != null || showCampusBadge != null;
        }

        ProfilePrivacyApplicationService.Patch toPatch() {
            return new ProfilePrivacyApplicationService.Patch(directMessagePolicy, showFollowingList,
                    showFavoritesList, showWalletEntry, allowSearchIndexing, showCampusBadge);
        }
    }

    private static ProfilePrivacy viewOf(ProfilePrivacySettings settings) {
        return new ProfilePrivacy(settings.directMessagePolicy(), settings.showFollowingList(),
                settings.showFavoritesList(), settings.showWalletEntry(), settings.allowSearchIndexing(),
                settings.showCampusBadge(), settings.updatedAt());
    }
}
