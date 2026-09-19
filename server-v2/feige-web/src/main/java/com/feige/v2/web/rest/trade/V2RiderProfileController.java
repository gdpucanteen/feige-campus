package com.feige.v2.web.rest.trade;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.application.RiderApplicationService;
import com.feige.v2.commerce.domain.errand.RiderDocument;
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
 *   <li>{@code denialCodes}：省略。{@code RiderStanding} 的判定值（RIDER_INACTIVE、
 *       OUT_OF_SERVICE_WINDOW、DAILY_QUOTA_EXCEEDED…）在契约的稳定错误码清单里没有对应位，
 *       硬映射成 {@code ACCOUNT_NOT_ACTIVE}/{@code CONFLICT} 会凭猜测改变客户端的分支逻辑。
 *       人读原因走 {@code reasons}；</li>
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
    public record RiderEligibilityView(boolean eligible, List<String> reasons, List<String> submittedDocuments,
                                       String acceptedTermsVersion, Instant evaluatedAt) {
    }

    // ------------------------------------------------------------------ 映射

    private static RiderProfileView viewOf(RiderApplicationService.RiderProfileView profile) {
        return new RiderProfileView(profile.riderId().value(), profile.state().name(), profile.online(),
                profile.serviceAreas().isEmpty() ? null : profile.serviceAreas(),
                profile.vehicleType() == null ? null : profile.vehicleType().name(), profile.updatedAt());
    }

    private static RiderEligibilityView viewOf(RiderApplicationService.EligibilityView eligibility) {
        return new RiderEligibilityView(eligibility.eligible(),
                eligibility.reasons().isEmpty() ? null : eligibility.reasons(),
                eligibility.submittedDocuments().isEmpty() ? null
                        : eligibility.submittedDocuments().stream().map(RiderDocument.Type::name).toList(),
                eligibility.acceptedTermsVersion(), eligibility.evaluatedAt());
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
