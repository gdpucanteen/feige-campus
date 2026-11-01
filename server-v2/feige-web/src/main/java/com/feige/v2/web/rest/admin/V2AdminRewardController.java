package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.RewardApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 积分商城管理端交付面（V135）：目录配置、兑换记录、到店核销与撤销。
 *
 * <p>租户只来自签名态（{@code V2AdminRequests.administrator}），请求体里没有任何 schoolId。
 * 四条写路径都落 {@code operation_audit}（理由必填），其中撤销退分与核销是"钱货两讫"的两端：
 * 核销只改状态，撤销必须同事务还库存、退积分，任一步失败整体回滚。
 *
 * <p>目录改写不撤销历史凭证：兑换行的 code/name/costPoints 是当时快照，管理员后续调价
 * 只影响此后的兑换。
 */
@RestController
@RequestMapping("/api/v2/admin/rewards")
public class V2AdminRewardController {

    private final RewardApplicationService rewards;
    private final AdminAuditService adminAudit;

    public V2AdminRewardController(RewardApplicationService rewards, AdminAuditService adminAudit) {
        this.rewards = rewards;
        this.adminAudit = adminAudit;
    }

    // ------------------------------------------------------------------ 目录

    /** 契约 {@code GET /api/v2/admin/rewards}：本校目录（含下架行），一次拉全、不翻页。 */
    @GetMapping
    public RewardListResponse list(@RequestParam(required = false) String state, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        String filter = AdminStateVocabulary.requireState("reward", state);
        List<RewardEntryView> rows = rewards.adminCatalog(admin.tenantId(), filter).stream()
                .map(V2AdminRewardController::viewOf)
                .toList();
        return new RewardListResponse(rows);
    }

