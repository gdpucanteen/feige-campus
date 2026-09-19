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
 * <p><b>为什么每个方法都带 {@code tenantId}</b>：设置是"账号在每个学校一行"（V19 的
 * {@code profile_privacy_setting} 主键即 {@code account_id + tenant_id}），不是全局一行。
 * 私信准入发生在某个学校的会话里，"同校才可见"这类判定只在同校的设置上才有意义；
 * 端口若只认 accountId，A 校改的开关会静默改掉 B 校的策略，而两端各自都以为改的是自己。
 *
 * <p>实现方约定：
 * <ul>
 *   <li>{@link #find} 无设置行时返回 empty，默认值由应用层统一给出——两处默认会漂移；</li>
 *   <li>{@link #save} 是全量 upsert（应用层先合成完整设置再保存），{@code updatedAt} 由存储侧盖章，
 *       不信任调用方时钟；</li>
 *   <li>{@link #save} 必须以行版本做 CAS：应用层的"读现值 → 合并 → 全量写"不是原子的，
 *       两个并发 PUT 若都按各自的读值全量覆盖，后写会把前写没碰过的字段退回自己那份旧值。
 *       版本号不匹配时抛 {@code OPTIMISTIC_LOCK_CONFLICT}，由调用方重跑整条读—合并—写，
 *       绝不退化成"再试一次覆盖"。</li>
 * </ul>
 */
public interface ProfilePrivacySettingsPort {

    Optional<ProfilePrivacySettings> find(long tenantId, PublicId accountId);

    ProfilePrivacySettings save(long tenantId, PublicId accountId, ProfilePrivacySettings settings);
}
