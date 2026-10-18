package com.feige.v2.contracts.identity;

import java.time.Duration;
import java.time.Instant;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.kernel.id.PublicId;

/**
 * 作者只读快照：内容/社交上下文通过查询端口取得，禁止注入身份上下文的实现类。
 *
 * @param handle 对外展示名；匿名内容使用稳定别名，不携带真实用户 ID
 * @param mutedUntil 禁言到期时刻（UTC）；NULL=未禁言。写内容闸门用它判定，读路径不消费。
 * @param muteReason 禁言原因；仅在写闸门报错文案里出现，不进公开作者展示。
 */
public record AuthorSnapshot(
        PublicId authorId,
        String handle,
        Long homeSchoolId,
        VerificationStatus verification,
        boolean disabled,
        Instant mutedUntil,
        String muteReason) {

    /** 兼容旧构造（无禁言事实）：不展示/不校验禁言的读路径与测试沿用。 */
    public AuthorSnapshot(PublicId authorId, String handle, Long homeSchoolId,
                          VerificationStatus verification, boolean disabled) {
        this(authorId, handle, homeSchoolId, verification, disabled, null, null);
    }

    public static AuthorSnapshot masked(PublicId pseudonymId) {
        return new AuthorSnapshot(pseudonymId, "认证用户", null, VerificationStatus.VERIFIED, false);
    }

    public boolean active() {
        return !disabled;
    }

    /** 写内容前置闸：禁言中（到期时刻晚于 now）返回 true。 */
    public boolean mutedNow(Instant now) {
        return mutedUntil != null && mutedUntil.isAfter(now);
    }

    /** 禁言报错文案：带剩余时长与原因。仅在 {@link #mutedNow(Instant)} 为 true 时调用。 */
    public String mutedMessage(Instant now) {
        long minutes = Duration.between(now, mutedUntil).toMinutes();
        String remaining = minutes >= 60 ? (minutes / 60) + " 小时" : Math.max(minutes, 1) + " 分钟";
        return "您已被禁言，剩余时间：" + remaining + (muteReason == null ? "" : "（原因：" + muteReason + "）");
    }
}