    /** 契约 {@code POST /api/v2/admin/rewards}：新建奖励（同校同码唯一，重复 409）。 */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public RewardEntryView create(@RequestBody @Valid RewardCreateRequest body, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotencyKey(request, "新建积分奖励");
        RewardApplicationService.RewardAdminView created = rewards.createReward(admin.tenantId(), body.code(),
                body.name(), body.description(), body.costPoints(), body.stockTotal(), body.perAccountLimit(),
                body.startsAt(), body.expiresAt(), body.state());
        adminAudit.record(admin, AdminAuditService.SensitiveAction.REWARD_CREATE,
                "growth_reward", PublicId.parse(created.id()), body.reason(), null, null,
                "code=" + created.code() + " cost=" + created.costPoints() + " state=" + created.state(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return viewOf(created);
    }

    /** 契约 {@code PATCH /api/v2/admin/rewards/{id}}：改目录（库存不得改到已兑数量以下）。 */
    @PatchMapping("/{id}")
    public RewardEntryView update(@PathVariable("id") String id,
                                  @RequestBody @Valid RewardUpdateRequest body, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotencyKey(request, "改写积分奖励");
        PublicId rewardId = parseId(id, "奖励");
        RewardApplicationService.RewardAdminView updated = rewards.updateReward(admin.tenantId(), rewardId,
                body.name(), body.description(), body.costPoints(), body.stockTotal(), body.stockUnlimited(),
                body.perAccountLimit(), body.startsAt(), body.expiresAt(), body.state());
        adminAudit.record(admin, AdminAuditService.SensitiveAction.REWARD_UPDATE,
                "growth_reward", rewardId, body.reason(), null, null,
                "code=" + updated.code() + " cost=" + updated.costPoints() + " stockTotal=" + updated.stockTotal()
                        + " state=" + updated.state() + " version=" + updated.version(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return viewOf(updated);
    }

    // ------------------------------------------------------------------ 兑换记录与核销

    /** 契约 {@code GET /api/v2/admin/rewards/redemptions}：本校兑换记录（新单在前）。 */
    @GetMapping("/redemptions")
    public RedemptionPageView redemptions(@RequestParam(required = false) String state,
                                          @RequestParam(required = false) String cursor,
                                          @RequestParam(defaultValue = "20") int limit,
                                          HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        String filter = AdminStateVocabulary.requireState("rewardRedemption", state);
        RewardApplicationService.RedemptionPage page =
                rewards.adminRedemptions(admin.tenantId(), parseCursor(cursor), limit, filter);
        return new RedemptionPageView(page.items().stream().map(V2AdminRewardController::viewOf).toList(),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 契约 {@code POST /api/v2/admin/rewards/fulfillments}：按到店报出的核销码把单落到已核销。
     * 已核销重放返回同一张单（幂等），已撤销 409，码无效/别校码 404。
     */
    @PostMapping("/fulfillments")
    public RedemptionEntryView fulfill(@RequestBody @Valid RewardFulfillRequest body, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotencyKey(request, "核销积分兑换");
        RewardApplicationService.RedemptionView fulfilled =
                rewards.fulfill(admin.tenantId(), admin.actorId(), body.claimCode());
        adminAudit.record(admin, AdminAuditService.SensitiveAction.REWARD_FULFILL,
                "reward_redemption", PublicId.parse(fulfilled.id()), body.reason(), null, null,
                "claimCode=" + fulfilled.claimCode() + " reward=" + fulfilled.rewardCode()
                        + " cost=" + fulfilled.costPoints(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return viewOf(fulfilled);
    }

    /** 契约 {@code POST /api/v2/admin/rewards/redemptions/{id}/cancel}：撤销兑换并退分还库存。 */
    @PostMapping("/redemptions/{id}/cancel")
    public RedemptionEntryView cancel(@PathVariable("id") String id,
                                      @RequestBody @Valid RewardCancelRequest body, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotencyKey(request, "撤销积分兑换");
        PublicId redemptionId = parseId(id, "兑换记录");
        RewardApplicationService.RedemptionView cancelled = rewards.cancel(admin.tenantId(), redemptionId);
        adminAudit.record(admin, AdminAuditService.SensitiveAction.REWARD_CANCEL,
                "reward_redemption", redemptionId, body.reason(), null, null,
                "reward=" + cancelled.rewardCode() + " refundPoints=" + cancelled.costPoints()
                        + " state=" + cancelled.state(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return viewOf(cancelled);
    }

    // ------------------------------------------------------------------ 契约形状

    /** 契约 {@code AdminRewardEntry}。 */
    public record RewardEntryView(String id, String code, String name, String description, int costPoints,
                                  Integer stockTotal, int stockUsed, int perAccountLimit, Instant startsAt,
                                  Instant expiresAt, String state, Instant createdAt, Instant updatedAt,
                                  long version) {
    }

    /** 契约 {@code AdminRewardListResponse}。 */
    public record RewardListResponse(List<RewardEntryView> rewards) {
    }

    /** 契约 {@code AdminRewardRedemptionEntry}。 */
    public record RedemptionEntryView(String id, String accountId, String rewardCode, String rewardName,
                                      int costPoints, String claimCode, String state, Instant createdAt,
                                      Instant fulfilledAt) {
    }

    /** 契约 {@code AdminRewardRedemptionPage}。 */
    public record RedemptionPageView(List<RedemptionEntryView> items, String nextCursor, boolean hasMore) {
    }

    /** 契约 {@code AdminRewardCreateRequest}。 */
    public record RewardCreateRequest(
            @NotBlank @Size(max = 32) @Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9_-]{1,31}") String code,
            @NotBlank @Size(max = 64) String name,
            @Size(max = 255) String description,
            @Min(1) @Max(1000000) int costPoints,
            @Min(0) @Max(1000000) Integer stockTotal,
            @Min(1) @Max(100) Integer perAccountLimit,
            Instant startsAt, Instant expiresAt, String state,
            @NotBlank @Size(max = 512) String reason) {
    }

    /** 契约 {@code AdminRewardUpdateRequest}：缺席字段=不改写。 */
    public record RewardUpdateRequest(@Size(max = 64) String name, @Size(max = 255) String description,
                                      @Min(1) @Max(1000000) Integer costPoints,
                                      @Min(0) @Max(1000000) Integer stockTotal, Boolean stockUnlimited,
                                      @Min(1) @Max(100) Integer perAccountLimit,
                                      Instant startsAt, Instant expiresAt, String state,
                                      @NotBlank @Size(max = 512) String reason) {
    }

    /**
     * 契约 {@code AdminRewardFulfillRequest}。
     *
     * <p>码的形状不在这里判：契约写的是 {@code minLength 1 / maxLength 16 + 服务端归一易混字符}，
     * 店员照小票敲的小写/混 I 与 O 的码要能核销掉，归一与最终裁决（8 位 Crockford、本校、未撤销）
     * 都在用例里；这里加 @Pattern 只会把一个 404「查无此码」变成语义错的 400。
     */
    public record RewardFulfillRequest(
            @NotBlank @Size(min = 1, max = 16) String claimCode,
            @NotBlank @Size(max = 512) String reason) {
    }

    /** 契约 {@code AdminRewardCancelRequest}。 */
    public record RewardCancelRequest(@NotBlank @Size(max = 512) String reason) {
    }

    // ------------------------------------------------------------------ 私有

    private static RewardEntryView viewOf(RewardApplicationService.RewardAdminView view) {
        return new RewardEntryView(view.id(), view.code(), view.name(), view.description(), view.costPoints(),
                view.stockTotal(), view.stockUsed(), view.perAccountLimit(), view.startsAt(), view.expiresAt(),
                AdminStateVocabulary.requireEmitted("AdminRewardEntry.state", view.state()), view.createdAt(),
                view.updatedAt(), view.version());
    }

    private static RedemptionEntryView viewOf(RewardApplicationService.RedemptionView view) {
        return new RedemptionEntryView(view.id(), view.accountId(), view.rewardCode(), view.rewardName(),
                view.costPoints(), view.claimCode(),
                AdminStateVocabulary.requireEmitted("AdminRewardRedemptionEntry.state", view.state()),
                view.createdAt(), view.fulfilledAt());
    }

    private static void requireIdempotencyKey(HttpServletRequest request, String action) {
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("管理端" + action + "必须携带 Idempotency-Key 头");
        }
    }

    private static PublicId parseId(String raw, String what) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of(what + " id 必须是合法 UUID");
        }
        return PublicId.parse(raw);
    }

    private static PublicId parseCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        if (!PublicId.isValid(cursor.trim())) {
            throw ErrorCode.VALIDATION_FAILED.of("cursor 必须是合法 UUID");
        }
        return PublicId.parse(cursor.trim());
    }
}
