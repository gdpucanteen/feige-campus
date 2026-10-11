package com.feige.v2.commerce.domain.policy;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.commerce.port.SecondhandMembershipEntitlementRepository.Entitlement;
import com.feige.v2.contracts.access.VerificationStatus;

/**
 * 发布资格决策（纯函数）：执行文档要求"前端不得自行推导额度、认证资格、会员权益或交易权限"，
 * 服务端是唯一解释方，本类把认证快照 + 在线计数 + 配置 + 会员权益收敛成一个可交付的判定。
 */
public final class PublishDecision {

    private PublishDecision() {
    }

    /**
     * @param certification  认证快照的展示事实(契约 certification 字段;学校 OFF 模式下可能是
     *                       UNVERIFIED 但不构成门槛)
     * @param certified      准入门槛结论:学校要求认证时 = 本校生效认证;OFF 模式恒 true
     *                       (由 {@code Snapshot.certifiedAt} 判定,这里只消费结论)
     * @param onlineCount    有效在线商品数（ON_SALE/LOCKED，服务端统计口径）
     * @param membership     生效中的会员权益；null 表示无会员
     */
    public static Result evaluate(VerificationStatus certification, boolean certified, long onlineCount,
                                  SecondhandGlobalSettings settings, Entitlement membership,
                                  Instant now) {
        Objects.requireNonNull(certification, "certification");
        Objects.requireNonNull(settings, "settings");

        SecondhandGlobalSettings.Quota quota = settings.quota();
        SecondhandGlobalSettings.GraduationSeason graduation = settings.graduationSeason();
        // 有效额度口径与到期下架守卫、到期预览共用同一解析，避免三处漂移
        SecondhandGlobalSettings.EffectiveQuota effective = settings.effectiveQuotaAt(now);
        boolean graduationActive = effective.graduationActive();
        int freeQuota = effective.freeQuota();
        boolean unlimited = effective.unlimited();

        int memberBonus = membership == null ? 0 : membership.bonusQuota();
        int effectiveQuota = freeQuota + memberBonus;

        String reasonCode;
        if (!certified) {
            reasonCode = "NOT_CERTIFIED";
        } else if (!unlimited && onlineCount >= effectiveQuota) {
            reasonCode = quota.membershipTriggerEnabled() ? "MEMBERSHIP_REQUIRED" : "QUOTA_EXCEEDED";
        } else {
            reasonCode = "OK";
        }
        return new Result(certification, onlineCount, freeQuota, memberBonus, effectiveQuota, unlimited,
                graduationActive, graduation.title(), graduation.announcement(), membership,
                "OK".equals(reasonCode), reasonCode);
    }

    /** 契约 {@code SecondhandPublishPolicy} 的领域形状；membershipView 为 null 表示无生效会员。 */
    public record Result(VerificationStatus certification, long onlineCount, int freeQuota, int memberBonusQuota,
                         int effectiveQuota, boolean unlimited, boolean graduationSeasonActive,
                         String graduationTitle, String graduationAnnouncement, Entitlement membership,
                         boolean canPublish, String reasonCode) {

        /** Backward-compatible constructor for callers that do not expose graduation copy. */
        public Result(
                VerificationStatus certification,
                long onlineCount,
                int freeQuota,
                int memberBonusQuota,
                int effectiveQuota,
                boolean unlimited,
                boolean graduationSeasonActive,
                Entitlement membership,
                boolean canPublish,
                String reasonCode) {
            this(
                    certification,
                    onlineCount,
                    freeQuota,
                    memberBonusQuota,
                    effectiveQuota,
                    unlimited,
                    graduationSeasonActive,
                    null,
                    null,
                    membership,
                    canPublish,
                    reasonCode);
        }
        public Result {
            Objects.requireNonNull(certification, "certification");
            Objects.requireNonNull(reasonCode, "reasonCode");
        }
    }
}
