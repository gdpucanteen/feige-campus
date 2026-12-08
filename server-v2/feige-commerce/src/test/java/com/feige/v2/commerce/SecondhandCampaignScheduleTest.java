package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.Campaign;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.Position;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.Test;

class SecondhandCampaignScheduleTest {

    private static final Instant START = Instant.parse("2026-12-05T23:50:00+08:00");
    private static final Instant END = Instant.parse("2026-12-06T00:20:00+08:00");
    private static final PublicId FIRST = PublicId.parse("0197a000-0000-7000-8000-000000000001");
    private static final PublicId SECOND = PublicId.parse("0197a000-0000-7000-8000-000000000002");

    @Test
    void scheduleUsesOneTimeFactAcrossMidnightAndSupportsAdjacentWindows() {
        Campaign current = campaign("dorm-sale", Position.MARKET_HOME, true, START, END);
        Campaign next = campaign("textbook-sale", Position.MARKET_HOME, true, END, END.plusSeconds(1800));
        var schedule = new SecondhandCampaignSchedule(List.of(current, next));

        assertThat(schedule.activeAt(START.minusMillis(1))).isEmpty();
        assertThat(schedule.activeAt(START)).containsExactly(current);
        assertThat(schedule.activeAt(END.minusMillis(1))).containsExactly(current);
        assertThat(schedule.activeAt(END)).containsExactly(next);
        assertThat(schedule.activeAt(END.plusSeconds(1800))).isEmpty();
        assertThat(schedule.activeAt(START)).containsExactly(current);
    }

    @Test
    void rejectsOverlappingEnabledPlacementsAndDuplicateKeys() {
        Campaign primary = campaign("dorm-sale", Position.MARKET_HOME, true, START, END);
        Campaign overlap = campaign("textbook-sale", Position.MARKET_HOME, true, START.plusSeconds(1), END);
        assertThatThrownBy(() -> new SecondhandCampaignSchedule(List.of(primary, overlap)))
                .isInstanceOf(V2Exception.class).hasMessageContaining("展示位");
        assertThatThrownBy(() -> new SecondhandCampaignSchedule(List.of(primary, primary)))
                .isInstanceOf(V2Exception.class).hasMessageContaining("编码");

        var schedule = new SecondhandCampaignSchedule(List.of(primary,
                campaign("other-slot", Position.LOWCODE_ENTRY, true, START, END),
                campaign("draft-slot", Position.MARKET_HOME, false, START, END)));
        assertThat(schedule.activeAt(START)).extracting(Campaign::key).containsExactly("dorm-sale", "other-slot");
    }

    @Test
    void preservesManualOrderAndRejectsRepeatedProducts() {
        Campaign campaign = new Campaign("dorm-sale", "毕业搬宿舍", Position.MARKET_HOME, true, START, END,
                List.of("TEXTBOOK"), SecondhandCampaignSchedule.ItemKind.ALL, List.of(SECOND, FIRST));
        assertThat(campaign.listingIds()).containsExactly(SECOND, FIRST);
        assertThatThrownBy(() -> new Campaign("dorm-sale", "毕业搬宿舍", Position.MARKET_HOME, true, START, END,
                List.of("TEXTBOOK"), SecondhandCampaignSchedule.ItemKind.ALL, List.of(FIRST, FIRST)))
                .isInstanceOf(V2Exception.class).hasMessageContaining("精选商品");
    }

    @Test
    void campaignSubsidyDefaultsDisabledAndValidatesBudgetedDiscountCaps() {
        Campaign legacy = campaign("legacy-sale", Position.MARKET_HOME, false, START, END);
        assertThat(legacy.subsidy()).isEqualTo(SecondhandCampaignSchedule.Subsidy.disabled());

        var subsidy = new SecondhandCampaignSchedule.Subsidy(true, 100_000,
                SecondhandCampaignSchedule.DiscountType.PERCENT_BPS, 1_500, 2_000, 5_000);
        Campaign configured = new Campaign("discount-sale", "优惠活动", Position.MARKET_HOME, false, START, END,
                List.of(), SecondhandCampaignSchedule.ItemKind.ALL, List.of(), subsidy);
        assertThat(configured.subsidy()).isEqualTo(subsidy);
        assertThatThrownBy(() -> new SecondhandCampaignSchedule.Subsidy(true, 0,
                SecondhandCampaignSchedule.DiscountType.FIXED, 100, 100, 100))
                .isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> new SecondhandCampaignSchedule.Subsidy(true, 100_000,
                SecondhandCampaignSchedule.DiscountType.PERCENT_BPS, 10_001, 2_000, 5_000))
                .isInstanceOf(V2Exception.class);
    }

    private static Campaign campaign(String key, Position position, boolean enabled, Instant start, Instant end) {
        return new Campaign(key, key, position, enabled, start, end, List.of(),
                SecondhandCampaignSchedule.ItemKind.ALL, List.of(FIRST));
    }
}
