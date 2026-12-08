package com.feige.v2.web.rest.admin;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class V2AdminSecondhandComplaintPolicyWireTest {
    @Test
    void schoolPolicyRetainsRequiredNullableFieldsWithProductionInclusion() {
        var mapper = JsonMapper.builder()
                .changeDefaultPropertyInclusion(inclusion -> inclusion.withValueInclusion(JsonInclude.Include.NON_NULL))
                .build();
        var view = new V2AdminSecondhandChannelComplaintController.ComplaintPolicyView(
                null, null, false, null, null, 0, null);
        var json = mapper.readTree(mapper.writeValueAsString(view));
        for (var field : List.of("channel", "merchantRef", "responseMinutes", "escalationAssignee")) {
            assertThat(json.has(field)).as("required nullable policy field %s remains present", field).isTrue();
            assertThat(json.get(field).isNull()).isTrue();
        }
        assertThat(json.get("enabled").asBoolean()).isFalse();
        assertThat(json.get("version").asLong()).isZero();
    }
}
