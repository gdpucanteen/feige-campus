package com.feige.v2.social.port;

import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.ProfilePrivacySettings;

/**
 * 本人隐私设置的读写端口（契约 {@code GET/PUT /api/v2/profile-privacy} 的后端）。
 *
 * <p>与 {@link UserProfilePrivacyPort}（判"别人对我"的可见性结论）分开：
 * 一个是合成判定、一个是设置事实，合并会让"读设置"顺带触发关注关系/账号状态查询。
 *
 * <p>实现方约定：
 * <ul>
 *   <li>{@link #find} 无设置行时返回 empty，默认值由应用层统一给出——两处默认会漂移；</li>
 *   <li>{@link #save} 是全量 upsert（应用层先合成完整设置再保存），{@code updatedAt} 由存储侧盖章，
 *       不信任调用方时钟。</li>
 * </ul>
 */
public interface ProfilePrivacySettingsPort {

    Optional<ProfilePrivacySettings> find(PublicId accountId);

    ProfilePrivacySettings save(PublicId accountId, ProfilePrivacySettings settings);
}
