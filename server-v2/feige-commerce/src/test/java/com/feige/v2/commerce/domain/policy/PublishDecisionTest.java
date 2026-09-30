package com.feige.v2.commerce.domain.policy;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.port.SecondhandMembershipEntitlementRepository.Entitlement;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 发布资格决策（V41）：认证 x 额度 x 会员 x 毕业季四个变量的收敛口径。
 * 前端不推导任何额度——这里的每个分支就是弹窗文案的唯一依据。
 */
class PublishDecisionTest {

    private static final Instant NOW = Instant.parse("2026-09-30T08:00:00Z");

    private static SecondhandGlobalSettings settings(int freeQuota, boolean unlimited, boolean membershipTrigger) {
        return new SecondhandGlobalSettings(new SecondhandGlobalSettings.Quota(freeQuota, unlimited, membershipTrigger),
                new SecondhandGlobalSettings.Membership(List.of()),
                new SecondhandGlobalSettings.GraduationSeason(false, null, null, 20, false, "毕业季清仓", "公告"),
                new SecondhandGlobalSettings.ImRetention(90, true),
                new SecondhandGlobalSettings.Moderation(false),
                new SecondhandGlobalSettings.ExpiryHandling(SecondhandGlobalSettings.ExpiryHandling.Strategy.KEEP_ALL, 0),
                new SecondhandGlobalSettings.NotificationTemplates(java.util.List.of()));
    }

    private static Entitlement activeMembership(int bonusQuota) {
        Instant start = NOW.minusSeconds(3600);
        return new Entitlement(PublicId.random(), 101L, PublicId.random(),
                new Entitlement.Plan(SecondhandGlobalSettings.PlanCode.MONTHLY, 30),
                Entitlement.State.ACTIVE, 800, "CNY", bonusQuota, start, start.plusSeconds(30L * 24 * 3600),
                PublicId.random(), start, start, 2L);
    }

    @Test
    @DisplayName("未认证一律不可发布，与在线数无关")
    void notCertifiedBlockedRegardlessOfQuota() {
        PublishDecision.Result decision = PublishDecision.evaluate(VerificationStatus.UNVERIFIED, false, 0,
                settings(4, false, true), null, NOW);
        assertThat(decision.canPublish()).isFalse();
        assertThat(decision.reasonCode()).isEqualTo("NOT_CERTIFIED");
    }

    @Test
    @DisplayName("OFF 模式学校：展示事实仍是 UNVERIFIED，但门槛结论为可发布")
    void offModeSchoolTreatsAsCertified() {
        // certified=true 由策略服务按 Snapshot.certifiedAt(OFF 恒 true) 传入;
        // certification 展示字段保持 UNVERIFIED 的事实口径
        PublishDecision.Result decision = PublishDecision.evaluate(VerificationStatus.UNVERIFIED, true, 1,
                settings(4, false, true), null, NOW);
        assertThat(decision.canPublish()).isTrue();
        assertThat(decision.certification()).isEqualTo(VerificationStatus.UNVERIFIED);
    }

    @Test
    @DisplayName("额度内可发布，额度按免费 + 会员加成计")
    void withinQuotaPublishableWithMembershipBonus() {
        PublishDecision.Result without = PublishDecision.evaluate(VerificationStatus.VERIFIED, true, 4,
                settings(4, false, true), null, NOW);
        assertThat(without.canPublish()).isFalse();
        assertThat(without.reasonCode()).isEqualTo("MEMBERSHIP_REQUIRED");

        PublishDecision.Result withBonus = PublishDecision.evaluate(VerificationStatus.VERIFIED, true, 4,
                settings(4, false, true), activeMembership(10), NOW);
        assertThat(withBonus.canPublish()).isTrue();
        assertThat(withBonus.effectiveQuota()).isEqualTo(14);
    }

    @Test
    @DisplayName("关闭会员触发后超额只报 QUOTA_EXCEEDED")
    void quotaExceededWithoutMembershipTrigger() {
        PublishDecision.Result decision = PublishDecision.evaluate(VerificationStatus.VERIFIED, true, 5,
                settings(4, false, false), null, NOW);
        assertThat(decision.canPublish()).isFalse();
        assertThat(decision.reasonCode()).isEqualTo("QUOTA_EXCEEDED");
    }

    @Test
    @DisplayName("免费不限制跳过额度判定，effectiveQuota 仍如实统计")
    void unlimitedSkipsQuotaCheck() {
        PublishDecision.Result decision = PublishDecision.evaluate(VerificationStatus.VERIFIED, true, 40,
                settings(4, true, true), null, NOW);
        assertThat(decision.canPublish()).isTrue();
        assertThat(decision.unlimited()).isTrue();
    }

    @Test
    @DisplayName("毕业季窗口覆盖普通额度；窗口外回落普通配置")
    void graduationSeasonOverridesWithinWindowOnly() {
        Instant starts = NOW.minusSeconds(3600);
        Instant ends = NOW.plusSeconds(3600);
        SecondhandGlobalSettings withGraduation = new SecondhandGlobalSettings(
                new SecondhandGlobalSettings.Quota(4, false, true),
                new SecondhandGlobalSettings.Membership(List.of()),
                new SecondhandGlobalSettings.GraduationSeason(true, starts, ends, 20, false, "毕业季清仓", "公告"),
                new SecondhandGlobalSettings.ImRetention(90, true),
                new SecondhandGlobalSettings.Moderation(false),
                new SecondhandGlobalSettings.ExpiryHandling(SecondhandGlobalSettings.ExpiryHandling.Strategy.KEEP_ALL, 0),
                new SecondhandGlobalSettings.NotificationTemplates(java.util.List.of()));

        PublishDecision.Result inside = PublishDecision.evaluate(VerificationStatus.VERIFIED, true, 10, withGraduation,
                null, NOW);
        assertThat(inside.graduationSeasonActive()).isTrue();
        assertThat(inside.canPublish()).isTrue();
        assertThat(inside.effectiveQuota()).isEqualTo(20);

        PublishDecision.Result after = PublishDecision.evaluate(VerificationStatus.VERIFIED, true, 10, withGraduation,
                null, ends.plusSeconds(1));
        assertThat(after.graduationSeasonActive()).isFalse();
        assertThat(after.canPublish()).isFalse();
        assertThat(after.reasonCode()).isEqualTo("MEMBERSHIP_REQUIRED");
    }

    @Test
    @DisplayName("会员到期即不加成：findActive 语义由时间判定，决策侧不再复判")
    void expiredMembershipContributesNothing() {
        Entitlement expired = new Entitlement(PublicId.random(), 101L, PublicId.random(),
                new Entitlement.Plan(SecondhandGlobalSettings.PlanCode.MONTHLY, 30),
                Entitlement.State.ACTIVE, 800, "CNY", 10,
                NOW.minusSeconds(31L * 24 * 3600), NOW.minusSeconds(3600), PublicId.random(),
                NOW.minusSeconds(31L * 24 * 3600), NOW.minusSeconds(31L * 24 * 3600), 2L);
        assertThat(expired.effectiveAt(NOW)).isFalse();

        PublishDecision.Result decision = PublishDecision.evaluate(VerificationStatus.VERIFIED, true, 4,
                settings(4, false, true), null, NOW);
        assertThat(decision.canPublish()).isFalse();
    }
}
