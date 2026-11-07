package com.feige.v2.content;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.content.application.ContentCommands;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.content.domain.PartyFacts;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 论坛审查 P1-2：匿名与组局/投票互斥，命令构造期如实 400。 */
@DisplayName("匿名与组局/投票互斥（P1-2）")
class ContentAnonymousPartyMutexTest {

    private static final Instant PARTY_AT = Instant.parse("2027-03-01T14:00:00Z");

    @Test
    @DisplayName("匿名+组局：命令构造期 400")
    void anonymousPartyRejected() {
        assertThatThrownBy(() -> new ContentCommands.Publish(
                ContentType.PARTY, null, "匿名桌游局", List.of(), "线下见面局",
                List.of(), ContentVisibilitySnapshot.Visibility.PUBLIC, true, null, null, List.of(),
                null, new PartyFacts(PARTY_AT, null, "五四广场", 4)))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("匿名+投票：命令构造期 400")
    void anonymousPollRejected() {
        assertThatThrownBy(() -> new ContentCommands.Publish(
                ContentType.POLL, null, "匿名投票", List.of(), "选个时间",
                List.of(), ContentVisibilitySnapshot.Visibility.PUBLIC, true, null, null,
                List.of("周六", "周日"), null, null))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }
}
