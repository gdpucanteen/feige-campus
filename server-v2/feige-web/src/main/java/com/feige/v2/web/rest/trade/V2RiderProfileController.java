package com.feige.v2.web.rest.trade;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.application.RiderApplicationService;
import com.feige.v2.commerce.domain.errand.RiderDocument;
import com.feige.v2.commerce.domain.errand.RiderEligibility;
import com.feige.v2.commerce.domain.errand.RiderSelfService;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 骑手自助服务（契约 {@code getMyRiderProfile} / {@code updateMyRiderProfile} /
 * {@code getMyRiderEligibility} / {@code submitMyRiderEligibility}）。
 *
 * <h2>这条交付面不允许存在的能力</h2>
 * <p>契约的两个请求体里都<b>没有</b>资质等级、审批结果、停用截止时间，本类也因此<b>不接受</b>任何
 * 这类字段：请求形状由契约固定（全局 {@code fail-on-unknown-properties} 会把多带的键拒成 400），
 * 而应用服务的入参类型（{@code RiderSelfService}）里根本没有那些字段。
 * "骑手不能自提资质"在两处同时成立，才是 V1 那个越权面的完整修复。
 *
 * <h2>契约字段与事实源</h2>
 * <ul>
 *   <li>{@code state}：派生值（V18 没有 state 列），来自"档案行存在 + approved_at + suspended_until"，
 *       契约的 {@code NONE} 表示"还没有档案行"，由 {@code GET /riders/me} 的 404 表达；</li>
 *   <li>{@code completedCount} / {@code positiveRateBps}：<b>省略</b>。前者要按
 *       {@code errand_order} 的完成事实计数（那是订单聚合的读模型，端口今天不提供该计数），
 *       后者要骑手评价事实（V1~V18 只有 {@code course_rating}，没有骑手评价表）。
 *       填 0 会把"还没有评价"与"好评率 0%"说成同一件事；</li>
 *   <li>{@code denialCodes}：契约要，且是 {@code ErrorCode} 枚举——领域判定与它不是一对一，
 *       映射见 {@link #denialCodeOf}（账号事实有精确码，时段/等级/距离/配额统一落
 *       {@code ERRAND_RIDER_NOT_ELIGIBLE}，差在哪一项由 {@code reasons} 说明）；
 *       {@code eligible=true} 时整个键缺席而不是给一个空数组；</li>
 *   <li>{@code requiredDocuments}：省略。"哪些材料是必需的"是学校策略事实，V2 没有任何配置或表
 *       承载它（{@code CommercePolicy} 里也没有该维度），所以宁可不答。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v2/errand/riders")
public class V2RiderProfileController {

    private final RiderApplicationService riders;

    public V2RiderProfileController(RiderApplicationService riders) {
        this.riders = Objects.requireNonNull(riders, "riders");
    }

    // ------------------------------------------------------------------ 我的档案

    /** 我的骑手档案（契约 404 = 还没有档案行）。 */
    @GetMapping("/me")
    public RiderProfileView getMyRiderProfile(HttpServletRequest request) {
        return viewOf(riders.myProfile(V2Requests.tenant(request)));
    }

    /**
     * 更新我的骑手档案（契约 PUT，全量替换自助字段；无档案时建档为"待审批的最低资质"）。
     */
    @PutMapping("/me")
    public RiderProfileView updateMyRiderProfile(@RequestBody @Valid RiderProfileUpdateRequest body,
                                                 HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request, "更新骑手档案");
        return viewOf(riders.updateMyProfile(actor, new RiderApplicationService.UpdateRiderProfile(
                body.serviceAreas(), vehicleTypeOf(body.vehicleType()), body.online())));
    }

    // ------------------------------------------------------------------ 我的资质

    /** 我现在的接单资格（判定与接单路径同源）。 */
    @GetMapping("/me/eligibility")
    public RiderEligibilityView getMyRiderEligibility(HttpServletRequest request) {
        return viewOf(riders.myEligibility(V2Requests.tenant(request)));
    }

    // ------------------------------------------------------------------ 收益看板

    /** 契约 {@code ErrandRiderEarningsBucket}（金额为分 + 同级币种；未结算单计 0）。 */
    public record ErrandRiderEarningsBucket(long completedCount, long incomeMinor, String currency) {
    }

    /** 契约 {@code ErrandRiderEarningsView}（今日 / 近 7 天 / 近 30 天 / 累计；金额为分，未结算单计 0）。 */
    public record ErrandRiderEarningsView(ErrandRiderEarningsBucket today,
                                          ErrandRiderEarningsBucket week,
                                          ErrandRiderEarningsBucket month,
                                          ErrandRiderEarningsBucket lifetime) {
    }

    /** 骑手收益看板（P1）：本人视角，完结订单结算口径；无档案行也回零值桶。 */
    @GetMapping("/me/earnings")
    public ErrandRiderEarningsView getMyEarnings(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        RiderApplicationService.EarningsView view = riders.myEarnings(actor);
        return new ErrandRiderEarningsView(
                new ErrandRiderEarningsBucket(view.today().completedCount(), view.today().incomeMinor(), "CNY"),
                new ErrandRiderEarningsBucket(view.week().completedCount(), view.week().incomeMinor(), "CNY"),
                new ErrandRiderEarningsBucket(view.month().completedCount(), view.month().incomeMinor(), "CNY"),
                new ErrandRiderEarningsBucket(view.lifetime().completedCount(), view.lifetime().incomeMinor(),
                        "CNY"));
    }

    /** 当前题库版本与题目 ID 列表；正确选项不随接口下发。 */
    @GetMapping("/me/training-pass")
    public TrainingExamCatalogView getTrainingExam(HttpServletRequest request) {
        RiderApplicationService.TrainingExamCatalog catalog = riders.trainingExamCatalog(V2Requests.tenant(request));
        return new TrainingExamCatalogView(catalog.examVersion(), catalog.passScore(), catalog.passed(),
                catalog.questionIds());
    }

    /** 服务端根据版本化题库核对逐题答案，客户端不得提交分数。 */
    @PostMapping("/me/training-pass")
    public TrainingExamView submitTrainingPass(@RequestBody @Valid TrainingExamRequest body,
                                               HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request, "提交骑手规则培训考试成绩");
        RiderApplicationService.TrainingExamResult result = riders.submitTrainingExam(actor, body.examVersion(),
                body.answers().stream().map(answer -> new RiderApplicationService.TrainingExamAnswer(
                        answer.questionId(), answer.selectedOption())).toList());
        return new TrainingExamView(result.passed(), result.score(), result.correctCount(), result.examVersion());
    }

    /**
     * 提交/更新资质材料并接受服务条款。
     *
     * <p>契约把这条路由命名为 {@code submitMyRiderEligibility}，但它的语义是"提交材料 + 接受条款"，
     * <b>不是</b>"提交后资质就变了"：资质等级与审批仍由平台侧决定，所以响应里的 {@code eligible}
     * 通常仍是 false（待审批），这不是失败而是事实。
     */
    @PutMapping("/me/eligibility")
    public RiderEligibilityView submitMyRiderEligibility(@RequestBody @Valid RiderEligibilitySubmitRequest body,
                                                         HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request, "提交骑手资质材料");
        return viewOf(riders.submitDocuments(actor, new RiderApplicationService.SubmitDocuments(
                body.documents().stream().map(row -> new RiderApplicationService.DocumentSubmission(
                        documentTypeOf(row.type()), row.mediaId())).toList(), body.acceptedTermsVersion())));
    }

    // ------------------------------------------------------------------ 契约形状（请求）

    /** 契约 {@code RiderProfileUpdateRequest}：必填两项 + 可缺席的在线开关。 */
    public record RiderProfileUpdateRequest(
            @NotEmpty @Size(max = 20) List<@NotBlank @Size(max = 64) String> serviceAreas,
            @NotNull VehicleType vehicleType, Boolean online) {
    }

    /** 契约 {@code RiderProfileUpdateRequest.vehicleType}。 */
    public enum VehicleType {
        ON_FOOT, BICYCLE, ELECTRIC, CAR
    }

    /** 契约 {@code RiderEligibilitySubmitRequest}。 */
    public record RiderEligibilitySubmitRequest(
            @Valid @NotEmpty @Size(max = 10) List<DocumentItem> documents,
            @NotBlank @Size(max = 32) String acceptedTermsVersion) {
    }

    public record TrainingExamRequest(@NotBlank @Size(max = 64) String examVersion,
                                      @NotEmpty @Size(min = 20, max = 20) List<@Valid TrainingExamAnswerRequest> answers) {
    }

    public record TrainingExamAnswerRequest(@NotBlank @Size(max = 64) String questionId,
                                            @NotNull @jakarta.validation.constraints.Min(0)
                                            @jakarta.validation.constraints.Max(3) Integer selectedOption) {
    }

    public record TrainingExamCatalogView(String examVersion, int passScore, boolean passed,
                                          List<String> questionIds) {
    }

    public record TrainingExamView(boolean passed, int score, int correctCount, String examVersion) {
    }

    /** 契约 {@code RiderEligibilitySubmitRequest.documents[]}。 */
    public record DocumentItem(@NotNull DocumentType type, @NotNull PublicId mediaId) {
    }

    /** 契约材料类型枚举（与领域 {@code RiderDocument.Type} 同名同集）。 */
    public enum DocumentType {
        STUDENT_CARD, ID_CARD, HEALTH_CODE, VEHICLE_LICENSE
    }

    // ------------------------------------------------------------------ 契约形状（响应）

    /** 契约 {@code RiderProfile} 的可交付子集（缺席字段见类注释）。 */
    public record RiderProfileView(String userId, String state, boolean online, List<String> serviceAreas,
                                   String vehicleType, Instant updatedAt) {
    }

    /** 契约 {@code RiderEligibility} 的可交付子集（缺席字段见类注释）。 */
    public record RiderEligibilityView(boolean eligible, List<ErrorCode> denialCodes, List<String> reasons,
                                       List<String> submittedDocuments, String acceptedTermsVersion,
                                       String riderTermsVersion, String deniedReason, Instant evaluatedAt) {
    }

    // ------------------------------------------------------------------ 映射

    private static RiderProfileView viewOf(RiderApplicationService.RiderProfileView profile) {
        return new RiderProfileView(profile.riderId().value(), profile.state().name(), profile.online(),
                profile.serviceAreas().isEmpty() ? null : profile.serviceAreas(),
                profile.vehicleType() == null ? null : profile.vehicleType().name(), profile.updatedAt());
    }

    private static RiderEligibilityView viewOf(RiderApplicationService.EligibilityView eligibility) {
        return new RiderEligibilityView(eligibility.eligible(),
                eligibility.eligible() ? null : List.of(denialCodeOf(eligibility.decision())),
                eligibility.reasons().isEmpty() ? null : eligibility.reasons(),
                eligibility.submittedDocuments().isEmpty() ? null
                        : eligibility.submittedDocuments().stream().map(RiderDocument.Type::name).toList(),
                eligibility.acceptedTermsVersion(), eligibility.riderTermsVersion(), eligibility.deniedReason(),
                eligibility.evaluatedAt());
    }

    /**
     * 领域判定 → 契约稳定错误码。账号事实有精确对应（未激活/封禁/跨校），驳回、时段、等级、距离、配额
     * 在契约 {@code ErrorCode} 里没有专属位，统一落到 {@code ERRAND_RIDER_NOT_ELIGIBLE}
     * ——它是契约里唯一"骑手资质不符合"的码，差在哪一项由 {@code reasons} 里的领域原话说明。
     * 两栏合起来才不丢信息：只给 reasons 会让客户端按中文文案分支，只给码会丢掉"差在哪一项"。
     *
     * <p>{@code RIDER_OFFLINE}（P2-27）落在 {@code ACCOUNT_NOT_ACTIVE}：骑手自己关掉了在线接单，
     * 账号事实上是"此刻不接单"，与"未激活"同一族；具体差在哪一项仍由 {@code reasons} 说明。
     *
     * <p>{@code ZONE_NOT_ALLOWED}（P3-29）与 {@code OUT_OF_SERVICE_WINDOW} 同族：两者都是
     * "服务范围"而非"骑手身份"，契约里同样没有专属位，一起落 {@code ERRAND_RIDER_NOT_ELIGIBLE}。
     *
     * <p>{@code ELIGIBLE} 走到这里属于装配错误（上层已按 eligible 分支），显式 500 而不是静默给个码：
     * "可接单却被标成被拒"这种错必须在开发期就炸出来。
     */
    private static ErrorCode denialCodeOf(RiderEligibility.Decision decision) {
        return switch (decision) {
            case RIDER_INACTIVE -> ErrorCode.ACCOUNT_NOT_ACTIVE;
            case RIDER_OFFLINE -> ErrorCode.ACCOUNT_NOT_ACTIVE;
            case RIDER_BANNED -> ErrorCode.ACCOUNT_DISABLED;
            case RIDER_DENIED -> ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE;
            case CAMPUS_MISMATCH -> ErrorCode.TENANT_MISMATCH;
            case TIER_TOO_LOW, OUT_OF_SERVICE_WINDOW, ZONE_NOT_ALLOWED, DISTANCE_EXCEEDED,
                    DAILY_QUOTA_EXCEEDED -> ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE;
            case ELIGIBLE -> throw ErrorCode.INTERNAL_ERROR.of("可接单的结论不应进入拒绝码映射");
        };
    }

    // ------------------------------------------------------------------ 私有

    private static RiderSelfService.VehicleType vehicleTypeOf(VehicleType vehicleType) {
        return RiderSelfService.VehicleType.valueOf(vehicleType.name());
    }

    private static RiderDocument.Type documentTypeOf(DocumentType type) {
        return RiderDocument.Type.valueOf(type.name());
    }

    /**
     * 幂等键前置。两条 PUT 都是"全量替换/整行重投"，同一请求体重放不改变结果，
     * 但契约把这一头标成必填：缺头说明客户端没有重试意识，先 400 让它显式化，
     * 而不是收下之后既不去重也不告知。
     */
    private static void requireIdempotencyKey(HttpServletRequest request, String action) {
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of(action + "必须携带 Idempotency-Key 头");
        }
    }
}
