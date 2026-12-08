package com.feige.v2.web.rest.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import com.feige.v2.commerce.application.RiderApplicationService;
import com.feige.v2.commerce.application.RiderApplicationService.EligibilityView;
import com.feige.v2.commerce.application.RiderApplicationService.EarningsBucketView;
import com.feige.v2.commerce.application.RiderApplicationService.EarningsView;
import com.feige.v2.commerce.application.RiderApplicationService.RiderProfileView;
import com.feige.v2.commerce.application.RiderApplicationService.TrainingExamAnswer;
import com.feige.v2.commerce.application.RiderApplicationService.TrainingExamResult;
import com.feige.v2.commerce.application.RiderApplicationService.UpdateRiderProfile;
import com.feige.v2.commerce.domain.errand.RiderDocument;
import com.feige.v2.commerce.domain.errand.RiderEligibility;
import com.feige.v2.commerce.domain.errand.RiderProfile;
import com.feige.v2.commerce.domain.errand.RiderSelfService;
import com.feige.v2.kernel.error.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 骑手自助交付面（契约 {@code getMyRiderProfile} / {@code updateMyRiderProfile} /
 * {@code getMyRiderEligibility} / {@code submitMyRiderEligibility}）。
 *
 * <p>本文件最有价值的一条断言是"带 qualificationLevel 的请求体进不了领域"：越权面在 V1 是
 * 服务端字段漏挑，在 V2 被两道闸挡住——契约的 {@code additionalProperties: false} 加上全局
 * {@code fail-on-unknown-properties}（请求形状），以及 {@code RiderSelfService} 里根本没有那个字段
 * （类型形状，见 {@code RiderSelfServiceGuardTest}）。少一道都会在某个后续改动里被绕过。
 */
@DisplayName("骑手自助档案与资质的 REST 交付面")
class V2RiderProfileControllerTest {

    private static final String IDEMPOTENT = "rider-profile-000001";

    private final RiderApplicationService riders = mock(RiderApplicationService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = V2TradeEndpointHarness.mvc(new V2RiderProfileController(riders));
    }

