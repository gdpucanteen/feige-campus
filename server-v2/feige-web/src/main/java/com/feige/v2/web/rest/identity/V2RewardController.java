package com.feige.v2.web.rest.identity;

import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.RewardApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 积分商城用户侧交付面（V135，契约 {@code listRewardCatalog} / {@code listMyRewardRedemptions} /
 * {@code redeemReward}）。
 *
 * <p>Controller 只做取态与投影：租户与账号只来自签名态，目录/库存/限购/扣分裁决全在应用服务；
 * 兑换必须带 {@code Idempotency-Key}（缺或非法 400），重放由库上的 {@code uk_redemption_idem} 收敛。
 */
@RestController
@RequestMapping("/api/v2/rewards")
public class V2RewardController {

    private final RewardApplicationService rewards;

    public V2RewardController(RewardApplicationService rewards) {
        this.rewards = rewards;
    }

    /** 契约 {@code GET /api/v2/rewards}：此刻可兑的目录 + 我的余额与已兑次数。 */
    @GetMapping
    public CatalogView catalog(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        RewardApplicationService.CatalogView view = rewards.catalog(actor.tenantId(), actor.actorId());
        List<RewardItemView> items = view.rewards().stream()
                .map(reward -> new RewardItemView(reward.code(), reward.name(), reward.description(),
                        reward.costPoints(), reward.stockRemaining(), reward.perAccountLimit(), reward.usedByMe(),
                        reward.startsAt(), reward.expiresAt(), reward.affordable()))
                .toList();
        return new CatalogView(view.availablePoints(), items);
    }

    /** 契约 {@code GET /api/v2/rewards/mine}：我的兑换记录（新单在前）。 */
    @GetMapping("/mine")
    public RedemptionPageView mine(@RequestParam(required = false) String cursor,
                                   @RequestParam(defaultValue = "20") int limit,
                                   HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        RewardApplicationService.RedemptionPage page =
                rewards.mine(actor.tenantId(), actor.actorId(), parseCursor(cursor), limit);
        return new RedemptionPageView(page.items().stream().map(V2RewardController::viewOf).toList(),
                page.nextCursor(), page.hasMore());
    }

    /** 契约 {@code POST /api/v2/rewards/{code}/redeem}：扣分兑换，返回带核销码的凭证。 */
    @PostMapping("/{code}/redeem")
    public RedeemResultView redeem(@PathVariable("code") String code, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("兑换积分商品必须携带 Idempotency-Key 头");
        }
        RewardApplicationService.RedeemResult result =
                rewards.redeem(actor.tenantId(), actor.actorId(), code, key.value());
        return new RedeemResultView(viewOf(result.redemption()), result.remainingPoints(), result.replayed());
    }

    private static RedemptionView viewOf(RewardApplicationService.RedemptionView view) {
        return new RedemptionView(view.id(), view.rewardCode(), view.rewardName(), view.costPoints(),
                view.claimCode(), view.state(), view.createdAt(), view.fulfilledAt());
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

    /** 契约 {@code RewardCatalogEntry}。 */
    public record RewardItemView(String code, String name, String description, int costPoints,
                                 Integer stockRemaining, int perAccountLimit, int usedByMe, Instant startsAt,
                                 Instant expiresAt, boolean affordable) {
    }

    /** 契约 {@code RewardCatalogResponse}。 */
    public record CatalogView(long availablePoints, List<RewardItemView> rewards) {
    }

    /** 契约 {@code RewardRedemptionEntry}。 */
    public record RedemptionView(String id, String rewardCode, String rewardName, int costPoints, String claimCode,
                                 String state, Instant createdAt, Instant fulfilledAt) {
    }

    /** 契约 {@code RewardRedemptionPage}。 */
    public record RedemptionPageView(List<RedemptionView> items, String nextCursor, boolean hasMore) {
    }

    /** 契约 {@code RewardRedeemResult}。 */
    public record RedeemResultView(RedemptionView redemption, long remainingPoints, boolean replayed) {
    }
}
