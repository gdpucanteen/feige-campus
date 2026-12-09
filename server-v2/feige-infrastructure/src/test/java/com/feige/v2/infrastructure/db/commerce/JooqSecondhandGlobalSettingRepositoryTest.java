package com.feige.v2.infrastructure.db.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.domain.policy.SecondhandMarketingQuietHours;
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
                new SecondhandGlobalSettings.NotificationTemplates(java.util.List.of()),
                new SecondhandGlobalSettings.FeePolicy(500, 300, 2000, 1500),
                // operational 现在四组全必填（缺组即 fail-closed 拒回退默认），往返用例必须带上
                SecondhandGlobalSettings.defaults().operational());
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
        assertThat(decoded.feePolicy()).isEqualTo(new SecondhandGlobalSettings.FeePolicy(500, 300, 2000, 1500));
    }

    @Test
    void marketingQuietHoursSurviveJsonRoundTripAndDefaultOffOnLegacyRows() {
        var json = JooqSecondhandGlobalSettingRepository.toJson(sample());
        String disabled = "\"marketingQuietHours\":{\"enabled\":false,\"startsAt\":\"22:00\",\"endsAt\":\"08:00\"}";
        assertThat(json).contains(disabled);
        var legacy = JooqSecondhandGlobalSettingRepository.fromJson(json.replace("," + disabled, ""));
        assertThat(legacy.operational().marketingQuietHours()).isEqualTo(SecondhandMarketingQuietHours.defaults());

        var configured = JooqSecondhandGlobalSettingRepository.fromJson(json.replace(disabled,
                "\"marketingQuietHours\":{\"enabled\":true,\"startsAt\":\"23:30\",\"endsAt\":\"06:45\"}"));
        var reloaded = JooqSecondhandGlobalSettingRepository.fromJson(
                JooqSecondhandGlobalSettingRepository.toJson(configured));
        assertThat(reloaded.operational().marketingQuietHours())
                .isEqualTo(new SecondhandMarketingQuietHours(true, "23:30", "06:45"));
    }

    @Test
    void categoryDisclosureTemplatesRoundTripAndLegacySettingsDefaultEmpty() {
        var defaults = sample();
        var template = new SecondhandGlobalSettings.CategoryDisclosureTemplate("BOOKS", true, 4, List.of(
                new SecondhandGlobalSettings.DisclosureField("MISSING_PAGES", "缺页情况",
                        SecondhandGlobalSettings.DisclosureFieldType.SINGLE_SELECT, true, "请选择",
                        0, List.of(new SecondhandGlobalSettings.DisclosureOption("UNKNOWN", "不清楚"),
                                new SecondhandGlobalSettings.DisclosureOption("NONE", "无缺页")), true)));
        var configured = new SecondhandGlobalSettings(defaults.quota(), defaults.membership(),
                defaults.graduationSeason(), defaults.imRetention(), defaults.moderation(),
                defaults.expiryHandling(), defaults.notificationTemplates(), defaults.feePolicy(),
                defaults.operational(), new SecondhandGlobalSettings.CategoryDisclosureTemplates(List.of(template)));

        assertThat(JooqSecondhandGlobalSettingRepository.fromJson(
                JooqSecondhandGlobalSettingRepository.toJson(configured)).categoryDisclosureTemplates())
                .isEqualTo(configured.categoryDisclosureTemplates());

        String legacy = JooqSecondhandGlobalSettingRepository.toJson(defaults)
                .replace(",\"categoryDisclosureTemplates\":{\"categories\":[]}", "");
        assertThat(legacy).doesNotContain("categoryDisclosureTemplates");
        assertThat(JooqSecondhandGlobalSettingRepository.fromJson(legacy).categoryDisclosureTemplates())
                .isEqualTo(SecondhandGlobalSettings.CategoryDisclosureTemplates.defaults());
    }

    @Test
    void campaignSubsidyRoundTripsAndLegacyCampaignsDefaultDisabled() {
        var defaults = SecondhandGlobalSettings.defaults();
        var subsidy = new com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.Subsidy(true,
                100_000, com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.DiscountType.FIXED,
                500, 1_000, 5_000);
        var campaign = new com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.Campaign(
                "spring-sale", "春季活动",
                com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.Position.MARKET_HOME,
                false, Instant.parse("2026-12-01T00:00:00Z"), Instant.parse("2026-12-02T00:00:00Z"),
                List.of(), com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.ItemKind.ALL,
                List.of(), subsidy);
        var configured = new SecondhandGlobalSettings(defaults.quota(), defaults.membership(),
                defaults.graduationSeason(), defaults.imRetention(), defaults.moderation(), defaults.expiryHandling(),
                defaults.notificationTemplates(), defaults.feePolicy(), defaults.operational(),
                defaults.categoryDisclosureTemplates(), new com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule(
                        List.of(campaign)));
        String json = JooqSecondhandGlobalSettingRepository.toJson(configured);
        assertThat(JooqSecondhandGlobalSettingRepository.fromJson(json).campaignSchedule().campaigns())
                .containsExactly(campaign);

        String legacy = json.replace(",\"subsidy\":{\"enabled\":true,\"totalBudgetMinor\":100000,"
                + "\"discountType\":\"FIXED\",\"discountValue\":500,\"perOrderCapMinor\":1000,"
                + "\"perBuyerCapMinor\":5000}", "");
        assertThat(legacy).doesNotContain("subsidy");
        assertThat(JooqSecondhandGlobalSettingRepository.fromJson(legacy).campaignSchedule().campaigns().getFirst()
                .subsidy()).isEqualTo(com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.Subsidy.disabled());
    }

    @Test
    void sellerCountPolicyRoundTripsAndRejectsCorruptFields() {
        var defaults = sample();
        var ops = defaults.operational();
        var policy = new SecondhandGlobalSettings.SellerCountPolicy(true, false, false);
        var settings = new SecondhandGlobalSettings(defaults.quota(), defaults.membership(),
                defaults.graduationSeason(), defaults.imRetention(), defaults.moderation(),
                defaults.expiryHandling(), defaults.notificationTemplates(), defaults.feePolicy(),
                new SecondhandGlobalSettings.OperationalSettings(ops.creditRewards(), ops.wantControls(),
                        ops.reviewSla(), ops.publishBounds(), policy));
        String json = JooqSecondhandGlobalSettingRepository.toJson(settings);
        assertThat(JooqSecondhandGlobalSettingRepository.fromJson(json).operational().sellerCountPolicy())
                .isEqualTo(policy);
        assertThat(catchThrowable(() -> JooqSecondhandGlobalSettingRepository.fromJson(
                json.replace("\"includeFreeGifts\":false", "\"includeFreeGifts\":\"no\""))))
                .isInstanceOf(V2Exception.class);
    }

    @Test
    void oldOperationalJsonDefaultsSellerCountPolicy() {
        String json = JooqSecondhandGlobalSettingRepository.toJson(sample())
                .replace("\"sellerCountPolicy\":{\"includeFullyRefunded\":false,"
                        + "\"includePartiallyRefunded\":true,\"includeFreeGifts\":true},", "");
        assertThat(JooqSecondhandGlobalSettingRepository.fromJson(json).operational().sellerCountPolicy())
                .isEqualTo(SecondhandGlobalSettings.SellerCountPolicy.defaults());
    }

    @Test
    void giftPolicyReadsLegacySettingsAndRejectsMalformedSavedPolicy() {
        String json = JooqSecondhandGlobalSettingRepository.toJson(sample());
        String defaultPolicy = "\"freeGiftPolicy\":{\"enabled\":true,\"disabledCategories\":[]}";
        assertThat(json).contains(defaultPolicy);
        assertThat(JooqSecondhandGlobalSettingRepository.fromJson(json.replace(defaultPolicy + ",", ""))
                .operational().freeGiftPolicy()).isEqualTo(SecondhandGlobalSettings.FreeGiftPolicy.defaults());
        String disabled = json.replace(defaultPolicy,
                "\"freeGiftPolicy\":{\"enabled\":false,\"disabledCategories\":[\"BOOKS\"]}");
        var decoded = JooqSecondhandGlobalSettingRepository.fromJson(disabled);
        assertThat(decoded.operational().freeGiftPolicy())
                .isEqualTo(new SecondhandGlobalSettings.FreeGiftPolicy(false, List.of("BOOKS")));
        assertThat(JooqSecondhandGlobalSettingRepository.toJson(decoded)).isEqualTo(disabled);
        assertThat(catchThrowable(() -> JooqSecondhandGlobalSettingRepository.fromJson(
                disabled.replace("[\"BOOKS\"]", "[42]")))).isInstanceOf(V2Exception.class);
    }

    @Test
    void saleReminderIsDisabledForLegacyJsonAndMalformedValuesFailClosed() {
        String json = JooqSecondhandGlobalSettingRepository.toJson(sample());
        String legacy = json.replace("\"saleReminder\":{\"enabled\":false,\"firstAfterDays\":30,"
                + "\"repeatEveryDays\":7,\"maxReminders\":3,\"graceDays\":7,"
                + "\"expiryAction\":\"REMIND_ONLY\",\"categories\":[]},", "");
        assertThat(legacy).doesNotContain("saleReminder");
        assertThat(JooqSecondhandGlobalSettingRepository.fromJson(legacy).operational().saleReminder())
                .isEqualTo(SecondhandGlobalSettings.SaleReminder.defaults());
        assertThat(catchThrowable(() -> JooqSecondhandGlobalSettingRepository.fromJson(
                json.replace("\"firstAfterDays\":30", "\"firstAfterDays\":\"soon\""))))
                .isInstanceOf(V2Exception.class);
    }

    @Test
    @DisplayName("JSON 往返保留渠道合同费率、费基、承担比例和毛利底线")
    void jsonRoundTripPreservesChannelFeeRules() {
        var rule = new SecondhandGlobalSettings.ChannelFeeRule("WECHAT", true, 60, 3,
                com.feige.v2.commerce.domain.policy.SecondhandChannelFeeCalculator.FeeBasis.FINAL_BUYER_CHARGE,
                5_000, 3_000, 2_000, 100);
        var feePolicy = new SecondhandGlobalSettings.FeePolicy(100, 200, 300, 400, List.of(rule));
        var defaults = SecondhandGlobalSettings.defaults();
        var settings = new SecondhandGlobalSettings(defaults.quota(), defaults.membership(),
                defaults.graduationSeason(), defaults.imRetention(), defaults.moderation(),
                defaults.expiryHandling(), defaults.notificationTemplates(), feePolicy, defaults.operational());

        var decoded = JooqSecondhandGlobalSettingRepository.fromJson(
                JooqSecondhandGlobalSettingRepository.toJson(settings));

        assertThat(decoded.feePolicy()).isEqualTo(feePolicy);
    }

    @Test
    void categoryPhotoReviewPolicyRoundTripsAndOldSettingsUseDefaultRule() {
        var sample = SecondhandGlobalSettings.defaults();
        var photoReview = new com.feige.v2.commerce.domain.policy.SecondhandPhotoReviewPolicy(
                new com.feige.v2.commerce.domain.policy.SecondhandPhotoReviewPolicy.Rule(false, 12, 40),
                List.of(new com.feige.v2.commerce.domain.policy.SecondhandPhotoReviewPolicy.CategoryOverride(
                        "BOOKS", new com.feige.v2.commerce.domain.policy.SecondhandPhotoReviewPolicy.Rule(true, 48, 50))));
        var configured = new SecondhandGlobalSettings(sample.quota(), sample.membership(), sample.graduationSeason(),
                sample.imRetention(), new SecondhandGlobalSettings.Moderation(false, photoReview), sample.expiryHandling(),
                sample.notificationTemplates(), sample.feePolicy(), sample.operational());
        assertThat(JooqSecondhandGlobalSettingRepository.fromJson(JooqSecondhandGlobalSettingRepository.toJson(configured))
                .moderation().photoReview()).isEqualTo(photoReview);
        String legacy = JooqSecondhandGlobalSettingRepository.toJson(sample)
                .replace(",\"photoReview\":{\"defaults\":{\"enabled\":true,\"windowHours\":24,\"sampleLimit\":100},"
                        + "\"categoryOverrides\":[]}", "");
        assertThat(JooqSecondhandGlobalSettingRepository.fromJson(legacy).moderation().photoReview())
                .isEqualTo(com.feige.v2.commerce.domain.policy.SecondhandPhotoReviewPolicy.DEFAULT);
    }

    @Test
    void lowPriceReviewPolicyRoundTripsDefaultsLegacyPayloadAndRejectsBadPhrases() {
        var sample = SecondhandGlobalSettings.defaults();
        var policy = new com.feige.v2.commerce.domain.policy.SecondhandLowPriceReviewPolicy(
                new com.feige.v2.commerce.domain.policy.SecondhandLowPriceReviewPolicy.Rule(
                        true, 1500, List.of("全套", "整套出售")),
                List.of(new com.feige.v2.commerce.domain.policy.SecondhandLowPriceReviewPolicy.CategoryOverride(
                        "BOOKS", new com.feige.v2.commerce.domain.policy.SecondhandLowPriceReviewPolicy.Rule(
                                false, 3000, List.of("全套教材")))));
        var configured = new SecondhandGlobalSettings(sample.quota(), sample.membership(), sample.graduationSeason(),
                sample.imRetention(), new SecondhandGlobalSettings.Moderation(false,
                        sample.moderation().photoReview(), policy), sample.expiryHandling(),
                sample.notificationTemplates(), sample.feePolicy(), sample.operational());
        String json = JooqSecondhandGlobalSettingRepository.toJson(configured);
        assertThat(JooqSecondhandGlobalSettingRepository.fromJson(json).moderation().lowPriceReview())
                .isEqualTo(policy);

        String legacy = json.replace(",\"lowPriceReview\":{\"defaults\":{\"lowPriceEnabled\":true,"
                + "\"thresholdMinor\":1500,\"fullSetPhrases\":[\"全套\",\"整套出售\"],\"currency\":\"CNY\"},\"categoryOverrides\":["
                + "{\"categoryCode\":\"BOOKS\",\"rule\":{\"lowPriceEnabled\":false,\"thresholdMinor\":3000,"
                + "\"fullSetPhrases\":[\"全套教材\"],\"currency\":\"CNY\"}}]}", "");
        assertThat(JooqSecondhandGlobalSettingRepository.fromJson(legacy).moderation().lowPriceReview())
                .isEqualTo(com.feige.v2.commerce.domain.policy.SecondhandLowPriceReviewPolicy.DEFAULT);
        assertThat(catchThrowable(() -> JooqSecondhandGlobalSettingRepository.fromJson(
                json.replace("\"fullSetPhrases\":[\"全套\",\"整套出售\"]",
                        "\"fullSetPhrases\":[42,\"整套出售\"]"))))
                .isInstanceOf(V2Exception.class);
    }

    @Test
    @DisplayName("旧 JSON 缺少 feePolicy 时兼容为零费率")
    void legacyPayloadDefaultsFeePolicyToZero() {
        String legacyJson = """
                {
                  "quota": {"freeListingQuota": 1, "freeUnlimited": false, "membershipTriggerEnabled": true},
                  "membership": {"plans": []},
                  "graduationSeason": {"enabled": false, "startsAt": null, "endsAt": null, "quota": 0,
                    "unlimited": false, "title": "Graduation", "announcement": null},
                  "imRetention": {"retentionDays": 90, "destroyEnabled": true},
                  "moderation": {"reviewEnabled": false},
                  "expiryHandling": {"overQuotaStrategy": "KEEP_ALL", "keepRecentN": 0},
                  "notificationTemplates": []
                }
                """;

        SecondhandGlobalSettings decoded = JooqSecondhandGlobalSettingRepository.fromJson(legacyJson);

        assertThat(decoded.feePolicy()).isEqualTo(SecondhandGlobalSettings.FeePolicy.defaults());
        assertThat(decoded.moderation().photoReview())
                .isEqualTo(com.feige.v2.commerce.domain.policy.SecondhandPhotoReviewPolicy.DEFAULT);
    }

    @Test
    @DisplayName("feePolicy 缺少字段时拒绝载荷")
    void feePolicyMissingFieldFailsClosed() {
        String json = JooqSecondhandGlobalSettingRepository.toJson(sample())
                .replace("\"sellerCommissionBps\":300,", "");

        Throwable thrown = catchThrowable(() -> JooqSecondhandGlobalSettingRepository.fromJson(json));

        assertThat(thrown).isInstanceOf(V2Exception.class);
    }

    @Test
    @DisplayName("feePolicy 超出费率上限时拒绝载荷")
    void feePolicyOutOfRangeFailsClosed() {
        String json = JooqSecondhandGlobalSettingRepository.toJson(sample())
                .replace("\"buyerServiceFeeBps\":500", "\"buyerServiceFeeBps\":10001");

        Throwable thrown = catchThrowable(() -> JooqSecondhandGlobalSettingRepository.fromJson(json));

        assertThat(thrown).isInstanceOf(V2Exception.class);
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
