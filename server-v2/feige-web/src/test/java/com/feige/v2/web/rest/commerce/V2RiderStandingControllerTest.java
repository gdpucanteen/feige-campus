package com.feige.v2.web.rest.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.application.RiderApplicationService;
import com.feige.v2.commerce.application.RiderApplicationService.EligibilityView;
import com.feige.v2.commerce.domain.errand.RiderDocument;
import com.feige.v2.commerce.domain.errand.RiderEligibility;
import com.feige.v2.contracts.tenant.ActiveTenant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 骑手"我此刻能不能接单"的交付面（{@code GET /api/v2/errand/riders/me/eligibility}）。
 *
 * <p>断言重点在两处词汇差上：领域判定（{@code RiderEligibility.Decision}）→ 契约稳定错误码的映射，
 * 以及"平台还没声明要求哪几类材料"时 {@code requiredDocuments} 必须<b>不下发</b>而不是给一个看着
 * 合理的清单。
 */
@DisplayName("骑手接单资质读（GET /errand/riders/me/eligibility）")
class V2RiderStandingControllerTest {

    private static final Instant EVALUATED_AT = Instant.parse("2026-03-01T00:05:00Z");

    private RiderApplicationService riders;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        riders = mock(RiderApplicationService.class);
        mvc = V2CommerceEndpointHarness.mvc(new V2RiderStandingController(riders),
                V2CommerceEndpointHarness.tenants());
    }

    @Test
    @DisplayName("可接单：eligible=true，无 denialCodes/reasons，已交材料与条款版本原样下发")
    void eligibleStanding() throws Exception {
        when(riders.myEligibility(any())).thenReturn(new EligibilityView(true, RiderEligibility.Decision.ELIGIBLE,
                List.of(), List.of(RiderDocument.Type.STUDENT_CARD, RiderDocument.Type.ID_CARD), "2026-01",
                EVALUATED_AT));

        mvc.perform(get("/api/v2/errand/riders/me/eligibility")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eligible").value(true))
                .andExpect(jsonPath("$.denialCodes").doesNotExist())
                .andExpect(jsonPath("$.reasons").doesNotExist())
                .andExpect(jsonPath("$.submittedDocuments[0]").value("STUDENT_CARD"))
                .andExpect(jsonPath("$.submittedDocuments[1]").value("ID_CARD"))
                .andExpect(jsonPath("$.acceptedTermsVersion").value("2026-01"))
                .andExpect(jsonPath("$.evaluatedAt").value("2026-03-01T00:05:00Z"));
    }

    @Test
    @DisplayName("平台尚未声明要求哪几类材料 ⇒ requiredDocuments 不下发，不给一份看着合理的清单")
    void requiredDocumentsAreOmittedWithoutFact() throws Exception {
        when(riders.myEligibility(any())).thenReturn(new EligibilityView(true, RiderEligibility.Decision.ELIGIBLE,
                List.of(), List.of(), null, EVALUATED_AT));

        mvc.perform(get("/api/v2/errand/riders/me/eligibility")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.requiredDocuments").doesNotExist())
                .andExpect(jsonPath("$.submittedDocuments").doesNotExist())
                .andExpect(jsonPath("$.acceptedTermsVersion").doesNotExist());
    }

    @Test
    @DisplayName("骑手身份与租户只来自 token：换 other-token 就是另一所学校的同一个人判定")
    void standingIsScopedToTokenTenant() throws Exception {
        when(riders.myEligibility(any())).thenReturn(new EligibilityView(true, RiderEligibility.Decision.ELIGIBLE,
                List.of(), List.of(), null, EVALUATED_AT));

        mvc.perform(get("/api/v2/errand/riders/me/eligibility")
                        .header("Authorization", "Bearer other-token"))
                .andExpect(status().isOk());

        ArgumentCaptor<ActiveTenant> actor = ArgumentCaptor.forClass(ActiveTenant.class);
        verify(riders).myEligibility(actor.capture());
        assertThat(actor.getValue().tenantId()).isEqualTo(V2CommerceEndpointHarness.TENANT_B);
        assertThat(actor.getValue().actorId()).isEqualTo(V2CommerceEndpointHarness.OTHER_SCHOOL_STUDENT);
    }

    @ParameterizedTest
    @CsvSource({
            "RIDER_INACTIVE, ACCOUNT_NOT_ACTIVE",
            "RIDER_BANNED, ACCOUNT_DISABLED",
            "CAMPUS_MISMATCH, TENANT_MISMATCH",
            "TIER_TOO_LOW, ERRAND_RIDER_NOT_ELIGIBLE",
            "OUT_OF_SERVICE_WINDOW, ERRAND_RIDER_NOT_ELIGIBLE",
            "DAILY_QUOTA_EXCEEDED, ERRAND_RIDER_NOT_ELIGIBLE"
    })
    @DisplayName("领域判定 → 契约稳定错误码：账号事实有精确位，时段/等级/配额并入 ERRAND_RIDER_NOT_ELIGIBLE")
    void denialCodesAreMappedFromDomainDecision(RiderEligibility.Decision decision, String expectedCode)
            throws Exception {
        when(riders.myEligibility(any())).thenReturn(new EligibilityView(false, decision,
                List.of("当日已接单 5 单，达到配额 5"), List.of(), null, EVALUATED_AT));

        mvc.perform(get("/api/v2/errand/riders/me/eligibility")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eligible").value(false))
                .andExpect(jsonPath("$.denialCodes[0]").value(expectedCode))
                .andExpect(jsonPath("$.reasons[0]").value("当日已接单 5 单，达到配额 5"));
    }

    @Test
    @DisplayName("未认证 401（TENANT_CONTEXT_MISSING）、已撤销令牌 401；资质结论不是匿名可读面")
    void unauthenticatedIsRejected() throws Exception {
        mvc.perform(get("/api/v2/errand/riders/me/eligibility"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        mvc.perform(get("/api/v2/errand/riders/me/eligibility")
                        .header("Authorization", "Bearer stale-token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_TOKEN_REVOKED"));
        verifyNoInteractions(riders);
    }

    @Test
    @DisplayName("PUT /errand/riders/me/eligibility（提交材料）不由本类承担：路径存在而动词不注册即 405，不留半个实现")
    void submitEligibilityIsNotRegisteredHere() throws Exception {
        mvc.perform(put("/api/v2/errand/riders/me/eligibility")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"documents\":[],\"acceptedTermsVersion\":\"2026-01\"}"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
        verifyNoInteractions(riders);
    }
}
