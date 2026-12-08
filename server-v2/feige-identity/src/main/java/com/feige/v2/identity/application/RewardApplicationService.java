package com.feige.v2.identity.application;

import com.feige.v2.contracts.tenant.ActiveTenant;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.identity.domain.GrowthReward;
import com.feige.v2.identity.domain.RewardRedemption;
import com.feige.v2.identity.port.RewardRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * 积分兑换用例（V135）：目录展示、扣分兑换、到店核销、撤销退分。
 *
 * <h2>兑换为什么必须包在一条事务里</h2>
 * <p>一次兑换动四处：占库存（条件 UPDATE）、落兑换行（唯一键）、扣积分（条件 UPDATE + 流水）。
 * 任何一步失败都要整体回滚——否则会出现"扣了分没兑到东西"或"库存被占但凭证不存在"。
 * 限购计数与库存判断都躲在 {@link RewardRepository#lockForRedeem} 的行锁之后：
 * 双击兑换若只在应用层先读后写，两次都会放行。
 *
 * <h2>重放走幂等键，不走"看起来一样"</h2>
 * <p>{@code Idempotency-Key} 与账号组成唯一键：同一把键第二次提交返回首次那张兑换单
 * （{@code replayed=true}），既不重复扣分也不重复占库存。换一把键再兑是同一次新的兑换，
 * 由限购与库存裁决。
 *
 * <h2>目录是校内配置，兑换快照是历史凭证</h2>
 * <p>兑换行记 code/name/costPoints 的当时值：管理端后续改名改价，用户手里的凭证不变。
 */
public class RewardApplicationService {

    /** 核销码字母表与邀请码同源（Crockford Base32，无 I/L/O/U）。 */
    private static final String CLAIM_ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    private static final int CLAIM_LENGTH = 8;
    private static final int CLAIM_ATTEMPTS = 5;
    /** 建目录时不写限购 = 每人一次（与契约 {@code perAccountLimit} 的缺省一致）。 */
    private static final int DEFAULT_PER_ACCOUNT_LIMIT = 1;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final RewardRepository rewards;
    private final GrowthApplicationService growth;
    private final UnitOfWork unitOfWork;
    private final TimeProvider time;

    public RewardApplicationService(RewardRepository rewards, GrowthApplicationService growth,
                                    UnitOfWork unitOfWork, TimeProvider time) {
        this.rewards = Objects.requireNonNull(rewards, "rewards");
        this.growth = Objects.requireNonNull(growth, "growth");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.time = Objects.requireNonNull(time, "time");
    }

    // ------------------------------------------------------------------ 视图

    /** 目录行（含本人余量视角：库存、我已兑次数、是否还兑得起）。 */
    public record RewardView(String code, String name, String description, int costPoints, Integer stockRemaining,
                             int perAccountLimit, int usedByMe, Instant startsAt, Instant expiresAt,
                             boolean affordable) {
    }

    public record CatalogView(long availablePoints, List<RewardView> rewards) {
        public CatalogView {
            rewards = List.copyOf(rewards);
        }
    }

    public record RedemptionView(String id, String accountId, String rewardCode, String rewardName, int costPoints,
                                 String claimCode, String state, Instant createdAt, Instant fulfilledAt) {
    }

    public record RedemptionPage(List<RedemptionView> items, String nextCursor, boolean hasMore) {
        public RedemptionPage {
            items = List.copyOf(items);
        }
    }

    public record RedeemResult(RedemptionView redemption, long remainingPoints, boolean replayed) {
    }

    public record RewardAdminView(String id, String code, String name, String description, int costPoints,
                                  Integer stockTotal, int stockUsed, int perAccountLimit, Instant startsAt,
                                  Instant expiresAt, String state, Instant createdAt, Instant updatedAt,
                                  long version) {
    }

    // ------------------------------------------------------------------ 用户侧

    /** 积分商城目录：只出此刻可兑的行，并带上本人的余额与已兑次数。 */
    public CatalogView catalog(long tenantId, PublicId accountId) {
        Instant now = time.now();
        List<GrowthReward> open = rewards.listOpenFor(tenantId, now, RewardRepository.MAX_CATALOG);
        Map<PublicId, Integer> usedByMe = rewards.quotaUsedBy(tenantId, accountId);
        long points = growth.myPoints(accountId).totalPoints();
        List<RewardView> views = open.stream()
                .map(reward -> rewardView(reward, usedByMe.getOrDefault(reward.id(), 0), points))
                .toList();
        return new CatalogView(points, views);
    }

    /** 我的兑换记录（游标分页，新单在前）。 */
    public RedemptionPage mine(long tenantId, PublicId accountId, PublicId cursor, int limit) {
        int safeLimit = Math.max(1, Math.min(limit <= 0 ? 20 : limit, 50));
        CursorPage<RewardRedemption> page = rewards.pageRedemptions(tenantId, accountId, null, cursor, safeLimit);
        return new RedemptionPage(page.items().stream().map(RewardApplicationService::redemptionView).toList(),
                page.nextCursor(), page.hasMore());
    }

    /**
     * 兑换：占库存 → 落凭证 → 扣分，三步同事务。
     *
     * <p>拒绝口径：奖励不存在/跨校 404；下架/未开兑/已过期 409；已兑完 409；
     * 超过每人限兑 409（QUOTA_EXCEEDED）；积分不足 409（QUOTA_EXCEEDED，消息里点名还差多少）。
     * 同一把幂等键重复提交返回首次那张凭证（{@code replayed=true}）。
     */
    public RedeemResult redeem(ActiveTenant actor, String rawCode, String idemKey) {
        growth.requireIncentiveJoin(actor);
        long tenantId = actor.tenantId();
        PublicId accountId = actor.actorId();
        String code = normalizeCode(rawCode);
        requireIdemKey(idemKey);
        Instant now = time.now();
        return unitOfWork.inTransaction(() -> {
            Optional<RewardRedemption> replay = rewards.findRedemptionByIdem(tenantId, accountId, idemKey);
            if (replay.isPresent()) {
                return new RedeemResult(redemptionView(replay.get()),
                        growth.myPoints(accountId).totalPoints(), true);
            }
            GrowthReward reward = rewards.findByCode(tenantId, code)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("奖励不存在"));
            String closedReason = reward.closedReason(now);
            if (closedReason != null) {
                throw ErrorCode.CONFLICT.of(closedReason);
            }
            // 行锁把同一奖励的并发兑换串起来，之后的限购计数与库存自增才与写入同序。
            if (!rewards.lockForRedeem(tenantId, reward.id())) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("奖励不存在");
            }
            int used = rewards.countQuotaUsed(tenantId, accountId, reward.id());
            if (used >= reward.perAccountLimit()) {
                throw ErrorCode.QUOTA_EXCEEDED.of("该奖励每人限兑 " + reward.perAccountLimit() + " 次，你已兑满");
            }
            long balance = growth.myPoints(accountId).totalPoints();
            if (balance < reward.costPoints()) {
                throw ErrorCode.QUOTA_EXCEEDED.of("积分不足：需要 " + reward.costPoints() + " 分，当前 "
                        + balance + " 分，还差 " + (reward.costPoints() - balance) + " 分");
            }
            if (reward.stockTotal() != null && reward.stockUsed() >= reward.stockTotal()) {
                throw ErrorCode.CONFLICT.of("该奖励已兑完");
            }
            if (!rewards.claimStock(reward.id(), tenantId, now)) {
                throw ErrorCode.CONFLICT.of("该奖励已兑完或刚被下架，请稍后再试");
            }
            Inserted inserted = insertRedemption(tenantId, accountId, reward, idemKey, now);
            if (inserted.replayed()) {
                // 同键并发重放：赢家那张已扣分，本事务不再扣第二次。
                return new RedeemResult(redemptionView(inserted.redemption()),
                        growth.myPoints(accountId).totalPoints(), true);
            }
            if (!growth.spendPointsForReward(accountId, reward.costPoints())) {
                // 与库存同事务，正常情况下前面已预检过；这里兜住"预读后余额被并发扣走"，扣分失败 ⇒ 整单回滚。
                throw ErrorCode.QUOTA_EXCEEDED.of("积分不足，兑换未生效");
            }
            return new RedeemResult(redemptionView(inserted.redemption()),
                    growth.myPoints(accountId).totalPoints(), false);
        });
    }

    /** 落兑换行的结果：是不是重放别人的那张（同键并发双击时输家拿到赢家的凭证）。 */
    private record Inserted(RewardRedemption redemption, boolean replayed) {
    }

    /**
     * 落兑换凭证：撞 {@code uk_redemption_idem} 说明是同键并发重放，回读赢家那张；
     * 撞 {@code uk_redemption_claim}（核销码碰撞）换一张码重试，重试耗尽才报冲突。
     */
    private Inserted insertRedemption(long tenantId, PublicId accountId, GrowthReward reward,
                                      String idemKey, Instant now) {
        for (int attempt = 0; attempt < CLAIM_ATTEMPTS; attempt++) {
            RewardRedemption candidate = RewardRedemption.open(PublicId.random(), tenantId, accountId, reward,
                    randomClaimCode(), idemKey, now);
            if (rewards.insertRedemption(candidate)) {
                return new Inserted(candidate, false);
            }
            RewardRedemption first = rewards.findRedemptionByIdem(tenantId, accountId, idemKey).orElse(null);
            if (first != null) {
                return new Inserted(first, true);
            }
        }
        throw ErrorCode.CONFLICT.of("兑换处理中，请稍后重试");
    }

    // ------------------------------------------------------------------ 管理端

    /** 管理端目录（含下架行），可按状态收窄，一次拉全、不翻页。 */
    public List<RewardAdminView> adminCatalog(long tenantId, String state) {
        if (state != null && !GrowthReward.STATES.contains(state)) {
            throw ErrorCode.VALIDATION_FAILED.of("奖励状态筛选值非法: " + state);
        }
        return rewards.pageCatalog(tenantId, state, null, RewardRepository.MAX_CATALOG).items().stream()
                .map(RewardApplicationService::adminView)
                .toList();
    }

    /** 新建奖励：同校同码唯一，重复即 409（改配置走 PATCH，不在这里覆盖）。 */
    public RewardAdminView createReward(long tenantId, String code, String name, String description,
                                        int costPoints, Integer stockTotal, Integer perAccountLimit,
                                        Instant startsAt, Instant expiresAt, String state) {
        Instant now = time.now();
        String normalized = normalizeRewardCode(code);
        String next = state == null ? GrowthReward.ACTIVE : state;
        if (!GrowthReward.STATES.contains(next)) {
            throw ErrorCode.VALIDATION_FAILED.of("奖励状态非法: " + next);
        }
        GrowthReward reward = GrowthReward.create(PublicId.random(), tenantId, normalized, name.trim(), description,
                costPoints, stockTotal, perAccountLimit == null ? DEFAULT_PER_ACCOUNT_LIMIT : perAccountLimit,
                startsAt, expiresAt, next, now);
        return unitOfWork.inTransaction(() -> {
            if (!rewards.insertReward(reward)) {
                throw ErrorCode.CONFLICT.of("奖励码已存在: " + normalized);
            }
            return adminView(reward);
        });
    }

    /**
     * 改写奖励：库存下限是"已兑出的数量"（改小不能凭空变出已兑掉的件），下架不撤销历史凭证。
     * CAS 失败（并发改写）返回 409，让管理端重读后再改。
     */
    public RewardAdminView updateReward(long tenantId, PublicId id, String name, String description,
                                        Integer costPoints, Integer stockTotal, Boolean stockUnlimited,
                                        Integer perAccountLimit, Instant startsAt, Instant expiresAt, String state) {
        Instant now = time.now();
        return unitOfWork.inTransaction(() -> {
            GrowthReward current = rewards.findById(tenantId, id)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("奖励不存在"));
            String nextName = name == null || name.isBlank() ? current.name() : name.trim();
            String nextDescription = description == null ? current.description() : description;
            int nextCost = costPoints == null ? current.costPoints() : costPoints;
            // 显式表态"改成不限量"才清掉库存：缺席=不改，0=零库存，两者都不能被误读成不限量。
            Integer nextStockTotal = Boolean.TRUE.equals(stockUnlimited) ? null
                    : (stockTotal == null ? current.stockTotal() : stockTotal);
            if (nextStockTotal != null && nextStockTotal < current.stockUsed()) {
                throw ErrorCode.CONFLICT.of("库存不能改到已兑数量以下（已兑 " + current.stockUsed() + " 件）");
            }
            int nextLimit = perAccountLimit == null ? current.perAccountLimit() : perAccountLimit;
            Instant nextStarts = startsAt == null ? current.startsAt() : startsAt;
            Instant nextExpires = expiresAt == null ? current.expiresAt() : expiresAt;
            String nextState = state == null ? current.state() : state;
            if (!GrowthReward.STATES.contains(nextState)) {
                throw ErrorCode.VALIDATION_FAILED.of("奖励状态非法: " + nextState);
            }
            GrowthReward next = new GrowthReward(current.id(), tenantId, current.code(), nextName,
                    nextDescription, nextCost, nextStockTotal, current.stockUsed(), nextLimit, nextStarts,
                    nextExpires, nextState, current.createdAt(), now, current.version() + 1);
            if (!rewards.updateReward(next, current.version())) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("奖励已被他人修改，请刷新后重试");
            }
            return adminView(next);
        });
    }

    /** 兑换记录分页（管理端视图：全校，可按状态收窄）。 */
    public RedemptionPage adminRedemptions(long tenantId, PublicId cursor, int limit, String state) {
        if (state != null && !RewardRedemption.STATES.contains(state)) {
            throw ErrorCode.VALIDATION_FAILED.of("兑换状态筛选值非法: " + state);
        }
        int safeLimit = Math.max(1, Math.min(limit <= 0 ? 20 : limit, 50));
        CursorPage<RewardRedemption> page = rewards.pageRedemptions(tenantId, null, state, cursor, safeLimit);
        return new RedemptionPage(page.items().stream().map(RewardApplicationService::redemptionView).toList(),
                page.nextCursor(), page.hasMore());
    }

    /** 按兑换单 id 取（管理端详情/核销前查询）。 */
    public RedemptionView adminRedemption(long tenantId, PublicId id) {
        return redemptionView(rewards.findRedemptionById(tenantId, id)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("兑换记录不存在")));
    }

    /**
     * 核销：按到店报出的核销码把 REDEEMED 落到 FULFILLED，并记操作人。
     * 码错/码属于别校都按 404（不泄露别校有没有这张单）；已核销幂等返回同一张单；
     * 已撤销 409。
     */
    public RedemptionView fulfill(long tenantId, PublicId operatorId, String rawClaimCode) {
        String claimCode = normalizeClaimCode(rawClaimCode);
        Instant now = time.now();
        return unitOfWork.inTransaction(() -> {
            RewardRedemption redemption = rewards.findRedemptionByClaimCode(tenantId, claimCode)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("核销码无效"));
            if (RewardRedemption.FULFILLED.equals(redemption.state())) {
                return redemptionView(redemption);
            }
            if (!redemption.fulfillable()) {
                throw ErrorCode.CONFLICT.of("该兑换已撤销，无法核销");
            }
            RewardRedemption next = redemption.fulfilled(operatorId, now);
            if (!rewards.updateRedemption(next, redemption.version())) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("该兑换正被其他操作修改，请重试");
            }
            return redemptionView(next);
        });
    }

    /**
     * 撤销：只有待核销的单可撤，撤销同事务还库存、退积分。
     * 已核销（东西已经给出去）409；重复撤销幂等返回同一张单。
     */
    public RedemptionView cancel(long tenantId, PublicId redemptionId) {
        Instant now = time.now();
        return unitOfWork.inTransaction(() -> {
            RewardRedemption redemption = rewards.findRedemptionById(tenantId, redemptionId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("兑换记录不存在"));
            if (RewardRedemption.CANCELLED.equals(redemption.state())) {
                return redemptionView(redemption);
            }
            if (RewardRedemption.FULFILLED.equals(redemption.state())) {
                throw ErrorCode.CONFLICT.of("该兑换已核销，不能撤销");
            }
            RewardRedemption next = redemption.cancelled(now);
            if (!rewards.updateRedemption(next, redemption.version())) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("该兑换正被其他操作修改，请重试");
            }
            if (!rewards.releaseStock(redemption.rewardId(), tenantId, now)) {
                // 目录行被并发删除/改坏：撤销必须整体失败，否则积分退了而库存还占着。
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("库存回退失败，请重试");
            }
            growth.refundPointsForReward(redemption.accountId(), redemption.costPoints());
            return redemptionView(next);
        });
    }

    // ------------------------------------------------------------------ 内部

    private static RewardView rewardView(GrowthReward reward, int usedByMe, long points) {
        return new RewardView(reward.code(), reward.name(), reward.description(), reward.costPoints(),
                reward.remainingStock(), reward.perAccountLimit(), usedByMe, reward.startsAt(), reward.expiresAt(),
                points >= reward.costPoints());
    }

    private static RewardAdminView adminView(GrowthReward reward) {
        return new RewardAdminView(reward.id().toString(), reward.code(), reward.name(), reward.description(),
                reward.costPoints(), reward.stockTotal(), reward.stockUsed(), reward.perAccountLimit(),
                reward.startsAt(), reward.expiresAt(), reward.state(), reward.createdAt(), reward.updatedAt(),
                reward.version());
    }

    static RedemptionView redemptionView(RewardRedemption redemption) {
        return new RedemptionView(redemption.id().toString(), redemption.accountId().toString(),
                redemption.rewardCode(), redemption.rewardName(),
                redemption.costPoints(), redemption.claimCode(), redemption.state(), redemption.createdAt(),
                redemption.fulfilledAt());
    }

    /** 奖励码归一：去空白转大写（目录码由管理端填写，形态在服务层钉死）。 */
    private static String normalizeRewardCode(String raw) {
        if (raw == null || raw.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("请填写奖励码");
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (!GrowthReward.CODE_SHAPE.matcher(normalized).matches()) {
            throw ErrorCode.VALIDATION_FAILED.of("奖励码只能是 2~32 位大写字母/数字/-/_");
        }
        return normalized;
    }

    /** 用户提交的奖励码：只允许目录码词表形态，避免把通配/空白塞进查询。 */
    private static String normalizeCode(String rawCode) {
        if (rawCode == null || rawCode.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("缺少奖励码");
        }
        String normalized = rawCode.trim().toUpperCase(Locale.ROOT);
        if (!GrowthReward.CODE_SHAPE.matcher(normalized).matches()) {
            throw ErrorCode.VALIDATION_FAILED.of("奖励码格式不正确");
        }
        return normalized;
    }

    /** 核销码归一：与邀请码同一套易混字符映射（I/L→1、O→0）。 */
    private static String normalizeClaimCode(String raw) {
        if (raw == null || raw.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("请输入核销码");
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT)
                .replace('I', '1').replace('L', '1').replace('O', '0');
        if (!RewardRedemption.CLAIM_SHAPE.matcher(normalized).matches()) {
            throw ErrorCode.VALIDATION_FAILED.of("核销码格式不正确");
        }
        return normalized;
    }

    private static void requireIdemKey(String idemKey) {
        if (idemKey == null || !idemKey.matches("[A-Za-z0-9_-]{8,64}")) {
            throw ErrorCode.VALIDATION_FAILED.of("兑换必须携带合法 Idempotency-Key（8~64 位字母数字/下划线/连字符）");
        }
    }

    private static String randomClaimCode() {
        StringBuilder builder = new StringBuilder(CLAIM_LENGTH);
        for (int i = 0; i < CLAIM_LENGTH; i++) {
            builder.append(CLAIM_ALPHABET.charAt(RANDOM.nextInt(CLAIM_ALPHABET.length())));
        }
        // 碰撞由 uk_redemption_claim 裁决，重试在 insertRedemption 里做。
        return builder.toString();
    }
}
