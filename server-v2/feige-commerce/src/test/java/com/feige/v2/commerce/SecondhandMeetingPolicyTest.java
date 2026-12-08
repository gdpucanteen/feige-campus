package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.domain.trade.SecondhandMeetingPolicy;
import com.feige.v2.commerce.domain.trade.SecondhandMeetingPolicy.OpeningWindow;
import com.feige.v2.commerce.domain.trade.SecondhandMeetingPolicy.Place;
import com.feige.v2.commerce.domain.trade.SecondhandMeetingPolicy.Selection;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import org.junit.jupiter.api.Test;

class SecondhandMeetingPolicyTest {
    private static final Instant SATURDAY = Instant.parse("2026-12-05T01:15:00Z");
    private static final Place LIBRARY = new Place("LIBRARY", "主校区", "图书馆", "南入口服务台", true,
            List.of(new OpeningWindow(6, 540, 630)));
    private static final Place DORM = new Place("HALL", "北校区", "大厅", "一层公共服务台", false,
            List.of(new OpeningWindow(6, 540, 660)));

    @Test
    void currentSchoolHoursAndPlaceAvailabilityAreTheSingleSourceForBooking() {
        var policy = new SecondhandMeetingPolicy(2, true, "Asia/Shanghai", List.of(LIBRARY, DORM));
        assertThat(policy.publicPlaces()).containsExactly(LIBRARY);
        assertThat(policy.slots("LIBRARY", SATURDAY).subList(0, 2)).extracting(SecondhandMeetingPolicy.Slot::at)
                .containsExactly(SATURDAY.plusSeconds(900), SATURDAY.plusSeconds(2700));
        var chosen = new Selection("LIBRARY", 2, SATURDAY.plusSeconds(900));
        assertThat(policy.requireBookable(chosen, SATURDAY)).isEqualTo(LIBRARY);
        assertError(ErrorCode.CONFLICT, () -> policy.requireBookable(new Selection("LIBRARY", 1, chosen.at()), SATURDAY));
        assertError(ErrorCode.CONFLICT, () -> policy.requireBookable(new Selection("LIBRARY", 2,
                SATURDAY.plusSeconds(4500)), SATURDAY));
        assertError(ErrorCode.RESOURCE_NOT_FOUND, () -> policy.slots("HALL", SATURDAY));
        assertError(ErrorCode.CONFLICT, () -> policy.requireBookable(new Selection("LIBRARY", 2, SATURDAY), SATURDAY));
    }

    @Test
    void overlappingWindowsAndDuplicatePlaceCodesAreRejected() {
        assertError(ErrorCode.VALIDATION_FAILED, () -> new Place("LIBRARY", "主校区", "图书馆", "南入口", true,
                List.of(new OpeningWindow(6, 540, 630), new OpeningWindow(6, 600, 660))));
        assertError(ErrorCode.VALIDATION_FAILED, () ->
                new SecondhandMeetingPolicy(1, true, "Asia/Shanghai", List.of(LIBRARY, LIBRARY)));
    }

    private static void assertError(ErrorCode expected, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(V2Exception.class,
                failure -> assertThat(failure.errorCode()).isEqualTo(expected));
    }
}