    @Test
    @DisplayName("GET /errand/riders/me：契约形状，state 是派生值、updatedAt 是 RFC3339")
    void readProfile() throws Exception {
        when(riders.myProfile(any())).thenReturn(pendingProfile());

        mvc.perform(get("/api/v2/errand/riders/me").header("Authorization", "Bearer rider-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(V2TradeEndpointHarness.RIDER.value()))
                .andExpect(jsonPath("$.state").value("PENDING"))
                .andExpect(jsonPath("$.online").value(true))
                .andExpect(jsonPath("$.serviceAreas[0]").value("东苑"))
                .andExpect(jsonPath("$.vehicleType").value("ELECTRIC"))
                .andExpect(jsonPath("$.updatedAt").value(V2TradeEndpointHarness.ISO_T0));
    }

    @Test
    @DisplayName("培训提交只接受版本与逐题答案，端上提交 score 不能决定考试通过")
    void trainingExamReceivesAnswersInsteadOfClientScore() throws Exception {
        String examVersion = "rider-training-2026-11-v1";
        when(riders.trainingExamCatalog(any())).thenReturn(new RiderApplicationService.TrainingExamCatalog(
                examVersion, 80, true, java.util.stream.IntStream.rangeClosed(1, 20)
                        .mapToObj(index -> examVersion + "-q" + String.format("%02d", index)).toList()));
        when(riders.submitTrainingExam(any(), eq(examVersion), any())).thenReturn(
                new TrainingExamResult(true, 80, 16, examVersion, V2TradeEndpointHarness.T0));

        mvc.perform(post("/api/v2/errand/riders/me/training-pass")
                        .header("Authorization", "Bearer rider-token")
                        .header("Idempotency-Key", IDEMPOTENT)
                        .contentType("application/json")
                        .content(trainingExamRequest()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passed").value(true))
                .andExpect(jsonPath("$.score").value(80))
                .andExpect(jsonPath("$.correctCount").value(16))
                .andExpect(jsonPath("$.examVersion").value(examVersion));

        mvc.perform(get("/api/v2/errand/riders/me/training-pass")
                        .header("Authorization", "Bearer rider-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.examVersion").value(examVersion))
                .andExpect(jsonPath("$.passScore").value(80))
                .andExpect(jsonPath("$.passed").value(true))
                .andExpect(jsonPath("$.questionIds.length()").value(20));
        ArgumentCaptor<List<TrainingExamAnswer>> answers =
                ArgumentCaptor.forClass((Class) List.class);
        verify(riders).submitTrainingExam(any(), eq(examVersion), answers.capture());
        assertThat(answers.getValue()).hasSize(20);
    }

    @Test
    @DisplayName("培训考试拒绝客户端伪造 score/passed 字段，且不调用判分服务")
    void trainingExamRejectsClientSuppliedResult() throws Exception {
        String forged = trainingExamRequest().replace("{\"examVersion\":",
                "{\"score\":100,\"passed\":true,\"examVersion\":");

        mvc.perform(post("/api/v2/errand/riders/me/training-pass")
                        .header("Authorization", "Bearer rider-token")
                        .header("Idempotency-Key", IDEMPOTENT)
                        .contentType("application/json")
                        .content(forged))
                .andExpect(status().isBadRequest());

        verify(riders, never()).submitTrainingExam(any(), any(), any());
    }

    private static String trainingExamRequest() {
        StringBuilder answers = new StringBuilder();
        for (int question = 1; question <= 20; question++) {
            if (question > 1) answers.append(',');
            int selectedOption = question <= 16 ? 1 : 0;
            answers.append("{\"questionId\":\"rider-training-2026-11-v1-q")
                    .append(String.format("%02d", question))
                    .append("\",\"selectedOption\":")
                    .append(selectedOption)
                    .append('}');
        }
        return "{\"examVersion\":\"rider-training-2026-11-v1\",\"answers\":[" + answers + "]}";
    }

    @Test
    @DisplayName("响应不带没有事实源的字段：completedCount / positiveRateBps 整个键缺席而不是填 0")
    void responseOmitsUnbackedCounters() throws Exception {
        when(riders.myProfile(any())).thenReturn(pendingProfile());

        mvc.perform(get("/api/v2/errand/riders/me").header("Authorization", "Bearer rider-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.completedCount").doesNotExist())
                .andExpect(jsonPath("$.positiveRateBps").doesNotExist());
    }

    @Test
    @DisplayName("GET /errand/riders/me/earnings：四个本人收益桶映射分单位、CNY，未结算口径不改写")
    void readMyEarningsMapsAllBucketsInMinorCurrency() throws Exception {
        when(riders.myEarnings(any())).thenReturn(new EarningsView(
                new EarningsBucketView(2, 1_200),
                new EarningsBucketView(5, 3_400),
                new EarningsBucketView(8, 6_700),
                new EarningsBucketView(21, 18_900)));

        mvc.perform(get("/api/v2/errand/riders/me/earnings").header("Authorization", "Bearer rider-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.today.completedCount").value(2))
                .andExpect(jsonPath("$.today.incomeMinor").value(1_200))
                .andExpect(jsonPath("$.today.currency").value("CNY"))
                .andExpect(jsonPath("$.week.completedCount").value(5))
                .andExpect(jsonPath("$.week.incomeMinor").value(3_400))
                .andExpect(jsonPath("$.week.currency").value("CNY"))
                .andExpect(jsonPath("$.month.completedCount").value(8))
                .andExpect(jsonPath("$.month.incomeMinor").value(6_700))
                .andExpect(jsonPath("$.month.currency").value("CNY"))
                .andExpect(jsonPath("$.lifetime.completedCount").value(21))
                .andExpect(jsonPath("$.lifetime.incomeMinor").value(18_900))
                .andExpect(jsonPath("$.lifetime.currency").value("CNY"));

        verify(riders).myEarnings(any());
    }

    @Test
    @DisplayName("GET /errand/riders/me/earnings：匿名请求先拒绝，不调用本人收益用例")
    void earningsRequiresAuthentication() throws Exception {
        mvc.perform(get("/api/v2/errand/riders/me/earnings"))
                .andExpect(status().isUnauthorized());

        verify(riders, never()).myEarnings(any());
    }

    @Test
    @DisplayName("GET /errand/riders/me：无档案行时 404（契约的 NONE 由这里表达）")
    void missingProfileIsFourOhFour() throws Exception {
        when(riders.myProfile(any())).thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("尚未创建骑手档案"));

        mvc.perform(get("/api/v2/errand/riders/me").header("Authorization", "Bearer rider-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    @DisplayName("PUT /errand/riders/me：全量替换自助三字段，未提交的 online 保持 null 语义")
    void updateProfileKeepsAbsentOnlineFlagUncoerced() throws Exception {
        when(riders.updateMyProfile(any(), any())).thenReturn(pendingProfile());

        mvc.perform(put("/api/v2/errand/riders/me").header("Authorization", "Bearer rider-token")
                        .header("Idempotency-Key", IDEMPOTENT).contentType("application/json")
                        .content("""
                                {"serviceAreas":["图书馆","南门"],"vehicleType":"BICYCLE"}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("PENDING"));

        ArgumentCaptor<UpdateRiderProfile> captor = ArgumentCaptor.forClass(UpdateRiderProfile.class);
        verify(riders).updateMyProfile(any(), captor.capture());
        assertThat(captor.getValue().serviceAreas()).containsExactly("图书馆", "南门");
        assertThat(captor.getValue().vehicleType()).isEqualTo(RiderSelfService.VehicleType.BICYCLE);
        // null ≠ false：把"没提交"读成"关掉在线"会让一次局部改动悄悄把骑手踢下线。
        assertThat(captor.getValue().online()).isNull();
    }

    @Test
    @DisplayName("PUT /errand/riders/me 带上 qualificationLevel 即 400，且一次都不进领域")
    void selfServiceCannotEscalateQualification() throws Exception {
        mvc.perform(put("/api/v2/errand/riders/me").header("Authorization", "Bearer rider-token")
                        .header("Idempotency-Key", IDEMPOTENT).contentType("application/json")
                        .content("""
                                {"serviceAreas":["东苑"],"vehicleType":"BICYCLE",
                                 "qualificationLevel":"PRO","approvedAt":"2026-09-19T08:00:00Z"}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        verify(riders, never()).updateMyProfile(any(), any());
    }

    @Test
    @DisplayName("PUT /errand/riders/me：缺幂等键、空服务区域、缺出行方式、区域超 20 项都是 400")
    void updateRequestShapeIsEnforced() throws Exception {
        mvc.perform(put("/api/v2/errand/riders/me").header("Authorization", "Bearer rider-token")
                        .contentType("application/json")
                        .content("""
                                {"serviceAreas":["东苑"],"vehicleType":"BICYCLE"}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(put("/api/v2/errand/riders/me").header("Authorization", "Bearer rider-token")
                        .header("Idempotency-Key", IDEMPOTENT).contentType("application/json")
                        .content("""
                                {"serviceAreas":[],"vehicleType":"BICYCLE"}"""))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/v2/errand/riders/me").header("Authorization", "Bearer rider-token")
                        .header("Idempotency-Key", IDEMPOTENT).contentType("application/json")
                        .content("""
                                {"serviceAreas":["东苑"]}"""))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/v2/errand/riders/me").header("Authorization", "Bearer rider-token")
                        .header("Idempotency-Key", IDEMPOTENT).contentType("application/json")
                        .content("""
                                {"serviceAreas":["东苑"],"vehicleType":"HOVERBOARD"}"""))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/v2/errand/riders/me").header("Authorization", "Bearer rider-token")
                        .header("Idempotency-Key", IDEMPOTENT).contentType("application/json")
                        .content("""
                                {"serviceAreas":["区域1","区域2","区域3","区域4","区域5","区域6","区域7","区域8",
                                 "区域9","区域10","区域11","区域12","区域13","区域14","区域15","区域16",
                                 "区域17","区域18","区域19","区域20","区域21"],"vehicleType":"BICYCLE"}"""))
                .andExpect(status().isBadRequest());

        verify(riders, never()).updateMyProfile(any(), any());
    }

    @Test
    @DisplayName("乐观锁冲突照契约出 409，不在交付层降级成 200")
    void conflictIsPropagated() throws Exception {
        when(riders.updateMyProfile(any(), any())).thenThrow(ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("档案已被并发修改"));

        mvc.perform(put("/api/v2/errand/riders/me").header("Authorization", "Bearer rider-token")
                        .header("Idempotency-Key", IDEMPOTENT).contentType("application/json")
                        .content("""
                                {"serviceAreas":["东苑"],"vehicleType":"BICYCLE"}"""))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OPTIMISTIC_LOCK_CONFLICT"));
    }

    @Test
    @DisplayName("GET /errand/riders/me/eligibility：契约形状，只有 requiredDocuments 没有事实源所以键缺席")
    void eligibilityShape() throws Exception {
        when(riders.myEligibility(any())).thenReturn(new EligibilityView(false,
                RiderEligibility.Decision.RIDER_INACTIVE, List.of("RIDER_INACTIVE：档案待审批"),
                List.of(RiderDocument.Type.STUDENT_CARD), "terms-2026-v1", "terms-2026-v1", null,
                V2TradeEndpointHarness.T0));

        mvc.perform(get("/api/v2/errand/riders/me/eligibility").header("Authorization", "Bearer rider-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eligible").value(false))
                .andExpect(jsonPath("$.reasons[0]").value("RIDER_INACTIVE：档案待审批"))
                .andExpect(jsonPath("$.submittedDocuments[0]").value("STUDENT_CARD"))
                .andExpect(jsonPath("$.acceptedTermsVersion").value("terms-2026-v1"))
                .andExpect(jsonPath("$.riderTermsVersion").value("terms-2026-v1"))
                .andExpect(jsonPath("$.evaluatedAt").value(V2TradeEndpointHarness.ISO_T0))
                .andExpect(jsonPath("$.denialCodes[0]").value("ACCOUNT_NOT_ACTIVE"))
                .andExpect(jsonPath("$.requiredDocuments").doesNotExist());
    }

    @Test
    @DisplayName("GET /errand/riders/me/eligibility：平台当前条款版本 riderTermsVersion 恒下发（端上据此渲染待同意条款），从未提交时 acceptedTermsVersion 缺席")
    void eligibilityEmitsRiderTermsVersion() throws Exception {
        when(riders.myEligibility(any())).thenReturn(new EligibilityView(true, RiderEligibility.Decision.ELIGIBLE,
                List.of(), List.of(), null, "terms-2027-v3", null, V2TradeEndpointHarness.T0));

        mvc.perform(get("/api/v2/errand/riders/me/eligibility").header("Authorization", "Bearer rider-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eligible").value(true))
                .andExpect(jsonPath("$.riderTermsVersion").value("terms-2027-v3"))
                .andExpect(jsonPath("$.acceptedTermsVersion").doesNotExist());
    }

    /**
     * 领域判定 → 契约稳定错误码的全映射。逐条测而不是只测一条：客户端要按码分支，
     * 而"时段外/等级低/配额满"三件事在契约里同码——只测一条就无法发现有人把
     * {@code DAILY_QUOTA_EXCEEDED} 单独映射成 {@code QUOTA_EXCEEDED}（那会让骑手页多出一条未知分支）。
     */
    @ParameterizedTest
    @CsvSource({
            "RIDER_INACTIVE, ACCOUNT_NOT_ACTIVE",
            "RIDER_BANNED, ACCOUNT_DISABLED",
            "CAMPUS_MISMATCH, TENANT_MISMATCH",
            "TIER_TOO_LOW, ERRAND_RIDER_NOT_ELIGIBLE",
            "OUT_OF_SERVICE_WINDOW, ERRAND_RIDER_NOT_ELIGIBLE",
            "DISTANCE_EXCEEDED, ERRAND_RIDER_NOT_ELIGIBLE",
            "DAILY_QUOTA_EXCEEDED, ERRAND_RIDER_NOT_ELIGIBLE"
    })
    @DisplayName("被拒时 denialCodes 恰好一个稳定码，人读原因留在 reasons 里")
    void denialCodesAreMappedFromDomainDecision(RiderEligibility.Decision decision, String expectedCode)
            throws Exception {
        when(riders.myEligibility(any())).thenReturn(new EligibilityView(false, decision,
                List.of("当日已接单 5 单，达到配额 5"), List.of(), null, "terms-2026-v1", null,
                V2TradeEndpointHarness.T0));

        mvc.perform(get("/api/v2/errand/riders/me/eligibility").header("Authorization", "Bearer rider-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eligible").value(false))
                .andExpect(jsonPath("$.denialCodes[0]").value(expectedCode))
                .andExpect(jsonPath("$.denialCodes[1]").doesNotExist())
                .andExpect(jsonPath("$.reasons[0]").value("当日已接单 5 单，达到配额 5"));
    }

    @Test
    @DisplayName("可接单时 denialCodes 与 submittedDocuments 整个键缺席，不给空数组")
    void eligibleResponseOmitsDenialCodes() throws Exception {
        when(riders.myEligibility(any())).thenReturn(new EligibilityView(true, RiderEligibility.Decision.ELIGIBLE,
                List.of(), List.of(), null, "terms-2026-v1", null, V2TradeEndpointHarness.T0));

        mvc.perform(get("/api/v2/errand/riders/me/eligibility").header("Authorization", "Bearer rider-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eligible").value(true))
                .andExpect(jsonPath("$.denialCodes").doesNotExist())
                .andExpect(jsonPath("$.reasons").doesNotExist())
                .andExpect(jsonPath("$.submittedDocuments").doesNotExist());
    }

    @Test
    @DisplayName("PUT /errand/riders/me/eligibility：材料与条款版本原样进用例，返回重新评估后的结论")
    void submitDocumentsMapsToUseCase() throws Exception {
        when(riders.submitDocuments(any(), any())).thenReturn(new EligibilityView(false,
                RiderEligibility.Decision.RIDER_INACTIVE, List.of("RIDER_INACTIVE：档案待审批"),
                List.of(RiderDocument.Type.ID_CARD), "terms-2026-v1", "terms-2026-v1", null,
                V2TradeEndpointHarness.T0));

        mvc.perform(put("/api/v2/errand/riders/me/eligibility")
                        .header("Authorization", "Bearer rider-token")
                        .header("Idempotency-Key", IDEMPOTENT).contentType("application/json")
                        .content("""
                                {"documents":[{"type":"ID_CARD","mediaId":"%s"}],
                                 "acceptedTermsVersion":"terms-2026-v1"}
                                """.formatted(V2TradeEndpointHarness.MEDIA.value())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.submittedDocuments[0]").value("ID_CARD"))
                .andExpect(jsonPath("$.acceptedTermsVersion").value("terms-2026-v1"));

        ArgumentCaptor<RiderApplicationService.SubmitDocuments> captor =
                ArgumentCaptor.forClass(RiderApplicationService.SubmitDocuments.class);
        verify(riders).submitDocuments(any(), captor.capture());
        assertThat(captor.getValue().documents()).singleElement().satisfies(row -> {
            assertThat(row.type()).isEqualTo(RiderDocument.Type.ID_CARD);
            assertThat(row.mediaId()).isEqualTo(V2TradeEndpointHarness.MEDIA);
        });
        assertThat(captor.getValue().acceptedTermsVersion()).isEqualTo("terms-2026-v1");
    }

    @Test
    @DisplayName("PUT /errand/riders/me/eligibility：空材料清单与契约外字段都是 400")
    void submitRequestShapeIsEnforced() throws Exception {
        mvc.perform(put("/api/v2/errand/riders/me/eligibility").header("Authorization", "Bearer rider-token")
                        .header("Idempotency-Key", IDEMPOTENT).contentType("application/json")
                        .content("""
                                {"documents":[],"acceptedTermsVersion":"terms-2026-v1"}"""))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/v2/errand/riders/me/eligibility").header("Authorization", "Bearer rider-token")
                        .header("Idempotency-Key", IDEMPOTENT).contentType("application/json")
                        .content("""
                                {"documents":[{"type":"ID_CARD","mediaId":"%s","level":"PRO"}],
                                 "acceptedTermsVersion":"terms-2026-v1"}
                                """.formatted(V2TradeEndpointHarness.MEDIA.value())))
                .andExpect(status().isBadRequest());

        verify(riders, never()).submitDocuments(any(), any());
    }

    @Test
    @DisplayName("四条路由都要求登录：匿名先吃 401")
    void allRoutesRequireAuthentication() throws Exception {
        mvc.perform(get("/api/v2/errand/riders/me")).andExpect(status().isUnauthorized());
        mvc.perform(put("/api/v2/errand/riders/me").contentType("application/json")
                        .content("""
                                {"serviceAreas":["东苑"],"vehicleType":"BICYCLE"}"""))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v2/errand/riders/me/eligibility")).andExpect(status().isUnauthorized());
        mvc.perform(put("/api/v2/errand/riders/me/eligibility").contentType("application/json")
                        .content("""
                                {"documents":[{"type":"ID_CARD","mediaId":"%s"}],
                                 "acceptedTermsVersion":"terms-2026-v1"}
                                """.formatted(V2TradeEndpointHarness.MEDIA.value())))
                .andExpect(status().isUnauthorized());
    }

    private static RiderProfileView pendingProfile() {
        return new RiderProfileView(V2TradeEndpointHarness.RIDER, RiderProfile.State.PENDING, List.of("东苑"),
                RiderSelfService.VehicleType.ELECTRIC, true, "terms-2026-v1", V2TradeEndpointHarness.T0);
    }
}
