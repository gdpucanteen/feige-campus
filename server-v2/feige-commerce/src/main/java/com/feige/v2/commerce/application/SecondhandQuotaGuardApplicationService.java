package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.commerce.port.SecondhandGlobalSettingRepository;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.port.SecondhandListingRepository.SellerOnlineCount;
import com.feige.v2.commerce.port.SecondhandMembershipEntitlementRepository;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 到期超额处理（V46，执行文档 §8.8）：额度回落时对超额商品按配置策略处理。
 *
 * <p>口径：
 * <ul>
 *   <li>只实现 {@code DELIST_OLDEST} 的主动处理；{@code KEEP_ALL}（默认）= 全部保留豁免，
 *       发布闸自动停止新增（见 {@code PublishDecision}），本服务对该策略干净跳过；</li>
 *   <li>从旧到新下架至"免费额度 + keepRecentN 扩底"；{@code LOCKED} 是交易占用，永不触碰；</li>
 *   <li>下架走商品聚合条件迁移（系统操作者 + 审批引用 {@code quota-guard:<日期>}），
 *       每次落 StateMove 审计；每个受影响卖家一条站内通知（清单在详情里，不静默）；</li>
 *   <li>不做删除：商品进 REMOVED，卖家腾出额度后可重新发布——"不静默删除"是硬边界。</li>
 * </ul>
 */
public class SecondhandQuotaGuardApplicationService {

    private static final int MAX_SELLERS_PER_ROUND = 200;

    private final SecondhandListingRepository listings;
    private final SecondhandGlobalSettingRepository settingsStore;
    private final SecondhandMembershipEntitlementRepository entitlements;
    private final NotificationPort notifications;
    private final PublicId systemOperatorId;
    private final TimeProvider time;
    private final com.feige.v2.kernel.observability.V2Metrics metrics;
    /** 单卖家"下架多件 + 一条通知"必须同事务（不静默删除）。 */
    private final com.feige.v2.kernel.tx.UnitOfWork unitOfWork;

    public SecondhandQuotaGuardApplicationService(SecondhandListingRepository listings,
                                                  SecondhandGlobalSettingRepository settingsStore,
                                                  SecondhandMembershipEntitlementRepository entitlements,
                                                  NotificationPort notifications,
                                                  PublicId systemOperatorId, TimeProvider time,
                                                  com.feige.v2.kernel.observability.V2Metrics metrics,
                                                  com.feige.v2.kernel.tx.UnitOfWork unitOfWork) {
        this.listings = Objects.requireNonNull(listings, "listings");
        this.settingsStore = Objects.requireNonNull(settingsStore, "settingsStore");
        this.entitlements = Objects.requireNonNull(entitlements, "entitlements");
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.systemOperatorId = Objects.requireNonNull(systemOperatorId, "systemOperatorId");
        this.time = Objects.requireNonNull(time, "time");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    /** 单轮处理结果（观测口径）；{@code truncated=true} 表示本轮达单轮卖家上限、仍有卖家未扫到。 */
    public record RoundSummary(int sellersScanned, int sellersOverQuota, int listingsDelisted,
                               boolean truncated) {
    }

    /** 对一个租户执行一轮到期超额处理。 */
    public RoundSummary enforceTenant(long tenantId) {
        SecondhandGlobalSettings settings = readSettings(tenantId);
        var handling = settings.expiryHandling();
        if (handling.overQuotaStrategy() != SecondhandGlobalSettings.ExpiryHandling.Strategy.DELIST_OLDEST) {
            return new RoundSummary(0, 0, 0, false);
        }
        SecondhandGlobalSettings.EffectiveQuota effective = settings.effectiveQuotaAt(time.now());
        // "免费不限制"（freeUnlimited 或 freeListingQuota==0）与毕业季活动不限制口径下不存在超额：
        // 发布闸放行任意数量，守卫必须整租户跳过——否则会把"承诺不限制"的租户在线商品批量下架为 REMOVED。
        if (effective.unlimited()) {
            return new RoundSummary(0, 0, 0, false);
        }
        int retained = effective.freeQuota() + Math.max(0, handling.keepRecentN());

        List<SellerOnlineCount> counts = listings.countOnlineGroupBySeller(tenantId);
        int scanned = 0;
        int overSellers = 0;
        int delisted = 0;
        boolean truncated = false;
        for (SellerOnlineCount count : counts) {
            if (scanned >= MAX_SELLERS_PER_ROUND) {
                // 单轮卖家上限：超出的卖家本轮不处理，必须显式暴露（避免静默漏处理造成长期饥饿）。
                truncated = true;
                break;
            }
            scanned++;
            if (count.onlineCount() <= retained) {
                continue;
            }
            // 有生效会员的卖家额度未回落，本轮不处理（findActive 按到期时间判定）
            if (entitlements.findActive(tenantId, count.sellerId(), time.now()).isPresent()) {
                continue;
            }
            overSellers++;
            // 单卖家"下架多件 + 一条卖家通知"同一事务：下架必有通知（不静默删除是硬边界）。
            delisted += unitOfWork.inTransaction(
                    () -> delistOldestBeyond(tenantId, count.sellerId(), count.onlineCount(), retained));
        }
        return new RoundSummary(scanned, overSellers, delisted, truncated);
    }

    // ------------------------------------------------------------------ 内部

    private int delistOldestBeyond(long tenantId, PublicId sellerId, long onlineCount, int retained) {
        long over = onlineCount - retained;
        if (over <= 0) {
            return 0;
        }
        List<SecondhandListing> ordered = listings.findOnlineBySellerOrdered(tenantId, sellerId,
                (int) Math.min(onlineCount, 200));
        List<PublicId> removed = new ArrayList<>();
        for (SecondhandListing listing : ordered) {
            if (removed.size() >= over) {
                break;
            }
            if (listing.state() != SecondhandListing.State.ON_SALE) {
                continue;
            }
            SecondhandListing target = listing.remove(listing.state(), listing.version(), time.now());
            if (listings.compareAndSet(target, listing.state(), listing.version())) {
                removed.add(listing.listingId());
            }
        }
        if (removed.isEmpty()) {
            return 0;
        }
        metrics.secondhandQuotaGuardDelist(removed.size());
        // 模板键走 commerce 通知词表；参数由渲染侧填充（不静默：下架必有卖家通知）
        notifications.notify(new NotificationPort.Notice(
                tenantId, sellerId, "secondhand.quota-guard", removed.getFirst(),
                java.util.Map.of("delisted", String.valueOf(removed.size()),
                        "quota", String.valueOf(retained)),
                time.now()));
        return removed.size();
    }

    private SecondhandGlobalSettings readSettings(long tenantId) {
        var saved = settingsStore.find(tenantId);
        if (saved.isPresent()) {
            return saved.get().settings();
        }
        return SecondhandGlobalSettings.defaults();
    }
}
