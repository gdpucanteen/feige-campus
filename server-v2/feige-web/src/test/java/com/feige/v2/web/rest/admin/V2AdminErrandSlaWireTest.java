package com.feige.v2.web.rest.admin;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class V2AdminErrandSlaWireTest {
    @Test
    void terminalCandidateAndHistoryPagesRetainRequiredNullCursor() {
        var mapper = JsonMapper.builder()
                .changeDefaultPropertyInclusion(inclusion -> inclusion.withValueInclusion(JsonInclude.Include.NON_NULL))
                .build();
        for (var page : List.of(
                new V2AdminErrandRiskController.ErrandOwnerCandidatePage(List.of(), null, false),
                new V2AdminErrandRiskController.ErrandSlaHistoryPage(List.of(), null, false, "NONE"))) {
            var json = mapper.readTree(mapper.writeValueAsString(page));
            assertThat(json.has("nextCursor")).as("required nullable cursor remains present").isTrue();
            assertThat(json.get("nextCursor").isNull()).isTrue();
            assertThat(json.get("hasMore").asBoolean()).isFalse();
        }
    }
}
