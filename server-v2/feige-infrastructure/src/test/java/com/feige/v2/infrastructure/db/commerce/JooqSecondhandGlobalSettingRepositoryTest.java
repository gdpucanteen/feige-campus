package com.feige.v2.infrastructure.db.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.kernel.error.V2Exception;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 设置载荷编解码（V41）：手工拼装 JSON 的往返一致性 + 坏载荷 fail-closed。
 * settings_json 是权限与收费的解释源——坏载荷回退默认值等于"静默改规则"，这里钉死为抛错。
 */
class JooqSecondhandGlobalSettingRepositoryTest {

    private static SecondhandGlobalSettings sample() {
        return new SecondhandGlobalSettings(
                new SecondhandGlobalSettings.Quota(6, false, true),
                new SecondhandGlobalSettings.Membership(List.of(
                        new SecondhandGlobalSettings.Plan(SecondhandGlobalSettings.PlanCode.SEMESTER, true, 3000, 50, 150))),
                new SecondhandGlobalSettings.GraduationSeason(true, Instant.parse("2026-06-01T00:00:00Z"),
                        Instant.parse("2026-07-01T00:00:00Z"), 20, false, "毕业季清仓", "毕业好物快上架"),
                new SecondhandGlobalSettings.ImRetention(90, true),
                new SecondhandGlobalSettings.Moderation(false),
                new SecondhandGlobalSettings.ExpiryHandling(SecondhandGlobalSettings.ExpiryHandling.Strategy.KEEP_ALL, 0),
                new SecondhandGlobalSettings.NotificationTemplates(java.util.List.of()));
    }

    @Test
    @DisplayName("JSON 往返：四组配置逐字段一致")
    void jsonRoundTripPreservesAllSections() {
        SecondhandGlobalSettings decoded = JooqSecondhandGlobalSettingRepository.fromJson(
                JooqSecondhandGlobalSettingRepository.toJson(sample()));

        assertThat(decoded.quota().freeListingQuota()).isEqualTo(6);
        assertThat(decoded.quota().freeUnlimited()).isFalse();
        assertThat(decoded.quota().membershipTriggerEnabled()).isTrue();
        assertThat(decoded.membership().plans()).hasSize(1);
        assertThat(decoded.membership().plan(SecondhandGlobalSettings.PlanCode.SEMESTER)).isNotNull();
        assertThat(decoded.graduationSeason().activeAt(Instant.parse("2026-06-15T00:00:00Z"))).isTrue();
        assertThat(decoded.graduationSeason().title()).isEqualTo("毕业季清仓");
        assertThat(decoded.imRetention()).isEqualTo(new SecondhandGlobalSettings.ImRetention(90, true));
        assertThat(decoded.moderation().reviewEnabled()).isFalse();
        assertThat(decoded.notificationTemplates().overrides()).isEmpty();
    }

    @Test
    @DisplayName("缺配置组/坏 JSON 一律抛错（fail-closed），不回退默认口径")
    void corruptPayloadFailsClosed() {
        Throwable missingSection = catchThrowable(() ->
                JooqSecondhandGlobalSettingRepository.fromJson("{\"quota\":{}}"));
        assertThat(missingSection).isInstanceOf(V2Exception.class);

        Throwable brokenJson = catchThrowable(() ->
                JooqSecondhandGlobalSettingRepository.fromJson("{not-json"));
        assertThat(brokenJson).isInstanceOf(V2Exception.class);
    }
}
