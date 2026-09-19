package com.feige.v2.social.domain;

import java.time.Instant;

/**
 * 个人隐私设置（契约 {@code ProfilePrivacy} 的领域形态）。
 *
 * <p>设置只属于账号本人，读写入口都以"当前登录人"为主体，不存在按 userId 改他人设置的合法路径。
 * 默认值遵循"缺配置即默认可见"的建站语义（与 user_profile_privacy 的 V1 语义一致），
 * 唯独收藏清单默认不公开：收藏行为本身是隐私，公开它等于把"谁收藏了受闸门内容"的清单泄出去。
 *
 * @param updatedAt 落库时间由存储侧盖章，新建（尚未落库的默认值）时为 null
 * @param version   设置行的当前版本号，由存储侧读出并随每次写入递增；未落库时为 null。
 *                  它出现在值对象里而不是端口的第二个参数上，是因为"读—合并—全量写"三步之间
 *                  必须有同一个版本：版本只跟着读到的那份设置走，才能在全量覆盖时判出
 *                  "我读的那一版已经不是现在库里的那一版"。
 */
public record ProfilePrivacySettings(
        DirectMessagePolicy directMessagePolicy,
        boolean showFollowingList,
        boolean showFavoritesList,
        boolean showWalletEntry,
        boolean allowSearchIndexing,
        boolean showCampusBadge,
        Instant updatedAt,
        Long version) {

    /** 私信准入策略：NONE = 不接受任何私信（会话创建入口据此拒绝）。 */
    public enum DirectMessagePolicy {
        EVERYONE, VERIFIED_ONLY, FOLLOWERS_ONLY, NONE
    }

    public ProfilePrivacySettings {
        java.util.Objects.requireNonNull(directMessagePolicy, "directMessagePolicy");
        // DATETIME(6) 只存微秒：纳秒尾巴会让 PUT 响应里的 updatedAt 与回读值字符串不相等，
        // 客户端拿它做并发/缓存判据就会误判（WalletAccount 同款收口，HANDOFF §13.7）。
        updatedAt = updatedAt == null ? null : updatedAt.truncatedTo(java.time.temporal.ChronoUnit.MICROS);
    }

    public static ProfilePrivacySettings defaults() {
        return new ProfilePrivacySettings(DirectMessagePolicy.EVERYONE, true, false, true, true, true, null, null);
    }
}
